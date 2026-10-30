package com.ramanar.nuero.voice

import android.content.Context
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.ramanar.nuero.NueroLog
import com.ramanar.nuero.audio.Mic
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The voice check's models and the owner's voiceprint, kept in the app's own storage.
 * The models (about 80 MB) are downloaded once, during voice setup; the voiceprint never leaves the phone.
 */
object VoiceEngine {
    private var extractors: List<SpeakerEmbeddingExtractor>? = null
    private lateinit var dir: File

    fun init(context: Context) {
        dir = context.filesDir
    }

    private val modelDir get() = File(dir, "speaker")
    private val printFile get() = File(dir, "voiceprint.bin")
    val samplesDir get() = File(dir, "voice_samples")

    val modelsReady get() = VoiceMath.MODELS.all { File(modelDir, it).let { f -> f.exists() && f.length() > 1_000_000 } }
    val hasVoiceprint get() = printFile.exists()

    /** Downloads the two models; [progress] gets 0..1. */
    fun downloadModels(progress: (Float) -> Unit) {
        modelDir.mkdirs()
        val http = OkHttpClient.Builder().readTimeout(60, TimeUnit.SECONDS).build()
        VoiceMath.MODELS.forEachIndexed { index, name ->
            val target = File(modelDir, name)
            if (target.exists() && target.length() > 1_000_000) return@forEachIndexed
            val part = File(modelDir, "$name.part")
            http.newCall(Request.Builder().url(VoiceMath.MODEL_URL + name).build()).execute().use { response ->
                if (!response.isSuccessful) throw IllegalStateException("Download failed: ${response.code}")
                val body = response.body ?: throw IllegalStateException("Empty download")
                val total = body.contentLength().coerceAtLeast(1)
                var done = 0L
                body.byteStream().use { input ->
                    part.outputStream().use { output ->
                        val buffer = ByteArray(64 * 1024)
                        while (true) {
                            val n = input.read(buffer)
                            if (n < 0) break
                            output.write(buffer, 0, n)
                            done += n
                            progress((index + done.toFloat() / total) / VoiceMath.MODELS.size)
                        }
                    }
                }
            }
            part.renameTo(target)
        }
        progress(1f)
    }

    @Synchronized
    private fun load(): List<SpeakerEmbeddingExtractor> = extractors ?: VoiceMath.MODELS.map {
        SpeakerEmbeddingExtractor(null, SpeakerEmbeddingExtractorConfig(model = File(modelDir, it).path, numThreads = 2))
    }.also {
        extractors = it
        NueroLog.info("Voice models loaded")
    }

    /** A voice signature for 16 kHz, 16-bit mono audio. */
    @Synchronized
    fun embed(pcm: ByteArray): DoubleArray {
        val samples = FloatArray(pcm.size / 2) { i ->
            ((pcm[2 * i].toInt() and 0xFF) or (pcm[2 * i + 1].toInt() shl 8)).toShort() / 32768f
        }
        return VoiceMath.combine(load().map { extractor ->
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(samples, Mic.RATE)
                stream.inputFinished()
                extractor.compute(stream)
            } finally {
                stream.release()
            }
        })
    }

    @Synchronized
    fun sizes(): List<Int> = load().map { it.dim() }

    fun saveVoiceprint(print: DoubleArray) {
        DataOutputStream(printFile.outputStream()).use { out ->
            out.writeInt(print.size)
            print.forEach { out.writeDouble(it) }
        }
    }

    fun voiceprint(): DoubleArray? = if (!printFile.exists()) null else
        DataInputStream(printFile.inputStream()).use { input -> DoubleArray(input.readInt()) { input.readDouble() } }
}

/** Records one spoken line for voice setup: starts when speech starts, ends after a short pause. */
object LineRecorder {
    fun record(maxWaitMs: Long = 10_000, maxLineMs: Long = 9_000): ByteArray? {
        val chunks = LinkedBlockingQueue<ByteArray>()
        val mic = Mic(onChunk = { chunks.put(it) }, onLevel = {})
        mic.start()
        try {
            val line = java.io.ByteArrayOutputStream()
            var started = false
            var quietMs = 0L
            var waitedMs = 0L
            while (true) {
                val chunk = chunks.poll(1, TimeUnit.SECONDS) ?: return null
                val loud = com.ramanar.nuero.live.Conversation.rms(chunk) > 300
                if (!started) {
                    waitedMs += 100
                    if (loud) started = true else if (waitedMs > maxWaitMs) return null else continue
                }
                line.write(chunk)
                quietMs = if (loud) 0 else quietMs + 100
                if (quietMs >= 1_000 || line.size() >= maxLineMs * 32) return line.toByteArray()
            }
        } finally {
            mic.stop()
        }
    }
}
