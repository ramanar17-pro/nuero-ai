package com.ramanar.nuero.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.NueroService
import com.ramanar.nuero.voice.LineRecorder
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.voice.VoiceLock
import com.ramanar.nuero.wake.ListeningMode
import com.ramanar.nuero.wake.Vosk

private val Grey = Color(0xFF9999BB)
private val Picked = Color(0xFF8AE6FF)
const val RELEASES = "https://github.com/ramanar17-pro/nuero-ai/releases/latest"

/** Nuero's settings: name, city, language, hands-free, voice, passkey, Health and updates. */
@Composable
fun SettingsScreen(
    settings: Settings,
    onVoice: () -> Unit,
    onPasskey: () -> Unit,
    onHealth: () -> Unit,
    onShareLog: () -> Unit,
    version: String?,
    onDone: () -> Unit,
    permissions: @Composable () -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf(settings.ownerName) }
    var city by remember { mutableStateOf(settings.homeCity) }
    var language by remember { mutableStateOf(settings.language) }
    var mode by remember { mutableStateOf(settings.listeningMode) }
    var address by remember { mutableStateOf(settings.addressAs) }
    var downloading by remember { mutableStateOf<Float?>(null) }
    var problem by remember { mutableStateOf("") }

    fun pickMode(choice: String) {
        problem = ""
        if (choice == ListeningMode.OFF || Vosk.ready) {
            mode = choice
            return
        }
        downloading = 0f
        Thread({
            try {
                Vosk.init(context)
                Vosk.download { downloading = it }
                mode = choice
            } catch (e: Exception) {
                NueroLog.info("Hands-free model download failed: ${e.javaClass.simpleName}")
                problem = "Couldn't download the hands-free model. Check the internet and try again."
            } finally {
                downloading = null
            }
        }, "nuero-vosk-download").start()
    }

    Column(modifier = Modifier.fillMaxSize().background(Color.Black).verticalScroll(rememberScrollState()).padding(24.dp)) {
        Spacer(Modifier.height(24.dp))
        Text("Settings", color = Color.White, fontSize = 26.sp)
        permissions()
        Spacer(Modifier.height(16.dp))
        OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Your name") },
            singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = city, onValueChange = { city = it }, label = { Text("Home city") },
            singleLine = true, modifier = Modifier.fillMaxWidth())

        if (com.ramanar.nuero.Edition.play) {
            Heading("Nuero calls you")
            Choices(listOf("sir" to "Sir", "madam" to "Madam", name.trim() to "By my name").filter { it.first.isNotBlank() },
                address) { address = it }
        }

        Heading("Nuero answers in")
        Choices(listOf("auto" to "The language I speak", "english" to "Always English", "tamil" to "Always Tamil"), language) {
            language = it
        }

        Heading("Hands-free \"Hey Nuero\"")
        Choices(ListeningMode.ALL.map { it to ListeningMode.label(it) }, mode) { if (downloading == null) pickMode(it) }
        downloading?.let {
            Text("Downloading the hands-free model (about 40 MB)…", color = Grey, fontSize = 13.sp)
            LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp))
        }
        if (problem.isNotEmpty()) Text(problem, color = Color(0xFFFF8A80), fontSize = 13.sp)
        Text("Hands-free keeps the microphone on, so it uses more battery. \"Only while charging\" costs nothing. " +
            "Realme phones may stop it unless Nuero's battery is set to \"No restrictions\" and Autostart is on.  (tap)",
            color = Grey, fontSize = 12.sp,
            modifier = Modifier.padding(top = 4.dp).clickable { openAppSettings(context) })

        Heading("More")
        Link("Re-record my voice", onVoice)
        Link("Change passkey (your voice is checked first)", onPasskey)
        Link("Nuero Health", onHealth)
        // Play: feedback with the log (it never has the key or passkey); updates come from Play itself.
        Link(if (com.ramanar.nuero.Edition.play) "Send feedback" else "Share log", onShareLog)
        if (!com.ramanar.nuero.Edition.play) Link("Check for updates (opens GitHub)") {
            runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(RELEASES)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
        Text("Nuero $version", color = Grey, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))

        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                settings.ownerName = name.trim().ifBlank { settings.ownerName }
                if (com.ramanar.nuero.Edition.play && address.isNotBlank()) settings.addressAs = address
                settings.homeCity = city.ifBlank { "Trichy" }
                settings.language = language
                settings.listeningMode = mode
                NueroLog.info("Settings saved: language $language, hands-free $mode")
                NueroService.listen(context)
                onDone()
            },
            enabled = downloading == null,
            modifier = Modifier.fillMaxWidth(),
        ) { Text("Save") }
        Spacer(Modifier.height(24.dp))
    }
}

/** "Change passkey": the owner says one sentence first, and only his own voice opens the passkey screen. */
@Composable
fun VerifyVoiceScreen(onVerified: () -> Unit, onBack: () -> Unit) {
    var status by remember { mutableStateOf("Tap below, then say: \"Nuero, I want to change my passkey.\"") }
    var busy by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp)) {
        Spacer(Modifier.height(48.dp))
        Text("Change passkey", color = Color.White, fontSize = 26.sp)
        Spacer(Modifier.height(12.dp))
        Text(status, color = Grey, fontSize = 15.sp)
        Spacer(Modifier.height(24.dp))
        Button(
            onClick = {
                busy = true
                status = "Listening…"
                Thread({
                    val ready = VoiceEngine.hasVoiceprint && VoiceEngine.modelsReady
                    val line = if (ready) LineRecorder.record() else null
                    val ok = line != null && VoiceLock(VoiceEngine::embed, VoiceEngine::voiceprint, NueroLog::info).isOwner(line)
                    busy = false
                    if (ok) {
                        NueroLog.info("Passkey change: owner's voice confirmed")
                        onVerified()
                    } else {
                        NueroLog.info("Passkey change refused: voice not recognised")
                        status = if (!ready) "Record your voice first (Settings → Re-record my voice)."
                        else "That didn't sound like you. Try again in a quiet place, close to the phone."
                    }
                }, "nuero-verify").start()
            },
            enabled = !busy,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (busy) "Listening…" else "Check my voice") }
        Text("Back", color = Color(0xFF7777AA), fontSize = 14.sp, modifier = Modifier.padding(top = 16.dp).clickable { onBack() })
    }
}

private fun openAppSettings(context: Context) = runCatching {
    context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
        .setData(Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

@Composable
private fun Heading(text: String) {
    Spacer(Modifier.height(20.dp))
    Text(text, color = Color.White, fontSize = 17.sp)
}

@Composable
private fun Link(text: String, onClick: () -> Unit) {
    Text(text, color = Picked, fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 8.dp))
}

@Composable
private fun Choices(options: List<Pair<String, String>>, chosen: String, onPick: (String) -> Unit) {
    Column(modifier = Modifier.padding(vertical = 4.dp)) {
        for ((key, label) in options) {
            val on = key == chosen
            Text((if (on) "● " else "○ ") + label, color = if (on) Picked else Color.White, fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth().clickable { onPick(key) }.padding(vertical = 5.dp))
        }
    }
}
