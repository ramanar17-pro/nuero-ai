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
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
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
import com.ramanar.nuero.ui.Look
import com.ramanar.nuero.ui.TalkLayout
import com.ramanar.nuero.voice.PasskeyPrompt
import androidx.compose.ui.graphics.toArgb
import kotlinx.coroutines.delay
import com.ramanar.nuero.ui.FloatingDrop
import androidx.compose.foundation.layout.Box
import com.ramanar.nuero.memory.Reminders
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.settings.Settings as NueroSettings
import kotlinx.coroutines.flow.MutableStateFlow

/** How long the short answer stays on the scanner (B2) before the result (A3); a tap skips it. */
private const val ANSWER_ON_SCANNER_MS = 2500L

class MainActivity : ComponentActivity() {
    private val state = Nuero.state
    private val talking get() = state.value !is UiState.Idle && state.value !is UiState.Problem
    private lateinit var settings: NueroSettings
    private val checks = MutableStateFlow(0)  // bumped when the owner comes back from a settings screen
    private val stage = MutableStateFlow("talk")
    private val wrongMeal = MutableStateFlow(false)  // "That's wrong" was tapped on the meal card
    private val personalMode = MutableStateFlow(false)  // Settings.voiceMode, shown on the Talk screen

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
        if (settings.isSetUp && settings.passkeyHash != null) startHandsFree()
        personalMode.value = settings.personal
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
                        onShareLog = { shareLog() },
                        version = version,
                        onDone = { stage.value = "talk" },
                        permissions = {
                            val ask = rememberLauncherForActivityResult(
                                ActivityResultContracts.RequestMultiplePermissions()) { checks.value++ }
                            SettingsChecklist { ask.launch(AndroidPhone.PEOPLE_PERMISSIONS) }
                        })
                    "verify" -> VerifyVoiceScreen(onVerified = { stage.value = "newpasskey" }, onBack = { stage.value = "settings" })
                    "newpasskey" -> PasskeySetupScreen { typed ->
                        NueroService.passkey(settings).set(typed)
                        NueroLog.info("Passkey changed")
                        stage.value = "talk"
                    }
                    else -> Box {
                        val scanningAnywhere by Nuero.scanning.collectAsState()
                        val scanAlone by com.ramanar.nuero.health.ScanActivity.open.collectAsState()
                        val scanning = scanningAnywhere && !scanAlone  // the scanner on its own has the camera
                        val found by Nuero.mealReport.collectAsState()
                        val askingPasskey by PasskeyPrompt.showing.collectAsState()
                        // The passkey box is on Talk and on the scanner, so the result steps aside for it.
                        val showResult = found != null && !scanning && !askingPasskey
                        TalkScreen(covered = scanning || showResult)
                        if (scanning) {
                            LaunchedEffect(found) {
                                if (found == null) return@LaunchedEffect
                                delay(ANSWER_ON_SCANNER_MS)
                                Nuero.scanning.value = false
                            }
                            ScanScreen(this@MainActivity, listening = state.collectAsState().value.let {
                                it !is UiState.Idle && it !is UiState.Problem },
                                answer = found,
                                onAnswerTap = { Nuero.scanning.value = false },
                                onTalk = { openScanner() },
                                onClose = {
                                    Nuero.mealReport.value = null
                                    Nuero.scanning.value = false
                                })
                        }
                        found?.takeIf { showResult }?.let { report ->
                            DisposableEffect(Unit) {
                                systemBars(Look.Navy)  // A3 is dark blue edge to edge
                                onDispose { systemBars(Color.Black) }
                            }
                            LaunchedEffect(report) { wrongMeal.value = false }  // a new report replaces the old one
                            ResultCard(report, wrong = wrongMeal.collectAsState().value,
                                onDone = {
                                    Nuero.mealReport.value = null
                                    Nuero.scanning.value = false
                                },
                                onAgain = {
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
        Nuero.mealReport.value = null
        Nuero.newScan(byVoice = false)
        Nuero.scanning.value = true
        NueroLog.info("Food scanner opened")
        if (!talking && has(Manifest.permission.RECORD_AUDIO)) startTalking()
    }

    /**
     * The Normal / Personal switch. To Personal at once; back to Normal only with the typed passkey, so
     * someone else can't just tap their way past Personal mode.
     */
    private fun changeMode(personal: Boolean) {
        if (personal || settings.passkeyHash == null) {
            setMode(personal)
            return
        }
        Thread({
            val typed = PasskeyPrompt.ask() ?: return@Thread
            when (NueroService.passkey(settings).check(typed)) {
                com.ramanar.nuero.voice.Passkey.Result.OK -> runOnUiThread { setMode(false) }
                else -> NueroLog.info("Normal mode: wrong passkey, still Personal")
            }
        }, "nuero-mode").start()
    }

    private fun setMode(personal: Boolean) {
        settings.voiceMode = if (personal) NueroSettings.PERSONAL else NueroSettings.NORMAL
        personalMode.value = personal
        NueroLog.info(if (personal) "Personal mode: only the owner's voice" else "Normal mode: any voice")
    }

    /** Hands-free "Hey Nuero", if chosen; its 40 MB model is downloaded first if needed (on by default now). */
    private fun startHandsFree() {
        if (settings.listeningMode == com.ramanar.nuero.wake.ListeningMode.OFF) return
        com.ramanar.nuero.wake.Vosk.init(this)
        if (com.ramanar.nuero.wake.Vosk.ready) {
            NueroService.listen(this)
            return
        }
        Thread({
            runCatching { com.ramanar.nuero.wake.Vosk.download { } }
                .onSuccess { NueroService.listen(applicationContext) }
                .onFailure { NueroLog.info("Hands-free model download failed: ${it.javaClass.simpleName}") }
        }, "nuero-vosk-download").start()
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

    @Suppress("DEPRECATION")
    private fun systemBars(colour: Color) {
        window.statusBarColor = colour.toArgb()
        window.navigationBarColor = colour.toArgb()
    }

    /** Sends Nuero's log (never the key or passkey) to WhatsApp, Gmail... so problems can be fixed without a cable. */
    private fun shareLog() {
        val text = listOf("nuero.log.1", "nuero.log").map { java.io.File(filesDir, it) }.filter { it.exists() }
            .joinToString("") { it.readText() }.takeLast(20_000).ifEmpty { "(the log is empty)" }
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Nuero log").putExtra(Intent.EXTRA_TEXT, text)
        startActivity(Intent.createChooser(send, "Share Nuero's log"))
    }

    private fun has(permission: String) = ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    /** The phone settings Nuero's actions need, each switched on once by the owner. */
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
    private fun TalkScreen(covered: Boolean) {
        val current by state.collectAsState()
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
        TalkLayout(current, covered, healthOn = settings.mealsSetUp,
            onTalkOrStop = onTap,
            onScan = {
                openScanner()
                if (!has(Manifest.permission.RECORD_AUDIO)) askMic.launch(Manifest.permission.RECORD_AUDIO)
            },
            onSettings = { stage.value = "settings" },
            personal = personalMode.collectAsState().value,
            onMode = ::changeMode)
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
