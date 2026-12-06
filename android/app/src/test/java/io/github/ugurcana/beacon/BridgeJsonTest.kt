package io.github.ugurcana.beacon

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BridgeJsonTest {
    @Test
    fun `progress events carry a position`() {
        val event = BridgeJson.timeUpdate(12.5)

        assertEquals("timeupdate", event.getString("type"))
        assertEquals(12.5, event.getDouble("position"), 0.0001)
    }

    @Test
    fun `pause says whether it came from outside the page`() {
        assertTrue(BridgeJson.paused(true).getBoolean("external"))
        assertFalse(BridgeJson.paused(false).getBoolean("external"))
    }

    @Test
    fun `a remote command carries its action and only a seek position`() {
        val seek = BridgeJson.remote(RemoteCommand(RemoteAction.Seek, 42.0))
        val next = BridgeJson.remote(RemoteCommand(RemoteAction.Next))

        assertEquals("remote", seek.getString("type"))
        assertEquals("seek", seek.getString("action"))
        assertEquals(42.0, seek.getDouble("position"), 0.0001)
        assertEquals("next", next.getString("action"))
        assertFalse(next.has("position"))
    }

    @Test
    fun `state reports every field the engine reads`() {
        val state = JSONObject(
            BridgeJson.state(
                PlaybackSnapshot(
                    positionSeconds = 3.0,
                    durationSeconds = 200.0,
                    bufferedAheadSeconds = 8.0,
                    isPlaying = true,
                    isEnded = false,
                    failed = false,
                ),
            ),
        )

        assertEquals(3.0, state.getDouble("positionSeconds"), 0.0001)
        assertEquals(200.0, state.getDouble("durationSeconds"), 0.0001)
        assertEquals(8.0, state.getDouble("bufferedAheadSeconds"), 0.0001)
        assertTrue(state.getBoolean("isPlaying"))
        assertFalse(state.getBoolean("isEnded"))
        assertFalse(state.getBoolean("failed"))
    }
}
