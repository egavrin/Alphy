package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.next.Event
import com.alpha.assistant.next.EventKind
import com.alpha.assistant.next.InterestProfile
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol.ACCEPT
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LiveProtocol.REFUSE
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_OFFER
import com.alpha.assistant.voice.LiveProtocol.USER_PICK
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The next step after an answer (next-step design 5, 5a, 6) with scripted replies on the test base: the idea call and the decision call are
 * fakes, and the voice is scripted. Each row of the plan (V1, V2, I2, F3, F4, D2, D3, V3) has its case. The fast open of a stored view (F1 to
 * F4 of the views job) and the follow screen with a listed view stay here too. The views are ready screens of the test base, because the test
 * emulators have no WebView that runs a 3D scene.
 */
class OfferRehearsalTest {
    private val fixture = ShellFixture("offer")
    private val robot = ShellRobot("offer")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    private val decide = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    private val vectors = InterestProfile.vectors

    /** The requests of the idea call and the inputs of the decision call, in their order. */
    private val ideaCalls = CopyOnWriteArrayList<CloudRequest>()
    private val decisions = CopyOnWriteArrayList<String>()
    /** The scripted answer of the idea call, and the topics that the decision call picks from its input. */
    @Volatile private var ideas: () -> String = { ideasOf(SKY_IDEA, BEE_IDEA) }
    /** The time that the scripted idea call takes. */
    @Volatile private var ideaDelayMs = 0L
    @Volatile private var pick: (String) -> List<String> = { input -> listOfNotNull(idOf(input, SKY_TOPIC)) }

    @Before fun base() {
        use(testContentBase())
        // Each text is near each other, but the line of a view is far from all, except the line of the sky screen (Alpha 46, C).
        InterestProfile.vectors = { _, texts -> texts.map { if (it in VIEW_LINES && it != SKY_LINE) floatArrayOf(0f, 1f) else floatArrayOf(1f, 0f) } }
        NextIdeas.ask = { _, request, _ -> ideaCalls += request; delay(ideaDelayMs); ideas() }
        NextStepDecider.decide = { _, input, _, _ -> decisions += input; pick(input) }
    }

    private fun use(base: ContentBase) {
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
    }

    @After fun remove() {
        try { shell.remove() } finally {
            ViewDecider.decide = decide
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            InterestProfile.vectors = vectors
            ContentBase.use(null)
            LibrarySearch.use(null)
            LibrarySearch.failedScenes.clear()
        }
    }

    /**
     * The scripted chat: [route] gives the routing decision of each request text. With [held], the first routing reply waits for [release].
     * [template] is the reply of each template call.
     */
    private class OfferTalk(held: Boolean = false, template: String = NO_TEMPLATE, private val route: (String, CloudRequest) -> JSONObject) : ChatProvider {
        val calls = CopyOnWriteArrayList<CloudRequest>()
        val routed = CopyOnWriteArrayList<CloudRequest>()
        /** The follow calls of voice-only turns, and the scripted decision that each one gets, or nothing. */
        val follows = CopyOnWriteArrayList<CloudRequest>()
        @Volatile var follow: CloudEvent.Follow? = null
        val release = if (held) CompletableDeferred() else CompletableDeferred(Unit)
        private val templates = AgentScriptProvider(template)
        private val plans = AgentScriptProvider(appFilePlan("calc"))
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            val stage = request.generationStage
            if (stage != null) {
                // The early call of the task request goes on, as the template rehearsal lets its screen request go on: an explain screen uses it.
                if (TemplateTalk.EARLY_BRIEF in request.turns.last().text && TASK !in request.turns.last().text) awaitCancellation()
                calls += request
                return (if (stage == APP_FILE_TEMPLATE) templates else plans).respond(key, request, session, emit)
            }
            if (request.follow) { follows += request; follow?.let { emit(it) }; return }
            routed += request
            release.await()
            emit(CloudEvent.RoundComplete(route(request.decisionContext?.originalUserTurn?.text.orEmpty(), request).toString(), false))
        }
    }

    /** A routing decision of [kind]. The view key goes only with listed views, as the schema of the routing step sends it. */
    private fun decision(request: CloudRequest, kind: String, text: String, view: String = "") =
        JSONObject(chatDecision(kind, text, if (kind == "answer") "" else "The view")).put("show", kind == "screen").put("family", "explain").apply {
            if (request.views.isNotEmpty()) put("view", view)
        }

    /** The kite screen and the sky screen open as listed views, and each other request gets a spoken answer. */
    private fun route(text: String, request: CloudRequest) = when (text) {
        KITE -> decision(request, "screen", KITE_ANSWER, KITE_ID)
        SKY_REQUEST -> decision(request, "screen", SKY_ANSWER, SKY_ID)
        else -> decision(request, "answer", OTHER_ANSWER)
    }

    private var at = 100L

    /** The person says [text] as the caption piece of [id], the classifier answers it with [answers], and GPT-Live hands it over as [id]. */
    private fun say(text: String, id: String, vararg answers: Triple<String, String, Double>) {
        socket.emit(inputDelta(text, at, at + 500, "p$id"))
        if (answers.isNotEmpty()) socket.emit(liveDecision("p$id", true, *answers))
        socket.emit(liveDelegation(id, at + 600))
        at += 2_000
    }

    /** A turn that the voice answers alone: the person says [words] and the voice says [reply] with its audio, so the reply ends, with no hand-off. */
    private fun voiceOnly(words: String, reply: String) {
        socket.emit(inputDelta(words, at, at + 500))
        socket.emit(outputDelta(reply, at + 700, at + 1_200))
        socket.emit(outputAudio(1, LIVE_RATE * 6 / 10))
        at += 2_000
    }

    private fun spoken(model: ShellViewModel, text: String, id: String, vararg answers: Triple<String, String, Double>) {
        val count = shell.messages(model).size
        say(text, id, *answers)
        shell.waitForTheAnswer(model, count)
    }

    /** The kite screen opens, and the offer [sentence] goes out after it. */
    private fun kiteWithOffer(model: ShellViewModel, sentence: String) {
        spoken(model, KITE, "d1")
        assertEquals(KITE_HEAD, shownHead(model))
        try { robot.waitUntil(10_000) { "" to MARK + sentence in socket.thinking() } }
        catch (failure: AssertionError) {
            throw AssertionError("ideas ${ideaCalls.size}, decisions ${decisions.size} ${decisions.lastOrNull()}, " +
                "thinking ${socket.thinking().takeLast(3)}", failure)
        }
    }

    /** The first line of the stored app file of the latest answer. A pair of the fast yes is complete before its request starts, so this waits for the app. */
    private fun shownHead(model: ShellViewModel): String {
        try { robot.waitUntil(20_000) { shell.messages(model).last().toolId != null } }
        catch (failure: AssertionError) { throw AssertionError(shell.messages(model).takeLast(4).map { "${it.role}:${it.status}:${it.text.take(40)}" }.toString(), failure) }
        val app = checkNotNull(shell.messages(model).last().toolId)
        robot.waitUntil(10_000) { model.tools.tools.any { it.id == app } }
        return checkNotNull(shell.finalFile(model, app)).lineSequence().first()
    }

    private fun triggers() = socket.sentOf("session.update").lastOrNull()?.getJSONObject("session")?.getJSONArray("triggers")?.toString().orEmpty()

    private fun acceptInTriggers() = "\"$ACCEPT\"" in triggers()

    private fun events(model: ShellViewModel): List<Event> = runBlocking { model.interests.events(renew = false) }

    /** The number of the present step of the scene on the stage, or null. */
    private fun stepOf(model: ShellViewModel) = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
        ?.let { com.alpha.assistant.tools.ShownScreen.of(it) }?.step?.index

    private fun waitForEvent(model: ShellViewModel, kind: EventKind, ref: String, text: String? = null) =
        robot.waitUntil(10_000) { events(model).any { it.kind == kind && it.ref == ref && (text == null || it.text == text) } }

    /**
     * V1, I1, C1, C3, F3: the decision call gets both ideas by neutral ids, and the voice says the sentence of the pick word for word after the
     * answer. The idea call gets the words and no answer (fix list 1) and no entry of the base, the classifier gets the hint beside accept, and
     * the chat answer ends with it.
     */
    @Test fun theOfferSentenceComesWordForWordAfterTheAnswer() {
        shell.live(OfferTalk(route = ::route)) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            assertTrue(socket.sent.indexOfFirst { SKY_SENTENCE in it } > socket.sent.indexOfFirst { KITE_ANSWER in it })
            val request = ideaCalls.single()
            val sent = request.systemInstructions + request.turns.joinToString("\n") { it.text }
            assertTrue(KITE in sent)
            assertFalse(sent, KITE_ANSWER in sent)
            assertFalse(sent, "test.screens" in sent)
            val input = decisions.single()
            assertTrue(input, SKY_TOPIC in input && BEE_TOPIC in input && SKY_SENTENCE in input)
            assertFalse(input, "test.screens" in input)
            assertTrue(acceptInTriggers())
            assertTrue(SKY_SENTENCE in triggers())
            robot.waitUntil(10_000) { shell.messages(model).last().text.endsWith(SKY_SENTENCE) }
            waitForEvent(model, EventKind.OFFER, SKY_ID, SKY_TOPIC)
        }
    }

    /**
     * V2, I2, V3: «да» to a ready option opens its entry with no routing call, and the voice says the opener of the entry. The entry is a former
     * stop of a test path: the idea named it, and the app found it by its name.
     */
    @Test fun aYesTakesTheHintAndOpensItsReadyEntry() = takes(YES)

    /** F3: a follow word takes the hint when the classifier hears it as accept. */
    @Test fun aFollowWordTakesTheHint() = takes(SHOW)

    /** Fix list 3: while a hint waits, accept counts from 0.5. */
    @Test fun aYesAtHalfConfidenceTakesTheHint() = takes(YES, 0.55)

    /** F3: a short question about the hinted thing takes the hint when the classifier hears it as accept. */
    @Test fun aQuestionAboutTheHintedThingTakesIt() = takes(HOW_SUN)

    private fun takes(words: String, confidence: Double = 0.9) {
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            val routed = talk.routed.size
            spoken(model, words, "d2", classified(USER_OFFER, ACCEPT, confidence))
            robot.waitUntil(10_000) { "d2" to MARK + SKY_OPENER in socket.commentary() }
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            assertEquals(listOf("user" to words, "assistant" to SKY_OPENER), shell.messages(model).takeLast(2).map { it.role to it.text })
            assertFalse(acceptInTriggers())
            waitForEvent(model, EventKind.TAKEN, SKY_ID)
        }
    }

    /**
     * A4: «покажи» with a thing that the waiting offer does not name is no yes, also when the classifier hears accept: the request goes to the
     * routing step, which gets the hint as passed, and the hinted view does not open.
     */
    @Test fun aShowOfAnotherThingIsNoYes() {
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            val routed = talk.routed.size
            spoken(model, SHOW_MOON, "d2", classified(USER_OFFER, ACCEPT, 0.9), classified(com.alpha.assistant.voice.LiveProtocol.USER_VIEW,
                com.alpha.assistant.voice.LiveProtocol.PHOTOS, 0.9))
            robot.waitUntil(10_000) { talk.routed.size == routed + 1 }
            assertEquals(SHOW_MOON, talk.routed.last().decisionContext?.originalUserTurn?.text)
            assertFalse(shell.messages(model).any { it.text == SKY_OPENER })
        }
    }

    /** V2: with an offer of two, the classifier picks the named option, which opens with no routing call. The other option is lost. */
    @Test fun aPickOfTwoOpensTheNamedOption() {
        pick = { input -> listOfNotNull(idOf(input, BEE_TOPIC), idOf(input, SKY_TOPIC)) }
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, "$BEE_SENTENCE $SKY_SENTENCE")
            assertTrue(triggers(), "1: $BEE_TOPIC. 2: $SKY_TOPIC." in triggers())
            val routed = talk.routed.size
            spoken(model, "Про Солнце", "d2", classified(USER_PICK, "2", 0.9))
            robot.waitUntil(10_000) { "d2" to MARK + SKY_OPENER in socket.commentary() }
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
            waitForEvent(model, EventKind.TAKEN, SKY_ID)
            waitForEvent(model, EventKind.LOST, "", BEE_TOPIC)
        }
    }

    /** V2, I2: a taken idea with no entry of the base sends its request text the way of a spoken request. */
    @Test fun aTakenIdeaWithNoEntrySendsItsRequest() {
        pick = { input -> listOfNotNull(idOf(input, BEE_TOPIC)) }
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, BEE_SENTENCE)
            say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            robot.waitUntil(10_000) { talk.routed.size == 2 }
            assertEquals(BEE_REQUEST, talk.routed.last().decisionContext?.originalUserTurn?.text)
            waitForEvent(model, EventKind.TAKEN, "", BEE_TOPIC)
            // The app wrote these words, so the talk reader must not take them as words of the person.
            assertTrue(shell.messages(model).last { it.role == "user" }.appAuthored)
        }
    }

    /**
     * V2, F3, D2: clear words refuse the hint, and the turn goes on to the routing step with no fixed line of the app. The answer of the refusal
     * ends with no offer (F4), and the answer after it makes no idea call and no decision call (D2). Since Alpha 46, B, refuse counts from 0.5
     * ([LiveVoiceBridge.ACCEPT_MIN]), as accept does.
     */
    @Test fun aNoRefusesTheHintAndTheNextAnswerMakesNoDecisionCall() {
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            spoken(model, NO, "d2", classified(USER_OFFER, REFUSE, 0.55))
            assertEquals(NO, talk.routed.last().decisionContext?.originalUserTurn?.text)
            assertFalse(acceptInTriggers())
            waitForEvent(model, EventKind.REFUSED, SKY_ID)
            spoken(model, QUESTIONS[0], "d3")
            during(1_500) { assertEquals(1, ideaCalls.size); assertEquals(1, decisions.size) }
        }
    }

    /** V2, F3: another question passes the hint: the routing step answers it, and the offer has no answer. */
    @Test fun aNewQuestionPassesTheHint() {
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            spoken(model, QUESTIONS[0], "d2", classified(USER_COMMAND, "none", 0.9), classified(USER_OFFER, "none", 0.9))
            assertEquals(QUESTIONS[0], talk.routed.last().decisionContext?.originalUserTurn?.text)
            assertFalse(acceptInTriggers())
            waitForEvent(model, EventKind.NO_ANSWER, SKY_ID)
        }
    }

    /**
     * F4 and D3: the answer after an answer with an offer makes no idea call and no decision call. Two offers in a row with no answer stop the
     * next step for the next 3 answers, with no idea call, and the answer after them makes both calls again.
     */
    @Test fun noTwoOffersInARowAndTwoMissesPauseThem() {
        val count = AtomicInteger()
        ideas = { count.incrementAndGet().let { ideasOf(Triple("тема $it", sentence(it), "Покажи тему $it")) } }
        pick = { listOf("c1") }
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, sentence(1))
            spoken(model, QUESTIONS[0], "d2")
            during(1_500) { assertEquals(1, ideaCalls.size); assertEquals(1, decisions.size) }
            spoken(model, QUESTIONS[1], "d3")
            robot.waitUntil(15_000) { "" to MARK + sentence(2) in socket.thinking() }
            spoken(model, QUESTIONS[2], "d4")
            waitForEvent(model, EventKind.NO_ANSWER, "", "тема 2")
            for (index in 3..5) spoken(model, QUESTIONS[index], "d${index + 2}")
            during(1_500) { assertEquals(2, ideaCalls.size); assertEquals(2, decisions.size) }
            spoken(model, QUESTIONS[6], "d8")
            robot.waitUntil(10_000) { ideaCalls.size == 3 && decisions.size == 3 }
        }
    }

    /** D2: an empty short list makes no decision call, and no offer goes out. */
    @Test fun anEmptyShortListMakesNoDecisionCall() {
        ideas = { """{"ideas": []}""" }
        shell.live(OfferTalk(route = ::route)) { _, model, _ ->
            spoken(model, KITE, "d1")
            assertEquals(KITE_HEAD, shownHead(model))
            robot.waitUntil(10_000) { ideaCalls.size == 1 }
            during(1_500) { assertEquals(0, decisions.size); assertFalse(acceptInTriggers()) }
        }
    }

    /**
     * I1, design 6: the wait of 3 s for the ideas counts from the end of the spoken answer, so an idea call that ends while the voice still says
     * the answer makes its offer (the paid walk of the next-step job found an offer lost to a wait from the start of the answer).
     */
    @Test fun ideasThatComeWhileTheVoiceSpeaksMakeTheOffer() {
        ideaDelayMs = 4_500
        val microphone = FakeLiveAudio(realTime = true)
        shell.live(OfferTalk(route = ::route), audio = microphone) { _, model, _ ->
            spoken(model, QUESTIONS[0], "d1")
            robot.waitUntil(10_000) { socket.commentary().any { it.first == "d1" } }
            // The voice says the answer for 6 s.
            socket.emit(outputDelta(OTHER_ANSWER, at, at + 6_000))
            repeat(6) { socket.emit(outputAudio(1, LIVE_RATE)) }
            at += 7_000
            // The microphone sends a quiet block at each look, as on a phone, so the session sees the end of the playback.
            try { robot.waitUntil(20_000) { microphone.capture(ShortArray(LIVE_RATE / 50)); "" to MARK + SKY_SENTENCE in socket.thinking() } }
            catch (failure: AssertionError) {
                throw AssertionError("ideas ${ideaCalls.size}, decisions ${decisions.size}, thinking ${socket.thinking().takeLast(3)}, " +
                    "commentary ${socket.commentary().takeLast(2)}", failure)
            }
            assertEquals(1, decisions.size)
        }
    }

    /**
     * Fix list 1: the idea call starts when the turn of the person ends, before the routing reply, with the words of the person and no answer.
     * Ideas that come 5 s after the end of the turn still make the offer of an answer of 3 s of speech. The stage is empty, and the idea with no
     * entry is the offer (fix list 2: the paid walk got no candidate on a stage with no stored view).
     */
    @Test fun theIdeaCallStartsWhenTheTurnEnds() {
        ideaDelayMs = 5_000
        pick = { input -> listOfNotNull(idOf(input, BEE_TOPIC)) }
        val microphone = FakeLiveAudio(realTime = true)
        val talk = OfferTalk(held = true, route = ::route)
        shell.live(talk, audio = microphone) { _, _, _ ->
            say(QUESTIONS[0], "d1")
            robot.waitUntil(5_000) { ideaCalls.size == 1 && talk.routed.size == 1 }
            assertEquals(listOf("user" to QUESTIONS[0], "user" to NextIdeas.TASK), ideaCalls[0].turns.map { it.role to it.text })
            talk.release.complete(Unit)
            robot.waitUntil(10_000) { socket.commentary().any { it.first == "d1" } }
            // The voice says the answer for 3 s.
            socket.emit(outputDelta(OTHER_ANSWER, at, at + 3_000))
            repeat(3) { socket.emit(outputAudio(1, LIVE_RATE)) }
            at += 4_000
            robot.waitUntil(15_000) { microphone.capture(ShortArray(LIVE_RATE / 50)); "" to MARK + BEE_SENTENCE in socket.thinking() }
            assertEquals(1, decisions.size)
        }
    }

    /**
     * Fix list 4: an idea whose words name a view of another subject gets no entry (the paid idea check bound an idea about tides to the Moon
     * scene). Here the request of a solar battery idea names the sky screen, whose line is far from the idea: a yes sends the request of the idea.
     */
    @Test fun anIdeaNearAViewOfAnotherSubjectSendsItsRequest() {
        ideas = { ideasOf(POWER_IDEA) }
        pick = { input -> listOfNotNull(idOf(input, POWER_TOPIC)) }
        InterestProfile.vectors = { _, texts -> texts.map { if (it in VIEW_LINES) floatArrayOf(0f, 1f) else floatArrayOf(1f, 0f) } }
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, POWER_SENTENCE)
            say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            robot.waitUntil(10_000) { talk.routed.size == 2 }
            assertEquals(POWER_REQUEST, talk.routed.last().decisionContext?.originalUserTurn?.text)
            waitForEvent(model, EventKind.TAKEN, "", POWER_TOPIC)
        }
    }

    /** D2: a task screen on the stage makes no decision call. */
    @Test fun aTaskScreenMakesNoDecisionCall() {
        val talk = OfferTalk(template = appFilePlan("template/collect-stones")) { _, request -> decision(request, "screen", TASK_ANSWER) }
        shell.live(talk) { _, model, _ ->
            spoken(model, TASK, "d1")
            assertEquals(TASK_HEAD, shownHead(model))
            robot.waitUntil(10_000) { ideaCalls.size == 1 }
            during(1_500) { assertEquals(0, decisions.size); assertFalse(acceptInTriggers()) }
        }
    }

    /** D2: the walk through the steps of a new scene holds the decision call, and the offer goes out when the walk ends. */
    @Test fun aWalkHoldsTheDecisionUntilItEnds() {
        pick = { input -> listOfNotNull(idOf(input, BEE_TOPIC)) }
        shell.live(OfferTalk(route = ::route)) { _, model, _ ->
            spoken(model, SKY_REQUEST, "d1")
            robot.waitUntil(20_000) { model.liveWalking }
            robot.waitUntil(10_000) { ideaCalls.size == 1 }
            during(1_500) { assertEquals(0, decisions.size) }
            say(LAST_STEP, "d2", classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.8))
            robot.waitUntil(15_000) { "" to MARK + BEE_SENTENCE in socket.thinking() }
            assertEquals(1, decisions.size)
        }
    }

    /**
     * Alpha 46, B: with a stepped scene on the stage, a step word moves the step and keeps the offer that waits, also when the offer question
     * hears it as a yes. The yes after it takes the offer.
     */
    @Test fun aStepWordOfTheSceneKeepsTheOffer() {
        pick = { input -> listOfNotNull(idOf(input, BEE_TOPIC)) }
        val talk = OfferTalk(route = ::route)
        shell.live(talk) { _, model, _ ->
            spoken(model, SKY_REQUEST, "d1")
            robot.waitUntil(20_000) { model.liveWalking }
            say(LAST_STEP, "d2", classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.8))
            robot.waitUntil(15_000) { "" to MARK + BEE_SENTENCE in socket.thinking() }
            val routed = talk.routed.size
            // The press of the go_to tries for at most 4 s, so the step word goes from the step that shows after it.
            runCatching { robot.waitUntil(6_000) { stepOf(model) == 3 } }
            val before = checkNotNull(stepOf(model))
            val (words, command) = if (before > 1) "Назад" to "back" else "Дальше" to "next"
            say(words, "d3", classified(USER_COMMAND, command, 0.9), classified(USER_OFFER, ACCEPT, 0.9))
            robot.waitUntil(10_000) { stepOf(model) == if (before > 1) before - 1 else 2 }
            during(1_000) { assertTrue(acceptInTriggers()); assertEquals(routed, talk.routed.size) }
            assertFalse(events(model).any { it.kind == EventKind.TAKEN })
            say("Давай", "d4", classified(USER_OFFER, ACCEPT, 0.9))
            robot.waitUntil(10_000) { talk.routed.size == routed + 1 }
            assertEquals(BEE_REQUEST, talk.routed.last().decisionContext?.originalUserTurn?.text)
            waitForEvent(model, EventKind.TAKEN, "", BEE_TOPIC)
        }
    }

    /**
     * M3, M4: with an offer that waits, a yes at 0.4, and a yes with a long question at 0.9, go to the routing step. The routing call lists the
     * ready view of the hint, so it can still open it.
     */
    @Test fun aWeakYesAndAYesWithALongQuestionGoToTheRoutingStep() {
        for ((index, words) in listOf(YES to 0.4, YES_AND_QUESTION to 0.9).withIndex()) {
            val socket = FakeLiveTransport()
            val shell = TemplateShell(ShellFixture("offer-weak-$index"), robot, socket)
            val talk = OfferTalk(route = ::route)
            try {
                shell.live(talk) { _, _, _ ->
                    socket.say(KITE, "d1", 100)
                    robot.waitUntil(30_000) { "" to MARK + SKY_SENTENCE in socket.thinking() }
                    socket.emit(inputDelta(words.first, 3_000, 3_500, "p2"))
                    socket.emit(liveDecision("p2", true, classified(USER_OFFER, ACCEPT, words.second)))
                    socket.emit(liveDelegation("d2", 3_600))
                    robot.waitUntil(10_000) { talk.routed.size == 2 }
                    assertEquals(words.first, talk.routed.last().decisionContext?.originalUserTurn?.text)
                    assertTrue(talk.routed.last().views.any { it.id == SKY_ID })
                }
            } finally { shell.remove() }
        }
    }

    /** O8: a follow screen that names a listed view opens that view with no routing call and no screen call. The hinted view is listed. */
    @Test fun aFollowScreenWithAListedViewOpensIt() {
        val talk = OfferTalk(route = ::route)
        talk.follow = CloudEvent.Follow("screen", "Солнце в небе", "", view = SKY_ID)
        shell.live(talk) { _, model, _ ->
            kiteWithOffer(model, SKY_SENTENCE)
            val routed = talk.routed.size
            voiceOnly(WHY, WHY_ANSWER)
            robot.waitUntil(20_000) { model.stageToolId?.let { id -> appFileOf(model.tools.tools.first { it.id == id })?.startsWith(SKY_HEAD) } == true }
            assertTrue(talk.follows.single().views.any { it.id == SKY_ID })
            assertEquals(routed, talk.routed.size)
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            waitForEvent(model, EventKind.TAKEN, SKY_ID)
        }
    }

    /** F1 to F3: a direct answer at 0.7 or more opens the view before the routing reply, and the same view of the routing step keeps it. */
    @Test fun aSureDirectAnswerOpensTheViewBeforeTheRoutingReply() {
        ViewDecider.decide = { _, words, _, _ -> if (words == KITE) KITE_ID to 0.95 else "none" to 0.9 }
        val talk = OfferTalk(held = true) { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        shell.live(talk) { _, model, _ ->
            socket.say(KITE, "d1", 100)
            robot.waitUntil(20_000) { model.stageToolId != null }
            val early = checkNotNull(model.stageToolId)
            assertTrue(shell.messages(model).last().status in unfinishedStatuses)
            talk.release.complete(Unit)
            shell.waitForTheAnswer(model, 0)
            assertEquals(early, shell.messages(model).last().toolId)
            assertEquals(KITE_HEAD, shownHead(model))
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            assertEquals(1, model.tools.tools.count { appFileOf(it)?.startsWith(KITE_HEAD) == true })
        }
    }

    @Test fun changingTheOpenAiAccountDiscardsALateDirectAnswer() {
        val requested = CompletableDeferred<String>()
        val release = CompletableDeferred<Unit>()
        val cancelled = CompletableDeferred<Boolean>()
        ViewDecider.decide = { key, words, _, _ ->
            if (words != KITE) null else try {
                requested.complete(key)
                withContext(NonCancellable) {
                    release.await()
                    KITE_ID to 0.95
                }
            } finally {
                cancelled.complete(!checkNotNull(kotlinx.coroutines.currentCoroutineContext()[kotlinx.coroutines.Job]).isActive)
            }
        }
        val talk = OfferTalk(held = true) { _, request -> decision(request, "answer", OTHER_ANSWER) }
        shell.live(talk) { scenario, model, _ ->
            socket.say(KITE, "d1", 100)
            val saved = CompletableDeferred<Boolean>()
            try {
                assertEquals("alpha-test-only", runBlocking { withTimeout(10_000) { requested.await() } })
                scenario.onActivity { model.saveKey("sk-test-rotated", AiProvider.OPENAI) { saved.complete(it) } }
                assertTrue(runBlocking { withTimeout(5_000) { saved.await() } })
            } finally {
                release.complete(Unit)
            }
            assertTrue(runBlocking { withTimeout(5_000) { cancelled.await() } })
            assertNull(model.stageToolId)
            talk.release.complete(Unit)
        }
    }

    /** F4, the refusal: a direct answer under 0.7 opens nothing before the routing reply, and the routing step opens the view as before. */
    @Test fun aLowDirectAnswerChangesNothing() {
        ViewDecider.decide = { _, _, _, _ -> KITE_ID to 0.5 }
        val talk = OfferTalk(held = true) { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        shell.live(talk) { _, model, _ ->
            socket.say(KITE, "d1", 100)
            robot.waitUntil(20_000) { talk.routed.size == 1 }
            during(1_500) { assertNull(model.stageToolId) }
            talk.release.complete(Unit)
            shell.waitForTheAnswer(model, 0)
            assertEquals(KITE_HEAD, shownHead(model))
        }
    }

    /** F3: when the routing step gives no screen, the early view leaves the stage, and the chat keeps no card of it. */
    @Test fun anEarlyViewLeavesWhenTheRoutingStepGivesNoScreen() {
        ViewDecider.decide = { _, _, _, _ -> KITE_ID to 0.95 }
        val talk = OfferTalk(held = true) { _, request -> decision(request, "answer", OTHER_ANSWER) }
        shell.live(talk) { _, model, _ ->
            socket.say(KITE, "d1", 100)
            robot.waitUntil(20_000) { model.stageToolId != null }
            talk.release.complete(Unit)
            shell.waitForTheAnswer(model, 0)
            assertNull(shell.messages(model).last().toolId)
            robot.waitUntil(10_000) { model.stageToolId == null && model.tools.tools.none { appFileOf(it)?.startsWith(KITE_HEAD) == true } }
        }
    }

    private fun during(ms: Long, check: () -> Unit) {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) { check(); SystemClock.sleep(50) }
    }

    private companion object {
        const val KITE = "Покажи, как ветер поднимает змея"
        const val KITE_ID = "test.screens.kite_wind"
        const val KITE_HEAD = "scene(\"Ветер и змей\", lang=\"ru\", palette=\"blue\")"
        const val KITE_ANSWER = "Вот змей на ветру."
        const val SKY_ID = "test.screens.sky_steps"
        const val SKY_HEAD = "picture(\"Солнце в небе\", lang=\"ru\")"
        const val SKY_ANSWER = "Вот Солнце в небе."
        const val SKY_OPENER = "Вот путь Солнца по небу за один день."
        const val SKY_TOPIC = "солнце в небе"
        const val SKY_SENTENCE = "Кстати, Солнце за день проходит по небу целую дугу, и это можно проследить."
        const val SKY_REQUEST = "Покажи солнце в небе"
        val SKY_IDEA = Triple(SKY_TOPIC, SKY_SENTENCE, SKY_REQUEST)
        const val BEE_TOPIC = "глаза пчелы"
        const val BEE_SENTENCE = "А у пчелы целых пять глаз, и их можно разглядеть поближе."
        const val BEE_REQUEST = "Покажи глаза пчелы"
        val BEE_IDEA = Triple(BEE_TOPIC, BEE_SENTENCE, BEE_REQUEST)
        const val SKY_LINE = "Три шага показывают путь Солнца по небу"
        /** The Russian lines of the views of the test base. */
        val VIEW_LINES: Set<String> by lazy {
            testContentBase().entries.filter { it.optString("kind") in setOf("screen", "scene") }
                .mapNotNull { it.optJSONObject("line")?.optString("ru")?.takeIf(String::isNotEmpty) }.toSet()
        }
        const val POWER_TOPIC = "солнечные батареи"
        const val POWER_SENTENCE = "Солнечные батареи на крышах превращают солнечный свет в электричество."
        const val POWER_REQUEST = "Покажи, как Солнце в небе заряжает солнечные батареи"
        val POWER_IDEA = Triple(POWER_TOPIC, POWER_SENTENCE, POWER_REQUEST)
        const val TASK = "Дай задачку про камешки"
        const val TASK_ANSWER = "Вот задачка."
        const val TASK_HEAD = "collect(\"Собери 5\", lang=\"ru\", palette=\"green\")"
        const val OTHER_ANSWER = "Хороший вопрос, вот ответ."
        const val YES = "Да"
        const val SHOW = "Покажи"
        const val SHOW_MOON = "Покажи луну"
        const val HOW_SUN = "А как оно идёт по небу?"
        const val NO = "Не надо"
        const val YES_AND_QUESTION = "Да, а почему небо синее днём и красное вечером?"
        const val LAST_STEP = "Покажи третий шаг"
        const val WHY = "А почему змей не падает?"
        const val WHY_ANSWER = "Ветер давит на змея снизу и держит его."
        val QUESTIONS = listOf("А почему змей не падает?", "А из чего делают змея?", "А как высоко он летит?", "А почему дует ветер?",
            "А где самый сильный ветер?", "А что такое ураган?", "А как летает птица?")

        fun sentence(index: Int) = "Кстати, про тему $index есть кое-что интересное."

        /** The answer of the idea call with the ideas (topic, sentence, request), each an own idea of the call. */
        fun ideasOf(vararg ideas: Triple<String, String, String>) = JSONObject().put("ideas", JSONArray(ideas.map { (topic, sentence, request) ->
            JSONObject().put("topic", topic).put("sentence", sentence).put("request", request).put("liked", 0)
        })).toString()

        /** The neutral id of the line of [topic] in the input of the decision call, or null. */
        fun idOf(input: String, topic: String) = input.lines().firstOrNull { it.substringAfter(": ").startsWith("$topic. ") }?.substringBefore(':')
    }
}
