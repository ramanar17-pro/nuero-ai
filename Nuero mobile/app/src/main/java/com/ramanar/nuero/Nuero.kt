package com.ramanar.nuero

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow

/** What the screen shows, shared between the background service and the screen. */
object Nuero {
    val state = MutableStateFlow<UiState>(UiState.Idle)
    val level = MutableStateFlow(0f)
    /** Android permissions an action needs; the screen shows the "Allow" pop-up. */
    val permissionRequests = MutableSharedFlow<Array<String>>(extraBufferCapacity = 4)
    @Volatile var screenVisible = false
    /** Nuero Health's food scanner is on screen. */
    val scanning = MutableStateFlow(false)
    /** Sends one JPEG to the running conversation; null when there is none (set by Session). */
    @Volatile var sendFrame: ((ByteArray) -> Unit)? = null
    /** How many scanner pictures have reached Gemini (scan_food answers as soon as the first one has). */
    val framesSent = java.util.concurrent.atomic.AtomicInteger(0)
    /** Each opening of the scanner is a new scan; [scanByVoice]: opened by scan_food (Gemini already knows). */
    val scanId = java.util.concurrent.atomic.AtomicInteger(0)
    @Volatile var scanByVoice = false

    fun newScan(byVoice: Boolean) {
        scanByVoice = byVoice
        scanId.incrementAndGet()
    }

    /** The latest meal Gemini judged, shown as the result card; null when the card is closed. */
    val mealReport = MutableStateFlow<com.ramanar.nuero.health.MealReport?>(null)
}
