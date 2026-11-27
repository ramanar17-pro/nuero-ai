package com.ramanar.nuero.brain

import org.json.JSONObject
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Nuero's personality and rules from shared/brain.json (the same file the laptop uses). */
class Brain(json: String) {
    private val brain = JSONObject(json)

    private fun line(key: String) = brain.getString(key)

    /** The instructions Gemini gets at the start of each conversation on the phone. */
    /** [addressRule]: the Play build's own "how to address the user" (Address.rule); null = brain.json's. */
    fun phonePrompt(ownerName: String, now: LocalDateTime, addressRule: String? = null): String = listOf(
        line("identity").replace("{device}", "Android phone"),
        line("tools"),
        line("languages"),
        line("answer_out_loud"),
        line("turn_off"),
        addressRule ?: line("address").replace("{name}", ownerName),
        line("now").replace("{now}", whenText(now)),
    ).joinToString(" ")

    companion object {
        /** "Mon 26 Oct 2026, 7:00 AM", the same as the laptop's memory.when_text. */
        fun whenText(moment: LocalDateTime): String =
            moment.format(DateTimeFormatter.ofPattern("EEE d MMM yyyy, h:mm a", Locale.ENGLISH))
    }
}
