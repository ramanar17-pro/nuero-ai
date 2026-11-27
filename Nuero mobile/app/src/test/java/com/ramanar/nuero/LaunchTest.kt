package com.ramanar.nuero

import com.ramanar.nuero.brain.Brain
import com.ramanar.nuero.health.MealLog
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveAccess
import com.ramanar.nuero.live.Player
import com.ramanar.nuero.memory.Memory
import com.ramanar.nuero.voice.Passkey
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDateTime

/** The launch plan's changes (27 Nov) that run the same on any phone. */
class LaunchTest {
    @get:Rule val tmp = TemporaryFolder()

    @After
    fun backToSir() {
        Address.word = "sir"
    }

    // #8: each user's own name and form of address

    @Test
    fun nueroAddressesEachUserTheirOwnWay() {
        val entry = Memory.Entry("1", "reminder", "drink water", LocalDateTime.of(2026, 11, 27, 9, 0), LocalDateTime.of(2026, 11, 27, 10, 0))
        val at = LocalDateTime.of(2026, 11, 27, 10, 0, 20)
        assertEquals("Sir, it's 10:00 AM. Reminder: drink water.", Memory.sentence(entry, at))
        Address.word = "madam"
        assertEquals("Madam, it's 10:00 AM. Reminder: drink water.", Memory.sentence(entry, at))
        assertTrue(com.ramanar.nuero.actions.Tools.healthRules("", "", "").contains("Hold it a little closer, madam."))
        Address.word = "priya"
        assertEquals("Priya, it's 10:00 AM. Reminder: drink water.", Memory.sentence(entry, at))
        assertTrue(com.ramanar.nuero.actions.Tools.LOCKED.contains("locked, Priya."))
        assertEquals("Address the owner by their name, priya.", Address.rule("Priya"))
    }

    @Test
    fun geminiIsToldTheUsersOwnNameNotTheOwners() {
        val brain = Brain(File("../../shared/brain.json").readText())
        Address.word = "madam"
        val prompt = brain.phonePrompt("Priya", LocalDateTime.of(2026, 11, 27, 9, 0), Address.rule("Priya"))
        assertTrue(prompt.contains("'madam'") && prompt.contains("Priya"))
        assertFalse(prompt.contains("'sir'"))
        assertFalse(prompt.contains("Ramanar"))
    }

    // #6: the token server's answers

    @Test
    fun aTokenOpensTheLockedLiveAddress() {
        val ok = LiveAccess.parse(200, """{"token":"auth_tokens/abc123","model":"models/x"}""")
        assertTrue(ok is LiveAccess.Result.Ready)
        val url = (ok as LiveAccess.Result.Ready).url
        assertTrue(url.contains("v1alpha.GenerativeService.BidiGenerateContentConstrained?access_token=auth_tokens/abc123"))
        assertFalse(url.contains("key="))
    }

    @Test
    fun aDailyLimitIsSaidPlainly() {
        val limited = LiveAccess.parse(429, """{"error":"daily limit","say":"You've reached today's limit for Nuero."}""")
        assertEquals(LiveAccess.Result.Refused("You've reached today's limit for Nuero."), limited)
        assertTrue(LiveAccess.parse(502, "not json") is LiveAccess.Result.Refused)
        assertTrue(LiveAccess.parse(200, """{"token":"something-else"}""") is LiveAccess.Result.Refused)
    }

    // #10: saves that survive a crash; damaged files are kept

    @Test
    fun aSaveReplacesTheFileWholeAndLeavesNoTemporaryFile() {
        val file = File(tmp.root, "meals.json")
        SafeFile.write(file, "one")
        SafeFile.write(file, "two")
        assertEquals("two", file.readText())
        assertFalse(File(tmp.root, "meals.json.tmp").exists())
    }

    @Test
    fun aDamagedMemoryIsKeptAsideInsteadOfCrashingOrBeingLost() {
        val folder = File(tmp.root, "Nuero's folder").apply { mkdirs() }
        File(folder, "memory.json").writeText("{ broken")
        val memory = Memory(folder)  // used to crash on this
        assertEquals("I'm not remembering anything right now.", memory.summary())
        val kept = folder.listFiles()!!.filter { it.name.startsWith("memory.json.damaged-") }
        assertEquals(1, kept.size)
        assertEquals("{ broken", kept.first().readText())
    }

    @Test
    fun aDamagedMealLogIsKeptAside() {
        File(tmp.root, "meals.json").writeText("{ broken")
        MealLog(tmp.root)
        assertTrue(tmp.root.listFiles()!!.any { it.name.startsWith("meals.json.damaged-") && it.readText() == "{ broken" })
    }

    // #15: the passkey lockout survives a restart

    @Test
    fun restartingDoesNotResetWrongPasskeyTries() {
        var stored: String? = null
        var tries = 0 to 0L
        val now = 1_000_000L
        val make = { Passkey({ stored }, { stored = it }, { now }, { tries }, { w, until -> tries = w to until }) }
        make().set("right one")
        val first = make()
        assertEquals(Passkey.Result.WRONG, first.check("nope"))
        assertEquals(Passkey.Result.WRONG, first.check("nope"))
        // Nuero restarts: the third wrong try still locks it
        assertEquals(Passkey.Result.LOCKED, make().check("nope"))
        assertEquals(Passkey.Result.LOCKED, make().check("right one"))
    }

    // #14: Play streams nothing while Nuero talks

    @Test
    fun noSilenceIsStreamedWhileNueroTalksWhenAskedNot() {
        val sent = mutableListOf<String>()
        val player = object : Player {
            override fun play(pcm: ByteArray) {}
            override fun clear() {}
            override fun isBusy() = true
        }
        val talk = Conversation({ sent += it }, player, { 0L }, {}, {}, sendSilence = false)
        talk.onMic(ByteArray(3200))
        assertTrue(sent.isEmpty())
    }
}
