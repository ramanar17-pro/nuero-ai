package com.ramanar.nuero.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.NueroLog

/** The water drop drawn by [DropPainter], moving with Nuero's voice level. */
class DropView(context: Context, private val level: () -> Float) : View(context) {
    private val start = System.nanoTime()

    override fun onDraw(canvas: Canvas) {
        val t = (System.nanoTime() - start) / 1e9f
        DropPainter.draw(canvas, minOf(width, height).toFloat(), t, level())
        postInvalidateOnAnimation()
    }
}

/**
 * The small drop over any app while Nuero is in a conversation ("Display over other apps"), at the
 * bottom centre; Android keeps it there when the screen rotates. Tapping it ends the conversation.
 */
object FloatingDrop {
    private val main = Handler(Looper.getMainLooper())
    private var view: View? = null

    @SuppressLint("ClickableViewAccessibility")
    fun show(context: Context, onTap: () -> Unit) = main.post {
        if (view != null || !Settings.canDrawOverlays(context)) return@post
        val app = context.applicationContext
        val size = (110 * app.resources.displayMetrics.density).toInt()
        val drop = DropView(app) { Nuero.level.value }.apply {
            setOnTouchListener { _, event ->
                if (event.action == MotionEvent.ACTION_UP) onTap()
                true
            }
        }
        val params = WindowManager.LayoutParams(size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = (24 * app.resources.displayMetrics.density).toInt()
        }
        runCatching { app.getSystemService(WindowManager::class.java).addView(drop, params) }
            .onSuccess { view = drop }
            .onFailure { NueroLog.info("Floating drop failed: ${it.javaClass.simpleName}") }
    }

    fun hide(context: Context) = main.post {
        val drop = view ?: return@post
        view = null
        runCatching { context.applicationContext.getSystemService(WindowManager::class.java).removeView(drop) }
    }
}
