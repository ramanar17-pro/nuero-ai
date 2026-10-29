package com.ramanar.nuero.actions

import org.json.JSONObject
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.roundToInt

/** Which SIM to call from. */
sealed class SimPick {
    object Default : SimPick()  // one SIM, or the phone has a default: no chooser appears
    object Ask : SimPick()  // two SIMs and no default: ask "SIM 1 or SIM 2?"
    object Invalid : SimPick()  // the owner named a SIM that isn't there
    data class Use(val index: Int) : SimPick()  // 0-based
}

/** Plain logic behind the phone's actions, kept apart from Android so it can be tested on the laptop. */
object Matching {
    /** [asked] is the SIM number the owner said (1 or 2), or null. */
    fun pickSim(simCount: Int, asked: Int?, hasDefault: Boolean): SimPick = when {
        asked != null -> if (asked in 1..simCount) SimPick.Use(asked - 1) else SimPick.Invalid
        simCount <= 1 || hasDefault -> SimPick.Default
        else -> SimPick.Ask
    }

    private fun simple(text: String) = text.lowercase().replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(" ")
        .filter { it.isNotEmpty() }.joinToString(" ")

    /** 0..1: how well a spoken name matches a contact or app name ("insta" -> "Instagram", "Mani" -> "Mani Kumar"). */
    fun score(spoken: String, name: String): Double {
        val a = simple(spoken)
        val b = simple(name)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        if (a == b) return 1.0
        val words = b.split(" ")
        if (words.any { it == a }) return 0.92  // "Mani" is one of the words of "Mani Kumar"
        if (b.startsWith(a) && a.length >= 3) return 0.88  // "insta" -> "instagram"
        if (b.replace(" ", "").startsWith(a.replace(" ", "")) && a.length >= 3) return 0.85
        return similarity(a.replace(" ", ""), b.replace(" ", ""))
    }

    fun similarity(a: String, b: String): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val previous = IntArray(b.length + 1) { it }
        val current = IntArray(b.length + 1)
        for (i in 1..a.length) {
            current[0] = i
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                current[j] = minOf(current[j - 1] + 1, previous[j] + 1, previous[j - 1] + cost)
            }
            current.copyInto(previous)
        }
        return 1.0 - previous[b.length].toDouble() / max(a.length, b.length)
    }

    /**
     * The names that match what was said, best first. A single clear winner comes back alone; close
     * ones all come back so Nuero can ask "Which one?".
     */
    fun <T> best(spoken: String, items: List<T>, nameOf: (T) -> String, enough: Double = 0.75): List<T> {
        val scored = items.map { it to score(spoken, nameOf(it)) }.filter { it.second >= enough }.sortedByDescending { it.second }
        if (scored.isEmpty()) return emptyList()
        val top = scored.first().second
        if (top == 1.0 || scored.size == 1 || top - scored[1].second >= 0.1) return listOf(scored.first().first)
        return scored.filter { top - it.second < 0.1 }.map { it.first }.distinctBy(nameOf).take(4)
    }

    /** A phone number as WhatsApp wants it: country code and digits only (India by default). */
    fun internationalNumber(raw: String, country: String = "91"): String? {
        val plus = raw.trim().startsWith("+")
        var digits = raw.filter { it.isDigit() }
        if (digits.startsWith("00")) return digits.drop(2).takeIf { it.length >= 8 }
        if (plus) return digits.takeIf { it.length >= 8 }
        digits = digits.trimStart('0')
        return when {
            digits.length == 10 -> country + digits
            digits.length == 12 && digits.startsWith(country) -> digits
            else -> null
        }
    }

    /** Read a number back in groups, so Nuero can say which one it will call. */
    fun spokenNumber(number: String): String = number.filter { it.isDigit() }.takeLast(10).chunked(5).joinToString(" ")

    // Websites only open when the owner asked for one (laptop real log: questions opened tabs).
    private val askedToBrowse = Regex("\\b(open|go to|show|visit|website|site)\\b", RegexOption.IGNORE_CASE)
    fun askedToBrowse(heard: String) = askedToBrowse.containsMatchIn(heard)

    private val videoId = Regex("\"videoId\":\"([\\w-]{11})\"")
    fun youtubeVideoId(html: String): String? = videoId.find(html)?.groupValues?.get(1)

    private val codes = mapOf(
        0 to "clear sky", 1 to "mainly clear", 2 to "partly cloudy", 3 to "overcast", 45 to "fog", 48 to "fog",
        51 to "light drizzle", 53 to "drizzle", 55 to "heavy drizzle", 61 to "slight rain", 63 to "rain",
        65 to "heavy rain", 80 to "rain showers", 81 to "rain showers", 82 to "violent rain showers",
        95 to "thunderstorm", 96 to "thunderstorm with hail", 99 to "thunderstorm with hail",
    )

    private fun words(code: Int) = codes[code] ?: "mixed weather"

    /** The same text the laptop gives Gemini (nuero/actions/weather.py), from Open-Meteo's answers. */
    fun weatherText(place: JSONObject, forecast: JSONObject): String {
        val name = listOf(place.optString("name"), place.optString("admin1")).filter { it.isNotEmpty() }.joinToString(", ")
        val now = forecast.getJSONObject("current")
        val lines = mutableListOf(
            "Weather for $name. Now: ${now.getDouble("temperature_2m").roundToInt()}°C, ${words(now.getInt("weather_code"))}.")
        val daily = forecast.getJSONObject("daily")
        val days = daily.getJSONArray("time")
        val label = DateTimeFormatter.ofPattern("EEE d MMM", Locale.ENGLISH)
        for (i in 0 until days.length()) {
            val day = LocalDate.parse(days.getString(i)).format(label)
            lines += "$day: ${daily.getJSONArray("temperature_2m_min").getDouble(i).roundToInt()} to " +
                "${daily.getJSONArray("temperature_2m_max").getDouble(i).roundToInt()}°C, " +
                "${words(daily.getJSONArray("weather_code").getInt(i))}, " +
                "${daily.getJSONArray("precipitation_probability_max").optInt(i)}% chance of rain."
        }
        return lines.joinToString(" ")
    }
}
