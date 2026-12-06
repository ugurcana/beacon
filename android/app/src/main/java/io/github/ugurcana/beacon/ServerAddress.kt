package io.github.ugurcana.beacon

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/** A Beacon server address: scheme, host and optional port, never a path. */
data class ServerAddress(val url: String)

sealed interface AddressResult {
    data class Valid(val address: ServerAddress) : AddressResult
    data class Invalid(val message: String) : AddressResult
}

/**
 * Validation is deliberately strict: everything is loaded same-origin, so a
 * path, query or a second host in the address never means what someone
 * typing it expects.
 */
object ServerAddresses {
    fun parse(raw: String): AddressResult {
        var value = raw.trim()
        if (value.isEmpty()) return AddressResult.Invalid("Enter a server address.")
        value = value.trimEnd('/')

        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return AddressResult.Invalid("That is not a valid address.")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return AddressResult.Invalid("Include http:// or https://.")
        if (scheme != "http" && scheme != "https") {
            return AddressResult.Invalid("Only http:// and https:// addresses work.")
        }
        if (uri.host.isNullOrBlank()) {
            return AddressResult.Invalid("Include the server's address or IP.")
        }
        if (uri.userInfo != null) {
            return AddressResult.Invalid("Do not include a username in the address.")
        }
        if (!uri.path.isNullOrEmpty() && uri.path != "/") {
            return AddressResult.Invalid("Enter the server's base address without a path.")
        }
        if (uri.query != null || uri.fragment != null) {
            return AddressResult.Invalid("Enter the server's base address without a query or fragment.")
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return AddressResult.Invalid("That port number is not valid.")
        }

        val authority = uri.rawAuthority ?: return AddressResult.Invalid("Include the server's address.")
        return AddressResult.Valid(ServerAddress("$scheme://$authority"))
    }

    /** Scheme, host and effective port - what "same origin" means to a
     * browser, and therefore to the WebView and its JavaScript bridge. */
    fun originOf(raw: String): String? {
        val uri = try {
            URI(raw)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase(Locale.ROOT)?.removeSurrounding("[", "]") ?: return null
        val port = if (uri.port == -1) defaultPort(scheme) else uri.port
        return "$scheme://$host:$port"
    }

    fun isSameOrigin(first: String, second: String): Boolean {
        val origin = originOf(first) ?: return false
        return origin == originOf(second)
    }

    private fun defaultPort(scheme: String): Int = if (scheme == "https") 443 else 80
}
