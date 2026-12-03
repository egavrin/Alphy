package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.jsonResponse
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.DecisionModel
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_OFFER
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.LiveProtocol.USER_VIEW
import com.alpha.assistant.voice.PhoneDecisions
import com.alpha.assistant.voice.ScriptedLocal
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.answer
import com.alpha.assistant.voice.localRecord
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The decisions of the voice mode on the phone (Alpha 53): the phone model alone by default, and «Модель решений» with Jev or OpenAI. The
 * shell, the bridge, and the stage are real; the audio, the recognizer, the voice, the chat, and the local model are scripted, and the
 * decision clouds are a loopback server. No test reaches a paid service.
 */
class PhoneDecisionsWorkflowTest {
    private val fixture = ShellFixture("phone-decisions")
    private val robot = ShellRobot("phone-decisions")
    private val audio = phoneAudio()

    @Before fun clean() {
        LiveVoiceBridge.classifierOffForApp = false
        robot.shell("logcat -c")
    }
    @After fun remove() { fixture.remove() }

    /**
     * Alpha 53, D5 a and b: with «На телефоне» (the default) the phone model answers alone. The Typesafe key and the OpenAI account are saved
     * and the decision clouds point to a loopback server, which gets no request. «Назад» at or over its limit moves the step with no routing
     * call. A back under its limit (over the act line of the bridge) is none: the step stays, and the turn goes on to the routing call. Each
     * phrase gets a decision list. The model opens with the engine and closes at its end.
     */
    @Test fun thePhoneModelAnswersAlone() {
        val local = ScriptedLocal(limits = SURE) { questions -> when (questions.words) {
            BACK -> listOf(answer(USER_COMMAND, "back", 0.97), answer(USER_STEP, "none", 0.98), answer(USER_VIEW, "none", 0.98))
            UNSURE -> listOf(answer(USER_COMMAND, "back", 0.8), answer(USER_STEP, "none", 0.98), answer(USER_VIEW, "none", 0.98))
            else -> listOf(answer(USER_COMMAND, "none", 0.98), answer(USER_STEP, "none", 0.98), answer(USER_VIEW, "none", 0.98))
        } }
        check(fixture.typesafe.saveSearchKey("ts-test-only").isSuccess)
        val parts = ScriptedParts()
        val talk = StreamTalk(listOf(LiveStageRig.stepped()))
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val log = ArrayList<String>()
        LoopbackServer { _, output -> output.jsonResponse(JSONObject().put("answers", JSONObject())) }.use { server ->
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, PhoneDecisions(local), endpoints = Endpoints { server.url }))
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
                    audio.say(parts, BACK)
                    robot.waitUntil(10_000) { shipSubject(shell.stored(model, scene.id)) == NAIL }
                    robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                    assertEquals("«Назад» made a routing call", 0, talk.routed.count { it.decisionContext?.originalUserTurn?.text == BACK })
                    log += "«Назад» at 0.97: step $NAIL, no routing call"
                    SystemClock.sleep(AFTER_REPLY_MS)
                    audio.say(parts, UNSURE)
                    robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text == UNSURE } }
                    robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                    assertEquals("a back under its limit moved the step", NAIL, shipSubject(shell.stored(model, scene.id)))
                    log += "back at 0.8 under the limit 0.95: none, step $NAIL kept, the turn went to the routing call"
                    assertEquals("decision requests", emptyList<String>(), server.requests.map { it.path })
                    scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
                    robot.waitUntil { local.closes.get() == 1 }
                }
            }
        }
        val lines = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { "decisions source=" in it }
        localRecord("d5ab-phone-alone", log + "Local calls: ${local.calls.get()}, loopback requests: 0" + lines)
        assertTrue(lines.isNotEmpty() && lines.all { "decisions source=PHONE" in it && "answers=-" !in it })
    }

    /**
     * Alpha 53, D5 c and d: «Jev» sends each phrase to Jev only, and «OpenAI» to the OpenAI Decisions model only; the phone model is neither
     * opened nor asked. The next start of the voice mode takes a change. With the Typesafe key deleted, the stored «Jev» falls to «На телефоне»:
     * the phone model opens and answers, and no request goes out.
     */
    @Test fun aCloudChoiceAsksOnlyThatCloud() {
        val local = ScriptedLocal { listOf(answer(USER_COMMAND, "none", 0.9), answer(USER_VIEW, "none", 0.9)) }
        check(fixture.typesafe.saveSearchKey("ts-test-only").isSuccess)
        val parts = ScriptedParts()
        val log = ArrayList<String>()
        LoopbackServer { request, output ->
            output.jsonResponse(JSONObject().put("answers", if (request.path == "/v1/systemone") JSONObject() else org.json.JSONArray()))
        }.use { server ->
            fixture.install(chat = ReplyProvider { "Хорошо." }, phoneVoice = phoneSetup(audio, parts, PhoneDecisions(local), endpoints = Endpoints { server.url }))
            VoiceSettings(fixture.context, fixture.voiceStore).decisionModel = DecisionModel.JEV
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                scenario.onActivity { model.chooseAppListening(false) }
                fun phrase(done: () -> Boolean) {
                    robot.startPhone(scenario, model, audio)
                    audio.say(parts, "Алфи.")
                    robot.waitUntil { model.phone.state == TalkState.LISTEN }
                    audio.say(parts, QUESTION)
                    robot.waitUntil(10_000, done)
                    robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
                    scenario.onActivity { model.endLiveVoice() }
                    robot.waitUntil { parts.closes.get() == parts.opens.get() }
                }
                phrase { server.requests.size == 1 }
                assertEquals("/v1/systemone", server.requests[0].path)
                assertEquals("Bearer ts-test-only", server.requests[0].headers["authorization"])
                assertEquals(listOf(0, 0), listOf(local.opens.get(), local.calls.get()))
                log += "Jev: ${server.requests[0].path}, phone model not opened"
                scenario.onActivity { model.chooseDecisionModel(DecisionModel.OPENAI) }
                phrase { server.requests.size == 2 }
                assertEquals("/v1/decisions", server.requests[1].path)
                assertEquals(listOf(0, 0), listOf(local.opens.get(), local.calls.get()))
                log += "OpenAI: ${server.requests[1].path}, phone model not opened"
                scenario.onActivity { model.chooseDecisionModel(DecisionModel.JEV); model.typesafeKey.clear() }
                robot.waitUntil { model.typesafeKey.saved == false }
                phrase { local.calls.get() == 1 }
                assertEquals(1, local.opens.get())
                assertEquals(2, server.requests.size)
                assertEquals(DecisionModel.JEV, VoiceSettings(fixture.context, fixture.voiceStore).decisionModel)
                log += "Jev stored with no Typesafe key: the phone model opened and answered, no request"
            }
        }
        val lines = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { "decisions source=" in it }
        localRecord("d5cd-cloud-choice", log + lines)
        assertEquals(listOf("JEV", "OPENAI", "PHONE"), lines.map { Regex("source=(\\w+)").find(it)!!.groupValues[1] }.distinct())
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

    private companion object {
        const val UNSURE = "А почему так получается?"
        const val QUESTION = "Сколько живёт черепаха?"
        /** Limits over the act lines of the bridge, as the shipped model.json has them. */
        val SURE = mapOf(USER_COMMAND to 0.95, USER_STEP to 0.97, USER_OFFER to 0.99, USER_VIEW to 0.97)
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
