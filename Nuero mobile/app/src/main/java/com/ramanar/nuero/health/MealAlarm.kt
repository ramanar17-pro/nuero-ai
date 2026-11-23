package com.ramanar.nuero.health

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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.ramanar.nuero.MainActivity
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.UiState
import com.ramanar.nuero.audio.Speaker
import com.ramanar.nuero.memory.Reminders
import com.ramanar.nuero.settings.Settings
import com.ramanar.nuero.ui.FloatingDrop
import java.time.LocalDateTime
import java.time.ZoneId

/** Meal-time alarms: one exact alarm for the next meal, the same clock as Step 4's reminders. */
object MealAlarm {
    /** Opens Nuero with the food scanner (meal alarm and notification tap). */
    const val SCAN = "com.ramanar.nuero.SCAN"

    /** Only the scanner opens, not Nuero's app (owner, 23 Nov); its close mark goes back to the phone. */
    fun scanIntent(context: Context): Intent = ScanActivity.intent(context)

    private var shared: MealLog? = null

    /** One meal log for the whole app, in its own folder "nuero_health" (never cleared with memory). */
    @Synchronized
    fun log(context: Context): MealLog =
        shared ?: MealLog(java.io.File(context.applicationContext.filesDir, "nuero_health")).also { shared = it }

    private fun alarmIntent(context: Context) = PendingIntent.getBroadcast(context, 8,
        Intent(context, MealReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** Arms the alarm for the next meal (or [soon], to try again shortly), even with the phone asleep. */
    fun schedule(context: Context, soon: Boolean = false) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val settings = Settings(context)
        val now = LocalDateTime.now()
        val next = when {
            !settings.mealsSetUp -> null
            soon -> now.plusSeconds(30)
            else -> MealTimes.nextMeal(settings.mealTimes, now)?.second
        }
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
}

/** The meal alarm fired. */
class MealReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        ContextCompat.startForegroundService(context, Intent(context, MealService::class.java))
    }
}

/** "Sir, it's lunch time. What are you eating?" in Charon's voice, with the drop on screen and a notification. */
class MealService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        ServiceCompat.startForeground(this, 4, notification("Nuero", "…"),
            if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0)
        Thread({ announce() }, "nuero-meals").start()
        return START_NOT_STICKY
    }

    private fun announce() {
        NueroLog.init(this)
        try {
            val settings = Settings(this)
            val open = if (settings.mealsSetUp) MealTimes.openMeal(settings.mealTimes, LocalDateTime.now()) else null
            if (open != null && settings.lastMealSaid != MealTimes.key(open.first, open.second)) {
                val talking = Nuero.state.value.let { it !is UiState.Idle && it !is UiState.Problem }
                if (talking) {
                    MealAlarm.schedule(this, soon = true)  // in a conversation: try again in 30 s (reminders' rule)
                    return
                }
                val meal = open.first
                settings.lastMealSaid = MealTimes.key(meal, open.second)  // first, so a failure never repeats it
                val log = MealAlarm.log(this)
                log.announced(meal.name, open.second.toLocalDate())  // "not scanned" until a scan that day
                val plan = log.planFor(meal.name, open.second.toLocalDate())
                getSystemService(NotificationManager::class.java).notify(5, notification("Nuero", MealTimes.notice(meal)))
                // The greeting is spoken with the floating drop, without opening the app.
                if (android.provider.Settings.canDrawOverlays(this)) runCatching { FloatingDrop.show(this) { } }
                val speaker = Speaker(onLevel = { Nuero.level.value = it })
                try {
                    Nuero.state.value = UiState.Speaking
                    Reminders.voice(settings.apiKey, MealTimes.greeting(meal, plan))?.let {
                        speaker.play(it)
                        Thread.sleep(300)
                        speaker.waitDone(20_000)
                    }
                } finally {
                    speaker.release()
                    Nuero.level.value = 0f
                    Nuero.state.value = UiState.Idle
                }
                NueroLog.info("Meal reminder said: ${meal.name}")
                // Then the scanner opens and a conversation starts, so the owner can show the plate and talk.
                if (android.provider.Settings.canDrawOverlays(this)) runCatching {
                    FloatingDrop.hide(this)
                    startActivity(MealAlarm.scanIntent(this))
                }
            }
            MealAlarm.schedule(this)
        } catch (e: Exception) {
            NueroLog.info("Meal reminder failed: ${e.javaClass.simpleName}")
        } finally {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private fun notification(title: String, text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel("meals", "Nuero meal times", NotificationManager.IMPORTANCE_HIGH))
        }
        val open = PendingIntent.getActivity(this, 9, MealAlarm.scanIntent(this),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        return NotificationCompat.Builder(this, "meals")
            .setSmallIcon(android.R.drawable.ic_menu_camera)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    }
}
