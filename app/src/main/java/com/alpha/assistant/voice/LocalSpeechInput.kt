package com.alpha.assistant.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val TAG = "AlphyVoice"

/**
 * The measures of one utterance, in ms: from the end of speech to the text, the pause wait inside it, the decode, the length of
 * the audio, and the load of the models (VAD and recognizer) of this input.
 */
internal data class LocalRun(val endToTextMs: Long, val pauseMs: Long, val decodeMs: Long, val audioMs: Long, val loadMs: Long)

/**
 * GigaAM on the phone, the one speech input of the composer microphone: the phone records with [source], [SileroPhraseEnd] ends a continuous utterance after its pause, and
 * [GigaamRecognizer] turns it into text. The recognizer is the one shared copy of [GigaamModel]. Nothing leaves the phone. The phrase end loads before the first recording; the recognizer
 * loads during it. Both stay until [cancel], which the voice session calls when it stops. The log gets numbers only.
 */
internal class LocalSpeechInput(private val context: Context, source: PcmSource) : SpeechInput {
    private val pcm = PcmCapture(source)
    private val lock = Mutex()
    private var phrase: SileroPhraseEnd? = null
    private var recognizer: GigaamRecognizer? = null
    private var loadMs = 0L
    @Volatile private var closed = false
    /** The measures of the last utterance with text. */
    @Volatile var lastRun: LocalRun? = null; private set

    override suspend fun capture(oneShot: Boolean, onLevel: (Float) -> Unit, onRecognizing: () -> Unit): String? = withContext(Dispatchers.IO) {
        lock.withLock {
            try {
                if (closed) return@withContext null
                val vad = phrase ?: load { SileroPhraseEnd(context) }.also { phrase = it }
                coroutineScope {
                    val model = async { recognizer ?: GigaamModel.acquire(context).also { recognizer = it; synchronized(this@LocalSpeechInput) { loadMs += GigaamModel.lastLoadMs } } }
                    val samples = pcm.record(oneShot, onLevel, vad)
                    val engine = model.await()
                    if (samples == null || closed) return@coroutineScope null
                    onRecognizing()
                    val start = SystemClock.elapsedRealtime()
                    val text = synchronized(engine) { engine.recognize(samples) }
                    val done = SystemClock.elapsedRealtime()
                    val run = LocalRun(done - pcm.speechEndAt, pcm.endedAt - pcm.speechEndAt, done - start, samples.size * 1000L / SAMPLE_RATE, loadMs)
                    Log.i(TAG, "gigaam end_to_text_ms=${run.endToTextMs} pause_ms=${run.pauseMs} decode_ms=${run.decodeMs} " +
                        "audio_ms=${run.audioMs} load_ms=${run.loadMs}")
                    lastRun = run
                    text.trim().ifEmpty { null }
                }
            } finally {
                if (closed) release()
            }
        }
    }

    private inline fun <T> load(make: () -> T): T {
        val start = SystemClock.elapsedRealtime()
        return make().also { synchronized(this) { loadMs += SystemClock.elapsedRealtime() - start } }
    }

    override fun finish() = pcm.finish()

    /** Ends the recording and releases the models now, or when the running capture ends. */
    override fun cancel() {
        closed = true
        pcm.cancel()
        if (lock.tryLock()) try { release() } finally { lock.unlock() }
    }

    private fun release() {
        phrase?.close(); phrase = null
        if (recognizer != null) { recognizer = null; GigaamModel.release() }
    }
}
