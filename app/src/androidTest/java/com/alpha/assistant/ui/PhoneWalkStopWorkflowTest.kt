package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_TEXT
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.localRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test

/**
 * A stop of the reply of the engine on the phone while the voice says step 1 of a walk (Alpha 55): on a phone, the loudspeaker in the
 * microphone can sound as a stop word or as the name. The shell, the bridge, the stage, and the engine are real; the audio, the
 * recognizer, the voice, the chat, and the decisions are scripted. No test reaches a paid service.
 */
class PhoneWalkStopWorkflowTest {
    private val fixture = ShellFixture("phone-walk-stop")
    private val robot = ShellRobot("phone-walk-stop")
    private val audio = phoneAudio()
    private val log = ArrayList<String>()

    @Before fun clean() { LiveVoiceBridge.classifierOffForApp = false }
    @After fun remove() { fixture.remove() }

    /** R1, R3: a stop word ends the walk at step 1, so nothing waits on it, and «Продолжай» walks from the cut sentence to the last step. */
    @Test fun aStopWordEndsTheWalkAndContinueWalksToTheEnd() = walk("stop-word") { model, parts, step ->
        audio.say(parts, "Тихо.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        robot.waitUntil(2_000) { !model.liveWalking }
        log += "stop word: STOPPED, no walk, step ${step()}"
        assertEquals(STEPS.first(), step())
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, CONTINUE_REQUEST)
        walkedToEnd(model, parts, step, 30_000)
        log += "«$CONTINUE_REQUEST»: step ${step()}, spoken ${parts.spoken}"
        assertEquals(WALKED, parts.spoken.toList())
    }

    /** R2: the name alone pauses the walk. With no phrase in the follow window, the walk goes on from the cut sentence to the last step. */
    @Test fun theNameAloneWithSilenceResumesTheWalk() = walk("name-silence") { model, parts, step ->
        audio.say(parts, "Альфа.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        val stopAt = SystemClock.uptimeMillis()
        log += "name: STOPPED, walking=${model.liveWalking}, step ${step()}"
        walkedToEnd(model, parts, step, 20_000)
        log += "silence: the walk resumed and ended at step ${step()} ${SystemClock.uptimeMillis() - stopAt} ms after the stop, spoken ${parts.spoken}"
        assertEquals(WALKED, parts.spoken.toList())
    }

    /** R2: the name with a question after it in the follow window: the question is the new turn, and the walk is over. */
    @Test fun theNameThenAQuestionEndsTheWalk() = walk("name-question") { model, parts, step ->
        audio.say(parts, "Альфа.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, QUESTION)
        robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text == QUESTION } }
        robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
        // Longer than the follow window of the stop: no resume comes.
        SystemClock.sleep(3_000)
        log += "question: routed, walking=${model.liveWalking}, step ${step()}, spoken ${parts.spoken}"
        assertFalse(model.liveWalking)
        assertEquals(STEPS.first(), step())
        assertEquals(0, parts.spoken.count { it == SAYS[1] || it == SAYS[2] })
    }

    /** Waits until the voice said each sentence of [WALKED] and the walk ended at the last step. */
    private fun walkedToEnd(model: ShellViewModel, parts: ScriptedParts, step: () -> String?, ms: Long) =
        robot.waitUntil(ms) { parts.spoken.size == WALKED.size && step() == STEPS.last() && !model.liveWalking }

    private val talk = StreamTalk(listOf(LiveStageRig.stepped()))

    /** The spoken screen request, then [act] about 0.8 s into the sound of the step 1 sentence. [act] gets the shown step. */
    private fun walk(name: String, act: (ShellViewModel, ScriptedParts, () -> String?) -> Unit) {
        val parts = ScriptedParts(sentenceMs = 2_500, pieceMs = 100)
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        try {
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, noCommand()))
                fixture.launch().use { scenario ->
                    val model = checkNotNull(fixture.model)
                    robot.startPhone(scenario, model, audio)
                    audio.say(parts, "Алфи.")
                    robot.waitUntil { model.phone.state == TalkState.LISTEN }
                    audio.say(parts, SCREEN_REQUEST)
                    val scene = shell.shown(model)
                    robot.waitUntil(30_000) { model.liveWalking && SAYS[0] in model.phone.speech }
                    SystemClock.sleep(800)
                    act(model, parts) { shipSubject(shell.stored(model, scene.id)) }
                    scenario.onActivity { model.endLiveVoice() }
                }
            }
        } finally { localRecord("walk-stop-$name", log) }
    }

    private companion object {
        const val QUESTION = "Сколько живёт черепаха?"
        /** A person answers after the end of a reply, past the own-speech margin of the engine. */
        const val AFTER_REPLY_MS = 600L
        /** The opener, the cut sentence of step 1, again from its start, and the rest of the steps. */
        val WALKED = listOf(SCREEN_TEXT, SAYS[0], SAYS[0], SAYS[1], SAYS[2])
    }
}
