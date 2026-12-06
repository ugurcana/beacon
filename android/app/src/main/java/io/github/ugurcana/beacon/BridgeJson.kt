package io.github.ugurcana.beacon

import org.json.JSONObject

data class PlaybackSnapshot(
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val bufferedAheadSeconds: Double = 0.0,
    val isPlaying: Boolean = false,
    val isEnded: Boolean = false,
    val failed: Boolean = false,
)

/** The wire format between the WebView and the native player. Kept in one
 * place so both sides and their tests agree on every field name. */
object BridgeJson {
    fun timeUpdate(positionSeconds: Double): JSONObject =
        event("timeupdate").put("position", positionSeconds)

    fun durationChange(durationSeconds: Double): JSONObject =
        event("durationchange").put("duration", durationSeconds)

    fun buffered(endSeconds: Double): JSONObject =
        event("buffered").put("end", endSeconds)

    fun playing(): JSONObject = event("playing")

    fun paused(external: Boolean): JSONObject =
        event("paused").put("external", external)

    fun ended(): JSONObject = event("ended")

    fun error(message: String): JSONObject =
        event("error").put("message", message)

    fun reconnecting(reconnecting: Boolean): JSONObject =
        event("reconnecting").put("reconnecting", reconnecting)

    fun remote(command: RemoteCommand): JSONObject {
        val event = event("remote").put("action", command.action.wire)
        command.positionSeconds?.let { event.put("position", it) }
        return event
    }

    fun state(snapshot: PlaybackSnapshot): String = JSONObject()
        .put("positionSeconds", snapshot.positionSeconds)
        .put("durationSeconds", snapshot.durationSeconds)
        .put("bufferedAheadSeconds", snapshot.bufferedAheadSeconds)
        .put("isPlaying", snapshot.isPlaying)
        .put("isEnded", snapshot.isEnded)
        .put("failed", snapshot.failed)
        .toString()

    private fun event(type: String): JSONObject = JSONObject().put("type", type)
}
