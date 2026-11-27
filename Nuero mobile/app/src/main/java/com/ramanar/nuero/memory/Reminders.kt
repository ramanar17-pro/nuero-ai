package com.ramanar.nuero.memory

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ramanar.nuero.MainActivity
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.UiState
import com.ramanar.nuero.audio.Speaker
import com.ramanar.nuero.live.LiveProtocol
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Nuero's reminders on the phone: one exact alarm for the next one, spoken in Charon's voice when it fires. */
object Reminders {
    private var shared: Memory? = null

    /** One memory for the whole app ("Nuero's folder" in the app's own storage). */
    @Synchronized
    fun memory(context: Context): Memory =
        shared ?: Memory(File(context.applicationContext.filesDir, "Nuero's folder")).also { shared = it }

    /** The time Gemini gives ("2026-10-26T07:00", sometimes with seconds or a time zone) as local time. */
    fun parseTime(text: String): LocalDateTime? {
        val t = text.trim()
        return runCatching { LocalDateTime.parse(t) }.getOrNull()
            ?: runCatching { OffsetDateTime.parse(t).atZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
            ?: runCatching { ZonedDateTime.parse(t).withZoneSameInstant(ZoneId.systemDefault()).toLocalDateTime() }.getOrNull()
    }

    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(context, 7,
        Intent(context, ReminderReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Arms the alarm for the next reminder (or [soon], to try again shortly), even with the phone asleep. */
    fun schedule(context: Context, soon: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val next = if (soon) LocalDateTime.now().plusSeconds(30) else memory(context).nextDue()
        if (next == null) {
            alarms.cancel(alarmIntent(context))
            return
        }
        val at = next.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms()) {
            alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))
        } else {
            alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, alarmIntent(context))
        }
    }

    fun announceNow(context: Context) =
        ContextCompat.startForegroundService(context, Intent(context, ReminderService::class.java))

    /** One sentence in Nuero's own voice (Charon), asked from Gemini Live; null if offline or refused. */
    fun voice(settings: com.ramanar.nuero.settings.Settings, sentence: String, timeoutS: Long = 25): ByteArray? {
        val address = (com.ramanar.nuero.live.LiveAccess.connect(settings) as? com.ramanar.nuero.live.LiveAccess.Result.Ready)?.url
            ?: return null
        val audio = ByteArrayOutputStream()
        val done = CountDownLatch(1)
        val http = OkHttpClient.Builder().readTimeout(timeoutS, TimeUnit.SECONDS).build()
        val socket = http.newWebSocket(Request.Builder().url(address).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                webSocket.send(LiveProtocol.setup(SAY_EXACTLY, emptyList()))
            }

            override fun onMessage(webSocket: WebSocket, text: String) = handle(webSocket, text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(webSocket, bytes.utf8())

            private fun handle(webSocket: WebSocket, message: String) {
                for (event in runCatching { LiveProtocol.parse(message) }.getOrDefault(emptyList())) {
                    when (event) {
                        is LiveProtocol.Event.SetupComplete -> webSocket.send(LiveProtocol.text(sentence))
                        is LiveProtocol.Event.Audio -> synchronized(audio) { audio.write(event.pcm) }
                        is LiveProtocol.Event.TurnComplete -> done.countDown()
                        else -> Unit
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = done.countDown()
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) = done.countDown()
        })
        done.await(timeoutS, TimeUnit.SECONDS)
        socket.close(1000, "done")
        http.dispatcher.executorService.shutdown()
        return synchronized(audio) { audio.toByteArray() }.takeIf { it.isNotEmpty() }
    }

    private const val SAY_EXACTLY = "You are Nuero's voice. Say the text you are given exactly, word for word, " +
        "calmly. Say nothing else and do not answer it."
}

/** The reminder alarm fired. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Reminders.announceNow(context)
}

/** After a restart or a clock change: re-arm the alarm, and say reminders missed while the phone was off. */
class ReminderBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        Reminders.schedule(context)
        runCatching { com.ramanar.nuero.health.MealAlarm.schedule(context) }  // Nuero Health's meal times too
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) com.ramanar.nuero.NueroService.listen(context)  // hands-free
        if (Reminders.memory(context).due().isNotEmpty()) Reminders.announceNow(context)
    }
}

/** Says due reminders out loud in Charon's voice, with the drop on screen and a notification. */
class ReminderService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, 2, notification("Nuero reminder", "…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        Thread({ announce() }, "nuero-reminders").start()
        return START_NOT_STICKY
    }

    private fun announce() {
        NueroLog.init(this)
        try {
            val memory = Reminders.memory(this)
            if (memory.clearIfDue()) NueroLog.info("Memory cleared (every 4 days); upcoming reminders kept")
            val talking = Nuero.state.value.let { it !is UiState.Idle && it !is UiState.Problem }
            if (talking) {
                Reminders.schedule(this, soon = true)  // in a conversation: try again in 30 s (laptop rule)
                return
            }
            val due = memory.due()
            if (due.isNotEmpty()) {
                if (Settings.canDrawOverlays(this)) runCatching {
                    startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
                val settings = com.ramanar.nuero.settings.Settings(this)
                val speaker = Speaker(onLevel = { Nuero.level.value = it })
                try {
                    for (entry in due) {
                        val sentence = Memory.sentence(entry, LocalDateTime.now())
                        getSystemService(NotificationManager::class.java).notify(entry.id.hashCode(), notification("Nuero reminder", sentence))
                        Nuero.state.value = UiState.Speaking
                        Reminders.voice(settings, sentence)?.let {
                            speaker.play(it)
                            Thread.sleep(300)
                            speaker.waitDone(20_000)
                        }
                        memory.markDone(entry)
                        NueroLog.info("Reminder said: ${entry.id}")
                    }
                } finally {
                    speaker.release()
                    Nuero.level.value = 0f
                    Nuero.state.value = UiState.Idle
                }
            }
            Reminders.schedule(this)
        } catch (e: Exception) {
            NueroLog.info("Reminder failed: ${e.javaClass.simpleName}")
        } finally {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(title: String, text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("reminders", "Nuero reminders", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(this, 3, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, "reminders")
            .setSmallIcon(android.R.drawable.ic_popup_reminder)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }
}
