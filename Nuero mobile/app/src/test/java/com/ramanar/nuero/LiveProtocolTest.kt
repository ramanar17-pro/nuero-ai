package com.ramanar.nuero

import com.ramanar.nuero.live.LiveProtocol
import com.ramanar.nuero.live.LiveProtocol.Event
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LiveProtocolTest {
    @Test
    fun setupMatchesWhatTheLiveApiAccepted() {
        // The same shape the real Live API answered with setupComplete (laptop test, 28 Oct 2026).
        val setup = JSONObject(LiveProtocol.setup("Be Nuero.", listOf(LiveProtocol.Tool("turn_off", "Stop listening."))))
            .getJSONObject("setup")
        assertEquals("models/gemini-3.1-flash-live-preview", setup.getString("model"))
        val generation = setup.getJSONObject("generationConfig")
        assertEquals("AUDIO", generation.getJSONArray("responseModalities").getString(0))
        assertEquals("Charon", generation.getJSONObject("speechConfig").getJSONObject("voiceConfig")
            .getJSONObject("prebuiltVoiceConfig").getString("voiceName"))
        assertEquals("Be Nuero.", setup.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text"))
        assertEquals("turn_off", setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
            .getJSONObject(0).getString("name"))
        assertTrue(setup.has("inputAudioTranscription") && setup.has("outputAudioTranscription"))
    }

    @Test
    fun micAudioIsSentAs16kPcm() {
        val audio = JSONObject(LiveProtocol.audio(byteArrayOf(1, 2, 3, 4))).getJSONObject("realtimeInput").getJSONObject("audio")
        assertEquals("audio/pcm;rate=16000", audio.getString("mimeType"))
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), Base64.getDecoder().decode(audio.getString("data")))
    }

    @Test
    fun serverMessagesBecomeEventsInOrder() {
        val pcm = Base64.getEncoder().encodeToString(byteArrayOf(9, 8))
        val message = """{"serverContent":{"inputTranscription":{"text":"who was first"},
            "outputTranscription":{"text":"Neil Armstrong"},
            "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$pcm"}}]},
            "turnComplete":true},"usageMetadata":{}}"""
        val events = LiveProtocol.parse(message)
        assertEquals(Event.Heard("who was first"), events[0])
        assertEquals(Event.Said("Neil Armstrong"), events[1])
        assertArrayEquals(byteArrayOf(9, 8), (events[2] as Event.Audio).pcm)
        assertEquals(Event.TurnComplete, events[3])
        assertEquals(listOf(Event.SetupComplete), LiveProtocol.parse("""{"setupComplete":{}}"""))
        assertEquals(emptyList<Event>(), LiveProtocol.parse("""{"sessionResumptionUpdate":{},"voiceActivity":{}}"""))
    }

    @Test
    fun toolCallsAndAnswers() {
        val call = LiveProtocol.parse("""{"toolCall":{"functionCalls":[{"id":"c1","name":"turn_off","args":{}}]}}""")
            .single() as Event.ToolCall
        assertEquals("c1", call.id)
        assertEquals("turn_off", call.name)
        val response = JSONObject(LiveProtocol.toolResponse("c1", "turn_off", "Turning off."))
            .getJSONObject("toolResponse").getJSONArray("functionResponses").getJSONObject(0)
        assertEquals("c1", response.getString("id"))
        assertEquals("Turning off.", response.getJSONObject("response").getString("result"))
    }

    @Test
    fun keyGoesInTheAddressOnly() {
        assertTrue(LiveProtocol.url("test-key").endsWith("BidiGenerateContent?key=test-key"))
    }
}
