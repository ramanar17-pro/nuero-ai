package com.ramanar.nuero.health

/** The food scanner's plain rules (no Android, so GitHub tests them). */
object ScanFrames {
    /** Pictures are shrunk to about 640 px on the long side: small to send, clear enough to see the food. */
    const val MAX_SIDE = 640
    const val JPEG_QUALITY = 70
    const val EVERY_MS = 1000L
    /** Average brightness (0-255) below this: too dark to see the food, so the torch is suggested. */
    const val DARK = 45.0

    /** Average brightness of ARGB pixels, 0 (black) to 255 (white). */
    fun brightness(pixels: IntArray): Double {
        if (pixels.isEmpty()) return 0.0
        var sum = 0.0
        for (p in pixels) {
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            sum += 0.299 * r + 0.587 * g + 0.114 * b
        }
        return sum / pixels.size
    }

    fun isDark(pixels: IntArray) = brightness(pixels) < DARK

    /** The size to shrink [width] x [height] to, keeping its shape; never enlarged. */
    fun fitWithin(width: Int, height: Int, max: Int = MAX_SIDE): Pair<Int, Int> {
        val long = maxOf(width, height)
        if (long <= max) return width to height
        val scale = max.toDouble() / long
        return maxOf(1, Math.round(width * scale).toInt()) to maxOf(1, Math.round(height * scale).toInt())
    }
}

/** Lets one picture through every [everyMs]; the camera gives about 30 a second. */
class FrameGate(private val everyMs: Long = ScanFrames.EVERY_MS, private val clock: () -> Long = System::currentTimeMillis) {
    private var last = Long.MIN_VALUE

    @Synchronized
    fun ready(): Boolean {
        val now = clock()
        if (last != Long.MIN_VALUE && now - last < everyMs) return false
        last = now
        return true
    }
}

/**
 * Gemini Live only answers after someone speaks, so a scanner opened by a button or a meal reminder used to wait
 * (real log, 13-23 Nov: no answer at all after meal reminders, or 27 s later). Nuero asks it to judge the picture
 * itself: from the 2nd picture of a scan (the 1st is often blurred while the camera focuses), and once more from
 * the [AGAIN]th if no answer came. A scan opened by voice (scan_food) already told Gemini, so only the second ask.
 * An ask that couldn't be sent (Nuero was talking) is offered again with the next picture.
 */
class ScanNudge {
    private var scan = -1
    private var frames = 0
    private var asked = 0

    /** One more picture of scan [scanId] reached Gemini: the text to ask now, or null. Call [sent] if it went. */
    @Synchronized
    fun onFrame(scanId: Int, byVoice: Boolean, answered: Boolean): String? {
        if (scanId != scan) {
            scan = scanId
            frames = 0
            asked = if (byVoice) 1 else 0
        }
        frames++
        if (answered) return null
        return when {
            asked == 0 && frames >= FIRST -> NOW
            asked == 1 && frames >= AGAIN -> NOW
            else -> null
        }
    }

    @Synchronized
    fun sent() {
        asked++
    }

    companion object {
        const val FIRST = 2
        const val AGAIN = 7
        val NOW: String get() = "Look at the latest scanner picture now. If you can see food, call report_meal straight " +
            "away, before saying anything. If you can't see it clearly, say only 'Hold it a little closer, ${com.ramanar.nuero.Address.inside}.'"
    }
}
