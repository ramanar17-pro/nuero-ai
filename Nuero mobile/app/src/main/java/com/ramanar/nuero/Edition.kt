package com.ramanar.nuero

/** Which Nuero this is: the owner's personal build, or the Google Play build (see app/build.gradle.kts). */
object Edition {
    val play: Boolean = BuildConfig.PLAY

    /** Play: Gemini through Nuero's token server; empty means users bring their own key (the plan's fallback). */
    val tokenUrl: String = BuildConfig.TOKEN_URL

    val usesTokenServer: Boolean get() = play && tokenUrl.isNotBlank()
}

/**
 * How Nuero addresses the user in its own sentences ("Sir, it's lunch time"). The owner's build says "sir";
 * on Play each user picks sir, madam or their name (launch plan #8). Set from Settings when the app starts.
 */
object Address {
    @Volatile var word: String = "sir"

    /** At the start of a sentence: "Sir", "Madam", "Priya". */
    val start: String get() = word.replaceFirstChar { it.uppercase() }

    /** In the middle or at the end: "sir", "madam", "Priya". */
    val inside: String get() = if (word == "sir" || word == "madam") word else start

    /** For Gemini's instructions. */
    fun rule(name: String): String = when (word) {
        "sir" -> "Address the owner as 'sir' most of the time, and sometimes by their name, $name."
        "madam" -> "Address the owner as 'madam' most of the time, and sometimes by their name, $name."
        else -> "Address the owner by their name, $word."
    }
}
