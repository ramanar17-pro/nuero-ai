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

enum class Outcome { TURN_OFF, IDLE, INTRUDER }

/**
 * Checks who is speaking (owner's rules, 29 Oct): the owner goes straight in; another voice at the
 * start types the passkey; another voice later hears "Oops, this is not Ramanar" and Nuero stops.
 * Each answer must come back on the conversation's thread.
 */
interface VoiceGuard {
    /** Is this the owner's voice? [first]: the conversation's first sentence (only for the log). */
    fun check(pcm: ByteArray, first: Boolean, verdict: (Boolean) -> Unit)
    /** "Write the passkey below." and the dots bar; true if the right passkey was typed. */
    fun askPasskey(done: (Boolean) -> Unit)
    /** "Oops, this is not Ramanar." */
    fun sayOops(done: () -> Unit)
}

const val BLOCKED = "Not done: the voice was not recognised."
const val MIN_CHECK_MS = 1_500L  // mid-conversation, shorter phrases ("yes", "okay") are too short to judge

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
    private val guard: VoiceGuard? = null,
    // false (Play, launch plan #14): while Nuero talks, nothing is streamed instead of silence, which costs less.
    private val sendSilence: Boolean = true,
) {
    private var verified = guard == null  // has a voice been accepted in this conversation?
    /** The last accepted request was the owner's own voice (not a guest with the passkey): his meals are logged. */
    var ownerVoice = guard == null
        private set
    // The owner's speech since the last answer, for the voice check: only the loud parts (plus 1 s after each,
    // like voice setup recorded it) and only the latest 12 s. Real log, 14 Nov: a conversation opened by the
    // food scanner kept the first 12 s of room noise, the owner spoke 4 minutes later and scored 0.05.
    private val utterance = ArrayDeque<ByteArray>()
    private var utteranceBytes = 0
    private var sinceSpeechMs = NO_SPEECH_YET
    private var speechMs = 0L
    private var turnChecked = false
    private var holding = false  // waiting for a voice verdict; Gemini's answer waits too
    private val held = mutableListOf<Event>()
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
        val busy = answering || holding || player.isBusy()
        if (busy) {
            if (sendSilence) send(LiveProtocol.audio(ByteArray(pcm.size)))  // Gemini hears silence while Nuero talks
            lastActivity = clock()
        } else {
            val chunkMs = pcm.size * 1000L / 32_000
            if (rms(pcm) > SPEECH_RMS) {
                lastActivity = clock()
                speechMs += chunkMs
                sinceSpeechMs = 0
            } else if (sinceSpeechMs != NO_SPEECH_YET) {
                sinceSpeechMs += chunkMs
            }
            if (sinceSpeechMs <= AFTER_SPEECH_MS) keepForCheck(pcm)
            send(LiveProtocol.audio(pcm))
        }
    }

    fun onEvent(event: Event) {
        if (ended) return
        lastActivity = clock()
        if (holding) {
            held += event
            return
        }
        if ((event is Event.Audio || event is Event.ToolCall) && needsCheck()) {
            startCheck(event)
            return
        }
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
                turnChecked = false
                utterance.clear()
                utteranceBytes = 0
                sinceSpeechMs = NO_SPEECH_YET
                speechMs = 0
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

    /** Before Nuero answers or acts: whose voice was that? "turn off" is never checked (laptop real log). */
    private fun needsCheck(): Boolean {
        if (guard == null || turnChecked) return false
        turnChecked = true
        if (isTurnOffCommand(heard.toString())) return false
        return !verified || speechMs >= MIN_CHECK_MS  // the first sentence always; later, longer ones
    }

    private fun startCheck(event: Event) {
        holding = true
        held += event
        val audio = java.io.ByteArrayOutputStream(utteranceBytes).also { out -> utterance.forEach { out.write(it) } }.toByteArray()
        val first = !verified
        guard!!.check(audio, first) { ok -> onVerdict(ok, first) }
    }

    private fun onVerdict(ok: Boolean, first: Boolean) {
        if (ended) return
        when {
            ok -> {
                verified = true
                ownerVoice = true
                release()
            }
            first -> {
                log("Voice not recognised at the start: asking for the passkey")
                guard!!.askPasskey { right ->
                    if (ended) return@askPasskey
                    if (right) {
                        // The passkey allows that one request only (owner's choice B): later sentences must
                        // still be the owner's voice, so someone else talking on gets "Oops".
                        verified = true
                        ownerVoice = false
                        release()
                    } else refuse()
                }
            }
            else -> {
                log("Different voice detected: saying oops and turning off")
                refuse(oops = true)
            }
        }
    }

    private fun release() {
        holding = false
        val waiting = held.toList()
        held.clear()
        waiting.forEach { onEvent(it) }
    }

    /** Nothing of what that voice asked is done or answered. */
    private fun refuse(oops: Boolean = false) {
        held.filterIsInstance<Event.ToolCall>().forEach { send(LiveProtocol.toolResponse(it.id, it.name, BLOCKED)) }
        held.clear()
        player.clear()
        if (oops) guard!!.sayOops { finish(Outcome.INTRUDER) } else finish(Outcome.INTRUDER)
    }

    /**
     * Nuero itself asks Gemini something (the food scanner: "judge the picture now"), only while nobody is
     * talking. No person spoke it, so its answer isn't voice-checked; the next real sentence still is.
     */
    fun nudge(text: String): Boolean {
        if (ended || answering || holding || player.isBusy() || speechMs > 0 || heard.isNotEmpty()) return false
        turnChecked = true
        lastActivity = clock()
        send(LiveProtocol.text(text))
        return true
    }

    /** Called about once a second. */
    fun tick() {
        if (holding) lastActivity = clock()  // waiting for a voice check or the passkey: not quiet
        if (!ended && clock() - lastActivity > idleMs) finish(Outcome.IDLE)
    }

    private fun keepForCheck(pcm: ByteArray) {
        utterance.addLast(pcm)
        utteranceBytes += pcm.size
        while (utteranceBytes > MAX_UTTERANCE_BYTES) utteranceBytes -= utterance.removeFirst().size
    }

    private fun finish(outcome: Outcome) {
        if (ended) return
        ended = true
        onEnd(outcome)
    }

    companion object {
        const val SPEECH_RMS = 200.0  // a 100 ms chunk louder than this counts as someone speaking
        const val MAX_UTTERANCE_BYTES = 32_000 * 12  // the last 12 s are plenty to judge a voice
        private const val AFTER_SPEECH_MS = 1_000L  // keep word endings, like voice setup's recordings
        private const val NO_SPEECH_YET = Long.MAX_VALUE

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
