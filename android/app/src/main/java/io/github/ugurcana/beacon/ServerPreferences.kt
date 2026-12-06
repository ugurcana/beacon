package io.github.ugurcana.beacon

import android.content.Context

/** The one thing the app remembers between launches. */
class ServerPreferences(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("beacon", Context.MODE_PRIVATE)

    fun load(): String? {
        val url = preferences.getString(KEY_SERVER, null) ?: return null
        return url.takeIf { ServerAddresses.originOf(it) != null }
    }

    fun save(url: String) {
        preferences.edit().putString(KEY_SERVER, url).apply()
    }

    fun clear() {
        preferences.edit().remove(KEY_SERVER).apply()
    }

    private companion object {
        const val KEY_SERVER = "server_url"
    }
}
