package com.alpha.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer

/** Turns the 16 kHz samples of one whole phrase into text. One thread at a time may call it; [close] must not run during [recognize]. */
internal interface PhraseRecognizer : AutoCloseable {
    fun recognize(samples: ShortArray): String
}

/**
 * The GigaAM v4 recognizer (MIT) on the phone with ONNX Runtime: the sherpa-onnx build of its RNN-T model with punctuation, in
 * assets gigaam/ (encoder.int8.onnx, decoder.onnx, joiner.onnx, tokens.txt), and the feature graph features.onnx of
 * tools/gigaam/features.py. Kotlin cuts the frames, runs the greedy RNN-T loop of sherpa-onnx, and joins the tokens.
 * The constructor loads the graphs from the APK; [loadMs] measures it.
 */
internal class GigaamRecognizer(context: Context) : PhraseRecognizer {
    private companion object {
        const val SHIFT = 160
        const val FRAME = 400
        const val BINS = 64
        const val ENCODED = 768
        const val HIDDEN = 320
        /** The blank token: the last of the 1025 classes. */
        const val BLANK = 1024
        /** The limit of tokens in one encoder frame, as in sherpa-onnx. */
        const val MAX_SYMBOLS = 10
    }

    private val env = OrtEnvironment.getEnvironment()
    private val feature: OrtSession
    private val encoder: OrtSession
    private val decoder: OrtSession
    private val joiner: OrtSession
    private val tokens: Array<String>
    val loadMs: Long

    init {
        val start = SystemClock.elapsedRealtime()
        OrtSession.SessionOptions().use { options ->
            options.setIntraOpNumThreads(4)
            options.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            feature = env.assetSession(context, "gigaam/features.onnx", options)
            encoder = env.assetSession(context, "gigaam/encoder.int8.onnx", options)
        }
        OrtSession.SessionOptions().use { options ->
            // One token step is small: more threads only add their start cost.
            options.setIntraOpNumThreads(1)
            decoder = env.assetSession(context, "gigaam/decoder.onnx", options)
            joiner = env.assetSession(context, "gigaam/joiner.onnx", options)
        }
        val lines = context.assets.open("gigaam/tokens.txt").bufferedReader().readLines().map { it.split(' ') }
        tokens = Array(lines.size) { "" }.also { table -> for ((piece, id) in lines) table[id.toInt()] = piece }
        loadMs = SystemClock.elapsedRealtime() - start
    }

    /**
     * The log-mel features of [samples], [1, 64, T] in one array. The frames are 400 samples every 160, centered as Kaldi does for
     * snip_edges=false, with the audio mirrored at both edges.
     */
    fun features(samples: ShortArray): FloatArray {
        val n = samples.size
        val count = (n + SHIFT / 2) / SHIFT
        if (count == 0) return FloatArray(0)
        val frames = FloatArray(count * FRAME)
        for (t in 0 until count) for (j in 0 until FRAME) {
            var s = t * SHIFT + SHIFT / 2 - FRAME / 2 + j
            while (s < 0 || s >= n) s = if (s < 0) -s - 1 else 2 * n - 1 - s
            frames[t * FRAME + j] = samples[s] / 32768f
        }
        return OnnxTensor.createTensor(env, FloatBuffer.wrap(frames), longArrayOf(count.toLong(), FRAME.toLong())).use { x ->
            feature.run(mapOf("frames" to x)).use { result -> FloatArray(BINS * count).also { (result[0] as OnnxTensor).floatBuffer.get(it) } }
        }
    }

    override fun recognize(samples: ShortArray): String {
        val features = features(samples)
        val count = features.size / BINS
        if (count == 0) return ""
        // [1, 768, T'] from the encoder, then one row of 768 for each encoder frame.
        val rows = OnnxTensor.createTensor(env, FloatBuffer.wrap(features), longArrayOf(1, BINS.toLong(), count.toLong())).use { x ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(count.toLong())), longArrayOf(1)).use { length ->
                encoder.run(mapOf("audio_signal" to x, "length" to length)).use { result ->
                    val tensor = result[0] as OnnxTensor
                    val frames = tensor.info.shape[2].toInt()
                    val all = FloatArray(ENCODED * frames).also { tensor.floatBuffer.get(it) }
                    Array(frames) { t -> FloatArray(ENCODED) { d -> all[d * frames + t] } }
                }
            }
        }
        val out = StringBuilder()
        var step = decode(BLANK, FloatArray(HIDDEN), FloatArray(HIDDEN))
        for (row in rows) {
            for (symbol in 0 until MAX_SYMBOLS) {
                val token = join(row, step.output)
                if (token == BLANK) break
                out.append(tokens[token])
                step = decode(token, step.h, step.c)
            }
        }
        // sherpa-onnx: the pieces joined, the word mark as a space, one space at the start removed.
        return out.toString().replace('▁', ' ').removePrefix(" ")
    }

    private class Step(val output: FloatArray, val h: FloatArray, val c: FloatArray)

    private fun decode(token: Int, h: FloatArray, c: FloatArray): Step {
        val state = longArrayOf(1, 1, HIDDEN.toLong())
        OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(token)), longArrayOf(1, 1)).use { x ->
            OnnxTensor.createTensor(env, IntBuffer.wrap(intArrayOf(1)), longArrayOf(1)).use { length ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(h), state).use { hIn ->
                    OnnxTensor.createTensor(env, FloatBuffer.wrap(c), state).use { cIn ->
                        decoder.run(mapOf("x" to x, "unused_x_len.1" to length, "h.1" to hIn, "c.1" to cIn)).use { result ->
                            fun floats(i: Int) = FloatArray(HIDDEN).also { (result[i] as OnnxTensor).floatBuffer.get(it) }
                            return Step(floats(0), floats(2), floats(3))
                        }
                    }
                }
            }
        }
    }

    private fun join(row: FloatArray, output: FloatArray): Int =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(row), longArrayOf(1, ENCODED.toLong(), 1)).use { enc ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(output), longArrayOf(1, HIDDEN.toLong(), 1)).use { dec ->
                joiner.run(mapOf("enc" to enc, "dec" to dec)).use { result ->
                    val logits = (result[0] as OnnxTensor).floatBuffer
                    var best = 0
                    for (i in 1 until logits.remaining()) if (logits.get(i) > logits.get(best)) best = i
                    best
                }
            }
        }

    override fun close() {
        feature.close(); encoder.close(); decoder.close(); joiner.close()
    }
}
