package com.ramanar.nuero

import com.ramanar.nuero.actions.ToolResult
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveProtocol.Event
import com.ramanar.nuero.live.Player
import com.ramanar.nuero.live.VoiceGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the voice check hears. Real log, 14 Nov: the food scanner started a conversation, the owner spoke
 * 4 minutes later, and the check got the first 12 s of room noise instead of his sentence (score 0.05).
 */
class VoiceBufferTest {
    private class Recorder : VoiceGuard {
        val heard = mutableListOf<ByteArray>()
        override fun check(pcm: ByteArray, first: Boolean, verdict: (Boolean) -> Unit) { heard += pcm; verdict(true) }
        override fun askPasskey(done: (Boolean) -> Unit) = done(false)
        override fun sayOops(done: () -> Unit) = done()
    }

    private class Quiet : Player {
        override fun play(pcm: ByteArray) {}
        override fun clear() {}
        override fun isBusy() = false
    }

    private fun chunk(level: Int) = ByteArray(3200) { if (it % 2 == 1) level.toByte() else 0 }  // 100 ms
    private val silence = chunk(0)
    private val voice = chunk(20)

    private fun talk(guard: Recorder) = Conversation({}, Quiet(), { 0L }, {}, {},
        runTool = { _, _, _, reply -> reply(ToolResult("Done.")) }, guard = guard)

    @Test
    fun theFirstCheckHearsTheOwnersSentenceNotTheWaitBeforeIt() {
        val guard = Recorder()
        val c = talk(guard)
        repeat(2400) { c.onMic(silence) }  // 4 minutes of a quiet room after the scanner opened
        repeat(20) { c.onMic(voice) }  // "Nuero, check my food" (2 s)
        c.onEvent(Event.Heard("Nuero, check my food"))
        c.onEvent(Event.Audio(byteArrayOf(1)))
        val checked = guard.heard.single()
        assertEquals(20 * 3200, checked.size)
        assertTrue(checked.toList() == (1..20).flatMap { voice.toList() })
    }

    @Test
    fun pausesLongerThanASecondAreLeftOut() {
        val guard = Recorder()
        val c = talk(guard)
        repeat(10) { c.onMic(voice) }
        repeat(50) { c.onMic(silence) }  // a 5 s pause: only its first second is kept
        repeat(10) { c.onMic(voice) }
        c.onEvent(Event.Audio(byteArrayOf(1)))
        assertEquals((10 + 10 + 10) * 3200, guard.heard.single().size)
    }

    @Test
    fun onlyTheLatest12SecondsAreKept() {
        val guard = Recorder()
        val c = talk(guard)
        repeat(150) { c.onMic(voice) }  // 15 s of talking
        repeat(10) { c.onMic(chunk(30)) }  // the last second is different
        c.onEvent(Event.Audio(byteArrayOf(1)))
        val checked = guard.heard.single()
        assertEquals(Conversation.MAX_UTTERANCE_BYTES, checked.size)
        assertEquals(chunk(30).toList(), checked.copyOfRange(checked.size - 3200, checked.size).toList())
    }
}
