package com.ramanar.nuero.settings

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.ramanar.nuero.health.Meal
import com.ramanar.nuero.health.MealTimes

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

    // The owner's build defaults to his name; on Play each user types their own (launch plan #8).
    var ownerName: String
        get() = prefs.getString("owner_name", DEFAULT_NAME) ?: DEFAULT_NAME
        set(value) = prefs.edit().putString("owner_name", value.trim()).apply()

    var homeCity: String
        get() = prefs.getString("home_city", "Trichy") ?: "Trichy"
        set(value) = prefs.edit().putString("home_city", value.trim()).apply()

    /** Play with the token server: no key to type; otherwise the user's own Gemini key. And a name on Play. */
    val isSetUp: Boolean get() = (com.ramanar.nuero.Edition.usesTokenServer || apiKey.isNotBlank()) &&
        (!com.ramanar.nuero.Edition.play || (ownerName.isNotBlank() && addressAs.isNotBlank()))

    /** "sir", "madam", or the user's name: how Nuero addresses them (com.ramanar.nuero.Address). */
    var addressAs: String
        get() = prefs.getString("address_as", if (com.ramanar.nuero.Edition.play) "" else "sir") ?: ""
        set(value) {
            prefs.edit().putString("address_as", value.trim()).apply()
            com.ramanar.nuero.Address.word = value.trim().ifBlank { "sir" }
        }

    /** A random id for this install, so the token server can keep each phone's daily limit (nothing personal). */
    val installId: String
        get() = prefs.getString("install_id", null) ?: java.util.UUID.randomUUID().toString().also {
            prefs.edit().putString("install_id", it).commit()
        }

    /** Wrong passkey tries and the lockout, kept across restarts (launch plan #15). */
    var passkeyWrong: Int
        get() = prefs.getInt("passkey_wrong", 0)
        set(value) = prefs.edit().putInt("passkey_wrong", value).commit().let { }

    var passkeyLockedUntil: Long
        get() = prefs.getLong("passkey_locked_until", 0L)
        set(value) = prefs.edit().putLong("passkey_locked_until", value).commit().let { }

    /** The typed passkey's salted hash (voice.Passkey); the passkey itself is never stored. */
    var passkeyHash: String?
        get() = prefs.getString("passkey_hash", null)
        set(value) = prefs.edit().putString("passkey_hash", value).apply()

    // Nuero Health (Step 4b): meal times and "About you", kept only on this phone.
    var mealTimes: List<Meal>
        get() = MealTimes.decode(prefs.getString("meal_times", null))
        set(value) = prefs.edit().putString("meal_times", MealTimes.encode(value)).apply()

    /** Nuero Health switched on by the owner (off by default); no meal alarms while off. */
    var mealsSetUp: Boolean
        get() = prefs.getBoolean("meals_set_up", false)
        set(value) = prefs.edit().putBoolean("meals_set_up", value).apply()

    /** vegetarian / eggetarian / non-vegetarian, or "" if not given. */
    var foodType: String
        get() = prefs.getString("food_type", "") ?: ""
        set(value) = prefs.edit().putString("food_type", value).apply()

    var allergies: String
        get() = prefs.getString("allergies", "") ?: ""
        set(value) = prefs.edit().putString("allergies", value.trim()).apply()

    /** stay healthy / lose weight / gain weight / control sugar, or "" if not given. */
    var goal: String
        get() = prefs.getString("food_goal", "") ?: ""
        set(value) = prefs.edit().putString("food_goal", value).apply()

    /** The last meal reminder said (MealTimes.key), so one meal is never announced twice. */
    var lastMealSaid: String
        get() = prefs.getString("last_meal_said", "") ?: ""
        set(value) = prefs.edit().putString("last_meal_said", value).commit().let { }

    /**
     * Hands-free "Hey Nuero": off / always / charging / screen (wake.ListeningMode). "Always" by default: the
     * owner wants the orb on "Hey Nuero" without opening the app, like the laptop (23 Nov). Phones that had the
     * old default (off) are switched once; after that the owner's own choice in Settings stays.
     */
    var listeningMode: String
        get() {
            // On Play hands-free starts off (launch plan #9); the owner's build switched it on once.
            if (com.ramanar.nuero.Edition.play) return prefs.getString("listening_mode", "off") ?: "off"
            if (!prefs.getBoolean("hands_free_default_on", false)) {
                prefs.edit().putString("listening_mode", "always").putBoolean("hands_free_default_on", true).commit()
            }
            return prefs.getString("listening_mode", "always") ?: "always"
        }
        set(value) = prefs.edit().putString("listening_mode", value).putBoolean("hands_free_default_on", true).apply()

    /** auto (answer in the language spoken) / english / tamil. */
    var language: String
        get() = prefs.getString("language", "auto") ?: "auto"
        set(value) = prefs.edit().putString("language", value).apply()

    /**
     * "normal": Nuero answers any voice. "personal": only the owner's voice (others type the passkey).
     * Owner's choice, 23 Nov: normal by default, switched with the button at the top of the Talk screen.
     */
    var voiceMode: String
        get() = prefs.getString("voice_mode", NORMAL) ?: NORMAL
        set(value) = prefs.edit().putString("voice_mode", value).apply()

    val personal: Boolean get() = voiceMode == PERSONAL

    init {
        com.ramanar.nuero.Address.word = addressAs.ifBlank { "sir" }
    }

    companion object {
        private const val FILE = "nuero_settings"
        private val DEFAULT_NAME = if (com.ramanar.nuero.Edition.play) "" else "Ramanar"
        const val NORMAL = "normal"
        const val PERSONAL = "personal"
    }
}
