package com.ramanar.nuero.health

/** The food scanner's plain rules (no Android, so GitHub tests them). */
object ScanFrames {
    /** Pictures are shrunk to about 640 px on the long side: small to send, clear enough to see the food. */
    const val MAX_SIDE = 640
    const val JPEG_QUALITY = 70
    const val EVERY_MS = 1000L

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
