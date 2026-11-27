package com.ramanar.nuero

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ramanar.nuero.actions.AndroidPhone
import com.ramanar.nuero.actions.Tools
import com.ramanar.nuero.audio.Mic
import com.ramanar.nuero.brain.Brain
import com.ramanar.nuero.health.MealAlarm
import com.ramanar.nuero.memory.Reminders
import com.ramanar.nuero.settings.Settings
import com.ramanar.nuero.ui.FloatingDrop
import com.ramanar.nuero.voice.Passkey
import com.ramanar.nuero.voice.VoiceEngine
import com.ramanar.nuero.voice.VoiceLock
import com.ramanar.nuero.wake.ListeningMode
import com.ramanar.nuero.wake.Vosk
import com.ramanar.nuero.wake.VoskWords
import com.ramanar.nuero.wake.WakeDetector
import com.ramanar.nuero.wake.WakeGate
import java.util.concurrent.Executors

/**
 * Nuero's one microphone service. It runs a conversation (tap the drop, or "Hey Nuero"), and with
 * hands-free on it listens for "Hey Nuero" in between. Android only lets an app use the microphone
 * in the background from a foreground service, with a notification showing.
 */
class NueroService : Service() {
    private var session: Session? = null
    private var gateWords: VoskWords? = null
    private var wakeMic: Mic? = null
    private var wakeWords: VoskWords? = null
    private var detector: WakeDetector? = null
    @Volatile private var waking = false
    private val work = Executors.newSingleThreadExecutor { Thread(it, "nuero-handsfree") }
    private lateinit var settings: Settings
    private lateinit var audio: AudioManager
    private var focus: AudioFocusRequest? = null
    private var bluetooth = false
    private var watcher: BroadcastReceiver? = null
    private var waitingForNetwork: ConnectivityManager.NetworkCallback? = null
    private var retried = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NueroLog.init(this)
        VoiceEngine.init(this)
        Vosk.init(this)
        settings = Settings(this)
        audio = getSystemService(AudioManager::class.java)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Every start must show the notification within a few seconds (Android's rule).
        ServiceCompat.startForeground(this, 1, notification(), if (Build.VERSION.SDK_INT >= 30)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        when (intent?.action) {
            STOP -> work.execute {
                val running = session
                if (running != null) running.stop() else {
                    NueroLog.info("Hands-free paused from the notification")
                    stopListening()
                    stopEverything()
                }
            }
            TALK -> work.execute { startConversation(handsFree = false) }
            else -> work.execute { refresh() }  // LISTEN, or Android restarted the service
        }
        return if (settings.listeningMode != ListeningMode.OFF) START_STICKY else START_NOT_STICKY
    }

    override fun onDestroy() {
        running = false
        session?.stop()
        stopListening()
        watcher?.let { runCatching { unregisterReceiver(it) } }
        waitingForNetwork?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        FloatingDrop.hide(this)
        runCatching { work.shutdown() }
        super.onDestroy()
    }

    // ---------- hands-free ----------

    private fun charging() = getSystemService(BatteryManager::class.java).isCharging
    private fun screenOn() = getSystemService(PowerManager::class.java).isInteractive
    private fun battery() = getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    private fun hasMic() = ContextCompat.checkSelfPermission(this, android.Manifest.permission.RECORD_AUDIO) ==
        PackageManager.PERMISSION_GRANTED

    /** Listen for "Hey Nuero" now or not, from the owner's listening mode, the charger and the screen. */
    private fun refresh() {
        val mode = settings.listeningMode
        if (mode == ListeningMode.OFF) {
            stopListening()
            if (session == null) stopEverything()
            return
        }
        watchChargerAndScreen()
        if (session != null) return
        if (ListeningMode.allowed(mode, charging(), screenOn()) && Vosk.ready && hasMic()) startListening() else {
            stopListening()
            updateNotification()
        }
    }

    private fun watchChargerAndScreen() {
        if (watcher != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                work.execute { refresh() }
            }
        }
        watcher = receiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        ContextCompat.registerReceiver(this, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    private fun startListening() {
        if (wakeMic != null) return
        val words = runCatching { Vosk.words() }.getOrElse {
            NueroLog.info("Hands-free model failed: ${it.javaClass.simpleName}")
            return
        }
        wakeWords = words
        val heard = WakeDetector(words, NueroLog::info)
        detector = heard
        waking = false
        wakeMic = Mic(onChunk = { pcm ->
            if (!waking) heard.feed(pcm)?.let { wake ->
                waking = true
                work.execute { onWake(wake) }
            }
        }, onLevel = {}).also { it.start() }
        NueroLog.info("Hands-free listening on (${ListeningMode.label(settings.listeningMode)}, battery ${battery()}%)")
        updateNotification()
    }

    private fun stopListening() {
        val mic = wakeMic ?: return
        wakeMic = null
        mic.stop()
        wakeWords?.close()
        wakeWords = null
        detector = null
        NueroLog.info("Hands-free listening off (battery ${battery()}%)")
    }

    private fun onWake(wakeAudio: ByteArray) {
        stopListening()
        // A video or song playing may say "hey neuro" too: then only the owner's own voice counts.
        if (audio.isMusicActive && !isOwner(wakeAudio)) {
            NueroLog.info("'Hey Nuero' from other sound: ignored")
            refresh()
            return
        }
        showOrb()
        startConversation(handsFree = true)
    }

    /** "Hey Nuero" without opening the app: the orb appears, like the laptop's; over the lock screen too. */
    private fun showOrb() {
        val locked = getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        if (!locked && screenOn()) return  // the floating orb shows over any app once the conversation starts
        runCatching {
            startActivity(Intent(this, com.ramanar.nuero.ui.OrbActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
        }.onFailure { NueroLog.info("Orb over the lock screen failed: ${it.javaClass.simpleName}") }
    }

    /** Normal mode: any voice counts. Personal mode: only the owner's. */
    private fun isOwner(pcm: ByteArray): Boolean {
        if (!settings.personal || !VoiceEngine.hasVoiceprint || !VoiceEngine.modelsReady) return true
        return VoiceLock(VoiceEngine::embed, VoiceEngine::voiceprint, NueroLog::info).isOwner(pcm)
    }

    // ---------- a conversation ----------

    private fun startConversation(handsFree: Boolean) {
        if (session != null) return
        stopListening()
        waitingForNetwork?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        waitingForNetwork = null
        if (!handsFree) retried = false
        val brain = Brain(assets.open("brain.json").bufferedReader().readText())
        val gate = if (handsFree && Vosk.ready) runCatching { Vosk.words() }.getOrNull()?.let { words ->
            gateWords = words
            WakeGate(words, strict = { audio.isMusicActive }, confirm = ::isOwner, log = NueroLog::info)
        } else null
        duck(true)
        bluetooth = bluetoothOn()
        val extra = Tools.languageRule(settings.language)
        val live = when (val access = com.ramanar.nuero.live.LiveAccess.connect(settings)) {
            is com.ramanar.nuero.live.LiveAccess.Result.Ready -> access.url
            is com.ramanar.nuero.live.LiveAccess.Result.Refused -> {
                // Play: the token server refused (daily limit) or can't be reached. onState tidies up.
                NueroLog.info("Conversation not started: token refused")
                onState(UiState.Problem(access.say))
                return
            }
        }
        session = Session(
            liveUrl = live,
            ownerName = settings.ownerName,
            brain = brain,
            phone = { http ->
                AndroidPhone(applicationContext, { settings.homeCity }, http, Reminders.memory(this)) {
                    Reminders.schedule(applicationContext)
                }
            },
            onState = ::onState,
            onLevel = { Nuero.level.value = it },
            passkey = if (settings.personal) passkey(settings) else null,  // normal mode: no voice check at all
            showScreen = {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            clip = { name -> runCatching { assets.open("voice/$name.pcm").readBytes() }.getOrNull() },
            healthRules = if (settings.mealsSetUp) {
                Tools.healthRules(settings.foodType, settings.allergies, settings.goal,
                    runCatching { MealAlarm.log(this).forGemini() }.getOrDefault(""))
            } else null,
            extraRules = extra,
            handsFree = handsFree,
            gate = gate,
            callAudio = bluetooth,
        ).also { it.start() }
        updateNotification()
    }

    private fun onState(state: UiState) {
        val ended = state is UiState.Idle || state is UiState.Problem
        val offline = state is UiState.Problem && !online()
        Nuero.state.value = if (offline) UiState.Problem(OFFLINE) else state
        if (!ended) {
            if (!Nuero.screenVisible && !com.ramanar.nuero.ui.OrbActivity.visible) FloatingDrop.show(this) { stop(this) }
            return
        }
        work.execute {
            session = null
            gateWords?.close()
            gateWords = null
            Nuero.scanning.value = false  // the scanner needs a conversation to send pictures to
            FloatingDrop.hide(this)
            duck(false)
            if (bluetooth) bluetoothOff()
            bluetooth = false
            if (offline) retryWhenOnline()
            if (settings.listeningMode != ListeningMode.OFF) refresh() else if (waitingForNetwork == null) stopEverything()
        }
    }

    private fun stopEverything() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- media, Bluetooth and the network ----------

    /** Other apps' sound gets quieter while Nuero talks, and comes back after. */
    private fun duck(on: Boolean) {
        if (on) {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .build()
            focus = request
            runCatching { audio.requestAudioFocus(request) }
        } else {
            focus?.let { runCatching { audio.abandonAudioFocusRequest(it) } }
            focus = null
        }
    }

    /** A Bluetooth headset connected: Nuero hears and talks through it. */
    @Suppress("DEPRECATION")
    private fun bluetoothOn(): Boolean = runCatching {
        if (audio.getDevices(AudioManager.GET_DEVICES_INPUTS).none { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }) {
            return@runCatching false
        }
        if (Build.VERSION.SDK_INT >= 31) {
            val headset = audio.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO }
                ?: return@runCatching false
            audio.setCommunicationDevice(headset)
        } else {
            audio.mode = AudioManager.MODE_IN_COMMUNICATION
            audio.startBluetoothSco()
            audio.isBluetoothScoOn = true
        }
        NueroLog.info("Using the Bluetooth headset")
        true
    }.getOrDefault(false)

    @Suppress("DEPRECATION")
    private fun bluetoothOff() {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) audio.clearCommunicationDevice() else {
                audio.isBluetoothScoOn = false
                audio.stopBluetoothSco()
                audio.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    private fun online(): Boolean {
        val connectivity = getSystemService(ConnectivityManager::class.java)
        return connectivity.activeNetwork != null
    }

    /** The internet dropped mid-conversation: start again once, by itself, when it comes back (within a minute). */
    private fun retryWhenOnline() {
        if (retried || waitingForNetwork != null) return
        retried = true
        val connectivity = getSystemService(ConnectivityManager::class.java)
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                work.execute {
                    if (waitingForNetwork !== this) return@execute
                    runCatching { connectivity.unregisterNetworkCallback(this) }
                    waitingForNetwork = null
                    NueroLog.info("Back online: starting again")
                    startConversation(handsFree = false)
                }
            }
        }
        waitingForNetwork = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            work.execute {
                if (waitingForNetwork === callback) {
                    runCatching { connectivity.unregisterNetworkCallback(callback) }
                    waitingForNetwork = null
                    if (session == null && settings.listeningMode == ListeningMode.OFF) stopEverything()
                }
            }
        }, 60_000)
    }

    // ---------- the notification ----------

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(1, notification())
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Nuero listening", NotificationManager.IMPORTANCE_LOW))
        }
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NueroService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        val (title, text) = when {
            session != null -> "Nuero is listening" to "Say 'turn off' or tap Stop."
            wakeMic != null -> "Nuero hands-free" to "Say \"Hey Nuero\". Stop pauses it until you open Nuero."
            else -> "Nuero hands-free" to "Waiting (${ListeningMode.label(settings.listeningMode).lowercase()})."
        }
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "nuero"
        private const val STOP = "com.ramanar.nuero.STOP"
        private const val TALK = "com.ramanar.nuero.TALK"
        private const val LISTEN = "com.ramanar.nuero.LISTEN"
        val OFFLINE: String get() = "I'm offline, ${Address.inside}. Check the internet; I'll start again when it's back."
        private var shared: Passkey? = null

        /** One for the whole app, so 3 wrong tries lock it even across conversations. */
        @Synchronized
        fun passkey(settings: Settings): Passkey =
            shared ?: Passkey({ settings.passkeyHash }, { settings.passkeyHash = it },
                loadTries = { settings.passkeyWrong to settings.passkeyLockedUntil },
                saveTries = { wrong, until ->
                    settings.passkeyWrong = wrong
                    settings.passkeyLockedUntil = until
                }).also { shared = it }

        /** Tap the drop: a conversation now. */
        fun start(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, NueroService::class.java).setAction(TALK))

        fun stop(context: Context) = context.startService(Intent(context, NueroService::class.java).setAction(STOP))

        /** Hands-free settings changed, or the phone restarted: listen for "Hey Nuero" if the owner wants. */
        fun listen(context: Context) = runCatching {
            if (Settings(context).listeningMode == ListeningMode.OFF && !running) return@runCatching
            ContextCompat.startForegroundService(context, Intent(context, NueroService::class.java).setAction(LISTEN))
        }.onFailure { NueroLog.info("Hands-free start failed: ${it.javaClass.simpleName}") }

        @Volatile private var running = false
    }

    init {
        running = true
    }
}
