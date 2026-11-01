package com.ramanar.nuero

import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.live.LiveProtocol
import com.ramanar.nuero.memory.Reminders
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class ReminderToolsTest {
    @Test
    fun geminiTimesAreReadAsLocalTime() {
        assertEquals(LocalDateTime.of(2026, 10, 26, 7, 0), Reminders.parseTime("2026-10-26T07:00"))
        assertEquals(LocalDateTime.of(2026, 10, 25, 22, 57), Reminders.parseTime("2026-10-25T22:57:00"))  // real laptop test
        assertTrue(Reminders.parseTime("2026-10-26T07:00:00+05:30") != null)
        assertNull(Reminders.parseTime("tomorrow-ish"))
    }

    @Test
    fun memoryActionsAreDeclaredAndExplained() {
        val names = Tools.phone.map { it.name }
        assertTrue(names.containsAll(listOf("remember_note", "set_reminder", "recall_memory")))
        assertTrue(Tools.PHONE_RULES.contains("set_reminder with the exact local time"))
    }

    @Test
    fun aReminderIsSpokenByAskingLiveToSayExactlyThatSentence() {
        val say = JSONObject(LiveProtocol.text("Sir, it's 7:00 AM. Reminder: write the test."))
        assertEquals("Sir, it's 7:00 AM. Reminder: write the test.", say.getJSONObject("realtimeInput").getString("text"))
        val setup = JSONObject(LiveProtocol.setup("Say it.", emptyList())).getJSONObject("setup")
        assertFalse(setup.has("tools"))  // no actions at all for the voice-only session
        assertEquals("Charon", setup.getJSONObject("generationConfig").getJSONObject("speechConfig")
            .getJSONObject("voiceConfig").getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
    }
}
