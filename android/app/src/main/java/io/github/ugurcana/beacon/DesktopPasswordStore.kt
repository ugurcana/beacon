package io.github.ugurcana.beacon

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * The desktop remote's password, for the app's own connection to it
 * (DesktopLink). The remote page keeps its copy in its own storage; this
 * one is encrypted with a key that never leaves this phone's keystore, so
 * the app's backup carries nothing usable.
 */
class DesktopPasswordStore(context: Context) {
    private val preferences =
        context.applicationContext.getSharedPreferences("beacon_desktop_link", Context.MODE_PRIVATE)

    fun load(): String? {
        val stored = preferences.getString(KEY_PASSWORD, null) ?: return null
        return try {
            val bytes = Base64.decode(stored, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, IV_BYTES))
            String(cipher.doFinal(bytes, IV_BYTES, bytes.size - IV_BYTES), Charsets.UTF_8)
        } catch (error: Exception) {
            // Restored from a backup on another phone, or the key was wiped.
            Log.w(TAG, "Could not read the desktop password", error)
            clear()
            null
        }
    }

    fun save(password: String) {
        if (password == load()) return
        try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            val sealed = cipher.iv + cipher.doFinal(password.toByteArray(Charsets.UTF_8))
            preferences.edit().putString(KEY_PASSWORD, Base64.encodeToString(sealed, Base64.NO_WRAP)).apply()
        } catch (error: Exception) {
            Log.w(TAG, "Could not store the desktop password", error)
        }
    }

    fun clear() {
        preferences.edit().remove(KEY_PASSWORD).apply()
    }

    private fun key(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val TAG = "BeaconDesktopPassword"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "beacon_desktop_password"
        const val KEY_PASSWORD = "password"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
