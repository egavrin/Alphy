package com.alpha.assistant.voice

import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.checkedEleven
import com.alpha.assistant.cloud.serviceKey
import com.alpha.assistant.data.SecureKeyStore
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** «Звучание голоса» of the engine on the phone: the Silero voice of the phone, or the ElevenLabs voice of the cloud. */
internal enum class PhoneVoice { SILERO, ELEVENLABS }

/** The ElevenLabs key and the voice id of «Голос ElevenLabs» of one voice mode. */
internal class ElevenChoice(val key: String, val voice: String)

/** The voice of ElevenLabs that the [settings] choose, or null with the Silero voice chosen or with no saved key in [keys]. */
internal fun elevenChoice(settings: VoiceSettings, keys: SecureKeyStore): ElevenChoice? =
    if (settings.phoneVoice != PhoneVoice.ELEVENLABS) null else keys.serviceKey()?.let { ElevenChoice(it, ElevenVoice.teacher(settings.liveVoice.male).id) }

/** A failed ElevenLabs call. [kind] is a status or `network`, never a text. [partial]: a part of the sentence already sounded. */
internal class ElevenFailure(val kind: String, val partial: Boolean = false) : IOException("ElevenLabs: $kind")

/**
 * The ElevenLabs text to speech of the engine on the phone: one streamed call for each sentence with the model [MODEL] (the owner's choice of
 * 2026-12-08, the most expressive one), as PCM of [SileroVoice.SAMPLE_RATE], so the audio device of the Silero voice plays it unchanged. The key
 * goes only to the ElevenLabs host ([checkedEleven]). The text of each sentence leaves the phone: the key panel says so.
 */
internal class ElevenVoice(private val endpoints: Endpoints = Endpoints.PRODUCTION, readSeconds: Long = 10) {
    data class Voice(val id: String, val name: String)

    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(readSeconds, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    /**
     * The sound of [sentence] in the voice of [choice]: [chunk] gets each piece in order, and what it throws passes unchanged. A failed call
     * throws [ElevenFailure]. [language] is the language of a text that is made ahead.
     */
    fun speak(choice: ElevenChoice, sentence: String, language: String? = null, chunk: (ShortArray) -> Unit) {
        val body = JSONObject().put("text", sentence).put("model_id", MODEL).put("language_code", language).toString().toRequestBody("application/json".toMediaType())
        val request = Request.Builder().url(endpoints.checkedEleven() + "/v1/text-to-speech/${choice.voice}/stream?output_format=pcm_$RATE")
            .header(KEY_HEADER, choice.key).post(body).build()
        call(request) { reply ->
            // The stream is signed 16-bit little-endian mono. A read can end inside a sample: its first byte waits for the next read.
            val input = reply.byteStream()
            val bytes = ByteArray(PIECE)
            var kept = 0
            var sent = false
            while (true) {
                val read = try { input.read(bytes, kept, bytes.size - kept) } catch (_: IOException) { throw ElevenFailure("network", sent) }
                if (read < 0) break
                val size = kept + read
                val samples = ShortArray(size / 2) { ((bytes[2 * it].toInt() and 0xff) or (bytes[2 * it + 1].toInt() shl 8)).toShort() }
                kept = size % 2
                if (kept == 1) bytes[0] = bytes[size - 1]
                if (samples.isNotEmpty()) { sent = true; chunk(samples) }
            }
            if (!sent) throw ElevenFailure("empty")
        }
    }

    private fun <T> call(request: Request, read: (okhttp3.ResponseBody) -> T): T {
        val response = try { client.newCall(request).execute() } catch (_: IOException) { throw ElevenFailure("network") }
        return response.use {
            if (!it.isSuccessful) throw ElevenFailure("http_${it.code}")
            read(it.body)
        }
    }

    companion object {
        /**
         * The teacher voices of the default set of ElevenLabs, which every key can use: picked on 2026-12-08 by their labels (warm, for
         * teaching and for stories), not by ear. «Голос ассистента» picks one of them until the person chooses a voice of the list.
         */
        val TEACHER_FEMALE = Voice("hpp4J3VqNfWAUOO0d1Us", "Bella")
        val TEACHER_MALE = Voice("JBFqnCBsd6RMkjVDRZzb", "George")
        fun teacher(male: Boolean) = if (male) TEACHER_MALE else TEACHER_FEMALE
        const val MODEL = "eleven_v4"
        const val RATE = SileroVoice.SAMPLE_RATE
        const val KEY_HEADER = "xi-api-key"
        /** 100 ms of sound for each piece. */
        private const val PIECE = RATE / 10 * 2
    }
}

/** «Прослушать» of «Голос ElevenLabs»: plays [text] in the voice of [choice]. A failed call throws [ElevenFailure]. */
internal suspend fun elevenSample(service: ElevenVoice, choice: ElevenChoice, text: String) = withContext(Dispatchers.IO) {
    val rate = ElevenVoice.RATE
    val format = AudioFormat.Builder().setSampleRate(rate).setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build()
    val track = AudioTrack.Builder().setAudioAttributes(ASSISTANT_SPEECH).setAudioFormat(format).setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(maxOf(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT), rate * 2)).build()
    try {
        track.play()
        var written = 0L
        service.speak(choice, text) { pcm -> ensureActive(); track.write(pcm, 0, pcm.size); written += pcm.size }
        track.stop()
        // stop() plays the rest of the buffer: the head position shows its end, and the deadline covers a sink that does not move it.
        val deadline = SystemClock.elapsedRealtime() + written * 1000 / rate + 1000
        while (track.playbackHeadPosition < written && SystemClock.elapsedRealtime() < deadline) delay(20)
    } finally { track.release() }
}

/**
 * Says [sentence] with ElevenLabs. True when the voice said it, or a part of it (the rest is not said again). False when no sound came: the
 * Silero voice of the phone says the sentence, so a lost network or a refused key never makes a silent answer.
 */
internal fun speakEleven(service: ElevenVoice, choice: ElevenChoice, sentence: String, chunk: (ShortArray) -> Unit): Boolean = try {
    service.speak(choice, sentence, chunk = chunk)
    true
} catch (failure: ElevenFailure) {
    android.util.Log.w(VOICE_LOG, "elevenlabs failed: ${failure.kind} partial=${failure.partial}")
    failure.partial
}
