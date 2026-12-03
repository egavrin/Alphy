package com.alpha.assistant.voice

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * T3 (the voice screen decision of 2026-12-03, D6): the microphone of the chat composer records one phrase and GigaAM on the phone gives its
 * text, with every provider and with no account. The app builds the input; the test gives only the microphone.
 */
class ComposerSpeechTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val file = "voice/explain-atom.wav"
    private val samples = wavSamples(assets.open(file).use { it.readBytes() })
    private val expected = JSONObject(assets.open("gigaam/parity.json").bufferedReader().use { it.readText() })
        .getJSONArray("items").let { a -> List(a.length()) { a.getJSONObject(it) } }.first { it.getString("file") == file }.getString("text")

    @Test fun composerMicrophoneRecognizesOnThePhoneForEachAccount() {
        val lines = JSONArray()
        for (provider in listOf<AiProvider?>(null) + AiProvider.entries) {
            val fixture = ShellFixture("composer-speech")
            val robot = ShellRobot("composer-speech")
            try {
                fixture.install(saveKey = false, microphone = pacedMicrophone(samples))
                if (provider != null) check(fixture.keys.save("alpha-test-${provider.id}", provider).isSuccess)
                fixture.launch().use { scenario ->
                    robot.allowMicrophone(scenario)
                    val model = checkNotNull(fixture.model)
                    robot.waitUntil { !model.loading && robot.composed(scenario, "desktop") }
                    robot.click(robot.text(R.string.composer_voice))
                    robot.waitUntil(30_000) { model.voice.phase == "listening" }
                    // The paced microphone gives 300 ms of silence, the phrase, then silence: the recording ends at «Завершить запись».
                    SystemClock.sleep(300 + samples.size * 1000L / SAMPLE_RATE + 700)
                    robot.click(robot.text(R.string.voice_finish))
                    robot.waitUntil(60_000) { model.snapshot.draft.text.isNotBlank() }
                    lines.put("${provider?.displayName ?: "no account"}: ${model.snapshot.draft.text}")
                    assertEquals(provider?.displayName ?: "no account", expected, model.snapshot.draft.text)
                }
            } finally { fixture.remove() }
        }
        gigaamRecord("composer-speech", JSONObject().put("expected", expected).put("drafts", lines))
    }
}

/**
 * A microphone in real time: 300 ms of silence, [samples], then silence without end, one 100 ms block every 100 ms. Each open
 * starts the recording again.
 */
internal fun pacedMicrophone(samples: ShortArray) = PcmSource {
    object : PcmStream {
        private val lead = SAMPLE_RATE * 3 / 10
        private var position = 0
        @Volatile private var closed = false
        private var next = System.nanoTime()
        override fun read(buffer: ShortArray): Int {
            if (closed) return 0
            next += buffer.size * 1_000_000_000L / SAMPLE_RATE
            val wait = next - System.nanoTime()
            if (wait > 0) Thread.sleep(wait / 1_000_000, (wait % 1_000_000).toInt())
            buffer.fill(0)
            for (i in buffer.indices) {
                val at = position + i - lead
                if (at in samples.indices) buffer[i] = samples[at]
            }
            position += buffer.size
            return if (closed) 0 else buffer.size
        }
        override fun close() { closed = true }
    }
}
