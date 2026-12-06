package io.github.ugurcana.beacon

import android.webkit.JavascriptInterface

/**
 * The only object the page can reach. Its methods are called on a WebView
 * worker thread; PlaybackService moves each call onto the player's own
 * thread. The instance is attached only while the loaded page is the
 * configured server's origin (see MainActivity).
 */
class BeaconBridge {
    @JavascriptInterface
    fun load(url: String, startPositionSeconds: Double, isLive: Boolean, isHls: Boolean) {
        PlaybackService.instance?.load(url, startPositionSeconds, isLive, isHls)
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
}
