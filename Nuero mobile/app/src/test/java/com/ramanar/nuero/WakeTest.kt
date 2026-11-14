package com.ramanar.nuero

import com.ramanar.nuero.wake.ListeningMode
import com.ramanar.nuero.wake.WakeDetector
import com.ramanar.nuero.wake.WakeGate
import com.ramanar.nuero.wake.WakeRules
import com.ramanar.nuero.wake.Words
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ported from the laptop's tests/test_wake.py: the same rules on the phone. */
class WakeTest {
    /** Each chunk gives the next scripted result: "" = phrase not finished, else the finished text. */
    private class FakeWords(vararg results: String, private val partials: List<String> = emptyList()) : Words {
        private val queue = ArrayDeque(results.toList())
        private val partialQueue = ArrayDeque(partials)
        private var last = ""
        var resets = 0
        override fun accept(pcm: ByteArray): Boolean {
            last = queue.removeFirstOrNull() ?: ""
            return last.isNotEmpty()
        }
        override fun result() = """{"text": "$last"}"""
        override fun partial() = """{"partial": "${partialQueue.removeFirstOrNull() ?: ""}"}"""
        override fun reset() { resets++ }
    }

    private fun chunk(level: Int) = ByteArray(3200) { if (it % 2 == 1) level.toByte() else 0 }
    private val speak = chunk(20)
    private val quiet = chunk(0)

    @Test
    fun onlyHeyNueroWakes() {
        for ((text, wakes) in listOf("hey neuro" to true, "hey nero" to true, "hello neuro" to false,
                "neuro" to false, "hey" to false, "they need to go" to false)) {
            assertEquals(text, wakes, WakeRules.isWake(text))
        }
        assertTrue(WakeRules.GRAMMAR.contains("[unk]"))
    }

    @Test
    fun detectorReturnsTheAudioOfTheWakeUtterance() {
        val detector = WakeDetector(FakeWords("", "the", "", "hey neuro"))
        assertNull(detector.feed(chunk(1)))
        assertNull(detector.feed(chunk(2)))  // "the": ordinary talk, audio dropped
        assertNull(detector.feed(chunk(3)))
        val wake = detector.feed(chunk(4))!!
        assertArrayEquals(chunk(3) + chunk(4), wake)
    }

    @Test
    fun heyAndNueroAsTwoPiecesStillCount() {
        val detector = WakeDetector(FakeWords("hey", "", "neuro"))
        assertNull(detector.feed(chunk(1)))
        assertNull(detector.feed(chunk(2)))
        assertArrayEquals(chunk(1) + chunk(2) + chunk(3), detector.feed(chunk(3)))
    }

    @Test
    fun heyLongBeforeNueroDoesNotCount() {
        val detector = WakeDetector(FakeWords("hey", *Array(14) { "" }, "neuro"))
        repeat(15) { assertNull(detector.feed(speak)) }
        assertNull(detector.feed(speak))
    }

    @Test
    fun nueroAloneOrHelloNueroDoesNotWake() {
        assertNull(WakeDetector(FakeWords("neuro")).feed(speak))
        assertNull(WakeDetector(FakeWords("hello neuro")).feed(speak))
    }

    @Test
    fun gateStaysShutForRandomTalk() {
        val gate = WakeGate(FakeWords("", "", "the weather is nice"))
        assertNull(gate.feed(speak))
        assertNull(gate.feed(speak))
        assertNull(gate.feed(quiet))
        assertFalse(gate.isOpen)
    }

    @Test
    fun gateOpensOnHeyNueroWithTheWordsSaidJustBefore() {
        val gate = WakeGate(FakeWords("", "", "", partials = listOf("hey", "hey ne", "hey neuro")))
        assertNull(gate.feed(speak))
        assertNull(gate.feed(speak))
        assertArrayEquals(speak + speak + speak, gate.feed(speak))  // "Hey Nuero" included
        assertArrayEquals(speak, gate.feed(speak))
        assertTrue(gate.isOpen)
    }

    @Test
    fun gateClosesAfterTheSentenceEnds() {
        val gate = WakeGate(FakeWords("hey neuro"))
        gate.feed(speak)
        repeat(12) { gate.feed(quiet) }  // 1.2 s of quiet
        assertFalse(gate.isOpen)
        assertNull(gate.feed(speak))  // the next sentence needs "Hey Nuero" again
    }

    @Test
    fun gateOpensForAnAnswerToNueroThenTheWindowExpires() {
        var now = 0L
        val gate = WakeGate(FakeWords(), clock = { now })
        gate.openForReply(8_000)
        assertNull(gate.feed(quiet))
        assertArrayEquals(quiet + speak, gate.feed(speak))  // "yes" gets through
        repeat(12) { gate.feed(quiet) }
        gate.openForReply(8_000)
        now = 9_000
        assertNull(gate.feed(speak))  // too late
    }

    @Test
    fun whileAVideoPlaysAHeyNueroSentenceIsCheckedFirst() {
        val checked = mutableListOf<ByteArray>()
        val video = WakeGate(FakeWords("hey neuro"), strict = { true }, confirm = { checked += it; false })
        val out = listOf(speak, speak, quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet, quiet)
            .map { video.feed(it) }
        assertTrue(out.all { it == null })  // the video said it: Gemini hears nothing
        assertEquals(1, checked.size)

        val owner = WakeGate(FakeWords("hey neuro"), strict = { true }, confirm = { true })
        val sent = (listOf(speak, speak) + List(12) { quiet }).mapNotNull { owner.feed(it) }
        assertEquals(1, sent.size)  // the whole sentence, once confirmed
        assertEquals((2 + 12) * 3200, sent[0].size)
    }

    @Test
    fun withoutOtherSoundTheGateOpensStraightAway() {
        val gate = WakeGate(FakeWords("hey neuro"), strict = { false }, confirm = { false })
        assertArrayEquals(speak, gate.feed(speak))
    }

    @Test
    fun listeningModesKeepTheBatteryCostKnown() {
        assertFalse(ListeningMode.allowed(ListeningMode.OFF, charging = true, screenOn = true))
        assertTrue(ListeningMode.allowed(ListeningMode.ALWAYS, charging = false, screenOn = false))
        assertTrue(ListeningMode.allowed(ListeningMode.CHARGING, charging = true, screenOn = false))
        assertFalse(ListeningMode.allowed(ListeningMode.CHARGING, charging = false, screenOn = true))
        assertTrue(ListeningMode.allowed(ListeningMode.SCREEN_ON, charging = false, screenOn = true))
        assertFalse(ListeningMode.allowed(ListeningMode.SCREEN_ON, charging = true, screenOn = false))
    }
}
