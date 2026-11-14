package com.ramanar.nuero.wake

import android.content.Context
import com.ramanar.nuero.NueroLog
import okhttp3.OkHttpClient
import okhttp3.Request
import org.vosk.Model
import org.vosk.Recognizer
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** Vosk on the phone: the same small English model as the laptop (about 40 MB, downloaded once). */
object Vosk {
    private const val NAME = "vosk-model-small-en-us-0.15"
    private const val URL = "https://alphacephei.com/vosk/models/$NAME.zip"
    private lateinit var dir: File
    private var model: Model? = null

    fun init(context: Context) {
        dir = File(context.filesDir, "vosk")
    }

    val ready: Boolean get() = File(dir, "am/final.mdl").exists() && File(dir, "conf/model.conf").exists()

    /** Downloads and unpacks the model; [progress] gets 0..1. */
    fun download(progress: (Float) -> Unit) {
        if (ready) return progress(1f)
        val parent = dir.parentFile!!
        val zip = File(parent, "vosk.zip.part")
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        http.newCall(Request.Builder().url(URL).build()).execute().use { response ->
            if (!response.isSuccessful) throw IllegalStateException("Download failed: ${response.code}")
            val body = response.body ?: throw IllegalStateException("Empty download")
            val total = body.contentLength().coerceAtLeast(1)
            var done = 0L
            body.byteStream().use { input ->
                zip.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        output.write(buffer, 0, n)
                        done += n
                        progress(0.9f * done / total)
                    }
                }
            }
        }
        val unpacked = File(parent, "vosk.part")
        unpacked.deleteRecursively()
        unpacked.mkdirs()
        val root = unpacked.canonicalPath + File.separator
        ZipInputStream(zip.inputStream()).use { input ->
            while (true) {
                val entry = input.nextEntry ?: break
                val name = entry.name.removePrefix("$NAME/")
                if (name.isEmpty()) continue
                val target = File(unpacked, name)
                if (!target.canonicalPath.startsWith(root)) continue  // never outside the folder
                if (entry.isDirectory) target.mkdirs() else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { input.copyTo(it) }
                }
            }
        }
        zip.delete()
        dir.deleteRecursively()
        unpacked.renameTo(dir)
        NueroLog.info("Hands-free model ready")
        progress(1f)
    }

    @Synchronized
    private fun model(): Model = model ?: Model(dir.path).also {
        model = it
        NueroLog.info("Hands-free model loaded")
    }

    /** A fresh recogniser that only knows the wake words (faster and fewer mistakes). */
    fun words(): VoskWords = VoskWords(Recognizer(model(), 16_000f, WakeRules.grammarJson()))
}

class VoskWords(private val recognizer: Recognizer) : Words {
    override fun accept(pcm: ByteArray): Boolean = recognizer.acceptWaveForm(pcm, pcm.size)
    override fun result(): String = recognizer.result
    override fun partial(): String = recognizer.partialResult
    override fun reset() = recognizer.reset()
    fun close() = runCatching { recognizer.close() }.let { }
}
