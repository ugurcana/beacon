package io.github.ugurcana.beacon

import android.annotation.SuppressLint
import android.os.Handler
import android.os.Looper
import android.webkit.WebView
import org.json.JSONObject

// Cleared in MainActivity.onDestroy(); the WebView is only held so the
// service can reach a page that is still on screen.
@SuppressLint("StaticFieldLeak")
object BridgeHub {
    @Volatile
    private var webView: WebView? = null

    @Volatile
    private var available = false

    // Set by MainActivity while it exists; a plain callback rather than a
    // stored activity, so nothing outlives the activity it belongs to.
    @Volatile
    private var openDesktopRemote: (() -> Unit)? = null

    private val mainHandler by lazy { Handler(Looper.getMainLooper()) }

    fun pageStarted() {
        available = false
    }

    fun pageFinished(view: WebView, serverUrl: String, pageUrl: String?) {
        if (pageUrl == null || !ServerAddresses.isSameOrigin(serverUrl, pageUrl)) {
            available = false
            return
        }
        webView = view
        available = true
    }

    fun detach() {
        available = false
        webView = null
    }

    @Volatile
    private var desktopRemoteMenu: (() -> Unit)? = null

    fun attachDesktopRemoteMenuHandler(handler: () -> Unit) {
        desktopRemoteMenu = handler
    }

    fun detachDesktopRemoteMenuHandler() {
        desktopRemoteMenu = null
    }

    /** Same thread hop and re-check as requestDesktopRemote(). */
    fun requestDesktopRemoteMenu() {
        val handler = desktopRemoteMenu ?: return
        mainHandler.post {
            if (desktopRemoteMenu === handler) handler()
        }
    }

    fun attachDesktopRemoteHandler(handler: () -> Unit) {
        openDesktopRemote = handler
    }

    fun detachDesktopRemoteHandler() {
        openDesktopRemote = null
    }

    /** Called from the bridge's WebView thread; the activity's views may
     * only be touched from the main thread. The handler is re-checked
     * inside the post: the activity can be gone before it runs. */
    fun requestDesktopRemote() {
        val handler = openDesktopRemote ?: return
        mainHandler.post {
            if (openDesktopRemote === handler) handler()
        }
    }

    fun isAvailable(): Boolean = available && webView != null

    fun emit(event: JSONObject) {
        emitJson(event.toString())
    }

    fun emitJson(json: String) {
        val view = webView ?: return
        if (!available) return
        view.post {
            if (!available) return@post
            val literal = JSONObject.quote(json)
            view.evaluateJavascript(
                "window.__beaconAndroidEvent && window.__beaconAndroidEvent($literal)",
                null,
            )
        }
    }
}
