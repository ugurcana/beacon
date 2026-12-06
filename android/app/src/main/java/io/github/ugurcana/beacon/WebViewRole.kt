package io.github.ugurcana.beacon

/**
 * What a WebView in the app is for. The player bridge is attached to the
 * server's own pages only; the desktop remote is a different origin with no
 * use for it, and one sloppy shared "configure" call must not hand it over.
 */
enum class WebViewRole {
    SERVER,
    DESKTOP_REMOTE,
    ;

    val attachesPlayerBridge: Boolean
        get() = this == SERVER

    /** The remote page gets only AppSwitchBridge: one method, back to the
     * phone, which is all its logo's long-press needs. */
    val attachesAppSwitch: Boolean
        get() = this == DESKTOP_REMOTE
}
