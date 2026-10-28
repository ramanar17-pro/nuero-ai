package com.ramanar.nuero

import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveProtocol
import com.ramanar.nuero.live.LiveProtocol.Event
import com.ramanar.nuero.live.Outcome
import com.ramanar.nuero.live.Player
import com.ramanar.nuero.live.State
import com.ramanar.nuero.live.isTurnOffCommand
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ConversationTest {
    private class FakePlayer : Player {
        val played = mutableListOf<ByteArray>()
        var busy = false
        var cleared = 0
        override fun play(pcm: ByteArray) { played += pcm; busy = true }
        override fun clear() { cleared++; busy = false }
        override fun isBusy() = busy
    }

    private var now = 0L
    private val sent = mutableListOf<String>()
    private val states = mutableListOf<State>()
    private val outcomes = mutableListOf<Outcome>()
    private val player = FakePlayer()
    private val talk = Conversation({ sent += it }, player, { now }, { states += it }, { outcomes += it })

    private val speech = ByteArray(3200) { if (it % 2 == 1) 20 else 0 }  // loud 100 ms chunk

    private fun lastAudioSent(): ByteArray = Base64.getDecoder().decode(
        JSONObject(sent.last()).getJSONObject("realtimeInput").getJSONObject("audio").getString("data"))

    @Test
    fun turnOffIsOnlyTheLastWordsOfAShortCommand() {
        // The same cases as the laptop's tests/test_pipeline.py.
        for (text in listOf("turn off", "Turn off.", "Hey new arrow, turn off.", "Nuero turn off")) {
            assertTrue(text, isTurnOffCommand(text))
        }
        for (text in listOf("turn off the volume", "turn off wifi", "open notepad",
                "write an email saying I will turn up late and then turn off my phone after class")) {
            assertFalse(text, isTurnOffCommand(text))
        }
    }

    @Test
    fun geminiHearsTheOwnerWhileNueroIsQuiet() {
        talk.onMic(speech)
        assertArrayEquals(speech, lastAudioSent())
    }

    @Test
    fun geminiHearsSilenceFromNueroSFirstWordUntilTheAnswerIsComplete() {
        talk.onEvent(Event.Audio(byteArrayOf(1, 2)))
        assertEquals(listOf(State.SPEAKING), states)
        player.busy = false  // a pause between sentences: still answering
        talk.onMic(speech)
        assertArrayEquals(ByteArray(speech.size), lastAudioSent())
        talk.onEvent(Event.TurnComplete)
        player.busy = true  // the last words are still playing
        talk.onMic(speech)
        assertArrayEquals(ByteArray(speech.size), lastAudioSent())
        player.busy = false
        talk.onMic(speech)
        assertArrayEquals(speech, lastAudioSent())
        assertEquals(State.LISTENING, states.last())
    }

    @Test
    fun saying_turnOff_endsItAfterTheAnswer() {
        talk.onEvent(Event.Heard("Hey Nuero, turn off."))
        assertTrue(outcomes.isEmpty())
        talk.onEvent(Event.TurnComplete)
        assertEquals(listOf(Outcome.TURN_OFF), outcomes)
        assertTrue(talk.ended)
    }

    @Test
    fun turnOffToolEndsItWhenTheTurnIsComplete() {
        talk.onEvent(Event.ToolCall("c1", "turn_off", JSONObject()))
        val response = JSONObject(sent.last()).getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("c1", response.getString("id"))
        assertTrue(outcomes.isEmpty())  // "Byebye" is still being said
        talk.onEvent(Event.TurnComplete)
        assertEquals(listOf(Outcome.TURN_OFF), outcomes)
    }

    @Test
    fun unknownActionsGetAPoliteAnswer() {
        talk.onEvent(Event.ToolCall("c2", "open_app", JSONObject()))
        assertTrue(sent.last().contains("can't do that on the phone yet"))
        assertTrue(outcomes.isEmpty())
    }

    @Test
    fun sixtySecondsOfQuietEndsIt() {
        now = 59_000
        talk.tick()
        assertTrue(outcomes.isEmpty())
        talk.onMic(speech)  // the owner says something
        now = 118_000
        talk.tick()
        assertTrue(outcomes.isEmpty())
        now = 120_000
        talk.tick()
        assertEquals(listOf(Outcome.IDLE), outcomes)
    }

    @Test
    fun interruptionStopsNueroTalking() {
        talk.onEvent(Event.Audio(byteArrayOf(1)))
        talk.onEvent(Event.Interrupted)
        assertEquals(1, player.cleared)
        talk.onMic(speech)
        assertArrayEquals(speech, lastAudioSent())
    }

    @Test
    fun nothingHappensAfterTheEnd() {
        talk.onEvent(Event.Heard("turn off"))
        talk.onEvent(Event.TurnComplete)
        val count = sent.size
        talk.onMic(speech)
        talk.onEvent(Event.Audio(byteArrayOf(1)))
        assertEquals(count, sent.size)
        assertEquals(1, outcomes.size)
    }

    @Test
    fun loudnessOfAChunk() {
        assertEquals(0.0, Conversation.rms(ByteArray(3200)), 0.001)
        assertTrue(Conversation.rms(speech) > Conversation.SPEECH_RMS)
        assertEquals(LiveProtocol.audio(ByteArray(2)).length, LiveProtocol.audio(byteArrayOf(0, 0)).length)
    }
}
