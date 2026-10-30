package com.ramanar.nuero

import com.ramanar.nuero.actions.ToolResult
import com.ramanar.nuero.live.BLOCKED
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveProtocol.Event
import com.ramanar.nuero.live.Outcome
import com.ramanar.nuero.live.Player
import com.ramanar.nuero.live.VoiceGuard
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's voice rules (29 Oct), the same as the laptop's. */
class VoiceRulesTest {
    private class FakeGuard(var owner: Boolean, var passkeyRight: Boolean = false) : VoiceGuard {
        val checks = mutableListOf<Boolean>()  // "first" flag of each check
        var askedPasskey = 0
        var oops = 0
        val adopted = mutableListOf<ByteArray>()
        override fun check(pcm: ByteArray, first: Boolean, verdict: (Boolean) -> Unit) { checks += first; verdict(owner) }
        override fun askPasskey(done: (Boolean) -> Unit) { askedPasskey++; done(passkeyRight) }
        override fun sayOops(done: () -> Unit) { oops++; done() }
        override fun adopt(pcm: ByteArray) { adopted += pcm }
    }

    private class FakePlayer : Player {
        val played = mutableListOf<ByteArray>()
        override fun play(pcm: ByteArray) { played += pcm }
        override fun clear() {}
        override fun isBusy() = false
    }

    private val sent = mutableListOf<String>()
    private val ran = mutableListOf<String>()
    private val outcomes = mutableListOf<Outcome>()
    private val player = FakePlayer()
    private val speech = ByteArray(3200) { if (it % 2 == 1) 20 else 0 }  // 100 ms of someone talking

    private fun talk(guard: FakeGuard) = Conversation({ sent += it }, player, { 0L }, {}, { outcomes += it },
        runTool = { name, _, _, reply -> ran += name; reply(ToolResult("Done.")) }, guard = guard)

    private fun Conversation.say(text: String, tenths: Int = 20) {
        repeat(tenths) { onMic(speech) }
        onEvent(Event.Heard(text))
    }

    private fun Conversation.answer(vararg events: Event) = events.forEach { onEvent(it) }

    @Test
    fun ownerGoesStraightIn() {
        val guard = FakeGuard(owner = true)
        val c = talk(guard)
        c.say("open youtube")
        c.answer(Event.ToolCall("1", "open_app", JSONObject()), Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        assertEquals(listOf(true), guard.checks)  // the first sentence, against the owner's voice
        assertEquals(listOf("open_app"), ran)
        assertEquals(1, player.played.size)
        assertEquals(0, guard.askedPasskey)
    }

    @Test
    fun anotherVoiceAtTheStartTypesThePasskeyAndThenGoesAhead() {
        val guard = FakeGuard(owner = false, passkeyRight = true)
        val c = talk(guard)
        c.say("open youtube")
        c.answer(Event.ToolCall("1", "open_app", JSONObject()), Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        assertEquals(1, guard.askedPasskey)
        assertEquals(listOf("open_app"), ran)  // what they asked happens after the right passkey
        assertEquals(1, guard.adopted.size)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun wrongPasskeyAtTheStartDoesNothingAndStops() {
        val guard = FakeGuard(owner = false, passkeyRight = false)
        val c = talk(guard)
        c.say("send a whatsapp to amma")
        c.answer(Event.ToolCall("1", "prepare_message", JSONObject()), Event.Audio(byteArrayOf(1)))
        assertTrue(ran.isEmpty())
        assertTrue(player.played.isEmpty())
        assertTrue(sent.last().contains(BLOCKED))  // Gemini is told it wasn't done
        assertEquals(listOf(Outcome.INTRUDER), outcomes)
        assertEquals(0, guard.oops)
    }

    @Test
    fun anotherVoiceInTheMiddleHearsOopsAndNueroStops() {
        val guard = FakeGuard(owner = true)
        val c = talk(guard)
        c.say("hello")
        c.answer(Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        guard.owner = false  // someone else speaks now
        c.say("play some songs")
        c.answer(Event.ToolCall("2", "play_youtube", JSONObject()), Event.Audio(byteArrayOf(2)))
        assertEquals(listOf(true, false), guard.checks)
        assertEquals(1, guard.oops)
        assertEquals(listOf(Outcome.INTRUDER), outcomes)
        assertTrue(ran.isEmpty())
        assertEquals(0, guard.askedPasskey)  // no passkey in the middle: "Oops" and stop
    }

    @Test
    fun shortReplieslaterAreNotJudged() {
        val guard = FakeGuard(owner = true)
        val c = talk(guard)
        c.say("call amma")
        c.answer(Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        guard.owner = false
        c.say("yes", tenths = 6)  // 0.6 s: too short to judge a voice
        c.answer(Event.Audio(byteArrayOf(2)), Event.TurnComplete)
        assertEquals(listOf(true), guard.checks)
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun turnOffIsNeverChecked() {
        val guard = FakeGuard(owner = false)
        val c = talk(guard)
        c.say("Nuero turn off")
        c.answer(Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        assertTrue(guard.checks.isEmpty())
        assertEquals(listOf(Outcome.TURN_OFF), outcomes)
    }
}
