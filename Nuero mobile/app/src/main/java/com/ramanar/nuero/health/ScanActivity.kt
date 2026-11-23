package com.ramanar.nuero.health

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.ContextCompat
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.NueroService
import com.ramanar.nuero.UiState
import com.ramanar.nuero.ui.FloatingDrop
import com.ramanar.nuero.ui.Look
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The food scanner on its own (owner, 23 Nov): a meal reminder, or "see my food" with Nuero's app closed,
 * opens only the scanner, not the whole app. The close mark (or Done on the result) closes it and goes back
 * to whatever was on the phone before.
 */
class ScanActivity : ComponentActivity() {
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
        open.value = true
        if (!intent.getBooleanExtra(BY_VOICE, false)) newScan()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                val found by Nuero.mealReport.collectAsState()
                val state by Nuero.state.collectAsState()
                val listening = state !is UiState.Idle && state !is UiState.Problem
                var showResult by remember { mutableStateOf(false) }
                var wrong by remember { mutableStateOf(false) }
                LaunchedEffect(found) {
                    if (found == null) {
                        showResult = false
                        return@LaunchedEffect
                    }
                    wrong = false
                    delay(ANSWER_ON_SCANNER_MS)
                    showResult = true
                }
                val report = found
                if (report != null && showResult) {
                    SideEffect { bars(Look.Navy.toArgb()) }  // A3 is dark blue edge to edge
                    ResultCard(report, wrong = wrong,
                        onDone = { close() },
                        onAgain = { newScan() },
                        onWrong = {
                            wrong = true
                            talk()
                        })
                } else {
                    SideEffect { bars(android.graphics.Color.BLACK) }
                    ScanScreen(this, listening = listening, answer = found,
                        onAnswerTap = { showResult = true },
                        onTalk = { talk() },
                        onClose = { close() })
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun bars(colour: Int) {
        window.statusBarColor = colour
        window.navigationBarColor = colour
    }

    /** A new scan: the last answer goes, and a conversation runs so the pictures reach Gemini. */
    private fun newScan() {
        Nuero.mealReport.value = null
        Nuero.newScan(byVoice = false)
        Nuero.scanning.value = true
        NueroLog.info("Food scanner opened")
        talk()
    }

    private fun talk() {
        val state = Nuero.state.value
        val talking = state !is UiState.Idle && state !is UiState.Problem
        if (talking) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        NueroService.start(this)
    }

    /** The close mark or Done: the scanner goes, and so does the conversation it started. */
    private fun close() {
        Nuero.mealReport.value = null
        Nuero.scanning.value = false
        val state = Nuero.state.value
        if (state !is UiState.Idle && state !is UiState.Problem) NueroService.stop(this)
        NueroLog.info("Food scanner closed")
        finish()
    }

    override fun onResume() {
        super.onResume()
        Nuero.screenVisible = true
        FloatingDrop.hide(this)
    }

    override fun onPause() {
        Nuero.screenVisible = false
        super.onPause()
    }

    override fun onDestroy() {
        open.value = false
        if (isFinishing) Nuero.scanning.value = false
        super.onDestroy()
    }

    companion object {
        /** Shown on its own; the app's own screen then doesn't draw a second scanner (one camera). */
        val open = MutableStateFlow(false)
        private const val BY_VOICE = "by_voice"
        private const val ANSWER_ON_SCANNER_MS = 2500L

        fun intent(context: Context, byVoice: Boolean = false): Intent = Intent(context, ScanActivity::class.java)
            .putExtra(BY_VOICE, byVoice)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
    }
}
