package com.ramanar.nuero

import com.ramanar.nuero.brain.Brain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDateTime

class BrainTest {
    // The same file the laptop reads (tests run in the app/ folder).
    private val brain = Brain(File("../../shared/brain.json").readText())

    @Test
    fun phonePromptIsTheSameNueroOnAPhone() {
        val prompt = brain.phonePrompt("Ramanar", LocalDateTime.of(2026, 10, 26, 7, 0))
        assertTrue(prompt.startsWith("You are Nuero, the owner's personal voice assistant on their Android phone."))
        assertTrue(prompt.contains("'Hey Nuero'"))
        assertTrue(prompt.contains("Tamil, English, or a mix of both"))
        assertTrue(prompt.contains("Answer questions yourself, out loud."))
        assertTrue(prompt.contains("call turn_off"))
        assertTrue(prompt.contains("'Mr Ramanar'"))
        assertTrue(prompt.endsWith("Right now it is Mon 26 Oct 2026, 7:00 AM."))
        assertTrue(!prompt.contains("{"))  // every blank was filled in
    }

    @Test
    fun timeIsWrittenLikeTheLaptop() {
        assertEquals("Mon 26 Oct 2026, 7:00 AM", Brain.whenText(LocalDateTime.of(2026, 10, 26, 7, 0)))
        assertEquals("Sun 25 Oct 2026, 10:30 PM", Brain.whenText(LocalDateTime.of(2026, 10, 25, 22, 30)))
    }
}
