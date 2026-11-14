package com.ramanar.nuero

import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.health.MealReports
import com.ramanar.nuero.health.ReportResult
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MealReportTest {
    private fun ok(args: JSONObject) = (MealReports.parse(args) as ReportResult.Ok).report

    @Test
    fun aFullReportIsRead() {
        val report = ok(JSONObject()
            .put("foods", "2 idli, sambar (1 bowl, with drumstick), coconut chutney")
            .put("health_percent", 78)
            .put("good", "Good protein from the sambar.")
            .put("improve", "Add some vegetables.")
            .put("calories", 420)
            .put("tomorrow", "Breakfast: 2 ragi dosa + 1 cup sambar; Lunch: brown rice, dal and salad; Dinner: 2 chapati with paneer"))
        assertEquals(listOf("2 idli", "sambar (1 bowl, with drumstick)", "coconut chutney"), report.foods)
        assertEquals(78, report.healthPercent)
        assertEquals("green", report.band)
        assertEquals(420, report.calories)
        assertEquals(listOf("Breakfast", "Lunch", "Dinner"), report.tomorrow.map { it.first })
        assertEquals("brown rice, dal and salad", report.tomorrow[1].second)
    }

    @Test
    fun healthPercentIsKeptBetween0And100() {
        val base = JSONObject().put("foods", "parotta")
        assertEquals(100, ok(JSONObject(base.toString()).put("health_percent", 140)).healthPercent)
        assertEquals(0, ok(JSONObject(base.toString()).put("health_percent", -5)).healthPercent)
        assertEquals(65, ok(JSONObject(base.toString()).put("health_percent", "65%")).healthPercent)
        assertEquals(73, ok(JSONObject(base.toString()).put("health_percent", 72.6)).healthPercent)
    }

    @Test
    fun missingFieldsAreHandled() {
        val report = ok(JSONObject().put("foods", JSONArray().put("banana").put("apple")).put("health_percent", 90))
        assertEquals(listOf("banana", "apple"), report.foods)
        assertEquals("", report.good)
        assertNull(report.calories)
        assertTrue(report.tomorrow.isEmpty())
        // No score: Gemini is asked to call again.
        val noScore = MealReports.parse(JSONObject().put("foods", "dosa"))
        assertTrue((noScore as ReportResult.Problem).say.contains("health_percent"))
    }

    @Test
    fun noFoodIsRefused() {
        for (args in listOf(JSONObject().put("health_percent", 50), JSONObject().put("foods", " , ").put("health_percent", 50))) {
            val result = MealReports.parse(args)
            assertTrue(result is ReportResult.Problem)
            assertTrue((result as ReportResult.Problem).say.startsWith("I couldn't see any food"))
        }
    }

    @Test
    fun tomorrowAsAnObjectComesOutInMealOrder() {
        val plan = MealReports.tomorrow(JSONObject()
            .put("dinner", JSONArray().put("2 chapati").put("paneer"))
            .put("BREAKFAST", "ragi dosa")
            .put("lunch", "brown rice with dal"))
        assertEquals(listOf("Breakfast" to "ragi dosa", "Lunch" to "brown rice with dal", "Dinner" to "2 chapati, paneer"), plan)
    }

    @Test
    fun ringColours() {
        assertEquals("green", MealReports.band(71))
        assertEquals("amber", MealReports.band(70))
        assertEquals("amber", MealReports.band(40))
        assertEquals("red", MealReports.band(39))
    }

    @Test
    fun healthActionsAndRubricOnlyWhenHealthIsOn() {
        val names = Tools.health.map { it.name }
        assertTrue(names.containsAll(listOf("scan_food", "report_meal", "food_plan", "food_summary")))
        assertFalse(Tools.phone.any { it.name in names })  // not offered while Nuero Health is off
        val rules = Tools.healthRules("vegetarian", "peanuts", "control sugar")
        for (part in listOf("call report_meal", "whole grains", "deep-fried", "vegetarian", "peanuts", "control sugar",
                "not medical advice")) {
            assertTrue(part, rules.contains(part))
        }
        assertFalse(Tools.healthRules("", "", "").contains("Avoid:"))
        assertEquals("Always answer in Tamil, even when the owner speaks English.", Tools.languageRule("tamil"))
        assertEquals("", Tools.languageRule("auto"))
        assertTrue(Tools.allowedWhenLocked("get_weather"))
        assertFalse(Tools.allowedWhenLocked("prepare_message"))  // no actions before unlocking
        assertFalse(Tools.allowedWhenLocked("scan_food"))
        assertTrue(Tools.healthRules("", "", "", "Today so far: lunch: dosa (70%).").endsWith("Meals: Today so far: lunch: dosa (70%)."))
    }
}
