package com.ramanar.nuero

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ramanar.nuero.actions.AndroidPhone
import com.ramanar.nuero.brain.Brain
import com.ramanar.nuero.memory.Reminders
import com.ramanar.nuero.settings.Settings
import com.ramanar.nuero.voice.Passkey
import com.ramanar.nuero.voice.VoiceEngine

/**
 * Keeps a conversation going when another app is on screen (WhatsApp, YouTube...). Android only lets
 * an app use the microphone in the background from a foreground service, with a notification showing.
 */
class NueroService : Service() {
    private var session: Session? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            STOP -> session?.stop() ?: stopSelf()
            else -> start()
        }
        return START_NOT_STICKY
    }

    private fun start() {
        if (session != null) return
        ServiceCompat.startForeground(this, 1, notification(), if (Build.VERSION.SDK_INT >= 30)
            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0)
        NueroLog.init(this)
        VoiceEngine.init(this)
        val settings = Settings(this)
        val brain = Brain(assets.open("brain.json").bufferedReader().readText())
        session = Session(
            apiKey = settings.apiKey,
            ownerName = settings.ownerName,
            brain = brain,
            phone = { http ->
                AndroidPhone(applicationContext, { settings.homeCity }, http, Reminders.memory(this)) {
                    Reminders.schedule(applicationContext)
                }
            },
            onState = { state ->
                Nuero.state.value = state
                if (state is UiState.Idle || state is UiState.Problem) {
                    session = null
                    Nuero.scanning.value = false  // the scanner needs a conversation to send pictures to
                    ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            },
            onLevel = { Nuero.level.value = it },
            passkey = passkey(settings),
            showScreen = {
                startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            },
            clip = { name -> runCatching { assets.open("voice/$name.pcm").readBytes() }.getOrNull() },
            healthRules = if (settings.mealsSetUp) {
                com.ramanar.nuero.actions.Tools.healthRules(settings.foodType, settings.allergies, settings.goal,
                    runCatching { com.ramanar.nuero.health.MealAlarm.log(this).forGemini() }.getOrDefault(""))
            } else null,
        ).also { it.start() }
    }

    override fun onDestroy() {
        session?.stop()
        super.onDestroy()
    }

    private fun notification(): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL, "Nuero listening", NotificationManager.IMPORTANCE_LOW))
        }
        val openApp = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(this, 1, Intent(this, NueroService::class.java).setAction(STOP), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Nuero is listening")
            .setContentText("Say 'turn off' or tap Stop.")
            .setContentIntent(openApp)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .build()
    }

    companion object {
        private const val CHANNEL = "nuero"
        private var shared: Passkey? = null

        /** One for the whole app, so 3 wrong tries lock it even across conversations. */
        @Synchronized
        fun passkey(settings: Settings): Passkey =
            shared ?: Passkey({ settings.passkeyHash }, { settings.passkeyHash = it }).also { shared = it }
        private const val STOP = "com.ramanar.nuero.STOP"

        fun start(context: Context) = ContextCompat.startForegroundService(context, Intent(context, NueroService::class.java))

        fun stop(context: Context) = context.startService(Intent(context, NueroService::class.java).setAction(STOP))
    }
}
