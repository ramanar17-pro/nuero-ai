package com.ramanar.nuero.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.WindowManager
import android.widget.FrameLayout
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.UiState

/**
 * The orb on its own, like the laptop's: when "Hey Nuero" is said with the phone locked or the screen
 * off, this lights the screen and shows the drop over the lock screen. It closes when the conversation ends.
 */
class OrbActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private val watch = object : Runnable {
        override fun run() {
            val state = Nuero.state.value
            if (state is UiState.Idle || state is UiState.Problem) finish() else main.postDelayed(this, 300)
        }
    }

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        } else {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON)
        }
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val size = (FloatingDrop.SIZE_DP * resources.displayMetrics.density).toInt()
        val drop = DropView(this) { Nuero.level.value }
        setContentView(FrameLayout(this).apply {
            addView(drop, FrameLayout.LayoutParams(size, size, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply {
                bottomMargin = (FloatingDrop.MARGIN_DP * resources.displayMetrics.density).toInt()
            })
        })
        visible = true
        main.postDelayed(watch, 300)
    }

    override fun onDestroy() {
        visible = false
        main.removeCallbacks(watch)
        super.onDestroy()
    }

    companion object {
        @Volatile var visible = false
    }
}
