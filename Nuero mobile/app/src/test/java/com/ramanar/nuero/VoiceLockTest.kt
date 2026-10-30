package com.ramanar.nuero

import com.ramanar.nuero.voice.Passkey
import com.ramanar.nuero.voice.VoiceLock
import com.ramanar.nuero.voice.VoiceMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceLockTest {
    @Test
    fun combinedScoreIsTheAverageOfTheTwoModels() {
        // Same maths as the laptop's tests/test_voicelock.py.
        val a = VoiceMath.combine(listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 2f, 0f)))
        val b = VoiceMath.combine(listOf(floatArrayOf(0.6f, 0.8f), floatArrayOf(0f, 0f, 1f)))
        assertEquals((0.6 + 0.0) / 2, VoiceMath.score(a, b), 1e-6)
        assertEquals(1.0, VoiceMath.score(a, a), 1e-6)
    }

    @Test
    fun voiceprintKeepsBothModelsBalanced() {
        val clips = listOf(
            VoiceMath.combine(listOf(floatArrayOf(1f, 0f), floatArrayOf(0f, 1f))),
            VoiceMath.combine(listOf(floatArrayOf(0f, 1f), floatArrayOf(0f, 1f))),
        )
        val print = VoiceMath.voiceprint(clips, listOf(2, 2))
        val first = Math.sqrt(print[0] * print[0] + print[1] * print[1])
        val second = Math.sqrt(print[2] * print[2] + print[3] * print[3])
        assertEquals(first, second, 1e-6)
        assertEquals(1.0, VoiceMath.score(print, print), 1e-6)
    }

    private fun vec(x: Double, y: Double) = doubleArrayOf(x, y)

    @Test
    fun ownerAndOthers() {
        val voices = mapOf(
            "owner" to vec(0.9, 0.436), "other" to vec(0.2, 0.98), "start" to vec(0.2, 0.98),
        )
        val lock = VoiceLock({ voices.getValue(String(it)) }, { vec(1.0, 0.0) }, threshold = 0.8)
        assertTrue(lock.isOwner("owner".toByteArray()))
        assertFalse(lock.isOwner("other".toByteArray()))
        // After a right passkey, that voice is this conversation's voice.
        lock.startSession("start".toByteArray())
        assertTrue(lock.sameSpeaker("other".toByteArray()))
        lock.endSession()
        assertFalse(lock.sameSpeaker("other".toByteArray()))
        assertTrue(lock.sameSpeaker("owner".toByteArray()))  // the owner is always welcome
    }

    @Test
    fun aVoiceThatCantBeCheckedIsNotTheOwner() {
        val lock = VoiceLock({ throw IllegalStateException("too short") }, { vec(1.0, 0.0) })
        assertFalse(lock.isOwner(ByteArray(10)))
    }

    @Test
    fun passkeyMustMatchExactlyAndLocksAfterThreeWrong() {
        var stored: String? = null
        var now = 0L
        val passkey = Passkey({ stored }, { stored = it }, { now })
        assertFalse(passkey.isSet)
        passkey.set("Moon#River7")
        assertTrue(passkey.isSet)
        assertFalse(stored!!.contains("Moon"))  // only a salted hash is kept
        assertEquals(Passkey.Result.OK, passkey.check("Moon#River7"))
        assertEquals(Passkey.Result.OK, passkey.check(" Moon#River7 "))
        assertEquals(Passkey.Result.WRONG, passkey.check("moon#river7"))
        assertEquals(Passkey.Result.WRONG, passkey.check("Moon#River"))
        assertEquals(Passkey.Result.LOCKED, passkey.check("guess"))
        assertEquals(Passkey.Result.LOCKED, passkey.check("Moon#River7"))  // even the right one, for 5 minutes
        now += Passkey.LOCK_MS + 1
        assertEquals(Passkey.Result.OK, passkey.check("Moon#River7"))
    }
}
