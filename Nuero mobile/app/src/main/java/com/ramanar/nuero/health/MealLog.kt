package com.ramanar.nuero.health

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Locale

/** One meal of the day: scanned (with what was on the plate) or "not scanned". */
data class MealEntry(
    val date: LocalDate,
    val meal: String,
    val foods: List<String> = emptyList(),
    val healthPercent: Int? = null,
    val calories: Int? = null,
) {
    val scanned: Boolean get() = healthPercent != null
}

data class MealSummary(val days: Int, val average: Int?, val scanned: Int, val notScanned: Int, val best: MealEntry?, val worst: MealEntry?)

/**
 * The owner's meals and tomorrow's plans, kept only on the phone in "nuero_health/meals.json" (its own
 * folder: the 4-day memory clear never touches it). Entries older than 90 days are removed.
 */
class MealLog(folder: File, private val clock: () -> LocalDateTime = LocalDateTime::now) {
    private val file = File(folder, "meals.json")
    private val entries = mutableListOf<MealEntry>()
    /** Plans by the day they were made: a plan made today is for tomorrow. */
    private val plans = sortedMapOf<LocalDate, List<Pair<String, String>>>()

    init {
        folder.mkdirs()
        load()
    }

    val all: List<MealEntry> @Synchronized get() = entries.toList()

    /** A scanned meal; a new scan of the same meal that day replaces it (and its "not scanned" mark). */
    @Synchronized
    fun add(meal: String, report: MealReport) {
        val today = clock().toLocalDate()
        entries.removeAll { it.date == today && it.meal == meal }
        entries += MealEntry(today, meal, report.foods, report.healthPercent, report.calories)
        if (report.tomorrow.isNotEmpty()) plans[today] = report.tomorrow
        save()
    }

    /** Said at meal time: counts as "not scanned" until a scan that day replaces it. Never twice. */
    @Synchronized
    fun announced(meal: String, date: LocalDate = clock().toLocalDate()) {
        if (entries.any { it.date == date && it.meal == meal }) return
        entries += MealEntry(date, meal)
        save()
    }

    /** Today's plan for [meal] (made yesterday), e.g. "brown rice with dal and salad"; null if none. */
    @Synchronized
    fun planFor(meal: String, today: LocalDate = clock().toLocalDate()): String? =
        plans[today.minusDays(1)]?.firstOrNull { it.first.equals(meal, ignoreCase = true) }?.second

    /** What food_plan reads: today's plan (made yesterday) and tomorrow's (made today). */
    @Synchronized
    fun planText(meal: String? = null): String {
        val today = clock().toLocalDate()
        fun show(items: List<Pair<String, String>>?) = items
            ?.filter { meal.isNullOrBlank() || it.first.equals(meal, ignoreCase = true) }
            ?.joinToString("; ") { (m, food) -> if (m.isEmpty()) food else "$m: $food" }
            ?.ifEmpty { null }
        val forToday = show(plans[today.minusDays(1)])
        val forTomorrow = show(plans[today])
        if (forToday == null && forTomorrow == null) return "There's no food plan yet. Scan a meal and I'll make one."
        return listOfNotNull(forToday?.let { "Today's plan: $it." }, forTomorrow?.let { "Tomorrow's plan: $it." }).joinToString(" ")
    }

    /** The last [days] days, today included. */
    @Synchronized
    fun summary(days: Int = 7): MealSummary {
        val from = clock().toLocalDate().minusDays((days - 1).toLong())
        val recent = entries.filter { !it.date.isBefore(from) }
        val scanned = recent.filter { it.scanned }
        return MealSummary(
            days = days,
            average = scanned.takeIf { it.isNotEmpty() }?.map { it.healthPercent!! }?.average()?.let { Math.round(it).toInt() },
            scanned = scanned.size,
            notScanned = recent.size - scanned.size,
            best = scanned.maxByOrNull { it.healthPercent!! },
            worst = scanned.minByOrNull { it.healthPercent!! },
        )
    }

    /** What food_summary says. */
    @Synchronized
    fun summaryText(days: Int = 7): String {
        val s = summary(days)
        val period = if (days == 7) "this week" else "in the last $days days"
        if (s.average == null) return "No meals scanned $period yet."
        val parts = mutableListOf("${com.ramanar.nuero.Address.start}, $period you averaged ${s.average} percent over ${s.scanned} meals.")
        if (s.scanned > 1) parts += "Best: ${describe(s.best!!)}; lowest: ${describe(s.worst!!)}."
        if (s.notScanned > 0) parts += "${s.notScanned} not scanned."
        return parts.joinToString(" ")
    }

    /** For Gemini's instructions: today's meals and the week, so tomorrow's menu fills the gaps. */
    @Synchronized
    fun forGemini(): String {
        val today = clock().toLocalDate()
        val eaten = entries.filter { it.date == today && it.scanned }
            .joinToString("; ") { "${it.meal}: ${it.foods.joinToString(", ")} (${it.healthPercent}%)" }
        val week = summary(7)
        return listOfNotNull(
            eaten.ifEmpty { null }?.let { "Today so far: $it." },
            week.average?.let { "Last 7 days: ${week.scanned} meals scanned, average $it%." },
        ).joinToString(" ")
    }

    private fun describe(entry: MealEntry): String {
        val day = entry.date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        return "$day's ${entry.meal} (${entry.foods.firstOrNull() ?: "?"}), ${entry.healthPercent} percent"
    }

    private fun load() {
        if (!file.exists()) return
        val data = runCatching { JSONObject(file.readText()) }.getOrNull() ?: run {
            com.ramanar.nuero.SafeFile.keepDamaged(file)  // kept aside, never overwritten with an empty log
            return
        }
        val list = data.optJSONArray("meals") ?: JSONArray()
        for (i in 0 until list.length()) {
            val e = list.getJSONObject(i)
            val foods = e.optJSONArray("foods") ?: JSONArray()
            entries += MealEntry(
                date = LocalDate.parse(e.getString("date")),
                meal = e.getString("meal"),
                foods = (0 until foods.length()).map { foods.getString(it) },
                healthPercent = if (e.has("health_percent")) e.getInt("health_percent") else null,
                calories = if (e.has("calories")) e.getInt("calories") else null,
            )
        }
        val saved = data.optJSONObject("plans") ?: JSONObject()
        for (day in saved.keys()) {
            val items = saved.getJSONArray(day)
            plans[LocalDate.parse(day)] = (0 until items.length()).map {
                val pair = items.getJSONArray(it)
                pair.getString(0) to pair.getString(1)
            }
        }
        trim()
    }

    /** Keeps 90 days of meals and the last two plans (yesterday's and today's). */
    private fun trim() {
        val today = clock().toLocalDate()
        entries.removeAll { it.date.isBefore(today.minusDays(KEEP_DAYS)) }
        plans.keys.filter { it.isBefore(today.minusDays(1)) }.forEach { plans.remove(it) }
    }

    private fun save() {
        trim()
        val meals = JSONArray()
        for (e in entries) {
            val json = JSONObject().put("date", e.date.toString()).put("meal", e.meal).put("foods", JSONArray(e.foods))
            e.healthPercent?.let { json.put("health_percent", it) }
            e.calories?.let { json.put("calories", it) }
            meals.put(json)
        }
        val saved = JSONObject()
        for ((day, items) in plans) saved.put(day.toString(), JSONArray(items.map { JSONArray().put(it.first).put(it.second) }))
        com.ramanar.nuero.SafeFile.write(file, JSONObject().put("meals", meals).put("plans", saved).toString(2))
    }

    companion object {
        const val KEEP_DAYS = 90L
    }
}
