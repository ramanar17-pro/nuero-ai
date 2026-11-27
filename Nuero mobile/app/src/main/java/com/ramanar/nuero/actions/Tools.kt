package com.ramanar.nuero.actions

import com.ramanar.nuero.live.LiveProtocol.Tool
import org.json.JSONObject

/** Something prepared to send or call, waiting for the owner's "yes". */
data class Draft(
    val kind: String,  // "call", "sms", "whatsapp" or "email"
    val who: String,  // the contact's name as saved
    val to: String,  // number or email address
    val subject: String = "",
    val body: String = "",
    val sim: Int = -1,  // calls only: 0-based SIM, -1 for the phone's default
) {
    val key get() = listOf(kind, to, subject, body, sim).joinToString("|")
}

data class ToolResult(val text: String, val draft: Draft? = null)

/** The actions Gemini may use on the phone. Sending is two steps, so the code (not just the prompt) makes sure of "yes" first. */
object Tools {
    private fun str(description: String) = "STRING" to description
    private fun int(description: String) = "INTEGER" to description

    val phone: List<Tool> = listOf(
        Tool("turn_off", "Stop listening and end the conversation until the owner taps Nuero again."),
        Tool("open_app", "Open an app on the phone by name.", mapOf("name" to str("The app's name, e.g. 'WhatsApp', 'Instagram', 'Camera'.")), listOf("name")),
        Tool("go_home", "Go to the home screen (use for 'close the app')."),
        Tool("lock_screen", "Lock the phone's screen (use for 'shut down' or 'lock the phone')."),
        Tool("play_youtube", "Find a song or video on YouTube and play it.", mapOf("query" to str("Song or video to play.")), listOf("query")),
        Tool("open_website", "Open a website in the browser. Only when the owner asks to open a site.",
            mapOf("url" to str("Full URL starting with https://")), listOf("url")),
        Tool("get_weather", "Get the weather now and for 7 days silently, to answer out loud.",
            mapOf("place" to str("City or town; empty for the owner's home city."))),
        Tool("set_volume", "Change the media volume. Give level or change.",
            mapOf("level" to int("0 to 100."), "change" to str("up, down, mute or unmute"))),
        Tool("set_brightness", "Change the screen brightness. Give level or change.",
            mapOf("level" to int("0 to 100."), "change" to str("up or down"))),
        Tool("torch", "Turn the torch (flashlight) on or off.", mapOf("on" to ("BOOLEAN" to "true to turn on, false to turn off.")), listOf("on")),
        Tool("set_alarm", "Set an alarm in the clock app.",
            mapOf("hour" to int("0 to 23."), "minute" to int("0 to 59."), "label" to str("What it's for, may be empty.")), listOf("hour", "minute")),
        Tool("set_timer", "Start a timer in the clock app.", mapOf("seconds" to int("Total length in seconds.")), listOf("seconds")),
        Tool("prepare_call", "Prepare a phone call to a contact. Nothing happens yet: say who and the number, ask 'Shall I call?'.",
            mapOf("contact" to str("Contact name as the owner said it, e.g. 'Amma'."),
                "sim" to int("1 or 2, only when the owner said which SIM to call from.")), listOf("contact")),
        Tool("prepare_message", "Prepare a WhatsApp or SMS message. Nothing is sent yet: read it back and ask 'Shall I send it?'.",
            mapOf("app" to str("whatsapp or sms"), "contact" to str("Contact name as the owner said it."),
                "message" to str("The message, in the language the owner asked for.")), listOf("app", "contact", "message")),
        Tool("prepare_email", "Prepare an email with Gmail. Nothing is sent yet: read it back and ask 'Shall I send it?'.",
            mapOf("to" to str("Contact name or email address."), "subject" to str("May be empty."), "body" to str("The message.")),
            listOf("to", "body")),
        Tool("send_prepared", "Do the prepared call, message or email. Only after the owner said yes to the read-back."),
        Tool("remember_note", "Remember something for the owner in Nuero's folder (a note, not tied to a time).",
            mapOf("text" to str("What to remember.")), listOf("text")),
        Tool("set_reminder", "Remind the owner of something at a time. Nuero will say it out loud when the time comes.",
            mapOf("text" to str("What to remind them about, e.g. 'write the test'."),
                "when" to str("Local date and time, ISO format, e.g. 2026-10-26T07:00.")), listOf("text", "when")),
        Tool("recall_memory", "Read back the notes and upcoming reminders Nuero is remembering."),
    )

    /** Extra instructions for the phone, after the shared brain. */
    const val PHONE_RULES = "To call, message or email someone: call prepare_call, prepare_message or prepare_email, " +
        "read back who (and the message), ask 'Shall I send it?' or 'Shall I call?', and wait for the answer. " +
        "Call send_prepared only after they say yes, and only once. If several contacts match, ask which one. " +
        "If prepare_call asks which SIM, ask the owner 'SIM 1 or SIM 2?' and call prepare_call again with their answer. " +
        "Never send messages to more than one person at a time. " +
        "To remember something call remember_note; for 'remind me ...' call set_reminder with the exact local time " +
        "worked out from now; 'what do you remember' calls recall_memory."

    /** Nuero Health's actions: offered to Gemini only while the owner has Health switched on. */
    val health: List<Tool> = listOf(
        Tool("scan_food", "Open Nuero Health's food scanner, so you can see the owner's food through the camera. " +
            "For 'see my food', 'scan my food', 'check my food', 'is this healthy?', 'look at what I'm eating', " +
            "'en saapadu paaru', 'idhu healthy-aa?'."),
        Tool("report_meal", "Report the meal you see in the scanner pictures: it's shown on the owner's screen. " +
            "Call it as soon as you can see the food clearly.",
            mapOf(
                "foods" to str("Foods with portion guesses, separated by commas, e.g. '2 idli, sambar (1 bowl), coconut chutney'."),
                "health_percent" to int("0 to 100, scored with the fixed rubric in your instructions."),
                "good" to str("What's healthy about it, one short sentence."),
                "improve" to str("What to change, one short sentence."),
                "calories" to int("Rough estimate for the whole plate."),
                "tomorrow" to str("Tomorrow's menu in order, one short list per meal, with raw, no-oil no-boil and normal " +
                    "home food: 'Breakfast: soaked ragi flakes with jaggery and coconut + 1 banana; Lunch: brown rice, " +
                    "dal and raw vegetable salad; Snack: sprout salad; Dinner: 2 chapati with light paneer curry'."),
            ),
            listOf("foods", "health_percent", "tomorrow")),
        Tool("food_plan", "Read the owner's saved food plan: today's (made yesterday) and tomorrow's. For 'what should " +
            "I eat tomorrow?', 'what's my plan for dinner?', 'naalaikku enna saapidalam?'.",
            mapOf("meal" to str("breakfast, lunch, snack or dinner; empty for all."))),
        Tool("find_healthy_meals", "Search websites for healthy meal ideas and recipes, to suggest food. For 'suggest " +
            "a healthy meal', 'what should I eat?', 'give me a no oil no boil recipe', 'healthy dinner ideas', " +
            "'enna saapidalam?'.",
            mapOf("search" to str("A short search, e.g. 'no oil no boil breakfast', 'raw vegetable salad', " +
                "'ragi dinner low oil', 'paneer light dinner'.")), listOf("search")),
        Tool("food_summary", "How healthy the owner ate: average score, best and lowest meals. For 'how healthy did I " +
            "eat this week?'.", mapOf("days" to int("How many days back, 7 for a week."))),
    )

    private const val HEALTH_RULES = "Nuero Health: for 'see my food', 'scan my food' or 'is this healthy?' call scan_food. " +
        "While the scanner is open, pictures of the owner's food arrive about once a second. As soon as you can see " +
        "the food clearly, call report_meal at once, before saying anything (don't wait to be asked, and don't say 'let me see'); if it isn't clear, say 'Hold it a little closer, {address}.' " +
        "If the picture is dark, suggest the torch button on the scanner. Be quick: for a big plate or several dishes, " +
        "report what you can see in the first clear picture; the owner can tap Scan again. " +
        "Name Indian and Tamil dishes properly: idli, dosa, pongal, sambar, rasam, kootu, poriyal, biryani, parotta. " +
        "Score health_percent with this fixed rubric so scores stay steady from day to day: more vegetables, fruit and " +
        "fibre is better; more protein (dal, eggs, paneer, fish, chicken, sprouts) is better; whole grains (millets, ragi, " +
        "brown rice, chapati) score better than refined ones (maida, large amounts of white rice); deep-fried food, sugar, " +
        "sweets, bakery items and sugary drinks lower it; compare the portion with a normal plate. " +
        "Tomorrow's menu: in order Breakfast; Lunch; Snack; Dinner, one short list each with simple portions, home " +
        "food easy to get in Tamil Nadu, filling today's gaps (no vegetables today, more tomorrow; fried or heavy " +
        "today, lighter tomorrow). Mix three kinds of food every day: raw food (fruit, sprouts, raw vegetable salads, " +
        "soaked nuts, coconut, tender coconut, juice of amla or cucumber), no-oil no-boil dishes (soaked aval or ragi " +
        "flakes with jaggery and coconut, sprout salad, vegetable kosambari, fruit and nut bowls, banana-stem juice) " +
        "and normal cooked home food with little oil. Keep portions light (e.g. 2 chapati, not 3). Always suggest " +
        "home food; never suggest ordering food from outside. " +
        "After report_meal, say ONE short sentence: the food, the percent and the one change to make (e.g. '{Address}, idli " +
        "and sambar, 78 percent; add some vegetables.'), then 'Tomorrow's plan is on your screen.' Read the menu aloud " +
        "only if asked. If the owner says it's wrong, ask what it really was and call report_meal again. For the saved " +
        "plan call food_plan; for 'how healthy did I eat' call food_summary. For new healthy meal ideas or recipes call " +
        "find_healthy_meals and suggest 2 or 3 dishes in order (raw, no-oil no-boil or normal home food). Keep every food answer to one or two short " +
        "sentences. " +
        "Never say a meal is safe for an allergy or a medical condition: you can't see every ingredient, so say to " +
        "check the ingredients. Scores are guidance, not medical advice."

    /** The Health rules plus what the owner told Nuero in "About you" (empty parts left out). */
    fun healthRules(foodType: String, allergies: String, goal: String, recent: String = ""): String {
        val about = listOfNotNull(
            foodType.takeIf { it.isNotBlank() }?.let { "Food type: $it." },
            allergies.takeIf { it.isNotBlank() }?.let { "Avoid: $it." },
            goal.takeIf { it.isNotBlank() }?.let {
                "Goal: $it." + if (it == "control sugar") " Rice, sweets and sugary drinks count harder." else ""
            },
        )
        val rules = if (about.isEmpty()) HEALTH_RULES else HEALTH_RULES + " The owner: " + about.joinToString(" ")
        val said = if (recent.isBlank()) rules else "$rules Meals: $recent"
        return said.replace("{Address}", com.ramanar.nuero.Address.start).replace("{address}", com.ramanar.nuero.Address.inside)
    }

    fun args(json: JSONObject, name: String) = json.optString(name, "").trim()

    /** The owner's language choice in Settings, added to the instructions; empty for "answer in the language spoken". */
    fun languageRule(choice: String): String = when (choice) {
        "english" -> "Always answer in English, even when the owner speaks Tamil."
        "tamil" -> "Always answer in Tamil, even when the owner speaks English."
        else -> ""
    }

    /** With the phone locked only questions are answered; actions wait until it's unlocked. */
    private val LOCKED_OK = setOf("get_weather", "recall_memory", "food_plan", "food_summary", "find_healthy_meals", "turn_off")

    fun allowedWhenLocked(name: String) = name in LOCKED_OK

    val LOCKED: String get() = "The phone is locked, ${com.ramanar.nuero.Address.inside}. Unlock it first, then ask me again."
}
