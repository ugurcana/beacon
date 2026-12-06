package io.github.ugurcana.beacon

import android.annotation.SuppressLint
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
