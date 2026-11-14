package com.ramanar.nuero.ui

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** The laptop's water drop (nuero/orb/drop.py) on Android: Siri-style lights swirling inside real-looking water. */
object DropPainter {
    // (colour, orbit x speed, orbit y speed, phase), as on the laptop: mixed normally so overlaps stay coloured.
    private val LIGHTS = listOf(
        Light(Color.rgb(255, 45, 150), 0.83f, 1.11f, 0.0f),  // magenta
        Light(Color.rgb(40, 120, 255), -1.07f, 0.71f, 1.9f),  // blue
        Light(Color.rgb(40, 230, 220), 0.61f, -0.97f, 3.7f),  // cyan
        Light(Color.rgb(150, 70, 255), -0.73f, -1.23f, 5.1f),  // purple
    )

    private class Light(val colour: Int, val sx: Float, val sy: Float, val phase: Float)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    /** 0..1 double-thump pulse ("lub-dub"). */
    fun heartbeat(t: Float, bpm: Float = 72f): Float {
        val phase = (t * bpm / 60f) % 1f
        val lub = exp(-((phase - 0.08f) / 0.05f).let { it * it })
        val dub = 0.6f * exp(-((phase - 0.30f) / 0.06f).let { it * it })
        return minOf(1f, lub + dub)
    }

    /** The drop's radius in a square of [size]: it breathes, and swells with the voice. */
    fun radius(size: Float, t: Float, level: Float): Float {
        val breathe = 0.010f * sin(2f * PI.toFloat() * t / 4f)
        return size * 0.26f * (1f + breathe + 0.06f * level.coerceIn(0f, 1f) * heartbeat(t))
    }

    @Synchronized
    fun draw(canvas: Canvas, size: Float, t: Float, level: Float, grey: Boolean = false) {
        val lvl = level.coerceIn(0f, 1f)
        val cx = size / 2
        val cy = size / 2 - size * 0.02f
        val r = radius(size, t, lvl)
        val drop = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }

        // 1. shadow on the screen (light from the top-left), with light focused inside it
        val sx = cx + r * 0.28f
        val sy = cy + r * 0.30f
        radial(sx, sy, r * 1.15f, intArrayOf(argb(0, 0, 0, 0), argb(55, 0, 0, 0), argb(0, 0, 0, 0)), floatArrayOf(0f, 0.7f, 1f))
        canvas.drawCircle(sx, sy, r * 1.15f, paint)
        radial(cx + r * 0.55f, cy + r * 0.62f, r * 0.45f, intArrayOf(argb(120, 255, 255, 255), argb(0, 255, 255, 255)))
        canvas.drawOval(cx + r * 0.10f, cy + r * 0.24f, cx + r * 1.0f, cy + r * 1.0f, paint)

        canvas.save()
        canvas.clipPath(drop)
        // 2. the water
        radial(cx - r * 0.25f, cy - r * 0.3f, r * 1.3f,
            intArrayOf(argb(120, 120, 170, 225), argb(165, 60, 110, 185), argb(200, 25, 55, 120)), floatArrayOf(0f, 0.7f, 1f))
        canvas.drawPath(drop, paint)
        // 3. Siri-style lights: faint when quiet, glowing while speaking
        val spin = t * (0.5f + 1.6f * lvl)
        for (light in LIGHTS) {
            val orbit = r * (0.26f + 0.10f * lvl)
            val px = cx + orbit * sin(light.sx * spin + light.phase)
            val py = cy + orbit * 0.8f * cos(light.sy * spin + light.phase)
            val alpha = (35 + 130 * lvl).toInt()
            radial(px, py, r * (0.50f + 0.30f * lvl), intArrayOf(withAlpha(light.colour, alpha), withAlpha(light.colour, 0)))
            canvas.drawPath(drop, paint)
        }
        // 4. the dark edge of a real drop
        radial(cx, cy, r, intArrayOf(argb(0, 0, 0, 0), argb(0, 0, 0, 0), argb(70, 10, 20, 40), argb(150, 10, 20, 40)),
            floatArrayOf(0f, 0.72f, 0.93f, 1f))
        canvas.drawPath(drop, paint)
        if (grey) {
            paint.shader = null
            paint.color = argb(200, 120, 120, 125)
            canvas.drawPath(drop, paint)
        }
        canvas.restore()

        // 5. highlights: a small sharp reflection top-left, and a faint one opposite
        canvas.save()
        canvas.translate(cx - r * 0.40f, cy - r * 0.44f)
        canvas.rotate(-40f)
        radial(0f, 0f, r * 0.30f, intArrayOf(argb(120, 255, 255, 255), argb(0, 255, 255, 255)))
        canvas.drawOval(-r * 0.30f, -r * 0.20f, r * 0.30f, r * 0.20f, paint)
        paint.shader = null
        paint.color = argb(240, 255, 255, 255)
        canvas.drawOval(-r * 0.13f, -r * 0.07f, r * 0.13f, r * 0.07f, paint)
        canvas.restore()
        paint.color = argb(90, 255, 255, 255)
        canvas.drawOval(cx + r * 0.46f, cy + r * 0.465f, cx + r * 0.58f, cy + r * 0.535f, paint)
    }

    private fun radial(x: Float, y: Float, radius: Float, colours: IntArray, stops: FloatArray? = null) {
        paint.color = Color.WHITE
        paint.shader = RadialGradient(x, y, maxOf(radius, 0.1f), colours, stops, Shader.TileMode.CLAMP)
    }

    private fun argb(a: Int, r: Int, g: Int, b: Int) = Color.argb(a, r, g, b)
    private fun withAlpha(colour: Int, a: Int) = Color.argb(a, Color.red(colour), Color.green(colour), Color.blue(colour))
}
