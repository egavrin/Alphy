package com.alpha.assistant.voice

import android.content.Context
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.CopyOnWriteArrayList

private const val TAG = "AlphyVoice"

/** One sample run of «Прослушать»: the model load time of the run and the timing of each sentence. */
internal class SileroRun(val loadMs: Long, val sentences: List<SentenceTiming>)

/**
 * «Силеро (на телефоне)»: the Silero voice reads each reply on the phone, sentence by sentence. It makes the next sentence while
 * the one before plays. The model loads at the first [speak] and stays until [stop]. The log gets numbers only, never the text.
 */
internal class SileroSpeech(private val context: Context, private val settings: VoiceSettings) : SpeechOutput {
    private val lock = Mutex()
    private var voice: SileroVoice? = null
    @Volatile private var closeAfterSpeech = false
    private val player = SileroPlayer()
    /** The timing of each sentence of the last [speak] that had sound. */
    @Volatile var timings: List<SentenceTiming> = emptyList(); private set

    override suspend fun speak(text: String) = withContext(Dispatchers.IO) {
        val sentences = SileroText.sentences(text)
        val done = CopyOnWriteArrayList<SentenceTiming>()
        timings = done
        lock.withLock {
            closeAfterSpeech = false
            try {
                val engine = voice ?: SileroModel.acquire(context).also { voice = it; Log.i(TAG, "silero load_ms=${SileroModel.lastLoadMs}") }
                player.play(engine, sentences, settings.sileroSpeaker) { done += it }
            } finally {
                if (closeAfterSpeech) release()
            }
        }
    }

    /** Ends the playback at once. The model is released now, or when the [speak] that uses it ends. */
    override fun stop() {
        player.stop()
        if (lock.tryLock()) try { release() } finally { lock.unlock() } else closeAfterSpeech = true
    }

    private fun release() {
        if (voice != null) { voice = null; SileroModel.release() }
    }
}

/** «Прослушать»: loads the model for this run, reads [text] with [speaker], and gives the measures. */
internal suspend fun sileroSample(context: Context, text: String, speaker: SileroSpeaker): SileroRun = withContext(Dispatchers.IO) {
    val voice = SileroModel.acquire(context)
    try {
        val loadMs = SileroModel.lastLoadMs
        Log.i(TAG, "silero sample load_ms=$loadMs")
        val done = mutableListOf<SentenceTiming>()
        SileroPlayer().play(voice, SileroText.sentences(text), speaker) { done += it }
        SileroRun(loadMs, done)
    } finally { SileroModel.release() }
}

/** Plays the sentences of one speech through one [AudioTrack] at 24 kHz under the audio attributes of the voice session. */
private class SileroPlayer {
    @Volatile private var track: AudioTrack? = null

    suspend fun play(voice: SileroVoice, sentences: List<String>, speaker: SileroSpeaker, report: (SentenceTiming) -> Unit) {
        val job = currentCoroutineContext()[Job]
        var written = 0L
        try {
            for ((index, sentence) in sentences.withIndex()) {
                // The model is the one shared copy of SileroModel, which permits one thread.
                val timing = synchronized(voice) { val input = voice.input(sentence) ?: return@synchronized null; voice.synthesize(input, speaker) { pcm ->
                    if (job?.isActive == false) throw CancellationException()
                    val out = track ?: open().also { track = it }
                    var at = 0
                    // Writes that do not block: after stop() the track stays paused and full, and the loop waits for the cancellation.
                    while (at < pcm.size) {
                        if (job?.isActive == false) throw CancellationException()
                        val count = out.write(pcm, at, pcm.size - at, AudioTrack.WRITE_NON_BLOCKING)
                        check(count >= 0) { "The audio track refused the sound ($count)" }
                        if (count == 0) Thread.sleep(10)
                        at += count
                    }
                    written += pcm.size
                } } ?: continue
                Log.i(TAG, "silero sentence=${index + 1} first_sound_ms=${timing.firstSoundMs} whole_ms=${timing.wholeMs} audio_ms=${timing.audioMs}")
                report(timing)
            }
            val out = track ?: return
            out.stop()
            // stop() plays the rest of the buffer. The head position shows its end; the deadline covers a sink that does not move it.
            val deadline = SystemClock.elapsedRealtime() + written * 1000 / SileroVoice.SAMPLE_RATE + 1000
            while (out.playbackHeadPosition < written && out.playState != AudioTrack.PLAYSTATE_PAUSED && SystemClock.elapsedRealtime() < deadline) delay(20)
        } finally {
            track?.release()
            track = null
        }
    }

    private fun open(): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(SileroVoice.SAMPLE_RATE).setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        // One second of audio: the next piece is made while the buffer plays.
        val bytes = maxOf(AudioTrack.getMinBufferSize(SileroVoice.SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT),
            SileroVoice.SAMPLE_RATE * 4)
        return AudioTrack.Builder().setAudioAttributes(ASSISTANT_SPEECH).setAudioFormat(format).setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM).build().apply {
                // The first 0.1 s starts the sound; the default threshold would wait for a full buffer.
                setStartThresholdInFrames(SileroVoice.SAMPLE_RATE / 10)
                play()
            }
    }

    /** Ends the sound at once. The play loop ends when its coroutine is canceled. */
    fun stop() {
        track?.run { pause(); flush() }
    }
}
