package io.github.ugurcana.beacon

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.cache.CacheWriter
import java.io.IOException
import java.util.concurrent.Executors

/**
 * Fetches the songs that play next into the [SongCache], one at a time and
 * only while the player itself needs nothing: the song being heard always
 * has the connection to itself. Main thread only, except the fetch.
 */
@OptIn(UnstableApi::class)
class SongPreloader(private val cache: SongCache) {
    private class Job(val url: String, val song: SongStream, val writer: CacheWriter)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newSingleThreadExecutor()
    private var wanted: List<Pair<String, SongStream>> = emptyList()
    private val refused = mutableSetOf<String>()
    private var running: Job? = null
    private var allowed = false
    private var failures = 0
    private val next = Runnable { startNext() }

    fun setUpcoming(urls: List<String>) {
        wanted = urls.mapNotNull { url -> SongStream.of(url)?.let { url to it } }
        refused.clear()
        failures = 0
        running?.let { job ->
            if (wanted.none { it.second == job.song }) job.writer.cancel()
        }
        startNext()
    }

    fun setAllowed(value: Boolean) {
        if (allowed == value) return
        allowed = value
        if (value) startNext() else running?.writer?.cancel()
    }

    fun release() {
        wanted = emptyList()
        allowed = false
        mainHandler.removeCallbacksAndMessages(null)
        running?.writer?.cancel()
        executor.shutdown()
    }

    private fun startNext() {
        mainHandler.removeCallbacks(next)
        if (!allowed || running != null) return
        val (url, song) = wanted.firstOrNull {
            it.second.cacheKey !in refused && !cache.isComplete(it.second)
        } ?: return
        val job = Job(url, song, cache.writer(url))
        running = job
        executor.execute {
            val error = fetch(job)
            mainHandler.post { finished(job, error) }
        }
    }

    private fun fetch(job: Job): IOException? = try {
        // What an earlier attempt left of a transcode cannot be continued.
        if (job.song.isTranscode) cache.remove(job.song)
        job.writer.cache()
        Log.i(TAG, "Preloaded ${job.song.cacheKey}")
        null
    } catch (error: IOException) {
        if (job.song.isTranscode) cache.remove(job.song)
        error
    }

    private fun finished(job: Job, error: IOException?) {
        running = null
        if (error == null) {
            failures = 0
        } else if (!StreamRetryPolicy.isTemporary(error)) {
            Log.w(TAG, "Not preloading ${job.song.cacheKey}", error)
            refused += job.song.cacheKey
        } else if (allowed) {
            failures++
            mainHandler.postDelayed(next, StreamRetryPolicy.delayFor(failures))
            return
        }
        startNext()
    }

    private companion object {
        const val TAG = "BeaconPreload"
    }
}
