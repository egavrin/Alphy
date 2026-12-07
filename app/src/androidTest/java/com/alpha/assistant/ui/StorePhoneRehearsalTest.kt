package com.alpha.assistant.ui

import android.graphics.Color
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreFixtures.ARCH
import com.alpha.assistant.store.StoreFixtures.ARCH_STEPS
import com.alpha.assistant.store.StoreFixtures.CABLE
import com.alpha.assistant.store.StoreFixtures.CABLE_STEPS
import com.alpha.assistant.store.StoreLog
import com.alpha.assistant.store.StoreRecord
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.LocalDecisions
import com.alpha.assistant.voice.ModelSpec
import com.alpha.assistant.voice.PhoneDecisions
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlin.math.abs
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
 * The store walk on the engine on the phone, with the local decision model of the app: no fake sends the classifier answers. The person's words
 * come from a scripted recognizer, and a scripted chat answers the routing, retell, and route calls. The walk gives its items to the decision
 * model as the steps of a scene, so its commands act with no routing call. Each test writes the store records to store-phone-<test>.json and
 * its pictures to store-phone/ in the external files directory of the app.
 */
class StorePhoneRehearsalTest {
    @get:Rule val name = TestName()
    private val fixture = ShellFixture("store-phone")
    private val robot = ShellRobot("store-phone")
    private val audio = phoneAudio()
    private val parts = ScriptedParts(charMs = 40)
    private val store = StoreFixtures.FakeStore(answer = { question ->
        if (question == CABLE_TITLE) StoreFixtures.only(CABLE, pictures = true) else StoreFixtures.pack(pictures = true)
    })
    private val routed = CopyOnWriteArrayList<String>()
    /** A retell answer waits for this gate when a test sets it, and [retold] counts the retell answers. */
    @Volatile private var retellGate: CompletableDeferred<Unit>? = null
    private val retold = AtomicInteger()
    private val decideView = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    private val files = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "store-phone").apply { mkdirs() }

    @Before fun base() {
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        ViewDecider.decide = { _, _, _, _ -> null }
        NextIdeas.ask = { _, _, _ -> JSONObject().put("ideas", JSONArray()).toString() }
        NextStepDecider.decide = { _, _, ids, _ -> ids.take(1) }
        // No scene sets the state field of a picture, so a wait holds until the continue command or its timeout.
        LiveVoiceBridge.waitProbe = { _, _ -> false }
    }

    @After fun remove() {
        try {
            File(fixture.context.getExternalFilesDir(null), "store-phone-${name.methodName}.json")
                .writeText(JSONArray(StoreLog.all().map(StoreRecord::json)).toString(2))
            fixture.remove()
        } finally {
            store.close()
            ViewDecider.decide = decideView
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            LiveVoiceBridge.waitProbe = null
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    /**
     * The scripted chat: a store question takes the arch, the lesson question takes the lesson with the route star, sun, leaf, each other request
     * gets a plain answer, and a retell says «Смотри: <text>» for a Russian text and keeps a text in another language, as a model can do.
     */
    private val talk = object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (answerNoTemplate(request, emit)) return
            if (request.generationStage != null || request.follow) return
            val text = when {
                request.systemInstructions.startsWith(StoreCalls.RETELL_MARK) -> {
                    retellGate?.await()
                    retold.incrementAndGet()
                    JSONObject().put("steps", JSONArray(request.turns.single().text.removePrefix("STEPS:\n").lines().map { it.substringAfter(". ").let { text ->
                        if (CYRILLIC.containsMatchIn(text)) told(text) else text } })).toString()
                }
                request.systemInstructions.startsWith(StoreCalls.ROUTE_MARK) -> LESSON_ROUTE
                else -> {
                    val words = request.decisionContext?.originalUserTurn?.text.orEmpty()
                    routed += words
                    val view = when (words) { ARCH_QUESTION -> ChatToolReply.STORE + ARCH; LESSON_QUESTION -> ChatToolReply.LESSON
                        SCENE_QUESTION -> ChatToolReply.STORE + StoreFixtures.DECK; else -> null }
                        ?.takeIf { id -> request.views.any { it.id == id } }
                    if (view == null) JSONObject(chatDecision("answer", OTHER_ANSWER)).put("show", false).put("family", "explain").toString()
                    else JSONObject(chatDecision("screen", "Сейчас расскажу.", "The thing")).put("show", true).put("family", "explain").put("view", view).toString()
                }
            }
            emit(CloudEvent.RoundComplete(text, false))
        }
    }

    private fun phone(test: (ShellViewModel) -> Unit) {
        VoiceSettings(fixture.context, fixture.voiceStore).apply { listenWay = ListenWay.ALWAYS; appListening = false; storeAddress = store.base }
        val decisions = PhoneDecisions(LocalDecisions(fixture.context, checkNotNull(ModelSpec.read(fixture.context)) { "No local decision model" }))
        fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, decisions))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.startPhone(scenario, model, audio)
            try { test(model) } finally {
                scenario.onActivity { model.endLiveVoice() }
                robot.waitUntil { parts.closes.get() == parts.opens.get() }
            }
        }
    }

    private fun heard(text: String) = parts.spoken.count { text in it }
    /** The count of the stored text [text] and of its retold text in the voice. */
    private fun either(text: String) = heard(text) + heard(told(text))
    private fun waitHeard(text: String, times: Int = 1) = robot.waitUntil(30_000) { heard(text) >= times }

    /** The voice and the work are quiet for [ms] in a row. */
    private fun quiet(model: ShellViewModel, ms: Long = 1_500) {
        var since = SystemClock.uptimeMillis()
        robot.waitUntil(30_000) {
            val now = SystemClock.uptimeMillis()
            if (model.liveVoiceWorking || model.liveVoice.speaksNow || model.phone.state == TalkState.THINK) since = now
            now - since >= ms
        }
    }

    private fun stageTitle(model: ShellViewModel) = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
        ?.let { com.alpha.assistant.tools.ToolSpec.availablePersisted(it)?.title }

    /** The picture of [color] spans the screen from 10% to 90% of its width, so it fills the stage width. A copy goes to store-phone/[shot]. */
    private fun fillsWidth(color: Int, shot: String): Boolean {
        robot.awaitFrames(10)
        robot.saveScreen(File(files, "$shot.png"))
        val screen = checkNotNull(robot.automation.takeScreenshot())
        try {
            fun near(pixel: Int) = abs(Color.red(pixel) - Color.red(color)) < 16 && abs(Color.green(pixel) - Color.green(color)) < 16 &&
                abs(Color.blue(pixel) - Color.blue(color)) < 16
            val y = (0 until screen.height).firstOrNull { near(screen.getPixel(screen.width / 2, it)) } ?: return false
            return near(screen.getPixel(screen.width / 10, y + 4)) && near(screen.getPixel(screen.width * 9 / 10, y + 4))
        } finally { screen.recycle() }
    }

    /** A6 on the phone: the wait of a step holds, «Продолжай» ends it with no routing call, and each picture (320 and 1600 px) fills the width. */
    @Test fun continueEndsAWaitAndEachPictureFillsTheWidth() {
        store.answer = { StoreFixtures.pack(pictures = true, archWait = true) }
        phone { model ->
            audio.say(parts, ARCH_QUESTION)
            waitHeard(ARCH_STEPS[0])
            robot.waitUntil(10_000) { stageTitle(model) == "Арка" }
            assertTrue("the 320 px picture fills the width", fillsWidth(StoreFixtures.ARCH_COLOR, "small"))
            waitHeard(told(ARCH_STEPS[1]))
            robot.waitUntil(10_000) { stageTitle(model) == "Арка сбоку" }
            assertTrue("the 1600 px picture fills the width", fillsWidth(StoreFixtures.BIG_COLOR, "large"))
            quiet(model)
            assertEquals(0, heard(told(ARCH_STEPS[2])))
            audio.say(parts, "Продолжай")
            waitHeard(told(ARCH_STEPS[2]))
            assertEquals(listOf(ARCH_QUESTION), routed.toList())
            robot.waitUntil(5_000) { StoreLog.last?.waits == listOf("2:continue") }
        }
    }

    /** A8 on the phone: a named question in the middle of a step stops the walk, and «Продолжай» goes on at the same step. */
    @Test fun continueAfterAQuestionInTheMiddleGoesOnAtTheSameStep() {
        phone { model ->
            audio.say(parts, ARCH_QUESTION)
            waitHeard(told(ARCH_STEPS[1]))
            audio.say(parts, "Алфи, $OTHER_QUESTION")
            waitHeard(OTHER_ANSWER)
            quiet(model)
            audio.say(parts, "Продолжай")
            waitHeard(told(ARCH_STEPS[2]))
            assertEquals(2, heard(told(ARCH_STEPS[1])))
            assertEquals(routed.toString(), 2, routed.size)
            assertTrue(routed.toString(), "тросы" in routed[1])
        }
    }

    /** A7 on the phone: the walk ends with the offer of its link, and the yes opens the linked subject from a new pack with no routing call. */
    @Test fun theYesToALinkOfferOpensTheLinkedSubject() {
        phone { model ->
            audio.say(parts, ARCH_QUESTION)
            waitHeard(CABLE_TITLE)
            quiet(model)
            audio.say(parts, "Давай")
            waitHeard(CABLE_STEPS[0])
            assertEquals(listOf(ARCH_QUESTION, CABLE_TITLE), store.questions.toList())
            assertEquals(listOf(ARCH_QUESTION), routed.toList())
        }
    }

    /** A6 on the phone: the answer to a question of the walk is recorded, and the walk goes on with no routing call. */
    @Test fun theAnswerToAQuestionOfTheWalkIsRecorded() {
        store.answer = { StoreFixtures.pack(ask = true, pictures = true) }
        phone { model ->
            audio.say(parts, ARCH_QUESTION)
            waitHeard(StoreFixtures.ASK)
            quiet(model)
            assertFalse(heard(told(ARCH_STEPS[2])) > 0)
            audio.say(parts, ANSWER)
            waitHeard(told(ARCH_STEPS[2]))
            assertEquals(listOf(ANSWER), checkNotNull(StoreLog.last).answers)
            assertEquals(listOf(ARCH_QUESTION), routed.toList())
        }
    }

    /**
     * A8 on the phone, as the real store gives a lesson: three subjects of five steps, an ask in the first, and link claims in English that the
     * retell keeps. The walk tells each subject to the end, the answer at the ask goes on with no routing call, the stage shows the picture of
     * a subject whose first step shows nothing, and «Продолжай» after a question in the middle returns to the lesson.
     */
    @Test fun aLessonOfThreeSubjectsWalksToTheEnd() {
        store.answer = { StoreFixtures.lesson() }
        phone { model ->
            audio.say(parts, LESSON_QUESTION)
            waitHeard(StoreFixtures.LESSON_ASK)
            quiet(model)
            audio.say(parts, NOT_KNOWN)
            waitHeard(told(StoreFixtures.lessonStep("Солнце", 1)))
            robot.waitUntil(10_000) { stageTitle(model) == "Солнце" }
            waitHeard(told(StoreFixtures.lessonStep("Солнце", 2)))
            audio.say(parts, "Алфи, $OTHER_QUESTION")
            waitHeard(OTHER_ANSWER)
            quiet(model)
            audio.say(parts, "Продолжай")
            waitHeard(told(StoreFixtures.lessonStep("Лист", 5)))
            // The first step sounds with its stored text, and each later one with its retold text.
            assertTrue(heard(StoreFixtures.lessonStep("Звезда", 1)) > 0)
            for (title in listOf("Звезда", "Солнце", "Лист")) for (n in 1..5) if (title != "Звезда" || n > 1)
                assertTrue("$title $n", heard(told(StoreFixtures.lessonStep(title, n))) > 0)
            val record = checkNotNull(StoreLog.last)
            assertEquals("lesson", record.mode)
            assertEquals(listOf(StoreFixtures.STAR, StoreFixtures.SUN, StoreFixtures.LEAF), record.subjects)
            assertEquals(listOf(NOT_KNOWN), record.answers)
            // The record keeps each card by its subject: both cards c1 of the star and of the sun.
            assertTrue(record.cards.toString(), listOf(StoreFixtures.STAR, StoreFixtures.SUN).all { s -> record.cards.any { it.second.endsWith("/$s/c1") } })
            assertTrue(record.views.toString(), record.views.containsAll(StoreFixtures.LESSON_VIEWS))
            assertEquals(routed.toString(), 2, routed.size)
            assertTrue(routed.toString(), routed[0] == LESSON_QUESTION && "тросы" in routed[1])
        }
    }

    /**
     * The first step sounds with its stored text before any retell answer, a step that is due before its late retell batch sounds with its
     * stored text, the walk goes on with the retold texts after the batch, and the steps keep their order. The record has the time of each call.
     */
    @Test fun theFirstStepSoundsAtOnceAndALateRetellFallsBackToTheStoredText() {
        store.answer = { StoreFixtures.lesson() }
        val gate = CompletableDeferred<Unit>().also { retellGate = it }
        phone { model ->
            audio.say(parts, LESSON_QUESTION)
            waitHeard(StoreFixtures.lessonStep("Звезда", 1))
            assertEquals(0, retold.get())
            // The batch of the rest of the star is late: its steps sound with their stored texts, with no wait for it.
            waitHeard(StoreFixtures.lessonStep("Звезда", 2))
            waitHeard(StoreFixtures.LESSON_ASK)
            assertEquals(0, retold.get())
            gate.complete(Unit)
            robot.waitUntil(10_000) { retold.get() == 2 }
            quiet(model)
            audio.say(parts, NOT_KNOWN)
            waitHeard(told(StoreFixtures.lessonStep("Лист", 5)))
            assertEquals(0, heard(told(StoreFixtures.lessonStep("Звезда", 2))))
            // The order: the first sounding of each step, stored or retold, comes after the one of the step before it.
            val spoken = parts.spoken.toList()
            val firsts = listOf("Звезда", "Солнце", "Лист").flatMap { title -> (1..5).map { n -> StoreFixtures.lessonStep(title, n) } }.map { text ->
                spoken.indexOfFirst { text in it || told(text) in it }
            }
            assertTrue(firsts.toString(), firsts.none { it < 0 } && firsts.zipWithNext().all { (a, b) -> a < b })
            val record = checkNotNull(StoreLog.last)
            assertTrue(record.toString(), record.routingMs != null && record.routeMs.size == 1 && record.retellMs.size == 2 && record.retold)
        }
    }

    /**
     * A scene view of the store, with no 3D on the emulator: its files come by hash, its app is a stored scene with both actions, its data file,
     * and its texture, a step with an action sends that action to the stage on the present press path, a step that waits holds until the state
     * field of the scene app, and each step is told although no scene draws.
     */
    @Test fun aSceneStepSendsItsActionAndItsWaitHoldsForTheStateField() {
        store.answer = { StoreFixtures.scenes() }
        // The kept files of earlier tests would answer by hash with no read, so the store client starts with no kept file.
        File(fixture.context.cacheDir, "store-files").deleteRecursively()
        val probes = CopyOnWriteArrayList<Pair<String?, String>>()
        val met = java.util.concurrent.atomic.AtomicBoolean(false)
        LiveVoiceBridge.waitProbe = { toolId, field -> probes += toolId to field; met.get() }
        val presses = CopyOnWriteArrayList<Pair<String, String>>()
        phone { model ->
            val watch = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default).launch {
                checkNotNull(model.livePresses).collect { presses += it.toolId to it.control.actionId }
            }
            try {
                audio.say(parts, SCENE_QUESTION)
                waitHeard(StoreFixtures.DECK_STEPS[0])
                robot.waitUntil(10_000) { model.tools.tools.find { it.id == model.stageToolId }?.let { com.alpha.assistant.tools.ToolSpec.availablePersisted(it) }?.storedScene != null }
                val tool = checkNotNull(model.tools.tools.find { it.id == model.stageToolId })
                val spec = checkNotNull(com.alpha.assistant.tools.ToolSpec.availablePersisted(tool))
                assertTrue(spec.threeScene)
                assertEquals(listOf("load", "lift"), checkNotNull(spec.storedScene).actions.map { it.id })
                assertEquals(listOf("stone"), spec.storedScene!!.textures.map { it.slot })
                assertTrue(spec.sceneAssets.toString(), spec.sceneAssets.any { it.name == "deck.json" })
                StoreFixtures.SCENE_FILES.forEach { name -> assertTrue(name, (store.fileReads[StoreFixtures.hash(name)] ?: 0) >= 1) }
                // Step 2 goes to the voice when step 1 starts to sound, before or after the retell answer: either text counts.
                robot.waitUntil(30_000) { either(StoreFixtures.DECK_STEPS[1]) > 0 }
                robot.waitUntil(10_000) { presses.any { it == tool.id to "load" } }
                robot.waitUntil(10_000) { probes.any { it == tool.id to StoreFixtures.WAITS } }
                quiet(model)
                assertEquals(0, either(StoreFixtures.DECK_STEPS[2]))
                met.set(true)
                robot.waitUntil(30_000) { either(StoreFixtures.DECK_STEPS[2]) > 0 }
                robot.waitUntil(10_000) { presses.any { it == tool.id to "lift" } }
                robot.waitUntil(5_000) { StoreLog.last?.waits == listOf("2:state") }
                File(files, "scene-3d.txt").writeText("ThreeSceneWebView.available=${com.alpha.assistant.tools.three.ThreeSceneWebView.available()}\n")
            } finally { watch.cancel() }
        }
    }

    private companion object {
        const val SCENE_QUESTION = "Как настил моста держит груз?"
        const val LESSON_QUESTION = "Проведи урок: путь света от звезды до листа"
        const val NOT_KNOWN = "Не знаю, расскажи дальше"
        val CYRILLIC = Regex("[А-Яа-яЁё]")
        val LESSON_ROUTE = JSONObject().put("route", JSONArray(listOf(JSONObject().put("subject", StoreFixtures.STAR).put("via", JSONObject.NULL),
            JSONObject().put("subject", StoreFixtures.SUN).put("via", "l1"), JSONObject().put("subject", StoreFixtures.LEAF).put("via", "l2")))).toString()
        const val ARCH_QUESTION = "Почему арочный мост не падает?"
        const val OTHER_QUESTION = "а из чего делают тросы?"
        const val OTHER_ANSWER = "Тросы делают из стальных проволок."
        const val ANSWER = "Камни давят друг на друга"
        const val CABLE_TITLE = "Вантовый мост"
        fun told(text: String) = "Смотри: " + text.replaceFirstChar { it.lowercase() }
    }
}
