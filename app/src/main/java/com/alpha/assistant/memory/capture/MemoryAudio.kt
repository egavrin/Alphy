package com.alpha.assistant.memory.capture

import android.content.Context
import com.alpha.assistant.voice.GigaamModel
import com.alpha.assistant.voice.Microphone
import com.alpha.assistant.voice.PcmSource
import com.alpha.assistant.voice.PcmStream
import com.alpha.assistant.voice.SAMPLE_RATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal const val MEMORY_AUDIO_MIME = "audio/wav"
internal const val MEMORY_RECORDING_SECONDS = 60
private const val MAX_SAMPLES = SAMPLE_RATE * MEMORY_RECORDING_SECONDS
private const val WAV_HEADER_BYTES = 44
private const val BYTES_PER_SAMPLE = 2

/** One recording, with a stop that retains samples and a cancel that discards them. */
internal class MemoryPcmCapture(private val source: PcmSource = Microphone) {
    private enum class Ending { Stop, Cancel }

    private val lock = Any()
    private var stream: PcmStream? = null
    @Volatile private var ending: Ending? = null

    fun stop() = end(Ending.Stop)
    fun cancel() = end(Ending.Cancel)

    private fun end(reason: Ending) {
        val input = synchronized(lock) {
            if (ending == null || reason == Ending.Cancel) ending = reason
            stream.also { stream = null }
        }
        input?.close()
    }

    /** Read this recording once on a worker thread. */
    suspend fun record(onRecording: suspend () -> Unit): ByteArray? {
        if (ending != null) return null
        val data = ByteBuffer.allocate(WAV_HEADER_BYTES + MAX_SAMPLES * BYTES_PER_SAMPLE).order(ByteOrder.LITTLE_ENDIAN)
        val block = ShortArray(SAMPLE_RATE / 10)
        data.position(WAV_HEADER_BYTES)
        val input = source.open()
        val accepted = synchronized(lock) {
            if (ending != null) false else {
                stream = input
                true
            }
        }
        if (!accepted) {
            input.close()
            return null
        }

        try {
            var samples = 0
            while (samples < MAX_SAMPLES && ending == null) {
                val count = input.read(block)
                if (count <= 0) {
                    check(ending != null) { "Microphone read failed: $count" }
                    break
                }
                val used = minOf(count, MAX_SAMPLES - samples)
                repeat(used) { data.putShort(block[it]) }
                samples += used
                if (samples == used && ending == null) onRecording()
            }
        } finally {
            synchronized(lock) { stream.also { stream = null } }?.close()
        }
        if (ending == Ending.Cancel || data.position() == WAV_HEADER_BYTES) return null
        val size = data.position()
        wavHeader(size - WAV_HEADER_BYTES).copyInto(data.array())
        return data.array().copyOf(size)
    }
}

private fun wavHeader(sampleBytes: Int): ByteArray =
    ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".encodeToByteArray())
        putInt(sampleBytes + WAV_HEADER_BYTES - 8)
        put("WAVEfmt ".encodeToByteArray())
        putInt(16)
        putShort(1) // PCM
        putShort(1) // Mono
        putInt(SAMPLE_RATE)
        putInt(SAMPLE_RATE * BYTES_PER_SAMPLE)
        putShort(BYTES_PER_SAMPLE.toShort())
        putShort(16)
        put("data".encodeToByteArray())
        putInt(sampleBytes)
    }.array()

/** Decode the fixed PCM format that Memory capture writes. */
internal fun decodeMemoryWav(bytes: ByteArray): ShortArray {
    val sampleBytes = bytes.size - WAV_HEADER_BYTES
    require(sampleBytes in BYTES_PER_SAMPLE..(MAX_SAMPLES * BYTES_PER_SAMPLE) && sampleBytes % BYTES_PER_SAMPLE == 0) {
        "Invalid Memory audio length"
    }
    val header = wavHeader(sampleBytes)
    require(header.indices.all { bytes[it] == header[it] }) { "Invalid Memory audio format" }
    return ShortArray(sampleBytes / BYTES_PER_SAMPLE).also {
        ByteBuffer.wrap(bytes, WAV_HEADER_BYTES, sampleBytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(it)
    }
}

/** Transcribe a retained Memory recording on this device. Blank text indicates no transcription. */
internal suspend fun transcribeMemoryAudio(context: Context, bytes: ByteArray): String = withContext(Dispatchers.IO) {
    val samples = decodeMemoryWav(bytes)
    if (samples.all { it == 0.toShort() }) return@withContext ""
    ensureActive()
    val recognizer = GigaamModel.acquire(context)
    try {
        synchronized(recognizer) {
            ensureActive()
            recognizer.recognize(samples).trim()
        }
    } finally {
        GigaamModel.release()
    }
}
