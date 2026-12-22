package com.alpha.assistant.ui

import android.Manifest
import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Rect
import android.net.Uri
import android.os.SystemClock
import android.provider.AlarmClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.agent.AgentPhase
import com.alpha.assistant.agent.AgentPlan
import com.alpha.assistant.agent.PhoneActionEvidence
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.data.ScreenContext
import com.alpha.assistant.data.Source
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.sandbox.GraphicsSession
import com.alpha.assistant.surfaces.AssistContext
import com.alpha.assistant.surfaces.AssistantCapture
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.ToolGenerationTraceEvent
import com.alpha.assistant.tools.agent.AppFileNames
import com.alpha.assistant.tools.agent.ScreenFallback
import com.alpha.assistant.tools.agentFixtureFinish
import com.alpha.assistant.tools.agentWrite
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.VoicePress
import com.alpha.assistant.tools.agentReply
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.FakeSpeechInput
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import com.alpha.assistant.voice.pcmBlock
import com.alpha.assistant.voice.VoiceSession
import com.alpha.assistant.voice.VoiceSettings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

/** The hand-off bridge of spec 5.5 to 5.8: a scripted GPT-Live socket and scripted audio drive the real shell model. */
class ShellLiveVoiceWorkflowTest {
    private val fixture = ShellFixture("shell-live-voice")
    private val robot = ShellRobot("shell-live-voice")
    private val socket = FakeLiveTransport()
    private val audio = FakeLiveAudio()
    private val memory = "${fixture.store.databaseName}-memory.db"
    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(memory)
        fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
    }

    @Test fun startPreloadsTheSelectedConversation() {
        fixture.store.saveConversation(Conversation("chat", "Чат", 1, 2, messages = listOf(
            // A sent request and its answer, as the chat saves them (ruling R13).
            Message("m1", "user", "Первый вопрос", 1, "sent"), Message("m2", "assistant", "Первый ответ", 2, "complete"),
            Message("m3", "user", "Private question", 3, "sent"),
            Message("m4", "assistant", "PRIVATE_ANSWER", 4, "complete", replyTo = "m3",
                provenance = com.alpha.assistant.data.MessageProvenance.MEMORY_DERIVED))))
        fixture.store.seedOpenChat("chat")
        install()
        live { _, _ ->
            val input = JSONObject(socket.sent.first()).getJSONObject("session").getJSONArray("input")
            assertEquals(listOf("Первый вопрос", "Первый ответ"),
                (0 until input.length()).map { input.getJSONObject(it).getJSONArray("content").getJSONObject(0).getString("text") })
        }
    }

    @Test fun delegationSubmitsTheTranscriptAndSpeaksTheAnswer() {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        install(chat = routing(routed))
        live { scenario, model ->
            scenario.onActivity { model.editDraft(Draft("Черновик")) }
            socket.say("Какая погода", "d1", 100)
            robot.waitUntil { commentary().isNotEmpty() }
            assertEquals("Какая погода", messages(model).first().text)
            assertEquals(messages(model).single { it.role == "assistant" }.id, model.liveVoiceCardId)
            assertTrue(routed.single().search)
            // spoken() ends a reply without a sentence end with a period.
            assertEquals(listOf("d1" to "${MARK}Fixture response."), commentary())
            // The text that the user typed on the voice screen stays in the composer.
            assertEquals("Черновик", model.snapshot.draft.text)
        }
    }

    @Test fun blankDelegationAsksAgain() {
        install()
        live { _, model ->
            socket.emit(liveDelegation("d1", 700))
            robot.waitUntil { commentary().isNotEmpty() }
            assertEquals(listOf("d1" to LiveVoiceBridge.NOT_HEARD), commentary())
            assertTrue(model.snapshot.conversations.isEmpty())
            assertEquals(0, fixture.provider.calls)
        }
    }

    /** A waiting phrase before a late hand-off is no answer, so the question goes to the chat. A second hand-off with no new words asks again. */
    @Test fun aLateHandOffKeepsTheQuestion() {
        install()
        live { _, model ->
            socket.emit(inputDelta("Как устроен атом", 100, 900))
            socket.emit(outputDelta("Сейчас объясню наглядно.", 1_900, 2_600))
            socket.emit(liveDelegation("d1", 3_200))
            robot.waitUntil { commentary().isNotEmpty() }
            assertEquals(listOf("d1" to "${MARK}Fixture response."), commentary())
            assertEquals(listOf("Как устроен атом"), messages(model).filter { it.role == "user" }.map { it.text })
            socket.emit(liveDelegation("d2", 4_800))
            robot.waitUntil { commentary().size == 2 }
            assertEquals("d2" to LiveVoiceBridge.NOT_HEARD, commentary().last())
        }
    }

    /** The hand-off of a create request to the agent loop. [miniAppHandOffGetsThePlanStep] is the same hand-off with the plan step. */
    @Test fun miniAppSendsProgressThenReady() = withPlanStep(fixture.context, AiProvider.OPENAI, false) {
        fixture.provider.createApp = true
        install()
        live { _, model ->
            socket.say("Сделай счётчик", "d1", 100)
            robot.waitUntil(60_000) { commentary().size == 2 }
            assertEquals(listOf("d1" to LiveVoiceBridge.MINI_APP_STARTED, "d1" to "${MARK}Fixture response."), commentary())
            assertNotNull(messages(model).last().toolId)
        }
    }

    /** A hand-off of a create request takes the chat path, so with the switch on it gets one plan call and no agent call (loop plan, task 7). */
    @Test fun miniAppHandOffGetsThePlanStep() {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))))
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            install(chat = StageProvider(script = script))
            live { _, model ->
                socket.say(APP_REQUEST, "d1", 100)
                robot.waitUntil(60_000) { commentary().size == 2 }
                assertEquals(listOf("d1" to LiveVoiceBridge.MINI_APP_STARTED, "d1" to "${MARK}Готово."), commentary())
                assertEquals(listOf(CloudGenerationStage.APP_FILE), script.calls.map { it.generationStage })
                val card = checkNotNull(messages(model).last().toolId)
                // The library list of the controller refreshes after the card.
                var saved: ToolRecord? = null
                robot.waitUntil { robot.instrumentation.runOnMainSync { saved = model.tools.tools.singleOrNull { it.id == card } }; saved != null }
                assertEquals(appFilePlan("calc"), ToolSpec.parsePersisted(checkNotNull(saved).spec).appFile)
            }
        }
    }

    /** Plan D, Db1: a spoken request with the plan step on can get the kind screen. With the switch off, or typed, it cannot. */
    @Test fun voiceHandOffMarksTheRequest() = withPlanStep(fixture.context, AiProvider.OPENAI, true) {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        install(chat = routing(routed))
        live { scenario, model ->
            socket.say("Как работает сердце", "d1", 100)
            robot.waitUntil { commentary().size == 1 }
            assertTrue(routed.last().voiceScreen)
            scenario.onActivity { model.editDraft(Draft("Привет")); model.sendLiveTyped() }
            robot.waitUntil { socket.types().contains("session.thinking.append") }
            assertFalse(routed.last().voiceScreen)
            withPlanStep(fixture.context, AiProvider.OPENAI, false) {
                socket.say("Как работает печень", "d2", 3_000)
                robot.waitUntil { commentary().size == 2 }
                assertFalse(routed.last().voiceScreen)
            }
            assertEquals(3, routed.size)
        }
    }

    /** Plan D, Db1 and Db4: a screen takes the create path, and its plan call (the early plan) gets the dialogue text after the request line. */
    @Test fun voiceScreenBuildsAnApp() {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))))
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            install(chat = StageProvider(script = script))
            live { _, model ->
                socket.say(SCREEN_REQUEST, "d1", 100)
                waitForTheAnswer(model)
                val message = messages(model).last()
                assertEquals("complete", message.status)
                assertEquals(listOf(CloudGenerationStage.APP_FILE), script.calls.map { it.generationStage })
                val dialogue = AppFilePrompt.load(fixture.context).dialogue
                assertTrue(script.calls.single().turns.single().text.startsWith("User request: $SCREEN_REQUEST\n$dialogue$EARLY_BRIEF"))
                robot.waitUntil { model.stageToolId != null }
                assertEquals(message.toolId, model.stageToolId)
            }
        }
    }

    /** Plan D, Db1, review focus 1: a phone action by voice stays a phone plan that waits for a tap, also when the screen kind is offered. */
    @Test fun timerByVoiceIsStillAPlan() = withPlanStep(fixture.context, AiProvider.OPENAI, true) {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence(TIMER_REQUEST, "таймер"))
        fixture.provider.agentProposal = """{"steps":[{"function":"clock.setTimer","args":{"seconds":600}}]}"""
        install(chat = routing(routed))
        live { _, model ->
            val plan = proposed(model, TIMER_REQUEST, "d1", 100)
            assertTrue(routed.single().voiceScreen)
            assertEquals(AgentPhase.REVIEW, plan.phase)
            assertNull(messages(model).last().toolId)
            assertEquals(listOf("d1" to onScreen(AgentPhase.REVIEW)), commentary())
        }
    }

    /** Plan D, Db1, ruling OD-D4: a spoken request with the screen kind gets no course decision, so the mode goes on. */
    @Test fun courseRequestByVoiceKeepsTheMode() = spokenCourse(planStep = true)

    /** Ruling OD-D4: a spoken request with no screen kind (the plan step is off) also gets no course decision. */
    @Test fun courseRequestByVoiceWithThePlanStepOffKeepsTheMode() = spokenCourse(planStep = false)

    private fun spokenCourse(planStep: Boolean) = withPlanStep(fixture.context, AiProvider.OPENAI, planStep) {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                awaitEarlyCancel(request)
                if (request.chatDecision) routed += request
                // The routing call offers the course decision only when the request allows it.
                emit(if (request.allowCourseDecision) CloudEvent.RoundComplete("", false, MessageProvenance.CLEAN, courseTopic = "Испанский язык")
                    else CloudEvent.RoundComplete(chatDecision("answer", "Fixture response"), false))
            }
        })
        live { _, model ->
            socket.say("Научи меня испанскому языку", "d1", 100)
            robot.waitUntil { commentary().isNotEmpty() || !model.liveVoice.active }
            assertEquals(planStep, routed.single().voiceScreen)
            assertFalse(routed.single().allowCourseDecision)
            assertTrue(model.liveVoice.active)
            assertNull(model.courseSetup)
        }
    }

    /** Plan D, Db1, review focus 4: the first hand-off of a press carries the screen, so it gets no screen kind. A later one does. */
    @Test fun noScreenKindWithAScreenshot() = withPlanStep(fixture.context, AiProvider.OPENAI, true) {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        install(chat = routing(routed))
        withScreenshot { press ->
            live(press = press) { _, model ->
                socket.say("Что на экране?", "d1", 100)
                robot.waitUntil { commentary().size == 1 }
                val first = routed.single()
                assertNotNull(first.screenContext)
                assertFalse(first.voiceScreen)
                socket.say("Как работает сердце", "d2", 3_000)
                robot.waitUntil { commentary().size == 2 }
                assertTrue(routed.last().voiceScreen)
                deleteScreenshots(model)
            }
        }
    }

    /** Plan D, Db4, review focus 4: the hand-off of a press with a screenshot starts no early plan, so the screenshot reaches no plan call. */
    @Test fun noEarlyPlanWithAScreenshot() = withScreenshot { press ->
        early(StageProvider(), press = press) { _, model, provider, phases ->
            socket.say("Что на экране?", "d1", 100)
            robot.waitUntil { commentary().size == 1 }
            assertNotNull(provider.calls.single().first.screenContext)
            assertTrue(phases.isEmpty())
            deleteScreenshots(model)
        }
    }

    /** Plan D, Db4, review focus 4: with the plan step off, a spoken request starts no plan call beside its routing call. */
    @Test fun noEarlyPlanWhenTheSwitchIsOff() = early(StageProvider(), planStep = false) { _, _, provider, phases ->
        socket.say("Какая погода", "d1", 100)
        robot.waitUntil { commentary().size == 1 }
        assertFalse(provider.calls.single().first.voiceScreen)
        assertTrue(phases.isEmpty())
    }

    /** Plan D, Db4, review focus 4: a typed turn of the voice mode starts no plan call beside its routing call. */
    @Test fun noEarlyPlanForATypedTurn() = early(StageProvider()) { scenario, model, provider, phases ->
        typedThinking(scenario, model, "Какая погода")
        assertFalse(provider.calls.single().first.voiceScreen)
        assertTrue(phases.isEmpty())
    }

    /** Plan D, Db4: the plan call of a spoken request starts while its routing call waits. */
    @Test fun theVoicePlanStartsBesideTheRouting() = early(StageProvider(routing = CompletableDeferred())) { _, model, provider, phases ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        robot.waitUntil(30_000) { provider.planCalls.isNotEmpty() }
        assertEquals(listOf(AppFileNames.EARLY_PLAN_START), phases)
        provider.routing.complete(Unit)
        robot.waitUntil(60_000) { model.stageToolId != null }
    }

    /** Plan D, Db4: a screen uses that plan call. One plan call in all, marked used, and its app on the stage. */
    @Test fun aScreenByVoiceUsesTheEarlyPlan() = early(StageProvider()) { _, model, provider, phases ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        robot.waitUntil(60_000) { model.stageToolId != null }
        assertEquals(1, provider.planCalls.size)
        assertEquals(messages(model).last().toolId, model.stageToolId)
        assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_USED), phases)
    }

    /** Plan D, Db4: an answer stops the plan call beside its routing call. The voice says the answer, and no app comes. */
    @Test fun anAnswerCancelsTheEarlyPlan() = early(StageProvider(routing = CompletableDeferred())) { _, model, provider, phases ->
        socket.say("Какая погода", "d1", 100)
        robot.waitUntil(30_000) { provider.planCalls.isNotEmpty() }
        provider.routing.complete(Unit)
        robot.waitUntil { commentary().isNotEmpty() }
        assertTrue(runCatching { provider.planCalls.single().second.check() }.isFailure)
        assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_CANCELED), phases)
        assertNull(messages(model).last().toolId)
        assertEquals(listOf("d1" to "${MARK}Fixture response."), commentary())
    }

    /** Plan D, Db4: a stop while the routing call and the plan call wait stops both, and no app comes when they could answer. */
    @Test fun aStopCancelsBothCalls() =
        early(StageProvider(plans = CompletableDeferred(), routing = CompletableDeferred())) { scenario, model, provider, phases ->
            socket.say(SCREEN_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { provider.planCalls.isNotEmpty() && provider.calls.size == 2 }
            // No idle wait: frames run without a pause during the generation, so on a slow emulator an idle wait can pass the 20 s first-text limit.
            robot.instrumentation.runOnMainSync { model.cancelRequest() }
            assertTrue(provider.calls.all { (_, session) -> runCatching { session.check() }.isFailure })
            assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_CANCELED), phases)
            provider.routing.complete(Unit)
            provider.plans.complete(Unit)
            robot.awaitFrames(5)
            assertEquals("cancelled", messages(model).last().status)
            assertNull(messages(model).last().toolId)
            assertNull(model.stageToolId)
            assertEquals(2, provider.calls.size)
        }

    /** Plan D, Db4: each early plan gets one end mark. A stop while the screen waits for the plan call that it used stops that call with no second mark. */
    @Test fun aStopAfterTheUseKeepsOneEndMark() = early(StageProvider(plans = CompletableDeferred())) { scenario, model, provider, phases ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        // The plan call starts after the template call and its compile.
        robot.waitUntil(60_000) {
            provider.planCalls.isNotEmpty() && AppFileNames.EARLY_PLAN_USED in phases && messages(model).last().status == "generating"
        }
        // No idle wait: frames run without a pause during the generation, so on a slow emulator an idle wait can pass the 20 s first-text limit.
        robot.instrumentation.runOnMainSync { model.cancelRequest() }
        assertTrue(runCatching { provider.planCalls.single().second.check() }.isFailure)
        provider.plans.complete(Unit)
        robot.awaitFrames(5)
        assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_USED), phases)
        assertEquals("cancelled", messages(model).last().status)
        assertNull(model.stageToolId)
    }

    /** Plan D, Db4: each early plan gets one end mark. A plan call that ended before the answer of its request is marked canceled. */
    @Test fun anEndedEarlyPlanOfAnAnswerIsMarkedCanceled() {
        val routing = CompletableDeferred<Unit>()
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))))
        early(object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                if (answerNoTemplate(request, emit)) return
                if (request.generationStage != null) return script.respond(key, request, session, emit)
                routing.await()
                emit(CloudEvent.RoundComplete(chatDecision("answer", "Fixture response"), false))
            }
        }) { scenario, model, _, phases ->
            val compiled = CompletableDeferred<Unit>()
            scenario.onActivity {
                val marks = model.tools.generationTraceObserver
                // The template call has its own compile before the plan call starts, so only a compile after the plan call start counts.
                var planned = false
                model.tools.generationTraceObserver = { event ->
                    marks?.invoke(event)
                    val name = (event as? ToolGenerationTraceEvent.Phase)?.name
                    if (name == AppFileNames.PLAN_CALL_START) planned = true
                    if (planned && name == AppFileNames.COMPILE) compiled.complete(Unit)
                }
            }
            socket.say("Какая погода", "d1", 100)
            robot.waitUntil(60_000) { compiled.isCompleted }
            // The outcome follows the compile with no other step, so the plan call has ended before the routing call answers.
            robot.awaitFrames(5)
            routing.complete(Unit)
            robot.waitUntil(60_000) { commentary().isNotEmpty() }
            assertEquals(1, script.calls.size)
            assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_CANCELED), phases)
            assertNull(messages(model).last().toolId)
            assertEquals(listOf("d1" to "${MARK}Fixture response."), commentary())
        }
    }

    /** Plan D, Db4, ruling OD-4: with a screen on the stage, a change request starts no early plan and makes only its change call. */
    @Test fun aRefineDoesNotUseTheEarlyPlan() = afterAScreen(CHANGE_REQUEST, Scripted.Text(CALC_CHANGE)) { _, provider, phases ->
        assertTrue(phases.isEmpty())
        assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE), provider.script.calls.map { it.generationStage })
    }

    /** Plan D, Db4, ruling OD-4: with a screen on the stage, a spoken press starts no early plan and makes no plan call. */
    @Test fun aPressDoesNotUseTheEarlyPlan() = afterAScreen(PRESS_REQUEST, Scripted.Text(CALC_CHANGE)) { _, provider, phases ->
        assertTrue(phases.isEmpty())
        assertEquals(listOf(CloudGenerationStage.APP_FILE), provider.script.calls.map { it.generationStage })
    }

    /** Plan D, Db4, ruling OD-4: with a screen on the stage, a new screen starts no early plan. Its own plan call has the brief and the dialogue text. */
    @Test fun noEarlyPlanWhileAScreenShows() = afterAScreen(SCREEN_REQUEST, Scripted.Text(appFilePlan("calc"))) { model, provider, phases ->
        assertTrue(phases.isEmpty())
        assertNotNull(messages(model).last().toolId)
        val dialogue = AppFilePrompt.load(fixture.context).dialogue
        assertTrue(provider.script.calls.last().turns.single().text.startsWith("User request: $SCREEN_REQUEST\n$dialogue\nWidget brief: $SCREEN_BRIEF"))
    }

    /** Plan D, Db4: an early plan call with a provider error makes its screen fall back with no error, and the next early plan still runs. */
    @Test fun anEarlyPlanWithAProviderErrorFallsBackSilently() =
        early(StageProvider(script = AgentScriptProvider(listOf(Scripted.Fails("network"), Scripted.Text(appFilePlan("calc")))))) { _, model, provider, phases ->
            socket.say(SCREEN_REQUEST, "d1", 100)
            waitForTheAnswer(model)
            assertSilentFallback(model)
            assertNull(model.stageToolId)
            // The failed call ended no work of the controller: the early plan of the next screen request runs on the same scope.
            socket.say(SCREEN_REQUEST, "d2", 3_000)
            robot.waitUntil(60_000) { model.stageToolId != null }
            assertEquals(List(2) { CloudGenerationStage.APP_FILE }, provider.script.calls.map { it.generationStage })
            assertEquals(List(2) { listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_USED) }.flatten(), phases)
            robot.awaitFrames(5)
            assertEquals(listOf("d1" to SCREEN_ANSWER, "d2" to SCREEN_ANSWER), commentary())
        }

    /**
     * Plan D, Db5: a screen that needs fresh facts stops the early plan at the first search. Its own plan call starts after the routing call,
     * with the found facts and the dialogue text, and the voice says the grounded answer once, before the app comes.
     */
    @Test fun aScreenWithFreshFactsSearchesBeforeThePlan() {
        val earlySession = CompletableDeferred<CloudSession>()
        val stoppedAtSearch = CopyOnWriteArrayList<Boolean>()
        val plans = CompletableDeferred<Unit>()
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))))
        early(object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                if (answerNoTemplate(request, emit)) return
                if (request.generationStage != null) {
                    if (EARLY_BRIEF in request.turns.last().text) { earlySession.complete(session); awaitCancellation() }
                    plans.await()
                    return script.respond(key, request, session, emit)
                }
                val early = earlySession.await()
                emit(CloudEvent.Search("searching"))
                // An event reaches the request before emit returns, so this reads the early plan after the search and before the decision.
                stoppedAtSearch += runCatching { early.check() }.isFailure
                emit(CloudEvent.Search("found", listOf(FRESH_SOURCE)))
                emit(CloudEvent.RoundComplete(JSONObject(chatDecision("screen", FRESH_TEXT, SCREEN_BRIEF)).put("search", "required").toString(), false))
            }
        }) { _, model, _, phases ->
            socket.say(SCREEN_REQUEST, "d1", 100)
            robot.waitUntil(60_000) { commentary().isNotEmpty() }
            assertEquals(listOf(true), stoppedAtSearch)
            assertEquals(listOf(AppFileNames.EARLY_PLAN_START, AppFileNames.EARLY_PLAN_CANCELED), phases)
            assertTrue(script.calls.isEmpty())
            plans.complete(Unit)
            robot.waitUntil(60_000) { model.stageToolId != null }
            assertEquals(messages(model).last().toolId, model.stageToolId)
            val dialogue = AppFilePrompt.load(fixture.context).dialogue
            val input = script.calls.single().turns.single().text
            assertTrue(input.startsWith("User request: $SCREEN_REQUEST\n$dialogue\nWidget brief: $SCREEN_BRIEF\n"))
            assertTrue("\nReply excerpt: $FRESH_TEXT" in input)
            assertTrue("\nSource [1] excerpt: ${FRESH_SOURCE.title}\n${FRESH_SOURCE.summary}" in input)
            robot.awaitFrames(5)
            assertEquals(listOf("d1" to "$MARK$FRESH_TEXT"), commentary())
        }
    }

    /**
     * Plan D, Db2: the voice says the answer of a screen when the routing call ends, before its plan call ends. The gate holds that plan call,
     * which started beside the routing call. The app goes to the stage with no line.
     */
    @Test fun aScreenSpeaksTheAnswerBeforeTheScreen() = gatedRequest { _, model, gate ->
        robot.awaitFrames(5)
        assertEquals(listOf("d1" to SCREEN_ANSWER), commentary())
        gate.complete(Unit)
        robot.waitUntil(60_000) { model.stageToolId != null }
        assertEquals(messages(model).last().toolId, model.stageToolId)
        robot.awaitFrames(5)
        assertEquals(listOf("d1" to SCREEN_ANSWER), commentary())
    }

    /**
     * Plan D, Db2, ruling FX-4: a screen that the person did not ask to see (show false) and whose plan and repair have faults makes only
     * those plan calls, keeps the stage, shows no error, and the voice says only the answer. The release log has one line for it (ruling FX-9).
     */
    @Test fun aFallbackScreenRunsNoLoopAndStaysSilent() {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc")), Scripted.Text(BROKEN_PLAN)))
        onStage(script = script) { _, model, app ->
            val before = messages(model).size
            socket.say(SCREEN_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            assertSilentFallback(model)
            assertEquals(List(3) { CloudGenerationStage.APP_FILE }, script.calls.map { it.generationStage })
            robot.waitUntil { commentary().any { it.first == "d2" } }
            robot.awaitFrames(5)
            assertEquals(listOf("d2" to SCREEN_ANSWER), commentary().filter { it.first == "d2" })
            assertEquals(app, model.stageToolId)
            assertTrue(model.liveVoice.active)
            assertBuilds(model, fallback("screen", "faults", kind = "screen"))
        }
    }

    /**
     * Ruling FX-4, which reverses OD-5: a screen that the person asked to see, whose plan and repair have faults, goes on to the full
     * generation of a new app. The voice says the answer, then the waiting line, and the new app comes to the stage with no more line.
     */
    @Test fun aFallbackOfAShowRequestGetsTheFullGeneration() =
        fullGeneration(SCREEN_REQUEST, List(2) { Scripted.Text(BROKEN_PLAN) }, SCREEN_ANSWER, FULL_WAIT, show = true) { model, _, script ->
            assertEquals(List(4) { CloudGenerationStage.APP_FILE } + List(2) { CloudGenerationStage.AGENT }, script.calls.map { it.generationStage })
            // The full generation of a new topic gets the request and the brief, with no dialogue text and no plan of the old screen.
            assertTrue(script.calls[3].turns.single().text.startsWith("User request: $SCREEN_REQUEST\nWidget brief: $SCREEN_BRIEF\n"))
            assertEquals(listOf("complete", SCREEN_TEXT), messages(model).last().let { listOf(it.status, it.text) })
            assertBuilds(model, fallback("screen", "faults", kind = "screen"), PLAN_TO_LOOP)
        }

    /**
     * A screen brief that fits the routing check, which does not count the dialogue text, but whose plan prompt with that text
     * passes the generator limit. The screen falls back with no plan call and no error. The full generation then builds the app
     * from the prompt with no dialogue text, which fits (ruling FX-4).
     */
    @Test fun aScreenPromptOverTheLimitFallsBack() {
        val dialogue = AppFilePrompt.load(fixture.context).dialogue
        val brief = "b".repeat(ChatToolReply.generationBriefAllowance(SCREEN_REQUEST, emptyList(), "") - dialogue.length / 2)
        fullGeneration(SCREEN_REQUEST, emptyList(), SCREEN_ANSWER, FULL_WAIT, show = true, brief = brief) { model, _, script ->
            assertEquals(List(2) { CloudGenerationStage.APP_FILE } + List(2) { CloudGenerationStage.AGENT }, script.calls.map { it.generationStage })
            assertBuilds(model, fallback("screen", AppFileNames.PROMPT_SIZE, kind = "screen"), PLAN_TO_LOOP)
        }
    }

    /** Plan D, Db2: a stop of a screen run stays a stop. The voice says the stop after the answer, and the mode goes on. */
    @Test fun aStopOfAScreenStaysAStop() = gatedRequest(show = true) { _, model, gate ->
        // No idle wait: frames run without a pause during the generation, so on a slow emulator an idle wait can pass the 20 s first-text limit.
        robot.instrumentation.runOnMainSync { model.cancelRequest() }
        robot.waitUntil { commentary().size == 2 }
        val message = messages(model).last()
        assertEquals("cancelled", message.status)
        assertNull(message.toolId)
        assertEquals(listOf("d1" to SCREEN_ANSWER, "d1" to STOPPED), commentary())
        assertTrue(model.liveVoice.active)
        gate.complete(Unit)
        robot.awaitFrames(5)
        assertEquals(2, commentary().size)
        assertNull(model.stageToolId)
    }

    /** Plan D, Da1: the app of a hand-off fills the stage, with no card around it. */
    @Test fun stageShowsTheMiniAppOfAHandOff() = onStage { scenario, model, app ->
        assertEquals(messages(model).last().toolId, app)
        robot.waitUntil { inStage(scenario, CALC_LABEL) }
        assertFalse(inStage(scenario, robot.text(R.string.tool_open)))
    }

    /** Plan D, Da1: the stage draws the drawing of an app with its canvas host, not as a plain text. */
    @Test fun stageDrawsTheDrawingOfAHandOff() = onStage(plan = "lesson") { scenario, _, _ ->
        robot.waitUntil(30_000) { robot.composedIn(scenario, STAGE) {
            it.getOrNull(SemanticsProperties.ContentDescription)?.any { text -> text.startsWith("$ORBIT.") } == true
        } }
    }

    /** Plan D, Da1: an answer with no app leaves the app on the stage, and the voice retells the answer. */
    @Test fun aLaterAnswerKeepsTheScreen() = onStage { scenario, model, app ->
        robot.waitUntil { inStage(scenario, CALC_LABEL) }
        socket.say("Какая погода", "d2", 2_000)
        robot.waitUntil { "d2" to "${MARK}Fixture response." in commentary() }
        assertEquals(app, model.stageToolId)
        assertTrue(inStage(scenario, CALC_LABEL))
        assertFalse(inStage(scenario, "Fixture response"))
    }

    /** Plan D, Dc1: a spoken press runs the control of the shown screen as a tap does, with no plan call. Then the voice says the routing text. */
    @Test fun aSpokenPressRunsTheControl() {
        val provider = StageProvider(plan = "lesson")
        onStage(provider = provider) { _, model, app ->
            assertEquals(1, JSONObject(stored(model, app).state).getInt("lesson"))
            val before = messages(model).size
            socket.say(PRESS_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            robot.waitUntil { JSONObject(stored(model, app).state).getInt("lesson") == 2 }
            robot.waitUntil { "d2" to "$MARK$PRESS_TEXT" in commentary() }
            assertTrue(routingOf(provider, PRESS_REQUEST).shownScreen.orEmpty().startsWith(ShownScreen.PREFIX))
            assertEquals(listOf(CloudGenerationStage.APP_FILE), provider.script.calls.map { it.generationStage })
            assertEquals(listOf("complete", PRESS_TEXT, null), messages(model).last().let { listOf(it.status, it.text, it.toolId) })
            assertEquals(app, model.stageToolId)
        }
    }

    /** A spoken press of a button that the app queues as a local button runs it, and the voice says the routing text. */
    @Test fun aSpokenPressRunsALocalButton() {
        val provider = StageProvider(script = AgentScriptProvider(listOf(Scripted.Text(CHOICE))), press = "Yeşil çay seç")
        onStage(provider = provider) { _, model, app ->
            assertTrue(checkNotNull(ToolSpec.availablePersisted(stored(model, app))).canQueueLocalButtons)
            val before = messages(model).size
            socket.say(PRESS_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            assertEquals(listOf("complete", PRESS_TEXT, null), messages(model).last().let { listOf(it.status, it.text, it.toolId) })
            robot.waitUntil { JSONObject(stored(model, app).state).getString("cay") == "Yeşil çay" }
        }
    }

    /**
     * Plan "one scene", Task 6: a pointer down and up on the stage reach the session as `stageTouch(true)` and `stageTouch(false)`. The down
     * closes the microphone to GPT-Live, a touch that stays down opens it after 1000 ms, and only the end closes it again for 300 ms. The
     * report takes no event, so a tap on a control of the stage app still runs it. A touch on the strip closes nothing.
     */
    @Test fun aStageTouchReachesTheSession() =
        onStage(provider = StageProvider(script = AgentScriptProvider(listOf(Scripted.Text(CHOICE))))) { scenario, model, app ->
            robot.waitUntil { inStage(scenario, CHOICE_BUTTON) }
            val stage = robot.composedBounds(scenario, STAGE).first
            // The empty space at the bottom of the stage, under the short app.
            val space = Rect(stage.centerX(), stage.bottom - 40, stage.centerX(), stage.bottom - 40)
            val button = checkNotNull(robot.composedBoundsIn(scenario, STAGE, robot.hasText(CHOICE_BUTTON)))
            val status = checkNotNull(robot.composedBoundsIn(scenario, STRIP, robot.hasText(robot.text(R.string.live_voice_listening))))
            assertTrue("the microphone sound goes out before a touch", heard())
            robot.hold(scenario, space) { down ->
                assertFalse("a touch that is down sends no sound", heard())
                SystemClock.sleep(maxOf(0, down + 1_300 - SystemClock.uptimeMillis()))
                assertTrue("a touch that stays down opens the microphone after 1000 ms", heard())
            }
            assertFalse("the end of the touch closes the microphone for 300 ms", heard())
            SystemClock.sleep(500)
            assertTrue("the microphone opens 300 ms after the end", heard())
            robot.hold(scenario, status) { assertTrue("a touch on the strip closes nothing", heard()) }
            assertTrue("the end of a touch on the strip closes nothing", heard())
            robot.hold(scenario, button) {}
            robot.waitUntil { JSONObject(stored(model, app).state).getString("cay") == "Yeşil çay" }
        }

    /** Gives the session one loud capture block and returns whether its append holds a sample that is not zero. */
    private fun heard() = socket.heard(audio, robot)

    /** A press of a button that the app refuses, because an operation of the apps starts as the press comes, changes nothing. */
    @Test fun aPressOfAButtonThatTheAppRefusesDoesNotRun() = pressThatTheAppRefuses("Yeşil çay seç")

    /** A press of a choice option that the app refuses, because an operation of the apps starts as the press comes, changes nothing. */
    @Test fun aPressOfAChoiceThatTheAppRefusesDoesNotRun() = pressThatTheAppRefuses("Çay türü: Yeşil çay")

    /**
     * A press of [label] while an operation of the apps starts in the same main-thread step. The stage has not drawn a new frame, so its
     * tap is still enabled, and only the refusal of the tap handler keeps the press from a change. The voice says that the press failed.
     */
    private fun pressThatTheAppRefuses(label: String) {
        // The second plan call is the generation that holds the controller busy until its cancel.
        val script = AgentScriptProvider(listOf(Scripted.Text(CHOICE), Scripted.Waits(120_000, CHOICE)))
        val busyAtPress = CopyOnWriteArrayList<Boolean>()
        var starter: Job? = null
        pressRunsNothing(StageProvider(script = script, press = label), PRESS_FAILED, before = { model ->
            robot.awaitFrames(5)
            // Main.immediate runs this collector inside the emit of the press, before the stage collector and before the next frame.
            robot.instrumentation.runOnMainSync {
                starter = model.viewModelScope.launch {
                    checkNotNull(model.livePresses).collect {
                        busyAtPress += model.tools.busy
                        model.tools.generate("Счётчик", null, null, emptyList())
                    }
                }
            }
        }) { model, app ->
            starter?.cancel()
            assertEquals(listOf(false), busyAtPress)
            assertEquals("Siyah çay", JSONObject(stored(model, app).state).getString("cay"))
            assertTrue(model.tools.busy)
            robot.instrumentation.runOnMainSync { model.tools.cancel() }
            robot.waitUntil { !model.tools.busy }
        }
    }

    /** Plan D, Dc1, review focus 2: a press of a label that the screen does not have runs nothing, and the voice says so. */
    @Test fun aPressOfAnUnknownLabelRunsNothing() = pressRunsNothing(StageProvider(plan = "lesson", press = "Удалить всё"))

    /**
     * Plan D, Dc1, review focus 2: an app that declares a capability has no control on the shown screen, because a press of its button
     * could request a device action. A press of that button runs nothing.
     */
    @Test fun aPressNeverRunsADeviceAction() =
        pressRunsNothing(StageProvider(script = AgentScriptProvider(listOf(Scripted.Text(TEA))), press = "Yeşil çay seç")) { model, app ->
            assertTrue("\"Yeşil çay seç\"" in stored(model, app).ui)
            assertEquals("Siyah çay", JSONObject(stored(model, app).state).getString("cay"))
        }

    /** A spoken press that no stage runs, because this shell does not draw the voice talk, changes nothing, and the voice says so. */
    @Test fun aPressWithNoStageDoesNotRun() =
        pressRunsNothing(StageProvider(plan = "lesson"), PRESS_FAILED, owner = Unit::class.java) { model, app ->
            assertEquals(1, JSONObject(stored(model, app).state).getInt("lesson"))
        }

    /** A spoken press while the stage app takes no tap, because another operation of the apps runs, changes nothing, and the voice says so. */
    @Test fun aPressWhileTheTapIsDisabledDoesNotRun() {
        // The second plan call is the generation that holds the controller busy until its cancel.
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("lesson")), Scripted.Waits(120_000, appFilePlan("lesson"))))
        pressRunsNothing(StageProvider(script = script), PRESS_FAILED, before = { model ->
            robot.waitUntil {
                var started = false
                // run() ignores a call while the controller is busy, so check and start in one main-thread step.
                robot.instrumentation.runOnMainSync { if (!model.tools.busy) { model.tools.generate("Счётчик", null, null, emptyList()); started = true } }
                started
            }
            robot.waitUntil { script.calls.size == 2 }
        }) { model, app ->
            assertEquals(1, JSONObject(stored(model, app).state).getInt("lesson"))
            assertTrue(model.tools.busy)
            robot.instrumentation.runOnMainSync { model.tools.cancel() }
            robot.waitUntil { !model.tools.busy }
        }
    }

    /** A press that a stage takes but does not answer in time changes nothing, the voice says so, and a later answer runs no tap. */
    @Test fun aPressWithNoAnswerDoesNotRun() {
        val taken = CopyOnWriteArrayList<VoicePress>()
        var stage: Job? = null
        // This shell draws no stage, so the only collector is one that takes each press and never answers, as a stage with no frame.
        pressRunsNothing(StageProvider(plan = "lesson"), PRESS_FAILED, owner = Unit::class.java, before = { model ->
            robot.instrumentation.runOnMainSync { stage = model.viewModelScope.launch { checkNotNull(model.livePresses).collect { taken += it } } }
        }) { model, app ->
            stage?.cancel()
            assertEquals(1, JSONObject(stored(model, app).state).getInt("lesson"))
            assertFalse(taken.single().ran.complete(true))
        }
    }

    /** Plan D, Dc1: with no app on the stage, the routing call gets no shown screen, so it cannot offer a press. */
    @Test fun noPressWithoutAShownScreen() = early(StageProvider()) { _, _, provider, _ ->
        socket.say("Какая погода", "d1", 100)
        robot.waitUntil { commentary().size == 1 }
        val routing = routingOf(provider, "Какая погода")
        assertTrue(routing.voiceScreen)
        assertNull(routing.shownScreen)
    }

    /** Plan D, Dc1, review focus 3: the screen of a stage app that the person deleted goes to no routing call, and the stage shows the character. */
    @Test fun aDeletedStageToolIsNotSent() {
        val provider = StageProvider()
        onStage(provider = provider) { scenario, model, app ->
            val tool = stored(model, app)
            scenario.onActivity { model.viewModelScope.launch { model.tools.delete(model.tools.prepareDeletion(tool)) } }
            robot.waitUntil { model.tools.tools.none { it.id == app } }
            assertNull(model.stageToolId)
            robot.waitUntil { robot.composedIn(scenario, STAGE) { it.getOrNull(SemanticsProperties.TestTag) == CHARACTER } }
            val before = messages(model).size
            socket.say("Какая погода", "d2", 2_000)
            waitForTheAnswer(model, before)
            val routing = routingOf(provider, "Какая погода")
            assertTrue(routing.voiceScreen)
            assertNull(routing.shownScreen)
        }
    }

    /** Plan D, Dc2: a spoken change edits the stage app by lines. The voice speaks only when the changed screen is there. */
    @Test fun aSpokenChangeChangesTheShownScreen() {
        val changes = CompletableDeferred<Unit>()
        val provider = StageProvider(changes = changes,
            script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("lesson")), Scripted.Text(LESSON_CHANGE))))
        onStage(provider = provider) { _, model, app ->
            val before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            robot.waitUntil(60_000) { provider.calls.any { it.first.generationStage == CloudGenerationStage.APP_FILE_CHANGE } }
            robot.awaitFrames(5)
            assertTrue(commentary().none { it.first == "d2" })
            changes.complete(Unit)
            waitForTheAnswer(model, before)
            robot.waitUntil { "d2" to CHANGED in commentary() }
            assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE), provider.script.calls.map { it.generationStage })
            assertEquals(listOf(app, 2), messages(model).last().let { listOf(it.toolId, it.toolRevision) })
            // The controller reads its list again after the commit, and the stage shows the new revision from that list.
            robot.waitUntil { stored(model, app).revision == 2 }
            assertTrue("Медленный круг" in stored(model, app).ui)
            assertEquals(app, model.stageToolId)
            robot.awaitFrames(5)
            assertEquals(listOf("d2" to CHANGED), commentary().filter { it.first == "d2" })
        }
    }

    /**
     * Rulings FX-4 and FX-5: the change, its new screen, and the full generation all give no app. The voice says the waiting line, then
     * the reason group and the hint. The message keeps the reason code, and the stage and the store keep the old app.
     */
    @Test fun aChangeWhoseFullGenerationFailsSaysTheReason() {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + List(2) { Scripted.Text(BROKEN_CHANGE) } +
            List(2) { Scripted.Text(BROKEN_PLAN) } + Scripted.Text(OUTSIDE) + Scripted.Fails("provider"))
        onStage(script = script) { _, model, app ->
            val record = stored(model, app)
            val before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            robot.waitUntil { commentary().count { it.first == "d2" } == 2 }
            // The change, its repair, the plan of the new screen, its repair, the plan step of the full generation, and its loop call.
            assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE) + List(4) { CloudGenerationStage.APP_FILE } +
                CloudGenerationStage.AGENT, script.calls.map { it.generationStage })
            assertEquals(listOf("error", "provider", null), messages(model).last().let { listOf(it.status, it.errorCode, it.toolId) })
            assertEquals(listOf(app), model.tools.tools.map { it.id })
            assertEquals(listOf(record.revision, record.state), stored(model, app).let { listOf(it.revision, it.state) })
            assertEquals(app, model.stageToolId)
            robot.awaitFrames(5)
            assertEquals(listOf("d2" to FULL_WAIT, "d2" to FULL_NO_ANSWER), commentary().filter { it.first == "d2" })
            assertBuilds(model, fallback("change", "change:faults"), fallback("screen", "faults"), PLAN_TO_LOOP,
                "kind=refine step=full outcome=failed code=provider error=${CloudFailure::class.java.name}")
        }
    }

    /**
     * The owner's T2 (ruling FX-4): motion by itself, which the kit cannot give. The change and its new screen both reply outside. The full
     * generation gets the request, the brief, and the plan of the old screen, and builds a new app. Each fast build writes one line of the
     * release log, and the line of the change names the reason behind it (ruling FX-9).
     */
    @Test fun theOwnersT2GoesOnToTheFullGeneration() =
        fullGeneration(T2_REQUEST, List(2) { Scripted.Text(OUTSIDE) }, FULL_WAIT, CHANGED) { model, _, script ->
            assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE) + List(2) { CloudGenerationStage.APP_FILE } +
                List(2) { CloudGenerationStage.AGENT }, script.calls.map { it.generationStage })
            assertTrue(script.calls[3].turns.single().text.startsWith("User request: $T2_REQUEST\nWidget brief: $HALF_BRIEF$SHOWN_CALC\n"))
            assertBuilds(model, fallback("change", "change:outside"), fallback("screen", "outside"), PLAN_TO_LOOP)
        }

    /** The owner's T8 (ruling FX-4): a full replace. The change replies outside, and its new screen has faults after its repair. */
    @Test fun theOwnersT8GoesOnToTheFullGeneration() =
        fullGeneration(T8_REQUEST, listOf(Scripted.Text("outside(\"other\")")) + List(2) { Scripted.Text(BROKEN_PLAN) }, FULL_WAIT, CHANGED) { model, _, script ->
            assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE) + List(3) { CloudGenerationStage.APP_FILE } +
                List(2) { CloudGenerationStage.AGENT }, script.calls.map { it.generationStage })
            assertBuilds(model, fallback("change", "change:outside"), fallback("screen", "faults"), PLAN_TO_LOOP)
        }

    /**
     * The owner's T10 (ruling FX-4): a replace with all the found facts, after a web search. The change has faults after its repair, and its
     * new screen replies outside. The full generation gets the sources and the plan of the old screen, and the message keeps its sources.
     */
    @Test fun theOwnersT10WithSourcesGoesOnToTheFullGeneration() =
        fullGeneration(T10_REQUEST, List(2) { Scripted.Text(BROKEN_CHANGE) } + Scripted.Text(OUTSIDE), FULL_WAIT, CHANGED) { model, _, script ->
            assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE) + List(3) { CloudGenerationStage.APP_FILE } +
                List(2) { CloudGenerationStage.AGENT }, script.calls.map { it.generationStage })
            val full = script.calls[4].turns.single().text
            assertTrue(full.startsWith("User request: $T10_REQUEST\nWidget brief: $HALF_BRIEF$SHOWN_CALC\nSources "))
            assertTrue("\nSource [1] excerpt: ${FRESH_SOURCE.title}\n${FRESH_SOURCE.summary}" in full)
            assertEquals(listOf(FRESH_SOURCE.url), messages(model).last().sources.map { it.url })
            assertBuilds(model, fallback("change", "change:faults"), fallback("screen", "outside"), PLAN_TO_LOOP)
        }

    /** Ruling FX-4: a stop during the full generation ends its hand-off. The voice says the stop after the waiting line, and nothing comes later. */
    @Test fun aStopDuringTheFullGenerationEndsTheHandOff() {
        val full = CompletableDeferred<Unit>()
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + List(3) { Scripted.Text(OUTSIDE) } + LOOP)
        val provider = StageProvider(script = script, hold = 3 to full)
        onStage(provider = provider) { _, model, app ->
            val before = messages(model).size
            socket.say(T2_REQUEST, "d2", 2_000)
            robot.waitUntil(60_000) { "d2" to FULL_WAIT in commentary() }
            robot.waitUntil { provider.holding.isCompleted }
            // No idle wait: frames run without a pause during the generation, so on a slow emulator an idle wait can pass the 20 s first-text limit.
            robot.instrumentation.runOnMainSync { model.cancelRequest() }
            waitForTheAnswer(model, before)
            assertEquals(listOf("cancelled", null), messages(model).last().let { listOf(it.status, it.toolId) })
            robot.waitUntil { commentary().count { it.first == "d2" } == 2 }
            full.complete(Unit)
            robot.waitUntil { !model.tools.busy }
            robot.awaitFrames(5)
            assertEquals(listOf("d2" to FULL_WAIT, "d2" to STOPPED), commentary().filter { it.first == "d2" })
            assertEquals(3, script.calls.size)
            assertEquals(listOf(app), model.tools.tools.map { it.id })
            assertEquals(app, model.stageToolId)
            assertTrue(model.liveVoice.active)
            // A stop is no failure, so the release log has only the lines of the two fast builds.
            assertBuilds(model, fallback("change", "change:outside"), fallback("screen", "outside"))
        }
    }

    /**
     * Ruling FX-4: the end of the voice mode ends the hand-off of a full generation. The request runs to its end, as each hand-off does,
     * and a later session gets no line of it and no stage.
     */
    @Test fun theEndOfTheModeEndsTheHandOffOfTheFullGeneration() {
        val gate = CompletableDeferred<Unit>()
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + List(3) { Scripted.Text(OUTSIDE) } + LOOP)
        // The new screen of the change waits, so that the mode ends and starts again before the full generation.
        val provider = StageProvider(script = script, hold = 2 to gate)
        onStage(provider = provider) { scenario, model, app ->
            val record = stored(model, app)
            val before = messages(model).size
            socket.say(T2_REQUEST, "d2", 2_000)
            robot.waitUntil(60_000) { script.calls.size == 2 }
            robot.waitUntil { provider.holding.isCompleted }
            // No idle wait: frames run without a pause during the generation, so on a slow emulator an idle wait can pass the 20 s first-text limit.
            robot.instrumentation.runOnMainSync { model.endLiveVoice() }
            robot.waitUntil { !model.liveVoice.active }
            restart(scenario, model)
            gate.complete(Unit)
            waitForTheAnswer(model, before)
            val fresh = checkNotNull(messages(model).last().toolId)
            assertNotEquals(app, fresh)
            robot.waitUntil { !model.tools.busy }
            robot.awaitFrames(5)
            assertEquals("complete", messages(model).last().status)
            assertTrue(commentary().none { it.first == "d2" })
            assertNull(model.stageToolId)
            assertTrue(model.liveVoice.active)
            assertEquals(listOf(record.revision, record.state), stored(model, app).let { listOf(it.revision, it.state) })
            assertBuilds(model, fallback("change", "change:outside"), fallback("screen", "outside"), PLAN_TO_LOOP)
        }
    }

    /**
     * Ruling FX-10 (the owner's R1): an exception that is not a CloudFailure, here the base check of a change, shows a Russian text with
     * the code internal, and the voice says it. The release log names its class and no message (ruling FX-9).
     */
    @Test fun anUnexpectedFailureIsInternal() =
        onStage(provider = StageProvider(fault = IllegalStateException("The mini-app changed. Request the change again."))) { _, model, app ->
            val before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            assertEquals(listOf("error", "internal", APP_INTERNAL), messages(model).last().let { listOf(it.status, it.errorCode, it.error) })
            robot.waitUntil { "d2" to LiveVoiceBridge.FAILED + APP_INTERNAL in commentary() }
            assertEquals(app, model.stageToolId)
            assertBuilds(model, "kind=refine step=change outcome=failed code=none error=${IllegalStateException::class.java.name}")
        }

    /**
     * Ruling FX-9: a typed change that the kit cannot make writes one release log line where it leaves the change step, with the reason
     * behind it. The route of the app file knows the app, not the decision kind.
     */
    @Test fun aTypedChangeLogsItsFallback() {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + List(2) { Scripted.Text(BROKEN_CHANGE) } + LOOP)
        onStage(script = script) { scenario, model, app ->
            val before = messages(model).size
            scenario.onActivity { model.submitDraft(Draft(CHANGE_REQUEST), search = false) }
            waitForTheAnswer(model, before)
            val line = "op=$app kind=none step=change outcome=fallback:change:faults code=none error=none"
            robot.waitUntil { robot.shell("logcat -d -s AlphyGeneration").lines().any { it.trimEnd().endsWith(line) } }
        }
    }

    /** Plan D, Dc2, review focus 5: a change by lines keeps the value that the person set on the slider of the stage app. */
    @Test fun aChangeKeepsTheSliderValue() {
        val provider = StageProvider(script = AgentScriptProvider(listOf(Scripted.Text(VOLUME), Scripted.Text(VOLUME_HALF))))
        onStage(provider = provider) { scenario, model, app ->
            // The progress action of the slider on the stage, not of its card in the chat below, goes through its live input as a drag does.
            // A share of 0.75 is exact in a float, so the value is 60 and not a number near it. An action before the live input of the
            // stage is ready changes nothing, so the action repeats until the label shows the value.
            robot.waitUntil {
                robot.composedIn(scenario, STAGE) { config ->
                    config.getOrNull(SemanticsProperties.ContentDescription)?.contains(VOLUME_LABEL) == true &&
                        config.getOrNull(SemanticsActions.SetProgress)?.action?.invoke(0.75f) == true
                }
                inStage(scenario, "$VOLUME_LABEL: 60")
            }
            robot.waitUntil(30_000) { JSONObject(stored(model, app).state).optInt("level") == 60 }
            val before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            robot.waitUntil { stored(model, app).revision == 2 }
            val changed = stored(model, app)
            assertEquals(60, JSONObject(changed.state).getInt("level"))
            assertEquals("30", JSONObject(changed.state).getJSONObject("d").getString("half_text"))
        }
    }

    /** Plan D, Dc2, review focus 5: a change that the kit cannot make becomes a new screen. The old app stays as it was in the store. */
    @Test fun aFailedChangeBuildsANewScreenAndKeepsTheOld() = failedChange(Scripted.Text(appFilePlan("lesson")), CHANGED) { model, app, script ->
        val fresh = checkNotNull(messages(model).last().toolId)
        assertNotEquals(app, fresh)
        robot.waitUntil { model.stageToolId == fresh }
        assertEquals(listOf(CloudGenerationStage.APP_FILE, CloudGenerationStage.APP_FILE_CHANGE, CloudGenerationStage.APP_FILE,
            CloudGenerationStage.APP_FILE), script.calls.map { it.generationStage })
        // Ruling OD-5: the new screen gets the plan prompt of a screen, with the dialogue text. Ruling FX-3: it also gets the plan of the
        // old screen as one untrusted line after the brief.
        val dialogue = AppFilePrompt.load(fixture.context).dialogue
        assertTrue(script.calls.last().turns.single().text.startsWith("User request: $CHANGE_REQUEST\n$dialogue\nWidget brief: $HALF_BRIEF$SHOWN_CALC\n"))
        assertBuilds(model, fallback("change", "change:faults"))
    }

    /**
     * Plan D, Dc2, review focus 3: a spoken change edits the stage app only. A later app of the same chat that is not on the stage
     * stays the same. With two apps in the chat, the typed refine path has no target and asks which app to change.
     */
    @Test fun aChangeTargetsOnlyTheStageScreen() {
        val calc = Scripted.Text(appFilePlan("calc"))
        val provider = StageProvider(script = AgentScriptProvider(listOf(calc, calc, Scripted.Text(CALC_CHANGE))))
        onStage(provider = provider) { scenario, model, app ->
            var before = messages(model).size
            scenario.onActivity { model.submitDraft(Draft(APP_REQUEST), search = false) }
            waitForTheAnswer(model, before)
            val other = checkNotNull(messages(model).last().toolId)
            robot.waitUntil { model.tools.tools.any { it.id == other } }
            assertEquals(app, model.stageToolId)
            val record = stored(model, other)
            before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            assertEquals(listOf(app, 2), messages(model).last().let { listOf(it.toolId, it.toolRevision) })
            robot.waitUntil { stored(model, app).revision == 2 }
            assertEquals(listOf(record.revision, record.state), stored(model, other).let { listOf(it.revision, it.state) })
            assertEquals(app, model.stageToolId)
        }
    }

    /** Plan D, Dc2: a new topic while a screen shows makes a new screen, and the stage shows it. */
    @Test fun aNewTopicMakesANewScreen() =
        onStage(script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc")), Scripted.Text(appFilePlan("lesson"))))) { _, model, app ->
            val before = messages(model).size
            socket.say(SCREEN_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            val fresh = checkNotNull(messages(model).last().toolId)
            assertNotEquals(app, fresh)
            robot.waitUntil { model.stageToolId == fresh }
        }

    /**
     * A new drawing app takes the stage while the card of the old drawing app stays in the chat under the voice layer (live check
     * `pendulum`, step 2). The new app draws on the stage, so a card under the layer holds no drawing slot. The end of the voice mode
     * brings the chat cards back with a drawing and no stopped line.
     */
    @Test fun aNewDrawingOnTheStageDrawsWhileTheOldCardIsUnderTheLayer() =
        onStage(script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("lesson")), Scripted.Text(appFilePlan("shapes"))))) { scenario, model, app ->
            robot.waitUntil(15_000) { drew(scenario, STAGE, LESSON_DRAWING) }
            val before = messages(model).size
            socket.say(SCREEN_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            val fresh = checkNotNull(messages(model).last().toolId)
            assertNotEquals(app, fresh)
            robot.waitUntil { model.stageToolId == fresh }
            val end = SystemClock.uptimeMillis() + 15_000
            var drawn = false
            while (!drawn && SystemClock.uptimeMillis() < end) { drawn = drew(scenario, STAGE, SHAPES_DRAWING); SystemClock.sleep(50) }
            val waits = robot.shell("logcat -d -s AlphyGeneration").lines().count { it.endsWith("surface CloudFailure javascript_busy wait") }
            assertTrue("the new app drew on the stage: $drawn, the old card draws in the chat under the layer: " +
                "${drew(scenario, "chat", LESSON_DRAWING)}, busy waits in the log: $waits", drawn)
            scenario.onActivity { model.endLiveVoice() }
            robot.waitUntil { !robot.composed(scenario, "live_voice_layer") }
            robot.waitUntil(15_000) { drew(scenario, "chat", SHAPES_DRAWING) || drew(scenario, "chat", LESSON_DRAWING) }
            // The card that did not get the slot waits for it, so a stopped line would show after its first try of about 4 s.
            SystemClock.sleep(6_000)
            assertNull(robot.find(robot.text(R.string.tool_session_stopped)))
        }

    /** The stage app waits while another session holds the one drawing slot: the stage says why, and it draws when the slot frees. */
    @Test fun aStageAppThatWaitsForTheSlotSaysWhy() {
        val holder = GraphicsSession(fixture.context)
        try {
            assertEquals("OK", runBlocking { holder.open("return {state:input.state};", "{}") }.status)
            onStage(plan = "lesson") { scenario, _, _ ->
                robot.waitUntil(15_000) { inStage(scenario, robot.text(R.string.tool_session_waiting)) }
                holder.close()
                robot.waitUntil(15_000) { drew(scenario, STAGE, LESSON_DRAWING) }
                assertFalse(inStage(scenario, robot.text(R.string.tool_session_waiting)))
                assertFalse(inStage(scenario, robot.text(R.string.tool_session_stopped)))
            }
        } finally { holder.close() }
    }

    /** Plan D, Da1: the app of the stage is a stored app of the chat, so the chat shows it after the end. */
    @Test fun theStageScreenIsInTheChatAfterTheEnd() = onStage { scenario, model, app ->
        scenario.onActivity { model.endLiveVoice() }
        assertNull(model.stageToolId)
        robot.waitUntil { !robot.composed(scenario, "live_voice_layer") }
        assertTrue(messages(model).any { it.toolId == app })
        robot.waitFor(robot.text(R.string.tool_open))
    }

    /** Plan D, Da1: each start of the mode begins with an empty stage. */
    @Test fun aNewSessionStartsWithAnEmptyStage() = onStage { scenario, model, _ ->
        scenario.onActivity { model.endLiveVoice() }
        restart(scenario, model)
        assertNull(model.stageToolId)
        robot.waitUntil { robot.composedIn(scenario, STAGE) { it.getOrNull(SemanticsProperties.TestTag) == CHARACTER } }
    }

    /** Plan D, Da1: an app that a request makes after the end of the mode does not go to the stage of a later session. */
    @Test fun aRequestThatEndsAfterTheModeSetsNoStage() = gatedRequest(APP_REQUEST) { scenario, model, gate ->
        scenario.onActivity { model.endLiveVoice() }
        gate.complete(Unit)
        robot.waitUntil(60_000) { messages(model).last().toolId != null }
        val app = messages(model).last().toolId
        // The stage reads only an app of the library list, so the test waits for it there.
        robot.waitUntil { model.tools.tools.any { it.id == app } }
        assertNull(model.stageToolId)
        restart(scenario, model)
        robot.awaitFrames(5)
        assertNull(model.stageToolId)
    }

    /**
     * Stage S1 (plan of 2026-12-01): in a Russian talk on Alpha 37 the voice said the English message of a failed search. The chat and
     * the voice now say the Russian text of the failure code, and never the message.
     */
    @Test fun failureIsSpoken() {
        fixture.provider.failure = CloudFailure("search_no_usable_results", "Search returned no usable sources. Retry the search or ask without web sources.")
        install()
        live { _, model ->
            socket.say("Найди счёт вчерашнего матча", "d1", 100)
            robot.waitUntil { commentary().isNotEmpty() }
            val text = robot.text(R.string.failure_search_empty)
            assertEquals(listOf("d1" to LiveVoiceBridge.FAILED + text), commentary())
            assertEquals(listOf("error", "search_no_usable_results", text), messages(model).last().let { listOf(it.status, it.errorCode, it.error) })
        }
    }

    /** The working state is state: a reader of it alone sees a hand-off and a typed turn start and end, for example the status of the stage. */
    @Test fun theWorkingStateIsObservable() {
        val gates = List(2) { CompletableDeferred<Unit>() }
        val routed = AtomicInteger()
        install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                awaitEarlyCancel(request)
                gates[routed.getAndIncrement()].await()
                emit(CloudEvent.RoundComplete(chatDecision("answer", "Fixture response"), false))
            }
        })
        live { scenario, model ->
            val seen = CopyOnWriteArrayList<Boolean>()
            var reader: Job? = null
            scenario.onActivity { reader = model.viewModelScope.launch { snapshotFlow { model.liveVoiceWorking }.collect { seen += it } } }
            robot.waitUntil { seen.isNotEmpty() }
            socket.say("Какая погода", "d1", 100)
            robot.waitUntil { routed.get() == 1 }
            robot.awaitFrames(5)
            assertEquals(listOf(false, true), seen)
            gates[0].complete(Unit)
            robot.waitUntil { commentary().isNotEmpty() }
            robot.awaitFrames(5)
            assertEquals(listOf(false, true, false), seen)
            scenario.onActivity { model.editDraft(Draft("Привет")); model.sendLiveTyped() }
            robot.waitUntil { routed.get() == 2 }
            robot.awaitFrames(5)
            assertEquals(listOf(false, true, false, true), seen)
            gates[1].complete(Unit)
            robot.waitUntil { socket.types().contains("session.thinking.append") }
            robot.awaitFrames(5)
            assertEquals(listOf(false, true, false, true, false), seen)
            checkNotNull(reader).cancel()
        }
    }

    @Test fun twoDelegationsAnswerTheirOwnIds() {
        val gate = CompletableDeferred<Unit>()
        install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                awaitEarlyCancel(request)
                gate.await()
                val asked = checkNotNull(request.decisionContext).originalUserTurn.text
                emit(CloudEvent.RoundComplete(chatDecision("answer", "Ответ на: $asked"), false))
            }
        })
        live { _, model ->
            socket.say("Первый", "d1", 100)
            socket.say("Второй", "d2", 1000)
            robot.waitUntil { messages(model).count { it.role == "assistant" } == 2 }
            val (first, second) = messages(model).filter { it.role == "assistant" }
            assertEquals("queued", second.status)
            assertEquals(second.id, model.liveVoiceCardId)
            assertTrue(model.liveVoiceWorking)
            gate.complete(Unit)
            robot.waitUntil { commentary().size == 2 }
            assertEquals(setOf("d1" to "${MARK}Ответ на: Первый.", "d2" to "${MARK}Ответ на: Второй."), commentary().toSet())
            assertEquals(listOf(first.id, second.id), messages(model).filter { it.role == "assistant" && it.status == "complete" }.map { it.id })
            assertFalse(model.liveVoiceWorking)
        }
    }

    @Test fun connectionLossKeepsTheRunningRequest() = endKeepsTheRequest(R.string.live_voice_connection) { _, _ -> socket.closeRemote() }

    @Test fun endDoesNotCancelTheRequest() = endKeepsTheRequest(null) { scenario, model -> scenario.onActivity { model.endLiveVoice() } }

    /** Decision 20 reversed the old rule: the chat keeps a voice-only turn as a spoken pair, and the follow call reads it. */
    @Test fun smallTalkIsSavedAsSpoken() {
        install()
        live { _, model ->
            socket.emit(inputDelta("Как дела?", 100, 600))
            socket.emit(outputDelta("Хорошо, спасибо!", 800, 1500))
            robot.waitUntil { fixture.provider.follows.size == 1 }
            val saved = model.snapshot.conversations.single().messages
            assertEquals(listOf("user" to "Как дела?", "assistant" to "Хорошо, спасибо!"), saved.map { it.role to it.text })
            assertTrue(saved.all { it.spoken })
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun typedTurnGoesToTheAgentAndThinking() {
        install()
        live { scenario, model ->
            val thinking = typedThinking(scenario, model, "Привет")
            assertEquals("Привет", messages(model).first().text)
            assertEquals("complete", messages(model).last().status)
            assertEquals(messages(model).last().id, model.liveVoiceCardId)
            assertEquals("Пользователь написал: Привет. ${MARK}Fixture response.", thinking)
            assertTrue(commentary().isEmpty())
        }
    }

    /** A typed message that made an app gets its reply under the mark, as a hand-off with an app. */
    @Test fun typedAppTurnGoesUnderTheMark() = withPlanStep(fixture.context, AiProvider.OPENAI, true) {
        install(chat = StageProvider())
        live { scenario, model ->
            assertEquals("Пользователь написал: $APP_REQUEST. ${MARK}Готово.", typedThinking(scenario, model, APP_REQUEST))
        }
    }

    /**
     * Plan of 2026-11-22, decision 7: each text of Alphy goes to the voice after the mark: the start of a screen, an answer, and the
     * reply of a typed turn.
     */
    @Test fun eachTextOfAlphyGoesUnderTheMark() = gatedRequest { scenario, model, gate ->
        assertEquals(listOf("d1" to "$MARK$SCREEN_TEXT"), commentary())
        gate.complete(Unit)
        robot.waitUntil(60_000) { model.stageToolId != null }
        socket.say("Какая погода", "d2", 3_000)
        robot.waitUntil { commentary().any { it.first == "d2" } }
        assertEquals(listOf("d2" to "${MARK}Fixture response."), commentary().filter { it.first == "d2" })
        val thinking = typedThinking(scenario, model, "Привет")
        assertTrue(thinking, thinking.endsWith("${MARK}Fixture response."))
    }

    /**
     * Review Focus 4: a talk in English. The text after each mark is the English reply alone, with no host word, and the waiting line of
     * the full generation and the screen line of a plan go with no mark.
     */
    @Test fun noHostWordIsUnderTheMark() = withPlanStep(fixture.context, AiProvider.OPENAI, true) {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + List(2) { Scripted.Text(BROKEN_PLAN) } +
            Scripted.Text(OUTSIDE) + LOOP)
        val stage = StageProvider(show = true, script = script, done = "Done.", screen = "The heart is a pump.")
        // The timer request and its plan call go to the fixture provider, which makes the phone plan.
        fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence(TIMER_REQUEST, "таймер"))
        fixture.provider.agentProposal = """{"steps":[{"function":"clock.setTimer","args":{"seconds":600}}]}"""
        install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) =
                if (request.agentPlan || request.decisionContext?.originalUserTurn?.text == TIMER_REQUEST) fixture.provider.respond(key, request, session, emit)
                else stage.respond(key, request, session, emit)
        })
        live { scenario, model ->
            socket.say(APP_REQUEST, "d1", 100)
            robot.waitUntil(60_000) { model.stageToolId != null }
            val app = model.stageToolId
            val before = messages(model).size
            socket.say(SCREEN_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            robot.waitUntil(60_000) { model.stageToolId != app }
            typedThinking(scenario, model, "Hello")
            assertEquals(AgentPhase.REVIEW, proposed(model, TIMER_REQUEST, "d3", 4_000).phase)
            robot.awaitFrames(5)
            assertEquals(listOf("d1" to LiveVoiceBridge.MINI_APP_STARTED, "d1" to "${MARK}Done.", "d2" to "${MARK}The heart is a pump.",
                "d2" to FULL_WAIT, "d3" to onScreen(AgentPhase.REVIEW)), commentary())
            val texts = socket.sent.map(::JSONObject).filter { it.getString("type") in setOf("session.commentary.append", "session.thinking.append") }
                .map { it.getString("content") }
            val replies = setOf("Done.", "The heart is a pump.", "Fixture response.")
            for (text in texts.filter { MARK in it }) assertTrue(text, text.substringAfter(MARK) in replies)
            // Two hand-off texts and the typed reply.
            assertEquals(texts.toString(), 3, texts.count { MARK in it })
        }
    }

    /** Plan of 2026-11-22, decision 8: a card that waits for a permission names its button by the label on the screen. */
    @Test fun theScreenLineNamesItsButton() {
        assertNotEquals("The camera permission must be denied on the test emulator", PackageManager.PERMISSION_GRANTED,
            fixture.context.checkSelfPermission(Manifest.permission.CAMERA))
        fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Take a selfie.", "selfie"))
        fixture.provider.agentProposal = """{"steps":[{"function":"camera.capture","args":{"lens":"front"}}]}"""
        install()
        live(voiceApproval = true) { _, model ->
            assertEquals(AgentPhase.NEEDS_PERMISSION, proposed(model, "Take a selfie.", "d1", 100).phase)
            SystemClock.sleep(500)
            assertEquals(listOf("d1" to robot.text(R.string.res_action_button, robot.text(R.string.agent_permission_allow))), commentary())
        }
    }

    /** Task 3 fix round 1: the screen line names the execute button only for a plan in REVIEW, where the card shows that button. */
    @Test fun theScreenLineNamesNoButtonWhenNoneWaits() {
        val execute = fixture.context.getString(R.string.agent_execute)
        assertEquals(DETAILS, onScreen(null))
        assertEquals(DETAILS, onScreen(AgentPhase.RUNNING))
        assertTrue(onScreen(AgentPhase.REVIEW), execute in onScreen(AgentPhase.REVIEW))
    }

    /** Task 3 fix round 1: while a change of the plan runs, the card disables its execute button, so a «да» names no button. */
    @Test fun aBusyPlanNamesNoButton() = reviewed { scenario, model, review ->
        val gate = CompletableDeferred<Unit>().also { fixture.provider.gate = it }
        scenario.onActivity { model.agent.revise(review, "Use green") }
        robot.waitUntil { model.agent.busy }
        answer("да", 6_000)
        robot.waitUntil { commentary().size == 2 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d1" to DETAILS), commentary())
        gate.complete(Unit)
    }

    @Test fun editingClosesThePreviousVoiceApprovalWindow() = reviewed { _, model, review ->
        robot.click(robot.text(R.string.agent_edit))
        robot.waitFor(robot.text(R.string.agent_edit_instruction))
        answer("да", 6_000)
        assertFalse(model.agent.busy)
        assertEquals(review, model.agent.plan)
        robot.click(robot.text(R.string.res_cancel_edit))
        robot.waitFor(robot.text(R.string.agent_execute))
        answer("да", 8_000)
        assertFalse(model.agent.busy)
        assertEquals(review, model.agent.plan)
    }

    /** Plan "one scene", Task 45 (decision 21): a waiting plan card leaves the stage at a follow clear, and the chat still holds the plan. */
    @Test fun aWaitingPlanCardLeavesAtAFollowClear() = reviewed { _, model, review ->
        val execute = fixture.context.getString(R.string.agent_execute)
        robot.waitUntil { stageHasText(robot, execute) }
        fixture.provider.follow = CloudEvent.Follow("clear", "", "")
        answer("Давай о другом", 6_000)
        robot.waitUntil(10_000) { model.liveHiddenPlan == review.id }
        robot.waitUntil { !stageHasText(robot, execute) }
        assertEquals(review, model.agent.plan)
        assertTrue(messages(model).any { it.text == robot.text(R.string.agent_plan_ready) })
    }

    /** Task 45: a waiting plan card leaves the stage when a later hand-off ends with an answer. */
    @Test fun aWaitingPlanCardLeavesAtALaterHandOff() = reviewed { _, model, review ->
        val execute = fixture.context.getString(R.string.agent_execute)
        robot.waitUntil { stageHasText(robot, execute) }
        fixture.provider.devicePlanSteps = null
        fixture.provider.agentProposal = null
        socket.say("Какая погода", "d2", 6_000)
        robot.waitUntil(30_000) { commentary().any { it.first == "d2" } }
        robot.waitUntil(10_000) { model.liveHiddenPlan == review.id }
        robot.waitUntil { !stageHasText(robot, execute) }
        assertTrue(messages(model).any { it.text == robot.text(R.string.agent_plan_ready) })
    }

    /** Task 3 fix round 1: a «да» after a tap on the execute button names no button. */
    @Test fun aTappedPlanNamesNoButton() = reviewed { scenario, model, review ->
        scenario.onActivity { model.agent.execute(review) }
        answer("да", 6_000)
        robot.waitUntil { model.agent.plan?.phase == AgentPhase.COMPLETED }
        SystemClock.sleep(500)
        val execute = fixture.context.getString(R.string.agent_execute)
        assertTrue(commentary().toString(), commentary().none { execute in it.second })
    }

    /** Sends [text] as a typed message of the voice mode and returns the content of its single thinking append. */
    private fun typedThinking(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel, text: String): String {
        scenario.onActivity { model.editDraft(Draft(text)); model.sendLiveTyped() }
        robot.waitUntil(60_000) { socket.types().contains("session.thinking.append") }
        return socket.sent.map(::JSONObject).single { it.getString("type") == "session.thinking.append" }.getString("content")
    }

    @Test fun refinementAsksForTheScreen() = refinement { _, model ->
        assertEquals(listOf("d1" to onScreen(null, refinement = true)), commentary())
        assertEquals(2, messages(model).last().refinementChoices.size)
    }

    /** A choice on the card runs the same message again, and its new result goes to the same delegation (ruling R14). */
    @Test fun refinementChoiceSpeaksTheNewResult() = refinement { scenario, model ->
        scenario.onActivity { model.chooseRefinementTarget(messages(model).last().id, "a") }
        robot.waitUntil(60_000) { commentary().size == 3 }
        assertEquals(listOf("d1" to onScreen(null, refinement = true), "d1" to LiveVoiceBridge.MINI_APP_STARTED, "d1" to "${MARK}Готово."),
            commentary())
        assertEquals("a", messages(model).last().toolId)
    }

    /** Two apps in the chat and a change request without a target: Alphy asks which app to change (AutomaticToolWorkflowTest). */
    private fun refinement(test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) {
        ToolStore(fixture.context, "${fixture.name}.db-tools.db").use { tools ->
            listOf("a", "b").forEach { id ->
                val spec = ToolSpec.parse(FIXTURE_APP)
                tools.saveTool(ToolRecord(id, 1, 1, spec.json, spec.initialState, spec.ui.toString(), "chat", true), true)
            }
        }
        fixture.store.saveConversation(Conversation("chat", "Чат", 1, 1, messages = listOf("a", "b").map {
            Message("card-$it", "assistant", "", 1, "complete", toolId = it, toolRevision = 1)
        }))
        fixture.store.seedOpenChat("chat")
        install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                awaitEarlyCancel(request)
                // The app agent of the chosen refinement writes a changed app.
                if (request.generationStage != null) emit(CloudEvent.Text(request.agentReply(FIXTURE_APP.replace("\"Fixture\"", "\"Fixture Plus\""))))
                else emit(CloudEvent.RoundComplete(chatDecision("refine", "Готово.", "Change the counter"), false))
            }
        })
        live { scenario, model ->
            socket.say("Измени приложение", "d1", 100)
            robot.waitUntil { commentary().isNotEmpty() }
            test(scenario, model)
        }
    }

    @Test fun providerChangeEndsTheMode() {
        install()
        live { scenario, model ->
            robot.waitUntil { model.accountProvider == AiProvider.OPENAI }
            // The key panel saves a DeepSeek key, so accountProvider becomes DEEPSEEK.
            scenario.onActivity { model.saveKey(fakeDeepSeekKey(), AiProvider.DEEPSEEK) {} }
            robot.waitUntil { !model.liveVoice.active }
            assertEquals(robot.text(R.string.live_voice_openai_only), model.liveVoice.status)
        }
    }

    @Test fun memoryFactEndsWithContinueOnScreen() = endsOnScreen("Запомни: я предпочитаю краткие ответы",
        { fixture.provider.memoryFact = "я предпочитаю краткие ответы" }) { it.memoryPage.reviewingChatFact }

    @Test fun automationDraftEndsWithContinueOnScreen() = endsOnScreen("Каждый вечер в 20:00 напоминай полить растения", {
        fixture.provider.automationDraft = """
            {"name":"Полив","trigger":{"type":"schedule","repeat":"daily","time":"20:00","zone":"device","exact":true},
            "conditions":{},"actions":[{"id":"task","capability":"agent.run","args":{"instruction":"Напомни полить растения."}}]}
        """.trimIndent()
    }) { it.chatAutomationSetup != null }

    /** A chat change ends the mode without a status (ruling R15). */
    @Test fun selectionChangeEndsTheMode() {
        fixture.seedChat("a", "Первый", "Привет")
        install()
        live { scenario, model ->
            listOf<(ShellViewModel) -> Unit>({ it.select("a") }, { it.deleteConversation("a") }, { it.clearHistory() }).forEach { change ->
                scenario.onActivity { model.startLiveVoice() }
                assertTrue(model.liveVoice.active)
                scenario.onActivity { change(model) }
                assertFalse(model.liveVoice.active)
                assertEquals("", model.liveVoice.status)
            }
        }
    }

    @Test fun liveVoiceAndComposerMicrophoneExclude() {
        val input = FakeSpeechInput { awaitCancellation() }
        install(voice = { app, scope, transcript -> VoiceSession(app, scope, transcript, VoiceSettings(app, fixture.voiceStore)) { input } })
        fixture.launch().use { scenario ->
            robot.allowMicrophone(scenario)
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            scenario.onActivity { model.startVoice() }
            robot.waitUntil { model.voice.active && input.captures.get() == 1 }
            scenario.onActivity { model.startLiveVoice() }
            assertFalse(model.voice.active)
            assertTrue(model.liveVoice.active)
            scenario.onActivity { model.startComposerVoice(destination = null) }
            assertFalse(model.liveVoice.active)
            robot.waitUntil { model.voice.active }
        }
    }

    /** Spec 5.5.10: the proposal goes out, and a «да» after GPT-Live has spoken it runs the same plan revision. */
    @Test fun reviewPlanIsReadAndYesRunsIt() = reviewed { _, model, review ->
        assertEquals(AgentPhase.REVIEW, review.phase)
        // No delegation follows this turn, so it ends after the turn gap, and the plan's hand-off gets «Запускаю.».
        socket.emit(inputDelta(if (fixture.context.resources.configuration.locales[0].language == "en") "yes" else "да", 6_000, 6_400))
        robot.waitUntil { model.agent.plan?.phase == AgentPhase.COMPLETED }
        assertEquals(review.id to review.revision, checkNotNull(model.agent.plan).let { it.id to it.revision })
        assertEquals(listOf("Favorite color is green"), MemoryStore(fixture.context, memory).use { it.list().map { fact -> fact.text } })
        robot.waitUntil { commentary().size == 3 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d1" to STARTED, "d1" to DONE), commentary())
    }

    @Test fun aSavedRecordInAPlanNeedsScreenReviewAndStaysOutOfVoice() {
        val privateText = "Favorite color is blue"
        MemoryStore(fixture.context, memory).use { it.saveExplicitFact(privateText) }
        reviewed(prepare = { plan(EDIT) }) { _, model, review ->
            assertEquals(privateText, review.steps.single().target?.before)
            assertEquals(listOf("d1" to onScreen(AgentPhase.REVIEW)), commentary())
            assertTrue(socket.sent.none { privateText in it })
            answer("да", 6_000)
            assertEquals(review, model.agent.plan)
        }
    }

    @Test fun noDismissesThePlan() = reviewed { _, model, _ ->
        socket.say("нет", "d2", 6_000)
        robot.waitUntil { commentary().size == 2 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d2" to CANCELLED), commentary())
        assertNull(model.agent.plan)
        assertEquals(listOf(PLAN_REQUEST), messages(model).filter { it.role == "user" }.map { it.text })
    }

    /** Spec 5.5.10 rule 6: a longer turn is a normal hand-off, and the plan waits for its own approval. */
    @Test fun otherTurnBecomesAHandOffAndRunsNothing() = reviewed { _, model, review ->
        fixture.provider.devicePlanSteps = null
        socket.say("да, но на десять минут", "d2", 6_000)
        robot.waitUntil { commentary().size == 2 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d2" to "${MARK}Fixture response."), commentary())
        assertEquals(listOf(PLAN_REQUEST, "да, но на десять минут"), messages(model).filter { it.role == "user" }.map { it.text })
        assertEquals(review, model.agent.plan)
    }

    /** Spec 5.5.10 rules 3, 5, and 8. Only a clean «да» in the window of the current revision runs the plan. */
    @Test fun overlapLateOrChangedRevisionRunsNothing() = reviewed { scenario, model, first ->
        audio.playbackActive = true
        answer("да", 6_000)
        audio.playbackActive = false
        // The session marks a turn as overlapped when it saw playback within the turn length (400 ms) before its delta.
        SystemClock.sleep(600)
        // `execute` sets `busy` at once and changes `plan` only after an IO hop, so each negative case checks both.
        assertFalse(model.agent.busy)
        assertEquals(first, model.agent.plan)
        scenario.onActivity { model.agent.revise(first, "Use green") }
        robot.waitUntil(60_000) { commentary().size == 2 }
        val second = checkNotNull(model.agent.plan)
        assertEquals(first.id to first.revision + 1, second.id to second.revision)
        // Inside the window of the first revision, [5,000, 35,000) ms, which the revision closed.
        answer("да", 7_000)
        assertFalse(model.agent.busy)
        assertEquals(second, model.agent.plan)
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d1" to PROPOSAL_ADD), commentary())
        spoken(8_000)
        answer("да", 38_000)
        assertFalse(model.agent.busy)
        assertEquals(second, model.agent.plan)
        assertEquals(2, commentary().size)
        // ApprovalWindow reads only the start time, so this turn is still the first one inside [8,000, 38,000) ms.
        // No run is in flight here, so only this «да» can start the run and send «Запускаю.».
        answer("да", 9_000)
        robot.waitUntil { model.agent.plan?.phase == AgentPhase.COMPLETED }
        assertEquals(second.revision, checkNotNull(model.agent.plan).revision)
        robot.waitUntil { commentary().size == 4 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d1" to PROPOSAL_ADD, "d1" to STARTED, "d1" to DONE), commentary())
    }

    /** Spec 5.5.10 rule 7. */
    @Test fun approvalDelegationSubmitsNoMessage() = reviewed { _, model, _ ->
        socket.say("да", "d2", 6_000)
        robot.waitUntil { commentary().size == 3 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d2" to STARTED, "d1" to DONE), commentary())
        assertEquals(listOf(PLAN_REQUEST, robot.text(R.string.agent_plan_ready)), messages(model).map { it.text })
    }

    /** Spec 5.5.10 rule 7, when the turn gap ended the «да» turn before GPT-Live opened its delegation. */
    @Test fun lateApprovalDelegationSubmitsNoMessage() = reviewed { _, model, _ ->
        socket.emit(inputDelta("да", 6_000, 6_400))
        robot.waitUntil { commentary().size == 3 }
        socket.emit(liveDelegation("d2", 6_600))
        robot.waitUntil { commentary().size == 4 }
        assertEquals(listOf("d1" to PROPOSAL_ADD, "d1" to STARTED, "d1" to DONE, "d2" to STARTED), commentary())
        assertEquals(listOf(PLAN_REQUEST, robot.text(R.string.agent_plan_ready)), messages(model).map { it.text })
    }

    /** Ruling R16: the proposal reads the card details of each step, and «; » separates the steps. */
    @Test fun proposalSpeaksTheCardDetails() {
        // Two steps of 500-character facts fit in one append (1,181 characters).
        val facts = listOf("A", "B").map { it.repeat(500) }
        reviewed(prepare = { writes(facts) }) { _, _, _ ->
            val proposal = commentary().single().second
            assertEquals(robot.text(R.string.res_action_propose, "${added(facts[0])}; ${added(facts[1])}."), proposal)
            assertTrue(proposal.length <= 1_200)
        }
    }

    /** Review I1: a step list that does not fit in one append needs the screen, so a «да» cannot run steps the user did not hear. */
    @Test fun longPlanNeedsTheScreen() = reviewed(prepare = { writes(listOf("A", "B", "C").map { it.repeat(500) }) }) { _, model, review ->
        assertEquals(AgentPhase.REVIEW, review.phase)
        answer("да", 6_000)
        assertFalse(model.agent.busy)
        assertEquals(review, model.agent.plan)
        SystemClock.sleep(500)
        assertEquals(listOf("d1" to onScreen(AgentPhase.REVIEW)), commentary())
    }

    /** Spec 5.5.10 rule 10. */
    @Test fun withoutEchoCheckOnlyTapRuns() = reviewed(voiceApproval = false) { scenario, model, review ->
        assertEquals(listOf("d1" to onScreen(AgentPhase.REVIEW)), commentary())
        answer("да", 6_000)
        assertFalse(model.agent.busy)
        assertEquals(review, model.agent.plan)
        scenario.onActivity { model.agent.execute(review) }
        robot.waitUntil { commentary().size == 2 }
        assertEquals(listOf("d1" to onScreen(AgentPhase.REVIEW), "d1" to DONE), commentary())
    }

    /** Spec 5.5.8: the end of each run goes to the hand-off of its plan once. A tap runs each plan. */
    @Test fun endPhasesAreSpoken() {
        val fact = MemoryStore(fixture.context, memory).use { it.saveExplicitFact("Favorite color is blue") }
        install()
        live { scenario, model ->
            plan(EDIT)
            val stale = proposed(model, PLAN_REQUEST, "d1", 100)
            // The target changes after the review, so the run fails (AgentWorkflowTest.staleTargetCannotWriteMemory).
            MemoryStore(fixture.context, memory).use { it.edit(fact.id, fact.revision, "Favorite color is purple") }
            scenario.onActivity { model.agent.execute(stale) }
            robot.waitUntil { model.agent.plan?.phase == AgentPhase.FAILED }
            val failed = robot.text(R.string.res_action_failure)
            assertTrue(commentary().none { "Favorite color is purple" in it.second })
            plan(ADD)
            val add = proposed(model, PLAN_REQUEST, "d2", 1_000)
            scenario.onActivity { model.agent.execute(add) }
            robot.waitUntil { model.agent.plan?.phase == AgentPhase.COMPLETED }
            fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Set a five-minute timer", "five-minute"),
                PhoneActionEvidence("change my memory of my favorite color to green", "favorite color"))
            fixture.provider.agentProposal = """{"steps":[{"function":"clock.setTimer","args":{"seconds":300}},""" +
                """{"function":"memory.write","args":{"text":"Favorite color is green"}}]}"""
            val timer = proposed(model, "Set a five-minute timer and change my memory of my favorite color to green", "d3", 2_000)
            // The Clock request launches, which stops the remaining step. The test blocks it, so no real timer exists.
            val clock = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent) =
                    if (intent.action == AlarmClock.ACTION_SET_TIMER) Instrumentation.ActivityResult(Activity.RESULT_OK, null) else null
            }
            robot.instrumentation.addMonitor(clock)
            try {
                scenario.onActivity { model.agent.execute(timer) }
                robot.waitUntil { model.agent.plan?.phase == AgentPhase.STOPPED }
            } finally { robot.instrumentation.removeMonitor(clock) }
            robot.waitUntil { commentary().size == 6 }
            SystemClock.sleep(500)
            val review = onScreen(AgentPhase.REVIEW)
            assertEquals(listOf("d1" to review, "d1" to failed, "d2" to review, "d2" to DONE, "d3" to review, "d3" to CANCELLED), commentary())
        }
    }

    /** Spec 5.5.10 rule 9: a permission or a selection needs the screen, once for each revision, and voice cannot approve it. */
    @Test fun screenPhasesAskForTheScreen() {
        MemoryStore(fixture.context, memory).use { store -> listOf("blue", "green").forEach { store.saveExplicitFact("Favorite color is $it") } }
        assertNotEquals("The camera permission must be denied on the test emulator", PackageManager.PERMISSION_GRANTED,
            fixture.context.checkSelfPermission(Manifest.permission.CAMERA))
        plan(EDIT)
        install()
        live(voiceApproval = true) { _, model ->
            val selection = proposed(model, PLAN_REQUEST, "d1", 100)
            assertEquals(AgentPhase.NEEDS_SELECTION, selection.phase)
            spoken(5_000)
            answer("да", 6_000)
            assertFalse(model.agent.busy)
            assertEquals(selection, model.agent.plan)
            fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Take a selfie.", "selfie"))
            fixture.provider.agentProposal = """{"steps":[{"function":"camera.capture","args":{"lens":"front"}}]}"""
            val permission = proposed(model, "Take a selfie.", "d2", 7_000)
            assertEquals(AgentPhase.NEEDS_PERMISSION, permission.phase)
            assertEquals(selection.id to selection.revision + 1, permission.id to permission.revision)
            SystemClock.sleep(500)
            assertEquals(listOf("d1" to onScreen(AgentPhase.NEEDS_SELECTION), "d2" to onScreen(AgentPhase.NEEDS_PERMISSION)), commentary())
        }
    }

    /** The plan of [prepare] for the hand-off d1, whose first commentary GPT-Live has acknowledged and spoken until 5,000 ms. */
    private fun reviewed(voiceApproval: Boolean = true, prepare: () -> Unit = { plan(ADD) },
        test: (ActivityScenario<CloudTestActivity>, ShellViewModel, AgentPlan) -> Unit) {
        prepare()
        install()
        live(voiceApproval) { scenario, model ->
            val review = proposed(model, PLAN_REQUEST, "d1", 100)
            spoken(5_000)
            test(scenario, model, review)
        }
    }

    /** The chat agent answers [PLAN_REQUEST] with a phone plan of [proposal], one step for each of the [anchors]. */
    private fun plan(proposal: String, anchors: List<String> = listOf(PLAN_REQUEST)) {
        fixture.provider.devicePlanSteps = anchors.map { PhoneActionEvidence(PLAN_REQUEST, it) }
        fixture.provider.agentProposal = proposal
    }

    /** A plan with one memory.write step for each of the (at most 3) [facts]. Each step has its own anchor in [PLAN_REQUEST]. */
    private fun writes(facts: List<String>) = plan(JSONObject().put("steps", JSONArray(facts.map {
        JSONObject().put("function", "memory.write").put("args", JSONObject().put("text", it))
    })).toString(), listOf("memory", "favorite color", "green").take(facts.size))

    /** Says [request] as the hand-off [id] at [atMs], and waits for the first commentary of its plan. */
    private fun proposed(model: ShellViewModel, request: String, id: String, atMs: Long): AgentPlan {
        socket.say(request, id, atMs)
        // The plan agent ranks the phone capabilities on the device.
        robot.waitUntil(60_000) { commentary().any { it.first == id } }
        return checkNotNull(model.agent.plan)
    }

    /** GPT-Live acknowledges the latest commentary and speaks it until [endMs] of the session timeline. */
    private fun spoken(endMs: Long) {
        val event = socket.sent.map(::JSONObject).last { it.getString("type") == "session.commentary.append" }.getString("event_id")
        socket.emit("""{"type":"session.commentary.appended","client_event_id":"$event"}""")
        socket.emit(outputDelta("Скажите «да» или «нет».", endMs - 500, endMs))
        socket.emit(outputAudio(1))
        // No chunk follows, so the session reports the output end after the default reply gap of 800 ms.
        SystemClock.sleep(1_300)
        robot.instrumentation.runOnMainSync { }
    }

    /** The user says [text] at [atMs], and GPT-Live answers it without a hand-off, which ends the turn at once. */
    private fun answer(text: String, atMs: Long) {
        socket.emit(inputDelta(text, atMs, atMs + 400))
        socket.emit(outputDelta("Хорошо.", atMs + 600, atMs + 900))
        robot.instrumentation.runOnMainSync { }
    }

    /** A hand-off runs to its end after the mode ends by [end] with the status [status] (spec 5.5.9). */
    private fun endKeepsTheRequest(status: Int?, end: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) {
        fixture.provider.gate = CompletableDeferred()
        val routed = CopyOnWriteArrayList<CloudRequest>()
        install(chat = routing(routed))
        live { scenario, model ->
            socket.say("Какая погода", "d1", 100)
            robot.waitUntil { routed.size == 1 }
            end(scenario, model)
            robot.waitUntil { !model.liveVoice.active }
            assertEquals(status?.let { robot.text(it) }.orEmpty(), model.liveVoice.status)
            checkNotNull(fixture.provider.gate).complete(Unit)
            robot.waitUntil { messages(model).last().status == "complete" }
            assertEquals("Fixture response", messages(model).last().text)
            assertTrue(commentary().isEmpty())
        }
    }

    /** A hand-off that opens an editor or a sheet in the chat ends the mode with «Продолжите на экране» (spec 5.5.8). */
    private fun endsOnScreen(request: String, setup: () -> Unit, opened: (ShellViewModel) -> Boolean) {
        setup()
        install()
        live { _, model ->
            socket.say(request, "d1", 100)
            robot.waitUntil { !model.liveVoice.active }
            assertEquals(robot.text(R.string.live_voice_on_screen), model.liveVoice.status)
            assertTrue(opened(model))
            assertTrue(commentary().isEmpty())
        }
    }

    /**
     * The voice mode with the plan step: the hand-off of [APP_REQUEST] puts the app of [plan] on the stage, and [test] gets its id.
     * Each other request gets the answer «Fixture response». With an [owner] of another activity, the shell draws no stage.
     */
    private fun onStage(plan: String = "calc", show: Boolean = false, brief: String = SCREEN_BRIEF,
        script: AgentScriptProvider = AgentScriptProvider(listOf(Scripted.Text(appFilePlan(plan)))),
        provider: StageProvider = StageProvider(show = show, brief = brief, script = script), owner: Class<*>? = null,
        test: (ActivityScenario<CloudTestActivity>, ShellViewModel, String) -> Unit) =
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            install(chat = provider)
            live(owner = owner) { scenario, model ->
                socket.say(APP_REQUEST, "d1", 100)
                robot.waitUntil(60_000) { model.stageToolId != null }
                test(scenario, model, checkNotNull(model.stageToolId))
            }
        }

    /**
     * The voice mode with the plan step: the plan call of the hand-off [request] (a screen with [show] for [SCREEN_REQUEST]) waits for
     * the gate that [test] gets. [test] starts when the message generates and the voice has its first line.
     */
    private fun gatedRequest(request: String = SCREEN_REQUEST, show: Boolean = false,
        test: (ActivityScenario<CloudTestActivity>, ShellViewModel, CompletableDeferred<Unit>) -> Unit) {
        val gate = CompletableDeferred<Unit>()
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            install(chat = StageProvider(plans = gate, show = show))
            live { scenario, model ->
                socket.say(request, "d1", 100)
                robot.waitUntil(60_000) { messages(model).lastOrNull()?.status == "generating" && commentary().isNotEmpty() }
                test(scenario, model, gate)
            }
        }
    }

    /**
     * The calc app is on the stage. The spoken [request] (a screen with [show] and [brief] for [SCREEN_REQUEST]) gets [fast] as the replies
     * of its fast path, which gives no app. The full generation then builds a new app: its plan step replies [OUTSIDE], and the loop writes
     * the fixture app. Its first call waits until the voice has the waiting line (ruling FX-4). The voice says [lines] for the request, the
     * stage shows the new app, and the old app stays in the store as it was. [check] gets the model, the old app, and the script.
     */
    private fun fullGeneration(request: String, fast: List<Scripted>, vararg lines: String, show: Boolean = false,
        brief: String = SCREEN_BRIEF, check: (ShellViewModel, String, AgentScriptProvider) -> Unit) {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc"))) + fast + Scripted.Text(OUTSIDE) + LOOP)
        val full = CompletableDeferred<Unit>()
        onStage(provider = StageProvider(show = show, brief = brief, script = script, hold = 1 + fast.size to full)) { _, model, app ->
            val record = stored(model, app)
            val before = messages(model).size
            socket.say(request, "d2", 2_000)
            robot.waitUntil(60_000) { "d2" to FULL_WAIT in commentary() }
            // The voice has the waiting line before the first call of the full generation.
            assertEquals(1 + fast.size, script.calls.size)
            full.complete(Unit)
            waitForTheAnswer(model, before)
            val fresh = checkNotNull(messages(model).last().toolId)
            assertNotEquals(app, fresh)
            robot.waitUntil { model.stageToolId == fresh }
            robot.waitUntil { commentary().count { it.first == "d2" } == lines.size }
            robot.awaitFrames(5)
            assertEquals(lines.map { "d2" to it }, commentary().filter { it.first == "d2" })
            assertEquals(listOf(record.revision, record.state), stored(model, app).let { listOf(it.revision, it.state) })
            check(model, app, script)
        }
    }

    /** The release log lines of the builds of the latest request are [lines], after its operation id (ruling FX-9). */
    private fun assertBuilds(model: ShellViewModel, vararg lines: String) {
        val operation = "op=${messages(model).last().id} "
        fun builds() = robot.shell("logcat -d -s AlphyGeneration").lines().filter { operation in it }.map { it.substringAfter(operation) }
        robot.waitUntil { builds().size >= lines.size }
        assertEquals(lines.toList(), builds())
    }

    /**
     * The calc app is on the stage, and the change of [CHANGE_REQUEST] and its repair give a line with a fault. [next] is the reply of each
     * plan call of the new screen. The stored calc app stays as it was, the voice says only [line], and [check] runs before that last check.
     */
    private fun failedChange(next: Scripted, line: String, check: (ShellViewModel, String, AgentScriptProvider) -> Unit) {
        val script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc")), Scripted.Text(BROKEN_CHANGE), Scripted.Text(BROKEN_CHANGE), next))
        onStage(script = script) { _, model, app ->
            val record = stored(model, app)
            val before = messages(model).size
            socket.say(CHANGE_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, before)
            robot.waitUntil { "d2" to line in commentary() }
            check(model, app, script)
            assertEquals(listOf(record.revision, record.state), stored(model, app).let { listOf(it.revision, it.state) })
            robot.awaitFrames(5)
            assertEquals(listOf("d2" to line), commentary().filter { it.first == "d2" })
        }
    }

    /** The library record of [app]. */
    private fun stored(model: ShellViewModel, app: String) = model.tools.tools.first { it.id == app }

    /** The routing call of the spoken [request]. */
    private fun routingOf(provider: StageProvider, request: String) =
        provider.calls.map { it.first }.single { it.generationStage == null && it.decisionContext?.originalUserTurn?.text == request }

    /**
     * The app of [provider] is on the stage (or on no stage, with an [owner] of another activity), [before] runs, and [PRESS_REQUEST]
     * presses a control that does not run. The stored app stays the same, the message and the voice say [line], and [check] runs.
     */
    private fun pressRunsNothing(provider: StageProvider, line: String = PRESS_MISSING, owner: Class<*>? = null,
        before: (ShellViewModel) -> Unit = {}, check: (ShellViewModel, String) -> Unit = { _, _ -> }) =
        onStage(provider = provider, owner = owner) { _, model, app ->
            val record = stored(model, app)
            before(model)
            val count = messages(model).size
            socket.say(PRESS_REQUEST, "d2", 2_000)
            waitForTheAnswer(model, count)
            assertEquals(listOf("complete", line, null), messages(model).last().let { listOf(it.status, it.text, it.toolId) })
            robot.waitUntil { "d2" to line in commentary() }
            assertNotNull(routingOf(provider, PRESS_REQUEST).shownScreen)
            robot.awaitFrames(5)
            assertEquals(listOf(record.revision, record.state), stored(model, app).let { listOf(it.revision, it.state) })
            assertEquals(app, model.stageToolId)
            check(model, app)
        }

    /** The answer of the request after [before] messages ended. */
    private fun waitForTheAnswer(model: ShellViewModel, before: Int = 0) =
        robot.waitUntil(60_000) { messages(model).size == before + 2 && messages(model).last().status !in unfinishedStatuses }

    /** The last message is the answer of a screen with no app: complete, with no error, and the controller keeps no draft or error. */
    private fun assertSilentFallback(model: ShellViewModel) {
        val message = messages(model).last()
        assertEquals(listOf("complete", SCREEN_TEXT, "", ""), listOf(message.status, message.text, message.errorCode, message.error))
        assertNull(message.toolId)
        assertTrue(model.tools.drafts.none { it.id == message.toolOperationId })
        assertNull(model.tools.error)
    }

    /**
     * The voice mode with the plan step on or off and [provider]. [test] gets the early plan phases of the trace in their order:
     * a phase marks the start before the routing call starts, so a test that waits for the routing end reads them with no timing.
     */
    private fun <P : ChatProvider> early(provider: P, planStep: Boolean = true, press: String? = null,
        test: (ActivityScenario<CloudTestActivity>, ShellViewModel, P, MutableList<String>) -> Unit) =
        withPlanStep(fixture.context, AiProvider.OPENAI, planStep) {
            install(chat = provider)
            live(press = press) { scenario, model ->
                val phases = CopyOnWriteArrayList<String>()
                scenario.onActivity { model.tools.generationTraceObserver = { event ->
                    (event as? ToolGenerationTraceEvent.Phase)?.name?.takeIf { it.startsWith("early_plan") }?.let(phases::add)
                } }
                test(scenario, model, provider, phases)
            }
        }

    /** The calc app is on the stage. Then the hand-off of [request], with [next] as the reply of its plan call, ends, and [check] runs. */
    private fun afterAScreen(request: String, next: Scripted, check: (ShellViewModel, StageProvider, List<String>) -> Unit) =
        early(StageProvider(script = AgentScriptProvider(listOf(Scripted.Text(appFilePlan("calc")), next)))) { _, model, provider, phases ->
            socket.say(APP_REQUEST, "d1", 100)
            robot.waitUntil(60_000) { model.stageToolId != null }
            val before = messages(model).size
            phases.clear()
            socket.say(request, "d2", 2_000)
            waitForTheAnswer(model, before)
            check(model, provider, phases)
        }

    /** [test] gets an assistant press with a screenshot. */
    private fun withScreenshot(test: (String) -> Unit) {
        val press = beginCapture(ScreenContext(visibleText = "Screen"))
        try {
            test(press)
        } finally {
            robot.instrumentation.runOnMainSync { AssistantCapture.clear(press) }
        }
    }

    /** The message owns its screenshot file, and the fixture removes only the databases. */
    private fun deleteScreenshots(model: ShellViewModel) = messages(model).flatMap { it.attachments }.filter { it.automaticScreen }
        .forEach { AssistContext.mediaFile(fixture.context, Uri.parse(it.uri)).delete() }

    /**
     * Each call goes to [calls] with its session. The routing call waits for [routing], then creates an app for [APP_REQUEST], changes it
     * for [CHANGE_REQUEST] and the owner's changes (with a found source for [T10_REQUEST]), gives a screen with [show] and [brief] for
     * [SCREEN_REQUEST], presses the control [press] for [PRESS_REQUEST], and answers each other request. A plan call waits for [plans] and
     * a change call for [changes], and both answer from [script] (the app file [plan]). A change call throws [fault] when it is set, and
     * the call of [script] with the index of [hold] waits for its gate. The early plan call of a request that gets no screen waits for its
     * cancel, so it takes no reply of [script] and no test depends on when the cancel comes. A template call gets [NO_TEMPLATE] and goes
     * to no list, so [calls] and [planCalls] hold no template call. [done] is the routing text of a made or changed app, and [screen]
     * the routing text of a screen.
     */
    private class StageProvider(plan: String = "calc", val plans: CompletableDeferred<Unit> = CompletableDeferred(Unit),
        private val show: Boolean = false, private val brief: String = SCREEN_BRIEF, private val done: String = "Готово.",
        private val screen: String = SCREEN_TEXT,
        val script: AgentScriptProvider = AgentScriptProvider(listOf(Scripted.Text(appFilePlan(plan)))),
        val routing: CompletableDeferred<Unit> = CompletableDeferred(Unit), private val press: String = NEXT,
        private val changes: CompletableDeferred<Unit> = CompletableDeferred(Unit),
        private val hold: Pair<Int, CompletableDeferred<Unit>>? = null, private val fault: Exception? = null) : ChatProvider {
        val calls = CopyOnWriteArrayList<Pair<CloudRequest, CloudSession>>()
        val planCalls get() = calls.filter { it.first.generationStage != null }
        /** Complete when the plan call of [hold] waits. */
        val holding = CompletableDeferred<Unit>()
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (answerNoTemplate(request, emit)) return
            calls += request to session
            if (request.generationStage != null) {
                val input = request.turns.last().text
                if (EARLY_BRIEF in input && SCREEN_REQUEST !in input) awaitCancellation()
                plans.await()
                if (request.generationStage == CloudGenerationStage.APP_FILE_CHANGE) { fault?.let { throw it }; changes.await() }
                if (hold?.first == script.calls.size) { holding.complete(Unit); hold.second.await() }
                return script.respond(key, request, session, emit)
            }
            routing.await()
            val text = request.decisionContext?.originalUserTurn?.text
            if (text == T10_REQUEST) emit(CloudEvent.Search("found", listOf(FRESH_SOURCE)))
            emit(CloudEvent.RoundComplete(when (text) {
                APP_REQUEST -> chatDecision("create", done, "Make the app")
                CHANGE_REQUEST, T2_REQUEST, T8_REQUEST -> chatDecision("refine", done, HALF_BRIEF)
                T10_REQUEST -> JSONObject(chatDecision("refine", done, HALF_BRIEF)).put("search", "required").toString()
                SCREEN_REQUEST -> JSONObject(chatDecision("screen", screen, brief)).put("show", show).toString()
                PRESS_REQUEST -> chatDecision("press", PRESS_TEXT, press)
                else -> chatDecision("answer", "Fixture response")
            }, false))
        }
    }

    /** The fixture provider, which keeps each routing request in [routed]. An early plan call waits for its cancel. */
    private fun routing(routed: MutableList<CloudRequest>) = object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            awaitEarlyCancel(request)
            if (request.chatDecision) routed += request
            fixture.provider.respond(key, request, session, emit)
        }
    }

    /** Starts the voice mode again and answers `session.started`. */
    private fun restart(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel) {
        val starts = socket.types().count { it == "session.start" }
        // No idle wait, as for a stop: a held generation call of the caller meets its first-text limit while an idle wait runs.
        robot.instrumentation.runOnMainSync { model.startLiveVoice() }
        robot.waitUntil { socket.types().count { it == "session.start" } == starts + 1 }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
    }

    private fun inStage(scenario: ActivityScenario<CloudTestActivity>, text: String) = robot.composedTextIn(scenario, STAGE, text)

    /** A canvas under the tag [tag] draws text in the drawing [title]: its label is longer than the title and the dot. */
    private fun drew(scenario: ActivityScenario<CloudTestActivity>, tag: String, title: String) = robot.composedIn(scenario, tag) { config ->
        config.getOrNull(SemanticsProperties.ContentDescription)?.any { it.startsWith("$title. ") && it.length > title.length + 2 } == true
    }

    private fun install(chat: ChatProvider = fixture.provider, voice: VoiceFactory? = null) = fixture.install(chat = chat, voice = voice,
        liveVoice = fixture.liveVoice(socket, audio))

    /**
     * Launches the shell, starts the voice mode (for the assistant [press] when not null), and answers `session.started`. With an
     * [owner] of another activity, the shell shows no stage.
     */
    private fun live(voiceApproval: Boolean = false, press: String? = null, owner: Class<*>? = null,
        test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) = fixture.launch().use { scenario ->
        val model = checkNotNull(fixture.model)
        robot.waitUntil { !model.loading }
        scenario.onActivity {
            press?.let(model::bindAssistantCapture)
            model.startLiveVoice(press, AssistantCapture.current?.takeIf { it.id == press }, voiceApproval = voiceApproval, owner = owner)
        }
        robot.waitUntil { socket.connected }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
        test(scenario, model)
    }

    private fun commentary() = socket.commentary()

    /** The screen line of a plan card in [phase], or of a refinement choice. */
    private fun onScreen(phase: AgentPhase?, refinement: Boolean = false) = LiveVoiceBridge.onScreenLine(fixture.context, phase, refinement)

    private fun messages(model: ShellViewModel) = model.snapshot.selected?.messages.orEmpty()

    private val PROPOSAL_ADD get() = robot.text(R.string.res_action_propose, added("Favorite color is green") + ".")
    private val STARTED get() = robot.text(R.string.res_action_start)
    private val CANCELLED get() = robot.text(R.string.res_action_stop)
    private val DONE get() = robot.text(R.string.agent_completed)
    private val DETAILS get() = robot.text(R.string.res_action_details)

    private fun added(fact: String) = listOf(robot.text(R.string.memory_add), robot.text(R.string.agent_after, fact),
        robot.text(R.string.agent_non_reversible).trimEnd('.')).joinToString(", ")

    private companion object {
        const val STAGE = "dialogue_stage"
        const val STRIP = "dialogue_strip"
        const val CHARACTER = "live_voice_character"
        const val APP_REQUEST = "Сделай калькулятор чаевых"
        const val SCREEN_REQUEST = "Объясни, как работает сердце"
        const val SCREEN_TEXT = "Сердце — насос."
        const val SCREEN_BRIEF = "A heart that pumps blood"
        /** The titles of the drawings of the fixture plans `lesson` and `shapes`, the start of the labels of their canvases. */
        const val LESSON_DRAWING = "Земля в центре, Луна на орбите и метка её стороны"
        const val SHAPES_DRAWING = "Each shape and color"
        const val SCREEN_ANSWER = "$MARK$SCREEN_TEXT"
        const val TIMER_REQUEST = "Поставь таймер на 10 минут"
        const val CHANGE_REQUEST = "Покажи ещё половину счёта"
        const val HALF_BRIEF = "Add half of the bill"
        /** The owner's spoken changes of 2026-11-20: T2 (motion by itself), T8 (a full replace), and T10 (a replace with found facts). */
        const val T2_REQUEST = "А давай, пожалуйста, автоматическую анимацию"
        const val T8_REQUEST = "Не, не надо добавлять, целиком замени картинку с рассказом про Энцелад"
        const val T10_REQUEST = "Замени картинку и помести всю доступную информацию про Энцелад на экран"
        /** The spoken line of a changed or new screen of a change request. */
        const val CHANGED = "${MARK}Готово."
        /** The spoken lines of the full generation: the waiting line, and a provider that did not answer with the hint (rulings FX-4, FX-5). */
        const val FULL_WAIT = LiveVoiceBridge.FULL_WAIT
        const val FULL_NO_ANSWER = LiveVoiceBridge.FULL_NO_ANSWER + LiveVoiceBridge.FULL_HINT
        /** The chat text of an exception that is not a CloudFailure in an operation of the apps (ruling FX-10). */
        const val APP_INTERNAL = "Внутренняя ошибка Alphy: мини-приложение не готово. Сохранённые мини-приложения и данные не изменились. Повторите запрос."
        const val STOPPED = LiveVoiceBridge.FAILED + "Запрос остановлен."
        /** A plan reply for a thing that the kit cannot give. */
        const val OUTSIDE = "outside(\"game\")"
        /** The calc plan with a fault in the line of perPerson. */
        val BROKEN_PLAN get() = appFilePlan("calc").replace("/ \$/people, example", "/ , example")
        /** The plan of the calc app as a new screen and the full generation of a change get it: one untrusted line after the brief (ruling FX-3). */
        val SHOWN_CALC get() = "\n" + ShownScreen.PREFIX + JSONObject().put("appFile", appFilePlan("calc"))
        /** The replies of the loop: one write of the fixture app and a finish. */
        val LOOP = listOf(Scripted.Text(agentWrite(FIXTURE_APP)), Scripted.Text(agentFixtureFinish))
        /** One release log line of a build that fell back (ruling FX-9), after its operation id. */
        /** The release log line of a plan step that replied outside and went on to the loop. The route does not know the decision kind. */
        const val PLAN_TO_LOOP = "kind=none step=plan outcome=fallback:outside code=none error=none"
        fun fallback(step: String, outcome: String, kind: String = "refine") =
            "kind=$kind step=$step outcome=fallback:$outcome code=none error=${ScreenFallback::class.java.name}"
        /** A change line of the calc plan with a fault: the division has no right side. */
        const val BROKEN_CHANGE = "need half = figure(\"money\", \"Half bill\", \$/bill / , example=[{bill: 80}, 40])"
        /** A change line of the lesson plan: the lap button gets a new label and a slower lap. */
        const val LESSON_CHANGE = """need lap = button("Медленный круг", [set(${'$'}/angle, 0), animate(${'$'}/angle, 360, 10000)])"""
        /** A slider plan and a change line that adds a figure from the slider value. */
        const val VOLUME_LABEL = "Громкость"
        const val VOLUME = "app(\"Звук\", lang=\"ru\")\nneed level = input(\"slider\", \"Громкость\", 50, min=0, max=80)\n"
        const val VOLUME_HALF = "need half = figure(\"count\", \"Половина\", \$/level / 2, example=[{level: 60}, 30])"
        /** A spoken press of the shown screen, the routing text of the press, and the next button of the lesson app. */
        const val PRESS_REQUEST = "Покажи следующий шаг"
        const val PRESS_TEXT = "Метка всё время смотрит на Землю."
        const val NEXT = "Дальше"
        const val PRESS_MISSING = "На экране нет такой кнопки."
        const val PRESS_FAILED = "Нажать не получилось."
        /** A screen with a choice and a button that declares the capabilities of an alerting countdown (ShownScreenTest). */
        val TEA = """
            app("Çay", lang="tr")
            need cay = input("choice", "Çay türü", "Siyah çay", options=["Siyah çay", "Yeşil çay"])
            need hazir = button("Yeşil çay seç", [set(${'$'}/cay, "Yeşil çay")])
            need demleme = timer("Demleme", 300, alert=true, start="Başlat", pause="Duraklat", reset="Sıfırla", done="Hazır")
        """.trimIndent()
        /** [TEA] without its alerting timer: it declares no capability, so its choice and its local button are controls of the shown screen. */
        val CHOICE = TEA.lineSequence().filterNot { "timer(" in it }.joinToString("\n")
        /** The local button of [TEA] and [CHOICE]. */
        const val CHOICE_BUTTON = "Yeşil çay seç"
        /** The grounded answer of a screen that needs fresh facts, and its source. */
        const val FRESH_TEXT = "Сегодня сердце бьётся 70 раз в минуту."
        val FRESH_SOURCE = Source("Пульс", "https://example.com/pulse", "Пульс в покое: 70 ударов в минуту")
        /** A change line of the calc plan: a new figure. */
        const val CALC_CHANGE = "need half = figure(\"money\", \"Half bill\", \$/bill / 2, example=[{bill: 80}, 40])"
        /** The plan call beside the routing call starts before a brief exists, so its prompt has an empty brief line. */
        const val EARLY_BRIEF = "\nWidget brief: \n"
        /** The early plan call of a request that gets no screen waits for its cancel, so no test result depends on when the cancel comes. */
        suspend fun awaitEarlyCancel(request: CloudRequest) {
            if (request.generationStage != null && EARLY_BRIEF in request.turns.last().text) awaitCancellation()
        }
        /** A figure label of the calc app. */
        const val CALC_LABEL = "Per person"
        /** The text of the drawing of the lesson app. */
        const val ORBIT = "Земля в центре, Луна на орбите и метка её стороны"
        const val PLAN_REQUEST = "Change my memory of my favorite color to green"
        const val ADD = """{"steps":[{"function":"memory.write","args":{"text":"Favorite color is green"}}]}"""
        const val EDIT = """{"steps":[{"function":"memory.write","args":{"match":"Favorite color","text":"Favorite color is green"}}]}"""

    }
}

/** Gives the session one loud capture block of [audio] and returns whether its append to GPT-Live holds a sample that is not zero. */
internal fun FakeLiveTransport.heard(audio: FakeLiveAudio, robot: ShellRobot): Boolean {
    val before = inputSounds().size
    audio.capture(Random.pcmBlock(0.15))
    robot.waitUntil { inputSounds().size > before }
    return inputSounds()[before]
}

/** Holds one finger on the center of the window rectangle [at] during [during], which gets the uptime after the down. */
internal fun ShellRobot.hold(scenario: ActivityScenario<CloudTestActivity>, at: Rect, during: (Long) -> Unit) {
    val origin = IntArray(2)
    scenario.onActivity { it.window.decorView.getLocationOnScreen(origin) }
    val downTime = SystemClock.uptimeMillis()
    fun send(action: Int) {
        val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, origin[0] + at.exactCenterX(), origin[1] + at.exactCenterY(), 0)
        event.source = InputDevice.SOURCE_TOUCHSCREEN
        try { assertTrue("touch event $action", automation.injectInputEvent(event, true)) } finally { event.recycle() }
    }
    send(MotionEvent.ACTION_DOWN)
    try { during(SystemClock.uptimeMillis()) } finally { send(MotionEvent.ACTION_UP) }
}
