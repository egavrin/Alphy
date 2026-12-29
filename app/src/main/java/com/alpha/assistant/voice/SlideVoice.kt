package com.alpha.assistant.voice

import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.store.StoreCalls
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/**
 * The narration of the slides of a lesson: the voice of the phone says one text at a time, with no microphone and no dialogue. The main thread
 * calls it. [say] stops the text before and loads the voice when it is not loaded, and [leave] gives the voice back.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class SlideVoice(private val parts: () -> PhoneParts, private val sound: () -> SpeechSound, private val speaker: () -> SileroSpeaker) {
    /** The choice of the learner until the app ends. */
    var muted by mutableStateOf(false); private set
    // One worker at a time, as the model permits one thread. The scope outlives the screen, so that [leave] always releases the model.
    private val scope = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    private var voice: PhoneParts? = null
    private var job: Job? = null
    @Volatile private var playing: SpeechSound? = null
    /** From [say] to the end of its sound. */
    var speaking by mutableStateOf(false); private set
    /** The last text of [say] has letters and none of them is Russian, so the voice of the phone cannot read it. */
    var unreadable by mutableStateOf(false); private set

    fun mute(on: Boolean) { muted = on; if (on) stop() }

    /** Says [text], or plays the sound that was made of it before, when [made] has one. */
    fun say(text: String, made: () -> ShortArray? = { null }) {
        stop()
        if (muted) return
        val out = sound()
        playing = out
        speaking = true
        job = scope.launch {
            try {
                made()?.let { samples ->
                    for (at in samples.indices step PIECE) { ensureActive(); out.play(samples.copyOfRange(at, minOf(at + PIECE, samples.size))) }
                    out.finish()
                    return@launch
                }
                if (text.any(Char::isLetter) && StoreCalls.scriptLanguage(text) != "ru") {
                    Log.w(VOICE_LOG, "slide voice cannot read the text")
                    if (playing === out) unreadable = true
                    return@launch
                }
                val model = voice ?: parts().also { it.open(); voice = it }
                for (sentence in SileroText.sentences(text, words = false)) {
                    ensureActive()
                    model.speak(sentence, speaker()) { ensureActive(); out.play(it) }
                }
                out.finish()
            } catch (stopped: CancellationException) {
                throw stopped
            } catch (error: Exception) {
                // The slide stays usable with no voice.
                Log.w(VOICE_LOG, "slide voice failed: ${error.javaClass.simpleName}")
            } finally {
                out.close()
                // A later text has its own sound.
                if (playing === out) speaking = false
            }
        }
    }

    fun stop() {
        job?.cancel(); job = null
        playing?.stop(); playing = null
        speaking = false
        unreadable = false
    }

    fun leave() {
        stop()
        scope.launch { voice?.close(); voice = null }
    }

    private companion object {
        /** 100 ms of a made sound, so that a stop comes at once. */
        const val PIECE = SileroVoice.SAMPLE_RATE / 10
    }
}
