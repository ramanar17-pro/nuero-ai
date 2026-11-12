package com.ramanar.nuero

import com.ramanar.nuero.health.MealLog
import com.ramanar.nuero.health.MealReport
import com.ramanar.nuero.health.MealTimes
import com.ramanar.nuero.memory.Memory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

class MealLogTest {
    @get:Rule val tmp = TemporaryFolder()

    private var now = LocalDateTime.of(2026, 11, 12, 13, 10)  // a Thursday
    private fun folder() = File(tmp.root, "nuero_health")
    private fun log() = MealLog(folder()) { now }

    private fun report(percent: Int, vararg foods: String, tomorrow: List<Pair<String, String>> = emptyList()) =
        MealReport(foods.toList(), percent, "", "", 400, tomorrow)

    @Test
    fun aMealIsSavedAndReadBackAfterARestart() {
        log().add("lunch", report(78, "2 idli", "sambar"))
        val again = log().all.single()
        assertEquals("lunch", again.meal)
        assertEquals(listOf("2 idli", "sambar"), again.foods)
        assertEquals(78, again.healthPercent)
        assertEquals(400, again.calories)
    }

    @Test
    fun scanAgainReplacesTheSameMeal() {
        val log = log()
        log.add("lunch", report(40, "parotta"))
        log.add("lunch", report(70, "chapati"))
        assertEquals(listOf("chapati"), log.all.single().foods)
    }

    @Test
    fun anAnnouncedMealIsNotScannedUntilAScan() {
        val log = log()
        log.announced("lunch")
        log.announced("lunch")  // never twice
        assertFalse(log.all.single().scanned)
        assertEquals(1, log.summary().notScanned)
        log.add("lunch", report(60, "biryani"))
        assertTrue(log.all.single().scanned)
        assertEquals(0, log.summary().notScanned)
    }

    @Test
    fun yesterdaysPlanIsReadAtTodaysMeal() {
        log().add("dinner", report(70, "chapati", tomorrow = listOf("Breakfast" to "2 ragi dosa", "Lunch" to "brown rice with dal and salad")))
        now = now.plusDays(1)
        val log = log()
        assertEquals("brown rice with dal and salad", log.planFor("lunch"))
        assertNull(log.planFor("dinner"))
        assertEquals("Sir, it's lunch time. What are you eating? The plan for lunch was brown rice with dal and salad. Show me your food.",
            MealTimes.greeting(MealTimes.defaults[1], log.planFor("lunch")))
        assertTrue(log.planText().startsWith("Today's plan: Breakfast: 2 ragi dosa; Lunch: brown rice"))
    }

    @Test
    fun aNewScanUpdatesTomorrowsPlan() {
        val log = log()
        log.add("lunch", report(50, "rice", tomorrow = listOf("Lunch" to "old plan")))
        log.add("dinner", report(70, "chapati", tomorrow = listOf("Lunch" to "new plan")))
        assertEquals("Tomorrow's plan: Lunch: new plan.", log.planText())
        assertEquals("Tomorrow's plan: Lunch: new plan.", log.planText("lunch"))
    }

    @Test
    fun noPlanYet() {
        assertEquals("There's no food plan yet. Scan a meal and I'll make one.", log().planText())
    }

    @Test
    fun weekAverageBestAndWorst() {
        val log = log()
        now = LocalDateTime.of(2026, 11, 10, 13, 0)  // Tuesday
        log.add("lunch", report(82, "idli"))
        now = LocalDateTime.of(2026, 11, 11, 20, 30)  // Wednesday
        log.add("dinner", report(35, "parotta"))
        log.announced("breakfast")
        now = LocalDateTime.of(2026, 11, 12, 13, 0)
        log.add("lunch", report(75, "dal and vegetables"))
        val week = log.summary(7)
        assertEquals(64, week.average)  // (82 + 35 + 75) / 3
        assertEquals(3, week.scanned)
        assertEquals(1, week.notScanned)
        assertEquals("Sir, this week you averaged 64 percent over 3 meals. Best: Tuesday's lunch (idli), 82 percent; " +
            "lowest: Wednesday's dinner (parotta), 35 percent. 1 not scanned.", log.summaryText())
    }

    @Test
    fun theWeekIsOnlyTheLast7Days() {
        val log = log()
        now = LocalDateTime.of(2026, 11, 1, 13, 0)
        log.add("lunch", report(10, "sweets"))
        now = LocalDateTime.of(2026, 11, 12, 13, 0)
        log.add("lunch", report(80, "fruit"))
        assertEquals(80, log.summary(7).average)
        assertEquals("No meals scanned this week yet.", MealLog(File(tmp.root, "empty")) { now }.summaryText())
    }

    @Test
    fun mealsOlderThan90DaysAreRemoved() {
        now = LocalDateTime.of(2026, 8, 1, 13, 0)
        log().add("lunch", report(50, "old"))
        now = LocalDateTime.of(2026, 11, 12, 13, 0)
        val log = log()
        log.add("lunch", report(60, "new"))
        assertEquals(listOf("new"), log.all.map { it.foods.single() })
    }

    @Test
    fun geminiGetsTodaysMealsAndTheWeek() {
        val log = log()
        log.add("breakfast", report(78, "2 idli", "sambar"))
        assertEquals("Today so far: breakfast: 2 idli, sambar (78%). Last 7 days: 1 meals scanned, average 78%.", log.forGemini())
    }

    @Test
    fun theFourDayMemoryClearNeverTouchesTheMealLog() {
        log().add("lunch", report(70, "dosa"))
        val memory = Memory(File(tmp.root, "Nuero's folder")) { now }
        memory.remember("buy milk")
        now = now.plusDays(5)
        assertTrue(memory.clearIfDue())
        assertEquals(1, MealLog(folder()) { now }.all.size)
    }

    @Test
    fun aScanBelongsToTheMealBeingEatenOrTheNearestOne() {
        val meals = MealTimes.defaults
        assertEquals("lunch", MealTimes.mealAt(meals, LocalDateTime.of(2026, 11, 12, 13, 20)))
        assertEquals("breakfast", MealTimes.mealAt(meals, LocalDateTime.of(2026, 11, 12, 9, 30)))
        assertEquals("snack", MealTimes.mealAt(meals, LocalDateTime.of(2026, 11, 12, 16, 50)))  // nearest, even if off
        assertEquals("dinner", MealTimes.mealAt(meals, LocalDateTime.of(2026, 11, 12, 23, 40)))
    }
}
