package io.github.ugurcana.beacon

import android.webkit.JavascriptInterface

/**
 * The desktop remote page's whole view of the app: a long-press on its logo
 * switches back to this phone (connect/static/remote/app.js). Deliberately
 * nothing else - the page belongs to another machine.
 */
class AppSwitchBridge(private val onShowPhone: () -> Unit) {
    @JavascriptInterface
    fun showPhone() {
        onShowPhone()
    }
}
