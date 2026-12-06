# The Android player bridge is visible to every frame of the server's page

**Status:** open, known since the phase 1 review (2026-12-06), deliberately
left for phase 2. Never seen misused.

`addJavascriptInterface` exposes `BeaconAndroid` to every frame of the
WebView it is added to, not only the top-level page. The server's page is
the only top-level page that gets it (`WebViewRole.kt`, and the blanking of a
foreign top-level page in `MainActivity`), but the external source view
embeds a sandboxed third-party iframe, and that frame can reach the bridge
too. The worst it could do today is drive the phone's player (load a URL,
play, pause) and make same-origin GETs through `httpGet`, which only ever go
to the configured server.

**The fix:** `WebViewCompat.addWebMessageListener` with an allow-list of the
server's origin, which checks the calling frame's origin on every message.
It is asynchronous, so the bridge becomes message-based: `getState()` is the
one synchronous call today and would need an answer event like `httpResult`.
`WebViewRoleTest` pins down where the interface is attached; it has to move
with it.
