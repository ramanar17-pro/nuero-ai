package com.ramanar.nuero

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.ramanar.nuero.voice.LineRecorder
import com.ramanar.nuero.voice.PasskeyPrompt
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.voice.VoiceMath
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile

/** The same 20 lines as the laptop's tools/record_voice.py: sentences, then the short phrases the old model got wrong. */
val VOICE_LINES = listOf(
    "Hey Nuero, open my downloads folder.", "The quick brown fox jumps over the lazy dog.",
    "Please play some relaxing music on YouTube.", "What is the weather going to be like tomorrow?",
    "Turn the volume up a little bit.", "I need to write an email to my teacher.",
    "Search Google for the best laptops this year.", "Open Visual Studio Code and Google Chrome.",
    "My voice is my password, so listen carefully.", "Thank you Nuero, that is all for now.",
    "Hey Nuero.", "Hey Nuero, turn off.", "Turn off.", "Hey Nuero, open YouTube.", "What's the weather today?",
    "Hey Nuero, call Amma.", "Play Believer on YouTube.", "Vanakkam Nuero, eppadi irukeenga?",
    "Send a WhatsApp message to Mani.", "Hey Nuero, what time is it?",
)

private val Dim = Color(0xFF9999BB)

@Composable
private fun Page(content: @Composable () -> Unit) = Column(
    modifier = Modifier.fillMaxSize().background(Color.Black).padding(24.dp),
    verticalArrangement = Arrangement.Center,
) { content() }

/** Set the typed passkey: twice, at least 6 characters, stored only as a salted hash. */
@Composable
fun PasskeySetupScreen(onSave: (String) -> Unit) = Page {
    var first by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    val problem = when {
        first.isEmpty() -> null
        first.trim().length < 6 -> "Use at least 6 characters."
        again.isNotEmpty() && again.trim() != first.trim() -> "Those don't match."
        else -> null
    }
    Text("Set your passkey", color = Color.White, fontSize = 26.sp)
    Spacer(Modifier.height(8.dp))
    Text("If Nuero doesn't recognise the voice, it asks for this. Capitals, numbers and symbols count.",
        color = Dim, fontSize = 14.sp)
    Spacer(Modifier.height(20.dp))
    for ((label, value, set) in listOf(
        Triple("Passkey", first) { v: String -> first = v },
        Triple("Type it again", again) { v: String -> again = v },
    )) {
        OutlinedTextField(value = value, onValueChange = set, label = { Text(label) }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(12.dp))
    }
    problem?.let { Text(it, color = Color(0xFFFF8A80), fontSize = 14.sp) }
    Spacer(Modifier.height(12.dp))
    Button(onClick = { onSave(first.trim()) }, enabled = problem == null && first.isNotEmpty() && again.trim() == first.trim(),
        modifier = Modifier.fillMaxWidth()) { Text("Save passkey") }
}

private fun saveWav(file: File, pcm: ByteArray) = RandomAccessFile(file, "rw").use { f ->
    f.setLength(0)
    fun int(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte(), (v shr 16).toByte(), (v shr 24).toByte()))
    fun short(v: Int) = f.write(byteArrayOf(v.toByte(), (v shr 8).toByte()))
    f.write("RIFF".toByteArray()); int(36 + pcm.size); f.write("WAVEfmt ".toByteArray())
    int(16); short(1); short(1); int(16_000); int(32_000); short(2); short(16)
    f.write("data".toByteArray()); int(pcm.size); f.write(pcm)
}

/** Teach Nuero the owner's voice on this phone: download the models once, read 20 lines, learn. */
@Composable
fun VoiceSetupScreen(onDone: () -> Unit, onSkip: (() -> Unit)?) = Page {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf("intro") }
    var progress by remember { mutableFloatStateOf(0f) }
    var line by remember { mutableStateOf(0) }
    var hint by remember { mutableStateOf("") }

    fun run() = scope.launch(Dispatchers.IO) {
        try {
            if (!VoiceEngine.modelsReady) {
                phase = "download"
                VoiceEngine.downloadModels { progress = it }
            }
            phase = "record"
            VoiceEngine.samplesDir.mkdirs()
            val clips = VOICE_LINES.indices.map { i ->
                line = i
                hint = "Say it now"
                var pcm = LineRecorder.record()
                while (pcm == null) {
                    hint = "I didn't hear that. Please say it again."
                    pcm = LineRecorder.record()
                }
                saveWav(File(VoiceEngine.samplesDir, "line_%02d.wav".format(i + 1)), pcm)
                pcm
            }
            phase = "learn"
            val voices = clips.map { VoiceEngine.embed(it) }
            val sizes = VoiceEngine.sizes()
            VoiceEngine.saveVoiceprint(VoiceMath.voiceprint(voices, sizes))
            // Each line against a voiceprint built without it: how sure Nuero is of the owner here.
            val own = voices.indices.map { i ->
                VoiceMath.score(voices[i], VoiceMath.voiceprint(voices.filterIndexed { j, _ -> j != i }, sizes))
            }
            NueroLog.info("Voice setup done: own scores %.2f to %.2f (bar %.2f)".format(own.min(), own.max(), VoiceMath.THRESHOLD))
            phase = "done"
        } catch (e: Exception) {
            NueroLog.info("Voice setup failed: ${e.javaClass.simpleName}")
            phase = "error"
        }
    }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) run() }
    val start = {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) run()
        else askMic.launch(Manifest.permission.RECORD_AUDIO)
        Unit
    }

    Text("Teach Nuero your voice", color = Color.White, fontSize = 26.sp)
    Spacer(Modifier.height(12.dp))
    when (phase) {
        "intro" -> {
            Text("You'll read 20 short lines in your normal voice, about 3 minutes. " +
                "The first time, Nuero downloads its voice models (about 80 MB, use Wi-Fi).", color = Dim, fontSize = 15.sp)
            Spacer(Modifier.height(24.dp))
            Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Start") }
            onSkip?.let { TextButton(onClick = it, modifier = Modifier.fillMaxWidth()) { Text("Not now") } }
        }
        "download" -> {
            Text("Downloading the voice models... ${(progress * 100).toInt()}%", color = Dim, fontSize = 15.sp)
            Spacer(Modifier.height(12.dp))
            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        }
        "record" -> {
            Text("Line ${line + 1} of ${VOICE_LINES.size}", color = Dim, fontSize = 14.sp)
            Spacer(Modifier.height(16.dp))
            Text("“${VOICE_LINES[line]}”", color = Color.White, fontSize = 24.sp)
            Spacer(Modifier.height(16.dp))
            Text(hint, color = Color(0xFF8AE6FF), fontSize = 15.sp)
        }
        "learn" -> Text("Learning your voice...", color = Dim, fontSize = 16.sp)
        "done" -> {
            Text("Done. Nuero knows your voice now.", color = Color(0xFF7FD69B), fontSize = 18.sp)
            Spacer(Modifier.height(24.dp))
            Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) { Text("Continue") }
        }
        else -> {
            Text("Something went wrong (check the internet for the download). Try again.", color = Color(0xFFFF8A80), fontSize = 15.sp)
            Spacer(Modifier.height(24.dp))
            Button(onClick = start, modifier = Modifier.fillMaxWidth()) { Text("Try again") }
        }
    }
}

/** The dots bar under the drop, shown when Nuero asks "Write the passkey below." */
@Composable
fun PasskeyBar() {
    val showing by PasskeyPrompt.showing.collectAsState()
    if (!showing) return
    var typed by remember { mutableStateOf("") }
    val submit = {
        PasskeyPrompt.answer(typed)
        typed = ""
    }
    Row(modifier = Modifier.fillMaxWidth().padding(top = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = typed, onValueChange = { typed = it }, placeholder = { Text("Passkey") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { submit() }),
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Button(onClick = submit, enabled = typed.isNotEmpty()) { Text("OK") }
        TextButton(onClick = { PasskeyPrompt.close() }) { Text("✕") }
    }
}
