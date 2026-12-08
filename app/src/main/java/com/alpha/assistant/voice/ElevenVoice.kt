package com.alpha.assistant.voice

import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.checkedEleven
import java.io.IOException
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/** «Голос на телефоне» of the engine on the phone: the Silero voice of the phone, or the ElevenLabs voice of the cloud. */
internal enum class PhoneVoice { SILERO, ELEVENLABS }

/** The ElevenLabs key and the voice id of «Голос ElevenLabs» of one voice mode. */
internal class ElevenChoice(val key: String, val voice: String)

/** A failed ElevenLabs call. [kind] is a status or `network`, never a text. [partial]: a part of the sentence already sounded. */
internal class ElevenFailure(val kind: String, val partial: Boolean = false) : IOException("ElevenLabs: $kind")

/**
 * The ElevenLabs text to speech of the engine on the phone: one streamed call for each sentence with the model [MODEL] (the owner's choice of
 * 2026-12-08, the most expressive one), as PCM of [SileroVoice.SAMPLE_RATE], so the audio device of the Silero voice plays it unchanged. The key
 * goes only to the ElevenLabs host ([checkedEleven]). The text of each sentence leaves the phone: the key panel says so.
 */
internal class ElevenVoice(private val endpoints: Endpoints = Endpoints.PRODUCTION) {
    data class Voice(val id: String, val name: String)

    private val client = OkHttpClient.Builder().connectTimeout(5, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    /** The voices of the account of [key], at most [PAGE]. */
    fun voices(key: String): List<Voice> {
        val request = Request.Builder().url(endpoints.checkedEleven() + "/v2/voices?page_size=$PAGE").header(KEY_HEADER, key).build()
        return call(request) { body ->
            val list = runCatching { JSONObject(body.string()).getJSONArray("voices") }.getOrNull() ?: throw ElevenFailure("json")
            (0 until list.length()).mapNotNull { index ->
                list.optJSONObject(index)?.let { voice -> Voice(voice.optString("voice_id"), voice.optString("name")) }?.takeIf { it.id.isNotEmpty() }
            }
        }
    }

    /**
     * The sound of [sentence] in the voice of [choice]: [chunk] gets each piece in order, and what it throws passes unchanged. A failed call
     * throws [ElevenFailure].
     */
    fun speak(choice: ElevenChoice, sentence: String, chunk: (ShortArray) -> Unit) {
        val body = JSONObject().put("text", sentence).put("model_id", MODEL).toString().toRequestBody("application/json".toMediaType())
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
        const val MODEL = "eleven_v4"
        const val RATE = SileroVoice.SAMPLE_RATE
        const val KEY_HEADER = "xi-api-key"
        private const val PAGE = 100
        /** 100 ms of sound for each piece. */
        private const val PIECE = RATE / 10 * 2
    }
}

/**
 * Says [sentence] with ElevenLabs. True when the voice said it, or a part of it (the rest is not said again). False when no sound came: the
 * Silero voice of the phone says the sentence, so a lost network or a refused key never makes a silent answer.
 */
internal fun speakEleven(service: ElevenVoice, choice: ElevenChoice, sentence: String, chunk: (ShortArray) -> Unit): Boolean = try {
    service.speak(choice, sentence, chunk)
    true
} catch (failure: ElevenFailure) {
    android.util.Log.w(VOICE_LOG, "elevenlabs failed: ${failure.kind} partial=${failure.partial}")
    failure.partial
}
