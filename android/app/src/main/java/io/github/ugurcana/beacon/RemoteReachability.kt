package io.github.ugurcana.beacon

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException

/**
 * Asks a desktop's own backend whether it is serving the remote page at
 * [base] - the one check that tells "this is the right machine" apart from
 * "something answered". The body is never read: the status and the
 * content type are what say whether the page is there, and downloading it
 * to prove it would be a copy of bytes the WebView is about to fetch
 * anyway.
 *
 * A plain thread rather than an executor: pairing happens a handful of
 * times in an install, and a thread that ends with the check cannot outlive
 * the activity.
 */
class RemoteReachability(private val context: Context) {
    fun check(base: String, done: (String?) -> Unit) {
        Thread {
            val failure = probe(base)
            Handler(Looper.getMainLooper()).post { done(failure) }
        }.start()
    }

    private fun probe(base: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = URL(base).openConnection() as HttpURLConnection
            connection.connectTimeout = TIMEOUT_MS
            connection.readTimeout = TIMEOUT_MS
            connection.instanceFollowRedirects = true
            connection.setRequestProperty("Accept", "text/html")
            when (val status = connection.responseCode) {
                in 200..299 -> {
                    val type = connection.contentType.orEmpty().lowercase()
                    if (type.contains("text/html")) null else notRemote()
                }

                in 400..499 -> context.getString(R.string.remote_disabled)
                else -> context.getString(R.string.http_error, status)
            }
        } catch (_: SSLHandshakeException) {
            context.getString(R.string.tls_error)
        } catch (_: SSLException) {
            context.getString(R.string.tls_error)
        } catch (_: UnknownHostException) {
            context.getString(R.string.remote_unreachable)
        } catch (_: IOException) {
            context.getString(R.string.remote_unreachable)
        } catch (_: Exception) {
            notRemote()
        } finally {
            connection?.disconnect()
        }
    }

    private fun notRemote(): String = context.getString(R.string.remote_not_remote)

    private companion object {
        const val TIMEOUT_MS = 5_000
    }
}
