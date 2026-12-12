package io.github.ugurcana.beacon

import android.os.Looper
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.DeviceInfo
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import kotlin.math.roundToInt

/**
 * The paired desktop's playback as a Media3 player, so the one media
 * session can show it: the notification, lock screen and Bluetooth
 * buttons, and - as a remote-playback device - the phone's volume keys,
 * which then move the desktop's (or its cast speaker's) volume instead of
 * the phone's own.
 *
 * It plays nothing. Every action becomes a command to the desktop and the
 * state follows the desktop's snapshots.
 */
@OptIn(UnstableApi::class)
class DesktopPlayer(private val actions: Actions) : SimpleBasePlayer(Looper.getMainLooper()) {
    interface Actions {
        fun send(type: String, positionSeconds: Double? = null)
        fun setVolume(fraction: Double)
    }

    private var nowPlaying = DesktopNowPlaying.NOTHING
    private var artwork: ByteArray? = null

    // What a volume key last asked for, shown instead of the snapshot's
    // until the desktop has caught up - otherwise a quick second press
    // would step from a stale value.
    private var heldVolumeSteps: Int? = null
    private var heldUntil = 0L

    fun update(next: DesktopNowPlaying) {
        nowPlaying = next
        val held = heldVolumeSteps
        if (held != null && (stepsOf(next.volumePercent) == held || SystemClock.elapsedRealtime() >= heldUntil)) {
            heldVolumeSteps = null
        }
        invalidateState()
    }

    fun setArtwork(bytes: ByteArray?) {
        artwork = bytes
        invalidateState()
    }

    val current: DesktopNowPlaying get() = nowPlaying

    override fun getState(): State {
        val now = nowPlaying
        val builder = State.Builder()
            .setDeviceInfo(DEVICE_INFO)
            .setAvailableCommands(commandsFor(now))
        val steps = heldVolumeSteps ?: stepsOf(now.volumePercent)
        if (steps != null) builder.setDeviceVolume(steps).setIsDeviceMuted(steps == 0)
        if (!now.hasMedia) {
            return builder.setPlaybackState(Player.STATE_IDLE).build()
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(now.title)
            .setArtist(now.artist)
            .setAlbumTitle(now.album)
            .setIsPlayable(true)
            .setIsBrowsable(false)
            .apply {
                artwork?.let { setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER) }
            }
            .build()
        val item = MediaItemData.Builder(now.songId ?: "radio:${now.title}")
            .setMediaItem(MediaItem.Builder().setMediaId(now.songId ?: "desktop").build())
            .setMediaMetadata(metadata)
            .setIsSeekable(now.canSeek)
            .setIsDynamic(now.isRadio)
            .apply {
                if (now.durationSeconds > 0) setDurationUs((now.durationSeconds * 1_000_000).toLong())
                if (now.isRadio) setLiveConfiguration(MediaItem.LiveConfiguration.UNSET)
            }
            .build()
        val positionMs = (now.positionSeconds * 1000).toLong()
        return builder
            .setPlaylist(listOf(item))
            .setCurrentMediaItemIndex(0)
            .setPlaybackState(if (now.buffering) Player.STATE_BUFFERING else Player.STATE_READY)
            .setPlayWhenReady(now.playing, Player.PLAY_WHEN_READY_CHANGE_REASON_REMOTE)
            .setContentPositionMs(
                PositionSupplier.getExtrapolating(positionMs, if (now.playing && !now.buffering) 1f else 0f),
            )
            .build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        actions.send(if (playWhenReady) "play" else "pause")
        nowPlaying = nowPlaying.copy(playing = playWhenReady)
        return Futures.immediateVoidFuture()
    }

    override fun handleSeek(mediaItemIndex: Int, positionMs: Long, seekCommand: Int): ListenableFuture<*> {
        if (positionMs != C.TIME_UNSET && nowPlaying.canSeek) {
            val seconds = positionMs.coerceAtLeast(0) / 1000.0
            actions.send("seek", seconds)
            nowPlaying = nowPlaying.copy(positionSeconds = seconds)
        }
        return Futures.immediateVoidFuture()
    }

    override fun handleSetDeviceVolume(deviceVolume: Int, flags: Int): ListenableFuture<*> =
        sendVolume(deviceVolume)

    override fun handleIncreaseDeviceVolume(flags: Int): ListenableFuture<*> =
        sendVolume((deviceVolume) + 1)

    override fun handleDecreaseDeviceVolume(flags: Int): ListenableFuture<*> =
        sendVolume((deviceVolume) - 1)

    override fun handleSetDeviceMuted(muted: Boolean, flags: Int): ListenableFuture<*> =
        // The desktop has no mute of its own; the remote page's mute button
        // sets 0 as well.
        if (muted) sendVolume(0) else Futures.immediateVoidFuture()

    private fun sendVolume(steps: Int): ListenableFuture<*> {
        val clamped = steps.coerceIn(0, VOLUME_STEPS)
        heldVolumeSteps = clamped
        heldUntil = SystemClock.elapsedRealtime() + VOLUME_HOLD_MS
        actions.setVolume(clamped.toDouble() / VOLUME_STEPS)
        return Futures.immediateVoidFuture()
    }

    /** Next and previous are the desktop's queue, not this player's
     * one-item playlist - and SimpleBasePlayer's own are final. */
    class Controls(private val desktop: DesktopPlayer) : ForwardingPlayer(desktop) {
        override fun seekToNext() = skip("next")

        override fun seekToNextMediaItem() = skip("next")

        override fun seekToPrevious() = skip("previous")

        override fun seekToPreviousMediaItem() = skip("previous")

        private fun skip(type: String) {
            if (desktop.nowPlaying.canSkip) desktop.actions.send(type)
        }
    }

    companion object {
        /** 5 % a key press. Android steps a remote device one unit at a time,
         * and at 0-100 a press would hardly be heard. */
        const val VOLUME_STEPS = 20
        private const val VOLUME_HOLD_MS = 2_000L

        private val DEVICE_INFO = DeviceInfo.Builder(DeviceInfo.PLAYBACK_TYPE_REMOTE)
            .setMinVolume(0)
            .setMaxVolume(VOLUME_STEPS)
            .build()

        fun stepsOf(percent: Int?): Int? = percent?.let { (it * VOLUME_STEPS / 100.0).roundToInt() }

        fun commandsFor(now: DesktopNowPlaying): Player.Commands {
            val builder = Player.Commands.Builder()
            if (now.hasMedia) {
                builder.addAll(
                    Player.COMMAND_PLAY_PAUSE,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM,
                    Player.COMMAND_GET_METADATA,
                    Player.COMMAND_GET_TIMELINE,
                )
                if (now.canSeek) builder.add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
                if (now.canSkip) {
                    builder.addAll(
                        Player.COMMAND_SEEK_TO_NEXT,
                        Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                        Player.COMMAND_SEEK_TO_PREVIOUS,
                        Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
                    )
                }
            }
            builder.add(Player.COMMAND_GET_DEVICE_VOLUME)
            if (now.volumePercent != null) {
                builder.addAll(
                    Player.COMMAND_SET_DEVICE_VOLUME,
                    Player.COMMAND_SET_DEVICE_VOLUME_WITH_FLAGS,
                    Player.COMMAND_ADJUST_DEVICE_VOLUME,
                    Player.COMMAND_ADJUST_DEVICE_VOLUME_WITH_FLAGS,
                )
            }
            return builder.build()
        }
    }
}
