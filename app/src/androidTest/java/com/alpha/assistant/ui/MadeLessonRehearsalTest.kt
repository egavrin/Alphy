package com.alpha.assistant.ui

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.data.Draft
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.store.LessonMaker
import com.alpha.assistant.store.LessonPlan
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.SavedLessons
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreFixtures.ARCH
import com.alpha.assistant.store.StoreFixtures.ARCH_PICTURE
import com.alpha.assistant.store.StoreFixtures.ARCH_SIDE
import com.alpha.assistant.store.StoreFixtures.ARCH_STEPS
import com.alpha.assistant.store.StoreFixtures.CABLE
import com.alpha.assistant.store.StoreFixtures.CABLE_PICTURE
import com.alpha.assistant.store.StoreLog
import com.alpha.assistant.voice.ClassifierAnswer
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName

/**
 * A lesson that the agent of the phone makes from the Content Store, on the engine on the phone: a fake store on loopback, a scripted chat model
 * (routing and the turns of the lesson agent), and a scripted recognizer and voice. Each test writes its pictures to made-lesson/ in the
 * external files directory of the app.
 */
class MadeLessonRehearsalTest {
    @get:Rule val name = TestName()
    private val fixture = ShellFixture("made-lesson")
    private val robot = ShellRobot("made-lesson")
    private val audio = phoneAudio()
    private val parts = ScriptedParts()
    private val store = StoreFixtures.FakeStore()
    private val decideView = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    private val mapDir get() = File(fixture.context.filesDir, "${fixture.store.databaseName}-my-map")
    private val files = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "made-lesson").apply { mkdirs() }

    /** The answers of the lesson agent in their order (the last one repeats), its calls, and the requests of the routing step. */
    private val answers = CopyOnWriteArrayList(listOf(SEARCH, READ, lesson()))
    private val agent = CopyOnWriteArrayList<CloudRequest>()
    private val routed = CopyOnWriteArrayList<CloudRequest>()
    private val others = CopyOnWriteArrayList<CloudRequest>()
    @Volatile private var gate: CompletableDeferred<Unit>? = null

    private val talk = object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (answerNoTemplate(request, emit)) return
            if (request.generationStage != null || request.follow) return
            val text = when {
                request.systemInstructions.startsWith(LessonMaker.MARK) -> {
                    agent += request
                    gate?.await()
                    answers.getOrElse(agent.size - 1) { answers.last() }
                }
                request.decisionContext != null -> {
                    routed += request
                    val make = "урок" in request.decisionContext!!.originalUserTurn.text && request.views.any { it.id == ChatToolReply.MAKE }
                    JSONObject(chatDecision(if (make) "screen" else "answer", "Готовлю урок.", if (make) "Bridges" else "")).put("show", make).put("family", "explain")
                        .put("view", if (make) ChatToolReply.MAKE else "").toString()
                }
                else -> { others += request; "{}" }
            }
            emit(CloudEvent.RoundComplete(text, false))
        }
    }
    private val decisions = ScriptedDecisions { questions ->
        if ("назад" in questions.words.lowercase()) listOf(ClassifierAnswer(LiveProtocol.USER_COMMAND, "back", 0.95)) else emptyList()
    }

    @Before fun base() {
        mapDir.deleteRecursively()
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        ViewDecider.decide = { _, _, _, _ -> null }
        NextIdeas.ask = { _, _, _ -> JSONObject().put("ideas", JSONArray()).toString() }
        NextStepDecider.decide = { _, _, ids, _ -> ids.take(1) }
    }

    @After fun remove() {
        try { fixture.remove() } finally {
            store.close()
            mapDir.deleteRecursively()
            VoiceSettings(fixture.context, fixture.voiceStore).listener = Listener.ADULT
            ViewDecider.decide = decideView
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    private fun phone(kept: SavedLessons.Lesson? = null, test: (ShellViewModel, ActivityScenario<CloudTestActivity>) -> Unit) {
        VoiceSettings(fixture.context, fixture.voiceStore).apply {
            listenWay = ListenWay.ALWAYS; appListening = false; storeAddress = store.base; listener = Listener.CHILD_4_6
        }
        fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, decisions))
        kept?.let { SavedLessons(mapDir).add(it) }
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            if (kept == null) robot.startPhone(scenario, model, audio)
            else { robot.waitUntil { !model.loading }; scenario.onActivity { model.chooseVoiceEngine(com.alpha.assistant.voice.VoiceEngineKind.PHONE) } }
            try { test(model, scenario) } finally { scenario.onActivity { model.endLiveVoice() }; robot.waitUntil { parts.closes.get() == parts.opens.get() } }
        }
    }

    private fun heard(text: String) = parts.spoken.count { text in it }
    private fun waitHeard(text: String, times: Int = 1) = robot.waitUntil(60_000) { heard(text) >= times }
    private fun stage(model: ShellViewModel) = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
        ?.let { com.alpha.assistant.tools.ToolSpec.availablePersisted(it)?.title }
    /** The first sentence of step [n] is on its way to the speaker, in the count of [times]. */
    private fun step(n: Int, times: Int = 1) = waitHeard(first(n), times)

    /** Taps the control with the label [label], as a person does. */
    private fun tap(label: Int) {
        val name = robot.text(label)
        robot.waitUntil(10_000) {
            var done = false
            robot.instrumentation.runOnMainSync {
                val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).filterIsInstance<CloudTestActivity>().firstOrNull() ?: return@runOnMainSync
                val node = robot.nodes(activity).firstOrNull { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && SemanticsProperties.Disabled !in it.config }
                done = node?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
            }
            done
        }
    }

    /**
     * The whole path: the request goes to the lesson agent by the routing step, the agent searches and reads the store with the age of the
     * listener, and its plan plays in order with the pictures that it chose. The bet takes the spoken answer and says the reply of that option.
     * The phone keeps the lesson, and it plays again with no model call and no search.
     */
    @Test fun aRequestMakesALessonThatPlaysAndIsKept() {
        phone { model, scenario ->
            audio.say(parts, REQUEST)
            waitHeard("Сейчас соберу урок.")
            step(1)
            robot.waitUntil(10_000) { stage(model) == "Арка" }
            robot.awaitFrames(10); robot.saveScreen(File(files, "${name.methodName}-step1.png"))
            step(2)
            robot.waitUntil(10_000) { stage(model) == "Арка сбоку" }
            waitHeard("Тросы, клей или вода?")
            // The person answers when the voice is silent, because unnamed words over the voice count as its echo.
            robot.waitUntil(20_000) { !model.liveVoice.speaksNow && model.liveStoreStep?.first == 3 }
            Thread.sleep(800)
            assertEquals(0, heard(first(4)))
            audio.say(parts, "Наверное, клей")
            waitHeard("Клей тут ни при чём.")
            step(4)
            robot.waitUntil(10_000) { stage(model) == "Ванты" }
            waitHeard("На этом всё по этой теме.")
            assertEquals("each step once and in order", (1..STEPS).map(::first), parts.spoken.filter { spoken -> (1..STEPS).any { first(it) in spoken } }.toList())
            val record = checkNotNull(StoreLog.last)
            assertEquals("made", record.mode)
            assertEquals(listOf(ARCH_PICTURE, ARCH_SIDE, CABLE_PICTURE), record.views)
            assertEquals(listOf("Наверное, клей"), record.answers)
            assertEquals(STEPS, record.steps)
            assertTrue(record.cards.toString(), record.cards.map { it.first }.containsAll(listOf("c1", "c3")))
            // The tools of the agent: the age and the language of the listener, and no web search in any call.
            assertEquals(listOf("арочный мост", "вантовый мост"), store.finds.map { it.getString("query") })
            assertTrue(store.finds.all { it.getInt("age") == 5 && it.getString("lang") == "ru" })
            assertEquals(listOf(listOf(ARCH, CABLE)), store.reads.toList())
            assertEquals(3, agent.size)
            assertTrue((agent + routed.filter { it.generationStage == null }).all { !it.search || it in routed })
            assertTrue(agent.none { it.search })
            assertEquals("no retell call", emptyList<CloudRequest>(), others.toList())
            assertEquals("a made lesson gives no star", emptyList<String>(), MyMap(mapDir).stars().map { it.id })

            val kept = model.madeLessons.single()
            assertEquals(TITLE, kept.plan.title)
            assertEquals(listOf(ARCH, CABLE), kept.subjects)
            scenario.onActivity { model.startMadeLesson(kept) }
            step(1, times = 2)
            robot.waitUntil(10_000) { stage(model) == "Арка" }
            assertEquals(3 to 1, agent.size to routed.size)
            assertEquals(2, store.finds.size)
        }
    }

    /** The control buttons and the spoken «Алфи, назад» move the walk by one step, also past the bet, and each told step starts from its first sentence. */
    @Test fun theStepControlsMoveTheLesson() {
        phone { model, _ ->
            audio.say(parts, REQUEST)
            step(1)
            robot.waitUntil(10_000) { model.liveStoreStep == 1 to STEPS }
            tap(R.string.store_step_next)
            step(2)
            tap(R.string.store_step_next)
            step(3)
            robot.awaitFrames(10); robot.saveScreen(File(files, "${name.methodName}-step3.png"))
            tap(R.string.store_step_back)
            step(2, times = 2)
            robot.waitUntil(10_000) { stage(model) == "Арка сбоку" && model.liveStoreStep?.first == 2 }
            audio.say(parts, "Алфи, назад")
            step(1, times = 2)
            robot.waitUntil(10_000) { stage(model) == "Арка" }
            repeat(3) { tap(R.string.store_step_next) }
            step(4)
            assertEquals("a press past the bet asks nothing", 0, heard("Тросы, клей или вода?"))
            repeat(STEPS - 4) { tap(R.string.store_step_next) }
            step(STEPS)
            tap(R.string.store_step_next)
            waitHeard("На этом всё по этой теме.")
            robot.waitUntil(5_000) { model.liveStoreStep == null }
            assertEquals(1, routed.size)
        }
    }

    /** A plan with faults gets one retry with the fault list. A second one gives the lesson of the course of the theme, and nothing is kept. */
    @Test fun aSecondFaultPlaysTheCourseOfTheTheme() {
        answers.clear(); answers += listOf(SEARCH, READ, lesson(view = "no.such.view"))
        store.course = StoreFixtures.course(listOf(ARCH))
        phone { model, _ ->
            audio.say(parts, REQUEST)
            waitHeard("Новый урок не получился, поэтому расскажу готовый.")
            waitHeard(ARCH_STEPS[0])
            assertEquals(4, agent.size)
            assertTrue(agent.last().turns.last().text, "no.such.view" in agent.last().turns.last().text)
            assertEquals("course", StoreLog.last?.mode)
            assertEquals(emptyList<Any>(), model.madeLessons)
        }
    }

    /** With no course for the theme, the voice says that the lesson did not open, and no screen is drawn in its place. */
    @Test fun aSecondFaultWithNoCourseSaysSo() {
        answers.clear(); answers += listOf(SEARCH, READ, "no json")
        phone { model, _ ->
            audio.say(parts, REQUEST)
            waitHeard("Урок сейчас не открылся.")
            assertEquals(null, model.stageToolId)
        }
    }

    /** A theme between the subjects of the store: the pack of the question is empty, and the searches of the agent still make a lesson. */
    @Test fun aThemeWithNoPackStillMakesALesson() {
        store.answer = { null }
        phone { model, _ ->
            audio.say(parts, REQUEST)
            step(1)
            robot.waitUntil(10_000) { stage(model) == "Арка" }
            assertEquals(3, agent.size)
            assertTrue(routed.single().views.toString(), routed.single().views.none { it.id.startsWith(ChatToolReply.STORE) })
            assertEquals(TITLE, model.madeLessons.single().plan.title)
        }
    }

    /** A store with no material gives the honest line. */
    @Test fun aStoreWithNoMaterialIsSaid() {
        store.answer = { null }
        store.find = { StoreFixtures.found(it, miss = true) }
        answers.clear(); answers += listOf(SEARCH, """{"miss": true}""")
        phone { model, _ ->
            audio.say(parts, REQUEST)
            waitHeard("а выдумывать я не буду")
            assertEquals(2, agent.size)
            assertEquals(emptyList<List<String>>(), store.reads.toList())
            assertEquals(null, model.stageToolId)
        }
    }

    /** A lesson that the phone kept stands in Workspace after a new start of the app. A press plays it with no model call. */
    @Test fun aKeptLessonPlaysFromWorkspace() {
        val plan = checkNotNull(LessonPlan.parse(Json.parseToJsonElement(JSONObject(lesson()).getJSONObject("lesson").toString()) as JsonObject))
        phone(SavedLessons.Lesson("kept", 1L, REQUEST, "ru", listOf(ARCH, CABLE), plan)) { model, _ ->
            robot.click(robot.text(R.string.res_workspace))
            robot.waitFor(robot.text(R.string.res_workspace_hint))
            robot.reveal(TITLE)
            robot.awaitFrames(10); robot.saveScreen(File(files, "${name.methodName}-workspace.png"))
            robot.click(TITLE)
            step(2)
            robot.waitUntil(20_000) { stage(model) == "Арка сбоку" }
            robot.awaitFrames(10); robot.saveScreen(File(files, "${name.methodName}-step2.png"))
            assertEquals(0 to 0, agent.size to routed.size)
            assertEquals(0, store.finds.size)
        }
    }

    /** A typed request in the voice mode makes a lesson too, and the work card names it while the agent of a spoken one works. */
    @Test fun theWorkCardShowsWhileTheAgentWorksAndATypedRequestWorks() {
        val hold = CompletableDeferred<Unit>().also { gate = it }
        phone { model, scenario ->
            audio.say(parts, REQUEST)
            robot.waitUntil(20_000) { agent.size == 1 }
            assertEquals(fixture.context.getString(R.string.stage_work_lesson, REQUEST).take(30), model.liveWorkCard?.take(30))
            robot.awaitFrames(10); robot.saveScreen(File(files, "${name.methodName}-work.png"))
            hold.complete(Unit)
            step(1)
            answers += listOf(SEARCH, READ, lesson())
            scenario.onActivity { model.editDraft(Draft("Придумай урок о мостах")); model.sendLiveTyped() }
            robot.waitUntil(30_000) { model.madeLessons.size == 2 }
            step(1, times = 2)
        }
    }

    private companion object {
        const val REQUEST = "Сделай урок про арочный и вантовый мосты"
        const val TITLE = "Два моста"
        const val STEPS = 8
        const val SEARCH = """{"calls":[{"tool":"store_find","query":"арочный мост"},{"tool":"store_find","query":"вантовый мост"}]}"""
        const val READ = """{"calls":[{"tool":"store_contents","ids":["$ARCH","$CABLE"]}]}"""
        private val ORDER = listOf("Первый", "Второй", "Третий", "Четвёртый", "Пятый", "Шестой", "Седьмой", "Восьмой")
        fun first(n: Int) = "${ORDER[n - 1]} шаг начался возле старого каменного моста над холодной рекой."
        /** A text of about 225 characters, or a shorter one for the step with no source. */
        private fun say(n: Int) = first(n) + (if (n == 4) " Рядом стоит другой мост." else " Тяжёлая машина медленно едет по мосту с одного берега на другой." +
            " Мост держит её, потому что камни крепко давят друг на друга. Внизу тихо течёт вода.")

        /** The lesson of the scripted agent by the checks of the host, with [view] at its second step. */
        fun lesson(view: String = ARCH_SIDE): String {
            fun step(n: Int, source: String?, view: String?, card: String?) = JSONObject().put("say", say(n)).put("source", source ?: JSONObject.NULL)
                .put("view", view ?: JSONObject.NULL).put("cards", JSONArray(listOfNotNull(card)))
            fun option(text: String, right: Boolean, reply: String) = JSONObject().put("text", text).put("right", right).put("reply", reply)
            return JSONObject().put("lesson", JSONObject().put("title", TITLE).put("question", "Почему мост не падает?").put("steps", JSONArray(listOf(
                step(1, "$ARCH#s1", ARCH_PICTURE, "c1"), step(2, "$ARCH#s2", view, "c1"), step(3, "$ARCH#s2", null, "c2"), step(4, null, CABLE_PICTURE, null),
                step(5, "$CABLE#s1", CABLE_PICTURE, "c3"), step(6, "$CABLE#s2", null, "c3"), step(7, "$ARCH#s3", ARCH_SIDE, "c2"), step(8, "$ARCH#s1", ARCH_PICTURE, "c1"))))
                .put("bet", JSONObject().put("after", 3).put("text", "Как думаешь, что держит второй мост?").put("options", JSONArray(listOf(
                    option("Тросы", true, "Да, его держат тросы."), option("Клей", false, "Клей тут ни при чём. Мост держат тросы."),
                    option("Вода", false, "Вода течёт внизу. Мост держат тросы.")))))).toString()
        }
    }
}
