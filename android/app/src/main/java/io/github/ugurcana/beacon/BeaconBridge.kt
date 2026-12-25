package io.github.ugurcana.beacon

import android.webkit.JavascriptInterface

/**
 * The only object the page can reach. Its methods are called on a WebView
 * worker thread; PlaybackService moves each call onto the player's own
 * thread. The instance is attached only while the loaded page is the
 * configured server's origin (see MainActivity).
 */
class BeaconBridge(private val server: () -> String?) {
    @JavascriptInterface
    fun load(url: String, startPositionSeconds: Double, isLive: Boolean, isHls: Boolean) {
        PlaybackService.instance?.load(url, startPositionSeconds, isLive, isHls)
    }

    /** The songs that play next, as a JSON list of stream URLs, to be
     * fetched while there is a connection (see SongPreloader). */
    @JavascriptInterface
    fun preload(urlsJson: String) {
        PlaybackService.instance?.preload(urlsJson)
    }

    @JavascriptInterface
    fun play() {
        PlaybackService.instance?.play()
    }

    @JavascriptInterface
    fun pause() {
        PlaybackService.instance?.pause()
    }

    @JavascriptInterface
    fun stop() {
        PlaybackService.instance?.stop()
    }

    @JavascriptInterface
    fun seek(seconds: Double) {
        PlaybackService.instance?.seek(seconds)
    }

    @JavascriptInterface
    fun setVolume(volume: Double) {
        PlaybackService.instance?.setVolume(volume)
    }

    @JavascriptInterface
    fun setReplayGain(multiplier: Double) {
        PlaybackService.instance?.setReplayGain(multiplier)
    }

    @JavascriptInterface
    fun setMetadata(json: String) {
        PlaybackService.instance?.setMetadata(json)
    }

    @JavascriptInterface
    fun setAvailableCommands(json: String) {
        PlaybackService.instance?.setAvailableCommands(json)
    }

    @JavascriptInterface
    fun getState(): String =
        PlaybackService.instance?.stateJson() ?: BridgeJson.state(PlaybackSnapshot())

    /** The More page's Control desktop row menu: pair again, forget. */
    @JavascriptInterface
    fun desktopRemoteMenu() {
        BridgeHub.requestDesktopRemoteMenu()
    }

    /** A GET to the server's own backend, answered as an `httpResult`
     * event - see NativeHttp for why the page cannot always do it itself. */
    @JavascriptInterface
    fun httpGet(id: Int, url: String, headersJson: String) {
        NativeHttp.get(id, url, headersJson, server())
    }

    /** The More page's "Control desktop" row: switches this activity to the
     * paired desktop's remote-control page. Nothing here starts a screen of
     * its own; the activity owns both WebViews and only changes which one is
     * on top. */
    @JavascriptInterface
    fun openDesktopRemote() {
        BridgeHub.requestDesktopRemote()
    }
}
