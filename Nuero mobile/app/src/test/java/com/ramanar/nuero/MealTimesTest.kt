package com.ramanar.nuero

import com.ramanar.nuero.health.Meal
import com.ramanar.nuero.health.MealTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class MealTimesTest {
    private val meals = MealTimes.defaults  // breakfast 8:00, lunch 13:00, dinner 20:30, snack 17:00 (off)
    private fun at(day: Int, h: Int, m: Int) = LocalDateTime.of(2026, 11, day, h, m)

    @Test
    fun nextMealIsTheNextOneSwitchedOn() {
        assertEquals("lunch" to at(12, 13, 0), MealTimes.nextMeal(meals, at(12, 9, 0))!!.let { it.first.name to it.second })
        assertEquals(at(12, 20, 30), MealTimes.nextMeal(meals, at(12, 16, 0))!!.second)  // snack is off
    }

    @Test
    fun nextMealRollsOverMidnight() {
        val next = MealTimes.nextMeal(meals, at(12, 22, 0))!!
        assertEquals("breakfast", next.first.name)
        assertEquals(at(13, 8, 0), next.second)
    }

    @Test
    fun theMealThatJustFiredIsNotNextAgain() {
        assertEquals("dinner", MealTimes.nextMeal(meals, at(12, 13, 0))!!.first.name)
    }

    @Test
    fun allMealsOffMeansNoAlarm() {
        assertNull(MealTimes.nextMeal(meals.map { it.copy(on = false) }, at(12, 9, 0)))
    }

    @Test
    fun aClockChangeIsHandledByAskingAgainFromTheNewTime() {
        // The phone's clock jumps back from 13:05 to 12:30: lunch is next again, the same day.
        assertEquals(at(12, 13, 0), MealTimes.nextMeal(meals, at(12, 12, 30))!!.second)
        // ...and forward past dinner: tomorrow's breakfast.
        assertEquals(at(13, 8, 0), MealTimes.nextMeal(meals, at(12, 21, 0))!!.second)
    }

    @Test
    fun theScanWindowIs45Minutes() {
        val lunch = at(12, 13, 0)
        assertFalse(MealTimes.isScanWindowOpen(lunch, at(12, 12, 59)))
        assertTrue(MealTimes.isScanWindowOpen(lunch, lunch))
        assertTrue(MealTimes.isScanWindowOpen(lunch, at(12, 13, 44)))
        assertFalse(MealTimes.isScanWindowOpen(lunch, at(12, 13, 45)))
    }

    @Test
    fun openMealFindsTheMealBeingEaten() {
        assertEquals("lunch", MealTimes.openMeal(meals, at(12, 13, 20))!!.first.name)
        assertNull(MealTimes.openMeal(meals, at(12, 14, 0)))
        // A late dinner's window crosses midnight.
        val late = meals.map { if (it.name == "dinner") it.copy(time = LocalTime.of(23, 50)) else it }
        assertEquals(at(12, 23, 50), MealTimes.openMeal(late, at(13, 0, 10))!!.second)
    }

    @Test
    fun eachMealIsAnnouncedOncePerDay() {
        val lunch = meals[1]
        assertEquals("2026-11-12 lunch", MealTimes.key(lunch, at(12, 13, 0)))
        assertNotEquals(MealTimes.key(lunch, at(12, 13, 0)), MealTimes.key(lunch, at(13, 13, 0)))
    }

    @Test
    fun mealTimesAreSavedAndReadBack() {
        val mine = listOf(Meal("breakfast", LocalTime.of(7, 15)), Meal("lunch", LocalTime.of(13, 30), on = false),
            Meal("dinner", LocalTime.of(21, 0)), Meal("snack", LocalTime.of(16, 45), on = true))
        assertEquals(mine, MealTimes.decode(MealTimes.encode(mine)))
    }

    @Test
    fun unreadableSavedTimesFallBackToDefaults() {
        assertEquals(MealTimes.defaults, MealTimes.decode(null))
        assertEquals(MealTimes.defaults, MealTimes.decode("rubbish"))
        val partly = MealTimes.decode("lunch|12:00|1;dinner|25:99|1")
        assertEquals(LocalTime.of(12, 0), partly[1].time)
        assertEquals(LocalTime.of(20, 30), partly[2].time)  // the broken one keeps its default
    }

    @Test
    fun wordsNueroShowsAndSays() {
        assertEquals("8:00 AM", MealTimes.shown(LocalTime.of(8, 0)))
        assertEquals("1:00 PM", MealTimes.shown(LocalTime.of(13, 0)))
        assertEquals("Sir, it's lunch time. What are you eating? Show me your food.", MealTimes.greeting(meals[1]))
        assertEquals("Lunch time: show Nuero your food", MealTimes.notice(meals[1]))
    }
}
