package io.github.ugurcana.beacon

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.InputMethodManager
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class MainActivity : Activity() {
    private lateinit var root: FrameLayout
    private lateinit var serverPreferences: ServerPreferences
    private val networkExecutor = Executors.newSingleThreadExecutor()

    private var webView: WebView? = null
    private var firstRunView: View? = null
    private var errorView: View? = null
    private var currentServer: String? = null
    private var checkGeneration = 0

    private var playerController: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        serverPreferences = ServerPreferences(this)
        setUpWindow()
        requestNotificationPermission()

        root = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.beacon_background))
            setPadding(0, 0, 0, 0)
        }
        setContentView(root)
        applyInsets()

        val server = serverPreferences.load()
        currentServer = server
        val wantsChange = intent?.action == ACTION_CHANGE_SERVER
        if (server == null || wantsChange) {
            showFirstRun(server)
        } else {
            showWeb(server)
        }

        connectToPlayer()
    }

    /** Connects this activity to PlaybackService as a media controller.
     * Starting the service alone is not enough: Media3 only takes a session
     * under its wing, posting the media notification and keeping the service
     * in the foreground while it plays, once a controller has connected to
     * it. Without that Android sees a background app and is free to freeze
     * it, page and all, between two songs. */
    private fun connectToPlayer() {
        if (playerController != null) return
        val token = SessionToken(this, ComponentName(this, PlaybackService::class.java))
        playerController = MediaController.Builder(this, token).buildAsync()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        if (intent?.action == ACTION_CHANGE_SERVER) showFirstRun(currentServer)
    }

    override fun onResume() {
        super.onResume()
        webView?.onResume()
        connectToPlayer()
    }

    override fun onPause() {
        super.onPause()
        // A backgrounded page may only be paused when it is not the thing
        // making sound. Pausing a playing WebView stops the JavaScript that
        // advances the queue, which is the whole reason this app exists.
        if (PlaybackService.instance?.isPlayingNow() != true) webView?.onPause()
    }

    override fun onDestroy() {
        playerController?.let(MediaController::releaseFuture)
        playerController = null
        BridgeHub.detach()
        webView?.let {
            root.removeView(it)
            it.destroy()
        }
        webView = null
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Android's back dispatcher still reaches this on the app's minSdk")
    override fun onBackPressed() {
        if (firstRunView != null && currentServer != null) {
            hideFirstRun()
            showWeb(currentServer!!)
            return
        }
        val view = webView
        if (view != null && view.visibility == View.VISIBLE && view.canGoBack()) {
            view.goBack()
            return
        }
        @Suppress("DEPRECATION")
        super.onBackPressed()
    }

    private fun setUpWindow() {
        window.setBackgroundDrawableResource(R.color.beacon_background)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            window.setDecorFitsSystemWindows(false)
        } else {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility =
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
    }

    private fun applyInsets() {
        root.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val bars = insets.getInsets(
                    WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                )
                val ime = insets.getInsets(WindowInsets.Type.ime())
                view.setPadding(bars.left, bars.top, bars.right, maxOf(bars.bottom, ime.bottom))
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(
                    insets.systemWindowInsetLeft,
                    insets.systemWindowInsetTop,
                    insets.systemWindowInsetRight,
                    insets.systemWindowInsetBottom,
                )
            }
            insets
        }
        root.requestApplyInsets()
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
            return
        }
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), NOTIFICATION_REQUEST)
    }

    private fun showWeb(server: String) {
        currentServer = server
        hideFirstRun()
        hideError()
        val view = ensureWebView(server)
        view.visibility = View.VISIBLE
        if (view.url == null) loadServer(server)
    }

    private fun loadServer(server: String) {
        currentServer = server
        hideFirstRun()
        hideError()
        val view = ensureWebView(server)
        view.visibility = View.VISIBLE
        applyMixedContent(view, server)
        BridgeHub.pageStarted()
        view.removeJavascriptInterface(BRIDGE_NAME)
        view.addJavascriptInterface(BeaconBridge(), BRIDGE_NAME)
        view.loadUrl(server)
    }

    private fun ensureWebView(server: String): WebView {
        webView?.let { return it }
        val view = WebView(this)
        configureWebView(view, server)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // Behind any overlay already in the FrameLayout.
        root.addView(view, 0)
        webView = view
        return view
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView, server: String) {
        view.setBackgroundColor(color(R.color.beacon_background))
        view.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            cacheMode = WebSettings.LOAD_DEFAULT
            userAgentString = "$userAgentString BeaconAndroid/${BuildConfig.VERSION_NAME}"
        }
        applyMixedContent(view, server)
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        if (BuildConfig.DEBUG) WebView.setWebContentsDebuggingEnabled(true)
        // Keeps the page's renderer as important as the app while hidden:
        // with the screen off it is the page that starts the next song.
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        view.webViewClient = BeaconWebViewClient()
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                if (BuildConfig.DEBUG) Log.d(TAG, "web: ${message.message()}")
                return true
            }
        }
    }

    private fun applyMixedContent(view: WebView, server: String) {
        view.settings.mixedContentMode =
            if (server.startsWith("https://", ignoreCase = true)) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
    }

    private fun resetWebView() {
        BridgeHub.detach()
        webView?.let {
            root.removeView(it)
            it.destroy()
        }
        webView = null
    }

    private fun clearWebStorage() {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        webView?.clearCache(true)
    }

    private inner class BeaconWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // Only the top-level page is held to the server's origin. An
            // external source view (ExternalSourceView.vue) is a sandboxed
            // iframe of another site and has to load inside the page.
            if (!request.isForMainFrame) return false
            return handleNavigation(request.url)
        }

        @Deprecated("Still called by old WebView versions")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            handleNavigation(Uri.parse(url))

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            BridgeHub.pageStarted()
            val server = currentServer ?: return
            // The blank page put up below starts here too.
            if (url.startsWith("about:") || url.startsWith("data:")) return
            if (!ServerAddresses.isSameOrigin(server, url)) {
                // The interface is attached to the WebView, not to one
                // document, so a redirect to another origin has to lose it
                // before that page's scripts can reach the player.
                // Removal only applies from the next load on, so the page
                // that started here is blanked at once. Not reloaded: a
                // server that always redirects away would loop. Retry on the
                // error view reloads Beacon with the bridge attached again.
                view.removeJavascriptInterface(BRIDGE_NAME)
                view.stopLoading()
                view.loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
                openExternally(Uri.parse(url))
                showError(getString(R.string.page_error_message))
            }
        }

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            val server = currentServer ?: return
            BridgeHub.pageFinished(view, server, url)
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame && error.errorCode != WebViewClient.ERROR_UNKNOWN) {
                showError(getString(R.string.page_error_message))
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                showError(getString(R.string.http_error, errorResponse.statusCode))
            }
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            BridgeHub.detach()
            root.removeView(view)
            view.destroy()
            if (webView === view) webView = null
            showError(getString(R.string.renderer_error_message))
            return true
        }
    }

    private fun handleNavigation(uri: Uri): Boolean {
        val server = currentServer
        val scheme = uri.scheme?.lowercase()
        if (
            server != null &&
            (scheme == "http" || scheme == "https") &&
            ServerAddresses.isSameOrigin(server, uri.toString())
        ) {
            return false
        }
        openExternally(uri)
        return true
    }

    private fun openExternally(uri: Uri) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, uri))
        } catch (_: ActivityNotFoundException) {
            Log.w(TAG, "Nothing can open $uri")
        }
    }

    private fun showFirstRun(existing: String?) {
        hideError()
        webView?.visibility = View.GONE
        firstRunView?.let { root.removeView(it) }
        val view = buildFirstRun(existing)
        firstRunView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun hideFirstRun() {
        firstRunView?.let { root.removeView(it) }
        firstRunView = null
    }

    private fun buildFirstRun(existing: String?): View {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(32), dp(28), dp(32))
            setBackgroundColor(color(R.color.beacon_background))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
        }
        layout.addView(
            column,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val title = TextView(this).apply {
            text = getString(R.string.first_run_title)
            setTextColor(color(R.color.beacon_on_surface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        column.addView(title)
        val subtitle = TextView(this).apply {
            text = getString(R.string.first_run_subtitle)
            setTextColor(color(R.color.beacon_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(12), 0, dp(24))
        }
        column.addView(subtitle)

        val input = EditText(this).apply {
            hint = getString(R.string.server_address_hint)
            setHintTextColor(color(R.color.beacon_muted))
            setTextColor(color(R.color.beacon_on_surface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            setSingleLine(true)
            backgroundTintList = ColorStateList.valueOf(color(R.color.beacon_accent))
            if (!existing.isNullOrBlank()) setText(existing)
        }
        column.addView(
            input,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val status = TextView(this).apply {
            setTextColor(color(R.color.beacon_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            visibility = View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        column.addView(status)
        val error = TextView(this).apply {
            setTextColor(color(R.color.beacon_error))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            visibility = View.GONE
            setPadding(0, dp(10), 0, 0)
        }
        column.addView(error)

        val progress = ProgressBar(this).apply {
            indeterminateTintList = ColorStateList.valueOf(color(R.color.beacon_accent))
            visibility = View.GONE
            setPadding(0, dp(16), 0, 0)
        }
        column.addView(progress)

        val connect = Button(this).apply {
            text = getString(R.string.connect)
            backgroundTintList = ColorStateList.valueOf(color(R.color.beacon_accent))
            setTextColor(Color.BLACK)
        }
        column.addView(
            connect,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { topMargin = dp(20) },
        )

        val cancel = Button(this).apply {
            text = getString(R.string.cancel)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.beacon_muted))
            visibility = if (existing == null) View.GONE else View.VISIBLE
        }
        column.addView(cancel)

        connect.setOnClickListener {
            hideKeyboard(input)
            val result = ServerAddresses.parse(input.text.toString())
            when (result) {
                is AddressResult.Invalid -> {
                    error.text = result.message
                    error.visibility = View.VISIBLE
                }

                is AddressResult.Valid -> {
                    checkGeneration++
                    val generation = checkGeneration
                    error.visibility = View.GONE
                    status.text = getString(R.string.connecting)
                    status.visibility = View.VISIBLE
                    progress.visibility = View.VISIBLE
                    connect.isEnabled = false
                    cancel.isEnabled = false
                    checkServer(result.address.url) { failure ->
                        if (generation != checkGeneration) return@checkServer
                        progress.visibility = View.GONE
                        status.visibility = View.GONE
                        connect.isEnabled = true
                        cancel.isEnabled = true
                        if (failure == null) {
                            val previous = currentServer
                            if (previous != null && !ServerAddresses.isSameOrigin(previous, result.address.url)) {
                                PlaybackService.instance?.stop()
                                clearWebStorage()
                                resetWebView()
                            }
                            currentServer = result.address.url
                            serverPreferences.save(result.address.url)
                            showWeb(result.address.url)
                        } else {
                            error.text = failure
                            error.visibility = View.VISIBLE
                        }
                    }
                }
            }
        }
        cancel.setOnClickListener {
            checkGeneration++
            hideFirstRun()
            val server = existing ?: currentServer ?: return@setOnClickListener
            showWeb(server)
        }

        return ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(color(R.color.beacon_background))
            addView(
                layout,
                ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ),
            )
        }
    }

    /** GET <address>/build.json: the one thing every Beacon deployment's
     * nginx serves, so it says both "something answers" and "it is Beacon". */
    private fun checkServer(address: String, done: (String?) -> Unit) {
        networkExecutor.execute {
            var connection: HttpURLConnection? = null
            val failure = try {
                connection = URL("$address/build.json").openConnection() as HttpURLConnection
                connection.connectTimeout = 6000
                connection.readTimeout = 8000
                connection.instanceFollowRedirects = true
                connection.setRequestProperty("Accept", "application/json")
                when (val status = connection.responseCode) {
                    200 -> {
                        val body = connection.inputStream.use { it.readBytes().toString(Charsets.UTF_8) }
                        val json = org.json.JSONObject(body)
                        if (json.optString("id").isBlank() || json.optString("version").isBlank()) {
                            getString(R.string.not_beacon)
                        } else {
                            null
                        }
                    }

                    in 400..599 -> getString(R.string.http_error, status)
                    else -> getString(R.string.not_beacon)
                }
            } catch (_: SSLHandshakeException) {
                getString(R.string.tls_error)
            } catch (_: SSLException) {
                getString(R.string.tls_error)
            } catch (_: UnknownHostException) {
                getString(R.string.unreachable)
            } catch (_: IOException) {
                getString(R.string.unreachable)
            } catch (_: Exception) {
                getString(R.string.not_beacon)
            } finally {
                connection?.disconnect()
            }
            runOnUiThread { done(failure) }
        }
    }

    private fun showError(message: String) {
        errorView?.let { root.removeView(it) }
        webView?.visibility = View.INVISIBLE
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(28), dp(32), dp(28), dp(32))
            setBackgroundColor(color(R.color.beacon_background))
        }

        val overflow = ImageButton(this).apply {
            setImageResource(android.R.drawable.ic_menu_more)
            imageTintList = ColorStateList.valueOf(color(R.color.beacon_on_surface))
            background = null
            contentDescription = getString(R.string.more_actions)
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
        }
        header.addView(overflow)
        layout.addView(
            header,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val title = TextView(this).apply {
            text = getString(R.string.page_error_title)
            setTextColor(color(R.color.beacon_on_surface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER_HORIZONTAL
        }
        layout.addView(title)
        val detail = TextView(this).apply {
            text = message
            setTextColor(color(R.color.beacon_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(12), 0, dp(20))
        }
        layout.addView(detail)

        val retry = Button(this).apply {
            text = getString(R.string.retry)
            backgroundTintList = ColorStateList.valueOf(color(R.color.beacon_accent))
            setTextColor(Color.BLACK)
        }
        layout.addView(
            retry,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )
        val change = Button(this).apply {
            text = getString(R.string.change_server)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.beacon_accent))
        }
        layout.addView(
            change,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        retry.setOnClickListener { retryPage() }
        change.setOnClickListener { showFirstRun(currentServer) }
        overflow.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, MENU_RETRY, 0, R.string.retry)
                menu.add(0, MENU_CHANGE, 1, R.string.change_server)
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        MENU_RETRY -> retryPage()
                        MENU_CHANGE -> showFirstRun(currentServer)
                    }
                    true
                }
                show()
            }
        }

        errorView = layout
        root.addView(
            layout,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun hideError() {
        errorView?.let { root.removeView(it) }
        errorView = null
    }

    private fun retryPage() {
        val server = currentServer ?: return
        // Always a fresh load, never reload(): the page on screen may be the
        // blank one left after leaving the server, without the bridge.
        loadServer(server)
    }

    private fun hideKeyboard(view: View) {
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun color(id: Int): Int = getColor(id)

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics)
            .toInt()

    companion object {
        private const val TAG = "BeaconMain"
        private const val BRIDGE_NAME = "BeaconAndroid"
        private const val NOTIFICATION_REQUEST = 1
        private const val MENU_RETRY = 1
        private const val MENU_CHANGE = 2
        const val ACTION_CHANGE_SERVER = "io.github.ugurcana.beacon.CHANGE_SERVER"
    }
}
