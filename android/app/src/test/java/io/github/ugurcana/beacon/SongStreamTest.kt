package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SongStreamTest {
    private val server = "http://192.168.1.10:7070/api"

    @Test
    fun `a song keeps its key when the login token changes`() {
        val before = SongStream.of("$server/rest/stream.view?u=me&t=aa&s=bb&f=json&token=one&session=x&id=song%201")
        val after = SongStream.of("$server/rest/stream.view?u=me&t=cc&s=dd&f=json&token=two&session=y&id=song%201")
        assertEquals(before, after)
        assertFalse(before!!.isTranscode)
        assertFalse(before.cacheKey.contains("token"))
    }

    @Test
    fun `songs, servers and qualities are kept apart`() {
        val keys = listOf(
            "$server/rest/stream.view?id=1",
            "$server/rest/stream.view?id=2",
            "http://192.168.1.11:7070/api/rest/stream.view?id=1",
            "$server/stream/local/1?fmt=aac&br=192&start=0.000",
            "$server/stream/local/2?fmt=aac&br=192&start=0.000",
            "$server/stream/local/1?fmt=aac&br=128&start=0.000",
            "$server/stream/local/1?fmt=aac&br=192&start=30.000",
        ).map { SongStream.of(it)!!.cacheKey }
        assertEquals(keys.size, keys.toSet().size)
    }

    @Test
    fun `radio and HLS are not songs`() {
        assertNull(SongStream.of("$server/stream/radio-local?url=http%3A%2F%2Fa%2Fstream&token=x"))
        assertNull(SongStream.of("https://radio.example.org/live.mp3"))
        assertNull(SongStream.of("$server/stream/local/1/hls/index.m3u8?fmt=aac&br=192&start=0.000"))
        assertNull(SongStream.of("not a url"))
    }

    @Test
    fun `a transcode is asked for again from another second`() {
        val url = "$server/stream/local/1?token=x&fmt=aac&br=192&start=12.500"
        assertTrue(SongStream.of(url)!!.isTranscode)
        assertEquals(12.5, SongStream.startOf(url), 0.0)
        val later = SongStream.withStart(url, 95.25)
        assertEquals("$server/stream/local/1?token=x&fmt=aac&br=192&start=95.250", later)
        assertNotEquals(SongStream.of(url), SongStream.of(later))
    }
}
