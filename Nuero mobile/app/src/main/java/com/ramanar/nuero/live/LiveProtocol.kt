package com.ramanar.nuero.live

import org.json.JSONArray
import org.json.JSONObject
import java.util.Base64

/**
 * The messages Nuero and Gemini Live send each other over the WebSocket.
 * Checked against the real Live API from the laptop on 28 Oct 2026 (setupComplete, 24 kHz audio,
 * transcriptions, turnComplete, toolCall with ids).
 */
object LiveProtocol {
    const val MODEL = "gemini-3.1-flash-live-preview"
    const val VOICE = "Charon"
    private const val URL =
        "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

    fun url(apiKey: String) = "$URL?key=$apiKey"

    data class Tool(val name: String, val description: String)

    fun setup(prompt: String, tools: List<Tool>, model: String = MODEL, voice: String = VOICE): String {
        val declarations = JSONArray()
        tools.forEach { declarations.put(JSONObject().put("name", it.name).put("description", it.description)) }
        val setup = JSONObject()
            .put("model", "models/$model")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject()
                    .put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", prompt))))
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", declarations)))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        return JSONObject().put("setup", setup).toString()
    }

    /** 16 kHz, 16-bit mono PCM from the mic. */
    fun audio(pcm: ByteArray): String = JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
        .put("data", Base64.getEncoder().encodeToString(pcm))
        .put("mimeType", "audio/pcm;rate=16000"))).toString()

    fun toolResponse(id: String, name: String, result: String): String =
        JSONObject().put("toolResponse", JSONObject().put("functionResponses", JSONArray().put(JSONObject()
            .put("id", id).put("name", name).put("response", JSONObject().put("result", result))))).toString()

    sealed class Event {
        object SetupComplete : Event()
        class Audio(val pcm: ByteArray) : Event()  // 24 kHz, 16-bit mono
        data class Heard(val text: String) : Event()
        data class Said(val text: String) : Event()
        object Interrupted : Event()
        object TurnComplete : Event()
        data class ToolCall(val id: String, val name: String, val args: JSONObject) : Event()
    }

    /** One server message can carry several things; they come out in the order they should be handled. */
    fun parse(message: String): List<Event> {
        val json = JSONObject(message)
        val events = mutableListOf<Event>()
        if (json.has("setupComplete")) events += Event.SetupComplete
        json.optJSONObject("serverContent")?.let { content ->
            content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { events += Event.Heard(it) }
            content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }
                ?.let { events += Event.Said(it) }
            val parts = content.optJSONObject("modelTurn")?.optJSONArray("parts") ?: JSONArray()
            for (i in 0 until parts.length()) {
                val data = parts.getJSONObject(i).optJSONObject("inlineData") ?: continue
                events += Event.Audio(Base64.getDecoder().decode(data.getString("data")))
            }
            if (content.optBoolean("interrupted")) events += Event.Interrupted
            if (content.optBoolean("turnComplete")) events += Event.TurnComplete
        }
        json.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                events += Event.ToolCall(call.optString("id"), call.getString("name"), call.optJSONObject("args") ?: JSONObject())
            }
        }
        return events
    }
}
