package com.alpha.assistant.voice

import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.KeyCheck
import com.alpha.assistant.cloud.checkElevenKey
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The ElevenLabs voice of «Голос на телефоне» against a local server: the request, the PCM of the reply, the voices, the key check, the failures. */
class ElevenVoiceTest {
    private val requests = ArrayList<RecordedRequest>()
    @Volatile private var reply: (RecordedRequest) -> MockResponse = { MockResponse.Builder().code(500).build() }
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { synchronized(requests) { requests += request }; return reply(request) }
        }
        start()
    }
    private val endpoints = Endpoints { "http://127.0.0.1:${server.port}" }
    private val voice = ElevenVoice(endpoints)
    private val choice = ElevenChoice("test-key", "voice1")

    @After fun close() = server.close()

    /** Signed 16-bit little-endian samples as bytes. */
    private fun pcm(samples: ShortArray) = Buffer().apply { samples.forEach { writeShortLe(it.toInt()) } }

    @Test fun aSentenceGoesToTheV4ModelAndItsPcmComesBackInOrder() {
        // More than one piece, with an odd count of samples and both signs, so a sample split between two reads is joined again.
        val samples = ShortArray(7_001) { (it * 37 - 20_000).toShort() }
        reply = { MockResponse.Builder().body(pcm(samples)).build() }
        val heard = ArrayList<Short>()
        voice.speak(choice, "Привет, это проверка.") { heard += it.toList() }
        assertArrayEquals(samples, heard.toShortArray())
        val request = requests.single()
        assertEquals("/v1/text-to-speech/voice1/stream", request.url.encodedPath)
        assertEquals("pcm_24000", request.url.queryParameter("output_format"))
        assertEquals("test-key", request.headers["xi-api-key"])
        val body = JSONObject(checkNotNull(request.body).utf8())
        assertEquals("eleven_v4", body.getString("model_id"))
        assertEquals("Привет, это проверка.", body.getString("text"))
    }

    @Test fun aRefusedKeyOrAnEmptyReplyFallsBackAndTheStopOfTheEnginePasses() {
        reply = { MockResponse.Builder().code(401).body("""{"detail":{"status":"invalid_api_key"}}""").build() }
        assertFalse(speakEleven(voice, choice, "Раз.") { error("no sound of a refused key") })
        reply = { MockResponse.Builder().body("").build() }
        assertFalse(speakEleven(voice, choice, "Два.") { error("no sound of an empty reply") })
        reply = { MockResponse.Builder().body(pcm(ShortArray(100) { 5 })).build() }
        assertTrue(speakEleven(voice, choice, "Три.") { })
        class Stop : RuntimeException()
        assertTrue(runCatching { speakEleven(voice, choice, "Четыре.") { throw Stop() } }.exceptionOrNull() is Stop)
    }

    @Test fun theVoicesOfTheAccountAreReadAndTheKeyIsChecked() {
        reply = { request ->
            if (request.headers["xi-api-key"] != "test-key") MockResponse.Builder().code(401).build()
            else MockResponse.Builder().body("""{"voices":[{"voice_id":"a1","name":"Анна"},{"name":"no id"},{"voice_id":"b2","name":"Борис"}],"has_more":false}""").build()
        }
        assertEquals(listOf(ElevenVoice.Voice("a1", "Анна"), ElevenVoice.Voice("b2", "Борис")), voice.voices("test-key"))
        assertEquals("/v2/voices", requests.last().url.encodedPath)
        assertEquals(KeyCheck.ACCEPTED, runBlocking { checkElevenKey("test-key", endpoints) })
        assertEquals(KeyCheck.REJECTED, runBlocking { checkElevenKey("other", endpoints) })
        assertEquals("ElevenLabs: http_401", runCatching { voice.voices("other") }.exceptionOrNull()?.message)
    }
}
