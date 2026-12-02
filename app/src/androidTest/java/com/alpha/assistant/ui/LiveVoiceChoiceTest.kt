package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.cloud.LiveVoice
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.VoiceSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Views job, part 3 (the owner: «В настройках пусть выбор мужского и женского голоса будет»): the choice «Голос ассистента» in «Голос», and
 * the session start of the voice mode with the chosen voice and the form of Alphy. The default is the female voice.
 */
class LiveVoiceChoiceTest {
    private val fixture = ShellFixture("voice-choice")
    private val robot = ShellRobot("voice-choice")
    private val socket = FakeLiveTransport()

    /** The rules of telling of the default listener, a child of 7 to 10 (the telling plan of 2026-12-02, T1). */
    private val telling get() = AppFilePrompt.load(fixture.context).telling("child7")

    @After fun remove() = fixture.remove()

    /** The voice and the instructions of the first `session.start` of the mode. */
    private fun started(choose: Boolean): Pair<String, String> {
        fixture.install(liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            if (choose) {
                robot.openDrawer(scenario)
                robot.click(robot.text(R.string.settings))
                robot.awaitDrawerClosed(scenario)
                robot.waitUntil { robot.composed(scenario, "settings-pane") }
                robot.click(robot.text(R.string.settings_voice))
                val male = robot.text(R.string.voice_mode_voice_male)
                robot.reveal(male)
                robot.click(male)
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).liveVoice == LiveVoice.MALE }
            }
            scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil { socket.sentOf("session.start").isNotEmpty() }
            val session = socket.sentOf("session.start").first().getJSONObject("session")
            return session.getJSONObject("audio").getJSONObject("output").getString("voice") to session.getString("instructions")
        }
    }

    @Test fun theMaleChoiceStartsTheMaleVoice() {
        assertEquals("flitz" to LiveProtocol.instructions(LiveVoice.MALE, telling), started(choose = true))
    }

    /** The refusal: with no choice, the mode starts with the female voice and the feminine form. */
    @Test fun noChoiceStartsTheFemaleVoice() {
        assertEquals("bossa" to LiveProtocol.instructions(LiveVoice.FEMALE, telling), started(choose = false))
    }
}
