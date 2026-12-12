package io.github.ugurcana.beacon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopNowPlayingTest {
    private fun parse(json: String) = DesktopNowPlaying.parse(JSONObject(json))

    @Test
    fun `a song carries its title, artwork, heart and the desktop's own volume`() {
        val now = parse(
            """{"playing": true, "position": 12.5, "duration": 200, "volume": 0.4,
               "favorites_supported": true, "casting": [],
               "current_song": {"id": "s1", "title": "Song", "artist": "Artist", "album": "Album",
                                "cover_art_url": "/remote/cover-art?id=c1", "starred": true}}""",
        )

        assertTrue(now.hasMedia)
        assertTrue(now.playing)
        assertEquals("Song", now.title)
        assertEquals("/remote/cover-art?id=c1", now.artworkPath)
        assertEquals(true, now.favorite)
        assertEquals(40, now.volumePercent)
        assertTrue(now.canSeek)
        assertTrue(now.canSkip)
    }

    @Test
    fun `no heart when the server has no favorites`() {
        val now = parse("""{"favorites_supported": false, "current_song": {"id": "s1", "title": "Song"}}""")

        assertNull(now.favorite)
    }

    @Test
    fun `while casting the volume is the device's, and unknown until it is read`() {
        val casting = """[{"type": "sonos", "name": "Room A"}]"""

        assertEquals(35, parse("""{"volume": 1, "casting": $casting, "device_volume": 35}""").volumePercent)
        assertNull(parse("""{"volume": 1, "casting": $casting, "device_volume": null}""").volumePercent)
    }

    @Test
    fun `a station shows its now-playing tag and only skips inside a group`() {
        val alone = parse(
            """{"playing": true, "duration": 0,
               "radio": {"name": "Station", "now_playing": "Artist - Song", "can_skip": false}}""",
        )
        assertEquals("Artist - Song", alone.title)
        assertEquals("Station", alone.artist)
        assertTrue(alone.isRadio)
        assertFalse(alone.canSeek)
        assertFalse(alone.canSkip)

        val grouped = parse("""{"radio": {"name": "Station", "can_skip": true, "group": "Jazz"}}""")
        assertEquals("Station", grouped.title)
        assertNull(grouped.artist)
        assertTrue(grouped.canSkip)
    }

    @Test
    fun `an empty snapshot is nothing playing`() {
        assertFalse(parse("{}").hasMedia)
    }

    @Test
    fun `the phone's own playback wins, then the desktop once it plays`() {
        val playing = DesktopNowPlaying(playing = true, title = "Song")
        val paused = playing.copy(playing = false)

        assertEquals(SessionTarget.PHONE, SessionTargets.choose(SessionTarget.DESKTOP, true, playing))
        assertEquals(SessionTarget.DESKTOP, SessionTargets.choose(SessionTarget.PHONE, false, playing))
        // Both paused: whichever was shown stays.
        assertEquals(SessionTarget.DESKTOP, SessionTargets.choose(SessionTarget.DESKTOP, false, paused))
        assertEquals(SessionTarget.PHONE, SessionTargets.choose(SessionTarget.PHONE, false, paused))
        // A desktop with nothing loaded, or none at all, is never shown.
        assertEquals(SessionTarget.PHONE, SessionTargets.choose(SessionTarget.DESKTOP, false, DesktopNowPlaying.NOTHING))
        assertEquals(SessionTarget.PHONE, SessionTargets.choose(SessionTarget.DESKTOP, false, null))
    }

    @Test
    fun `volume keys step the desktop by a twentieth`() {
        assertEquals(8, DesktopPlayer.stepsOf(40))
        assertEquals(20, DesktopPlayer.stepsOf(100))
        assertNull(DesktopPlayer.stepsOf(null))
    }
}
