package com.ramanar.nuero

import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.health.FrameGate
import com.ramanar.nuero.health.ScanFrames
import com.ramanar.nuero.live.LiveProtocol
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class ScanTest {
    @Test
    fun aPictureGoesToLiveAsRealtimeVideo() {
        // The exact shape the real Live API accepted from the laptop on 12 Nov (it named the apple on the plate).
        val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 1, 2, 3)
        val video = JSONObject(LiveProtocol.video(jpeg)).getJSONObject("realtimeInput").getJSONObject("video")
        assertEquals("image/jpeg", video.getString("mimeType"))
        assertEquals(jpeg.toList(), Base64.getDecoder().decode(video.getString("data")).toList())
    }

    @Test
    fun picturesAreShrunkToAbout640Pixels() {
        assertEquals(640 to 480, ScanFrames.fitWithin(1280, 960))
        assertEquals(360 to 640, ScanFrames.fitWithin(720, 1280))  // portrait
        assertEquals(400 to 300, ScanFrames.fitWithin(400, 300))  // already small: never enlarged
    }

    @Test
    fun darkPicturesAreNoticed() {
        val night = IntArray(100) { 0xFF101010.toInt() }
        val plate = IntArray(100) { 0xFFC8B496.toInt() }
        assertTrue(ScanFrames.isDark(night))
        assertFalse(ScanFrames.isDark(plate))
        assertEquals(255.0, ScanFrames.brightness(IntArray(4) { 0xFFFFFFFF.toInt() }), 0.01)
        assertTrue(Tools.healthRules("", "", "").contains("torch"))
        assertTrue(Tools.healthRules("", "", "").contains("several dishes"))
        // Fast: one short sentence after the scan; the menu stays on the screen.
        assertTrue(Tools.healthRules("", "", "").contains("ONE short sentence"))
        assertTrue(Tools.healthRules("", "", "").contains("Tomorrow's plan is on your screen."))
        assertFalse(Tools.healthRules("", "", "").contains("wait for two or three pictures"))
    }

    @Test
    fun theScannerShowsOneShortAnswer() {
        fun report(foods: List<String>, improve: String) =
            com.ramanar.nuero.health.MealReport(foods, 95, "", improve, null, emptyList())
        assertEquals("Apple and banana, 95%.\nAdd some protein.", report(listOf("apple", "banana"), "add some protein.").shortLine)
        assertEquals("Idli, sambar and vada, 95%.", report(listOf("idli", "sambar", "vada"), "").shortLine)
        assertEquals("Dosa, 95%.", report(listOf("dosa"), " ").shortLine)
    }

    @Test
    fun onePictureASecond() {
        var now = 0L
        val gate = FrameGate(1000) { now }
        assertTrue(gate.ready())
        now = 500
        assertFalse(gate.ready())
        now = 999
        assertFalse(gate.ready())
        now = 1000
        assertTrue(gate.ready())
        now = 1100
        assertFalse(gate.ready())
    }

    @Test
    fun scanFoodIsAPhoneActionWithItsPhrases() {
        val scan = Tools.health.first { it.name == "scan_food" }
        for (phrase in listOf("see my food", "is this healthy?", "en saapadu paaru")) {
            assertTrue(phrase, scan.description.contains(phrase))
        }
        val rules = Tools.healthRules("", "", "")
        assertTrue(rules.contains("call scan_food"))
        assertTrue(rules.contains("Hold it a little closer, sir."))
    }

    @Test
    fun aButtonScanAsksGeminiFromTheSecondPicture() {
        val n = com.ramanar.nuero.health.ScanNudge()
        assertEquals(null, n.onFrame(1, byVoice = false, answered = false))
        assertEquals(com.ramanar.nuero.health.ScanNudge.NOW, n.onFrame(1, byVoice = false, answered = false))
        // Nuero was talking, so it wasn't sent: offered again with the next picture.
        assertEquals(com.ramanar.nuero.health.ScanNudge.NOW, n.onFrame(1, byVoice = false, answered = false))
        n.sent()
        repeat(3) { assertEquals(null, n.onFrame(1, byVoice = false, answered = false)) }  // pictures 4 to 6
        assertEquals(com.ramanar.nuero.health.ScanNudge.NOW, n.onFrame(1, byVoice = false, answered = false))  // 7th
        n.sent()
        repeat(10) { assertEquals(null, n.onFrame(1, byVoice = false, answered = false)) }  // never a third time
    }

    @Test
    fun aVoiceScanOnlyAsksOnceMoreAndAnAnswerStopsIt() {
        val n = com.ramanar.nuero.health.ScanNudge()
        repeat(6) { assertEquals(null, n.onFrame(1, byVoice = true, answered = false)) }
        assertEquals(com.ramanar.nuero.health.ScanNudge.NOW, n.onFrame(1, byVoice = true, answered = false))
        n.sent()
        // "Scan again" is a new scan; once the answer is in, nothing more is asked.
        assertEquals(null, n.onFrame(2, byVoice = false, answered = false))
        assertEquals(null, n.onFrame(2, byVoice = false, answered = true))
    }
}
