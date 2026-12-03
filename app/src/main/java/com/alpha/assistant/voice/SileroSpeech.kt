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
                    // Writes that do not block, so a cancellation ends the loop at once.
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
}
