package com.alpha.assistant.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.os.SystemClock
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel

/** A session of the graph at [path] in the assets. The APK stores the graph uncompressed, so ONNX Runtime reads it from the mapped APK with no copy on disk. */
internal fun OrtEnvironment.assetSession(context: Context, path: String, options: OrtSession.SessionOptions): OrtSession =
    context.assets.openFd(path).use { fd ->
        val map: ByteBuffer = FileInputStream(fd.fileDescriptor).channel.use { it.map(FileChannel.MapMode.READ_ONLY, fd.startOffset, fd.declaredLength) }
        createSession(map, options)
    }

/** The two speakers of Silero v5_6_ru that «Голос ассистента» uses ([silero]), with their speaker ids in the model. */
internal enum class SileroSpeaker(val id: Long) { EUGENE(3), XENIA(4) }

/** One sentence for the model: its model text with stress marks, its token ids, and the sentence type id of each token. */
internal class SileroInput(val text: String, val accented: String, val ids: LongArray, val types: LongArray)

/** The measures of one sentence: the time to its first audio piece, the time to make all of it, and the length of its audio. */
internal data class SentenceTiming(val firstSoundMs: Long, val wholeMs: Long, val audioMs: Long)

/**
 * The Silero v5_6_ru voice on the phone with ONNX Runtime (tools/silero/export.py). silero/acoustic.onnx takes the token ids,
 * the speaker id, and the type ids of one whole sentence and gives its mel frames; silero/vocoder.onnx turns mel frames into PCM
 * at 24 kHz. The vocoder runs in chunks with [CONTEXT] frames of context on both sides, so the first piece plays before the
 * sentence is complete. The constructor loads both graphs from the APK and the accentor data; [loadMs] measures it.
 * One thread at a time may call [input] and [synthesize]; [close] must not run during them.
 */
internal class SileroVoice(context: Context) : AutoCloseable {
    companion object {
        const val SAMPLE_RATE = 24_000
        /** The PCM samples of one mel frame (12.5 ms). */
        const val FRAME_SAMPLES = 300
        private const val MELS = 192
        private const val FIRST = 40
        private const val CORE = 200
        /** The receptive field of the vocoder is 27 frames on each side; the iSTFT and the PQMF filter add under 2. */
        private const val CONTEXT = 32
    }

    private val env = OrtEnvironment.getEnvironment()
    private val acoustic: OrtSession
    private val vocoder: OrtSession
    private val accentor: SileroAccentor
    val loadMs: Long

    init {
        val start = SystemClock.elapsedRealtime()
        val options = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(4)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        acoustic = env.assetSession(context, "silero/acoustic.onnx", options)
        vocoder = env.assetSession(context, "silero/vocoder.onnx", options)
        accentor = SileroAccentor(context.assets)
        options.close()
        loadMs = SystemClock.elapsedRealtime() - start
    }

    /** The model input of [sentence], or null when the sentence has no Russian letter that the model can read. */
    fun input(sentence: String): SileroInput? {
        val text = SileroText.prepare(sentence) ?: return null
        val accented = accentor.accent(text)
        val tokens = "|$accented~"
        val ids = LongArray(tokens.length) { SileroText.SYMBOLS.indexOf(tokens[it]).toLong() }
        check(ids.all { it >= 0 }) { "A symbol outside the model" }
        return SileroInput(text, accented, ids, SileroText.typeIds(sentence, tokens))
    }

    /** Makes the audio of [input] with [speaker]: [chunk] gets each PCM piece in order. The timing counts the model work only, not [chunk]. */
    fun synthesize(input: SileroInput, speaker: SileroSpeaker, chunk: (FloatArray) -> Unit): SentenceTiming {
        var work = 0L
        var first = 0L
        var samples = 0
        var start = SystemClock.elapsedRealtimeNanos()
        val shape = longArrayOf(1, input.ids.size.toLong())
        val mel: FloatArray
        val frames: Int
        OnnxTensor.createTensor(env, LongBuffer.wrap(input.ids), shape).use { seq ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(speaker.id)), longArrayOf(1)).use { spk ->
                OnnxTensor.createTensor(env, LongBuffer.wrap(input.types), shape).use { types ->
                    acoustic.run(mapOf("seq" to seq, "spk" to spk, "type_ids" to types)).use { result ->
                        val tensor = result[0] as OnnxTensor
                        frames = tensor.info.shape[2].toInt()
                        mel = FloatArray(MELS * frames).also { tensor.floatBuffer.get(it) }
                    }
                }
            }
        }
        var a = 0
        while (a < frames) {
            val b = minOf(frames, a + if (a == 0) FIRST else CORE)
            val s = maxOf(0, a - CONTEXT)
            val e = minOf(frames, b + CONTEXT)
            val part = FloatArray(MELS * (e - s))
            for (m in 0 until MELS) System.arraycopy(mel, m * frames + s, part, m * (e - s), e - s)
            val pcm = OnnxTensor.createTensor(env, FloatBuffer.wrap(part), longArrayOf(1, MELS.toLong(), (e - s).toLong())).use { x ->
                vocoder.run(mapOf("mel" to x)).use { result ->
                    val out = (result[0] as OnnxTensor).floatBuffer
                    FloatArray((b - a) * FRAME_SAMPLES).also { out.position((a - s) * FRAME_SAMPLES); out.get(it) }
                }
            }
            work += SystemClock.elapsedRealtimeNanos() - start
            if (a == 0) first = work
            samples += pcm.size
            chunk(pcm)
            start = SystemClock.elapsedRealtimeNanos()
            a = b
        }
        fun ms(nanos: Long) = (nanos + 999_999) / 1_000_000
        return SentenceTiming(ms(first), ms(work), samples * 1000L / SAMPLE_RATE)
    }

    override fun close() {
        acoustic.close()
        vocoder.close()
    }
}
