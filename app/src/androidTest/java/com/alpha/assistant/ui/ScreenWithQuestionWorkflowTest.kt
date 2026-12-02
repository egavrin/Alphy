package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.agent.AppFileNames
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.tools.send
import com.alpha.assistant.ui.DataTalk.Companion.DATA_BRIEF
import com.alpha.assistant.ui.DataTalk.Companion.DATA_TEXT
import com.alpha.assistant.data.Source
import com.alpha.assistant.ui.DataTalk.Companion.PLANETS
import com.alpha.assistant.ui.DataTalk.Companion.PLANETS_FRAME
import com.alpha.assistant.ui.DataTalk.Companion.PLANETS_SOURCE
import com.alpha.assistant.ui.DataTalk.Companion.SEARCHED_REQUEST
import com.alpha.assistant.voice.FakeLiveTransport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The screen that starts with the question (design of 2026-12-01): the frame of a spoken data screen during its search (move A), its data
 * call beside the grounded decision (move B), and the end of each early call at a stop, an error, or a new request (M5). The real shell,
 * kit, and sandbox run with a scripted provider whose gates hold each phase.
 */
class ScreenWithQuestionWorkflowTest {
    private val fixture = ShellFixture("screen-question")
    private val robot = ShellRobot("screen-question")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    @After fun remove() = shell.remove()

    /** M1 and M2: the frame shows under the work card during the search, the data call starts with the result, and the data screen takes it. */
    @Test fun aSearchedDataScreenShowsItsFrameAndTakesItsDataCall() {
        val talk = SearchTalk()
        shell.live(talk) { _, model, phases ->
            socket.say(SEARCHED_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { framed(model) && stageHasText(robot, COLUMN) }
            assertTrue(stageHasText(robot, "Ищу: $SEARCHED_REQUEST"))
            // The frame waits for its rows, so it says nothing of an empty list.
            assertFalse(stageHasText(robot, robot.text(R.string.tool_records_empty)))
            assertTrue(talk.data.isEmpty())
            talk.found.complete(Unit)
            robot.waitUntil(30_000) { talk.data.isNotEmpty() }
            // The data call starts before the grounded decision, with the request and the excerpts, and with no brief and no voice words.
            assertFalse(talk.grounded.isCompleted)
            val input = talk.data.single().turns.single().text
            assertTrue(input, input.startsWith("User request: $SEARCHED_REQUEST\nWidget brief: \nSources") && "\nSource [1] excerpt: " in input)
            assertFalse(input, "Reply excerpt" in input || AppFilePrompt.load(fixture.context).dialogue in input || DATA_TEXT in input)
            talk.grounded.complete(Unit)
            val app = shell.shown(model)
            // The host check read the values of the early call: each number is in the excerpts, so the form keeps its source line.
            val file = checkNotNull(shell.finalFile(model, app.id))
            assertTrue(file, file.startsWith(PLANETS.substringBefore("say = ")) && "\nsource = source(\"example.org\", \"" in file)
            assertEquals(1, talk.data.size)
            assertEquals(listOf("frame", "found", "data", "decision"), talk.order)
            assertEquals(listOf("$START:frame", "$START:data", "$USED:frame", "$USED:data"), phases.filter { it.startsWith(START) || it.startsWith(USED) }
                .filter { ':' in it })
            assertNull(model.liveWorkCard)
        }
    }

    /**
     * Review of 2026-12-02, finding 1: a second search round (spec 7.4) ends after the data call of the first round started with the excerpts
     * that missed the facts. That call stops, and the data screen makes its data with the sources of both rounds.
     */
    @Test fun aSecondSearchRoundStopsTheDataCallOfTheFirstRound() {
        val talk = SearchTalk(secondRound = true)
        shell.live(talk) { _, model, phases ->
            socket.say(SEARCHED_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { framed(model) }
            talk.found.complete(Unit)
            robot.waitUntil(30_000) { "again" in talk.order }
            talk.grounded.complete(Unit)
            shell.shown(model)
            assertEquals(2, talk.data.size)
            val input = talk.data.last().turns.single().text
            assertTrue(input, "\nSource [2] excerpt: " in input && DATA_BRIEF in input)
            assertTrue(phases.toString(), "$CANCELED:data" in phases)
            assertFalse(phases.toString(), "$USED:data" in phases)
        }
    }

    /** Review of 2026-12-02, item 1: the two queries of one round end with one done, so the round does not stop its own data call. */
    @Test fun aRoundOfTwoQueriesKeepsItsDataCall() {
        val talk = SearchTalk(twoQueries = true)
        shell.live(talk) { _, model, phases ->
            socket.say(SEARCHED_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { framed(model) }
            talk.found.complete(Unit)
            robot.waitUntil(30_000) { talk.data.isNotEmpty() }
            talk.grounded.complete(Unit)
            shell.shown(model)
            assertEquals(1, talk.data.size)
            assertTrue("\nSource [2] excerpt: " in talk.data.single().turns.single().text)
            assertTrue(phases.toString(), "$USED:data" in phases)
            assertFalse(phases.toString(), "$CANCELED:data" in phases)
        }
    }

    /** M6 and M1: a decision with no screen drops the frame and the data call, and the frame leaves the stage with the work card. */
    @Test fun aFrameLeavesWithTheWorkCardWhenTheDecisionIsNoScreen() {
        val talk = SearchTalk(decision = chatDecision("answer", "Год Марса длится 687 дней."), dataGate = CompletableDeferred())
        shell.live(talk) { _, model, phases ->
            socket.say(SEARCHED_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { framed(model) }
            talk.found.complete(Unit)
            robot.waitUntil(30_000) { talk.data.isNotEmpty() }
            talk.grounded.complete(Unit)
            shell.waitForTheAnswer(model, 0)
            assertNoEarlyCallAndNoFrame(model, talk)
            assertTrue(phases.toString(), phases.containsAll(listOf("$CANCELED:frame", "$CANCELED:data")))
            assertNull(model.stageToolId)
        }
    }

    @Test fun aStopDuringTheSearchEndsTheFrame() = ended(Phase.SEARCH) { model, _ -> robot.instrumentation.runOnMainSync { model.cancelRequest() } }

    @Test fun aStopAfterTheSearchEndsTheFrameAndTheDataCall() = ended(Phase.DATA) { model, _ -> robot.instrumentation.runOnMainSync { model.cancelRequest() } }

    @Test fun anErrorDuringTheSearchEndsTheFrame() = ended(Phase.SEARCH, CloudFailure("search_failed", "The search failed.")) { _, talk ->
        talk.found.complete(Unit)
    }

    @Test fun anErrorAfterTheSearchEndsTheFrameAndTheDataCall() = ended(Phase.DATA, CloudFailure("network", "The network failed.")) { _, talk ->
        talk.grounded.complete(Unit)
    }

    /** M5: a new spoken request waits for the request before it, whose end leaves no early call and no frame for the new request. */
    @Test fun aNewRequestDuringTheSearchFindsNoFrame() = ended(Phase.SEARCH, next = true) { model, talk ->
        socket.say(ANSWER_REQUEST, "d2", 2_000)
        robot.waitUntil(30_000) { shell.messages(model).size == 4 && talk.routed.size == 1 }
        talk.found.complete(Unit)
        talk.grounded.complete(Unit)
    }

    @Test fun aNewRequestAfterTheSearchFindsNoFrame() = ended(Phase.DATA, next = true) { model, talk ->
        socket.say(ANSWER_REQUEST, "d2", 2_000)
        robot.waitUntil(30_000) { shell.messages(model).size == 4 && talk.routed.size == 1 }
        talk.grounded.complete(Unit)
    }

    private enum class Phase { SEARCH, DATA }

    /**
     * A searched data request held in [phase]: the frame shows (SEARCH), or the data call also runs (DATA). Then [end] stops the request, lets
     * the [fault] of the phase come, or ([next]) says a new request first. After the end no early call of the request runs, and the stage
     * shows no frame and no work card of it. A stop or a fault ends with no screen, and a new request follows an answer.
     */
    private fun ended(phase: Phase, fault: CloudFailure? = null, next: Boolean = false, end: (ShellViewModel, SearchTalk) -> Unit) {
        val talk = SearchTalk(decision = if (next) chatDecision("answer", "Год Марса длится 687 дней.") else SearchTalk.DATA,
            searchFault = fault.takeIf { phase == Phase.SEARCH }, fault = fault.takeIf { phase == Phase.DATA }, dataGate = CompletableDeferred())
        shell.live(talk) { _, model, phases ->
            socket.say(SEARCHED_REQUEST, "d1", 100)
            robot.waitUntil(30_000) { framed(model) && talk.frames.isNotEmpty() }
            if (phase == Phase.DATA) {
                talk.found.complete(Unit)
                robot.waitUntil(30_000) { talk.data.isNotEmpty() }
            }
            end(model, talk)
            if (next) robot.waitUntil(60_000) { talk.routed.size == 2 }
            else robot.waitUntil(30_000) { shell.messages(model).last().status !in unfinishedStatuses }
            assertNoEarlyCallAndNoFrame(model, talk)
            assertTrue(phases.toString(), "$CANCELED:frame" in phases && (phase == Phase.SEARCH || "$CANCELED:data" in phases))
            assertNull(model.stageToolId)
        }
    }

    /** No early call of [SEARCHED_REQUEST] runs, and the stage shows no frame and no work card of it. */
    private fun assertNoEarlyCallAndNoFrame(model: ShellViewModel, talk: SearchTalk) {
        robot.waitUntil(30_000) { talk.running.get() == 0 }
        // The stage reads its nodes one frame after the state, so the frame goes first, and then it must stay away.
        robot.waitUntil { !stageHasText(robot, COLUMN) }
        during(500) {
            assertFalse(framed(model))
            assertFalse(model.tools.stagePreviews.current?.operationId.orEmpty().endsWith(":${AppFileNames.EARLY_DATA}"))
            assertFalse(stageHasText(robot, COLUMN))
            assertFalse(model.liveWorkCard.orEmpty().endsWith(SEARCHED_REQUEST))
        }
    }

    private fun framed(model: ShellViewModel) = model.tools.stagePreviews.current?.operationId.orEmpty().endsWith(":${AppFileNames.EARLY_FRAME}")

    private companion object {
        const val START = AppFileNames.EARLY_PLAN_START
        const val USED = AppFileNames.EARLY_PLAN_USED
        const val CANCELED = AppFileNames.EARLY_PLAN_CANCELED
        /** A column name of the frame and of the table of [PLANETS]. */
        const val COLUMN = "Год, дней"
        const val ANSWER_REQUEST = "Спасибо"
    }
}

/**
 * The scripted provider of a spoken data screen with a search (moves A and B). The routing call of [SEARCHED_REQUEST] starts the search
 * with the decision [DATA] and waits for [found]. It throws [searchFault], or gives the result with [PLANETS_SOURCE]. Then it waits for
 * [grounded], and it throws [fault] or gives [decision]. A frame call answers [PLANETS_FRAME]. A data call waits for [dataGate] and answers
 * [PLANETS]. Each other early call waits for its cancel, and each other request gets an answer. [running] counts the generation calls of
 * [SEARCHED_REQUEST] that run.
 */
internal class SearchTalk(private val decision: String = DATA, private val searchFault: CloudFailure? = null, private val fault: CloudFailure? = null,
    private val dataGate: CompletableDeferred<Unit> = CompletableDeferred(Unit), private val secondRound: Boolean = false,
    private val twoQueries: Boolean = false) : ChatProvider {
    /** Complete when the first data call arrives. With [secondRound], a second search round with [SECOND_SOURCE] then ends ("again"). */
    private val firstData = CompletableDeferred<Unit>()
    val found = CompletableDeferred<Unit>()
    val grounded = CompletableDeferred<Unit>()
    val frames = CopyOnWriteArrayList<CloudRequest>()
    val data = CopyOnWriteArrayList<CloudRequest>()
    val routed = CopyOnWriteArrayList<CloudRequest>()
    /** The events of the request in their order: frame, found, data, and decision. */
    val order = CopyOnWriteArrayList<String>()
    val running = AtomicInteger()

    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        if (request.follow) return emit(CloudEvent.Follow("none", "", ""))
        val input = request.turns.lastOrNull()?.text.orEmpty()
        if (request.generationStage != null) {
            if (SEARCHED_REQUEST !in input) awaitCancellation()
            running.incrementAndGet()
            try {
                when {
                    ChatToolReply.SEARCH_FRAME in input -> { frames += request; order += "frame"; Scripted.Text(PLANETS_FRAME).send(emit) }
                    "\nSource [1] excerpt: " in input -> { data += request; order += "data"; firstData.complete(Unit); dataGate.await(); Scripted.Text(PLANETS).send(emit) }
                    else -> awaitCancellation()
                }
            } finally { running.decrementAndGet() }
            return
        }
        routed += request
        when (request.decisionContext?.originalUserTurn?.text) {
            SEARCHED_REQUEST -> {
                val first = ChatToolReply.decode(DATA, allowScreen = true)
                emit(CloudEvent.Search("searching", decision = first))
                found.await()
                searchFault?.let { throw it }
                order += "found"
                emit(CloudEvent.Search("found", listOf(PLANETS_SOURCE), first, done = !twoQueries))
                // The second query of the same round: a round ends with one done (CloudProvider.searchRound).
                if (twoQueries) emit(CloudEvent.Search("found", listOf(SECOND_SOURCE), first, done = true))
                if (secondRound) {
                    firstData.await()
                    emit(CloudEvent.Search("searching", decision = first))
                    emit(CloudEvent.Search("found", listOf(SECOND_SOURCE), first, done = true))
                    order += "again"
                }
                grounded.await()
                fault?.let { throw it }
                order += "decision"
                emit(CloudEvent.RoundComplete(decision, false))
            }
            else -> emit(CloudEvent.RoundComplete(chatDecision("answer", "Пожалуйста."), false))
        }
    }

    companion object {
        /** The searched data screen of [SEARCHED_REQUEST]. */
        val DATA = JSONObject(chatDecision("screen", DATA_TEXT, DATA_BRIEF)).put("search", "required").put("show", true).put("family", "data")
            .toString()
        /** The source of a second search round. */
        val SECOND_SOURCE = Source("Планеты 2", "https://example.net/planets", "Год Меркурия длится 88 дней.")
    }
}
