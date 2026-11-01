package com.ramanar.nuero

import com.ramanar.nuero.memory.Memory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDateTime

/** The same behaviour as the laptop's tests/test_memory.py and test_reminders.py. */
class MemoryTest {
    @get:Rule val tmp = TemporaryFolder()
    private var now = LocalDateTime.of(2026, 10, 25, 22, 30)
    private fun make() = Memory(tmp.root.resolve("Nuero's folder"), { now })

    @Test
    fun noteIsWrittenToTheTextFile() {
        val memory = make()
        memory.remember("my locker code is in the blue book")
        assertTrue(memory.textFile.readText().contains("my locker code is in the blue book"))
    }

    @Test
    fun reminderIsWrittenWithItsTime() {
        val memory = make()
        memory.remind("write the test", LocalDateTime.of(2026, 10, 26, 7, 0))
        val text = memory.textFile.readText()
        assertTrue(text.contains("write the test") && text.contains("Mon 26 Oct 2026, 7:00 AM"))
    }

    @Test
    fun memorySurvivesARestart() {
        make().remind("write the test", LocalDateTime.of(2026, 10, 26, 7, 0))
        assertTrue(make().summary().contains("write the test at Mon 26 Oct 2026, 7:00 AM"))
    }

    @Test
    fun aReminderIsDueOnceAtItsTime() {
        val memory = make()
        memory.remind("write the test", LocalDateTime.of(2026, 10, 26, 7, 0))
        assertTrue(memory.due().isEmpty())
        assertEquals(LocalDateTime.of(2026, 10, 26, 7, 0), memory.nextDue())
        now = LocalDateTime.of(2026, 10, 26, 7, 0, 10)
        val due = memory.due()
        assertEquals(1, due.size)
        memory.markDone(due.first())
        assertTrue(memory.due().isEmpty())
        assertEquals(null, memory.nextDue())
    }

    @Test(expected = IllegalArgumentException::class)
    fun aTimeThatHasPassedIsRefused() {
        make().remind("x", LocalDateTime.of(2026, 10, 25, 8, 0))
    }

    @Test
    fun everyFourDaysItClearsButKeepsFutureReminders() {
        val memory = make()
        memory.remember("old note")
        memory.remind("dentist", LocalDateTime.of(2026, 11, 5, 10, 0))
        memory.remind("past one", LocalDateTime.of(2026, 10, 26, 9, 0))
        now = LocalDateTime.of(2026, 10, 29, 22, 29)
        assertFalse(memory.clearIfDue())
        now = LocalDateTime.of(2026, 10, 29, 22, 31)
        assertTrue(memory.clearIfDue())
        assertEquals("Reminders: dentist at Thu 5 Nov 2026, 10:00 AM.", memory.summary())
    }

    @Test
    fun summaryWhenEmpty() {
        assertEquals("I'm not remembering anything right now.", make().summary())
    }

    @Test
    fun missedRemindersAreStillDueAndSaidAsMissed() {
        val memory = make()
        val entry = memory.remind("write the test", LocalDateTime.of(2026, 10, 26, 7, 0))
        now = LocalDateTime.of(2026, 10, 26, 7, 0, 20)
        assertEquals("Sir, it's 7:00 AM. Reminder: write the test.", Memory.sentence(entry, now))
        now = LocalDateTime.of(2026, 10, 26, 9, 30)
        assertEquals(1, memory.due().size)
        assertEquals("Sir, you missed a reminder at 7:00 AM: write the test.", Memory.sentence(entry, now))
    }
}
