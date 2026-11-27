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

/** Is it the owner speaking? Always against the owner's voiceprint (owner's choice B, 1 Nov). */
class VoiceLock(
    private val embed: (ByteArray) -> DoubleArray,
    private val voiceprint: () -> DoubleArray?,
    private val log: (String) -> Unit = {},
    private val threshold: Double = VoiceMath.THRESHOLD,
) {
    private fun ownerScore(voice: DoubleArray): Double = voiceprint()?.let { VoiceMath.score(voice, it) } ?: 0.0

    fun isOwner(pcm: ByteArray): Boolean {
        val voice = runCatching { embed(pcm) }.getOrElse { log("Voice check failed"); return false }
        val score = ownerScore(voice)
        log("Voice match score %.2f".format(score))
        return score >= threshold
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
    // Wrong tries and the lockout, kept on the phone so restarting Nuero doesn't reset them (launch plan #15).
    private val loadTries: () -> Pair<Int, Long> = { 0 to 0L },
    private val saveTries: (Int, Long) -> Unit = { _, _ -> },
) {
    enum class Result { OK, WRONG, LOCKED }

    private var wrong: Int
    private var lockedUntil: Long

    init {
        val (w, until) = loadTries()
        wrong = w
        lockedUntil = until
    }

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
            saveTries(wrong, lockedUntil)
            return Result.OK
        }
        wrong++
        if (wrong >= MAX_WRONG) {
            wrong = 0
            lockedUntil = clock() + LOCK_MS
            saveTries(wrong, lockedUntil)
            return Result.LOCKED
        }
        saveTries(wrong, lockedUntil)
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
