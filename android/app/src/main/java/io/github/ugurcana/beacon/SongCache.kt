package io.github.ugurcana.beacon

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import java.io.File

/**
 * Songs kept on the phone: what was played and what plays next, so a lost
 * connection is heard only once those run out. In the cache folder, so
 * Android may take the space back; the longest unused go first.
 */
@OptIn(UnstableApi::class)
class SongCache private constructor(context: Context) {
    private val cache = SimpleCache(
        File(context.cacheDir, "songs"),
        LeastRecentlyUsedCacheEvictor(MAX_BYTES),
        StandaloneDatabaseProvider(context),
    )
    private val plain = DefaultDataSource.Factory(context)
    private val cached = CacheDataSource.Factory()
        .setCache(cache)
        .setCacheKeyFactory(
            CacheKeyFactory { spec -> SongStream.of(spec.uri.toString())?.cacheKey ?: spec.uri.toString() },
        )
        .setUpstreamDataSourceFactory(
            DefaultHttpDataSource.Factory()
                // A media server reports an error as a 200 with JSON, which
                // must not be kept as the song.
                .setContentTypePredicate { type -> type == null || !type.contains("json") && !type.startsWith("text/") },
        )
        // A full disk must not stop the music.
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)

    /** Reads for the player: songs through the cache, the rest around it. */
    val playbackSource = DataSource.Factory { RoutingDataSource() }

    fun isComplete(song: SongStream): Boolean {
        val length = ContentMetadata.getContentLength(cache.getContentMetadata(song.cacheKey))
        return length != C.LENGTH_UNSET.toLong() && cache.isCached(song.cacheKey, 0, length)
    }

    /** To be run on a worker thread: [CacheWriter.cache] blocks. */
    fun writer(url: String): CacheWriter =
        CacheWriter(cached.createDataSourceForDownloading(), DataSpec(Uri.parse(url)), null, null)

    fun remove(song: SongStream) = cache.removeResource(song.cacheKey)

    private inner class RoutingDataSource : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var current: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listeners += transferListener
        }

        override fun open(dataSpec: DataSpec): Long {
            val song = SongStream.of(dataSpec.uri.toString())
            // A transcode only as a whole: the rest of half a one is a
            // different encode (see SongStream.isTranscode).
            val useCache = song != null && (!song.isTranscode || isComplete(song))
            val source = if (useCache) cached.createDataSource() else plain.createDataSource()
            listeners.forEach(source::addTransferListener)
            current = source
            return source.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            current!!.read(buffer, offset, length)

        override fun getUri(): Uri? = current?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            current?.responseHeaders ?: emptyMap()

        override fun close() {
            val source = current
            current = null
            source?.close()
        }
    }

    companion object {
        private const val MAX_BYTES = 512L * 1024 * 1024

        // One per process: SimpleCache refuses a second one on its folder.
        @Volatile
        private var instance: SongCache? = null

        fun get(context: Context): SongCache = instance ?: synchronized(this) {
            instance ?: SongCache(context.applicationContext).also { instance = it }
        }
    }
}
