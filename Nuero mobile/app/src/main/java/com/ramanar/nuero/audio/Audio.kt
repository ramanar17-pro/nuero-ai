package com.ramanar.nuero.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import com.ramanar.nuero.live.Conversation
import com.ramanar.nuero.live.Player
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.min

/** The phone's microphone: 16 kHz, 16-bit mono, handed over in 100 ms chunks. */
class Mic(private val onChunk: (ByteArray) -> Unit, private val onLevel: (Float) -> Unit) {
    private var record: AudioRecord? = null
    @Volatile private var running = false
    private var thread: Thread? = null

    @SuppressLint("MissingPermission")  // the screen asks for the microphone before starting
    fun start() {
        val minBuffer = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        // VOICE_COMMUNICATION turns on the phone's own echo cancelling where it has one.
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, CHUNK * 4))
        if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(rec.audioSessionId)?.enabled = true
        if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(rec.audioSessionId)?.enabled = true
        record = rec
        running = true
        rec.startRecording()
        thread = Thread({
            val buffer = ByteArray(CHUNK)
            while (running) {
                var filled = 0
                while (running && filled < CHUNK) {
                    val n = rec.read(buffer, filled, CHUNK - filled)
                    if (n <= 0) break
                    filled += n
                }
                if (filled == CHUNK) {
                    onLevel(level(buffer))
                    onChunk(buffer.copyOf())
                }
            }
        }, "nuero-mic").apply { start() }
    }

    fun stop() {
        running = false
        thread?.join(500)
        record?.run { runCatching { stop() }; release() }
        record = null
    }

    companion object {
        const val RATE = 16_000
        const val CHUNK = RATE * 2 / 10  // 100 ms
        fun level(pcm: ByteArray): Float = min(1.0, Conversation.rms(pcm) / 3000.0).toFloat()
    }
}

/** Plays Nuero's voice (Gemini sends 24 kHz, 16-bit mono) as it arrives. */
class Speaker(
    private val onLevel: (Float) -> Unit,
    private val clock: () -> Long = System::currentTimeMillis,
    voiceCall: Boolean = false,  // a Bluetooth headset: Nuero's voice goes through its call channel
) : Player {
    private val queue = LinkedBlockingQueue<ByteArray>()
    @Volatile private var writing = false
    @Volatile private var lastDone = 0L
    @Volatile private var running = true
    private val track: AudioTrack = AudioTrack.Builder()
        .setAudioAttributes(AudioAttributes.Builder()
            .setUsage(if (voiceCall) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(AudioFormat.Builder().setSampleRate(RATE)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
        .setBufferSizeInBytes(AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT) * 2)
        .setTransferMode(AudioTrack.MODE_STREAM)
        .build()
    private val thread = Thread({
        track.play()
        while (running) {
            val pcm = queue.poll(100, java.util.concurrent.TimeUnit.MILLISECONDS)
            if (pcm == null) {
                onLevel(0f)
                continue
            }
            writing = true
            onLevel(Mic.level(pcm))
            track.write(pcm, 0, pcm.size)
            writing = false
            lastDone = clock()
        }
    }, "nuero-speaker").apply { start() }

    override fun play(pcm: ByteArray) {
        queue.put(pcm)
    }

    override fun clear() {
        queue.clear()
        runCatching { track.pause(); track.flush(); track.play() }
    }

    /** True while playing, and for a short tail after, so the mic doesn't hear Nuero itself. */
    override fun isBusy(): Boolean = queue.isNotEmpty() || writing || clock() - lastDone < TAIL_MS

    fun waitDone(timeoutMs: Long) {
        val until = clock() + timeoutMs
        while (isBusy() && clock() < until) Thread.sleep(50)
    }

    fun release() {
        running = false
        thread.join(500)
        runCatching { track.stop() }
        track.release()
    }

    companion object {
        const val RATE = 24_000
        const val TAIL_MS = 400L
    }
}
