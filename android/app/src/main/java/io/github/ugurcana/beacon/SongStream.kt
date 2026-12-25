package io.github.ugurcana.beacon

import java.net.URI
import java.net.URLDecoder
import java.util.Locale

/**
 * What a stream URL from the page is, as far as keeping its audio goes: a
 * song is the same song whatever login token or session the URL carries.
 * Null from [of] for everything else (radio, HLS), which is never kept.
 */
data class SongStream(
    val cacheKey: String,
    /**
     * Encoded by the server while it is sent: no length, and the bytes
     * cannot be asked for again from the middle (connect answers 416). It
     * is picked up by time instead, through the URL's `start`.
     */
    val isTranscode: Boolean,
) {
    companion object {
        private const val TRANSCODE = "/stream/local/"
        private const val ORIGINAL = "/rest/stream.view"

        fun of(url: String): SongStream? {
            val uri = parse(url) ?: return null
            val origin = ServerAddresses.originOf(url) ?: return null
            val path = uri.rawPath ?: return null
            val query = queryOf(uri)
            if (path.endsWith(ORIGINAL)) {
                val id = query["id"]?.takeIf { it.isNotEmpty() } ?: return null
                return SongStream("$origin$path?id=$id", isTranscode = false)
            }
            val at = path.indexOf(TRANSCODE)
            if (at < 0) return null
            val id = path.substring(at + TRANSCODE.length)
            // Anything deeper is the HLS playlist or one of its segments.
            if (id.isEmpty() || '/' in id) return null
            val start = query["start"]?.toDoubleOrNull() ?: return null
            val key = "$origin$path?fmt=${query["fmt"]}&br=${query["br"]}&start=${format(start)}"
            return SongStream(key, isTranscode = true)
        }

        fun startOf(url: String): Double =
            parse(url)?.let { queryOf(it)["start"]?.toDoubleOrNull() } ?: 0.0

        /** The same transcode, beginning at another second. */
        fun withStart(url: String, seconds: Double): String =
            url.replace(Regex("([?&]start=)[^&]*")) { it.groupValues[1] + format(seconds) }

        private fun format(seconds: Double) = String.format(Locale.ROOT, "%.3f", seconds)

        private fun parse(url: String): URI? = try {
            URI(url)
        } catch (_: Exception) {
            null
        }

        private fun queryOf(uri: URI): Map<String, String> =
            uri.rawQuery.orEmpty().split('&').filter { '=' in it }.associate {
                it.substringBefore('=') to URLDecoder.decode(it.substringAfter('='), "UTF-8")
            }
    }
}
