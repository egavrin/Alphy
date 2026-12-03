package com.alpha.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Finds the start of speech and the end of a phrase in 16 kHz samples. The positions count samples from the last [reset].
 * One thread at a time may call it; [close] must not run during [accept].
 */
internal interface PhraseEnd : AutoCloseable {
    /** Takes the next [count] samples of [block]. */
    fun accept(block: ShortArray, count: Int)
    /** The first sample of speech, or -1 before speech. */
    val speechStart: Long
    /** The sample after the last speech: the end of the phrase, or the end of the speech so far. -1 before speech. */
    val speechEnd: Long
    /** A pause followed the speech: the phrase ended at [speechEnd]. */
    val ended: Boolean
    /** Starts a new phrase. */
    fun reset()
}

/**
 * [PhraseEnd] with the Silero VAD model (assets vad/silero_vad.onnx, MIT) and the rules of VADIterator of the silero-vad package:
 * windows of 512 samples with 64 samples of context, speech from a probability of 0.5, silence below 0.35, and the end after
 * [PAUSE_MS] of silence. The model loads in the constructor.
 */
internal class SileroPhraseEnd(context: Context) : PhraseEnd {
    companion object {
        /** The silence after speech that ends a phrase. */
        const val PAUSE_MS = 500
        private const val WINDOW = 512
        private const val CONTEXT = 64
        private const val SPEECH = 0.5f
        private const val SILENCE = 0.35f
        private const val PAUSE_SAMPLES = SAMPLE_RATE * PAUSE_MS / 1000
    }

    private val env = OrtEnvironment.getEnvironment()
    private val session: OrtSession = OrtSession.SessionOptions().use { options ->
        options.setIntraOpNumThreads(1)
        env.assetSession(context, "vad/silero_vad.onnx", options)
    }
    private val rate = OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(SAMPLE_RATE.toLong())), longArrayOf())
    private val state = FloatArray(2 * 128)
    private val input = FloatArray(CONTEXT + WINDOW)
    private var filled = 0
    private var current = 0L
    private var triggered = false
    private var silenceFrom = 0L
    private var end = -1L
    override var speechStart = -1L; private set
    override var ended = false; private set
    override val speechEnd get() = when {
        ended -> end
        !triggered -> -1L
        silenceFrom > 0 -> silenceFrom - WINDOW
        else -> current
    }

    override fun accept(block: ShortArray, count: Int) {
        for (i in 0 until count) {
            input[CONTEXT + filled++] = block[i] / 32768f
            if (filled == WINDOW) window()
        }
    }

    private fun window() {
        val probability = OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, input.size.toLong())).use { x ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)).use { h ->
                session.run(mapOf("input" to x, "state" to h, "sr" to rate)).use { result ->
                    (result[1] as OnnxTensor).floatBuffer.get(state)
                    (result[0] as OnnxTensor).floatBuffer.get(0)
                }
            }
        }
        input.copyInto(input, 0, WINDOW, WINDOW + CONTEXT)
        filled = 0
        current += WINDOW
        if (ended) return
        if (probability >= SPEECH) {
            silenceFrom = 0
            if (!triggered) { triggered = true; if (speechStart < 0) speechStart = current - WINDOW }
        } else if (probability < SILENCE && triggered) {
            if (silenceFrom == 0L) silenceFrom = current
            if (current - silenceFrom >= PAUSE_SAMPLES) { end = silenceFrom - WINDOW; ended = true }
        }
    }

    override fun reset() {
        state.fill(0f); input.fill(0f); filled = 0; current = 0; triggered = false; silenceFrom = 0; end = -1; speechStart = -1; ended = false
    }

    override fun close() {
        rate.close()
        session.close()
    }
}
