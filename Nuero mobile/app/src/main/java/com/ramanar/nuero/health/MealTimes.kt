package com.ramanar.nuero.health

import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** One meal time: [name] is breakfast, lunch, dinner or snack. */
data class Meal(val name: String, val time: LocalTime, val on: Boolean = true) {
    val label: String get() = name.replaceFirstChar { it.uppercase() }
}

/** The owner's meal times (plain logic, no Android, so GitHub tests it before every .apk). */
object MealTimes {
    /** After a meal reminder, the owner has 45 minutes to scan; then the meal counts as "not scanned". */
    const val WINDOW_MINUTES = 45L

    val defaults = listOf(
        Meal("breakfast", LocalTime.of(8, 0)),
        Meal("lunch", LocalTime.of(13, 0)),
        Meal("dinner", LocalTime.of(20, 30)),
        Meal("snack", LocalTime.of(17, 0), on = false),
    )

    /** The next meal that's switched on, strictly after [now] (rolling over to tomorrow); null if all are off. */
    fun nextMeal(meals: List<Meal>, now: LocalDateTime): Pair<Meal, LocalDateTime>? =
        meals.filter { it.on }
            .flatMap { meal -> listOf(now.toLocalDate(), now.toLocalDate().plusDays(1)).map { meal to it.atTime(meal.time) } }
            .filter { it.second.isAfter(now) }
            .minByOrNull { it.second }

    /** The meal whose 45-minute scan window is open at [now] (the latest if two overlap), with when it started. */
    fun openMeal(meals: List<Meal>, now: LocalDateTime): Pair<Meal, LocalDateTime>? =
        meals.filter { it.on }
            .flatMap { meal -> listOf(now.toLocalDate().minusDays(1), now.toLocalDate()).map { meal to it.atTime(meal.time) } }
            .filter { isScanWindowOpen(it.second, now) }
            .maxByOrNull { it.second }

    fun isScanWindowOpen(mealAt: LocalDateTime, now: LocalDateTime): Boolean =
        !now.isBefore(mealAt) && now.isBefore(mealAt.plusMinutes(WINDOW_MINUTES))

    /** One key per meal per day ("2026-11-12 lunch"), so a meal is never announced twice. */
    fun key(meal: Meal, at: LocalDateTime): String = "${at.toLocalDate()} ${meal.name}"

    /** Saved form: "breakfast|08:00|1;lunch|13:00|1;..."; anything unreadable falls back to the defaults. */
    fun encode(meals: List<Meal>): String = meals.joinToString(";") { "${it.name}|${it.time}|${if (it.on) 1 else 0}" }

    fun decode(text: String?): List<Meal> {
        if (text.isNullOrBlank()) return defaults
        val read = text.split(";").mapNotNull { part ->
            val bits = part.split("|")
            if (bits.size != 3) return@mapNotNull null
            val time = runCatching { LocalTime.parse(bits[1].trim()) }.getOrNull() ?: return@mapNotNull null
            Meal(bits[0].trim(), time, bits[2].trim() == "1")
        }
        return defaults.map { d -> read.firstOrNull { it.name == d.name } ?: d }
    }

    /** "8:00 AM", "1:00 PM". */
    fun shown(time: LocalTime): String = time.format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))

    /** Which meal a scan at [now] belongs to: the one being eaten, else the nearest meal time (any, on or off). */
    fun mealAt(meals: List<Meal>, now: LocalDateTime): String {
        openMeal(meals, now)?.let { return it.first.name }
        val minute = now.toLocalTime().toSecondOfDay() / 60
        return meals.minByOrNull { meal ->
            val gap = Math.abs(meal.time.toSecondOfDay() / 60 - minute)
            minOf(gap, 24 * 60 - gap)
        }?.name ?: "snack"
    }

    /** What Nuero says when the meal alarm fires, with today's plan for that meal if there is one. */
    fun greeting(meal: Meal, plan: String? = null): String =
        "${com.ramanar.nuero.Address.start}, it's ${meal.name} time. What are you eating?" +
            (plan?.let { " The plan for ${meal.name} was $it." } ?: "") + " Show me your food."

    /** The notification's text. */
    fun notice(meal: Meal): String = "${meal.label} time: show Nuero your food"
}
