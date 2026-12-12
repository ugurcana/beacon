package io.github.ugurcana.beacon

import android.os.Handler
import android.os.Looper
import android.util.Log
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * The app's own line to the paired desktop's backend, for the media
 * notification: the remote page's WebView cannot be relied on with the
 * screen off (see CLAUDE.md, "gets no network answers"), and that is when
 * the notification and the volume keys are used.
 *
 * Listens to GET /remote/events?compact=1 and sends POST /remote/command,
 * the same two endpoints the remote page uses, with the same password.
 * Callbacks arrive on the main thread.
 */
class DesktopLink(
    private val origin: String,
    private val password: String,
    private val listener: Listener,
) {
    interface Listener {
        fun onSnapshot(nowPlaying: DesktopNowPlaying)

        /** The stream is down and retrying; what was last shown is stale. */
        fun onDisconnected()

        /** 401/404: the pairing was turned off or replaced on the desktop. */
        fun onUnauthorized()
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val commandExecutor = Executors.newSingleThreadExecutor()

    // Each start() is a new generation; a loop from an earlier one sees it
    // is no longer current and ends, even if stop() and start() race it.
    @Volatile
    private var generation = 0

    @Volatile
    private var running = false

    @Volatile
    private var connection: HttpURLConnection? = null
    private var thread: Thread? = null

    // Volume keys come faster than the desktop acknowledges; only the latest
    // wish is worth sending once the one in flight is done.
    private val volumeLock = Any()
    private var pendingVolume: Double? = null
    private var volumeInFlight = false

    fun start() {
        if (running) return
        running = true
        val current = ++generation
        thread = Thread({ listenLoop(current) }, "BeaconDesktopLink").apply {
            isDaemon = true
            start()
        }
    }

    fun stop() {
        running = false
        connection?.disconnect()
        thread?.interrupt()
        thread = null
    }

    fun release() {
        stop()
        commandExecutor.shutdownNow()
    }

    fun command(type: String, payload: JSONObject = JSONObject()) {
        commandExecutor.execute { post(type, payload) }
    }

    fun volume(fraction: Double) {
        synchronized(volumeLock) {
            pendingVolume = fraction.coerceIn(0.0, 1.0)
            if (volumeInFlight) return
            volumeInFlight = true
        }
        commandExecutor.execute { drainVolume() }
    }

    private fun drainVolume() {
        while (true) {
            val next = synchronized(volumeLock) {
                val value = pendingVolume
                pendingVolume = null
                if (value == null) volumeInFlight = false
                value
            } ?: return
            post("volume", JSONObject().put("volume", next))
        }
    }

    private fun post(type: String, payload: JSONObject) {
        var http: HttpURLConnection? = null
        try {
            http = open("/remote/command")
            http.requestMethod = "POST"
            http.doOutput = true
            // The desktop answers once the command has been applied, which
            // waits on a speaker's handshake while casting.
            http.readTimeout = COMMAND_TIMEOUT_MS
            http.setRequestProperty("Content-Type", "application/json")
            val body = JSONObject().put("type", type).put("payload", payload).toString()
            http.outputStream.use { it.write(body.toByteArray()) }
            val status = http.responseCode
            if (status == 401 || status == 404) {
                mainHandler.post { listener.onUnauthorized() }
            } else if (status !in 200..299) {
                Log.w(TAG, "Desktop refused $type: HTTP $status")
            }
        } catch (error: Exception) {
            Log.w(TAG, "Could not send $type to the desktop", error)
        } finally {
            http?.disconnect()
        }
    }

    private fun isCurrent(gen: Int): Boolean = running && generation == gen

    private fun listenLoop(gen: Int) {
        var failures = 0
        while (isCurrent(gen)) {
            val outcome = try {
                listenOnce(gen) { failures = 0 }
            } catch (error: Exception) {
                if (isCurrent(gen)) Log.w(TAG, "Desktop stream dropped", error)
                Outcome.RETRY
            }
            if (!isCurrent(gen)) return
            if (outcome == Outcome.UNAUTHORIZED) {
                mainHandler.post { if (isCurrent(gen)) listener.onUnauthorized() }
                return
            }
            mainHandler.post { if (isCurrent(gen)) listener.onDisconnected() }
            failures++
            val delayMs = minOf(1L shl minOf(failures - 1, 5), 30L) * 1000L
            try {
                Thread.sleep(delayMs)
            } catch (_: InterruptedException) {
                return
            }
        }
    }

    private enum class Outcome { RETRY, UNAUTHORIZED }

    private fun listenOnce(gen: Int, onConnected: () -> Unit): Outcome {
        val http = open("/remote/events?compact=1")
        connection = http
        // stop() may have run between the check and the assignment above.
        if (!isCurrent(gen)) {
            http.disconnect()
            return Outcome.RETRY
        }
        http.setRequestProperty("Accept", "text/event-stream")
        // The backend sends a heartbeat every 15 s.
        http.readTimeout = STREAM_READ_TIMEOUT_MS
        val status = http.responseCode
        if (status == 401 || status == 404) return Outcome.UNAUTHORIZED
        if (status !in 200..299) return Outcome.RETRY
        onConnected()
        BufferedReader(InputStreamReader(http.inputStream, Charsets.UTF_8)).use { reader ->
            val data = StringBuilder()
            while (isCurrent(gen)) {
                val line = reader.readLine() ?: return Outcome.RETRY
                when {
                    line.isEmpty() -> {
                        if (data.isNotEmpty()) dispatch(gen, data.toString())
                        data.setLength(0)
                    }

                    line.startsWith("data:") -> {
                        if (data.isNotEmpty()) data.append('\n')
                        data.append(line.removePrefix("data:").removePrefix(" "))
                    }

                    else -> Unit // comments (heartbeats), retry:, event:
                }
            }
        }
        return Outcome.RETRY
    }

    private fun dispatch(gen: Int, data: String) {
        val nowPlaying = try {
            DesktopNowPlaying.parse(JSONObject(data))
        } catch (error: Exception) {
            Log.w(TAG, "Ignoring a malformed desktop snapshot", error)
            return
        }
        mainHandler.post { if (isCurrent(gen)) listener.onSnapshot(nowPlaying) }
    }

    private fun open(path: String): HttpURLConnection {
        val http = URL(origin + path).openConnection() as HttpURLConnection
        http.connectTimeout = CONNECT_TIMEOUT_MS
        http.readTimeout = CONNECT_TIMEOUT_MS
        http.instanceFollowRedirects = false
        http.setRequestProperty("X-Remote-Password", password)
        return http
    }

    private companion object {
        const val TAG = "BeaconDesktopLink"
        const val CONNECT_TIMEOUT_MS = 5_000
        const val STREAM_READ_TIMEOUT_MS = 40_000
        const val COMMAND_TIMEOUT_MS = 50_000
    }
}
