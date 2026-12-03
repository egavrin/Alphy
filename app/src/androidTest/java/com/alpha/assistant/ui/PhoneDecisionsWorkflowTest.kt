package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.DecisionProof
import com.alpha.assistant.voice.DecisionState
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.LiveProtocol.USER_VIEW
import com.alpha.assistant.voice.PhoneDecisions
import com.alpha.assistant.voice.ScriptedLocal
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.answer
import com.alpha.assistant.voice.localRecord
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The local decision model in the voice mode on the phone (plan of the local decision model, D4 and D5): T4 a spoken command with no
 * network, and T5 the block «Решения на телефоне» of «Голос». The shell, the bridge, and the stage are real; the audio, the recognizer,
 * the voice, the chat, the local model, and the cloud decisions are scripted. No test reaches a paid service.
 */
class PhoneDecisionsWorkflowTest {
    private val fixture = ShellFixture("phone-decisions")
    private val robot = ShellRobot("phone-decisions")
    private val audio = phoneAudio()
    private val store = "phone-decisions-proof"

    @Before fun clean() {
        LiveVoiceBridge.classifierOffForApp = false
        fixture.context.deleteSharedPreferences(store)
        robot.shell("logcat -c")
    }
    @After fun remove() { fixture.remove(); fixture.context.deleteSharedPreferences(store) }

    /**
     * T4 and L5, L6: every local question is LOCAL after 300 agreeing answers, and the cloud fails as with no network. «Назад» on a stepped
     * scene moves the step with no routing call and no cloud decision call (a sure command settles the phrase). A phrase
     * under the limits gives no decision, and its turn goes on to the routing call. The model opens with the engine and closes at its end.
     */
    @Test fun aCommandActsWithNoNetwork() {
        val local = ScriptedLocal { questions -> when (questions.words) {
            BACK -> listOf(answer(USER_COMMAND, "back", 0.95), answer(USER_STEP, "none", 0.9), answer(USER_VIEW, "none", 0.9))
            UNSURE -> listOf(answer(USER_COMMAND, "none", 0.4), answer(USER_STEP, "none", 0.3), answer(USER_VIEW, "none", 0.5))
            else -> listOf(answer(USER_COMMAND, "none", 0.9), answer(USER_STEP, "none", 0.9), answer(USER_VIEW, "none", 0.9))
        } }
        val cloud = ScriptedDecisions(answers = { questions -> local.answers(questions)?.map { it.copy(confidence = 0.8) } })
        val decisions = PhoneDecisions(local, cloud, DecisionProof(fixture.context, store, local.version))
        repeat(DecisionProof.PROOF_ANSWERS) { runBlocking { decisions.decide(com.alpha.assistant.voice.PhraseQuestions(null, "x", null, emptyList())) } }
        assertEquals(List(2) { DecisionState.LOCAL }, listOf(USER_COMMAND, USER_STEP).map { decisions.state(it) })
        cloud.answers = { null }
        local.calls.set(0)
        val parts = ScriptedParts()
        val talk = StreamTalk(listOf(LiveStageRig.stepped()))
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val log = ArrayList<String>()
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, decisions))
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.startPhone(scenario, model, audio)
                assertEquals(1, local.opens.get())
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, SCREEN_REQUEST)
                val scene = shell.shown(model)
                // On the phone the voice walks the whole scene: the step is the last one when the reply ends.
                robot.waitUntil(30_000) { model.phone.scene != null && parts.spoken.size >= STEPS.size }
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW && shipSubject(shell.stored(model, scene.id)) == STEPS.last() }
                SystemClock.sleep(AFTER_REPLY_MS)
                assertEquals(STEPS.last(), shipSubject(shell.stored(model, scene.id)))
                log += "scene shown and walked: ${parts.spoken}"
                audio.say(parts, BACK)
                robot.waitUntil(10_000) { shipSubject(shell.stored(model, scene.id)) == NAIL }
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                assertEquals("«Назад» made a routing call", 0, talk.routed.count { it.decisionContext?.originalUserTurn?.text == BACK })
                assertEquals("«Назад» made a cloud decision call", 0, cloud.asked.count { it.words == BACK })
                log += "«Назад» with no network: step $NAIL, no routing call, no cloud decision call"
                SystemClock.sleep(AFTER_REPLY_MS)
                audio.say(parts, UNSURE)
                robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text == UNSURE } }
                assertEquals(1, cloud.asked.count { it.words == UNSURE })
                log += "a phrase under the limits: the cloud call failed, the turn went on to the routing call"
                scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
                robot.waitUntil { local.closes.get() == 1 }
            }
        }
        val lines = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { "decisions " in it }.takeLast(4)
        localRecord("t4-command-with-no-network", log + "Local calls: ${local.calls.get()}" + lines)
        assertTrue(lines.any { "took=user_command+user_step cloud=false" in it })
    }

    /**
     * Alpha 51, F5 (live check of 2026-12-03: «Алфи, дальше» at the last step got «Сейчас посмотрю.» 5 of 5): a sure command goes to the
     * routing call at the last step, and its slow answer gets no wait phrase. A plain question after it still gets its phrase at about 1500 ms.
     */
    @Test fun aCommandAtTheLastStepGetsNoWaitPhrase() {
        val decisions = ScriptedDecisions(answers = { questions ->
            listOf(answer(USER_COMMAND, if (questions.words == LAST_NEXT) "next" else "none", 0.9), answer(USER_STEP, "none", 0.9), answer(USER_VIEW, "none", 0.9))
        })
        val routes = List(3) { kotlinx.coroutines.CompletableDeferred<Unit>() }.also { it[0].complete(Unit) }
        val parts = ScriptedParts()
        val talk = StreamTalk(listOf(LiveStageRig.stepped()), routes = routes)
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val log = ArrayList<String>()
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, decisions))
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.startPhone(scenario, model, audio)
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, SCREEN_REQUEST)
                val scene = shell.shown(model)
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW && shipSubject(shell.stored(model, scene.id)) == STEPS.last() }
                SystemClock.sleep(AFTER_REPLY_MS)
                val before = audio.waitPhrases().size
                audio.say(parts, LAST_NEXT)
                robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text == LAST_NEXT } }
                SystemClock.sleep(SLOW_MS)
                routes[1].complete(Unit)
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                assertEquals("Wait phrases of the command", before, audio.waitPhrases().size)
                log += "command at the last step: routing call held $SLOW_MS ms, no wait phrase"
                SystemClock.sleep(AFTER_REPLY_MS)
                audio.say(parts, UNSURE)
                val endAt = SystemClock.uptimeMillis()
                robot.waitUntil(10_000) { audio.waitPhrases().size == before + 1 }
                val phraseMs = SystemClock.uptimeMillis() - endAt
                routes[2].complete(Unit)
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                log += "plain question: wait phrase after $phraseMs ms"
                assertTrue("phrase at $phraseMs ms", phraseMs in 1_100L..2_300L)
                scenario.onActivity { model.endLiveVoice() }
            }
        }
        localRecord("f5-command-no-wait-phrase", log)
    }

    /**
     * Alpha 52, L1 (live check: «Убери экран» kept the screen 3 of 3, the routing call answered in words): on the phone each turn goes to the
     * routing call, and its decision close clears the stage. The scene stays in the list of tools and in its message.
     */
    @Test fun aSpokenCloseClearsTheStage() {
        val parts = ScriptedParts()
        val talk = StreamTalk(listOf(LiveStageRig.stepped()))
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val log = ArrayList<String>()
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, noCommand()))
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.startPhone(scenario, model, audio)
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, SCREEN_REQUEST)
                val scene = shell.shown(model)
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW && shipSubject(shell.stored(model, scene.id)) == STEPS.last() }
                SystemClock.sleep(AFTER_REPLY_MS)
                audio.say(parts, CLOSE_REQUEST)
                robot.waitUntil(10_000) { model.stageToolId == null }
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW && CLOSE_TEXT in parts.spoken }
                assertTrue(talk.routed.single { it.decisionContext?.originalUserTurn?.text == CLOSE_REQUEST }.shownScreen != null)
                assertTrue(model.tools.tools.any { it.id == scene.id && !it.archived })
                assertTrue(shell.messages(model).any { it.toolId == scene.id })
                robot.awaitFrames(30)
                robot.saveScreen(picture("close-cleared.png"))
                log += "«$CLOSE_REQUEST»: one routing call with the shown screen, decision close, stage cleared, scene kept; spoken: ${parts.spoken}"
                scenario.onActivity { model.endLiveVoice() }
            }
        }
        localRecord("l1-spoken-close", log)
    }

    /**
     * Alpha 52, L4 (live check: an English narration walked with no sound for about 7 s under «Alphy говорит»): a stepped scene whose
     * sentences the phone voice cannot say gets no walk. It stays on step 1, «Продолжай» walks nothing, and «Дальше» moves one step.
     */
    @Test fun aNarrationTheVoiceCannotSayGetsNoWalk() {
        val parts = ScriptedParts()
        val english = SAYS_EN.mapIndexed { index, say -> "say${index + 1} = \"$say\"" }.joinToString("\n")
        val talk = StreamTalk(listOf(Streamed(halves(STEPPED) + halves(english), gapMs = 30)))
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val log = ArrayList<String>()
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, noCommand()))
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.startPhone(scenario, model, audio)
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, SCREEN_REQUEST)
                val scene = shell.shown(model)
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                val until = SystemClock.uptimeMillis() + 4_000
                while (SystemClock.uptimeMillis() < until) {
                    assertFalse("a walk with no speech", model.liveWalking)
                    assertEquals(STEPS.first(), shipSubject(shell.stored(model, scene.id)))
                    SystemClock.sleep(50)
                }
                robot.saveScreen(picture("english-step-1.png"))
                log += "English narration: no walk, step ${STEPS.first()} for 4 s; spoken: ${parts.spoken}"
                // The follow window is over, so each request starts with the name.
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, CONTINUE_REQUEST)
                robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text == CONTINUE_REQUEST } }
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                SystemClock.sleep(2_000)
                assertFalse("«$CONTINUE_REQUEST» walked with no speech", model.liveWalking)
                assertEquals(STEPS.first(), shipSubject(shell.stored(model, scene.id)))
                log += "«$CONTINUE_REQUEST»: no walk, step ${STEPS.first()}"
                audio.say(parts, "Алфи.")
                robot.waitUntil { model.phone.state == TalkState.LISTEN }
                audio.say(parts, NEXT_REQUEST)
                robot.waitUntil(10_000) { shipSubject(shell.stored(model, scene.id)) == STEPS[1] }
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                SystemClock.sleep(2_000)
                assertFalse(model.liveWalking)
                assertEquals(STEPS[1], shipSubject(shell.stored(model, scene.id)))
                log += "«$NEXT_REQUEST»: step ${STEPS[1]}, no walk"
                scenario.onActivity { model.endLiveVoice() }
            }
        }
        localRecord("l4-no-silent-walk", log)
    }

    /** The cloud decisions of a phone test in which no phrase is a command, so each turn goes to the routing call. */
    private fun noCommand() = ScriptedDecisions(answers = { listOf(answer(USER_COMMAND, "none", 0.9), answer(USER_STEP, "none", 0.9), answer(USER_VIEW, "none", 0.9)) })

    private fun picture(name: String) = java.io.File(checkNotNull(fixture.context.getExternalFilesDir(null)), "alpha-52").apply { mkdirs() }.let { java.io.File(it, name) }

    /** T5 and L5: the block shows the state and the counts of each question and the trial mark; the switch and the reset change the proof. */
    @Test fun theSettingsBlockShowsTheProof() {
        val local = ScriptedLocal(trained = false) { listOf(answer(USER_COMMAND, "next", 0.9), answer(USER_STEP, "2", 0.9), answer(USER_VIEW, "none", 0.9)) }
        var turn = 0
        val cloud = ScriptedDecisions(answers = { listOf(answer(USER_COMMAND, "next", 0.8), answer(USER_STEP, if (turn % 2 == 0) "2" else "1", 0.8),
            answer(USER_VIEW, "none", 0.8)) })
        val decisions = PhoneDecisions(local, cloud, DecisionProof(fixture.context, store, local.version))
        repeat(5) { turn = it; runBlocking { decisions.decide(com.alpha.assistant.voice.PhraseQuestions("scene", "x", null, emptyList())) } }
        fixture.install(phoneVoice = phoneSetup(audio, ScriptedParts(), decisions))
        VoiceSettings(fixture.context, fixture.voiceStore).engine = VoiceEngineKind.PHONE
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.settings))
            robot.awaitDrawerClosed(scenario)
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.click(robot.text(R.string.settings_voice))
            // The block is inside the closed block «Проверка».
            robot.reveal(robot.text(R.string.voice_check))
            robot.click(robot.text(R.string.voice_check))
            robot.reveal(robot.text(R.string.local_decisions))
            val shadow = robot.text(R.string.local_decisions_shadow)
            val command = robot.text(R.string.local_decisions_question, robot.text(R.string.local_decisions_user_command), shadow, 5, 5)
            val step = robot.text(R.string.local_decisions_question, robot.text(R.string.local_decisions_user_step), shadow, 5, 3)
            robot.reveal(command)
            assertTrue(robot.composedText(scenario, command))
            assertTrue(robot.composedText(scenario, step))
            assertTrue(robot.composedText(scenario, robot.text(R.string.local_decisions_trial)))
            robot.reveal(robot.text(R.string.local_decisions_switch))
            robot.click(robot.text(R.string.local_decisions_switch))
            robot.waitUntil { !DecisionProof(fixture.context, store, local.version).on }
            robot.waitUntil { robot.composedText(scenario, robot.text(R.string.local_decisions_off)) }
            robot.click(robot.text(R.string.local_decisions_switch))
            robot.waitUntil { DecisionProof(fixture.context, store, local.version).on }
            robot.reveal(robot.text(R.string.local_decisions_reset))
            robot.click(robot.text(R.string.local_decisions_reset))
            robot.waitUntil { DecisionProof(fixture.context, store, local.version).compared(USER_STEP) == 0 }
            val reset = robot.text(R.string.local_decisions_question, robot.text(R.string.local_decisions_user_step), shadow, 0, 0)
            robot.waitUntil { robot.composedText(scenario, reset) }
            assertFalse(robot.composedText(scenario, step))
        }
        localRecord("t5-settings-block", listOf("Shown: «${robot.text(R.string.local_decisions_question, robot.text(R.string.local_decisions_user_command),
            robot.text(R.string.local_decisions_shadow), 5, 5)}», the trial mark; the switch stored off and on; the reset showed 0 of 0"))
    }

    private companion object {
        const val UNSURE = "А почему так получается?"
        const val BACK = "Назад"
        /** «Дальше» at the last step in other words than the fixture press request, so the routing call answers it in words. */
        const val LAST_NEXT = "Дальше, пожалуйста."
        /** The routing call of the command at the last step takes this long, as on the phone (1.5 to 2.7 s). */
        const val SLOW_MS = 2_500L
        /** A person answers after the end of a reply, past the own-speech margin of the engine. */
        const val AFTER_REPLY_MS = 600L
        /** Sentences of each step of [STEPPED] in English, which the Silero voice cannot say. */
        val SAYS_EN = listOf("The ship is hollow, so water holds it.", "The nail is solid and sinks.", "The boat is hollow too and floats.")
    }
}
