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
