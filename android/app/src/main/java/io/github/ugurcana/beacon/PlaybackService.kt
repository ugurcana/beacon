package io.github.ugurcana.beacon

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionCommands
import androidx.media3.session.SessionError
import androidx.media3.session.SessionResult
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Beacon's native player. The page owns the queue and decides what plays
 * next; this service keeps that page's audio alive with the screen off and
 * turns the lock screen, notification, headset and Bluetooth buttons back
 * into events for it.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {
    private lateinit var player: ExoPlayer
    private lateinit var songCache: SongCache
    private lateinit var preloader: SongPreloader
    private lateinit var session: MediaSession
    private lateinit var routingPlayer: RoutingPlayer
    private lateinit var serverPreferences: ServerPreferences
    private lateinit var remotePreferences: RemotePreferences
    private lateinit var desktopPasswords: DesktopPasswordStore

    // The paired desktop, shown in the same session while the phone itself
    // is not playing (see SessionTargets).
    private lateinit var desktopPlayer: DesktopPlayer
    private lateinit var desktopControls: DesktopPlayer.Controls
    private var desktopLink: DesktopLink? = null
    private var desktopOrigin: String? = null
    private var desktopPassword: String? = null
    private var desktopArtworkPath: String? = null
    // When the desktop last played, or was last sent a command from here.
    private var desktopActiveAt = 0L
    private var target = SessionTarget.PHONE

    private val mainHandler = Handler(Looper.getMainLooper())
    private val artworkExecutor = Executors.newSingleThreadExecutor()
    private val artworkLock = Any()

    private var hasNext = false
    private var hasPrevious = false
    private var canSeek = false
    private var currentIsLive = false
    private var hasStarted = false
    private var ended = false
    private var failed = false

    // A pause the page asked for is not an "external" pause, and must not
    // fire onExternalPause in the store.
    private var jsPausePending = false

    private var reconnectAttempts = 0
    private var reconnecting = false

    // When the player last ran dry while it should be playing, 0 otherwise.
    private var outageSince = 0L

    /** How far into what the page loaded the player's own clock starts: a
     * transcode picked up after a lost connection is a new stream from
     * that second (see resumeTranscode()), which the page never hears of. */
    private var clockOffsetMs = 0L

    private var lastDurationMs = C.TIME_UNSET
    private var lastBufferedEndMs = -1L

    private var volume = 1.0
    private var replayGain = 1.0

    private var metadataJson = ""
    private var metadata = JSONObject()
    private var artworkUrl: String? = null
    private var artworkData: ByteArray? = null

    /** The playing song's heart in the notification: null when there is
     * none to show (a station, a server without favorites). The page sends
     * it with the metadata. */
    private var favorite: Boolean? = null

    override fun onCreate() {
        super.onCreate()
        serverPreferences = ServerPreferences(this)
        remotePreferences = RemotePreferences(this)
        desktopPasswords = DesktopPasswordStore(this)

        songCache = SongCache.get(this)
        preloader = SongPreloader(songCache)
        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(
                DefaultMediaSourceFactory(songCache.playbackSource)
                    .setLoadErrorHandlingPolicy(StreamRetryPolicy()),
            )
            .setLoadControl(wholeSongLoadControl())
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                    .build(),
                /* handleAudioFocus = */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .build()
        // Streaming with the screen off needs both the wake and Wi-Fi lock.
        player.setWakeMode(C.WAKE_MODE_NETWORK)

        routingPlayer = RoutingPlayer(player)
        desktopPlayer = DesktopPlayer(desktopActions)
        desktopControls = DesktopPlayer.Controls(desktopPlayer)
        session = MediaSession.Builder(this, routingPlayer)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this,
                    0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                ),
            )
            .setCallback(sessionCallback)
            .build()
        player.addListener(playerListener)
        // Normally done on the first controller's connect (see
        // MainActivity.connectToPlayer()); added here as well so the
        // notification never depends on which side starts first.
        addSession(session)

        instance = this
        mainHandler.post(ticker)
        refreshDesktopLink()
        mainHandler.postDelayed(desktopCheck, DESKTOP_CHECK_INTERVAL_MS)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession = session

    override fun onDestroy() {
        if (instance === this) instance = null
        mainHandler.removeCallbacksAndMessages(null)
        desktopLink?.release()
        desktopLink = null
        artworkExecutor.shutdownNow()
        player.removeListener(playerListener)
        preloader.release()
        session.release()
        player.release()
        desktopPlayer.release()
        super.onDestroy()
    }

    fun isPlayingNow(): Boolean = if (::player.isInitialized) player.isPlaying else false

    /** The whole song as fast as it comes, instead of ExoPlayer's 50 s, up
     * to what fits in memory. Longer files go on loading as they play. */
    private fun wholeSongLoadControl(): DefaultLoadControl {
        val bytes = minOf(MAX_BUFFER_BYTES, Runtime.getRuntime().maxMemory() / 4).toInt()
        return DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                BUFFER_AHEAD_MS,
                BUFFER_AHEAD_MS,
                DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_MS,
                DefaultLoadControl.DEFAULT_BUFFER_FOR_PLAYBACK_AFTER_REBUFFER_MS,
            )
            .setTargetBufferBytes(bytes)
            .setPrioritizeTimeOverSizeThresholds(false)
            .build()
    }

    /** The stream URLs of the songs that play next, soonest first. */
    fun preload(json: String) {
        val urls = try {
            JSONArray(json).let { list -> List(list.length()) { list.getString(it) } }
        } catch (error: Exception) {
            Log.w(TAG, "Ignoring a malformed preload list", error)
            return
        }
        val server = serverPreferences.load() ?: return
        onMain { preloader.setUpcoming(urls.filter { ServerAddresses.isSameOrigin(server, it) }) }
    }

    private fun updatePreloading() {
        preloader.setAllowed(
            !currentIsLive && !player.isLoading && player.playbackState == Player.STATE_READY,
        )
    }

    fun load(url: String, startPositionSeconds: Double, isLive: Boolean, isHls: Boolean) {
        onMain {
            preloader.setAllowed(false)
            outageSince = 0L
            clockOffsetMs = 0L
            ended = false
            failed = false
            hasStarted = false
            reconnecting = false
            reconnectAttempts = 0
            jsPausePending = true
            currentIsLive = isLive
            lastDurationMs = C.TIME_UNSET
            lastBufferedEndMs = -1L

            player.stop()
            player.clearMediaItems()
            val item = MediaItem.Builder()
                .setUri(url)
                .setMediaId(url)
                .apply { if (isHls) setMimeType(MimeTypes.APPLICATION_M3U8) }
                .setMediaMetadata(buildMetadata())
                .build()
            player.setMediaItem(item, secondsToMillis(startPositionSeconds))
            player.playWhenReady = false
            player.prepare()
        }
    }

    fun play() {
        onMain {
            jsPausePending = false
            ended = false
            if (player.playbackState == Player.STATE_IDLE && player.mediaItemCount > 0) {
                failed = false
                player.prepare()
            }
            player.play()
        }
    }

    fun pause() {
        onMain {
            jsPausePending = true
            player.pause()
        }
    }

    fun stop() {
        onMain {
            jsPausePending = true
            ended = false
            failed = false
            hasStarted = false
            reconnecting = false
            reconnectAttempts = 0
            outageSince = 0L
            player.stop()
            player.clearMediaItems()
            lastDurationMs = C.TIME_UNSET
            lastBufferedEndMs = -1L
        }
    }

    fun seek(seconds: Double) {
        onMain { player.seekTo((secondsToMillis(seconds) - clockOffsetMs).coerceAtLeast(0)) }
    }

    fun setVolume(value: Double) {
        onMain {
            volume = value.coerceIn(0.0, 1.0)
            applyVolume()
        }
    }

    fun setReplayGain(multiplier: Double) {
        onMain {
            replayGain = multiplier.coerceAtLeast(0.0)
            applyVolume()
        }
    }

    fun setMetadata(json: String) {
        onMain {
            if (json == metadataJson) return@onMain
            metadataJson = json
            metadata = try {
                if (json.isBlank()) JSONObject() else JSONObject(json)
            } catch (error: Exception) {
                Log.w(TAG, "Ignoring malformed metadata", error)
                JSONObject()
            }
            val url = metadata.optString("artworkUrl").takeIf { it.isNotBlank() }
                ?.let { resolveArtworkUrl(it) }
            favorite = if (metadata.has("favorite") && !metadata.isNull("favorite")) {
                metadata.optBoolean("favorite")
            } else {
                null
            }
            publishFavoriteButton()
            if (url != artworkUrl) {
                artworkUrl = url
                synchronized(artworkLock) { artworkData = null }
                if (url != null) loadArtwork(url)
            }
            applyMetadata()
        }
    }

    fun setAvailableCommands(json: String) {
        onMain {
            val commands = try {
                JSONObject(json)
            } catch (error: Exception) {
                Log.w(TAG, "Ignoring malformed available commands", error)
                return@onMain
            }
            hasNext = commands.optBoolean("next", hasNext)
            hasPrevious = commands.optBoolean("previous", hasPrevious)
            canSeek = commands.optBoolean("seek", canSeek)
            publishAvailableCommands()
        }
    }

    fun stateJson(): String = onMainSync {
        val durationMs = player.duration
        BridgeJson.state(
            PlaybackSnapshot(
                positionSeconds = seconds(clockOffsetMs + player.currentPosition),
                durationSeconds = if (durationMs == C.TIME_UNSET || durationMs <= 0) {
                    0.0
                } else {
                    seconds(clockOffsetMs + durationMs)
                },
                bufferedAheadSeconds = seconds(
                    (player.bufferedPosition - player.currentPosition).coerceAtLeast(0),
                ),
                isPlaying = player.isPlaying,
                isEnded = player.playbackState == Player.STATE_ENDED,
                failed = player.playerError != null,
            ),
        )
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!::player.isInitialized) return
            if (player.isPlaying) {
                BridgeHub.emit(BridgeJson.timeUpdate(seconds(clockOffsetMs + player.currentPosition)))
            }
            emitBufferedIfChanged()
            emitDurationIfChanged()
            giveUpAfterLongOutage()
            mainHandler.postDelayed(this, PROGRESS_INTERVAL_MS)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            updateTarget()
            if (isPlaying) {
                hasStarted = true
                reconnectAttempts = 0
                if (reconnecting) {
                    reconnecting = false
                    BridgeHub.emit(BridgeJson.reconnecting(false))
                }
                BridgeHub.emit(BridgeJson.playing())
                return
            }
            // Not a pause: the track ended, the source failed, or a new one
            // is being prepared.
            if (player.playbackState == Player.STATE_ENDED) return
            if (player.playerError != null) return
            // Run dry, not paused: it goes on by itself once there is more.
            // Told as a pause, the page stopped a station for good and
            // showed a song as paused.
            if (player.playbackState == Player.STATE_BUFFERING && player.playWhenReady) return
            val external = !jsPausePending
            jsPausePending = false
            BridgeHub.emit(BridgeJson.paused(external))
        }

        /** A pause while the player had run dry changes nothing about
         * isPlaying, so onIsPlayingChanged() never hears of it. */
        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            updateOutage()
            if (playWhenReady || player.playbackState != Player.STATE_BUFFERING) return
            val external = !jsPausePending
            jsPausePending = false
            BridgeHub.emit(BridgeJson.paused(external))
        }

        override fun onIsLoadingChanged(isLoading: Boolean) {
            updatePreloading()
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            updateOutage()
            updatePreloading()
            when (playbackState) {
                Player.STATE_ENDED -> {
                    ended = true
                    BridgeHub.emit(BridgeJson.ended())
                }

                Player.STATE_BUFFERING -> {
                    if (currentIsLive && hasStarted && player.playWhenReady && !reconnecting) {
                        reconnecting = true
                        BridgeHub.emit(BridgeJson.reconnecting(true))
                    }
                }

                Player.STATE_READY -> {
                    reconnectAttempts = 0
                    if (reconnecting) {
                        reconnecting = false
                        BridgeHub.emit(BridgeJson.reconnecting(false))
                    }
                }

                else -> Unit
            }
        }

        override fun onPlayerError(error: PlaybackException) {
            handlePlayerError(error)
        }
    }

    private fun updateOutage() {
        val dry = player.playbackState == Player.STATE_BUFFERING ||
            player.playbackState == Player.STATE_IDLE && player.playerError != null && !failed
        if (!dry || !player.playWhenReady) {
            outageSince = 0L
        } else if (outageSince == 0L) {
            outageSince = SystemClock.elapsedRealtime()
        }
    }

    /** Waiting for the network keeps the phone awake, so not for long.
     * Play picks the song up where it stopped. */
    private fun giveUpAfterLongOutage() {
        if (outageSince == 0L || SystemClock.elapsedRealtime() - outageSince < OUTAGE_LIMIT_MS) return
        player.stop()
        fail("The connection was away for too long")
    }

    /** Lost connections mostly never get here: StreamRetryPolicy keeps the
     * player buffering through them. What is left is a stream that has to be
     * asked for anew, and real failures. */
    private fun handlePlayerError(error: PlaybackException) {
        Log.w(TAG, "Playback error: ${error.errorCodeName}", error)
        updateOutage()
        val cause = error.cause
        val temporary = error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW ||
            cause is IOException && error.errorCode in IO_ERROR_CODES && StreamRetryPolicy.isTemporary(cause)
        if (!temporary || player.mediaItemCount == 0) {
            fail(error.message ?: "Playback error")
            return
        }
        reconnectAttempts++
        if (!reconnecting) {
            reconnecting = true
            BridgeHub.emit(BridgeJson.reconnecting(true))
        }
        mainHandler.postDelayed({
            // Something else was loaded, or it was stopped, meanwhile.
            if (failed || player.playerError !== error) return@postDelayed
            if (error.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                player.seekToDefaultPosition()
            }
            resumeTranscode()
            player.prepare()
        }, StreamRetryPolicy.delayFor(reconnectAttempts))
    }

    private fun resumeTranscode() {
        val item = player.getMediaItemAt(0)
        val url = item.localConfiguration?.uri?.toString() ?: return
        if (SongStream.of(url)?.isTranscode != true) return
        val heardMs = player.currentPosition.coerceAtLeast(0)
        val from = SongStream.withStart(url, SongStream.startOf(url) + seconds(heardMs))
        clockOffsetMs += heardMs
        player.setMediaItem(item.buildUpon().setUri(from).setMediaId(from).build(), 0L)
    }

    private fun fail(message: String) {
        failed = true
        outageSince = 0L
        reconnecting = false
        BridgeHub.emit(BridgeJson.reconnecting(false))
        BridgeHub.emit(BridgeJson.error(message))
    }

    private fun emitBufferedIfChanged() {
        if (player.playbackState == Player.STATE_IDLE) return
        val endMs = player.bufferedPosition.coerceAtLeast(0)
        if (endMs == lastBufferedEndMs) return
        lastBufferedEndMs = endMs
        BridgeHub.emit(BridgeJson.buffered(seconds(clockOffsetMs + endMs)))
    }

    private fun emitDurationIfChanged() {
        val durationMs = player.duration
        if (durationMs == lastDurationMs) return
        if (durationMs == C.TIME_UNSET || durationMs <= 0) return
        lastDurationMs = durationMs
        BridgeHub.emit(BridgeJson.durationChange(seconds(clockOffsetMs + durationMs)))
    }

    private fun applyVolume() {
        if (!::player.isInitialized) return
        player.volume = (volume * replayGain).coerceIn(0.0, 1.0).toFloat()
    }

    private fun buildMetadata(): MediaMetadata {
        val builder = MediaMetadata.Builder()
            .setIsPlayable(true)
            .setIsBrowsable(false)
        text("title")?.let(builder::setTitle)
        text("artist")?.let(builder::setArtist)
        text("album")?.let(builder::setAlbumTitle)

        val duration = metadata.optDouble("duration", 0.0)
        if (duration.isFinite() && duration > 0) builder.setDurationMs(secondsToMillis(duration))
        builder.setExtras(Bundle().apply { putBoolean("isLive", metadata.optBoolean("isLive")) })

        synchronized(artworkLock) {
            artworkData?.let {
                builder.setArtworkData(it, MediaMetadata.PICTURE_TYPE_FRONT_COVER)
            }
        }
        return builder.build()
    }

    private fun applyMetadata() {
        if (player.mediaItemCount == 0) return
        player.replaceMediaItem(0, player.getMediaItemAt(0).buildUpon().setMediaMetadata(buildMetadata()).build())
    }

    private fun text(key: String): String? = metadata.optString(key).takeIf { it.isNotBlank() }

    private fun resolveArtworkUrl(raw: String): String? {
        val server = serverPreferences.load() ?: return null
        return try {
            val resolved = URI(server).resolve(raw).toString()
            resolved.takeIf { ServerAddresses.isSameOrigin(server, it) }
        } catch (_: Exception) {
            null
        }
    }

    private fun loadArtwork(url: String) {
        artworkExecutor.execute {
            val bytes = fetchArtwork(url)
            mainHandler.post {
                if (artworkUrl != url) return@post
                synchronized(artworkLock) { artworkData = bytes }
                applyMetadata()
            }
        }
    }

    private fun fetchArtwork(url: String, password: String? = null): ByteArray? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            password?.let { connection.setRequestProperty("X-Remote-Password", it) }
            connection.connectTimeout = 5000
            connection.readTimeout = 8000
            // A redirect would carry the desktop's password along with it.
            connection.instanceFollowRedirects = password == null
            connection.setRequestProperty("Accept", "image/*")
            if (connection.responseCode !in 200..299) return null
            if (connection.contentLengthLong > MAX_ARTWORK_BYTES) return null
            // Read at most one byte past the cap, so an oversized image with
            // no (or a false) Content-Length is refused without buffering it.
            val body = connection.inputStream.use { input ->
                val buffer = java.io.ByteArrayOutputStream()
                val chunk = ByteArray(16 * 1024)
                while (buffer.size() <= MAX_ARTWORK_BYTES) {
                    val read = input.read(chunk)
                    if (read < 0) break
                    buffer.write(chunk, 0, read)
                }
                buffer.toByteArray()
            }
            body.takeIf { it.size <= MAX_ARTWORK_BYTES }
        } catch (error: Exception) {
            Log.w(TAG, "Could not load artwork", error)
            null
        } finally {
            connection?.disconnect()
        }
    }

    private fun publishAvailableCommands() {
        if (!::session.isInitialized) return
        val commands = availableCommands()
        for (controller in session.connectedControllers) {
            if (!controller.isTrusted) continue
            // Untrusted controllers keep the read-only command set they
            // connected with; this only has to reach the notification,
            // lock screen and headset, which are trusted.
            session.setAvailableCommands(controller, sessionCommands(), commands)
        }
    }

    private val sessionCallback = object : MediaSession.Callback {
        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            // The heart is for the notification, lock screen and the
            // system's own controllers; any other app gets the defaults.
            if (!controller.isTrusted && !session.isMediaNotificationController(controller)) {
                return super.onConnect(session, controller)
            }
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session)
                .setAvailableSessionCommands(sessionCommands())
                .setAvailablePlayerCommands(availableCommands())
                .setMediaButtonPreferences(favoriteButtons())
                .build()
        }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == FAVORITE_ACTION && target == SessionTarget.DESKTOP) {
                return toggleDesktopFavorite()
            }
            val current = favorite
            // Without the page there is nobody to tell the server.
            if (customCommand.customAction != FAVORITE_ACTION || current == null ||
                !BridgeHub.isAvailable()
            ) {
                return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
            }
            // Flipped here at once; the page confirms it (or puts it back)
            // with its next metadata.
            favorite = !current
            publishFavoriteButton()
            BridgeHub.emit(BridgeJson.remote(RemoteCommand(RemoteAction.Favorite)))
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }
    }

    private fun sessionCommands(): SessionCommands =
        MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
            .add(favoriteCommand)
            .build()

    private fun shownFavorite(): Boolean? =
        if (target == SessionTarget.DESKTOP) desktopPlayer.current.favorite else favorite

    private fun favoriteButtons(): List<CommandButton> {
        val starred = shownFavorite() ?: return emptyList()
        return listOf(
            CommandButton.Builder(
                if (starred) CommandButton.ICON_HEART_FILLED else CommandButton.ICON_HEART_UNFILLED,
            )
                .setDisplayName(getString(if (starred) R.string.remove_favorite else R.string.add_favorite))
                .setSessionCommand(favoriteCommand)
                .build(),
        )
    }

    private var publishedFavorite: Boolean? = null
    private var favoritePublished = false

    private fun publishFavoriteButton() {
        if (!::session.isInitialized) return
        val shown = shownFavorite()
        if (favoritePublished && publishedFavorite == shown) return
        favoritePublished = true
        publishedFavorite = shown
        session.setMediaButtonPreferences(favoriteButtons())
    }

    private fun availableCommands(): Player.Commands {
        if (target == SessionTarget.DESKTOP) return DesktopPlayer.commandsFor(desktopPlayer.current)
        val base = if (::player.isInitialized) player.availableCommands else Player.Commands.EMPTY
        val builder = Player.Commands.Builder().addAll(base)
        builder.removeAll(
            Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
        )
        if (canSeek) builder.add(Player.COMMAND_SEEK_IN_CURRENT_MEDIA_ITEM)
        if (hasNext) {
            builder.add(Player.COMMAND_SEEK_TO_NEXT)
            builder.add(Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
        }
        if (hasPrevious) {
            builder.add(Player.COMMAND_SEEK_TO_PREVIOUS)
            builder.add(Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
        }
        return builder.build()
    }

    // ── The paired desktop ───────────────────────────────────────────────

    private val desktopActions = object : DesktopPlayer.Actions {
        override fun send(type: String, positionSeconds: Double?) {
            val link = ensureDesktopLink() ?: return
            val payload = JSONObject()
            if (positionSeconds != null) payload.put("position", positionSeconds)
            link.command(type, payload)
            noteDesktopCommand()
        }

        override fun setVolume(fraction: Double) {
            ensureDesktopLink()?.volume(fraction) ?: return
            noteDesktopCommand()
        }
    }

    /** A button pressed here keeps the stream on (or brings it back) to
     * show what the press did - the state was already changed to match,
     * without a snapshot, so showDesktop() never saw it. */
    private fun noteDesktopCommand() {
        desktopActiveAt = SystemClock.elapsedRealtime()
        mainHandler.post { updateDesktopLinkRunning() }
    }

    private val desktopListener = object : DesktopLink.Listener {
        override fun onSnapshot(nowPlaying: DesktopNowPlaying) {
            showDesktop(nowPlaying)
        }

        override fun onDisconnected() {
            // A desktop that went to sleep must not stay "playing" here,
            // its clock running on; what it last played stays on show.
            val current = desktopPlayer.current
            if (current.playing) showDesktop(current.copy(playing = false))
        }

        override fun onUnauthorized() {
            // Turned off or paired anew on the desktop. The remote page
            // notices too, and the app picks up a new password from it.
            Log.i(TAG, "Desktop refused the remote password; dropping the desktop link")
            desktopPasswords.clear()
            refreshDesktopLink()
        }
    }

    private val desktopCheck = object : Runnable {
        override fun run() {
            updateDesktopLinkRunning()
            mainHandler.postDelayed(this, DESKTOP_CHECK_INTERVAL_MS)
        }
    }

    /** Re-reads the pairing: called at start, after pairing, forgetting,
     * and when the remote page hands over a new password. */
    fun refreshDesktopLink() {
        onMain {
            val base = remotePreferences.load()
            val origin = base?.let { RemoteLinks.storageOriginOf(it) }
            val password = if (origin != null) desktopPasswords.load() else null
            if (origin == desktopOrigin && password == desktopPassword) {
                updateDesktopLinkRunning()
                return@onMain
            }
            desktopLink?.release()
            desktopLink = null
            desktopOrigin = origin
            desktopPassword = password
            if (origin == null || password == null) {
                showDesktop(DesktopNowPlaying.NOTHING)
            }
            updateDesktopLinkRunning()
        }
    }

    /** The stream runs while it can matter: the app is on screen, or the
     * notification shows the desktop and it played not long ago. A phone
     * left in a pocket for the evening stops listening. */
    private fun updateDesktopLinkRunning() {
        val wanted = desktopOrigin != null && desktopPassword != null && (
            uiVisible || target == SessionTarget.DESKTOP && (
                desktopPlayer.current.playing ||
                    SystemClock.elapsedRealtime() - desktopActiveAt < DESKTOP_IDLE_LINGER_MS
                )
            )
        if (wanted) ensureDesktopLink()?.start() else desktopLink?.stop()
    }

    private fun ensureDesktopLink(): DesktopLink? {
        desktopLink?.let { return it }
        val origin = desktopOrigin ?: return null
        val password = desktopPassword ?: return null
        return DesktopLink(origin, password, desktopListener).also { desktopLink = it }
    }

    private fun showDesktop(nowPlaying: DesktopNowPlaying) {
        val before = desktopPlayer.current
        if (before.playing && !nowPlaying.playing) desktopActiveAt = SystemClock.elapsedRealtime()
        desktopPlayer.update(nowPlaying)
        if (nowPlaying.artworkPath != desktopArtworkPath) {
            desktopArtworkPath = nowPlaying.artworkPath
            desktopPlayer.setArtwork(null)
            loadDesktopArtwork(nowPlaying.artworkPath)
        }
        updateTarget()
        if (target == SessionTarget.DESKTOP) {
            if (before.hasMedia != nowPlaying.hasMedia || before.canSeek != nowPlaying.canSeek ||
                before.canSkip != nowPlaying.canSkip ||
                (before.volumePercent == null) != (nowPlaying.volumePercent == null)
            ) {
                publishAvailableCommands()
            }
            publishFavoriteButton()
        }
        updateDesktopLinkRunning()
    }

    private fun loadDesktopArtwork(path: String?) {
        val origin = desktopOrigin ?: return
        val password = desktopPassword ?: return
        if (path == null) return
        val url = try {
            URI(origin).resolve(path).toString().takeIf { ServerAddresses.isSameOrigin(origin, it) }
        } catch (_: Exception) {
            null
        } ?: return
        artworkExecutor.execute {
            val bytes = fetchArtwork(url, password)
            mainHandler.post {
                if (desktopArtworkPath == path) desktopPlayer.setArtwork(bytes)
            }
        }
    }

    private fun toggleDesktopFavorite(): ListenableFuture<SessionResult> {
        val now = desktopPlayer.current
        val starred = now.favorite
        val songId = now.songId
        val link = ensureDesktopLink()
        if (starred == null || songId == null || link == null) {
            return Futures.immediateFuture(SessionResult(SessionError.ERROR_NOT_SUPPORTED))
        }
        link.command("set-favorite", JSONObject().put("songId", songId).put("favorite", !starred))
        // Flipped at once; the desktop's next snapshot confirms it.
        desktopPlayer.update(now.copy(favorite = !starred))
        noteDesktopCommand()
        publishFavoriteButton()
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    private fun updateTarget() {
        if (!::session.isInitialized) return
        val next = SessionTargets.choose(
            current = target,
            phonePlaying = player.isPlaying || player.playWhenReady && player.mediaItemCount > 0,
            desktop = desktopPlayer.current,
        )
        if (next == target) return
        target = next
        session.player = if (next == SessionTarget.DESKTOP) desktopControls else routingPlayer
        publishAvailableCommands()
        publishFavoriteButton()
        updateDesktopLinkRunning()
    }

    private fun onMain(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) block() else mainHandler.post(block)
    }

    private fun onMainSync(block: () -> String): String {
        if (Looper.myLooper() == Looper.getMainLooper()) return block()
        var result = BridgeJson.state(PlaybackSnapshot())
        val latch = CountDownLatch(1)
        mainHandler.post {
            try {
                result = block()
            } finally {
                latch.countDown()
            }
        }
        latch.await(2, TimeUnit.SECONDS)
        return result
    }

    private fun seconds(millis: Long): Double = millis / 1000.0

    private fun secondsToMillis(seconds: Double): Long =
        if (seconds.isFinite() && seconds > 0) (seconds * 1000).toLong() else 0L

    private inner class RoutingPlayer(player: Player) : androidx.media3.common.ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands = availableCommands()

        override fun play() {
            route(RemoteAction.Play) { super.play() }
        }

        override fun pause() {
            route(RemoteAction.Pause) { super.pause() }
        }

        override fun setPlayWhenReady(playWhenReady: Boolean) {
            route(if (playWhenReady) RemoteAction.Play else RemoteAction.Pause) {
                super.setPlayWhenReady(playWhenReady)
            }
        }

        override fun seekTo(positionMs: Long) {
            route(RemoteAction.Seek, seconds(positionMs.coerceAtLeast(0))) { super.seekTo(positionMs) }
        }

        override fun seekToNext() {
            route(RemoteAction.Next) { super.seekToNext() }
        }

        override fun seekToNextMediaItem() {
            route(RemoteAction.Next) { super.seekToNextMediaItem() }
        }

        override fun seekToPrevious() {
            route(RemoteAction.Previous) { super.seekToPrevious() }
        }

        override fun seekToPreviousMediaItem() {
            route(RemoteAction.Previous) { super.seekToPreviousMediaItem() }
        }

        private fun route(
            action: RemoteAction,
            positionSeconds: Double? = null,
            fallback: () -> Unit,
        ) {
            RemoteCommandRouter.route(
                action = action,
                positionSeconds = positionSeconds,
                jsAvailable = BridgeHub.isAvailable(),
                emit = { BridgeHub.emit(BridgeJson.remote(it)) },
                fallback = {
                    // A pause is the one command that must never become a
                    // no-op just because the page is gone.
                    if (action == RemoteAction.Pause) jsPausePending = true
                    fallback()
                },
            )
        }
    }

    companion object {
        private const val TAG = "BeaconPlayback"
        private const val PROGRESS_INTERVAL_MS = 250L
        private const val OUTAGE_LIMIT_MS = 3 * 60_000L
        private const val BUFFER_AHEAD_MS = 60 * 60_000
        private const val MAX_BUFFER_BYTES = 48L * 1024 * 1024

        // PlaybackException groups its codes by thousands: 2xxx is IO.
        private val IO_ERROR_CODES = 2000..2999
        private const val MAX_ARTWORK_BYTES = 4 * 1024 * 1024
        private const val FAVORITE_ACTION = "io.github.ugurcana.beacon.FAVORITE"
        private val favoriteCommand = SessionCommand(FAVORITE_ACTION, Bundle.EMPTY)
        private const val DESKTOP_CHECK_INTERVAL_MS = 30_000L
        private const val DESKTOP_IDLE_LINGER_MS = 10 * 60_000L

        /** Whether the app is on screen; MainActivity keeps it current. */
        @Volatile
        var uiVisible = false
            private set

        fun setUiVisible(visible: Boolean) {
            uiVisible = visible
            instance?.refreshDesktopLink()
        }

        /** After pairing, forgetting, or a new password from the page. */
        fun desktopPairingChanged() {
            instance?.refreshDesktopLink()
        }

        @Volatile
        var instance: PlaybackService? = null
            private set
    }
}
