package com.ramanar.nuero.voice

import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The dots bar under the drop. The conversation asks ([ask]) from its own thread and waits;
 * the screen shows the bar while [showing] is true and hands the typed text back ([answer]).
 */
object PasskeyPrompt {
    val showing = MutableStateFlow(false)
    private val answers = LinkedBlockingQueue<String>()

    /** The typed passkey, or null if the bar was closed or nothing was typed in time. */
    fun ask(timeoutMs: Long = 60_000): String? {
        answers.clear()
        showing.value = true
        return try {
            answers.poll(timeoutMs, TimeUnit.MILLISECONDS)?.takeIf { it != CLOSED }
        } finally {
            showing.value = false
        }
    }

    fun answer(typed: String) = answers.put(typed)

    fun close() = answers.put(CLOSED)

    private const val CLOSED = "\u0000closed"
}
