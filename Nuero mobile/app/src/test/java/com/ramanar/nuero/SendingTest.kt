package com.ramanar.nuero

import com.ramanar.nuero.actions.Draft
import com.ramanar.nuero.actions.ToolResult
import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveProtocol
import com.ramanar.nuero.live.LiveProtocol.Event
import com.ramanar.nuero.live.NO_TAB
import com.ramanar.nuero.live.Player
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The laptop's email rule, for calls, SMS, WhatsApp and email: read back, "yes", then once. */
class SendingTest {
    private val player = object : Player {
        override fun play(pcm: ByteArray) {}
        override fun clear() {}
        override fun isBusy() = false
    }
    private val sent = mutableListOf<String>()
    private val done = mutableListOf<Pair<String, Draft?>>()
    private val amma = Draft("whatsapp", "Amma", "919876543210", body = "I'll be late")
    private val talk = Conversation({ sent += it }, player, { 0L }, {}, {}, runTool = { name, _, draft, reply ->
        done += name to draft
        reply(if (name == "prepare_message") ToolResult("Prepared. Read it back.", amma) else ToolResult("Sent."))
    })

    private fun call(name: String) = talk.onEvent(Event.ToolCall("id-$name", name, JSONObject()))
    private fun lastAnswer() = JSONObject(sent.last()).getJSONObject("toolResponse").getJSONArray("functionResponses")
        .getJSONObject(0).getJSONObject("response").getString("result")

    @Test
    fun nothingIsSentBeforeTheOwnerAnswers() {
        call("prepare_message")
        call("send_prepared")  // Gemini tries to send straight away
        assertTrue(lastAnswer().startsWith("Not sent"))
        assertEquals(listOf("prepare_message"), done.map { it.first })
    }

    @Test
    fun sentAfterYesAndOnlyOnce() {
        call("prepare_message")
        talk.onEvent(Event.Heard("yes send it"))
        call("send_prepared")
        assertEquals("Sent.", lastAnswer())
        assertEquals(amma, done.last().second)
        call("send_prepared")  // a second time
        assertTrue(lastAnswer().startsWith("There's nothing prepared"))
        assertEquals(2, done.size)
    }

    @Test
    fun theSameMessageIsNeverSentTwice() {
        call("prepare_message")
        talk.onEvent(Event.Heard("yes"))
        call("send_prepared")
        call("prepare_message")  // the very same message again
        talk.onEvent(Event.Heard("yes"))
        call("send_prepared")
        assertTrue(lastAnswer().contains("already done"))
        assertEquals(1, done.count { it.first == "send_prepared" })
    }

    @Test
    fun websiteOnlyWhenAskedFor() {
        talk.onEvent(Event.Heard("who is the prime minister"))
        call("open_website")
        assertEquals(NO_TAB, lastAnswer())
        assertTrue(done.isEmpty())
    }

    @Test
    fun everyPhoneActionIsDeclaredWithItsDetails() {
        val setup = JSONObject(LiveProtocol.setup("p", Tools.phone)).getJSONObject("setup")
        val declared = setup.getJSONArray("tools").getJSONObject(0).getJSONArray("functionDeclarations")
        val names = (0 until declared.length()).map { declared.getJSONObject(it).getString("name") }
        assertTrue(names.containsAll(listOf("open_app", "play_youtube", "prepare_message", "send_prepared", "turn_off")))
        val message = (0 until declared.length()).map { declared.getJSONObject(it) }.first { it.getString("name") == "prepare_message" }
        val params = message.getJSONObject("parameters")
        assertEquals("OBJECT", params.getString("type"))
        assertEquals("STRING", params.getJSONObject("properties").getJSONObject("contact").getString("type"))
        assertEquals(3, params.getJSONArray("required").length())
    }
}
