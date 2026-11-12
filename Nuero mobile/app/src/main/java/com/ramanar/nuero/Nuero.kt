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
}
