package com.ramanar.nuero

import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.health.MealSearch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Healthy meals from the web, and the diet the owner asked for (23 Nov): raw, no-oil no-boil, normal food. */
class MealSearchTest {
    // The shape of DuckDuckGo's real results page (checked from the laptop, 23 Nov).
    private val page = """
        <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.tarladalal.com%2Frecipes&amp;rut=1">Healthy Zero Oil Indian Recipes | Tarla Dalal</a>
        <a class="result__snippet" href="x">Discover 133+ <b>zero oil</b> Indian recipes &amp; snacks</a>
        <a rel="nofollow" class="result__a" href="//duckduckgo.com/l/?uddg=https%3A%2F%2Fwww.slurrp.com%2Fa&amp;rut=2">7 Indian No Oil No Boil Recipes</a>
        <a class="result__snippet" href="y">Sprout salad, ragi flakes with jaggery</a>
    """

    @Test
    fun resultsAreReadWithTheirSites() {
        val found = MealSearch.parse(page)
        assertEquals(2, found.size)
        assertEquals(MealSearch.Found("Healthy Zero Oil Indian Recipes | Tarla Dalal",
            "Discover 133+ zero oil Indian recipes & snacks", "tarladalal.com"), found[0])
        assertEquals("slurrp.com", found[1].site)
        assertTrue(MealSearch.forGemini(found).contains("in order"))
    }

    @Test
    fun nothingFoundStillGivesAnAnswer() {
        assertTrue(MealSearch.parse("<html></html>").isEmpty())
        assertTrue(MealSearch.forGemini(emptyList()).contains("home food"))
    }

    @Test
    fun theSearchStaysAboutFood() {
        assertEquals("https://html.duckduckgo.com/html/?q=no+oil+no+boil+breakfast+healthy+recipe+India",
            MealSearch.url("no oil no boil breakfast"))
    }

    @Test
    fun theMenuMixesRawNoOilNoBoilAndNormalFoodAtHome() {
        val rules = Tools.healthRules("", "", "")
        assertTrue(rules.contains("raw food"))
        assertTrue(rules.contains("no-oil no-boil"))
        assertTrue(rules.contains("normal cooked home food"))
        assertTrue(rules.contains("Breakfast; Lunch; Snack; Dinner"))
        assertTrue(rules.contains("never suggest ordering food"))
        assertTrue(rules.contains("find_healthy_meals"))
        assertTrue(Tools.health.any { it.name == "find_healthy_meals" })
        assertFalse(Tools.phone.any { it.name == "find_healthy_meals" })  // only with Nuero Health on
    }
}
