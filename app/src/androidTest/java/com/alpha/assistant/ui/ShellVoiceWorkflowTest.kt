package com.alpha.assistant.ui

import com.alpha.assistant.voice.FakeSpeechInput
import com.alpha.assistant.voice.VoiceSession
import com.alpha.assistant.voice.VoiceSettings
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellVoiceWorkflowTest {
    private val fixture = ShellFixture("shell-voice")
    private val robot = ShellRobot("shell-voice")
    @After fun remove() = fixture.remove()

    /** A second start of the composer microphone while it records changes nothing: the text goes to the composer of the first start. */
    @Test fun secondStartWhileRecordingChangesNothing() {
        val heard = CompletableDeferred<String?>()
        fixture.install(voice = { app, scope, transcript ->
            VoiceSession(app, scope, transcript, VoiceSettings(app, fixture.voiceStore)) { FakeSpeechInput { heard.await() } }
        })
        fixture.launch().use { scenario ->
            robot.allowMicrophone(scenario)
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading && robot.composed(scenario, "desktop") }
            scenario.onActivity { model.startVoice() }
            robot.waitUntil { model.voice.phase == "listening" }
            val course = CourseComposerState(4096, {}, {})
            scenario.onActivity { model.startComposerVoice(destination = course) }
            assertTrue(model.voiceBelongsTo(null))
            heard.complete(question)
            robot.waitUntil { model.snapshot.draft.text == question }
            assertTrue(course.draft.text.isEmpty())
        }
    }

    private val question = "Голосовой вопрос"
}
