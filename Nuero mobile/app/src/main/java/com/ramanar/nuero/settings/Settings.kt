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

    companion object {
        private const val FILE = "nuero_settings"
        const val NORMAL = "normal"
        const val PERSONAL = "personal"
    }
}
