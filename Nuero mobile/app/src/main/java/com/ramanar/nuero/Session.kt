package com.ramanar.nuero

import com.ramanar.nuero.actions.AndroidPhone
import com.ramanar.nuero.actions.ToolResult
import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.audio.Mic
import com.ramanar.nuero.audio.Speaker
import com.ramanar.nuero.brain.Brain
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.LiveProtocol
import com.ramanar.nuero.live.Outcome
import com.ramanar.nuero.live.State
import com.ramanar.nuero.live.VoiceGuard
import com.ramanar.nuero.voice.Passkey
import com.ramanar.nuero.voice.PasskeyPrompt
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.voice.VoiceLock
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.time.LocalDateTime
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

sealed class UiState {
    object Idle : UiState()
    object Connecting : UiState()
    object Listening : UiState()
    object Thinking : UiState()
    object Speaking : UiState()
    data class Problem(val message: String) : UiState()
}

/**
 * One conversation: mic -> Gemini Live -> speaker. Everything that changes the conversation runs on
 * one thread ([work]), so the mic, the network and the timer never step on each other.
 */
class Session(
    private val liveUrl: String,  // LiveAccess: the key's address, or a token's
    private val ownerName: String,
    private val brain: Brain,
    private val phone: (OkHttpClient) -> AndroidPhone,
    private val onState: (UiState) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val passkey: Passkey? = null,  // with a voiceprint: the owner's voice rules apply
    private val clip: (String) -> ByteArray? = { null },  // Nuero's own recorded sentences ("oops", ...)
    private val showScreen: () -> Unit = {},  // the passkey bar is on Nuero's screen
    private val healthRules: String? = null,  // Nuero Health on: its rubric and actions are added
    private val extraRules: String = "",  // e.g. the owner's language choice
    private val handsFree: Boolean = false,  // woken by "Hey Nuero": a stranger's voice ends it quietly
    private val gate: com.ramanar.nuero.wake.WakeGate? = null,  // hands-free: only "Hey Nuero" sentences reach Gemini
    private val callAudio: Boolean = false,  // a Bluetooth headset is in use
) {
    private val said = StringBuilder()  // what Nuero said this turn: a question opens the gate for the answer
    // Voice checks take a moment; they run here so the mic and the network keep flowing.
    private val voiceWork = Executors.newSingleThreadExecutor { Thread(it, "nuero-voice") }
    private val lock = if (passkey != null && VoiceEngine.hasVoiceprint && VoiceEngine.modelsReady)
        VoiceLock(VoiceEngine::embed, VoiceEngine::voiceprint, NueroLog::info) else null
    private val work = Executors.newSingleThreadScheduledExecutor { Thread(it, "nuero-session") }
    private val http = OkHttpClient.Builder().pingInterval(20, TimeUnit.SECONDS).readTimeout(0, TimeUnit.MILLISECONDS).build()
    // Actions can take seconds (a web lookup, waiting for WhatsApp); they run here so the mic keeps flowing.
    private val actions = Executors.newSingleThreadExecutor { Thread(it, "nuero-actions") }
    private val doer = phone(http.newBuilder().readTimeout(10, TimeUnit.SECONDS).build())
    private var socket: WebSocket? = null
    private var mic: Mic? = null
    private var speaker: Speaker? = null
    private var talk: Conversation? = null
    private val nudge = com.ramanar.nuero.health.ScanNudge()
    @Volatile private var finished = false

    fun start() {
        onState(UiState.Connecting)
        val out = Speaker(onLevel, voiceCall = callAudio)
        speaker = out
        talk = Conversation(
            send = { socket?.send(it) },
            player = out,
            clock = System::currentTimeMillis,
            onState = { onState(it.toUi()) },
            onEnd = { outcome -> post { finish(outcome.name.lowercase(), null) } },
            log = NueroLog::info,
            runTool = { name, args, draft, reply ->
                val owner = talk?.ownerVoice ?: false  // read here, on the session thread
                actions.execute {
                    val result = try {
                        doer.run(name, args, draft, owner)
                    } catch (e: Exception) {
                        NueroLog.info("Action $name failed: ${e.javaClass.simpleName}")
                        ToolResult("Sorry, something went wrong while trying to ${name.replace('_', ' ')}.")
                    }
                    post { reply(result) }
                }
            },
            guard = lock?.let { Guard(it, passkey!!) },
            // Play: shorter quiet time and no streamed silence, so each conversation costs less (launch plan #14).
            idleMs = if (Edition.play) 30_000 else 60_000,
            sendSilence = !Edition.play,
        )
        val request = Request.Builder().url(liveUrl).build()
        socket = http.newWebSocket(request, Listener())
        work.scheduleWithFixedDelay({ talk?.tick() }, 1, 1, TimeUnit.SECONDS)
        NueroLog.info("Conversation started")
    }

    /** Nuero's voice rules on the phone: checks run on [voiceWork], answers come back on [work]. */
    private inner class Guard(private val lock: VoiceLock, private val passkey: Passkey) : VoiceGuard {
        // Always against the owner's voice: only the owner keeps a conversation going (owner's choice B).
        override fun check(pcm: ByteArray, first: Boolean, verdict: (Boolean) -> Unit) = voiceWork.execute {
            if (!first) NueroLog.info("Mid-conversation voice check")
            val ok = lock.isOwner(pcm)
            post { verdict(ok) }
        }

        override fun askPasskey(done: (Boolean) -> Unit) = voiceWork.execute {
            if (handsFree) {  // "Hey Nuero" is the owner's alone; guests tap the drop and use the passkey
                NueroLog.info("Not the owner's voice (hands-free): ending quietly")
                post { done(false) }
                return@execute
            }
            if (!Nuero.screenVisible) showScreen()
            say("write_passkey")
            while (true) {
                val typed = PasskeyPrompt.ask() ?: break
                when (passkey.check(typed)) {
                    Passkey.Result.OK -> {
                        NueroLog.info("Passkey accepted")
                        post { done(true) }
                        return@execute
                    }
                    Passkey.Result.WRONG -> say("try_again")
                    Passkey.Result.LOCKED -> {
                        say("locked")
                        break
                    }
                }
            }
            NueroLog.info("No passkey")
            post { done(false) }
        }

        override fun sayOops(done: () -> Unit) = voiceWork.execute {
            say("oops")
            post { done() }
        }

        private fun say(name: String) {
            val pcm = clip(name) ?: return
            onState(UiState.Speaking)
            speaker?.play(pcm)
            Thread.sleep(200)
            speaker?.waitDone(10_000)
        }
    }

    /** The owner tapped the drop again. */
    fun stop() = post { finish("stopped", null) }

    /** Runs on the session thread; anything arriving after the end is dropped instead of crashing. */
    private fun post(block: () -> Unit) {
        try {
            work.execute(block)
        } catch (_: java.util.concurrent.RejectedExecutionException) {
        }
    }

    private inner class Listener : WebSocketListener() {
        override fun onOpen(webSocket: WebSocket, response: Response) {
            val prompt = brain.phonePrompt(ownerName, LocalDateTime.now(), if (Edition.play) Address.rule(ownerName) else null) + " " + Tools.PHONE_RULES +
                (healthRules?.let { " $it" } ?: "") + (if (extraRules.isBlank()) "" else " $extraRules")
            webSocket.send(LiveProtocol.setup(prompt, Tools.phone + if (healthRules != null) Tools.health else emptyList()))
        }

        override fun onMessage(webSocket: WebSocket, text: String) = handle(text)

        override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())

        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            NueroLog.info("Gemini closed the connection: $code")
            val problem = when {
                reason.contains("API key", ignoreCase = true) || code == 1008 -> "Gemini didn't accept the key. Check it in setup."
                code == 1011 || code == 1013 -> "Gemini is busy right now. Try again in a minute."
                else -> null
            }
            post { finish("closed", problem) }
        }

        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            NueroLog.info("Connection failed: ${t.javaClass.simpleName}")
            post { finish("failed", "I can't reach Gemini. Check the internet and try again.") }
        }
    }

    private fun handle(message: String) {
        val events = runCatching { LiveProtocol.parse(message) }.getOrElse { return }
        post {
            for (event in events) {
                if (event is LiveProtocol.Event.SetupComplete) startMic() else talk?.onEvent(event)
                when (event) {
                    is LiveProtocol.Event.Said -> said.append(event.text)
                    is LiveProtocol.Event.TurnComplete -> {
                        if (said.toString().trim().endsWith("?")) gate?.openForReply(REPLY_MS)  // "Shall I send it?"
                        said.clear()
                    }
                    else -> Unit
                }
            }
        }
    }

    private fun startMic() {
        if (finished || mic != null) return
        gate?.openForReply(FIRST_SENTENCE_MS)  // the sentence right after "Hey Nuero" needs no second "Hey Nuero"
        mic = Mic(onChunk = { pcm ->
            post {
                val g = gate
                talk?.onMic(if (g == null) pcm else g.feed(pcm) ?: ByteArray(pcm.size))  // gated: Gemini hears silence
            }
        }, onLevel = onLevel).also { it.start() }
        Nuero.sendFrame = { jpeg ->  // food scanner
            post {
                if (!finished && socket?.send(LiveProtocol.video(jpeg)) == true) {
                    Nuero.framesSent.incrementAndGet()
                    // Don't wait for someone to speak: ask Gemini to judge the picture now (owner: 2-3 s, 23 Nov).
                    nudge.onFrame(Nuero.scanId.get(), Nuero.scanByVoice, Nuero.mealReport.value != null)?.let {
                        if (talk?.nudge(it) == true) {
                            nudge.sent()
                            NueroLog.info("Asked Gemini to judge the food")
                        }
                    }
                }
            }
        }
        onState(UiState.Listening)
    }

    private fun finish(how: String, problem: String?) {
        if (finished) return
        finished = true
        Nuero.sendFrame = null
        mic?.stop()
        if (how == Outcome.TURN_OFF.name.lowercase()) speaker?.waitDone(10_000)  // let "Bye, sir" finish
        PasskeyPrompt.close()
        voiceWork.shutdownNow()
        socket?.close(1000, "done")
        speaker?.release()
        NueroLog.info("Conversation ended: $how")
        onLevel(0f)
        onState(problem?.let { UiState.Problem(it) } ?: UiState.Idle)
        work.shutdown()
        actions.shutdownNow()
        http.dispatcher.executorService.shutdown()
    }

    private companion object {
        const val FIRST_SENTENCE_MS = 10_000L
        const val REPLY_MS = 8_000L
    }

    private fun State.toUi() = when (this) {
        State.LISTENING -> UiState.Listening
        State.THINKING -> UiState.Thinking
        State.SPEAKING -> UiState.Speaking
    }
}
