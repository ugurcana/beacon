package io.github.ugurcana.beacon

import android.content.Context

/**
 * The remembered desktop, kept apart from the server address: they are two
 * different machines, and pairing one must never look like changing the
 * other. Only the base is stored - the password lives in the remote page's
 * own storage on that origin, because that is what the page itself reads.
 */
class RemotePreferences(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("beacon_remote", Context.MODE_PRIVATE)

    fun load(): String? {
        val url = preferences.getString(KEY_REMOTE, null) ?: return null
        if (!url.endsWith("/remote/app/")) return null
        return url.takeIf { ServerAddresses.originOf(it) != null }
    }

    fun save(base: String) {
        preferences.edit().putString(KEY_REMOTE, base).apply()
    }

    fun clear() {
        preferences.edit().remove(KEY_REMOTE).apply()
    }

    private companion object {
        const val KEY_REMOTE = "remote_base"
    }
}
