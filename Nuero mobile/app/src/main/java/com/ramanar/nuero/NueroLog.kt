package com.ramanar.nuero

import android.content.Context
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * The phone's version of nuero.log, in the app's own storage. Read it over USB with
 * `adb shell run-as com.ramanar.nuero cat files/nuero.log`. Never given the key or the passkey.
 */
object NueroLog {
    private const val MAX_BYTES = 500_000L
    private var file: File? = null
    private val stamp = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun init(context: Context) {
        file = File(context.filesDir, "nuero.log")
    }

    @Synchronized
    fun info(message: String) {
        val f = file ?: return
        if (f.length() > MAX_BYTES) f.renameTo(File(f.parentFile, "nuero.log.1"))
        f.appendText("${LocalDateTime.now().format(stamp)} $message\n")
    }
}
