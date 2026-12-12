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
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.common.util.concurrent.ListenableFuture
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.util.concurrent.Executors
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

class MainActivity : Activity() {
    private enum class Screen { SERVER, DESKTOP_REMOTE }

    private lateinit var root: FrameLayout
    private lateinit var serverPreferences: ServerPreferences
    private lateinit var remotePreferences: RemotePreferences
    private lateinit var desktopPasswords: DesktopPasswordStore
    private val networkExecutor = Executors.newSingleThreadExecutor()
    private val reachability by lazy { RemoteReachability(this) }

    private var screen = Screen.SERVER
    private var serverView: WebView? = null
    private var remoteContainer: LinearLayout? = null
    private var remoteView: WebView? = null
    private var firstRunView: View? = null
    private var pairingView: View? = null
    private var errorView: View? = null
    private var currentServer: String? = null
    private var currentRemote: String? = null
    // The full pairing link, loaded once so the page stores its password.
    private var pendingRemoteUrl: String? = null
    private var checkGeneration = 0
    private var pairingReturn = Screen.SERVER
    // A page can fail while the other screen is in front - the server page
    // keeps loading and running behind the remote. Its error belongs to its
    // own screen and waits there instead of covering the one being used.
    private var serverError: String? = null
    private var remoteError: String? = null

    private var playerController: ListenableFuture<MediaController>? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        serverPreferences = ServerPreferences(this)
        remotePreferences = RemotePreferences(this)
        desktopPasswords = DesktopPasswordStore(this)
        setUpWindow()
        requestNotificationPermission()

        root = FrameLayout(this).apply {
            setBackgroundColor(color(R.color.beacon_background))
            setPadding(0, 0, 0, 0)
        }
        setContentView(root)
        applyInsets()

        currentRemote = remotePreferences.load()
        BridgeHub.attachDesktopRemoteHandler {
            if (!isFinishing && !isDestroyed) showDesktopRemote()
        }
        BridgeHub.attachDesktopRemoteMenuHandler {
            if (!isFinishing && !isDestroyed) showDesktopRemoteMenu()
        }

        val server = serverPreferences.load()
        currentServer = server
        val action = intent?.action
        when {
            server == null || action == ACTION_CHANGE_SERVER -> showFirstRun(server)
            action == ACTION_OPEN_DESKTOP_REMOTE -> {
                // The server page is built anyway - it is what advances the
                // queue - and the remote screen covers it in the same pass,
                // before anything is drawn.
                showWeb(server)
                requestDesktopRemote()
            }

            else -> showWeb(server)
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
        when (intent?.action) {
            ACTION_CHANGE_SERVER -> showFirstRun(currentServer)
            ACTION_OPEN_DESKTOP_REMOTE -> requestDesktopRemote()
        }
    }

    override fun onStart() {
        super.onStart()
        PlaybackService.setUiVisible(true)
    }

    override fun onStop() {
        // A password the page got from a PIN login arrives without a page
        // load; leaving the app is the next point it can be picked up.
        captureDesktopPassword(remoteView)
        PlaybackService.setUiVisible(false)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        serverView?.onResume()
        remoteView?.onResume()
        connectToPlayer()
    }

    override fun onPause() {
        super.onPause()
        // A backgrounded page may only be paused when it is not the thing
        // making sound. Pausing a playing WebView stops the JavaScript that
        // advances the queue, which is the whole reason this app exists.
        if (PlaybackService.instance?.isPlayingNow() != true) serverView?.onPause()
        // The remote page only sends commands; it never makes sound itself.
        remoteView?.onPause()
    }

    override fun onDestroy() {
        playerController?.let(MediaController::releaseFuture)
        playerController = null
        BridgeHub.detach()
        BridgeHub.detachDesktopRemoteHandler()
        BridgeHub.detachDesktopRemoteMenuHandler()
        destroyView(serverView)
        destroyView(remoteView)
        serverView = null
        remoteView = null
        networkExecutor.shutdownNow()
        super.onDestroy()
    }

    /** Back is handled in one place: the platform's dispatcher on API 33+
     * and the deprecated override below it, both calling here. A single
     * entry point is what keeps the three screens' rules from drifting. */
    private fun onBack() {
        if (pairingView != null) {
            cancelPairing()
            return
        }
        if (firstRunView != null && currentServer != null) {
            hideFirstRun()
            showWeb(currentServer!!)
            return
        }
        if (screen == Screen.DESKTOP_REMOTE) {
            // The error view's own Retry/Pair again are the way forward;
            // Back leaves the failed desktop rather than an invisible page.
            if (errorView == null) {
                val view = remoteView
                if (view != null && view.canGoBack()) {
                    view.goBack()
                    return
                }
            }
            showServerScreen()
            return
        }
        val view = serverView
        if (view != null && view.visibility == View.VISIBLE && view.canGoBack()) {
            view.goBack()
            return
        }
        if (!isFinishing) finish()
    }

    // Reached on every version this app supports: a plain Activity's back
    // handling still goes through it, and the annotation is what keeps the
    // deprecation warning from becoming an error in lint's eyes.
    @Deprecated(
        "Deprecated by the platform in favour of OnBackPressedDispatcher, " +
            "but still the route this app's minSdk and Activity use.",
    )
    override fun onBackPressed() {
        onBack()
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

    // ── This phone: the server's own interface ───────────────────────────

    private fun showWeb(server: String) {
        currentServer = server
        hideFirstRun()
        hidePairing()
        hideError()
        screen = Screen.SERVER
        hideDesktopRemote()
        val view = ensureWebView(server)
        view.visibility = View.VISIBLE
        if (view.url == null) loadServer(server)
    }

    private fun showServerScreen() {
        hideError()
        screen = Screen.SERVER
        hideDesktopRemote()
        val server = currentServer
        if (server == null) {
            showFirstRun(null)
            return
        }
        val view = serverView
        if (view == null) {
            loadServer(server)
            return
        }
        view.visibility = View.VISIBLE
        serverError?.let { failure ->
            serverError = null
            showError(failure, Screen.SERVER)
        }
    }

    private fun loadServer(server: String) {
        currentServer = server
        hideFirstRun()
        hidePairing()
        hideError()
        screen = Screen.SERVER
        hideDesktopRemote()
        val view = ensureWebView(server)
        view.visibility = View.VISIBLE
        applyMixedContent(view, server)
        serverError = null
        BridgeHub.pageStarted()
        view.removeJavascriptInterface(BRIDGE_NAME)
        attachPlayerBridge(view, WebViewRole.SERVER)
        view.loadUrl(server)
    }

    private fun ensureWebView(server: String): WebView {
        serverView?.let { return it }
        val view = WebView(this)
        configureWebView(view, WebViewRole.SERVER)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // Behind any overlay already in the FrameLayout.
        root.addView(view, 0)
        serverView = view
        return view
    }

    /** The one place the player bridge is attached. The remote page is a
     * different origin and has no use for it, so a role that does not ask
     * for it gets nothing - the interface is on the WebView, not on one
     * document, and cannot be taken back from a page that is already
     * running. */
    private fun attachAppSwitch(view: WebView, role: WebViewRole) {
        if (!role.attachesAppSwitch) return
        view.addJavascriptInterface(
            AppSwitchBridge {
                runOnUiThread { if (!isFinishing && !isDestroyed) showServerScreen() }
            },
            APP_SWITCH_NAME,
        )
    }

    private fun attachPlayerBridge(view: WebView, role: WebViewRole) {
        if (!role.attachesPlayerBridge) return
        view.addJavascriptInterface(BeaconBridge { currentServer }, BRIDGE_NAME)
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(view: WebView, role: WebViewRole) {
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
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(view, false)
        if (BuildConfig.DEBUG || BuildConfig.DEV_BUILD) WebView.setWebContentsDebuggingEnabled(true)
        // Keeps the page's renderer as important as the app while hidden:
        // with the screen off it is the page that starts the next song.
        view.setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
        view.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: android.webkit.ConsoleMessage): Boolean {
                if (BuildConfig.DEBUG) Log.d(TAG, "web: ${message.message()}")
                return true
            }
        }
        when (role) {
            WebViewRole.SERVER -> view.webViewClient = BeaconWebViewClient()
            WebViewRole.DESKTOP_REMOTE -> view.webViewClient = RemoteWebViewClient()
        }
    }

    private fun applyMixedContent(view: WebView, pageUrl: String) {
        view.settings.mixedContentMode =
            if (pageUrl.startsWith("https://", ignoreCase = true)) {
                WebSettings.MIXED_CONTENT_NEVER_ALLOW
            } else {
                WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
            }
    }

    private fun resetWebView() {
        BridgeHub.detach()
        destroyView(serverView)
        serverView = null
    }

    private fun clearWebStorage() {
        WebStorage.getInstance().deleteAllData()
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
        serverView?.clearCache(true)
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
            serverError = null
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
                showError(getString(R.string.page_error_message), Screen.SERVER)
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
                showError(getString(R.string.page_error_message), Screen.SERVER)
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                showError(getString(R.string.http_error, errorResponse.statusCode), Screen.SERVER)
            }
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            BridgeHub.detach()
            destroyView(view)
            if (serverView === view) serverView = null
            showError(getString(R.string.renderer_error_message), Screen.SERVER)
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

    // ── The desktop remote ───────────────────────────────────────────────

    /** Entry point from the More page, the app shortcut and the remote
     * screen itself: a remembered desktop opens straight away, anything
     * else has to be paired first. */
    private fun requestDesktopRemote() {
        if (pairingView != null) return
        // Nothing is signed in until a server is chosen; the shortcut can be
        // pressed before first run, and pairing a desktop is not the way in.
        if (currentServer == null) return
        val base = currentRemote
        if (base != null) {
            pendingRemoteUrl = null
            showDesktopRemote()
        } else {
            showPairing(Screen.SERVER)
        }
    }

    /** Pairing is where an unpaired desktop goes, not an error: the phone
     * can be perfectly well signed in to its own server and still have no
     * desktop. */
    private fun showDesktopRemote() {
        val base = currentRemote
        if (base == null) {
            showPairing(Screen.SERVER)
            return
        }
        hideFirstRun()
        hidePairing()
        hideError()
        screen = Screen.DESKTOP_REMOTE
        keepServerPageRendering()
        val view = ensureRemoteView(base)
        val container = remoteContainer ?: return
        container.visibility = View.VISIBLE
        view.visibility = View.VISIBLE
        applyMixedContent(view, base)
        // A fresh pairing loads the full link, so the page itself stores
        // the password; every other open keeps the page exactly as it was.
        val pairUrl = pendingRemoteUrl
        pendingRemoteUrl = null
        val shown = view.url
        when {
            pairUrl != null -> view.loadUrl(pairUrl)
            // Cancelling a re-pair leaves the page that was blanked behind
            // the error view; that one has to be fetched again.
            shown == null || !ServerAddresses.isSameOrigin(base, shown) -> view.loadUrl(base)
        }
        remoteError?.let { failure ->
            remoteError = null
            showError(failure, Screen.DESKTOP_REMOTE)
        }
    }

    private fun ensureRemoteView(base: String): WebView {
        val existing = remoteView
        if (existing != null && remoteContainer != null) return existing
        val view = WebView(this)
        configureWebView(view, WebViewRole.DESKTOP_REMOTE)
        attachAppSwitch(view, WebViewRole.DESKTOP_REMOTE)
        applyMixedContent(view, base)
        view.layoutParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        // No bar of the app's own: the remote page's logo is the switch
        // (a long-press, see AppSwitchBridge), the same as the server page's.
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(color(R.color.beacon_background))
            addView(view, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            ))
        }
        container.visibility = View.GONE
        // On top: the server page stays mounted underneath (see
        // keepServerPageRendering), and overlays added later still cover
        // both.
        root.addView(container)
        remoteContainer = container
        remoteView = view
        return view
    }

    /** The server page stays VISIBLE behind the remote screen rather than
     * GONE: a hidden WebView's timers are throttled, and with the screen off
     * that page is what starts the next song. The remote container is opaque
     * and covers it, so nothing of it shows through and every touch lands on
     * the remote. */
    private fun keepServerPageRendering() {
        serverView?.visibility = View.VISIBLE
    }

    private fun hideDesktopRemote() {
        remoteContainer?.visibility = View.GONE
    }

    /** Pairing again and forgetting, from the More page's Control desktop
     * row: rare enough for a dialog, and the remote screen itself has no
     * chrome of the app's own to hang them on. */
    private fun showDesktopRemoteMenu() {
        if (currentServer == null) return
        if (currentRemote == null) {
            showPairing(Screen.SERVER)
            return
        }
        val actions = arrayOf(getString(R.string.pair_again), getString(R.string.forget_desktop))
        android.app.AlertDialog.Builder(this)
            .setItems(actions) { _, which ->
                when (which) {
                    0 -> showPairing(Screen.SERVER)
                    1 -> forgetDesktop()
                }
            }
            .show()
    }

    private fun reloadRemote() {
        val base = currentRemote ?: return
        showDesktopRemote()
        remoteView?.loadUrl(base)
    }

    private fun forgetDesktop() {
        val base = currentRemote
        if (base != null) {
            RemoteLinks.storageOriginOf(base)?.let { WebStorage.getInstance().deleteOrigin(it) }
        }
        remotePreferences.clear()
        desktopPasswords.clear()
        PlaybackService.desktopPairingChanged()
        currentRemote = null
        pendingRemoteUrl = null
        CookieManager.getInstance().flush()
        hideError()
        destroyRemoteView()
        showServerScreen()
    }

    private inner class RemoteWebViewClient : WebViewClient() {
        override fun shouldOverrideUrlLoading(
            view: WebView,
            request: WebResourceRequest,
        ): Boolean {
            // Subframes are the page's own business; only what replaces the
            // whole remote view is locked to the desktop's origin.
            if (!request.isForMainFrame) return false
            return handleRemoteNavigation(request.url)
        }

        @Deprecated("Still called by old WebView versions")
        override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
            handleRemoteNavigation(Uri.parse(url))

        override fun onPageFinished(view: WebView, url: String) {
            super.onPageFinished(view, url)
            captureDesktopPassword(view)
        }

        override fun onPageStarted(view: WebView, url: String, favicon: android.graphics.Bitmap?) {
            super.onPageStarted(view, url, favicon)
            remoteError = null
            val base = currentRemote ?: return
            if (url.startsWith("about:") || url.startsWith("data:")) return
            if (!ServerAddresses.isSameOrigin(base, url)) {
                // Same backstop as the server page: the redirect is blanked
                // at once and sent to the browser. Unlike there, nothing is
                // revoked - this WebView never had the player bridge.
                view.stopLoading()
                view.loadDataWithBaseURL(null, "", "text/html", "utf-8", null)
                openExternally(Uri.parse(url))
                showError(getString(R.string.remote_page_error_message), Screen.DESKTOP_REMOTE)
            }
        }

        override fun onReceivedError(
            view: WebView,
            request: WebResourceRequest,
            error: WebResourceError,
        ) {
            super.onReceivedError(view, request, error)
            if (request.isForMainFrame && error.errorCode != WebViewClient.ERROR_UNKNOWN) {
                showError(getString(R.string.remote_page_error_message), Screen.DESKTOP_REMOTE)
            }
        }

        override fun onReceivedHttpError(
            view: WebView,
            request: WebResourceRequest,
            errorResponse: WebResourceResponse,
        ) {
            super.onReceivedHttpError(view, request, errorResponse)
            if (request.isForMainFrame && errorResponse.statusCode >= 400) {
                showError(
                    getString(R.string.remote_http_error, errorResponse.statusCode),
                    Screen.DESKTOP_REMOTE,
                )
            }
        }

        override fun onRenderProcessGone(
            view: WebView,
            detail: RenderProcessGoneDetail,
        ): Boolean {
            destroyView(view)
            if (remoteView === view) remoteView = null
            remoteContainer?.let { root.removeView(it) }
            remoteContainer = null
            showError(getString(R.string.renderer_error_message), Screen.DESKTOP_REMOTE)
            return true
        }
    }

    private fun handleRemoteNavigation(uri: Uri): Boolean {
        val base = currentRemote
        val scheme = uri.scheme?.lowercase()
        if (
            base != null &&
            (scheme == "http" || scheme == "https") &&
            ServerAddresses.isSameOrigin(base, uri.toString())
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

    // ── Pairing a desktop ────────────────────────────────────────────────

    private fun showPairing(returnTo: Screen) {
        pairingReturn = returnTo
        hideError()
        hideFirstRun()
        // The pairing screen is opaque and covers both pages, so the
        // server's page is left rendering underneath as it is everywhere
        // else (see keepServerPageRendering).
        hideDesktopRemote()
        pairingView?.let { root.removeView(it) }
        val view = buildPairing()
        pairingView = view
        root.addView(
            view,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
            ),
        )
    }

    private fun hidePairing() {
        pairingView?.let { root.removeView(it) }
        pairingView = null
    }

    private fun cancelPairing() {
        hidePairing()
        if (pairingReturn == Screen.DESKTOP_REMOTE && currentRemote != null) {
            showDesktopRemote()
        } else {
            showServerScreen()
        }
    }

    private fun buildPairing(): View {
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

        column.addView(TextView(this).apply {
            text = getString(R.string.pair_desktop_title)
            setTextColor(color(R.color.beacon_on_surface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 26f)
            gravity = Gravity.CENTER_HORIZONTAL
        })
        column.addView(TextView(this).apply {
            text = getString(R.string.pair_desktop_subtitle)
            setTextColor(color(R.color.beacon_muted))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(12), 0, dp(20))
        })

        val input = EditText(this).apply {
            hint = getString(R.string.pair_link_hint)
            setHintTextColor(color(R.color.beacon_muted))
            setTextColor(color(R.color.beacon_on_surface))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f)
            inputType = android.text.InputType.TYPE_CLASS_TEXT or
                android.text.InputType.TYPE_TEXT_VARIATION_URI
            backgroundTintList = ColorStateList.valueOf(color(R.color.beacon_accent))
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

        val scan = Button(this).apply {
            text = getString(R.string.scan_pairing_code)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.beacon_accent))
        }
        column.addView(
            scan,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        val cancel = Button(this).apply {
            text = getString(R.string.cancel)
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.beacon_muted))
        }
        column.addView(cancel)

        val busy: (Boolean) -> Unit = { on ->
            progress.visibility = if (on) View.VISIBLE else View.GONE
            status.visibility = if (on) View.VISIBLE else View.GONE
            if (on) status.text = getString(R.string.connecting)
            connect.isEnabled = !on
            scan.isEnabled = !on
            cancel.isEnabled = !on
        }

        // Validating first and reaching out second means a mistyped link
        // fails at once instead of after a round trip to somewhere that was
        // never a Beacon page.
        fun submit(raw: String) {
            hideKeyboard(input)
            val result = RemoteLinks.parse(raw)
            if (result is RemoteLinkResult.Invalid) {
                error.text = result.message
                error.visibility = View.VISIBLE
                return
            }
            val link = (result as RemoteLinkResult.Valid).link
            checkGeneration++
            val generation = checkGeneration
            error.visibility = View.GONE
            busy(true)
            reachability.check(link.base) { failure ->
                if (generation != checkGeneration || isFinishing || isDestroyed) return@check
                busy(false)
                if (failure != null) {
                    error.text = failure
                    error.visibility = View.VISIBLE
                } else {
                    acceptRemoteLink(link)
                }
            }
        }

        connect.setOnClickListener { submit(input.text.toString()) }
        scan.setOnClickListener { scanPairingCode(::submit, error) }
        cancel.setOnClickListener {
            checkGeneration++
            hideKeyboard(input)
            cancelPairing()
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

    private fun acceptRemoteLink(link: DesktopRemoteLink) {
        hidePairing()
        val previous = currentRemote
        if (previous != null && !ServerAddresses.isSameOrigin(previous, link.base)) {
            // A different desktop: the old one's password must not be left
            // behind in this app's web storage.
            RemoteLinks.storageOriginOf(previous)?.let { WebStorage.getInstance().deleteOrigin(it) }
        }
        currentRemote = link.base
        remotePreferences.save(link.base)
        // The old password is for the old pairing either way; a link
        // without one is followed by a PIN login on the page.
        val password = RemoteLinks.pairingPassword(link.openUrl)
        if (password != null) desktopPasswords.save(password) else desktopPasswords.clear()
        PlaybackService.desktopPairingChanged()
        pendingRemoteUrl = link.openUrl
        // A fresh pairing always starts from a fresh page: the pairing
        // fragment is a hash, and loading it into a document that is
        // already at the base would only move within that document - the
        // page's own consumePairingLink() would never run.
        destroyRemoteView()
        showDesktopRemote()
    }

    /** Copies the password the remote page keeps in its own storage to the
     * app's, for the desktop link in PlaybackService. Covers a PIN login
     * and a pairing made before the app kept a copy itself. */
    private fun captureDesktopPassword(view: WebView?) {
        val base = currentRemote ?: return
        val shown = view?.url ?: return
        if (!ServerAddresses.isSameOrigin(base, shown)) return
        view.evaluateJavascript(READ_REMOTE_PASSWORD) { result ->
            val password = try {
                org.json.JSONArray("[$result]").let { if (it.isNull(0)) null else it.optString(0) }
            } catch (_: Exception) {
                null
            }
            if (password.isNullOrEmpty() || currentRemote != base) return@evaluateJavascript
            if (password != desktopPasswords.load()) {
                desktopPasswords.save(password)
                PlaybackService.desktopPairingChanged()
            }
        }
    }

    private fun destroyRemoteView() {
        remoteContainer?.let { root.removeView(it) }
        remoteContainer = null
        destroyView(remoteView)
        remoteView = null
    }

    /** Google's code scanner: no camera permission, and the scanner module
     * is downloaded on first use by Play services. Without Play services it
     * simply refuses, and pasting the link is still there. */
    private fun scanPairingCode(
        submit: (String) -> Unit,
        error: TextView,
    ) {
        try {
            val options = GmsBarcodeScannerOptions.Builder()
                .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
                .enableAutoZoom()
                .build()
            val scanner = GmsBarcodeScanning.getClient(this, options)
            scanner.startScan().addOnSuccessListener { barcode ->
                // The scanner is a separate activity; the pairing screen can
                // be gone by the time it answers.
                if (pairingView == null || isFinishing || isDestroyed) return@addOnSuccessListener
                val value = barcode.rawValue
                if (value.isNullOrBlank()) return@addOnSuccessListener
                if (RemoteLinks.parse(value) is RemoteLinkResult.Invalid) {
                    error.text = getString(R.string.pair_code_not_beacon)
                    error.visibility = View.VISIBLE
                } else {
                    submit(value)
                }
            }.addOnFailureListener { failure ->
                if (pairingView == null || isFinishing || isDestroyed) return@addOnFailureListener
                // Cancelling the scanner is a failure too, and saying the
                // scanner is broken right after someone closed it would be
                // a lie.
                val cancelled = (failure as? ApiException)?.statusCode == CommonStatusCodes.CANCELED
                if (cancelled) return@addOnFailureListener
                error.text = getString(R.string.pair_scanner_unavailable)
                error.visibility = View.VISIBLE
            }
        } catch (_: Exception) {
            error.text = getString(R.string.pair_scanner_unavailable)
            error.visibility = View.VISIBLE
        }
    }

    // ── First run: the server address ────────────────────────────────────

    private fun showFirstRun(existing: String?) {
        hideError()
        hidePairing()
        screen = Screen.SERVER
        hideDesktopRemote()
        serverView?.visibility = View.GONE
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

    // ── Errors ───────────────────────────────────────────────────────────

    private fun showError(message: String, of: Screen) {
        // Only the screen in front may show its error. The other one keeps
        // loading in the background, and a failure there is not a reason to
        // interrupt what the person is doing - it waits for its own screen.
        val screenShowing = firstRunView == null && pairingView == null && screen == of
        if (!screenShowing) {
            if (of == Screen.DESKTOP_REMOTE) remoteError = message else serverError = message
            return
        }
        errorView?.let { root.removeView(it) }
        if (of == Screen.DESKTOP_REMOTE) {
            // The server page keeps rendering underneath so the queue still
            // advances while the desktop's page is the one that failed.
            hideDesktopRemote()
            keepServerPageRendering()
        } else {
            serverView?.visibility = View.INVISIBLE
            hideDesktopRemote()
        }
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
            text = getString(
                if (of == Screen.DESKTOP_REMOTE) {
                    R.string.remote_page_error_title
                } else {
                    R.string.page_error_title
                },
            )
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
        // The second action is the one that belongs to this screen: changing
        // the server has nothing to do with a desktop that did not answer.
        val second = Button(this).apply {
            text = getString(
                if (of == Screen.DESKTOP_REMOTE) R.string.pair_again else R.string.change_server,
            )
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(color(R.color.beacon_accent))
        }
        layout.addView(
            second,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ),
        )

        retry.setOnClickListener { retryPage(of) }
        second.setOnClickListener {
            if (of == Screen.DESKTOP_REMOTE) {
                showPairing(Screen.DESKTOP_REMOTE)
            } else {
                showFirstRun(currentServer)
            }
        }
        overflow.setOnClickListener { anchor ->
            PopupMenu(this, anchor).apply {
                menu.add(0, MENU_RETRY, 0, R.string.retry)
                if (of == Screen.DESKTOP_REMOTE) {
                    menu.add(0, MENU_PAIR_AGAIN, 1, R.string.pair_again)
                } else {
                    menu.add(0, MENU_CHANGE, 1, R.string.change_server)
                }
                setOnMenuItemClickListener { item ->
                    when (item.itemId) {
                        MENU_RETRY -> retryPage(of)
                        MENU_PAIR_AGAIN -> showPairing(Screen.DESKTOP_REMOTE)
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

    private fun retryPage(of: Screen) {
        hideError()
        if (of == Screen.DESKTOP_REMOTE) {
            reloadRemote()
            return
        }
        val server = currentServer ?: return
        // Always a fresh load, never reload(): the page on screen may be the
        // blank one left after leaving the server, without the bridge.
        loadServer(server)
    }

    private fun hideKeyboard(view: View) {
        val manager = getSystemService(INPUT_METHOD_SERVICE) as InputMethodManager
        manager.hideSoftInputFromWindow(view.windowToken, 0)
    }

    private fun destroyView(view: View?) {
        if (view is WebView) {
            (view.parent as? ViewGroup)?.removeView(view)
            view.destroy()
        }
    }

    private fun color(id: Int): Int = getColor(id)

    private fun dp(value: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics)
            .toInt()

    companion object {
        private const val TAG = "BeaconMain"
        private const val BRIDGE_NAME = "BeaconAndroid"

        // The key is the remote page's own (connect/static/remote/js/api.js).
        private const val READ_REMOTE_PASSWORD =
            "(function(){try{return localStorage.getItem('beacon_remote_password')}catch(e){return null}})()"
        private const val NOTIFICATION_REQUEST = 1
        private const val MENU_RETRY = 1
        private const val MENU_CHANGE = 2
        private const val MENU_PAIR_AGAIN = 4
        private const val APP_SWITCH_NAME = "BeaconAppSwitch"
        const val ACTION_CHANGE_SERVER = "io.github.ugurcana.beacon.CHANGE_SERVER"
        const val ACTION_OPEN_DESKTOP_REMOTE = "io.github.ugurcana.beacon.OPEN_DESKTOP_REMOTE"
    }
}
