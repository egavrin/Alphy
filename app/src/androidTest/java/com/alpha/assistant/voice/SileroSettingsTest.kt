package com.alpha.assistant.voice

import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.voiceAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.ui.FixtureProvider
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import kotlinx.coroutines.awaitCancellation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * T4, the Silero source in «Голос» and in the voice session. Failure cases: «Силеро (на телефоне)» missing without an account
 * or for a provider; the choice or the speaker not stored; a sample that plays no sentence or shows no numbers; a stored
 * «Облако» that the new source changes; a continuous session that reads a reply with the phone voice or not at all.
 */
class SileroSettingsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val sentenceLine = Regex("""^Предложение (\d+): первый звук (\d+) мс, всё предложение (\d+) мс, длина звука (\d+) мс$""")
    private val loadLine = Regex("""^Загрузка модели: (\d+) мс$""")

    /** Opens «Настройки» → «Голос». */
    private fun ShellRobot.openVoiceSettings(fixture: ShellFixture, scenario: androidx.test.core.app.ActivityScenario<*>) {
        val model = checkNotNull(fixture.model)
        waitUntil { !model.loading }
        openDrawer(scenario)
        click(text(R.string.settings))
        awaitDrawerClosed(scenario)
        click(text(R.string.settings_voice))
        waitFor(text(R.string.voice_source))
    }

    /** Scrolls [label] into view and clicks it. */
    private fun ShellRobot.choose(label: String) {
        reveal(label)
        click(label)
    }

    private fun checked(robot: ShellRobot, label: String) = generateSequence(robot.waitFor(label)) { it.parent }.first { it.isCheckable }
        .checked == AccessibilityNodeInfo.CHECKED_STATE_TRUE

    /** No account: choose the source and a speaker, press «Прослушать», and read the measured lines. */
    @Test fun sampleShowsMeasuredTimes() {
        val fixture = ShellFixture("silero-sample")
        val robot = ShellRobot("silero-sample")
        val voice = VoiceSettings(fixture.context, fixture.voiceStore)
        try {
            fixture.install(saveKey = false, voice = { app, scope, transcript -> VoiceSession(app, scope, transcript, voice) { null } })
            fixture.launch().use { scenario ->
                robot.openVoiceSettings(fixture, scenario)
                val silero = robot.text(R.string.voice_source_silero)
                robot.choose(silero)
                robot.waitUntil { voice.source == SpeechSource.SILERO }
                robot.waitUntil { checked(robot, silero) }
                robot.waitFor(robot.text(R.string.voice_silero_speaker))
                for (id in listOf(R.string.voice_silero_aidar, R.string.voice_silero_baya, R.string.voice_silero_kseniya,
                    R.string.voice_silero_eugene, R.string.voice_silero_xenia)) robot.waitFor(robot.text(id))
                robot.choose(robot.text(R.string.voice_silero_eugene))
                robot.waitUntil { voice.sileroSpeaker == SileroSpeaker.EUGENE }
                robot.reveal(robot.text(R.string.voice_silero_sample_text))
                robot.choose(robot.text(R.string.voice_silero_listen))
                var lines = emptyList<String>()
                robot.waitUntil(120_000) {
                    robot.find(robot.text(R.string.voice_silero_listen))?.performAction(AccessibilityAction.ACTION_SHOW_ON_SCREEN.id)
                    lines = robot.texts().filter { sentenceLine.matches(it) || loadLine.matches(it) }
                    lines.count { sentenceLine.matches(it) } == 3 && lines.any { loadLine.matches(it) }
                }
                val numbers = lines.flatMap { line -> (sentenceLine.matchEntire(line) ?: loadLine.matchEntire(line))!!.groupValues.drop(1) }
                record("sample", JSONObject().put("speaker", "eugene").put("lines", JSONArray(lines)))
                assertTrue(lines.toString(), numbers.map { it.toLong() }.all { it > 0 })
                assertEquals(SpeechSource.SILERO, voice.source)
            }
        } finally { fixture.remove() }
    }

    /** A stored «Облако» stays stored and selected: the new source shows beside it and changes nothing. */
    @Test fun storedCloudStays() {
        val fixture = ShellFixture("silero-cloud")
        val robot = ShellRobot("silero-cloud")
        val voice = VoiceSettings(fixture.context, fixture.voiceStore).apply { source = SpeechSource.CLOUD }
        try {
            fixture.install(saveKey = false, voice = { app, scope, transcript -> VoiceSession(app, scope, transcript, voice) { null } })
            check(fixture.keys.save("alpha-test-openrouter", AiProvider.OPENROUTER).isSuccess)
            fixture.launch().use { scenario ->
                robot.openVoiceSettings(fixture, scenario)
                robot.waitUntil { checked(robot, robot.text(R.string.voice_source_cloud)) }
                assertFalse(checked(robot, robot.text(R.string.voice_source_silero)))
                assertEquals(SpeechSource.CLOUD, voice.source)
            }
            assertEquals(SpeechSource.CLOUD, VoiceSettings(fixture.context, fixture.voiceStore).source)
            assertEquals(listOf(SpeechSource.PHONE, SpeechSource.SILERO), speechSources(null))
            assertEquals(listOf(SpeechSource.PHONE, SpeechSource.CLOUD, SpeechSource.SILERO), speechSources(AiProvider.OPENROUTER))
        } finally { fixture.remove() }
    }

    /** The continuous session with «Читать ответы вслух» reads the reply through Silero, sentence by sentence, and listens again. */
    @Test fun sessionReadsThroughSilero(): Unit = LoopbackServer { _, _ -> error("Silero sends no request") }.use { server ->
        val fixture = ShellFixture("silero-session")
        val robot = ShellRobot("silero-session")
        val captures = AtomicInteger()
        val phone = FakeSpeechOutput()
        lateinit var silero: SileroSpeech
        try {
            fixture.install(saveKey = false, chat = FixtureProvider("Привет. Как дела?"), voice = { app, scope, transcript ->
                val voice = VoiceSettings(app, fixture.voiceStore).apply { readAloud = true; source = SpeechSource.SILERO }
                silero = SileroSpeech(app, voice)
                val output = CloudSpeech(app, voice, { fixture.keys.voiceAccount(app) }, fixture.models::speech, Endpoints { server.url }, phone, silero)
                VoiceSession(app, scope, transcript, voice, output) {
                    FakeSpeechInput { if (captures.incrementAndGet() == 1) "Голосовой вопрос" else awaitCancellation() }
                }
            })
            check(fixture.keys.save("alpha-test-openrouter", AiProvider.OPENROUTER).isSuccess)
            fixture.launch().use { scenario ->
                robot.allowMicrophone(scenario)
                val model = checkNotNull(fixture.model)
                robot.waitUntil { !model.loading && robot.composed(scenario, "desktop") }
                scenario.onActivity { model.startVoice(oneShot = false) }
                robot.waitUntil { model.voice.phase == "review" && model.snapshot.draft.text == "Голосовой вопрос" }
                scenario.onActivity { model.send() }
                robot.waitUntil(60_000) { model.voice.phase == "listening" && captures.get() == 2 }
                assertEquals(2, silero.timings.size)
                assertTrue(silero.timings.all { it.firstSoundMs > 0 && it.audioMs > 0 })
                assertEquals(0, phone.calls.get())
                assertTrue(server.requests.isEmpty())
                assertEquals("", model.voice.speechStatus)
                scenario.onActivity { model.voice.stop() }
            }
        } finally { fixture.remove() }
    }
}
