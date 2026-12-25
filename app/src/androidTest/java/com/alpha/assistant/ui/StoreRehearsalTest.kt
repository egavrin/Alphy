package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.data.Draft
import com.alpha.assistant.store.CourseProgress
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreFixtures.ARCH
import com.alpha.assistant.store.StoreFixtures.ARCH_PICTURE
import com.alpha.assistant.store.StoreFixtures.ARCH_SIDE
import com.alpha.assistant.store.StoreFixtures.ARCH_STEPS
import com.alpha.assistant.store.StoreFixtures.CABLE
import com.alpha.assistant.store.StoreFixtures.CABLE_STEPS
import com.alpha.assistant.store.StoreFixtures.DECK
import com.alpha.assistant.store.StoreFixtures.DECK_STEPS
import com.alpha.assistant.store.StoreLog
import com.alpha.assistant.store.StoreRecord
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.VectorPictures
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveProtocol.ACCEPT
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_OFFER
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.classified
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName

/**
 * The lessons from the Content Store (A1, A5 to A10) with a fake store on loopback, a scripted chat, and a scripted voice. The pack has
 * invented ids about bridges (A10), and its views are pictures, because the test emulators run no 3D scene. Each test writes the store
 * records of its run to store-rehearsal-<test>.json in the external files directory of the app.
 */
class StoreRehearsalTest {
    @get:Rule val name = TestName()
    private val fixture = ShellFixture("store")
    private val robot = ShellRobot("store")
    private val socket = FakeLiveTransport()
    private val voice = ScriptedLiveVoice(socket, robot)
    private val shell = TemplateShell(fixture, robot, socket)
    private val store = StoreFixtures.FakeStore(answer = { question -> if (question == CABLE_TITLE) StoreFixtures.only(CABLE) else StoreFixtures.BRIDGES })
    private val decideView = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    private val decisions = CopyOnWriteArrayList<String>()
    @Volatile private var waitMet = false

    private val mapDir get() = java.io.File(fixture.context.filesDir, "${fixture.store.databaseName}-my-map")

    @Before fun base() {
        mapDir.deleteRecursively()
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        ViewDecider.decide = { _, _, _, _ -> null }
        NextIdeas.ask = { _, _, _ -> JSONObject().put("ideas", JSONArray()).toString() }
        NextStepDecider.decide = { _, input, ids, _ -> decisions += input; ids.take(1) }
        LiveVoiceBridge.waitProbe = { _, _ -> waitMet }
    }

    @After fun remove() {
        try {
            java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "store-rehearsal-${name.methodName}.json")
                .writeText(JSONArray(StoreLog.all().map(StoreRecord::json)).toString(2))
            shell.remove()
        } finally {
            store.close()
            mapDir.deleteRecursively()
            VoiceSettings(fixture.context, fixture.voiceStore).listener = Listener.ADULT
            ViewDecider.decide = decideView
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            LiveVoiceBridge.waitProbe = null
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    /**
     * The scripted chat. A routing call gets the decision of [route] for its request text; a retell call tells each stored text as
     * «Смотри: <text>»; a route call takes the next answer of [routes]. The early template call of a screen waits for its cancel.
     */
    private inner class StoreTalk(private val route: (String, CloudRequest) -> JSONObject = ::decide) : ChatProvider {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        val retells = CopyOnWriteArrayList<CloudRequest>()
        val routes = CopyOnWriteArrayList<CloudRequest>()
        val screens = CopyOnWriteArrayList<CloudRequest>()
        val answers = ConcurrentLinkedQueue<String>()
        /** The count of pack requests that the store had when each routing call came (A5: the pack starts before the routing call). */
        val packsAtRouting = CopyOnWriteArrayList<Int>()
        private val templates = AgentScriptProvider(NO_TEMPLATE)
        private val plans = AgentScriptProvider(appFilePlan("calc"))
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            val stage = request.generationStage
            if (stage != null) {
                if (TemplateTalk.EARLY_BRIEF in request.turns.last().text) awaitCancellation()
                screens += request
                return (if (stage == APP_FILE_TEMPLATE) templates else plans).respond(key, request, session, emit)
            }
            if (request.follow) return
            val text = when {
                request.systemInstructions.startsWith(StoreCalls.RETELL_MARK) -> {
                    retells += request
                    val lines = request.turns.single().text.removePrefix("STEPS:\n").substringBefore("\nNOTES for steps").substringBefore("\nMUST:").lines()
                    JSONObject().put("steps", JSONArray(lines.map { told(it.substringAfter(". ")) })).toString()
                }
                request.systemInstructions.startsWith(StoreCalls.ROUTE_MARK) -> { routes += request; answers.poll() ?: "{}" }
                else -> {
                    routed += request
                    packsAtRouting += store.questions.size
                    route(request.decisionContext?.originalUserTurn?.text.orEmpty(), request).toString()
                }
            }
            emit(CloudEvent.RoundComplete(text, false))
        }
    }

    /** A routing decision: a store question takes its subject, the lesson request takes the lesson, and each other request gets an answer. */
    private fun decide(text: String, request: CloudRequest): JSONObject {
        val view = when (text) { ARCH_QUESTION -> ChatToolReply.STORE + ARCH; LESSON_QUESTION -> ChatToolReply.LESSON; else -> null }
            ?.takeIf { id -> request.views.any { it.id == id } }
        return if (view == null) JSONObject(chatDecision("answer", OTHER_ANSWER)).put("show", false).put("family", "explain")
        else JSONObject(chatDecision("screen", "Сейчас расскажу.", "The thing")).put("show", true).put("family", "explain").put("view", view)
    }


    private fun stageTitle(model: ShellViewModel) = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
        ?.let { com.alpha.assistant.tools.ToolSpec.availablePersisted(it)?.title }

    private fun setAddress(base: String) { VoiceSettings(fixture.context, fixture.voiceStore).storeAddress = base }

    private fun during(ms: Long, check: () -> Unit) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { check(); Thread.sleep(50) }
    }

    /** A1: with no store address, no request reaches the store, and the routing call gets no store view. */
    @Test fun withNoAddressNoRequestReachesTheStore() {
        setAddress("")
        val talk = StoreTalk()
        shell.live(talk) { _, model, _ ->
            val count = shell.messages(model).size
            voice.say(ARCH_QUESTION, "d1")
            shell.waitForTheAnswer(model, count)
            assertEquals(OTHER_ANSWER, shell.messages(model).last().text)
            assertTrue(talk.routed.single().views.none { it.id.startsWith(ChatToolReply.STORE) || it.id == ChatToolReply.LESSON })
            assertEquals(0, store.requests)
        }
    }

    /**
     * A5, A7, A9, A10: the pack request starts before the routing call, the subject opens the view of its first step before the first sentence,
     * the steps are told in order with their views and no screen call, and the walk ends with the offer of its link. The taken offer asks the
     * store for the title of the linked subject and tells it.
     */
    @Test fun aSubjectIsToldByItsStepsAndItsLinkIsOffered() {
        setAddress(store.base)
        val talk = StoreTalk()
        shell.live(talk) { _, model, _ ->
            voice.say(ARCH_QUESTION, "d1")
            robot.waitUntil(20_000) { MARK + ARCH_STEPS[0] in voice.said() }
            assertEquals(listOf(1), talk.packsAtRouting)
            val views = talk.routed.single().views.map { it.id }
            assertTrue(views.toString(), views.containsAll(listOf(ChatToolReply.STORE + ARCH, ChatToolReply.STORE + CABLE, ChatToolReply.STORE + DECK, ChatToolReply.LESSON)))
            // The view shows before the first sentence goes to the voice, and it is the picture of the first step.
            assertEquals("Арка", stageTitle(model))
            // The first step sounds with its stored text, and one retell batch fits the rest of the subject.
            robot.waitUntil(10_000) { talk.retells.size == 1 }
            assertFalse(voice.said().any { "Сейчас расскажу." in it })
            ARCH_STEPS.forEachIndexed { index, step ->
                voice.hear(if (index == 0) step else told(step))
                if (index == 1) robot.waitUntil(10_000) { stageTitle(model) == "Арка сбоку" }
            }
            // A7: the link «needs» of the arch offers the cable bridge.
            val offer = "Кстати, для этого нужно вот что: $CABLE_TITLE."
            robot.waitUntil(15_000) { MARK + offer in voice.said() }
            assertTrue(decisions.single(), CABLE_TITLE in decisions.single())
            assertEquals(emptyList<CloudRequest>(), talk.screens)
            val record = checkNotNull(StoreLog.last)
            assertEquals("live", record.mode)
            assertEquals(listOf(ARCH), record.subjects)
            assertEquals(3, record.steps)
            assertEquals(listOf(ARCH_PICTURE, ARCH_SIDE), record.views)
            assertEquals(listOf("c1" to "https://example.org/c1", "c2" to "https://example.org/c2"), record.cards)
            assertTrue(record.toString(), record.packMs != null && record.viewMs != null && record.wordMs != null && record.retold)
            // The person takes the offer: a new pack request asks for the title, and its walk starts.
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            robot.waitUntil(20_000) { MARK + CABLE_STEPS[0] in voice.said() }
            assertEquals(listOf(ARCH_QUESTION, CABLE_TITLE), store.questions.toList())
            assertEquals(1, talk.routed.size)
        }
    }

    /** A7: a yes that the classifier did not take goes to the routing call with the pack of the offered subject, and its walk starts. */
    @Test fun aYesThatTheClassifierMissedOpensTheOfferedSubject() {
        setAddress(store.base)
        val talk = StoreTalk { text, request ->
            if (text == "Давай") JSONObject(chatDecision("screen", "Сейчас расскажу.", "The thing")).put("show", true).put("family", "explain")
                .put("view", ChatToolReply.STORE + CABLE).also { assertTrue(request.views.toString(), request.views.any { it.id == ChatToolReply.STORE + CABLE }) }
            else decide(text, request)
        }
        shell.live(talk) { _, _, _ ->
            voice.say(ARCH_QUESTION, "d1")
            ARCH_STEPS.forEachIndexed { index, step -> voice.hear(if (index == 0) step else told(step)) }
            robot.waitUntil(15_000) { MARK + "Кстати, для этого нужно вот что: $CABLE_TITLE." in voice.said() }
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.5))
            robot.waitUntil(20_000) { MARK + CABLE_STEPS[0] in voice.said() }
            assertEquals(listOf(ARCH_QUESTION, CABLE_TITLE), store.questions.toList())
            assertEquals(emptyList<CloudRequest>(), talk.screens)
        }
    }

    /** A5: a pack after the wait of the routing call lists nothing, so the routing call decides as in Alpha 59. */
    @Test fun aLatePackGivesThePresentAnswer() {
        setAddress(store.base)
        store.delayMs = 1_500
        val talk = StoreTalk()
        shell.live(talk) { _, model, _ ->
            val count = shell.messages(model).size
            voice.say(ARCH_QUESTION, "d1")
            shell.waitForTheAnswer(model, count)
            assertTrue(talk.routed.single().views.none { it.id.startsWith(ChatToolReply.STORE) })
            assertEquals(OTHER_ANSWER, shell.messages(model).last().text)
            assertEquals(0, talk.retells.size)
        }
    }

    /** The pack whose second arch step waits for the state field of its picture, so the wait runs with no scene (A6). */
    private fun waitingPack(): String = JSONObject(StoreFixtures.pack()).also { root ->
        val views = root.getJSONArray("views")
        (0 until views.length()).map(views::getJSONObject).first { it.getString("id") == ARCH_SIDE }.put("waits", StoreFixtures.WAITS)
        val subjects = root.getJSONArray("subjects")
        (0 until subjects.length()).map(subjects::getJSONObject).first { it.getString("id") == ARCH }.getJSONArray("steps").getJSONObject(1).put("wait", true)
    }.toString()

    /** A6: a step that waits holds the walk until its state field is true, and then the next step is told. */
    @Test fun aWaitHoldsUntilTheStateField() {
        setAddress(store.base)
        store.answer = { waitingPack() }
        shell.live(StoreTalk()) { _, model, _ ->
            voice.say(ARCH_QUESTION, "d1")
            voice.hear(ARCH_STEPS[0])
            voice.hear(told(ARCH_STEPS[1]))
            // The wait starts after the view of step 2 shows and the reply of its sentence ends.
            robot.waitUntil(10_000) { stageTitle(model) == "Арка сбоку" }
            during(1_500) { assertFalse(MARK + told(ARCH_STEPS[2]) in voice.said()) }
            waitMet = true
            voice.hear(told(ARCH_STEPS[2]))
            robot.waitUntil(5_000) { StoreLog.last?.waits == listOf("2:state") }
        }
    }

    /** A6: the continue command ends the wait of a step, and the next step is told on its hand-off. */
    @Test fun theContinueCommandEndsAWait() {
        setAddress(store.base)
        store.answer = { waitingPack() }
        shell.live(StoreTalk()) { _, model, _ ->
            voice.say(ARCH_QUESTION, "d1")
            voice.hear(ARCH_STEPS[0])
            voice.hear(told(ARCH_STEPS[1]))
            robot.waitUntil(10_000) { stageTitle(model) == "Арка сбоку" }
            during(1_000) { assertFalse(MARK + told(ARCH_STEPS[2]) in voice.said()) }
            voice.say("Продолжай", "d2", classified(USER_COMMAND, "continue", 0.9))
            robot.waitUntil(10_000) { "d2" to MARK + told(ARCH_STEPS[2]) in socket.commentary() }
            robot.waitUntil(5_000) { StoreLog.last?.waits == listOf("2:continue") }
        }
    }

    /** A8: a lesson walks its route in order and says the claim of the link at the move between two subjects. */
    @Test fun aLessonWalksItsRouteWithALinkSentence() {
        setAddress(store.base)
        val talk = StoreTalk()
        talk.answers += ROUTE
        shell.live(talk) { _, _, _ ->
            voice.say(LESSON_QUESTION, "d1")
            voice.hear(ARCH_STEPS[0])
            (ARCH_STEPS.drop(1) + "Карточка c3." + CABLE_STEPS).forEach { voice.hear(told(it)) }
            val record = checkNotNull(StoreLog.last)
            assertEquals("lesson", record.mode)
            assertEquals(listOf(ARCH, CABLE), record.subjects)
            assertEquals(listOf("l1"), record.links)
            assertEquals(1 to 0, record.routeCalls to record.routeFaults)
            assertTrue(StoreCalls.routeInput(LESSON_QUESTION, com.alpha.assistant.store.PackCheck.check(com.alpha.assistant.store.StorePack.parse(StoreFixtures.BRIDGES)).first)
                .let { it == talk.routes.single().turns.single().text })
        }
    }

    /** A8: a lesson whose first subject has no view starts with the first view of its route, and the walk tells each step. */
    @Test fun aLessonStartsWhenItsFirstSubjectHasNoView() {
        setAddress(store.base)
        store.answer = { JSONObject(StoreFixtures.BRIDGES).also { root ->
            val views = root.getJSONArray("views")
            root.put("views", JSONArray((0 until views.length()).map(views::getJSONObject).filter { it.getString("subject") != ARCH }))
        }.toString() }
        val talk = StoreTalk()
        talk.answers += ROUTE
        shell.live(talk) { _, model, _ ->
            voice.say(LESSON_QUESTION, "d1")
            voice.hear(ARCH_STEPS[0])
            assertEquals("Ванты", stageTitle(model))
            (ARCH_STEPS.drop(1) + "Карточка c3." + CABLE_STEPS).forEach { voice.hear(told(it)) }
            assertEquals(listOf(ARCH, CABLE), checkNotNull(StoreLog.last).subjects)
        }
    }

    /** A8: a route with a fault gets one repair call with the fault list, and the repaired route walks. */
    @Test fun aRouteWithAFaultIsRepaired() {
        setAddress(store.base)
        val talk = StoreTalk()
        talk.answers += BAD_ROUTE
        talk.answers += ROUTE
        shell.live(talk) { _, _, _ ->
            voice.say(LESSON_QUESTION, "d1")
            robot.waitUntil(20_000) { MARK + ARCH_STEPS[0] in voice.said() }
            assertEquals(2, talk.routes.size)
            assertTrue(talk.routes[1].turns.last().text.startsWith("FAULTS of this route:\n- link l1 does not join"))
            val record = checkNotNull(StoreLog.last)
            assertEquals(Triple("lesson", 2, 1), Triple(record.mode, record.routeCalls, record.routeFaults))
        }
    }

    /** A8: a second fault gives the live answer of the best subject. */
    @Test fun twoFaultsGiveTheLiveAnswer() {
        setAddress(store.base)
        val talk = StoreTalk()
        talk.answers += BAD_ROUTE
        talk.answers += BAD_ROUTE
        shell.live(talk) { _, _, _ ->
            voice.say(LESSON_QUESTION, "d1")
            robot.waitUntil(20_000) { MARK + ARCH_STEPS[0] in voice.said() }
            val record = checkNotNull(StoreLog.last)
            assertEquals(Triple("live", listOf(ARCH), 2), Triple(record.mode, record.subjects, record.routeFaults))
        }
    }

    /** A8: a question in the middle of the walk is an ordinary turn, and the continue command goes on at the same step. */
    @Test fun aQuestionInTheMiddleThenContinueAtTheSameStep() {
        setAddress(store.base)
        val talk = StoreTalk()
        shell.live(talk) { _, model, _ ->
            voice.say(ARCH_QUESTION, "d1")
            voice.hear(ARCH_STEPS[0])
            voice.hear(told(ARCH_STEPS[1]), next = 700)
            robot.waitUntil(10_000) { stageTitle(model) == "Арка сбоку" }
            val count = shell.messages(model).size
            voice.say(OTHER_QUESTION, "d2")
            shell.waitForTheAnswer(model, count)
            robot.waitUntil(10_000) { "d2" to MARK + OTHER_ANSWER in socket.commentary() }
            voice.say("Продолжай", "d3", classified(USER_COMMAND, "continue", 0.9))
            robot.waitUntil(10_000) { "d3" to MARK + told(ARCH_STEPS[1]) in socket.commentary() }
            assertEquals(2, talk.routed.size)
        }
    }

    /** A child of 4 to 6 gets the goal and the telling of its band and the mistakes of the teaching notes, and no note for the adult. */
    @Test fun theTeachingNotesOfAChildGoToTheRetellCall() = notesReach(Listener.CHILD_4_6, StoreFixtures.IDEA_4_6, StoreFixtures.ADULT_NOTE)

    /** An adult gets the mistakes and the note for the adult of the teaching notes, and no telling for a child. */
    @Test fun theTeachingNotesOfAnAdultGoToTheRetellCall() = notesReach(Listener.ADULT, StoreFixtures.ADULT_NOTE, StoreFixtures.IDEA_4_6)

    /**
     * The teaching notes of a subject go to its retell call for the [listener] of «Кто слушает»: the user turn has [has] and not [hasNot],
     * and each mistake with its disagreement of sources. The voice gets no text of the notes.
     */
    private fun notesReach(listener: Listener, has: String, hasNot: String) {
        setAddress(store.base)
        store.answer = { StoreFixtures.pack(teaching = true) }
        val settings = VoiceSettings(fixture.context, fixture.voiceStore)
        val before = settings.listener
        settings.listener = listener
        val talk = StoreTalk()
        try {
            shell.live(talk) { _, _, _ ->
                voice.say(ARCH_QUESTION, "d1")
                robot.waitUntil(20_000) { talk.retells.size == 1 }
                val request = talk.retells.single()
                val turn = request.turns.single().text
                assertTrue(turn, turn.startsWith("STEPS:\n1. ${ARCH_STEPS[1]}\n2. ${ARCH_STEPS[2]}\nNOTES for steps 1 to 2:\n"))
                assertTrue(turn, has in turn && hasNot !in turn && StoreFixtures.IDEA_7_10 !in turn)
                assertTrue(turn, "Typical mistake: Думает, что камни держит клей. Do: Показать, как камни давят друг на друга. Sources disagree: Одна книга называет раствор, другая нет." in turn)
                assertTrue(request.systemInstructions, "never text to read aloud" in request.systemInstructions)
                robot.waitUntil(10_000) { MARK + ARCH_STEPS[0] in voice.said() }
                assertFalse(voice.said().toString(), voice.said().any { has in it || "Typical mistake" in it })
            }
        } finally { settings.listener = before }
    }

    private fun series(n: Int) = "${ChatToolReply.SERIES}${StoreFixtures.COURSE}#$n"

    /** The routing decision of a theme: the listed lesson of the course, and [decide] for each other request. */
    private fun theme(text: String, request: CloudRequest): JSONObject =
        request.views.map { it.id }.find { it.startsWith(ChatToolReply.SERIES) }?.takeIf { text == THEME || text == "Давай" }
            ?.let { JSONObject(chatDecision("screen", "Сейчас расскажу.", "The thing")).put("show", true).put("family", "explain").put("view", it) }
            ?: decide(text, request)

    /** The store has the course of the bridges with [lessons], for a child of 4 to 6. */
    private fun course(vararg lessons: List<String>) {
        setAddress(store.base)
        VoiceSettings(fixture.context, fixture.voiceStore).listener = Listener.CHILD_4_6
        store.course = StoreFixtures.course(*lessons)
    }

    private fun progress() = CourseProgress(mapDir).of(StoreFixtures.COURSE)
    private fun stars() = MyMap(mapDir).stars().map { it.id }

    /** The host sent the end line [marked], and the main thread also saved the end of the lesson, which comes after the line in the same call. */
    private fun ended(marked: String, talk: ScriptedLiveVoice = voice) {
        robot.waitUntil(15_000) { marked in talk.said() }
        robot.instrumentation.runOnMainSync {}
    }

    private val lessonOne = listOf(ARCH_STEPS[0]) + (ARCH_STEPS.drop(1) + CABLE_STEPS).map(::told)
    private val nextTwo = "На этом всё по этой теме. Следующий урок: ${StoreFixtures.lessonTitle(2)}."

    /**
     * A theme asks the course with the age of the listener, and lesson 1 tells its subjects in their order from a pack of their ids. The retell
     * gets the required points. «Давай» tells lesson 2 with no routing call, and the last lesson ends the course with no offer.
     */
    @Test fun aThemePlaysItsCourseLessonByLesson() {
        course(listOf(ARCH, CABLE), listOf(DECK))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, model, _ ->
            voice.say(THEME, "d1")
            lessonOne.forEach { voice.hear(it) }
            ended(MARK + nextTwo)
            assertEquals(listOf("ru", 5, 10, THEME), store.courseRequests.single().let { listOf(it.get("lang"), it.get("age"), it.get("lessons"), it.get("q")) })
            assertEquals(listOf(listOf(ARCH, CABLE)), store.idRequests.toList())
            assertTrue(talk.routed.single().views.toString(), talk.routed.single().views.any { it.id == series(1) })
            val retells = talk.retells.map { it.turns.single().text }.sortedByDescending { ARCH in it }
            assertTrue(retells.toString(), retells[0].endsWith("\nMUST:\n1. Point $ARCH s2\n2. Point $ARCH s3"))
            assertTrue(retells.toString(), retells[1].endsWith("\nMUST:\n1. Point $CABLE s1\n2. Point $CABLE s2"))
            assertEquals("course" to listOf(ARCH, CABLE), checkNotNull(StoreLog.last).let { it.mode to it.subjects })
            assertEquals(listOf(ARCH, CABLE), stars())
            assertEquals(listOf(CourseProgress.Done(1, listOf(ARCH, CABLE))) to null, progress().let { it.done to it.place })
            assertEquals(setOf("$ARCH/s1", "$ARCH/s2", "$ARCH/s3", "$CABLE/s1", "$CABLE/s2"), progress().told)
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            (listOf(DECK_STEPS[0]) + DECK_STEPS.drop(1).map(::told)).forEach { voice.hear(it) }
            ended(MARK + "Это был последний урок. Курс пройден: ${StoreFixtures.COURSE_TITLE}.")
            assertEquals(listOf(listOf(ARCH, CABLE), listOf(DECK)), store.idRequests.toList())
            assertEquals(1, talk.routed.size)
            assertEquals(emptyList<CloudRequest>(), talk.screens)
            assertEquals(emptyList<String>(), decisions.toList())
            assertEquals(listOf(1, 2), progress().done.map { it.n })
            assertEquals(setOf(ARCH, CABLE, DECK), stars().toSet())
            assertEquals(stars().toSet(), model.world.stars)
        }
    }

    /** The step controls act on a lesson of a course with the voice of GPT-Live too: each press stops the reply and tells the item beside it. */
    @Test fun theStepControlsMoveACourseLesson() {
        course(listOf(ARCH, CABLE))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, model, _ ->
            fun said(text: String) = voice.said().count { text in it }
            fun press(by: Int, text: String) {
                val before = said(text)
                robot.instrumentation.runOnMainSync { model.moveStoreStep(by) }
                robot.waitUntil(10_000) { said(text) > before }
            }
            voice.say(THEME, "d1")
            voice.hear(ARCH_STEPS[0])
            robot.waitUntil(10_000) { model.liveStoreStep == 1 to 5 }
            press(1, told(ARCH_STEPS[1]))
            voice.hear(told(ARCH_STEPS[1]))
            robot.waitUntil(10_000) { model.liveStoreStep == 2 to 5 }
            press(-1, ARCH_STEPS[0])
            // A sentence of the first pass is already in the list, so the voice waits until the host sent it again.
            lessonOne.forEach { text -> robot.waitUntil(20_000) { voice.said().last().endsWith(text) }; voice.hear(text) }
            ended(MARK + "Это был последний урок. Курс пройден: ${StoreFixtures.COURSE_TITLE}.")
            robot.waitUntil(5_000) { model.liveStoreStep == null }
            assertEquals(1, talk.routed.size)
            assertEquals(listOf(ARCH, CABLE), stars())
        }
    }

    /** «Давай» that the classifier missed goes to the routing call, which lists the offered lesson. A new theme in as few words gets its own course. */
    @Test fun aMissedYesOpensTheNextLesson() {
        course(listOf(CABLE), listOf(DECK))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, _, _ ->
            voice.say(THEME, "d1")
            voice.hear(CABLE_STEPS[0]); voice.hear(told(CABLE_STEPS[1]))
            ended(MARK + nextTwo)
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.3))
            voice.hear(DECK_STEPS[0])
            assertEquals(listOf(series(2)), talk.routed[1].views.map { it.id }.filter { it.startsWith(ChatToolReply.SERIES) })
            assertEquals(listOf(listOf(CABLE), listOf(DECK)), store.idRequests.toList())
            voice.hear(told(DECK_STEPS[1])); voice.hear(told(DECK_STEPS[2]))
            store.course = StoreFixtures.course(listOf(ARCH)).replace(StoreFixtures.COURSE, "eng.other@5")
            voice.say(THEME, "d3")
            voice.hear(ARCH_STEPS[0])
            assertEquals(listOf(THEME, "Давай", THEME), store.courseRequests.map { it.getString("q") })
        }
    }

    /** The continue command after the end of a lesson starts the next one, with no routing call. */
    @Test fun theContinueCommandStartsTheNextLesson() {
        course(listOf(CABLE), listOf(DECK))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, _, _ ->
            voice.say(THEME, "d1")
            voice.hear(CABLE_STEPS[0]); voice.hear(told(CABLE_STEPS[1]))
            ended(MARK + nextTwo)
            voice.say("Дальше", "d2", classified(USER_COMMAND, "continue", 0.9))
            voice.hear(DECK_STEPS[0])
            assertEquals(1, talk.routed.size)
            assertEquals(listOf(listOf(CABLE), listOf(DECK)), store.idRequests.toList())
        }
    }

    /** A question in the middle of a step does not count its point as told: the step is said again first. */
    @Test fun aCutStepIsNotToldYet() {
        course(listOf(ARCH))
        shell.live(StoreTalk(::theme)) { _, model, _ ->
            voice.say(THEME, "d1")
            voice.hear(ARCH_STEPS[0])
            voice.hear(told(ARCH_STEPS[1]), next = 700)
            robot.waitUntil(10_000) { progress().place == CourseProgress.Place(1, ARCH, "s2") }
            val count = shell.messages(model).size
            voice.say(OTHER_QUESTION, "d2")
            shell.waitForTheAnswer(model, count)
            voice.say("Продолжай", "d3", classified(USER_COMMAND, "continue", 0.9))
            robot.waitUntil(10_000) { "d3" to MARK + told(ARCH_STEPS[1]) in socket.commentary() }
            voice.hear(told(ARCH_STEPS[1]), next = 700)
            during(1_500) { assertEquals(setOf("$ARCH/s1"), progress().told) }
        }
    }

    /** The voice mode ends in the middle of the second subject. The same theme in a new voice mode goes on at that subject and step. */
    @Test fun anInterruptedLessonGoesOnInANewTalk() {
        course(listOf(ARCH, CABLE), listOf(DECK))
        shell.live(StoreTalk(::theme)) { _, model, _ ->
            voice.say(THEME, "d1")
            lessonOne.forEach { voice.hear(it, next = if (it == lessonOne.last()) 700 else 1_500) }
            robot.waitUntil(10_000) { progress().place == CourseProgress.Place(1, CABLE, "s2") }
            robot.instrumentation.runOnMainSync { model.endLiveVoice() }
            robot.waitUntil(10_000) { !model.liveVoice.active }
            // The last sentence had no end, so the lesson is not done.
            assertEquals(emptyList<CourseProgress.Done>(), progress().done)
            assertEquals(listOf(ARCH), stars())
            socket.sent.clear()
            robot.instrumentation.runOnMainSync { model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil(10_000) { "session.start" in socket.types() }
            socket.emit(LIVE_STARTED)
            robot.waitUntil(10_000) { model.liveVoice.phase == LivePhase.LISTENING }
            val again = ScriptedLiveVoice(socket, robot)
            again.say(THEME, "e1")
            again.hear(CABLE_STEPS[1])
            assertEquals("Ванты", stageTitle(model))
            ended(MARK + nextTwo, again)
            assertFalse(again.said().toString(), again.said().any { it == MARK + ARCH_STEPS[0] || it == MARK + CABLE_STEPS[0] })
            assertEquals(listOf(1), progress().done.map { it.n })
            assertEquals(null, progress().place)
            assertEquals(listOf(ARCH, CABLE), stars())
        }
    }

    /** A lesson that the store does not give is not drawn by the model: the voice says so, and the next yes asks for the same lesson again. */
    @Test fun aLessonThatDoesNotOpenIsNotImprovised() {
        course(listOf(CABLE), listOf(DECK))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, _, _ ->
            voice.say(THEME, "d1")
            voice.hear(CABLE_STEPS[0]); voice.hear(told(CABLE_STEPS[1]))
            ended(MARK + nextTwo)
            store.packs = { null }
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            voice.hear(StoreWalk.lostLine("ru"))
            assertEquals(emptyList<CloudRequest>(), talk.screens)
            store.packs = { StoreFixtures.byIds(it) }
            voice.say("Давай", "d3")
            voice.hear(DECK_STEPS[0])
            assertEquals(emptyList<CloudRequest>(), talk.screens)
        }
    }

    /** The subjects of a lesson have no view: the voice tells each step, and the next lesson is offered. */
    @Test fun aLessonWithNoViewIsTold() {
        course(listOf(CABLE), listOf(DECK))
        store.packs = { ids -> JSONObject(StoreFixtures.byIds(ids)).also { root ->
            root.put("views", JSONArray())
        }.toString() }
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, _, _ ->
            voice.say(THEME, "d1")
            voice.hear(CABLE_STEPS[0]); voice.hear(told(CABLE_STEPS[1]))
            ended(MARK + nextTwo)
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            voice.hear(DECK_STEPS[0])
            assertEquals(emptyList<CloudRequest>(), talk.screens)
        }
    }

    /** A theme typed in the voice mode starts its course too. */
    @Test fun aTypedThemePlaysItsCourse() {
        course(listOf(CABLE), listOf(DECK))
        shell.live(StoreTalk(::theme)) { _, model, _ ->
            robot.instrumentation.runOnMainSync { model.editDraft(Draft(THEME)); model.sendLiveTyped() }
            voice.hear(CABLE_STEPS[0]); voice.hear(told(CABLE_STEPS[1]))
            ended(MARK + nextTwo)
            assertEquals(listOf(CABLE), stars())
        }
    }

    /** A typed request that names no store subject gets its answer and no lesson. */
    @Test fun aTypedRequestWithNoThemeGetsItsAnswer() {
        course(listOf(CABLE), listOf(DECK))
        val talk = StoreTalk(::theme)
        shell.live(talk) { _, model, _ ->
            robot.instrumentation.runOnMainSync { model.editDraft(Draft("Привет")); model.sendLiveTyped() }
            robot.waitUntil(15_000) { model.snapshot.selected?.messages?.lastOrNull()?.let { it.status == "complete" && it.text == OTHER_ANSWER } == true }
            assertEquals(emptyList<List<String>>(), store.idRequests.toList())
            assertEquals(emptyList<CloudRequest>(), talk.screens)
            assertEquals(false, checkNotNull(model.snapshot.selected).messages.first { it.role == "user" }.byVoice)
        }
    }

    /** The course came after the wait of the routing call and before the answer: the lesson that the end offers opens. */
    @Test fun aLateCourseOffersALessonThatOpens() {
        course(listOf(ARCH), listOf(CABLE))
        store.answer = { StoreFixtures.only(ARCH) }
        store.courseDelayMs = 2_000
        val talk = StoreTalk { text, request -> Thread.sleep(1_500); theme(text, request) }
        shell.live(talk) { _, _, _ ->
            voice.say(ARCH_QUESTION, "d1")
            lessonOne.take(3).forEach { voice.hear(it) }
            assertFalse(talk.routed.single().views.any { it.id.startsWith(ChatToolReply.SERIES) })
            ended(MARK + nextTwo)
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            voice.hear(CABLE_STEPS[0])
            assertEquals(listOf(listOf(CABLE)), store.idRequests.toList())
        }
    }

    /** The answer to one question of the course ends with the hint of the next lesson, so a yes after it does not reach the model with nothing to open. */
    @Test fun anAnswerFromACourseOffersItsNextLesson() {
        course(listOf(ARCH), listOf(CABLE))
        store.answer = { StoreFixtures.only(ARCH) }
        shell.live(StoreTalk(::theme)) { _, _, _ ->
            voice.say(ARCH_QUESTION, "d1")
            lessonOne.take(3).forEach { voice.hear(it) }
            ended(MARK + nextTwo)
            assertEquals(emptyList<CourseProgress.Done>(), progress().done)
            voice.say("Давай", "d2", classified(USER_OFFER, ACCEPT, 0.9))
            voice.hear(CABLE_STEPS[0])
            assertEquals(listOf(listOf(CABLE)), store.idRequests.toList())
        }
    }

    /** An animated SVG picture with scenes opens as the view of its step, and its frames change on the stage. */
    @Test fun anAnimatedVectorPictureWithScenesPlays() = plays("steps.svg", shots = 7)

    /** An animated SVG picture with one scene opens as the view of its step, and its frames change on the stage. */
    @Test fun anAnimatedVectorPictureOfOneScenePlays() = plays("timer.svg", shots = 4)

    /**
     * The picture view of the SVG picture [file] is on the stage at the width of the stage and the ratio 4 to 3 of its viewBox. [shots] frames,
     * 3 s apart, have at least three different pictures. Each frame goes to vector-view-<file>-<n>.png in the external files directory.
     */
    private fun plays(file: String, shots: Int) {
        setAddress(store.base)
        store.answer = { StoreFixtures.vector(file) }
        shell.live(StoreTalk()) { _, model, _ ->
            voice.say(ARCH_QUESTION, "d1")
            robot.waitUntil(20_000) { MARK + ARCH_STEPS[0] in voice.said() }
            assertEquals("Арка", stageTitle(model))
            fun picture() = readStage(robot) { nodes ->
                nodes.singleOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == VectorPictures.TAG }?.boundsInWindow
            }
            robot.waitUntil(10_000) { picture() != null }
            val bounds = checkNotNull(picture())
            assertEquals(bounds.toString(), 4f / 3, bounds.width / bounds.height, 0.02f)
            assertTrue(bounds.toString(), bounds.width > fixture.context.resources.displayMetrics.widthPixels * 0.8f)
            val frames = (1..shots).map { n ->
                android.os.SystemClock.sleep(if (n == 1) 1_500 else 3_000)
                val screen = robot.instrumentation.uiAutomation.takeScreenshot()
                java.io.File(fixture.context.getExternalFilesDir(null), "vector-view-$file-$n.png").outputStream().use {
                    screen.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
                }
                // A grid of the pixels of the picture, 8 px apart.
                (bounds.top.toInt() until bounds.bottom.toInt() step 8).flatMap { y -> (bounds.left.toInt() until bounds.right.toInt() step 8).map { x -> screen.getPixel(x, y) } }
            }
            // Two frames differ when more than 1 of 100 grid pixels differ.
            val different = frames.fold(emptyList<List<Int>>()) { kept, frame ->
                if (kept.any { other -> other.indices.count { other[it] != frame[it] } * 100 <= frame.size }) kept else kept + listOf(frame)
            }
            assertTrue("$file: ${different.size} different frames of $shots", different.size >= 3)
        }
    }

    private companion object {
        const val ARCH_QUESTION = "Почему арочный мост не падает?"
        const val THEME = "Расскажи про мосты"
        const val LESSON_QUESTION = "Научи меня по шагам, как устроены мосты"
        const val OTHER_QUESTION = "А из чего делают тросы?"
        const val OTHER_ANSWER = "Тросы делают из стальных проволок."
        const val CABLE_TITLE = "Вантовый мост"
        val ROUTE = """{"route":[{"subject":"$ARCH","via":null},{"subject":"$CABLE","via":"l1"}]}"""
        val BAD_ROUTE = """{"route":[{"subject":"$ARCH","via":null},{"subject":"$DECK","via":"l1"}]}"""
        fun told(text: String) = "Смотри: " + text.replaceFirstChar { it.lowercase() }
    }
}
