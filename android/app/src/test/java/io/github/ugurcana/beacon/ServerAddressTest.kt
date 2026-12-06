package io.github.ugurcana.beacon

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerAddressTest {
    @Test
    fun `trims whitespace and a trailing slash`() {
        val result = ServerAddresses.parse("  http://192.168.1.10:7070/  ")

        assertTrue(result is AddressResult.Valid)
        assertEquals("http://192.168.1.10:7070", (result as AddressResult.Valid).address.url)
    }

    @Test
    fun `accepts https and an IPv6 literal`() {
        val https = ServerAddresses.parse("https://beacon.example.com")
        val ipv6 = ServerAddresses.parse("http://[fd00::1]:7070")

        assertEquals("https://beacon.example.com", (https as AddressResult.Valid).address.url)
        assertEquals("http://[fd00::1]:7070", (ipv6 as AddressResult.Valid).address.url)
    }

    @Test
    fun `rejects a path, query or fragment`() {
        assertTrue(ServerAddresses.parse("http://host:7070/beacon") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("http://host:7070/?x=1") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("http://host:7070/#x") is AddressResult.Invalid)
    }

    @Test
    fun `rejects a missing or unsupported scheme and a hostless address`() {
        assertTrue(ServerAddresses.parse("192.168.1.10:7070") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("ftp://host") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("http://") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("   ") is AddressResult.Invalid)
    }

    @Test
    fun `rejects credentials and an out of range port`() {
        assertTrue(ServerAddresses.parse("http://user:pass@host:7070") is AddressResult.Invalid)
        assertTrue(ServerAddresses.parse("http://host:99999") is AddressResult.Invalid)
    }

    @Test
    fun `compares origins, not spelling or default ports`() {
        assertTrue(ServerAddresses.isSameOrigin("http://Beacon.LAN:80/a", "http://beacon.lan/b"))
        assertTrue(ServerAddresses.isSameOrigin("https://beacon.lan", "https://beacon.lan:443/x"))
        assertFalse(ServerAddresses.isSameOrigin("http://beacon.lan", "https://beacon.lan"))
        assertFalse(ServerAddresses.isSameOrigin("http://beacon.lan:7070", "http://beacon.lan:7071"))
        assertFalse(ServerAddresses.isSameOrigin("http://beacon.lan", "http://other.lan"))
    }

    @Test
    fun `origin comparison refuses malformed addresses rather than matching them`() {
        assertFalse(ServerAddresses.isSameOrigin("http://", "http://"))
        assertFalse(ServerAddresses.isSameOrigin("file:///tmp/x", "file:///tmp/x"))
    }
}
