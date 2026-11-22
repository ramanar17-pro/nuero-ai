package com.ramanar.nuero.health

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/** What Gemini saw on the plate (from report_meal). */
data class MealReport(
    val foods: List<String>,
    val healthPercent: Int,
    val good: String,
    val improve: String,
    val calories: Int?,
    val tomorrow: List<Pair<String, String>>,  // ("Breakfast", "2 ragi dosa + 1 cup sambar"), ...
) {
    val band: String get() = MealReports.band(healthPercent)

    /** "Apple and banana", "Idli, sambar and vada". */
    val foodsText: String get() = sentenceCase(
        if (foods.size < 2) foods.joinToString() else foods.dropLast(1).joinToString(", ") + " and " + foods.last())

    /** The scanner's short answer: "Apple and banana, 95%." and, on the next line, "Add some protein." */
    val shortLine: String get() {
        val first = "$foodsText, $healthPercent%."
        val change = sentenceCase(improve.trim().trimEnd('.'))
        return if (change.isEmpty()) first else "$first\n$change."
    }

    private fun sentenceCase(text: String) = text.replaceFirstChar { it.uppercase() }
}

sealed class ReportResult {
    data class Ok(val report: MealReport) : ReportResult()
    /** Not shown; this sentence goes back to Gemini so it can fix the call or tell the owner. */
    data class Problem(val say: String) : ReportResult()
}

/** Turns Gemini's report_meal call into a meal report (plain logic, tested by GitHub). */
object MealReports {
    private val ORDER = listOf("breakfast", "lunch", "snack", "dinner")

    fun parse(args: JSONObject): ReportResult {
        val foods = list(args.opt("foods"))
        if (foods.isEmpty()) return ReportResult.Problem("I couldn't see any food. Ask the owner to hold it a little closer.")
        val percent = number(args.opt("health_percent"))
            ?: return ReportResult.Problem("Call report_meal again with health_percent, a number from 0 to 100.")
        return ReportResult.Ok(MealReport(
            foods = foods,
            healthPercent = percent.coerceIn(0, 100),
            good = args.optString("good", "").trim(),
            improve = args.optString("improve", "").trim(),
            calories = number(args.opt("calories"))?.takeIf { it > 0 },
            tomorrow = tomorrow(args.opt("tomorrow")),
        ))
    }

    /** Green above 70, amber 40 to 70, red below 40. */
    fun band(percent: Int): String = when {
        percent > 70 -> "green"
        percent >= 40 -> "amber"
        else -> "red"
    }

    /** "2 idli, sambar (1 bowl, with drumstick), chutney": commas inside brackets don't split. */
    fun splitItems(text: String): List<String> {
        val items = mutableListOf<String>()
        val current = StringBuilder()
        var depth = 0
        for (c in text) {
            when {
                c == '(' -> depth++
                c == ')' -> depth = maxOf(0, depth - 1)
            }
            if ((c == ',' || c == '\n') && depth == 0) {
                items += current.toString()
                current.clear()
            } else current.append(c)
        }
        items += current.toString()
        return items.map { it.trim() }.filter { it.isNotEmpty() }
    }

    private fun list(value: Any?): List<String> = when (value) {
        is JSONArray -> (0 until value.length()).map { value.opt(it)?.toString().orEmpty().trim() }.filter { it.isNotEmpty() }
        is String -> splitItems(value)
        else -> emptyList()
    }

    private fun number(value: Any?): Int? = when (value) {
        is Number -> value.toDouble().roundToInt()
        is String -> Regex("-?\\d+(\\.\\d+)?").find(value)?.value?.toDouble()?.roundToInt()
        else -> null
    }

    /** "Breakfast: 2 ragi dosa; Lunch: brown rice, dal; Dinner: chapati" (or a JSON object), in meal order. */
    fun tomorrow(value: Any?): List<Pair<String, String>> {
        val pairs = when (value) {
            is JSONObject -> value.keys().asSequence().map { key ->
                val items = value.opt(key)
                key to (if (items is JSONArray) (0 until items.length()).joinToString(", ") { items.opt(it).toString() } else items.toString())
            }.toList()
            is String -> value.split(';', '\n').map { it.trim() }.filter { it.isNotEmpty() }.map { part ->
                val colon = part.indexOf(':')
                if (colon > 0) part.substring(0, colon) to part.substring(colon + 1) else "" to part
            }
            else -> emptyList()
        }
        return pairs
            .map { (meal, items) -> meal.trim().lowercase().replaceFirstChar { it.uppercase() } to items.trim() }
            .filter { it.second.isNotEmpty() }
            .sortedBy { ORDER.indexOf(it.first.lowercase()).let { i -> if (i < 0) ORDER.size else i } }
    }
}
