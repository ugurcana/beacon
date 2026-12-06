package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class WebViewRoleTest {
    /** The player bridge belongs to the server page alone. The remote page
     * is a different origin and one shared "configure" path must never be
     * able to hand it over - see MainActivity.attachPlayerBridge(). */
    @Test
    fun `only the server WebView gets the player bridge`() {
        assertTrue(WebViewRole.SERVER.attachesPlayerBridge)
        assertFalse(WebViewRole.DESKTOP_REMOTE.attachesPlayerBridge)
        assertTrue(WebViewRole.DESKTOP_REMOTE.attachesAppSwitch)
        assertFalse(WebViewRole.SERVER.attachesAppSwitch)
    }

    /** The role alone proves nothing if some other place calls
     * addJavascriptInterface by hand: the interface is attached to the
     * WebView, not to a document, so one stray call hands the player to a
     * page on another origin for as long as that WebView lives. Exactly one
     * call, in the one function that asks the role first.
     *
     * A source check rather than a Robolectric test: what has to be true is
     * about the code, not about a fake WebView answering a fake question. */
    @Test
    fun `the bridge is attached in exactly one place, behind the role check`() {
        val source = File("src/main/java/io/github/ugurcana/beacon/MainActivity.kt")
        assertTrue("MainActivity.kt not found at ${source.absolutePath}", source.isFile)
        val text = source.readText()

        val calls = Regex("addJavascriptInterface\\s*\\(").findAll(text).count()
        assertEquals(
            "Two interfaces exist: the player bridge (attachPlayerBridge) and the " +
                "remote page's one-method AppSwitchBridge (attachAppSwitch), each " +
                "behind its role check. A further call site can hand the player " +
                "to another origin.",
            2,
            calls,
        )
        val playerCalls = Regex("addJavascriptInterface\\s*\\(\\s*BeaconBridge").findAll(text).count()
        assertEquals("The player bridge is attached in exactly one place.", 1, playerCalls)

        val attach = Regex(
            "private fun attachPlayerBridge\\([^)]*\\)\\s*\\{(.*?)\\n    \\}",
            RegexOption.DOT_MATCHES_ALL,
        ).find(text)?.groupValues?.get(1)
        assertTrue("attachPlayerBridge() is gone", attach != null)
        assertTrue(
            "attachPlayerBridge() must return early unless the role wants the bridge",
            attach!!.contains("if (!role.attachesPlayerBridge) return"),
        )
        assertTrue(attach.contains("addJavascriptInterface"))
    }
}
