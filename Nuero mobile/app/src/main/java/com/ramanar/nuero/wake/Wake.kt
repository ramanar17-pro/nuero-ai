package com.ramanar.nuero.wake

import com.ramanar.nuero.live.Conversation
import org.json.JSONObject

/** The small offline recogniser (Vosk on the phone, a fake in tests): text out, nothing sent anywhere. */
interface Words {
    /** True when a phrase ended; then [result] has its text, otherwise [partial] has the text so far. */
    fun accept(pcm: ByteArray): Boolean
    fun result(): String
    fun partial(): String
    fun reset()
}

/** The laptop's wake rules (nuero/wake.py), the same on the phone. */
object WakeRules {
    /** "nuero" isn't in Vosk's words; these sound the same. The look-alikes stop "Hello Nuero" being squeezed in. */
    val GRAMMAR = listOf("hey neuro", "hey nero", "hello neuro", "hello nero", "neuro", "nero", "[unk]")
    private val WAKE = Regex("\\bhey (neuro|nero)\\b")
    private val NAME = Regex("\\b(neuro|nero)\\b")
    const val HEY_THEN_NAME_CHUNKS = 12  // "hey" ... "neuro" heard as two pieces, up to 1.2 s apart
    const val QUIET_RMS = 150.0
    const val SAMPLE_BYTES_PER_S = 32_000

    /** The owner's rule: ONLY "Hey Nuero" wakes Nuero (not "Hello Nuero", not "Nuero" alone). */
    fun isWake(text: String) = WAKE.containsMatchIn(text.lowercase())
    fun hasName(text: String) = NAME.containsMatchIn(text.lowercase())

    fun text(json: String, key: String): String = runCatching { JSONObject(json).optString(key, "") }.getOrDefault("")

    fun grammarJson(): String = org.json.JSONArray(GRAMMAR).toString()
}

/**
 * Listens between conversations: returns the audio of a "Hey Nuero" (for the voice check) once heard.
 * Port of wake.detect, fed one 100 ms chunk at a time.
 */
class WakeDetector(private val words: Words, private val log: (String) -> Unit = {}) {
    private val buffer = java.io.ByteArrayOutputStream()
    private var sinceHey: Int? = null

    fun feed(chunk: ByteArray): ByteArray? {
        buffer.write(chunk)
        if (buffer.size() > MAX_BYTES) {
            val keep = buffer.toByteArray().let { it.copyOfRange(it.size - MAX_BYTES, it.size) }
            buffer.reset()
            buffer.write(keep)
        }
        sinceHey = sinceHey?.let { if (it + 1 > WakeRules.HEY_THEN_NAME_CHUNKS) null else it + 1 }
        if (!words.accept(chunk)) return null
        val text = WakeRules.text(words.result(), "text")
        if (WakeRules.isWake(text) || (sinceHey != null && WakeRules.hasName(text))) {
            log("Wake word heard")
            return buffer.toByteArray().also { clear() }
        }
        if ("hey" in text.split(" ") || WakeRules.hasName(text)) log("Almost heard the wake word: '$text'")
        if (text.split(" ").lastOrNull() == "hey") {
            sinceHey = 0  // keep the audio: "neuro" may come next
            return null
        }
        clear()
        return null
    }

    fun clear() {
        buffer.reset()
        sinceHey = null
    }

    companion object {
        const val MAX_BYTES = WakeRules.SAMPLE_BYTES_PER_S * 20
    }
}

/**
 * During a hands-free conversation only sentences that start with "Hey Nuero" reach Gemini (port of
 * wake.WakeGate). [openForReply] lets one answer through without it, e.g. after "Shall I send it?".
 * While [strict] (another app is playing sound), a "Hey Nuero" sentence is held until it ends and only
 * sent if [confirm] agrees it's the owner: a video's "hey neuro" must not reach Gemini.
 */
class WakeGate(
    private val words: Words,
    private val clock: () -> Long = System::currentTimeMillis,
    private val strict: () -> Boolean = { false },
    private val confirm: ((ByteArray) -> Boolean)? = null,
    private val closeAfterMs: Long = 1_200,
    private val log: (String) -> Unit = {},
) {
    private val preroll = java.io.ByteArrayOutputStream()
    private val sentence = java.io.ByteArrayOutputStream()
    private var holding = false
    private var quietMs = 0L
    private var replyUntil: Long? = null
    var isOpen = false
        private set

    fun openForReply(ms: Long) {
        replyUntil = clock() + ms
    }

    /** Audio to send to Gemini now, or null to send silence. */
    fun feed(chunk: ByteArray): ByteArray? {
        if (isOpen) return carryOn(chunk)
        if (holding) return hold(chunk)
        preroll.write(chunk)
        if (preroll.size() > PREROLL_BYTES) {
            val keep = preroll.toByteArray().let { it.copyOfRange(it.size - PREROLL_BYTES, it.size) }
            preroll.reset()
            preroll.write(keep)
        }
        replyUntil?.let { until ->
            if (clock() > until) {
                replyUntil = null
            } else if (Conversation.rms(chunk) > WakeRules.QUIET_RMS) {  // the owner is answering Nuero
                replyUntil = null
                return open(preroll.toByteArray())
            }
        }
        val text = if (words.accept(chunk)) WakeRules.text(words.result(), "text") else WakeRules.text(words.partial(), "partial")
        if (!WakeRules.isWake(text)) return null
        if (confirm != null && strict()) {
            log("Hey Nuero heard mid-conversation while other sound plays: checking it first")
            holding = true
            quietMs = 0
            sentence.reset()
            sentence.write(preroll.toByteArray())
            preroll.reset()
            words.reset()
            return null
        }
        log("Hey Nuero heard mid-conversation")
        return open(preroll.toByteArray())
    }

    private fun hold(chunk: ByteArray): ByteArray? {
        sentence.write(chunk)
        quietMs = if (Conversation.rms(chunk) > WakeRules.QUIET_RMS) 0 else quietMs + chunkMs(chunk)
        if (quietMs < closeAfterMs && sentence.size() < HOLD_MAX_BYTES) return null
        holding = false
        val heard = sentence.toByteArray()
        sentence.reset()
        if (confirm?.invoke(heard) != true) {
            log("Not really 'Hey Nuero' (other sound playing): Gemini doesn't hear it")
            return null
        }
        return heard  // all at once: Gemini takes audio faster than real time
    }

    private fun open(audio: ByteArray): ByteArray {
        isOpen = true
        quietMs = 0
        sentence.reset()
        sentence.write(audio)
        preroll.reset()
        words.reset()
        return audio
    }

    private fun carryOn(chunk: ByteArray): ByteArray {
        sentence.write(chunk)
        quietMs = if (Conversation.rms(chunk) > WakeRules.QUIET_RMS) 0 else quietMs + chunkMs(chunk)
        if (quietMs >= closeAfterMs) {  // the sentence is over
            isOpen = false
            sentence.reset()
        }
        return chunk
    }

    private fun chunkMs(chunk: ByteArray) = chunk.size * 1000L / WakeRules.SAMPLE_BYTES_PER_S

    companion object {
        const val PREROLL_BYTES = WakeRules.SAMPLE_BYTES_PER_S * 3
        const val HOLD_MAX_BYTES = WakeRules.SAMPLE_BYTES_PER_S * 6
    }
}

/** When hands-free listening may run (owner's choice in Settings), to keep the battery cost known. */
object ListeningMode {
    const val OFF = "off"
    const val ALWAYS = "always"
    const val CHARGING = "charging"
    const val SCREEN_ON = "screen"
    val ALL = listOf(OFF, ALWAYS, CHARGING, SCREEN_ON)

    fun label(mode: String) = when (mode) {
        ALWAYS -> "Always"
        CHARGING -> "Only while charging"
        SCREEN_ON -> "Only with the screen on"
        else -> "Off (tap the drop)"
    }

    fun allowed(mode: String, charging: Boolean, screenOn: Boolean): Boolean = when (mode) {
        ALWAYS -> true
        CHARGING -> charging
        SCREEN_ON -> screenOn
        else -> false
    }
}
