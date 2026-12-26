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
import kotlinx.coroutines.withContext

private const val TAG = "AlphyVoice"

/** One sample run of «Прослушать»: the model load time of the run and the timing of each sentence. */
internal class SileroRun(val loadMs: Long, val sentences: List<SentenceTiming>)

/** «Прослушать» of «Голос ассистента»: loads the model for this run, reads [text] with [speaker], and gives the measures. */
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

/** Plays the sentences of one speech through one [SpeechTrack] at 24 kHz under the audio attributes of the voice session. */
private class SileroPlayer {
    suspend fun play(voice: SileroVoice, sentences: List<String>, speaker: SileroSpeaker, report: (SentenceTiming) -> Unit) {
        val job = currentCoroutineContext()[Job]
        val track = SpeechTrack(SileroVoice.SAMPLE_RATE) { job?.isActive != false }
        try {
            for ((index, sentence) in sentences.withIndex()) {
                // The model is the one shared copy of SileroModel, which permits one thread.
                val timing = synchronized(voice) { voice.input(sentence)?.let { input -> voice.synthesize(input, speaker) { track.play(pcm16(it)) } } } ?: continue
                Log.i(TAG, "silero sentence=${index + 1} first_sound_ms=${timing.firstSoundMs} whole_ms=${timing.wholeMs} audio_ms=${timing.audioMs}")
                report(timing)
            }
            track.finish()
        } finally { track.close() }
    }
}

internal fun pcm16(pcm: FloatArray) = ShortArray(pcm.size) { (pcm[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }

/** A speaker with no microphone for one speech. [play], [finish], and [close] run on the worker of the voice, and [stop] on any thread. */
internal interface SpeechSound {
    /** Plays [samples] after those before. It waits while the buffer is full and throws [CancellationException] after [stop]. */
    fun play(samples: ShortArray)
    /** Waits until the speaker played everything, or until [stop]. */
    suspend fun finish()
    /** Silences the speaker at once. */
    fun stop()
    fun close()
}

/** [SpeechSound] on one [AudioTrack] at [rate]. The speech also ends when [active] is false. */
internal class SpeechTrack(private val rate: Int, private val active: () -> Boolean = { true }) : SpeechSound {
    @Volatile private var track: AudioTrack? = null
    @Volatile private var stopped = false
    private var written = 0L

    override fun play(samples: ShortArray) {
        var at = 0
        // Writes that do not block, so a stop ends the loop at once.
        while (at < samples.size) {
            if (stopped || !active()) throw CancellationException()
            val out = track ?: open().also { track = it }
            val count = out.write(samples, at, samples.size - at, AudioTrack.WRITE_NON_BLOCKING)
            check(count >= 0) { "The audio track refused the sound ($count)" }
            if (count == 0) Thread.sleep(10)
            at += count
            written += count
        }
    }

    override suspend fun finish() {
        val out = track ?: return
        out.stop()
        // stop() plays the rest, at most one buffer. The head position shows its end; the deadline covers a sink that does not move it.
        val deadline = SystemClock.elapsedRealtime() + minOf(written, out.bufferSizeInFrames.toLong()) * 1000 / rate + 500
        while (!stopped && out.playbackHeadPosition < written && out.playState != AudioTrack.PLAYSTATE_PAUSED && SystemClock.elapsedRealtime() < deadline) delay(20)
    }

    // The worker can release the track at the same time, and then it is silent already.
    override fun stop() { stopped = true; runCatching { track?.run { pause(); flush() } } }

    override fun close() { stopped = true; track?.release(); track = null }

    private fun open(): AudioTrack {
        val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
        // One second of audio: the next piece is made while the buffer plays.
        val bytes = maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate * 2)
        return AudioTrack.Builder().setAudioAttributes(ASSISTANT_SPEECH).setAudioFormat(format).setBufferSizeInBytes(bytes)
            .setTransferMode(AudioTrack.MODE_STREAM).build().apply {
                // The first 0.1 s starts the sound; the default threshold would wait for a full buffer.
                setStartThresholdInFrames(rate / 10)
                play()
            }
    }
}
