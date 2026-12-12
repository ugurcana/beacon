package io.github.ugurcana.beacon

import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * What the paired desktop is playing, read from one snapshot of its
 * /remote/events stream: the part of it a media notification shows and
 * acts on. Mirrors what the remote page's own Now Playing screen does with
 * the same snapshot (connect/static/remote/js/views/now-playing.js).
 */
data class DesktopNowPlaying(
    val playing: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    /** Relative to the desktop's origin; needs the remote password. */
    val artworkPath: String? = null,
    val isRadio: Boolean = false,
    val buffering: Boolean = false,
    /** A station alone has nowhere to skip to; one in a group does. */
    val canSkip: Boolean = false,
    val songId: String? = null,
    /** The heart: null when there is none to show. */
    val favorite: Boolean? = null,
    /** 0-100: the cast device's volume while casting, else the desktop's
     * own. Null while casting and the device's volume is not known yet. */
    val volumePercent: Int? = null,
) {
    val hasMedia: Boolean get() = title != null
    val canSeek: Boolean get() = !isRadio && durationSeconds > 0

    companion object {
        val NOTHING = DesktopNowPlaying()

        fun parse(snapshot: JSONObject): DesktopNowPlaying {
            val song = snapshot.optJSONObject("current_song")
            val radio = snapshot.optJSONObject("radio")
            val casting = snapshot.optJSONArray("casting")?.length() ?: 0
            val volume = if (casting > 0) {
                snapshot.number("device_volume")?.roundToInt()
            } else {
                ((snapshot.number("volume") ?: 1.0) * 100).roundToInt()
            }?.coerceIn(0, 100)
            val common = DesktopNowPlaying(
                playing = snapshot.optBoolean("playing"),
                positionSeconds = snapshot.number("position")?.coerceAtLeast(0.0) ?: 0.0,
                durationSeconds = snapshot.number("duration")?.coerceAtLeast(0.0) ?: 0.0,
                volumePercent = volume,
            )
            return when {
                song != null -> common.copy(
                    title = song.text("title") ?: "",
                    artist = song.text("artist"),
                    album = song.text("album"),
                    artworkPath = song.text("cover_art_url"),
                    canSkip = true,
                    songId = song.text("id"),
                    favorite = if (snapshot.optBoolean("favorites_supported") && song.text("id") != null) {
                        song.optBoolean("starred")
                    } else {
                        null
                    },
                )

                radio != null -> {
                    val name = radio.text("name") ?: ""
                    val nowPlaying = radio.text("now_playing")
                    common.copy(
                        title = nowPlaying ?: name,
                        artist = if (nowPlaying != null) name else null,
                        album = radio.text("group"),
                        artworkPath = radio.text("favicon_url"),
                        isRadio = true,
                        buffering = radio.optBoolean("buffering"),
                        canSkip = radio.optBoolean("can_skip"),
                        durationSeconds = 0.0,
                    )
                }

                else -> common
            }
        }

        private fun JSONObject.text(key: String): String? =
            if (isNull(key)) null else optString(key).takeIf { it.isNotBlank() }

        private fun JSONObject.number(key: String): Double? {
            if (!has(key) || isNull(key)) return null
            return optDouble(key).takeIf { it.isFinite() }
        }
    }
}

/** Which player the one media session shows. */
enum class SessionTarget { PHONE, DESKTOP }

/**
 * The phone's own playback always wins: it is what the person is
 * listening to. While the phone is not playing, the session follows the
 * desktop as soon as that plays, and stays on whichever was shown last
 * while both are paused - a pause must not make the notification jump.
 */
object SessionTargets {
    fun choose(
        current: SessionTarget,
        phonePlaying: Boolean,
        desktop: DesktopNowPlaying?,
    ): SessionTarget = when {
        phonePlaying -> SessionTarget.PHONE
        desktop == null || !desktop.hasMedia -> SessionTarget.PHONE
        desktop.playing -> SessionTarget.DESKTOP
        else -> current
    }
}
