package com.alpha.assistant.voice

import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T4 and T5, «Распознавание речи» in «Голос» and in the voice session. Failure cases: the GigaAM choice missing without an
 * account or not stored; a stored setting of another kind that the choice changes; a sample that shows no text or a number of 0;
 * a microphone note that names a provider for speech that the phone recognizes; a session that sends the audio to a provider,
 * needs an account, or does not end the utterance after the pause.
 */
class LocalSpeechSettingsTest {
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private val numberLine = Regex("""^(От конца речи до текста|Ожидание паузы|Распознавание|Длина записи|Загрузка модели): (\d+) мс$""")

    private fun samples(path: String) = wavSamples(assets.open(path).use { it.readBytes() })
    private fun expected(path: String): String = JSONObject(assets.open("gigaam/parity.json").bufferedReader().use { it.readText() })
        .getJSONArray("items").let { a -> List(a.length()) { a.getJSONObject(it) } }.first { it.getString("file") == path }.getString("text")

    private fun ShellRobot.openVoiceSettings(fixture: ShellFixture, scenario: androidx.test.core.app.ActivityScenario<*>) {
        val model = checkNotNull(fixture.model)
        waitUntil { !model.loading }
        openDrawer(scenario)
        click(text(R.string.settings))
        awaitDrawerClosed(scenario)
        click(text(R.string.settings_voice))
        waitFor(text(R.string.voice_source))
    }

    private fun checked(robot: ShellRobot, label: String) = generateSequence(robot.waitFor(label)) { it.parent }.first { it.isCheckable }
        .checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE

    /** No account: choose «GigaAM (на телефоне)», read the note, record one phrase, and read the text and the measures. */
    @Test fun choiceAndSample() {
        val fixture = ShellFixture("gigaam-sample")
        val robot = ShellRobot("gigaam-sample")
        val voice = VoiceSettings(fixture.context, fixture.voiceStore).apply { source = SpeechSource.SILERO; listener = Listener.TEEN }
        val file = "voice/explain-atom.wav"
        try {
            fixture.install(saveKey = false, voice = { app, scope, transcript ->
                VoiceSession(app, scope, transcript, voice, microphone = pacedMicrophone(samples(file))) { null }
            })
            fixture.launch().use { scenario ->
                robot.allowMicrophone(scenario)
                robot.openVoiceSettings(fixture, scenario)
                val default = robot.text(R.string.voice_recognition_default)
                val gigaam = robot.text(R.string.voice_recognition_gigaam)
                // The engine choice of the voice mode is above, so each choice is brought on the screen before its check.
                robot.reveal(default)
                robot.waitUntil { checked(robot, default) }
                robot.reveal(gigaam)
                robot.click(gigaam)
                robot.waitUntil { voice.recognition == Recognition.GIGAAM }
                robot.reveal(gigaam, forward = null)
                robot.waitUntil { checked(robot, gigaam) }
                robot.reveal(robot.text(R.string.voice_note_local), forward = null)
                val record = robot.text(R.string.voice_local_record)
                robot.reveal(record)
                robot.click(record)
                var lines = emptyList<String>()
                val text = robot.text(R.string.voice_local_text, expected(file))
                robot.waitUntil(120_000) {
                    robot.find(record)?.performAction(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    lines = robot.texts().filter { numberLine.matches(it) || it == text }
                    lines.count { numberLine.matches(it) } == 5
                }
                gigaamRecord("t4", JSONObject().put("lines", JSONArray(lines)))
                assertTrue(lines.toString(), text in lines)
                assertTrue(lines.toString(), lines.mapNotNull { numberLine.matchEntire(it)?.groupValues?.get(2)?.toLong() }.all { it > 0 })
                assertEquals(SpeechSource.SILERO, voice.source)
                assertEquals(Listener.TEEN, voice.listener)
            }
            val stored = VoiceSettings(fixture.context, fixture.voiceStore)
            assertEquals(Recognition.GIGAAM, stored.recognition)
            assertEquals(SpeechSource.SILERO, stored.source)
            assertEquals(Listener.TEEN, stored.listener)
        } finally { fixture.remove() }
    }

    /** The choice decides the input: the present way by default, GigaAM for each provider and with no account. */
    @Test fun choiceSelectsTheInput() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val settings = VoiceSettings(context, "gigaam-choice-${System.nanoTime()}")
        val openai = AiAccount(AiProvider.OPENAI, "alpha-test-only")
        val anthropic = AiAccount(AiProvider.ANTHROPIC, "alpha-test-only")
        assertEquals(Recognition.DEFAULT, settings.recognition)
        assertNull(voiceInputFor(settings, context, { null }, Endpoints.PRODUCTION))
        assertTrue(voiceInputFor(settings, context, { openai }, Endpoints.PRODUCTION) is CloudSpeechInput)
        assertTrue(voiceInputFor(settings, context, { anthropic }, Endpoints.PRODUCTION) is PhoneSpeechInput)
        settings.recognition = Recognition.GIGAAM
        for (account in listOf(null, openai, anthropic)) assertTrue(voiceInputFor(settings, context, { account }, Endpoints.PRODUCTION) is LocalSpeechInput)
    }

    /** T5: the continuous session ends one utterance by the phrase end and puts the text of the real model into the draft. */
    @Test fun sessionRecognizesOnThePhone() {
        val fixture = ShellFixture("gigaam-session")
        val robot = ShellRobot("gigaam-session")
        val file = "voice/explain-heart.wav"
        lateinit var input: LocalSpeechInput
        try {
            fixture.install(saveKey = false, voice = { app, scope, transcript ->
                val voice = VoiceSettings(app, fixture.voiceStore).apply { recognition = Recognition.GIGAAM }
                VoiceSession(app, scope, transcript, voice) {
                    (voiceInputFor(voice, app, { null }, Endpoints { error("no request") }, pacedMicrophone(samples(file))) as LocalSpeechInput).also { input = it }
                }
            })
            fixture.launch().use { scenario ->
                robot.allowMicrophone(scenario)
                val model = checkNotNull(fixture.model)
                robot.waitUntil { !model.loading && robot.composed(scenario, "desktop") }
                scenario.onActivity { model.startVoice(oneShot = false) }
                robot.waitUntil(60_000) { model.voice.phase == "review" }
                val run = checkNotNull(input.lastRun)
                gigaamRecord("t5", JSONObject().put("draft", model.snapshot.draft.text).put("end_to_text_ms", run.endToTextMs)
                    .put("pause_ms", run.pauseMs).put("decode_ms", run.decodeMs).put("audio_ms", run.audioMs).put("load_ms", run.loadMs))
                assertEquals(expected(file), model.snapshot.draft.text)
                assertTrue(run.toString(), run.pauseMs >= SileroPhraseEnd.PAUSE_MS && run.decodeMs > 0 && run.loadMs > 0)
                scenario.onActivity { model.voice.stop() }
            }
        } finally { fixture.remove() }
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
