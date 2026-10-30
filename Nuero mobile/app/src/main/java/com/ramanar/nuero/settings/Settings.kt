package com.ramanar.nuero.settings

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * The owner's setup, kept only on the phone. The Gemini key is encrypted with a key held by
 * Android's Keystore, so it's never stored as plain text (and never inside the app or GitHub).
 */
class Settings(context: Context) {
    // Some phones' key stores break after an update; then setup is asked for again instead of crashing.
    private val prefs = runCatching { open(context) }.getOrElse {
        context.deleteSharedPreferences(FILE)
        open(context)
    }

    private fun open(context: Context) = EncryptedSharedPreferences.create(
        context,
        FILE,
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
    )

    var apiKey: String
        get() = prefs.getString("gemini_key", "") ?: ""
        set(value) = prefs.edit().putString("gemini_key", value.trim()).apply()

    var ownerName: String
        get() = prefs.getString("owner_name", "Ramanar") ?: "Ramanar"
        set(value) = prefs.edit().putString("owner_name", value.trim()).apply()

    var homeCity: String
        get() = prefs.getString("home_city", "Trichy") ?: "Trichy"
        set(value) = prefs.edit().putString("home_city", value.trim()).apply()

    val isSetUp: Boolean get() = apiKey.isNotBlank()

    /** The typed passkey's salted hash (voice.Passkey); the passkey itself is never stored. */
    var passkeyHash: String?
        get() = prefs.getString("passkey_hash", null)
        set(value) = prefs.edit().putString("passkey_hash", value).apply()

    private companion object {
        const val FILE = "nuero_settings"
    }
}
