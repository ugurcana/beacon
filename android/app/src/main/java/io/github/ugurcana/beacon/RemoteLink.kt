package io.github.ugurcana.beacon

import java.net.URI
import java.net.URISyntaxException
import java.util.Locale

/**
 * A pairing link from the desktop's Settings → Remote control: the base the
 * remote page is served from, and the one-time link that carries the
 * password in its fragment.
 *
 * Only [base] is ever remembered. [openUrl] is loaded exactly once, so the
 * remote page itself can put the password into its own origin's storage.
 */
data class DesktopRemoteLink(
    val base: String,
    val openUrl: String,
)

sealed interface RemoteLinkResult {
    data class Valid(val link: DesktopRemoteLink) : RemoteLinkResult
    data class Invalid(val message: String) : RemoteLinkResult
}

/**
 * Accepts what the desktop's copy button produces, and what someone types.
 * The page lives at /remote/app/; /remote/app and /remote are the forms a
 * browser would redirect, and a bare host:port is what a person reads off
 * the computer's screen. Everything else is a different link than the one
 * Beacon shows, and is refused rather than guessed at.
 */
object RemoteLinks {
    private const val REMOTE_PATH = "/remote/app/"

    // Hostname, IPv4 or a bracketed IPv6 literal, followed by a port.
    private val BARE_ADDRESS = Regex(
        "^(\\[[0-9A-Fa-f:.]+\\]|[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?):(\\d{1,5})$",
    )

    fun parse(raw: String): RemoteLinkResult {
        val value = raw.trim()
        if (value.isEmpty()) {
            return RemoteLinkResult.Invalid("Paste the pairing link or scan its code.")
        }
        if (!value.contains("://")) return parseBareAddress(value)
        return parseUrl(value)
    }

    private fun parseBareAddress(value: String): RemoteLinkResult {
        val match = BARE_ADDRESS.matchEntire(value)
            ?: return RemoteLinkResult.Invalid(
                "Include http:// before the address, or copy the whole link from Beacon.",
            )
        val port = match.groupValues[2].toIntOrNull()
        if (port == null || port !in 1..65535) {
            return RemoteLinkResult.Invalid("That port number is not valid.")
        }
        val host = match.groupValues[1]
        return valid("http://$host:$port$REMOTE_PATH", rawFragment = null)
    }

    private fun parseUrl(value: String): RemoteLinkResult {
        val uri = try {
            URI(value)
        } catch (_: URISyntaxException) {
            return RemoteLinkResult.Invalid("That is not a valid link.")
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT)
            ?: return RemoteLinkResult.Invalid("Include http:// or https:// in the link.")
        if (scheme != "http" && scheme != "https") {
            return RemoteLinkResult.Invalid("Only http:// and https:// links work.")
        }
        if (uri.host.isNullOrBlank()) {
            return RemoteLinkResult.Invalid("That link has no address.")
        }
        if (uri.userInfo != null) {
            return RemoteLinkResult.Invalid("Do not put a username or password in the address.")
        }
        if (uri.port != -1 && uri.port !in 1..65535) {
            return RemoteLinkResult.Invalid("That port number is not valid.")
        }
        if (uri.rawQuery != null) {
            return RemoteLinkResult.Invalid(
                "Copy the link from Beacon's pairing dialog - that one has no query in it.",
            )
        }

        val path = (uri.rawPath ?: "").trimEnd('/')
        if (path != "/remote/app" && path != "/remote") {
            return RemoteLinkResult.Invalid(
                "That link does not point at Beacon's remote control page. " +
                    "Copy the link from Beacon's pairing dialog.",
            )
        }

        val fragment = uri.rawFragment
        if (!fragment.isNullOrEmpty() && !fragment.startsWith("/pair?password=")) {
            return RemoteLinkResult.Invalid(
                "That link is not a pairing link. Copy the link from Beacon's pairing dialog.",
            )
        }

        val authority = uri.rawAuthority
            ?: return RemoteLinkResult.Invalid("That link has no address.")
        return valid("$scheme://$authority$REMOTE_PATH", fragment)
    }

    /** The password a pairing link carries in its fragment
     * (`#/pair?password=...`), for the app's own connection to the desktop.
     * The page stores its own copy when it loads the link. */
    fun pairingPassword(openUrl: String): String? {
        val fragment = openUrl.substringAfter('#', "")
        if (!fragment.startsWith(PAIR_PREFIX)) return null
        val raw = fragment.removePrefix(PAIR_PREFIX).substringBefore('&')
        return try {
            java.net.URLDecoder.decode(raw, "UTF-8").takeIf { it.isNotEmpty() }
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private const val PAIR_PREFIX = "/pair?password="

    /** The origin as a browser names it: scheme, host (an IPv6 literal in
     * brackets) and the port written out. ServerAddresses.originOf() spells
     * an IPv6 literal without its brackets - fine for comparing two
     * origins, not what WebStorage.deleteOrigin() expects. */
    fun storageOriginOf(url: String): String? {
        val uri = try {
            URI(url)
        } catch (_: URISyntaxException) {
            return null
        }
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.removeSurrounding("[", "]") ?: return null
        val literal = if (host.contains(':')) "[$host]" else host
        val port = if (uri.port == -1) (if (scheme == "https") 443 else 80) else uri.port
        return "$scheme://$literal:$port"
    }

    private fun valid(base: String, rawFragment: String?): RemoteLinkResult {
        if (ServerAddresses.originOf(base) == null) {
            return RemoteLinkResult.Invalid("That is not a valid address.")
        }
        val fragment = rawFragment?.takeIf { it.isNotEmpty() }
        val openUrl = if (fragment == null) base else "$base#$fragment"
        return RemoteLinkResult.Valid(DesktopRemoteLink(base, openUrl))
    }
}
