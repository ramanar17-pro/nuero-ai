package com.ramanar.nuero

import com.ramanar.nuero.actions.Matching
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MatchingTest {
    private val contacts = listOf("Amma", "Appa", "Mani Kumar", "Manikandan ST", "Priya College", "Dr Ravi")
    private val apps = listOf("WhatsApp", "Instagram", "YouTube", "Camera", "Settings", "Phone", "Messages", "Gmail")

    @Test
    fun spokenNamesFindTheRightContact() {
        assertEquals(listOf("Amma"), Matching.best("amma", contacts, { it }))
        assertEquals(listOf("Manikandan ST"), Matching.best("Manikandan", contacts, { it }))
        assertEquals(listOf("Priya College"), Matching.best("priya", contacts, { it }))
        assertEquals(listOf("Dr Ravi"), Matching.best("ravi", contacts, { it }))
        assertTrue(Matching.best("Suresh", contacts, { it }).isEmpty())
    }

    @Test
    fun closeNamesAreAllOfferedSoNueroCanAsk() {
        val both = Matching.best("Mani", listOf("Mani Kumar", "Mani Raj"), { it })
        assertEquals(setOf("Mani Kumar", "Mani Raj"), both.toSet())
    }

    @Test
    fun appNamesAsPeopleSayThem() {
        assertEquals(listOf("Instagram"), Matching.best("insta", apps, { it }))
        assertEquals(listOf("WhatsApp"), Matching.best("whats app", apps, { it }))
        assertEquals(listOf("YouTube"), Matching.best("youtube", apps, { it }))
        assertEquals(listOf("Camera"), Matching.best("camera", apps, { it }))
    }

    @Test
    fun indianNumbersForWhatsApp() {
        assertEquals("919876543210", Matching.internationalNumber("98765 43210"))
        assertEquals("919876543210", Matching.internationalNumber("098765-43210"))
        assertEquals("919876543210", Matching.internationalNumber("+91 98765 43210"))
        assertEquals("14155550123", Matching.internationalNumber("+1 415 555 0123"))
        assertNull(Matching.internationalNumber("12345"))
        assertEquals("98765 43210", Matching.spokenNumber("+91 98765-43210"))
    }

    @Test
    fun websitesOnlyWhenAskedFor() {
        assertTrue(Matching.askedToBrowse("open amazon website"))
        assertTrue(Matching.askedToBrowse("go to flipkart"))
        assertFalse(Matching.askedToBrowse("who won the match yesterday"))
    }

    @Test
    fun youtubeFirstVideo() {
        assertEquals("abcDEF12345", Matching.youtubeVideoId("""xx"videoId":"abcDEF12345","x":"videoId":"zzzzzzzzzzz""""))
        assertNull(Matching.youtubeVideoId("<html>nothing</html>"))
    }

    @Test
    fun weatherSaidLikeTheLaptop() {
        val place = JSONObject("""{"name":"Tiruchirappalli","admin1":"Tamil Nadu"}""")
        val forecast = JSONObject("""{"current":{"temperature_2m":31.6,"weather_code":2},
            "daily":{"time":["2026-10-28"],"temperature_2m_min":[24.2],"temperature_2m_max":[33.4],
            "weather_code":[63],"precipitation_probability_max":[70]}}""")
        assertEquals(
            "Weather for Tiruchirappalli, Tamil Nadu. Now: 32°C, partly cloudy. Wed 28 Oct: 24 to 33°C, rain, 70% chance of rain.",
            Matching.weatherText(place, forecast))
    }
}
