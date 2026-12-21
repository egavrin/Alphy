package com.alpha.assistant.voice

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The name «Альфи» while the app is on the screen and the voice mode is closed (E16): the microphone of the app (no communication mode) goes
 * to the phrase end and the recognizer of [parts], and a stretch with the name gives the words after it to [heard] on the main thread, once.
 * The caller starts it only in the foreground with the microphone permission, and stops it before any other use of the microphone.
 * Nothing leaves the phone. No listening runs with the app closed or the screen off.
 */
internal class AppKeyWord(private val parts: () -> PhoneParts, private val microphone: () -> PcmSource, private val heard: (String) -> Unit) {
    /** It listens now: the screen shows the mark. */
    var listening by mutableStateOf(false); private set
    /** The last start failed, such as a model that did not load: the screen starts no new one until it leaves. */
    var failed by mutableStateOf(false); private set
    private var job: Job? = null
    @Volatile private var stream: PcmStream? = null

    fun start(scope: CoroutineScope) {
        if (job?.isActive == true) return
        job = scope.launch(Dispatchers.IO) {
            val mine = coroutineContext[Job]
            val models = parts()
            try {
                models.open()
                val phraseEnd = models.phraseEnd()
                var input: PcmStream? = null
                try {
                    val capture = microphone().open()
                    input = capture
                    withContext(Dispatchers.Main) {
                        if (job === mine) {
                            stream = capture
                            listening = true
                        }
                    }
                    val stretches = Stretches(phraseEnd)
                    val block = ShortArray(LIVE_BLOCK)
                    while (isActive) {
                        val count = capture.read(block)
                        if (count <= 0) break
                        val stretch = stretches.accept(block.copyOf(count)) ?: continue
                        val after = SpokenWords.afterName(models.recognize(stretch)) ?: continue
                        Log.i(VOICE_LOG, "app name heard words=${SpokenWords.words(after).size}")
                        withContext(Dispatchers.Main) { if (isActive) heard(after) }
                        break
                    }
                } finally { input?.close(); phraseEnd.close() }
            } catch (error: Exception) {
                if (error !is CancellationException) {
                    Log.w(VOICE_LOG, "app listening failed: ${error.javaClass.simpleName}")
                    withContext(Dispatchers.Main + NonCancellable) { if (job === mine) failed = true }
                }
            } finally {
                models.close()
                withContext(Dispatchers.Main + NonCancellable) {
                    if (job === mine) { job = null; stream = null; listening = false }
                }
            }
        }
    }

    /** Stops the listening and frees the microphone at once. The models go when the read ends. */
    fun stop() {
        job?.cancel(); job = null
        stream?.close()
        stream = null
        listening = false
    }

    /** The screen left: the next screen may try again after a failure. */
    fun forget() { stop(); failed = false }
}
