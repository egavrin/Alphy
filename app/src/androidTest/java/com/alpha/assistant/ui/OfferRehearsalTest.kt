package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol.ACCEPT
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The voice job of 2026-12-02 with scripted replies on the test base: offers (views plan O1 to O4, O7), the fast yes (M2 to M4), the stops of a
 * path (paths design 6.2), and the fast open of a stored view (F1 to F4). Each part has its main case and one refusal. The views are ready
 * screens of the test base, because the test emulators have no WebView that runs a 3D scene.
 */
class OfferRehearsalTest {
    private val fixture = ShellFixture("offer")
    private val robot = ShellRobot("offer")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    private val decide = ViewDecider.decide

    @Before fun base() = use(testContentBase())

    private fun use(base: ContentBase) {
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
    }

    @After fun remove() {
        try { shell.remove() } finally {
            ViewDecider.decide = decide
            ContentBase.use(null)
            LibrarySearch.use(null)
            LibrarySearch.failedScenes.clear()
        }
    }

    /** The scripted chat: [route] gives the routing decision of each request text. With [held], the first routing reply waits for [release]. */
    private class OfferTalk(held: Boolean = false, private val route: (String, CloudRequest) -> JSONObject) : ChatProvider {
        val calls = CopyOnWriteArrayList<CloudRequest>()
        val routed = CopyOnWriteArrayList<CloudRequest>()
        /** The follow calls of voice-only turns, and the scripted decision that each one gets, or nothing. */
        val follows = CopyOnWriteArrayList<CloudRequest>()
        @Volatile var follow: CloudEvent.Follow? = null
        val release = if (held) CompletableDeferred() else CompletableDeferred(Unit)
        private val templates = AgentScriptProvider(NO_TEMPLATE)
        private val plans = AgentScriptProvider(appFilePlan("calc"))
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            val stage = request.generationStage
            if (stage != null) {
                if (TemplateTalk.EARLY_BRIEF in request.turns.last().text) awaitCancellation()
                calls += request
                return (if (stage == APP_FILE_TEMPLATE) templates else plans).respond(key, request, session, emit)
            }
            if (request.follow) { follows += request; follow?.let { emit(it) }; return }
            routed += request
            release.await()
            emit(CloudEvent.RoundComplete(route(request.decisionContext?.originalUserTurn?.text.orEmpty(), request).toString(), false))
        }
    }

    /** A routing decision of [kind]. The view keys go only with listed views, as the schema of the routing step sends them. */
    private fun decision(request: CloudRequest, kind: String, text: String, view: String = "", offer: String = "", offerText: String = "") =
        JSONObject(chatDecision(kind, text, if (kind == "answer") "" else "The view")).put("show", kind == "screen").put("family", "explain").apply {
            if (request.views.isNotEmpty()) put("view", view).put("offer", offer).put("offer_text", offerText)
        }

    /** The first turn of each test: the kite screen with an offer of the sky screen. */
    private fun kiteThenSky(text: String, request: CloudRequest) = when (text) {
        KITE -> decision(request, "screen", KITE_ANSWER, KITE_ID, SKY_ID, OFFER)
        else -> decision(request, "screen", SKY_ANSWER, request.waitingOffer.orEmpty())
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

    /** The first line of the stored app file of the latest answer. A pair of the fast yes is complete before its request starts, so this waits for the app. */
    private fun shownHead(model: ShellViewModel): String {
        try { robot.waitUntil(20_000) { shell.messages(model).last().toolId != null } }
        catch (failure: AssertionError) { throw AssertionError(shell.messages(model).takeLast(4).map { "${it.role}:${it.status}:${it.text.take(40)}" }.toString(), failure) }
        val app = checkNotNull(shell.messages(model).last().toolId)
        robot.waitUntil(10_000) { model.tools.tools.any { it.id == app } }
        return checkNotNull(shell.finalFile(model, app)).lineSequence().first()
    }

    private fun acceptInTriggers() = socket.sentOf("session.update").lastOrNull()?.getJSONObject("session")?.getJSONArray("triggers")
        ?.toString()?.contains("\"$ACCEPT\"") == true

    /** O1 to O4: the offer goes out after its view is visible, the next routing step gets the offers of the talk, and «да» opens the view. */
    @Test fun anOfferWaitsForItsViewAndYesOpensIt() {
        val talk = OfferTalk(route = ::kiteThenSky)
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            assertEquals(KITE_HEAD, shownHead(model))
            robot.waitUntil(10_000) { "" to MARK + OFFER in socket.thinking() }
            // The answer of the screen went on the hand-off at its start, and the offer is a second text after it (O3).
            assertTrue(socket.sent.indexOfFirst { OFFER in it } > socket.sent.indexOfFirst { KITE_ANSWER in it })
            assertTrue(acceptInTriggers())
            spoken(model, YES, "d2")
            val routed = talk.routed.last()
            assertEquals(listOf(SKY_ID), routed.offered)
            assertEquals(SKY_ID, routed.waitingOffer)
            assertTrue(routed.views.any { it.id == SKY_ID })
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            assertFalse(acceptInTriggers())
        }
    }

    /**
     * O1, the refusal: an offer of a view that the routing step did not list reaches no voice. The decision then offers nothing, so the open
     * stop gets the offer of its next stop (fix 1).
     */
    @Test fun anUnlistedOfferReachesNoVoice() {
        val talk = OfferTalk { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID, "test.screens.gone", OFFER) }
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            assertEquals(KITE_HEAD, shownHead(model))
            during(1_000) { assertFalse(socket.sent.any { OFFER in it }) }
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
        }
    }

    /** M2, M3: with an offer that waits, a short yes at 0.6 or more opens the view with no routing call, and the voice says its opener. */
    @Test fun aYesOpensTheOfferWithNoRoutingCall() {
        val talk = OfferTalk(route = ::kiteThenSky)
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            robot.waitUntil(10_000) { "" to MARK + OFFER in socket.thinking() }
            val routed = talk.routed.size
            spoken(model, YES, "d2", classified(USER_COMMAND, ACCEPT, 0.9))
            robot.waitUntil(10_000) { "d2" to MARK + SKY_OPENER in socket.commentary() }
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
            assertEquals(listOf("user" to YES, "assistant" to SKY_OPENER), shell.messages(model).takeLast(2).map { it.role to it.text })
            assertFalse(acceptInTriggers())
        }
    }

    /** M3, the refusal, and M4: a yes at 0.4, and a yes with a question at 0.9, go to the routing step. */
    @Test fun aWeakYesAndAYesWithAQuestionGoToTheRoutingStep() {
        for ((index, words) in listOf(YES to 0.4, YES_AND_QUESTION to 0.9).withIndex()) {
            val socket = FakeLiveTransport()
            val shell = TemplateShell(ShellFixture("offer-weak-$index"), robot, socket)
            val talk = OfferTalk(route = ::kiteThenSky)
            try {
                shell.live(talk) { _, model, _ ->
                    socket.say(KITE, "d1", 100)
                    robot.waitUntil(30_000) { "" to MARK + OFFER in socket.thinking() }
                    socket.emit(inputDelta(words.first, 3_000, 3_500, "p2"))
                    socket.emit(liveDecision("p2", true, classified(USER_COMMAND, ACCEPT, words.second)))
                    socket.emit(liveDelegation("d2", 3_600))
                    robot.waitUntil(10_000) { talk.routed.size == 2 }
                    assertEquals(words.first, talk.routed.last().decisionContext?.originalUserTurn?.text)
                }
            } finally { shell.remove() }
        }
    }

    /**
     * Paths design 6.2 and O7: with a stop on the stage, the search text holds the title of the shown screen, the routing step gets the next stop
     * with its bridge sentence, an offer with no sentence takes it, and «дальше» opens the stop with no routing call.
     */
    @Test fun aStopOffersTheNextStopAndNextOpensIt() {
        val talk = OfferTalk { text, request ->
            if (text == KITE) decision(request, "screen", KITE_ANSWER, KITE_ID) else decision(request, "answer", MORE_ANSWER, offer = SKY_ID)
        }
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            // The next hand-off reads the stage app, which the bridge sets when the answer completes.
            robot.waitUntil(10_000) { model.stageToolId != null }
            spoken(model, MORE, "d2")
            val views = talk.routed.last().views
            // O7: «А ещё что есть?» names nothing, and the title «Ветер и змей» of the stage finds the kite screen.
            assertTrue(views.map { it.id }.toString(), views.any { it.id == KITE_ID })
            val next = views.single { it.id == SKY_ID }
            assertTrue(next.line.endsWith("The next stop after the shown screen, on the path test.paths.walk."))
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
            val routed = talk.routed.size
            spoken(model, NEXT, "d3", classified(USER_COMMAND, "next", 0.9))
            robot.waitUntil(10_000) { "d3" to MARK + SKY_OPENER in socket.commentary() }
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
        }
    }

    /**
     * Paths design 6.2, views job fix 1: a routing decision that opens a stop and gives no offer gets the offer of the next stop with its bridge
     * sentence when the view is visible, and «да» then opens the next stop with no routing call.
     */
    @Test fun aDirectOpenOfAStopOffersTheNextStop() {
        val talk = OfferTalk { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
            assertTrue(acceptInTriggers())
            val routed = talk.routed.size
            spoken(model, YES, "d2", classified(USER_COMMAND, ACCEPT, 0.9))
            robot.waitUntil(10_000) { "d2" to MARK + SKY_OPENER in socket.commentary() }
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
        }
    }

    /** Paths design 6.1, the refusal: a stop whose entry the base does not have is no view of the routing step. */
    @Test fun aStopWithAnUnknownEntryIsNoView() {
        useWithPath("test.paths.broken", KITE_ID to GONE_BRIDGE, "test.screens.gone" to null)
        val talk = OfferTalk { text, request ->
            if (text == KITE) decision(request, "screen", KITE_ANSWER, KITE_ID) else decision(request, "answer", MORE_ANSWER, offer = "test.screens.gone")
        }
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            // The next hand-off reads the stage app, which the bridge sets when the answer completes.
            robot.waitUntil(10_000) { model.stageToolId != null }
            spoken(model, MORE, "d2")
            val views = talk.routed.last().views
            assertTrue(views.any { it.id == SKY_ID })
            assertFalse(views.any { it.id == "test.screens.gone" })
            during(1_000) { assertFalse(socket.sent.any { GONE_BRIDGE in it }) }
        }
    }

    /**
     * Paths design 6.2 with a stepped stop (the paid walk of 2026-12-02): the host holds its offer of the next stop while the walk through steps
     * runs (views design 7.3), a spoken command on the stop keeps it, and «дальше» then opens the next stop with no routing call.
     */
    @Test fun aWalkThroughStepsHoldsTheOfferOfTheNextStop() {
        useWithPath("test.paths.sky_walk", KITE_ID to WALK_BRIDGE, SKY_ID to DAY_BRIDGE, DAY_ID to null)
        val talk = OfferTalk { text, request ->
            if (text == KITE) decision(request, "screen", KITE_ANSWER, KITE_ID) else decision(request, "answer", MORE_ANSWER, offer = SKY_ID)
        }
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            // The next hand-off reads the stage app, which the bridge sets when the answer completes.
            robot.waitUntil(10_000) { model.stageToolId != null }
            spoken(model, MORE, "d2")
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
            spoken(model, YES, "d3", classified(USER_COMMAND, ACCEPT, 0.9))
            assertEquals(SKY_HEAD, shownHead(model))
            robot.waitUntil(10_000) { model.liveWalking }
            during(1_000) { assertFalse("" to MARK + DAY_BRIDGE in socket.thinking()) }
            say(LAST_STEP, "d4", classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.8))
            robot.waitUntil(10_000) { "" to MARK + DAY_BRIDGE in socket.thinking() }
            // «Дальше» opens the next stop only at the last step: the press of the command stores the step a moment after its sentence, and
            // the controller refuses a new view while that press runs (widget_busy).
            robot.waitUntil(10_000) { model.stageToolId?.let { ShownScreen.of(shell.stored(model, it))?.step?.index } == 3 && !model.tools.busy }
            val routed = talk.routed.size
            spoken(model, NEXT, "d5", classified(USER_COMMAND, "next", 0.9))
            assertEquals(DAY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
        }
    }

    /**
     * O8, O9 (views job, part 1): on a stop of a path, the follow call of a voice-only turn gets the views of the turn with the next stop, and the
     * offer of the next stop that the direct open gave (fix 1). A drawn follow screen keeps the stop and the offer that waits, and the host does
     * not offer the stop again. A second voice-only turn keeps that offer, and «дальше» then opens the next stop with no routing call.
     */
    @Test fun aVoiceOnlyTurnOnAStopKeepsThePathAndOffersTheNextStop() {
        val talk = OfferTalk { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        talk.follow = CloudEvent.Follow("screen", "Змей и ветер", "")
        shell.live(talk) { _, model, phases ->
            spoken(model, KITE, "d1")
            robot.waitUntil(10_000) { model.stageToolId != null }
            val stop = model.stageToolId
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
            voiceOnly(WHY, WHY_ANSWER)
            robot.waitUntil(10_000) { talk.follows.size == 1 }
            val request = talk.follows.single()
            assertTrue(request.views.map { it.id }.toString(),
                request.views.singleOrNull { it.id == SKY_ID }?.line?.endsWith("The next stop after the shown screen, on the path test.paths.walk.") == true)
            assertEquals(listOf(SKY_ID), request.offered)
            assertEquals(SKY_ID, request.waitingOffer)
            // The drawn screen of the follow call counts as none, because the stop stays.
            robot.waitUntil(10_000) { phases.count { it == "follow:none" } == 1 }
            assertEquals(stop, model.stageToolId)
            assertEquals(1, socket.thinking().count { it.second == MARK + WALK_BRIDGE })
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            talk.follow = CloudEvent.Follow("none", "", "")
            voiceOnly(WHY_AGAIN, WHY_ANSWER)
            robot.waitUntil(10_000) { phases.count { it == "follow:none" } == 2 }
            assertEquals(SKY_ID, talk.follows.last().waitingOffer)
            assertEquals(listOf(SKY_ID), talk.follows.last().offered)
            val routed = talk.routed.size
            spoken(model, NEXT, "d2", classified(USER_COMMAND, "next", 0.9))
            assertEquals(SKY_HEAD, shownHead(model))
            assertEquals(routed, talk.routed.size)
            assertEquals(emptyList<CloudRequest>(), talk.calls)
        }
    }

    /** O8: a follow screen that names a listed view opens that view with no routing call and no screen call. */
    @Test fun aFollowScreenWithAListedViewOpensIt() {
        val talk = OfferTalk { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        talk.follow = CloudEvent.Follow("screen", "Солнце в небе", "", view = SKY_ID)
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            robot.waitUntil(10_000) { model.stageToolId != null }
            val routed = talk.routed.size
            voiceOnly(WHY, WHY_ANSWER)
            robot.waitUntil(20_000) { model.stageToolId?.let { id -> appFileOf(model.tools.tools.first { it.id == id })?.startsWith(SKY_HEAD) } == true }
            assertEquals(routed, talk.routed.size)
            assertEquals(emptyList<CloudRequest>(), talk.calls)
        }
    }

    /** O8, the refusal: an offer of the follow call that the turn did not list reaches no voice, and the host offers the next stop instead. */
    @Test fun anUnlistedFollowOfferReachesNoVoice() {
        val talk = OfferTalk { _, request -> decision(request, "screen", KITE_ANSWER, KITE_ID) }
        talk.follow = CloudEvent.Follow("none", "", "", offer = "test.screens.gone", offerText = OFFER)
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            robot.waitUntil(10_000) { model.stageToolId != null }
            voiceOnly(WHY, WHY_ANSWER)
            robot.waitUntil(10_000) { "" to MARK + WALK_BRIDGE in socket.thinking() }
            during(1_000) { assertFalse(socket.sent.any { OFFER in it }) }
        }
    }

    /** The test base with a path [id] of [stops]: each stop is an entry and the bridge sentence to the next stop, or null. */
    private fun useWithPath(id: String, vararg stops: Pair<String, String?>) {
        val test = testContentBase()
        val catalog = JSONObject(androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().context.assets
            .open("content/catalog.json").use { it.readBytes().decodeToString() })
        catalog.getJSONArray("entries").put(JSONObject().put("id", id).put("kind", "path")
            .put("names", JSONObject().put("en", org.json.JSONArray().put(id))).put("line", JSONObject().put("en", "A test path"))
            .put("stops", org.json.JSONArray(stops.mapIndexed { index, (entry, bridge) ->
                JSONObject().put("id", "s$index").put("entry", entry).put("domain", "physics")
                    .apply { bridge?.let { put("bridge", JSONObject().put("ru", it).put("en", "Next?")) } }
            })))
        use(ContentBase(catalog.toString()) { path -> checkNotNull(test.open(path)) { path } })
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
        val talk = OfferTalk(held = true) { _, request -> decision(request, "answer", MORE_ANSWER) }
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
        // The word search of the test base lists the sky screen for «солнцу в небе», so the routing step can offer it (O1 refuses an unlisted offer).
        const val KITE = "Покажи, как ветер поднимает змея к солнцу в небе"
        const val KITE_ID = "test.screens.kite_wind"
        const val KITE_HEAD = "scene(\"Ветер и змей\", lang=\"ru\", palette=\"blue\")"
        const val KITE_ANSWER = "Вот змей на ветру."
        const val SKY_ID = "test.screens.sky_steps"
        const val SKY_HEAD = "picture(\"Солнце в небе\", lang=\"ru\")"
        const val SKY_ANSWER = "Вот Солнце в небе."
        const val SKY_OPENER = "Хочешь проследить за Солнцем?"
        const val OFFER = "Хочешь посмотреть, как Солнце идёт по небу?"
        const val YES = "Да"
        const val YES_AND_QUESTION = "Да, а почему небо синее?"
        const val MORE = "А ещё что есть?"
        const val MORE_ANSWER = "Есть ещё путь Солнца по небу."
        const val NEXT = "Дальше"
        const val WALK_BRIDGE = "Хочешь проследить путь Солнца по небу?"
        const val GONE_BRIDGE = "Хочешь посмотреть то, чего нет?"
        const val DAY_ID = "space.sky.day_parts"
        const val DAY_HEAD = "scene(\"Части суток\", lang=\"ru\", palette=\"blue\")"
        const val DAY_BRIDGE = "Хочешь посмотреть, как меняется небо от утра до ночи?"
        const val LAST_STEP = "Покажи третий шаг"
        const val WHY = "А почему змей не падает?"
        const val WHY_AGAIN = "А если ветер стихнет?"
        const val WHY_ANSWER = "Ветер давит на змея снизу и держит его."
    }
}
