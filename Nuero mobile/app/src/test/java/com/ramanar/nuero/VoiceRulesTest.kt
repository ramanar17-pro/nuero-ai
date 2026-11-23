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
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The owner's voice rules (29 Oct), the same as the laptop's. */
class VoiceRulesTest {
    private class FakeGuard(var owner: Boolean, var passkeyRight: Boolean = false) : VoiceGuard {
        val checks = mutableListOf<Boolean>()  // "first" flag of each check
        var askedPasskey = 0
        var oops = 0
        override fun check(pcm: ByteArray, first: Boolean, verdict: (Boolean) -> Unit) { checks += first; verdict(owner) }
        override fun askPasskey(done: (Boolean) -> Unit) { askedPasskey++; done(passkeyRight) }
        override fun sayOops(done: () -> Unit) { oops++; done() }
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
    fun onlyTheOwnersOwnVoiceCountsAsTheOwnerForMeals() {
        val owner = talk(FakeGuard(owner = true))
        owner.say("see my food")
        owner.answer(Event.ToolCall("1", "scan_food", JSONObject()))
        assertTrue(owner.ownerVoice)
        val guest = talk(FakeGuard(owner = false, passkeyRight = true))
        guest.say("see my food")
        guest.answer(Event.ToolCall("2", "scan_food", JSONObject()))
        assertEquals(listOf("scan_food", "scan_food"), ran)  // the guest may scan...
        assertFalse(guest.ownerVoice)  // ...but the meal isn't logged as the owner's
    }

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
    fun anotherVoiceAtTheStartTypesThePasskeyForThatOneRequestOnly() {
        // Owner's choice B (1 Nov, real log: his father typed the passkey and then kept talking).
        val guard = FakeGuard(owner = false, passkeyRight = true)
        val c = talk(guard)
        c.say("open youtube")
        c.answer(Event.ToolCall("1", "open_app", JSONObject()), Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        assertEquals(1, guard.askedPasskey)
        assertEquals(listOf("open_app"), ran)  // what they asked happens after the right passkey
        assertTrue(outcomes.isEmpty())
        c.say("now play a song")  // the same non-owner voice asks something else
        c.answer(Event.ToolCall("2", "play_youtube", JSONObject()), Event.Audio(byteArrayOf(2)))
        assertEquals(1, guard.oops)
        assertEquals(listOf(Outcome.INTRUDER), outcomes)
        assertEquals(listOf("open_app"), ran)
        assertEquals(listOf(true, false), guard.checks)
    }

    @Test
    fun aGuestCanStillAnswerYesToFinishTheirOneRequest() {
        val guard = FakeGuard(owner = false, passkeyRight = true)
        val c = talk(guard)
        c.say("send a whatsapp to amma")
        c.answer(Event.Audio(byteArrayOf(1)), Event.TurnComplete)
        c.say("yes", tenths = 6)
        c.answer(Event.Audio(byteArrayOf(2)), Event.TurnComplete)
        assertTrue(outcomes.isEmpty())
        assertEquals(1, guard.checks.size)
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

    @Test
    fun normalModeAnswersAnyVoiceWithNoCheck() {
        // Normal mode (owner's choice, 23 Nov): no guard, so nothing waits for a voice check.
        val c = Conversation({ sent += it }, player, { 0L }, {}, { outcomes += it },
            runTool = { name, _, _, reply -> ran += name; reply(ToolResult("Done.")) })
        c.say("see my food")
        c.answer(Event.ToolCall("1", "scan_food", JSONObject()))
        assertEquals(listOf("scan_food"), ran)
        assertTrue(c.ownerVoice)  // meals are logged
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun nuerosOwnAskAboutTheFoodIsNotVoiceChecked() {
        val guard = FakeGuard(owner = false)
        val c = talk(guard)
        assertTrue(c.nudge("Look at the latest scanner picture now."))
        assertTrue(sent.last().contains("Look at the latest scanner picture now."))
        c.answer(Event.ToolCall("1", "report_meal", JSONObject()))
        assertEquals(listOf("report_meal"), ran)
        assertTrue(guard.checks.isEmpty())
        assertFalse(c.ownerVoice)  // nobody was recognised, so the meal isn't logged as the owner's
        c.answer(Event.TurnComplete)
        c.say("what should I eat tomorrow")  // the next real sentence is still checked
        c.answer(Event.Audio(byteArrayOf(1, 2)))
        assertEquals(listOf(true), guard.checks)
    }

    @Test
    fun noAskWhileSomeoneIsTalking() {
        val c = talk(FakeGuard(owner = true))
        repeat(5) { c.onMic(speech) }
        assertFalse(c.nudge("Look at the latest scanner picture now."))
    }
}
