package io.github.ugurcana.beacon

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy.LoadErrorInfo
import java.io.IOException

/**
 * Keeps asking for as long as the connection is away. The player then stays
 * "buffering" instead of failing, which is what keeps the service in the
 * foreground and the phone awake enough to notice the network's return. How
 * long that may go on is PlaybackService's to decide (OUTAGE_LIMIT_MS).
 */
@OptIn(UnstableApi::class)
class StreamRetryPolicy : DefaultLoadErrorHandlingPolicy() {
    override fun getMinimumLoadableRetryCount(dataType: Int): Int = Int.MAX_VALUE

    override fun getRetryDelayMsFor(info: LoadErrorInfo): Long {
        // Half a transcode cannot be continued, and ExoPlayer would start it
        // over from the URL's own second: PlaybackService asks anew.
        val stream = SongStream.of(info.loadEventInfo.dataSpec.uri.toString())
        if (stream?.isTranscode == true && info.loadEventInfo.bytesLoaded > 0) return C.TIME_UNSET
        if (!isTemporary(info.exception)) return C.TIME_UNSET
        // Files that cannot be parsed and the like: never worth a retry.
        if (super.getRetryDelayMsFor(info) == C.TIME_UNSET) return C.TIME_UNSET
        return delayFor(info.errorCount)
    }

    companion object {
        private const val MAX_DELAY_MS = 5_000L

        fun delayFor(attempt: Int): Long = (attempt * 1_000L).coerceIn(1_000L, MAX_DELAY_MS)

        /** Whether the same request may work later. A server that answers
         * "no such song" or "not signed in" will go on saying so. */
        fun isTemporary(error: IOException): Boolean = when (error) {
            is HttpDataSource.InvalidResponseCodeException -> isTemporaryStatus(error.responseCode)
            is HttpDataSource.InvalidContentTypeException -> false
            else -> true
        }

        fun isTemporaryStatus(status: Int): Boolean =
            status == 408 || status == 429 || status in 500..599
    }
}
