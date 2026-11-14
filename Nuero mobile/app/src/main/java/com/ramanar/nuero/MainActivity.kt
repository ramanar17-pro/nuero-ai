package com.ramanar.nuero

import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ramanar.nuero.access.NueroAccess
import com.ramanar.nuero.actions.AndroidPhone
import com.ramanar.nuero.health.MealAlarm
import com.ramanar.nuero.health.MealSetupScreen
import com.ramanar.nuero.health.ScanScreen
import com.ramanar.nuero.health.ResultCard
import com.ramanar.nuero.settings.SettingsScreen
import com.ramanar.nuero.settings.VerifyVoiceScreen
import com.ramanar.nuero.ui.DropPainter
import com.ramanar.nuero.ui.FloatingDrop
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.foundation.layout.Box
import com.ramanar.nuero.memory.Reminders
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.settings.Settings as NueroSettings
import kotlinx.coroutines.flow.MutableStateFlow

class MainActivity : ComponentActivity() {
    private val state = Nuero.state
    private val level = Nuero.level
    private val talking get() = state.value !is UiState.Idle && state.value !is UiState.Problem
    private lateinit var settings: NueroSettings
    private val checks = MutableStateFlow(0)  // bumped when the owner comes back from a settings screen
    private val stage = MutableStateFlow("talk")
    private val wrongMeal = MutableStateFlow(false)  // "That's wrong" was tapped on the meal card

    /** First-time setup in order: Gemini key, passkey, voice; then the drop. Health is opened only from its link. */
    private fun nextStage() = when {
        !settings.isSetUp -> "setup"
        settings.passkeyHash == null -> "passkey"
        !VoiceEngine.hasVoiceprint -> "voice"
        else -> "talk"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        NueroLog.init(this)
        VoiceEngine.init(this)
        settings = NueroSettings(this)
        runCatching { Reminders.schedule(this) }  // make sure the next reminder's alarm is armed
        runCatching { MealAlarm.schedule(this) }  // and the next meal's
        if (settings.isSetUp && settings.passkeyHash != null) NueroService.listen(this)  // hands-free, if chosen
        stage.value = nextStage()
        val version = packageManager.getPackageInfo(packageName, 0).versionName
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                when (stage.collectAsState().value) {
                    "setup" -> SetupScreen { stage.value = nextStage() }
                    "passkey" -> PasskeySetupScreen { typed ->
                        NueroService.passkey(settings).set(typed)
                        NueroLog.info("Passkey set")
                        stage.value = nextStage()
                    }
                    "voice" -> VoiceSetupScreen(onDone = { stage.value = nextStage() },
                        onSkip = if (VoiceEngine.hasVoiceprint) ({ stage.value = nextStage() }) else null)
                    "meals" -> MealSetupScreen(settings) { stage.value = "talk" }
                    "settings" -> SettingsScreen(settings,
                        onVoice = { stage.value = "voice" },
                        onPasskey = { stage.value = "verify" },
                        onHealth = { stage.value = "meals" },
                        onDone = { stage.value = "talk" })
                    "verify" -> VerifyVoiceScreen(onVerified = { stage.value = "newpasskey" }, onBack = { stage.value = "settings" })
                    "newpasskey" -> PasskeySetupScreen { typed ->
                        NueroService.passkey(settings).set(typed)
                        NueroLog.info("Passkey changed")
                        stage.value = "talk"
                    }
                    else -> Box {
                        TalkScreen(version)
                        if (Nuero.scanning.collectAsState().value) {
                            ScanScreen(this@MainActivity, listening = state.collectAsState().value.let {
                                it !is UiState.Idle && it !is UiState.Problem },
                                onTalk = { openScanner() }, onClose = { Nuero.scanning.value = false })
                        }
                        Nuero.mealReport.collectAsState().value?.let { report ->
                            LaunchedEffect(report) { wrongMeal.value = false }  // a new report replaces the old one
                            ResultCard(report, wrong = wrongMeal.collectAsState().value,
                                onDone = {
                                    Nuero.mealReport.value = null
                                    Nuero.scanning.value = false
                                },
                                onAgain = {
                                    Nuero.mealReport.value = null
                                    openScanner()
                                },
                                onWrong = {
                                    // The card stays; the owner says what it was and Gemini calls report_meal again.
                                    wrongMeal.value = true
                                    if (!talking && has(Manifest.permission.RECORD_AUDIO)) startTalking()
                                })
                        }
                    }
                }
            }
        }
        handleScan(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleScan(intent)
    }

    /** The meal alarm or its notification asked for the food scanner. */
    private fun handleScan(intent: Intent?) {
        if (intent?.getBooleanExtra(MealAlarm.SCAN, false) != true) return
        intent.removeExtra(MealAlarm.SCAN)
        if (settings.mealsSetUp && stage.value == "talk") openScanner()
    }

    /** Shows the scanner and makes sure a conversation is running, so the pictures reach Gemini. */
    private fun openScanner() {
        Nuero.scanning.value = true
        NueroLog.info("Food scanner opened")
        if (!talking && has(Manifest.permission.RECORD_AUDIO)) startTalking()
    }

    private fun startTalking() {
        if (talking) return
        state.value = UiState.Connecting
        NueroService.start(this)
    }

    override fun onResume() {
        super.onResume()
        Nuero.screenVisible = true
        FloatingDrop.hide(this)
        checks.value++
    }

    override fun onPause() {
        Nuero.screenVisible = false
        if (talking) FloatingDrop.show(this) { NueroService.stop(this) }
        super.onPause()
    }

    private fun openSetting(action: String, withPackage: Boolean) {
        val intent = Intent(action)
        if (withPackage) intent.data = Uri.parse("package:$packageName")
        runCatching { startActivity(intent) }
    }

    /** The three phone settings Nuero's actions need, each switched on once by the owner. */
    /** Sends Nuero's log (never the key or passkey) to WhatsApp, Gmail... so problems can be fixed without a cable. */
    private fun shareLog() {
        val text = listOf("nuero.log.1", "nuero.log").map { java.io.File(filesDir, it) }.filter { it.exists() }
            .joinToString("") { it.readText() }.takeLast(20_000).ifEmpty { "(the log is empty)" }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Nuero log").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "Share Nuero's log"))
    }

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    @Composable
    private fun SettingsChecklist(askPeople: () -> Unit) {
        checks.collectAsState().value  // re-read when the owner comes back
        val rows = listOf(
            Triple("Open apps from the background", Settings.canDrawOverlays(this)) {
                openSetting(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) },
            Triple("Press Send, go home, lock screen", NueroAccess.isOn) {
                openSetting(Settings.ACTION_ACCESSIBILITY_SETTINGS, false) },
            Triple("Change brightness", Settings.System.canWrite(this)) {
                openSetting(Settings.ACTION_MANAGE_WRITE_SETTINGS, true) },
            Triple("Call (choose SIM), send SMS and read contacts", AndroidPhone.PEOPLE_PERMISSIONS.all { has(it) }) { askPeople() },
        )
        if (rows.all { it.second }) return
        Column(modifier = Modifier.fillMaxWidth().padding(top = 24.dp)) {
            Text("Allow Nuero to:", color = Color(0xFF9999BB), fontSize = 13.sp)
            for ((label, done, open) in rows) {
                Text(
                    (if (done) "✓ " else "○ ") + label + (if (done) "" else "  (tap)"),
                    color = if (done) Color(0xFF7FD69B) else Color.White,
                    fontSize = 15.sp,
                    modifier = Modifier.padding(vertical = 6.dp).clickable(enabled = !done) { open() },
                )
            }
        }
    }

    @Composable
    private fun TalkScreen(version: String?) {
        val current by state.collectAsState()
        val loudness by level.collectAsState()
        val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) startTalking() else state.value = UiState.Problem("Nuero needs the microphone to hear you.")
        }
        // An action needs permissions (contacts, calls, SMS): show Android's "Allow" pop-ups.
        val askPeople = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { checks.value++ }
        LaunchedEffect(Unit) { Nuero.permissionRequests.collect { askPeople.launch(it) } }
        val onTap = {
            when {
                talking -> NueroService.stop(this)
                ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                    PackageManager.PERMISSION_GRANTED -> startTalking()
                else -> askMic.launch(Manifest.permission.RECORD_AUDIO)
            }
            Unit
        }
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Drop(current, loudness, onTap)
            Spacer(Modifier.height(32.dp))
            Text(
                when (val s = current) {
                    UiState.Idle -> "Tap the drop to talk"
                    UiState.Connecting -> "Connecting..."
                    UiState.Listening -> "Listening"
                    UiState.Thinking -> "Thinking..."
                    UiState.Speaking -> "Speaking"
                    is UiState.Problem -> s.message
                },
                color = if (current is UiState.Problem) Color(0xFFFF8A80) else Color.White,
                fontSize = 18.sp,
            )
            Spacer(Modifier.height(8.dp))
            Text("Nuero $version", color = Color(0xFF666688), fontSize = 12.sp)
            PasskeyBar()
            SettingsChecklist { askPeople.launch(AndroidPhone.PEOPLE_PERMISSIONS) }
            Spacer(Modifier.height(16.dp))
            Text("Share log", color = Color(0xFF7777AA), fontSize = 13.sp,
                modifier = Modifier.padding(8.dp).clickable { shareLog() })
            Text("Settings", color = Color(0xFF7777AA), fontSize = 13.sp,
                modifier = Modifier.padding(8.dp).clickable(enabled = !talking) { stage.value = "settings" })
            Text("Nuero Health", color = Color(0xFF7777AA), fontSize = 13.sp,
                modifier = Modifier.padding(8.dp).clickable(enabled = !talking) { stage.value = "meals" })
        }
    }

    @Composable
    private fun Drop(current: UiState, loudness: Float, onTap: () -> Unit) {
        val active = current !is UiState.Idle && current !is UiState.Problem
        val breathe by rememberInfiniteTransition(label = "breathe").animateFloat(
            initialValue = 0f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2400, easing = LinearEasing), RepeatMode.Reverse), label = "b")
        val swell by animateFloatAsState(if (active) loudness else 0f, tween(120), label = "swell")
        // The laptop's water drop with Siri colours inside, swirling faster and glowing with the voice.
        var seconds by remember { mutableFloatStateOf(0f) }
        LaunchedEffect(Unit) {
            var start = 0L
            while (true) withFrameNanos { now ->
                if (start == 0L) start = now
                seconds = (now - start) / 1e9f
            }
        }
        Canvas(
            modifier = Modifier.size(300.dp).clickable(
                interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onTap),
        ) {
            val level = if (active) 0.15f + 0.85f * swell else 0.05f * breathe
            drawIntoCanvas { DropPainter.draw(it.nativeCanvas, size.minDimension, seconds, level, grey = current is UiState.Problem) }
        }
    }

    @Composable
    private fun SetupScreen(onDone: () -> Unit) {
        var key by remember { mutableStateOf("") }
        var name by remember { mutableStateOf(settings.ownerName) }
        var city by remember { mutableStateOf(settings.homeCity) }
        Column(
            modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Set up Nuero", color = Color.White, fontSize = 26.sp)
            Spacer(Modifier.height(8.dp))
            Text("Your Gemini key is kept encrypted on this phone only.", color = Color(0xFF9999BB), fontSize = 14.sp)
            Spacer(Modifier.height(20.dp))
            OutlinedTextField(
                value = key, onValueChange = { key = it }, label = { Text("Gemini API key") }, singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Your name") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(12.dp))
            OutlinedTextField(value = city, onValueChange = { city = it }, label = { Text("Home city") },
                singleLine = true, modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(24.dp))
            Button(
                onClick = {
                    settings.apiKey = key
                    settings.ownerName = name.ifBlank { "Ramanar" }
                    settings.homeCity = city.ifBlank { "Trichy" }
                    NueroLog.info("Setup saved")
                    onDone()
                },
                enabled = key.isNotBlank(),
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Save") }
        }
    }
}
