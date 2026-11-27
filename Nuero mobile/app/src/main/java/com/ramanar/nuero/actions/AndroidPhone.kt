package com.ramanar.nuero.actions

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.ContactsContract
import android.provider.Settings
import android.telecom.PhoneAccountHandle
import android.telecom.TelecomManager
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import androidx.core.content.ContextCompat
import com.ramanar.nuero.Nuero
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.access.NueroAccess
import com.ramanar.nuero.memory.Memory
import com.ramanar.nuero.memory.Reminders
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

/** Does what Gemini asks, on the phone. Each answer is a sentence Gemini turns into speech. */
class AndroidPhone(
    private val context: Context,
    private val homeCity: () -> String,
    private val http: OkHttpClient,
    private val memory: Memory? = null,
    private val onReminderSet: () -> Unit = {},  // re-arms the reminder alarm
) {

    /** [owner]: the request was the owner's own voice; a passkey guest's meal is never logged as his. */
    fun run(name: String, args: JSONObject, draft: Draft?, owner: Boolean = true): ToolResult {
        val locked = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        if (locked && !Tools.allowedWhenLocked(name)) {
            NueroLog.info("Action $name refused: phone locked")
            return ToolResult(Tools.LOCKED)
        }
        return act(name, args, draft, owner)
    }

    private fun act(name: String, args: JSONObject, draft: Draft?, owner: Boolean): ToolResult = when (name) {
        "open_app" -> ToolResult(openApp(Tools.args(args, "name")))
        "go_home" -> ToolResult(goHome())
        "lock_screen" -> ToolResult(if (NueroAccess.lockScreen()) "Screen locked." else accessibilityNeeded("lock the screen"))
        "play_youtube" -> ToolResult(playYoutube(Tools.args(args, "query")))
        "open_website" -> ToolResult(openUrl(Tools.args(args, "url")))
        "get_weather" -> ToolResult(weather(Tools.args(args, "place").ifEmpty { homeCity() }))
        "set_volume" -> ToolResult(volume(args.optInt("level", -1), Tools.args(args, "change")))
        "set_brightness" -> ToolResult(brightness(args.optInt("level", -1), Tools.args(args, "change")))
        "torch" -> ToolResult(torch(args.optBoolean("on", true)))
        "set_alarm" -> ToolResult(alarm(args.optInt("hour"), args.optInt("minute"), Tools.args(args, "label")))
        "set_timer" -> ToolResult(timer(args.optInt("seconds")))
        "prepare_call" -> prepareCall(Tools.args(args, "contact"), if (args.has("sim")) args.optInt("sim") else null)
        "prepare_message" -> prepareMessage(Tools.args(args, "app").lowercase(), Tools.args(args, "contact"), Tools.args(args, "message"))
        "prepare_email" -> prepareEmail(Tools.args(args, "to"), Tools.args(args, "subject"), Tools.args(args, "body"))
        "send_prepared" -> ToolResult(if (draft == null) "There's nothing prepared." else send(draft))
        "remember_note" -> ToolResult(memory?.let { it.remember(Tools.args(args, "text")); "Okay, I'll remember that." }
            ?: "My memory isn't set up.")
        "set_reminder" -> ToolResult(setReminder(Tools.args(args, "text"), Tools.args(args, "when")))
        "recall_memory" -> ToolResult(memory?.summary() ?: "My memory isn't set up.")
        "scan_food" -> ToolResult(scanFood())
        "report_meal" -> ToolResult(reportMeal(args, owner))
        "food_plan" -> ToolResult(com.ramanar.nuero.health.MealAlarm.log(context).planText(Tools.args(args, "meal")))
        "find_healthy_meals" -> ToolResult(findMeals(Tools.args(args, "search")))
        "food_summary" -> ToolResult(com.ramanar.nuero.health.MealAlarm.log(context)
            .summaryText(args.optInt("days", 7).coerceIn(1, 90)))
        else -> ToolResult("Sorry, I can't do that on the phone yet.")
    }

    // ---------- Nuero Health ----------

    private fun scanFood(): String {
        if (!com.ramanar.nuero.settings.Settings(context).mealsSetUp) {
            return "Nuero Health is switched off. The owner can turn it on in Nuero's Settings, under 'Nuero Health'."
        }
        val before = Nuero.framesSent.get()
        Nuero.mealReport.value = null  // a new scan: the last answer mustn't show on it
        Nuero.newScan(byVoice = true)
        Nuero.scanning.value = true
        // Nuero's app closed: only the scanner opens, on its own (owner, 23 Nov).
        if (!Nuero.screenVisible && Settings.canDrawOverlays(context)) runCatching {
            context.startActivity(com.ramanar.nuero.health.ScanActivity.intent(context, byVoice = true))
        }
        NueroLog.info("Food scanner opened by voice")
        // Answer as soon as the first picture has reached Gemini (was a fixed 4 s); at most 3 s for a slow camera.
        val until = System.currentTimeMillis() + 3_000
        while (Nuero.framesSent.get() <= before && System.currentTimeMillis() < until) Thread.sleep(50)
        Thread.sleep(150)
        return "The food scanner is open and pictures are arriving. If you can see food in the latest picture, " +
            "call report_meal now; otherwise ask the owner to show the plate."
    }

    /** Healthy meal ideas from the web (DuckDuckGo, no key), for Gemini to suggest from. */
    private fun findMeals(search: String): String {
        val words = search.ifBlank { "healthy South Indian meal" }
        NueroLog.info("Searching the web for healthy meals")
        val found = runCatching { com.ramanar.nuero.health.MealSearch.parse(get(com.ramanar.nuero.health.MealSearch.url(words))) }
            .getOrElse {
                NueroLog.info("Meal search failed: ${it.javaClass.simpleName}")
                emptyList()
            }
        return com.ramanar.nuero.health.MealSearch.forGemini(found)
    }

    private fun reportMeal(args: JSONObject, owner: Boolean): String = when (val result = com.ramanar.nuero.health.MealReports.parse(args)) {
        is com.ramanar.nuero.health.ReportResult.Problem -> result.say
        is com.ramanar.nuero.health.ReportResult.Ok -> {
            Nuero.mealReport.value = result.report  // the scanner shows the short answer, then the result card follows
            if (owner) {
                val settings = com.ramanar.nuero.settings.Settings(context)
                val meal = com.ramanar.nuero.health.MealTimes.mealAt(settings.mealTimes, java.time.LocalDateTime.now())
                com.ramanar.nuero.health.MealAlarm.log(context).add(meal, result.report)
                NueroLog.info("Meal judged and saved: $meal, ${result.report.healthPercent}%")
            } else {
                NueroLog.info("Meal judged for a passkey guest: not saved")
            }
            "Shown on the owner's screen. Now say ONE short sentence: the food, ${result.report.healthPercent} percent, " +
                "and the one change to make. Then just say 'Tomorrow's plan is on your screen.'"
        }
    }

    // ---------- memory ----------

    private fun setReminder(text: String, whenText: String): String {
        val memory = memory ?: return "My memory isn't set up."
        val moment = Reminders.parseTime(whenText) ?: return "Sorry, I couldn't understand that time."
        return try {
            memory.remind(text, moment)
            onReminderSet()
            "Okay, I'll remind you on ${com.ramanar.nuero.brain.Brain.whenText(moment)} to $text."
        } catch (e: IllegalArgumentException) {
            "That time, ${e.message}"
        }
    }

    // ---------- opening things ----------

    /** Android lets an app open other apps from the background only with "Display over other apps". */
    private fun launch(intent: Intent): String? {
        if (!Nuero.screenVisible && !Settings.canDrawOverlays(context)) {
            open(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${context.packageName}")))
            return "To open things while I'm in the background, please turn on 'Display over other apps' for Nuero. I've opened that setting."
        }
        return try {
            open(intent)
            null
        } catch (e: Exception) {
            "I couldn't open that."
        }
    }

    private fun open(intent: Intent) = context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private class App(val label: String, val pkg: String)

    private fun apps(): List<App> {
        val pm = context.packageManager
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(launcher, 0).map { App(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
    }

    private fun openApp(name: String): String {
        val found = Matching.best(name, apps(), { it.label })
        if (found.isEmpty()) return "I couldn't find an app called $name."
        if (found.size > 1) return "Which one: ${found.joinToString(", ") { it.label }}?"
        val app = found.first()
        val intent = context.packageManager.getLaunchIntentForPackage(app.pkg) ?: return "I couldn't open ${app.label}."
        return launch(intent) ?: "Opening ${app.label}."
    }

    private fun goHome(): String {
        if (NueroAccess.home()) return "Done."
        return launch(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)) ?: "Done."
    }

    private fun accessibilityNeeded(what: String): String {
        if (com.ramanar.nuero.Edition.play) return "Sorry, I can't $what in this version of Nuero."
        open(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        return "To $what I need Nuero switched on in Accessibility settings. I've opened them: tap Nuero and turn it on."
    }

    private fun openUrl(url: String): String {
        val address = if (url.startsWith("http")) url else "https://$url"
        return launch(Intent(Intent.ACTION_VIEW, Uri.parse(address))) ?: "Opening it."
    }

    private fun get(url: String): String {
        val request = Request.Builder().url(url)
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 11) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120 Mobile Safari/537.36")
            .header("Accept-Language", "en-US,en;q=0.9").build()
        http.newCall(request).execute().use { return it.body?.string() ?: "" }
    }

    private fun playYoutube(query: String): String {
        val results = "https://www.youtube.com/results?search_query=" + URLEncoder.encode(query, "UTF-8")
        val id = runCatching { Matching.youtubeVideoId(get(results)) }.getOrNull()
        if (id == null) return launch(Intent(Intent.ACTION_VIEW, Uri.parse(results))) ?: "I opened YouTube results for $query."
        val app = Intent(Intent.ACTION_VIEW, Uri.parse("vnd.youtube:$id"))
        val intent = if (app.resolveActivity(context.packageManager) != null) app
        else Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/watch?v=$id"))
        return launch(intent) ?: "Playing $query on YouTube."
    }

    private fun weather(place: String): String = try {
        val found = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search".toHttpUrl().newBuilder()
            .addQueryParameter("name", place).addQueryParameter("count", "1").addQueryParameter("language", "en").build().toString()))
        val spot = found.optJSONArray("results")?.optJSONObject(0)
        if (spot == null) "I couldn't find a place called $place." else {
            val forecast = JSONObject(get("https://api.open-meteo.com/v1/forecast".toHttpUrl().newBuilder()
                .addQueryParameter("latitude", spot.getDouble("latitude").toString())
                .addQueryParameter("longitude", spot.getDouble("longitude").toString())
                .addQueryParameter("timezone", "auto").addQueryParameter("forecast_days", "7")
                .addQueryParameter("current", "temperature_2m,weather_code")
                .addQueryParameter("daily", "weather_code,temperature_2m_min,temperature_2m_max,precipitation_probability_max")
                .build().toString()))
            Matching.weatherText(spot, forecast)
        }
    } catch (e: Exception) {
        "I can't get the weather right now."
    }

    // ---------- phone settings ----------

    private fun volume(level: Int, change: String): String {
        val audio = context.getSystemService(AudioManager::class.java)
        val stream = AudioManager.STREAM_MUSIC
        val max = audio.getStreamMaxVolume(stream)
        when {
            level in 0..100 -> audio.setStreamVolume(stream, Math.round(level / 100f * max), AudioManager.FLAG_SHOW_UI)
            change == "up" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            change == "down" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            change == "mute" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
            change == "unmute" -> audio.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_SHOW_UI)
            else -> return "Tell me a volume level, or say up or down."
        }
        return "Volume is now ${Math.round(audio.getStreamVolume(stream) * 100f / max)} percent."
    }

    private fun brightness(level: Int, change: String): String {
        if (!Settings.System.canWrite(context)) {
            open(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:${context.packageName}")))
            return "To change brightness, please allow Nuero to modify system settings. I've opened that setting."
        }
        val resolver = context.contentResolver
        val now = Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS, 128)
        val target = when {
            level in 0..100 -> Math.round(level / 100f * 255)
            change == "up" -> now + 50
            change == "down" -> now - 50
            else -> return "Tell me a brightness level, or say up or down."
        }.coerceIn(5, 255)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS_MODE, Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL)
        Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target)
        return "Brightness is now ${Math.round(target * 100f / 255)} percent."
    }

    private fun torch(on: Boolean): String {
        val cameras = context.getSystemService(CameraManager::class.java)
        val withFlash = cameras.cameraIdList.firstOrNull {
            cameras.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
        } ?: return "This phone has no torch."
        cameras.setTorchMode(withFlash, on)
        return if (on) "Torch on." else "Torch off."
    }

    private fun alarm(hour: Int, minute: Int, label: String): String {
        val intent = Intent(AlarmClock.ACTION_SET_ALARM).putExtra(AlarmClock.EXTRA_HOUR, hour)
            .putExtra(AlarmClock.EXTRA_MINUTES, minute).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        if (label.isNotEmpty()) intent.putExtra(AlarmClock.EXTRA_MESSAGE, label)
        val h = if (hour % 12 == 0) 12 else hour % 12
        return launch(intent) ?: "Alarm set for $h:${"%02d".format(minute)} ${if (hour < 12) "AM" else "PM"}."
    }

    private fun timer(seconds: Int): String {
        if (seconds <= 0) return "How long should the timer be?"
        val intent = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, seconds)
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        return launch(intent) ?: "Timer started."
    }

    // ---------- people ----------

    private fun has(permission: String) = ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    private fun askFor(why: String): String {
        Nuero.permissionRequests.tryEmit(PEOPLE_PERMISSIONS)
        return "I need permission to $why. Please tap Allow for each one on the Nuero screen, then ask me again."
    }

    /** Contacts, calls and SMS are asked for together, before anything is prepared (real test: the call
     *  permission was only asked after "yes", so the dialler opened instead of calling). */
    private fun missing(vararg permissions: String) = permissions.any { !has(it) }

    private class Person(val name: String, val values: List<String>)

    private fun people(kind: String): List<Person> {
        val (uri, column) = if (kind == "email") ContactsContract.CommonDataKinds.Email.CONTENT_URI to ContactsContract.CommonDataKinds.Email.ADDRESS
        else ContactsContract.CommonDataKinds.Phone.CONTENT_URI to ContactsContract.CommonDataKinds.Phone.NUMBER
        val found = linkedMapOf<String, MutableList<String>>()
        context.contentResolver.query(uri, arrayOf(ContactsContract.Contacts.DISPLAY_NAME, column), null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(0) ?: continue
                val value = c.getString(1) ?: continue
                val list = found.getOrPut(name) { mutableListOf() }
                // The same number saved twice ("+91 98765..." and "98765...") counts once.
                val same = { a: String -> if (kind == "email") a.equals(value, true) else a.filter(Char::isDigit).takeLast(10) == value.filter(Char::isDigit).takeLast(10) }
                if (list.none(same)) list += value
            }
        }
        return found.map { Person(it.key, it.value) }
    }

    /** One contact for what was said, or a sentence asking which one / saying none matched. */
    private fun findPerson(spoken: String, kind: String): Pair<Person?, String?> {
        val matches = Matching.best(spoken, people(kind), { it.name })
        return when {
            matches.isEmpty() -> null to "I couldn't find $spoken in your contacts${if (kind == "email") " with an email address" else ""}."
            matches.size > 1 -> null to "Several contacts match: ${matches.joinToString(", ") { it.name }}. Ask which one."
            else -> matches.first() to null
        }
    }

    private class Sim(val handle: PhoneAccountHandle, val label: String)

    /** The SIMs that can make calls, in slot order, with their network names ("Jio", "Airtel"). */
    @SuppressLint("MissingPermission")  // checked before every use
    private fun sims(): List<Sim> {
        val telecom = context.getSystemService(TelecomManager::class.java)
        val subs = context.getSystemService(SubscriptionManager::class.java)?.activeSubscriptionInfoList.orEmpty()
        return telecom.callCapablePhoneAccounts.map { handle ->
            val sub = subs.firstOrNull { it.subscriptionId.toString() == handle.id || it.iccId == handle.id }
            val name = sub?.displayName?.toString() ?: telecom.getPhoneAccount(handle)?.label?.toString() ?: ""
            Triple(sub?.simSlotIndex ?: Int.MAX_VALUE, handle, name)
        }.sortedBy { it.first }.map { Sim(it.second, it.third) }
    }

    private fun simNames(sims: List<Sim>) =
        sims.mapIndexed { i, sim -> "SIM ${i + 1}" + if (sim.label.isNotEmpty()) " (${sim.label})" else "" }.joinToString(" or ")

    @SuppressLint("MissingPermission")
    private fun prepareCall(spoken: String, simAsked: Int?): ToolResult {
        if (missing(*PEOPLE_PERMISSIONS)) return ToolResult(askFor("read your contacts, see your SIMs and make calls"))
        val (person, problem) = findPerson(spoken, "phone")
        if (person == null) return ToolResult(problem!!)
        val number = person.values.first()
        if (com.ramanar.nuero.Edition.play) {  // the dialler opens and the user taps Call, so no SIM question
            return ToolResult("Ready to call ${person.name} on ${Matching.spokenNumber(number)}. Ask 'Shall I call?' and wait.",
                Draft("call", person.name, number, sim = -1))
        }
        val sims = sims()
        val hasDefault = context.getSystemService(TelecomManager::class.java).getDefaultOutgoingPhoneAccount("tel") != null
        // Two SIMs and no default: the phone would show "SIM 1 or SIM 2?" itself, so Nuero asks first (owner's request).
        val sim = when (val pick = Matching.pickSim(sims.size, simAsked, hasDefault)) {
            SimPick.Ask -> return ToolResult("Ask the owner which SIM to call ${person.name} from: ${simNames(sims)}? " +
                "Then call prepare_call again with sim 1 or 2.")
            SimPick.Invalid -> return ToolResult("This phone has ${simNames(sims)}. Ask which one.")
            SimPick.Default -> -1
            is SimPick.Use -> pick.index
        }
        val from = if (sim >= 0) " from " + simNames(listOf(sims[sim])).replace("SIM 1", "SIM ${sim + 1}") else ""
        val more = if (person.values.size > 1) " (they have ${person.values.size} numbers; this is the first)" else ""
        return ToolResult("Ready to call ${person.name} on ${Matching.spokenNumber(number)}$from$more. Ask 'Shall I call?' and wait.",
            Draft("call", person.name, number, sim = sim))
    }

    private fun prepareMessage(app: String, spoken: String, message: String): ToolResult {
        if (message.isEmpty()) return ToolResult("What should the message say?")
        val sms = app.contains("sms") || app.contains("text")
        if (missing(Manifest.permission.READ_CONTACTS) || (sms && !com.ramanar.nuero.Edition.play && missing(Manifest.permission.SEND_SMS))) {
            return ToolResult(askFor(if (sms) "read your contacts and send SMS" else "read your contacts"))
        }
        val (person, problem) = findPerson(spoken, "phone")
        if (person == null) return ToolResult(problem!!)
        val kind = if (sms) "sms" else "whatsapp"
        val number = if (kind == "whatsapp") Matching.internationalNumber(person.values.first())
            ?: return ToolResult("I can't use ${person.name}'s number for WhatsApp.") else person.values.first()
        val where = if (kind == "sms") "an SMS" else "a WhatsApp message"
        return ToolResult("Prepared $where to ${person.name}: \"$message\". Read it back and ask 'Shall I send it?'.",
            Draft(kind, person.name, number, body = message))
    }

    private fun prepareEmail(to: String, subject: String, body: String): ToolResult {
        if (body.isEmpty()) return ToolResult("What should the email say?")
        val (who, address) = if (to.contains("@")) to to to else {
            if (missing(Manifest.permission.READ_CONTACTS)) return ToolResult(askFor("read your contacts"))
            val (person, problem) = findPerson(to, "email")
            if (person == null) return ToolResult(problem!!)
            person.name to person.values.first()
        }
        val about = if (subject.isEmpty()) "no subject" else "subject \"$subject\""
        return ToolResult("Prepared an email to $who ($address), $about: \"$body\". Read it back and ask 'Shall I send it?'.",
            Draft("email", who, address, subject, body))
    }

    // ---------- sending (only after "yes", checked by Conversation) ----------

    private fun send(draft: Draft): String {
        NueroLog.info("Sending ${draft.kind} to ${draft.who}")
        return when (draft.kind) {
            "call" -> call(draft)
            "sms" -> sms(draft)
            "whatsapp" -> whatsapp(draft)
            "email" -> email(draft)
            else -> "I can't send that."
        }
    }

    /** Through Android's call service, on the chosen SIM: no SIM chooser, and it works from the background. */
    @SuppressLint("MissingPermission")
    private fun call(draft: Draft): String {
        if (com.ramanar.nuero.Edition.play) {  // Play: the dialler with the number in; the user taps Call
            return launch(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", draft.to, null)))
                ?: "I opened the dialler with ${draft.who}'s number. Tap Call, ${com.ramanar.nuero.Address.inside}."
        }
        if (missing(*PEOPLE_PERMISSIONS)) return askFor("make calls")
        val extras = Bundle()
        if (draft.sim >= 0) {
            val sim = sims().getOrNull(draft.sim) ?: return "SIM ${draft.sim + 1} isn't available right now."
            extras.putParcelable(TelecomManager.EXTRA_PHONE_ACCOUNT_HANDLE, sim.handle)
        }
        context.getSystemService(TelecomManager::class.java).placeCall(Uri.fromParts("tel", draft.to, null), extras)
        return "Calling ${draft.who}" + (if (draft.sim >= 0) " from SIM ${draft.sim + 1}." else ".")
    }

    private fun sms(draft: Draft): String {
        if (com.ramanar.nuero.Edition.play) {  // Play: no SEND_SMS; the messages app with the text in, the user taps Send
            val open = Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:${draft.to}")).putExtra("sms_body", draft.body)
            return launch(open) ?: "I opened your messages with the text ready. Tap Send, ${com.ramanar.nuero.Address.inside}."
        }
        if (!has(Manifest.permission.SEND_SMS)) return askFor("send SMS")
        @Suppress("DEPRECATION")  // Android 11 has no SmsManager system service yet
        val sms = (if (Build.VERSION.SDK_INT >= 31) context.getSystemService(SmsManager::class.java) else SmsManager.getDefault())
            ?: return "This phone can't send SMS."
        sms.sendMultipartTextMessage(draft.to, null, sms.divideMessage(draft.body), null, null)
        return "SMS sent to ${draft.who}."
    }

    private fun whatsapp(draft: Draft): String {
        val link = Uri.parse("https://api.whatsapp.com/send?phone=${draft.to}&text=${URLEncoder.encode(draft.body, "UTF-8").replace("+", "%20")}")
        val app = listOf("com.whatsapp", "com.whatsapp.w4b").firstOrNull { installed(it) } ?: return "WhatsApp isn't installed."
        val chat = Intent(Intent.ACTION_VIEW, link).setPackage(app)
        if (!NueroAccess.isOn) return launch(chat) ?: ("I opened WhatsApp with the message ready. Tap Send, ${com.ramanar.nuero.Address.inside}." +
            if (com.ramanar.nuero.Edition.play) "" else " To let me press Send myself, turn on Nuero in Accessibility settings.")
        var problem: String? = null
        val sent = NueroAccess.openAndPressSend(app, listOf("$app:id/send")) { problem = launch(chat) }
        problem?.let { return it }
        return if (sent) "WhatsApp message sent to ${draft.who}."
        else "I opened the chat with the message ready, but couldn't press Send. Please tap Send."
    }

    private fun email(draft: Draft): String {
        val enc = { s: String -> URLEncoder.encode(s, "UTF-8").replace("+", "%20") }
        val mail = Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${draft.to}?subject=${enc(draft.subject)}&body=${enc(draft.body)}"))
        val gmail = "com.google.android.gm"
        if (installed(gmail)) mail.setPackage(gmail)
        if (!installed(gmail) || !NueroAccess.isOn) return launch(mail) ?: "I opened the email with everything filled in. Tap Send, ${com.ramanar.nuero.Address.inside}."
        var problem: String? = null
        val sent = NueroAccess.openAndPressSend(gmail, listOf("$gmail:id/send")) { problem = launch(mail) }
        problem?.let { return it }
        return if (sent) "Email sent to ${draft.who}."
        else "I opened the email ready to go, but couldn't press Send. Please tap Send."
    }

    companion object {
        /** Play only reads contacts: calls and SMS open the user's own apps (launch plan #3). */
        val PEOPLE_PERMISSIONS = if (com.ramanar.nuero.Edition.play) arrayOf(Manifest.permission.READ_CONTACTS)
        else arrayOf(Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE,
            Manifest.permission.SEND_SMS, Manifest.permission.READ_PHONE_STATE)
    }

    private fun installed(pkg: String) = try {
        context.packageManager.getPackageInfo(pkg, 0)
        true
    } catch (e: PackageManager.NameNotFoundException) {
        false
    }
}
