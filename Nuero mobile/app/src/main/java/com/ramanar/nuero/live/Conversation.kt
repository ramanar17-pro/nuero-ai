package com.ramanar.nuero.live

import com.ramanar.nuero.actions.Draft
import com.ramanar.nuero.actions.Matching
import com.ramanar.nuero.actions.ToolResult
import com.ramanar.nuero.live.LiveProtocol.Event
import org.json.JSONObject

/** "turn off" at the very end ends the conversation; "turn off the volume" is a normal command. */
fun isTurnOffCommand(text: String): Boolean {
    val words = text.lowercase().replace(Regex("[^a-z ]"), " ").split(" ").filter { it.isNotEmpty() }
    return words.size in 2..TURN_OFF_MAX_WORDS && words.takeLast(2) == listOf("turn", "off")
}

private const val TURN_OFF_MAX_WORDS = 6  // room for a misheard wake word, e.g. "Hey new arrow, turn off."

/** What Gemini needs to know about the phone's speaker. */
interface Player {
    fun play(pcm: ByteArray)
    fun clear()
    fun isBusy(): Boolean
}

enum class State { LISTENING, THINKING, SPEAKING }

enum class Outcome { TURN_OFF, IDLE }

/** Runs a phone action and answers through [reply], possibly later and from another thread's hand-back. */
typealias ToolRunner = (name: String, args: JSONObject, draft: Draft?, reply: (ToolResult) -> Unit) -> Unit

const val NO_TAB = "Not opened: the owner asked a question, not for a website. Answer it out loud yourself."

/**
 * The rules of one conversation, the same as the laptop's (nuero/live.py):
 * - Gemini hears silence from Nuero's first word until the answer is complete, so Nuero never
 *   hears and answers itself (real laptop log: it transcribed itself and broke up).
 * - It ends after [idleMs] of quiet, or on "turn off".
 * Not thread-safe: the session calls it from one thread.
 */
class Conversation(
    private val send: (String) -> Unit,
    private val player: Player,
    private val clock: () -> Long,
    private val onState: (State) -> Unit,
    private val onEnd: (Outcome) -> Unit,
    private val log: (String) -> Unit = {},
    private val idleMs: Long = 60_000,
    private val runTool: ToolRunner = { _, _, _, reply -> reply(ToolResult("Sorry, I can't do that on the phone yet.")) },
) {
    private var draft: Draft? = null  // waiting for "yes"
    private var heardSinceDraft = false
    private val sent = mutableSetOf<String>()
    private var answering = false
    private var heard = StringBuilder()
    private var turnOffPending = false
    private var lastActivity = clock()
    var ended = false
        private set

    /** A 100 ms chunk of mic audio (16 kHz, 16-bit mono). */
    fun onMic(pcm: ByteArray) {
        if (ended) return
        val busy = answering || player.isBusy()
        if (busy) {
            send(LiveProtocol.audio(ByteArray(pcm.size)))  // Gemini hears silence while Nuero talks
            lastActivity = clock()
        } else {
            if (rms(pcm) > SPEECH_RMS) lastActivity = clock()
            send(LiveProtocol.audio(pcm))
        }
    }

    fun onEvent(event: Event) {
        if (ended) return
        lastActivity = clock()
        when (event) {
            is Event.Audio -> {
                if (!answering) onState(State.SPEAKING)
                answering = true
                player.play(event.pcm)
            }
            is Event.Heard -> {
                heard.append(event.text)
                if (draft != null) heardSinceDraft = true  // the owner answered the read-back
            }
            is Event.Interrupted -> {
                player.clear()
                answering = false
            }
            is Event.TurnComplete -> {
                answering = false
                val text = heard.toString().trim()
                if (text.isNotEmpty()) log("Heard: $text")
                heard = StringBuilder()
                if (turnOffPending || isTurnOffCommand(text)) finish(Outcome.TURN_OFF) else onState(State.LISTENING)
            }
            is Event.ToolCall -> {
                onState(State.THINKING)
                log("Live action: ${event.name}")
                val answer = { text: String -> if (!ended) send(LiveProtocol.toolResponse(event.id, event.name, text)) }
                when {
                    event.name == "turn_off" -> {
                        turnOffPending = true
                        answer("Turning off.")
                    }
                    event.name == "open_website" && !Matching.askedToBrowse(heard.toString()) -> answer(NO_TAB)
                    event.name == "send_prepared" -> sendPrepared(event, answer)
                    else -> runTool(event.name, event.args, null) { result ->
                        if (result.draft != null) {
                            draft = result.draft
                            heardSinceDraft = false
                        }
                        answer(result.text)
                    }
                }
            }
            else -> Unit
        }
    }

    /** Only after the owner answered the read-back, and never the same thing twice (laptop email rule). */
    private fun sendPrepared(event: Event.ToolCall, answer: (String) -> Unit) {
        val ready = draft
        when {
            ready == null -> answer("There's nothing prepared. Prepare it first.")
            !heardSinceDraft -> answer("Not sent: the owner hasn't answered yet. Ask 'Shall I send it?' and wait.")
            ready.key in sent -> {
                draft = null
                answer("This exact one was already done. Don't do it again.")
            }
            else -> {
                draft = null
                sent += ready.key
                log("Live action: send_prepared ${ready.kind} to ${ready.who}")
                runTool(event.name, event.args, ready) { answer(it.text) }
            }
        }
    }

    /** Called about once a second. */
    fun tick() {
        if (!ended && clock() - lastActivity > idleMs) finish(Outcome.IDLE)
    }

    private fun finish(outcome: Outcome) {
        ended = true
        onEnd(outcome)
    }

    companion object {
        const val SPEECH_RMS = 200.0  // a 100 ms chunk louder than this counts as someone speaking

        fun rms(pcm: ByteArray): Double {
            if (pcm.size < 2) return 0.0
            var sum = 0.0
            var i = 0
            while (i + 1 < pcm.size) {
                val sample = (pcm[i].toInt() and 0xFF) or (pcm[i + 1].toInt() shl 8)
                sum += sample.toDouble() * sample
                i += 2
            }
            return Math.sqrt(sum / (pcm.size / 2))
        }
    }
}
