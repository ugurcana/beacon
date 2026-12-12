package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteLinkTest {
    private fun valid(raw: String): DesktopRemoteLink {
        val result = RemoteLinks.parse(raw)
        assertTrue("expected $raw to be accepted, got $result", result is RemoteLinkResult.Valid)
        return (result as RemoteLinkResult.Valid).link
    }

    private fun invalid(raw: String) {
        assertTrue("expected $raw to be refused", RemoteLinks.parse(raw) is RemoteLinkResult.Invalid)
    }

    @Test
    fun `takes a full pairing link and keeps the password only in the open URL`() {
        val link = valid("http://192.168.1.10:7070/remote/app/#/pair?password=s3cr%2Bt")

        assertEquals("http://192.168.1.10:7070/remote/app/", link.base)
        assertEquals("http://192.168.1.10:7070/remote/app/#/pair?password=s3cr%2Bt", link.openUrl)
        assertFalse(link.base.contains("password"))
    }

    @Test
    fun `keeps https, a hostname and the port as given`() {
        val link = valid("https://beacon.example.com:8443/remote/app/#/pair?password=abc")

        assertEquals("https://beacon.example.com:8443/remote/app/", link.base)
        assertEquals("https://beacon.example.com:8443", ServerAddresses.originOf(link.base))
    }

    @Test
    fun `normalises the shorter paths a browser would redirect`() {
        assertEquals(
            "http://host.lan:7070/remote/app/",
            valid("http://host.lan:7070/remote/app").base,
        )
        assertEquals("http://host.lan:7070/remote/app/", valid("http://host.lan:7070/remote").base)
        assertEquals("http://host.lan:7070/remote/app/", valid("http://host.lan:7070/remote/").base)
    }

    @Test
    fun `accepts the base address without a pairing fragment`() {
        val link = valid("http://192.168.1.10:7070/remote/app/")

        assertEquals("http://192.168.1.10:7070/remote/app/", link.base)
        assertEquals(link.base, link.openUrl)
    }

    @Test
    fun `accepts a bare host and port as http`() {
        assertEquals("http://192.168.1.10:7070/remote/app/", valid("192.168.1.10:7070").base)
        assertEquals("http://beacon.local:80/remote/app/", valid("beacon.local:80").base)
        assertEquals("http://[fd00::1]:7070/remote/app/", valid("[fd00::1]:7070").base)
    }

    @Test
    fun `trims whitespace around a pasted link`() {
        assertEquals(
            "http://192.168.1.10:7070/remote/app/",
            valid("  http://192.168.1.10:7070/remote/app/ \n").base,
        )
    }

    @Test
    fun `refuses another page, scheme or query`() {
        invalid("")
        invalid("   ")
        invalid("ftp://host:7070/remote/app/")
        invalid("http://host:7070/")
        invalid("http://host:7070/library")
        invalid("http://host:7070/remote/app/?x=1")
        invalid("http://user:pass@host:7070/remote/app/")
        invalid("http://host:99999/remote/app/")
        invalid("http://")
        invalid("http://host:7070/remote/app/#/home")
    }

    @Test
    fun `names an origin the way web storage does, brackets and all`() {
        assertEquals(
            "http://192.168.1.10:7070",
            RemoteLinks.storageOriginOf("http://192.168.1.10:7070/remote/app/"),
        )
        assertEquals(
            "https://beacon.example.com:443",
            RemoteLinks.storageOriginOf("https://beacon.example.com/remote/app/"),
        )
        assertEquals(
            "http://[fd00::1]:7070",
            RemoteLinks.storageOriginOf("http://[fd00::1]:7070/remote/app/"),
        )
        assertEquals(null, RemoteLinks.storageOriginOf("ftp://host/x"))
    }

    @Test
    fun `the remembered base carries no fragment, query or password`() {
        val link = valid("http://192.168.1.10:7070/remote/app/#/pair?password=hunter2")

        assertFalse(link.base.contains("#"))
        assertFalse(link.base.contains("?"))
        assertFalse(link.base.contains("hunter2"))
        assertEquals("http://192.168.1.10:7070/remote/app/", link.base)
    }

    @Test
    fun `refuses a bare address with no port`() {
        invalid("192.168.1.10")
        invalid("192.168.1.10:")
        invalid("192.168.1.10:0")
        invalid("192.168.1.10:70000")
    }

    @Test
    fun `reads the password a pairing link carries, decoded`() {
        assertEquals(
            "s3cr+t",
            RemoteLinks.pairingPassword("http://192.168.1.10:7070/remote/app/#/pair?password=s3cr%2Bt"),
        )
        assertEquals(null, RemoteLinks.pairingPassword("http://192.168.1.10:7070/remote/app/"))
        assertEquals(null, RemoteLinks.pairingPassword("http://192.168.1.10:7070/remote/app/#/pair?password="))
    }
}
