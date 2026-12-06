package io.github.ugurcana.beacon

import android.util.Log
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * GET requests made for the page, answered through the bridge's event path.
 *
 * With the screen off, Android holds back the hidden page's own network
 * responses: its requests still go out, but nothing reads the answer until
 * the screen is back on. The bridge's events do keep arriving (they are what
 * starts the next song), so a request the page needs answered in the
 * background - the radio station's current title, for the lock screen - is
 * made here instead and its answer handed back as an event.
 *
 * Only to the configured server's own origin, and only GET: this is a way
 * for Beacon's page to reach its own backend, not a general fetch.
 */
object NativeHttp {
    private const val TAG = "BeaconHttp"
    private const val CONNECT_TIMEOUT_MS = 5000
    private const val READ_TIMEOUT_MS = 10000
    private const val MAX_BODY_BYTES = 512 * 1024

    private val executor = Executors.newFixedThreadPool(2)

    fun get(id: Int, url: String, headersJson: String, server: String?) {
        if (server == null || !ServerAddresses.isSameOrigin(server, url)) {
            BridgeHub.emit(result(id, 0, ""))
            return
        }
        executor.execute { BridgeHub.emit(fetch(id, url, headersJson)) }
    }

    private fun fetch(id: Int, url: String, headersJson: String): JSONObject {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(url).openConnection() as HttpURLConnection
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            val headers = try {
                JSONObject(headersJson)
            } catch (_: Exception) {
                JSONObject()
            }
            for (name in headers.keys()) connection.setRequestProperty(name, headers.optString(name))
            val status = connection.responseCode
            val stream = if (status >= 400) connection.errorStream else connection.inputStream
            result(id, status, stream?.use(::readCapped) ?: "")
        } catch (error: Exception) {
            Log.w(TAG, "GET failed", error)
            result(id, 0, "")
        } finally {
            connection?.disconnect()
        }
    }

    private fun readCapped(input: java.io.InputStream): String {
        val buffer = ByteArrayOutputStream()
        val chunk = ByteArray(16 * 1024)
        while (buffer.size() <= MAX_BODY_BYTES) {
            val read = input.read(chunk)
            if (read < 0) break
            buffer.write(chunk, 0, read)
        }
        return if (buffer.size() > MAX_BODY_BYTES) "" else buffer.toString(Charsets.UTF_8.name())
    }

    private fun result(id: Int, status: Int, body: String): JSONObject =
        JSONObject().put("type", "httpResult").put("id", id).put("status", status).put("body", body)
}
