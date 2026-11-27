package com.ramanar.nuero.memory

import com.ramanar.nuero.brain.Brain
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Duration
import java.time.LocalDateTime
import java.util.UUID

/**
 * Nuero's own memory on the phone: notes and timed reminders, the same as the laptop (nuero/memory.py).
 * memory.json is Nuero's data; "Nuero's memory.txt" is the same thing written for the owner to read.
 * Every 4 days it is cleared, except reminders that haven't happened yet.
 */
class Memory(folder: File, private val clock: () -> LocalDateTime = LocalDateTime::now) {
    data class Entry(
        val id: String,
        val kind: String,  // "note" or "reminder"
        val text: String,
        val created: LocalDateTime,
        val due: LocalDateTime? = null,
        var done: Boolean = false,
    )

    private val dataFile = File(folder, "memory.json")
    val textFile = File(folder, "Nuero's memory.txt")
    private val entries = mutableListOf<Entry>()
    private var clearedAt: LocalDateTime = clock()

    init {
        folder.mkdirs()
        load()
        if (!dataFile.exists()) save()
    }

    @Synchronized
    fun remember(text: String): Entry = add("note", text, null)

    /** Throws [IllegalArgumentException] if [whenDue] has already passed. */
    @Synchronized
    fun remind(text: String, whenDue: LocalDateTime): Entry {
        require(whenDue.isAfter(clock())) { "${Brain.whenText(whenDue)} has already passed." }
        return add("reminder", text, whenDue)
    }

    @Synchronized
    fun summary(): String {
        val notes = entries.filter { it.kind == "note" }.map { it.text }
        val reminders = entries.filter { it.kind == "reminder" && !it.done }.map { "${it.text} at ${Brain.whenText(it.due!!)}" }
        if (notes.isEmpty() && reminders.isEmpty()) return "I'm not remembering anything right now."
        return listOfNotNull(
            reminders.takeIf { it.isNotEmpty() }?.let { "Reminders: " + it.joinToString("; ") + "." },
            notes.takeIf { it.isNotEmpty() }?.let { "Notes: " + it.joinToString("; ") + "." },
        ).joinToString(" ")
    }

    /** Reminders whose time has come (including ones missed while the phone was off). */
    @Synchronized
    fun due(): List<Entry> = entries.filter { it.kind == "reminder" && !it.done && !it.due!!.isAfter(clock()) }

    /** When the next reminder is due, for the alarm. */
    @Synchronized
    fun nextDue(): LocalDateTime? = entries.filter { it.kind == "reminder" && !it.done }.mapNotNull { it.due }.minOrNull()

    @Synchronized
    fun markDone(entry: Entry) {
        entries.filter { it.id == entry.id }.forEach { it.done = true }
        save()
    }

    /** Every 4 days start fresh, keeping only reminders that haven't happened yet. */
    @Synchronized
    fun clearIfDue(): Boolean {
        val now = clock()
        if (Duration.between(clearedAt, now) < CLEAR_EVERY) return false
        entries.retainAll { it.kind == "reminder" && !it.done && it.due!!.isAfter(now) }
        clearedAt = now
        save()
        return true
    }

    private fun add(kind: String, text: String, due: LocalDateTime?): Entry {
        val entry = Entry(UUID.randomUUID().toString().take(8), kind, text.trim(), clock().withNano(0), due?.withSecond(0)?.withNano(0))
        entries += entry
        save()
        return entry
    }

    private fun load() {
        if (!dataFile.exists()) return
        val data = runCatching { JSONObject(dataFile.readText()) }.getOrNull() ?: run {
            com.ramanar.nuero.SafeFile.keepDamaged(dataFile)  // kept aside instead of crashing or being overwritten
            return
        }
        clearedAt = LocalDateTime.parse(data.optString("cleared_at", clearedAt.toString()))
        val list = data.optJSONArray("entries") ?: JSONArray()
        for (i in 0 until list.length()) {
            val e = list.getJSONObject(i)
            entries += Entry(e.getString("id"), e.getString("kind"), e.getString("text"), LocalDateTime.parse(e.getString("created")),
                e.optString("due").takeIf { it.isNotEmpty() && it != "null" }?.let(LocalDateTime::parse), e.optBoolean("done"))
        }
    }

    private fun save() {
        val list = JSONArray()
        entries.forEach { e ->
            list.put(JSONObject().put("id", e.id).put("kind", e.kind).put("text", e.text).put("created", e.created.toString())
                .put("due", e.due?.toString() ?: "").put("done", e.done))
        }
        com.ramanar.nuero.SafeFile.write(dataFile, JSONObject().put("cleared_at", clearedAt.toString()).put("entries", list).toString(2))
        com.ramanar.nuero.SafeFile.write(textFile, asText())
    }

    private fun asText(): String {
        val lines = mutableListOf("Nuero's memory", "(Cleared every 4 days. Next clear: ${Brain.whenText(clearedAt.plus(CLEAR_EVERY))})", "", "REMINDERS")
        val reminders = entries.filter { it.kind == "reminder" }
        lines += if (reminders.isEmpty()) listOf("  (none)") else
            reminders.map { "  [${if (it.done) "done" else "    "}] ${Brain.whenText(it.due!!)}  -  ${it.text}" }
        lines += listOf("", "NOTES")
        val notes = entries.filter { it.kind == "note" }
        lines += if (notes.isEmpty()) listOf("  (none)") else notes.map { "  - ${it.text}   (saved ${Brain.whenText(it.created)})" }
        return lines.joinToString("\n") + "\n"
    }

    companion object {
        val CLEAR_EVERY: Duration = Duration.ofDays(4)
        const val LATE_AFTER_MINUTES = 5L  // later than this (phone off, asleep) the reminder was missed

        /** The same sentences as the laptop's reminders.py. */
        fun sentence(entry: Entry, now: LocalDateTime): String {
            val at = entry.due!!
            val clock = Brain.whenText(at).substringAfter(", ")
            return if (Duration.between(at, now).toMinutes() > LATE_AFTER_MINUTES) "${com.ramanar.nuero.Address.start}, you missed a reminder at $clock: ${entry.text}."
            else "${com.ramanar.nuero.Address.start}, it's $clock. Reminder: ${entry.text}."
        }
    }
}
