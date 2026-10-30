package com.ramanar.nuero.voice

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlin.math.sqrt

/**
 * The same voice check as the laptop (nuero/voicelock.py): TitaNet-small and ERes2Net combined.
 * Laptop real test, 29 Oct: owner 20/20 recognised, 233 clips of 17 other voices 0 let in, at 0.42.
 */
object VoiceMath {
    const val THRESHOLD = 0.42
    val MODELS = listOf("nemo_en_titanet_small.onnx", "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx")
    const val MODEL_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/"

    private fun unit(v: DoubleArray): DoubleArray {
        val norm = sqrt(v.sumOf { it * it })
        return DoubleArray(v.size) { v[it] / norm }
    }

    /** Several models' vectors as one: the score of two combined vectors is the average of each model's score. */
    fun combine(parts: List<FloatArray>): DoubleArray {
        val scale = 1.0 / sqrt(parts.size.toDouble())
        return parts.flatMap { part -> unit(DoubleArray(part.size) { part[it].toDouble() }).map { it * scale } }.toDoubleArray()
    }

    fun score(a: DoubleArray, b: DoubleArray): Double = a.indices.sumOf { a[it] * b[it] }

    /** The average voice, each model's share averaged and kept balanced. */
    fun voiceprint(voices: List<DoubleArray>, sizes: List<Int>): DoubleArray {
        val mean = DoubleArray(voices.first().size) { i -> voices.sumOf { it[i] } / voices.size }
        var start = 0
        val parts = sizes.map { size -> FloatArray(size) { mean[start + it].toFloat() }.also { start += size } }
        return combine(parts)
    }
}

/** Who is speaking: the owner (against the voiceprint), or the same person as earlier in this conversation. */
class VoiceLock(
    private val embed: (ByteArray) -> DoubleArray,
    private val voiceprint: () -> DoubleArray?,
    private val log: (String) -> Unit = {},
    private val threshold: Double = VoiceMath.THRESHOLD,
) {
    private var session: DoubleArray? = null

    private fun ownerScore(voice: DoubleArray): Double = voiceprint()?.let { VoiceMath.score(voice, it) } ?: 0.0

    fun isOwner(pcm: ByteArray): Boolean {
        val voice = runCatching { embed(pcm) }.getOrElse { log("Voice check failed"); return false }
        val score = ownerScore(voice)
        log("Voice match score %.2f".format(score))
        return score >= threshold
    }

    fun startSession(pcm: ByteArray) {
        session = runCatching { embed(pcm) }.getOrNull()
    }

    fun endSession() {
        session = null
    }

    /** Mid-conversation: the voice that was let in at the start, or the owner. */
    fun sameSpeaker(pcm: ByteArray): Boolean {
        val voice = runCatching { embed(pcm) }.getOrElse { log("Voice check failed"); return true }  // can't judge: don't throw out
        val owner = ownerScore(voice)
        val same = session?.let { VoiceMath.score(voice, it) } ?: 0.0
        log("Conversation voice score %.2f, owner voice %.2f".format(same, owner))
        return owner >= threshold || same >= threshold
    }
}

/**
 * The typed passkey: stored only as a salted hash, must match exactly (it's typed, not spoken),
 * 3 wrong tries lock it for 5 minutes, like the laptop.
 */
class Passkey(
    private val load: () -> String?,
    private val save: (String) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    enum class Result { OK, WRONG, LOCKED }

    private var wrong = 0
    private var lockedUntil = 0L

    val isSet get() = !load().isNullOrEmpty()

    fun set(passkey: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        save(enc(salt) + ":" + enc(hash(passkey.trim(), salt)))
    }

    fun check(typed: String): Result {
        if (clock() < lockedUntil) return Result.LOCKED
        val stored = load()?.split(":") ?: return Result.WRONG
        val salt = Base64.getDecoder().decode(stored[0])
        if (MessageDigest.isEqual(hash(typed.trim(), salt), Base64.getDecoder().decode(stored[1]))) {
            wrong = 0
            return Result.OK
        }
        wrong++
        if (wrong >= MAX_WRONG) {
            wrong = 0
            lockedUntil = clock() + LOCK_MS
            return Result.LOCKED
        }
        return Result.WRONG
    }

    private fun enc(bytes: ByteArray) = Base64.getEncoder().encodeToString(bytes)

    private fun hash(text: String, salt: ByteArray): ByteArray =
        SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(PBEKeySpec(text.toCharArray(), salt, 120_000, 256)).encoded

    companion object {
        const val MAX_WRONG = 3
        const val LOCK_MS = 5 * 60_000L
    }
}
