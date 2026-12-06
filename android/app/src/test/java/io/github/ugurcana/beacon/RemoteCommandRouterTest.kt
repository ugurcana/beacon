package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteCommandRouterTest {
    @Test
    fun `a page that is there receives the command`() {
        var emitted: RemoteCommand? = null
        var fellBack = false

        RemoteCommandRouter.route(
            action = RemoteAction.Play,
            jsAvailable = true,
            emit = { emitted = it },
            fallback = { fellBack = true },
        )

        assertEquals(RemoteAction.Play, emitted?.action)
        assertNull(emitted?.positionSeconds)
        assertTrue(!fellBack)
    }

    @Test
    fun `with no page, the native player acts instead`() {
        var emitted: RemoteCommand? = null
        var fellBack = false

        RemoteCommandRouter.route(
            action = RemoteAction.Pause,
            jsAvailable = false,
            emit = { emitted = it },
            fallback = { fellBack = true },
        )

        assertNull(emitted)
        assertTrue(fellBack)
    }

    @Test
    fun `a seek keeps its position on the wire`() {
        var emitted: RemoteCommand? = null

        RemoteCommandRouter.route(
            action = RemoteAction.Seek,
            positionSeconds = 91.25,
            jsAvailable = true,
            emit = { emitted = it },
            fallback = {},
        )

        assertEquals("seek", emitted?.action?.wire)
        assertEquals(91.25, emitted?.positionSeconds!!, 0.0001)
    }

    @Test
    fun `every action has the name the web side expects`() {
        assertEquals(
            listOf("play", "pause", "toggle", "next", "previous", "seek", "favorite"),
            RemoteAction.entries.map { it.wire },
        )
    }
}
