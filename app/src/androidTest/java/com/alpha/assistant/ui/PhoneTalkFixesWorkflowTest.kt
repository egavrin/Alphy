package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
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
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.EARLY_BRIEF
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.OWN_WINDOW_MS
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.PhoneParts
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.SileroSpeaker
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.answer
import com.alpha.assistant.voice.localRecord
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The faults of the voice talk that the source audit and the 22 real turns of Alpha 55 and 56 found (steps 3 to 6 of the fix order), on the
 * engine on the phone. The shell, the kit, the bridge, the stage, the test content base, and the engine are real; the audio, the recognizer,
 * the voice, the chat, the view decider, the idea call, and the decisions are scripted. No test reaches a paid service.
 */
class PhoneTalkFixesWorkflowTest {
    private val fixture = ShellFixture("phone-talk-fixes")
    private val robot = ShellRobot("phone-talk-fixes")
    private val audio = phoneAudio()
    private val log = ArrayList<String>()
    private val decide = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    /** The views that the view decider got for each request, in order. */
    private val decided = CopyOnWriteArrayList<List<String>>()
    @Volatile private var viewAnswer: (String) -> Pair<String, Double>? = { "none" to 0.9 }

    @Before fun base() {
        LiveVoiceBridge.classifierOffForApp = false
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        ViewDecider.decide = { _, words, views, _ -> decided += views.map { it.id }; viewAnswer(words) }
        NextIdeas.ask = { _, _, _ -> null }
        NextStepDecider.decide = { _, _, _, _ -> emptyList() }
    }

    @After fun remove() {
        try { fixture.remove() } finally {
            ViewDecider.decide = decide
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            ContentBase.use(null)
            LibrarySearch.use(null)
            LibrarySearch.failedScenes.clear()
        }
    }

    // A1, A3, A5 ------------------------------------------------------------------------------------------------------------------------

    /**
     * A1: a ready screen that a template call took is on the stage. The next request lists it nowhere: not in the views of the routing call,
     * not in the views of the view decider, and not in the candidates of a template call.
     */
    @Test fun aShownReadyScreenIsNoCandidateOfTheNextRequest() {
        val chat = FixTalk(route = { text, request -> if (text == KITE) screen(request, KITE_ANSWER) else screen(request, SHIP_ANSWER) },
            template = { request -> if (KITE_ID in task(request)) TAKE_KITE else SHIP })
        talk("shown-candidate", chat) { model, parts ->
            say(model, parts, KITE)
            val kite = shownScene(model)
            log += "turn 1: stage ${headOf(model, kite)}"
            assertTrue(headOf(model, kite), headOf(model, kite).startsWith(KITE_HEAD))
            val before = chat.templates.size
            say(model, parts, KITE, SETTLE_MS)
            robot.waitUntil(30_000) { chat.routed.size == 2 }
            robot.waitUntil(30_000) { model.stageToolId != kite.id && model.stageToolId != null }
            val views = chat.routed[1].views.map { it.id }
            val tasks = chat.templates.drop(before).map(::task)
            log += "turn 2: routing views $views, view decider ${decided.lastOrNull()}, template tasks ${tasks.size}"
            assertFalse(views.toString(), KITE_ID in views)
            assertFalse(decided.toString(), decided.lastOrNull().orEmpty().contains(KITE_ID))
            assertTrue(tasks.none { KITE_ID in it })
        }
    }

    /**
     * A3: a stored screen is on the stage, the decision on the phone hears a request for photos of one named thing, and the routing step
     * answers with a change of that screen. The screen stays as it was, and the request gets a new screen.
     */
    @Test fun aNamedThingOnAStoredScreenNeverChangesThatScreen() {
        val chat = FixTalk(route = { text, request -> when (text) {
            KITE -> screen(request, KITE_ANSWER, KITE_ID)
            else -> JSONObject(chatDecision("refine", "Вот змей.", "Show the kite closer")).put("family", "explain").apply { if (request.views.isNotEmpty()) put("view", "") }.toString()
        } }, template = { SHIP })
        val decisions = ScriptedDecisions(answers = { questions -> listOf(answer(LiveProtocol.USER_COMMAND, "none", 0.9), answer(LiveProtocol.USER_STEP, "none", 0.9),
            answer(LiveProtocol.USER_VIEW, if (questions.words == THING) LiveProtocol.PHOTOS else "none", 0.96)) })
        talk("named-thing", chat, decisions) { model, parts ->
            say(model, parts, KITE)
            val kite = shownScene(model)
            say(model, parts, THING, SETTLE_MS)
            robot.waitUntil(30_000) { chat.routed.size == 2 }
            robot.waitUntil(30_000) { !model.tools.busy && messages(model).last().status !in unfinishedStatuses }
            val stage = model.stageToolId
            val revision = model.tools.tools.first { it.id == kite.id }.revision
            log += "turn 2: stage $stage (kite ${kite.id}), kite revision $revision, last ${messages(model).last().let { "${it.status} ${it.toolId}" }}"
            assertEquals(1, revision)
            assertNotEquals(kite.id, stage)
            assertTrue(stage != null && model.tools.tools.first { it.id == stage }.let { headOf(model, it).startsWith(SHIP_HEAD) })
        }
    }

    /** A5: a newer spoken request cancels an older one that has not started its screen, so the newer one never waits behind it. */
    @Test fun aNewerSpokenRequestCancelsAnOlderOneThatHasNoScreen() {
        val gate = CompletableDeferred<Unit>()
        val chat = FixTalk(route = { text, request -> answer(request, if (text == QUESTION) FIRST_ANSWER else SECOND_ANSWER) })
        chat.hold = { text -> gate.takeIf { text == QUESTION } }
        try {
            talk("newer-request", chat) { model, parts ->
                say(model, parts, QUESTION)
                robot.waitUntil(10_000) { chat.routed.size == 1 }
                SystemClock.sleep(500)
                audio.say(parts, "Алфи, $SECOND")
                val at = SystemClock.uptimeMillis()
                robot.waitUntil(15_000) { chat.routed.size == 2 }
                robot.waitUntil(15_000) { SECOND_ANSWER in parts.spoken }
                val first = messages(model).first { it.role == "assistant" }
                log += "second routed and spoken after ${SystemClock.uptimeMillis() - at} ms, first ${first.status} ${first.errorCode}, spoken ${parts.spoken}"
                assertEquals("cancelled", first.status)
                assertFalse(FIRST_ANSWER in parts.spoken)
            }
        } finally { gate.complete(Unit) }
    }

    // A2, D3 ---------------------------------------------------------------------------------------------------------------------------

    /** A2: a ready screen with no text in the language of the talk is no candidate, so the phone voice never shows it silently. */
    @Test fun aScreenWithNoTextInTheTalkLanguageIsNoCandidate() {
        val chat = FixTalk(route = { _, request -> answer(request, "Дождь стучит по стеклу.") })
        talk("language", chat) { model, parts ->
            say(model, parts, RAIN)
            robot.waitUntil(15_000) { chat.routed.size == 1 }
            val views = chat.routed[0].views.map { it.id }
            log += "rain: routing views $views, view decider ${decided.lastOrNull()}"
            assertFalse(views.toString(), RAIN_ID in views)
            assertFalse(decided.toString(), decided.flatten().contains(RAIN_ID))
        }
    }

    /** A2: a ready screen that the view decider opens early comes in the language of a short Russian request, never in English. */
    @Test fun anEarlyViewOfAShortRussianRequestIsRussian() {
        viewAnswer = { words -> if (words == SHORT_KITE) KITE_ID to 0.95 else "none" to 0.9 }
        val chat = FixTalk(route = { _, request -> screen(request, KITE_ANSWER, KITE_ID) })
        talk("early-language", chat) { model, parts ->
            say(model, parts, SHORT_KITE)
            val kite = shownScene(model)
            robot.waitUntil(15_000) { messages(model).last().status !in unfinishedStatuses }
            log += "short request: head ${headOf(model, kite)}, note «${model.phone.note}»"
            assertTrue(headOf(model, kite), headOf(model, kite).startsWith(KITE_HEAD))
            assertEquals("", model.phone.note)
        }
    }

    /** D3: a ready screen for ages 8 to 10 is no candidate for a listener of 4 to 6. */
    @Test fun aScreenForOlderChildrenIsNoCandidateForASmallChild() = ages(Listener.CHILD_4_6, listed = false)

    /** D3: the same screen stays a candidate for an adult. */
    @Test fun theSameScreenIsACandidateForAnAdult() = ages(Listener.ADULT, listed = true)

    private fun ages(listener: Listener, listed: Boolean) {
        val chat = FixTalk(route = { _, request -> answer(request, "Планеты идут по порядку от Солнца.") })
        talk("ages-${listener.key}", chat, listener = listener) { model, parts ->
            say(model, parts, PLANETS)
            robot.waitUntil(15_000) { chat.routed.size == 1 }
            val views = chat.routed[0].views.map { it.id }
            log += "${listener.key}: routing views $views, view decider ${decided.lastOrNull()}"
            assertEquals(views.toString(), listed, PLANETS_ID in views)
        }
    }

    // B1, B2, B3 -----------------------------------------------------------------------------------------------------------------------

    /**
     * B1, B3: the early template call of each spoken screen request gets the last turns of the talk, and with a shown screen its title, as
     * the routing call does. A later topic gets the early call as the first one does.
     */
    @Test fun theEarlyTemplateCallGetsTheTalkAndEachTopicGetsIt() {
        val chat = FixTalk(route = { text, request -> if (text == MILKY) answer(request, MILKY_ANSWER) else screen(request, SHIP_ANSWER) },
            template = { SHIP })
        talk("early-talk", chat) { model, parts ->
            say(model, parts, MILKY)
            robot.waitUntil(15_000) { MILKY_ANSWER in parts.spoken }
            say(model, parts, SCREEN_REQUEST)
            val first = shownScene(model)
            val early1 = chat.templates.filter { EARLY_BRIEF in task(it) && SCREEN_REQUEST in task(it) }
            say(model, parts, BOAT)
            robot.waitUntil(30_000) { model.stageToolId != first.id && model.stageToolId != null }
            val early2 = chat.templates.filter { EARLY_BRIEF in task(it) && BOAT in task(it) }
            log += "early calls: topic 1 ${early1.size} (talk in it ${early1.any { MILKY in task(it) && MILKY_ANSWER in task(it) }}), " +
                "topic 2 ${early2.size} (title in it ${early2.any { SHIP_TITLE in task(it) }})"
            assertTrue(early1.isNotEmpty() && early1.all { MILKY in task(it) && MILKY_ANSWER in task(it) })
            assertTrue(early2.isNotEmpty() && early2.all { SHIP_TITLE in task(it) })
        }
    }

    /** B2: the early call took a ready screen of another subject than the routing decision. The early screen goes, and the routing screen comes. */
    @Test fun anEarlyScreenOfAnotherSubjectGivesWayToTheRoutingScreen() {
        val chat = FixTalk(route = { _, request -> screen(request, SHIP_ANSWER) },
            template = { request -> if (EARLY_BRIEF in task(request)) TAKE_KITE else SHIP })
        talk("early-subject", chat) { model, parts ->
            robot.shell("logcat -c")
            // The request lists ready views, so the routing decision names its view ("" for a drawn screen).
            say(model, parts, KITE)
            val shown = shownScene(model)
            val drops = robot.shell("logcat -d -s AlphyShell:I").lines().filter { "early drop" in it }
            log += "stage ${headOf(model, shown)}, drops $drops"
            assertTrue(headOf(model, shown), headOf(model, shown).startsWith(SHIP_HEAD))
            assertTrue(drops.toString(), drops.any { "reason=subject" in it })
        }
    }

    /** B3: the time from the phrase end to the full screen of a second topic, with a slow routing call, is not longer than that of the first topic. */
    @Test fun aSecondTopicIsAsFastAsTheFirst() {
        val chat = FixTalk(route = { _, request -> screen(request, SHIP_ANSWER) }, template = { SHIP })
        chat.routeMs = ROUTE_MS
        chat.templateMs = TEMPLATE_MS
        talk("second-topic", chat) { model, parts ->
            val first = timed(model, parts, SCREEN_REQUEST, null)
            val second = timed(model, parts, BOAT, model.stageToolId)
            log += "full screen: topic 1 $first ms, topic 2 $second ms (routing $ROUTE_MS ms)"
            assertTrue("topic 1 $first ms, topic 2 $second ms", second <= first + 800)
        }
    }

    private fun timed(model: ShellViewModel, parts: ScriptedParts, text: String, before: String?): Long {
        say(model, parts, text)
        val at = SystemClock.uptimeMillis()
        robot.waitUntil(30_000) { model.stageToolId != null && model.stageToolId != before && !model.tools.busy }
        return SystemClock.uptimeMillis() - at
    }

    // C1 to C5 -------------------------------------------------------------------------------------------------------------------------

    /** C1: the longest spoken answer that the rules permit for a small child sounds whole on the phone. */
    @Test fun aLongChildAnswerSoundsWhole() {
        val chat = FixTalk(route = { _, request -> answer(request, LONG_ANSWER) })
        talk("long-answer", chat, parts = ScriptedParts(sentenceMs = 200, pieceMs = 10)) { model, parts ->
            say(model, parts, QUESTION)
            robot.waitUntil(60_000) { LONG.last() in parts.spoken || model.phone.state == TalkState.FOLLOW && parts.spoken.isNotEmpty() }
            SystemClock.sleep(1_000)
            log += "answer of ${LONG_ANSWER.length} characters: ${parts.spoken.count { it in LONG }} of ${LONG.size} sentences, last «${parts.spoken.lastOrNull()}»"
            assertEquals(LONG, parts.spoken.filter { it in LONG })
        }
    }

    /** C2: an answer that comes while a tap stopped the thinking sounds when the listen window ends with no new phrase. */
    @Test fun aLateAnswerAfterATapSoundsWhenTheWindowEnds() = late("window") { model, parts, scenario, gate ->
        robot.tapStatus(scenario)
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        gate.complete(Unit)
        robot.waitUntil(FOLLOW_MS + 10_000) { FIRST_ANSWER in parts.spoken }
        val lines = voiceLines().filter { "late answer" in it }
        log += "late answer: spoken ${parts.spoken}, log $lines"
        assertTrue(lines.toString(), lines.any { "late answer spoken" in it })
    }

    /** C2: a new phrase in the listen window replaces the late answer, which goes with a log line. */
    @Test fun aLateAnswerGivesWayToANewPhrase() = late("replaced") { model, parts, scenario, gate ->
        robot.tapStatus(scenario)
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        gate.complete(Unit)
        SystemClock.sleep(1_000)
        audio.say(parts, SECOND)
        robot.waitUntil(15_000) { SECOND_ANSWER in parts.spoken }
        SystemClock.sleep(FOLLOW_MS)
        val lines = voiceLines().filter { "late answer" in it }
        log += "replaced: spoken ${parts.spoken}, log $lines"
        assertFalse(FIRST_ANSWER in parts.spoken)
        assertTrue(lines.toString(), lines.any { "late answer dropped" in it })
    }

    private fun late(name: String, act: (ShellViewModel, ScriptedParts, androidx.test.core.app.ActivityScenario<com.alpha.assistant.CloudTestActivity>, CompletableDeferred<Unit>) -> Unit) {
        val gate = CompletableDeferred<Unit>()
        val chat = FixTalk(route = { text, request -> answer(request, if (text == QUESTION) FIRST_ANSWER else SECOND_ANSWER) })
        chat.hold = { text -> gate.takeIf { text == QUESTION } }
        try {
            talk("late-$name", chat, withScenario = { scenario, model, parts ->
                robot.shell("logcat -c")
                say(model, parts, QUESTION)
                robot.waitUntil(10_000) { chat.routed.size == 1 }
                SystemClock.sleep(300)
                // The held routing call ends before the session ends, so the end of the voice mode never waits for it.
                try { act(model, parts, scenario, gate) } finally { gate.complete(Unit) }
            }) { _, _ -> }
        } finally { gate.complete(Unit) }
    }

    /** C3: a stop while the next sentence is still in synthesis keeps it, so «Продолжай» says it. */
    @Test fun aStopDuringSynthesisKeepsTheSentenceForTheResume() {
        val chat = FixTalk(route = { _, request -> answer(request, "$SLOW_FIRST $SLOW_SECOND") })
        val inner = ScriptedParts(sentenceMs = 1_200, pieceMs = 100)
        val slow = SlowParts(inner, SLOW_SECOND, 4_000)
        talk("synthesis", chat, parts = inner, phoneParts = slow) { model, parts ->
            val sounded = CopyOnWriteArrayList<String>()
            val listen = Thread { soundedOf(model, sounded, listOf(SLOW_FIRST, SLOW_SECOND)) }.apply { isDaemon = true; start() }
            try {
                say(model, parts, QUESTION)
                robot.waitUntil(15_000) { SLOW_FIRST in sounded }
                SystemClock.sleep(1_800)
                audio.say(parts, "Альфа.")
                robot.waitUntil { model.phone.state == TalkState.STOPPED }
                val routed = chat.routed.size
                SystemClock.sleep(600)
                audio.say(parts, CONTINUE_REQUEST)
                robot.waitUntil(15_000) { SLOW_SECOND in sounded }
                log += "stop in synthesis: sounded $sounded, routing calls ${chat.routed.size}"
                assertEquals(routed, chat.routed.size)
            } finally { listen.interrupt() }
        }
    }

    /** C4: «Продолжай, пожалуйста» after a stop word goes on with the cut reply, with no routing call. */
    @Test fun continueWithMoreWordsGoesOn() = goesOn("please", "Продолжай, пожалуйста.")

    /** C4: "Continue please" goes on when the decision model answers continue. */
    @Test fun continueThatTheDecisionModelHearsGoesOn() = goesOn("english", "Continue please.", ScriptedDecisions(answers = { questions ->
        listOf(answer(LiveProtocol.USER_COMMAND, if (questions.words == "Continue please.") "continue" else "none", 0.9),
            answer(LiveProtocol.USER_STEP, "none", 0.9), answer(LiveProtocol.USER_VIEW, "none", 0.9))
    }))

    private fun goesOn(name: String, words: String, decisions: ScriptedDecisions = noCommand()) {
        val chat = FixTalk(route = { _, request -> answer(request, FIVE.joinToString(" ")) })
        talk("continue-$name", chat, decisions, parts = ScriptedParts(sentenceMs = 1_500, pieceMs = 100)) { model, parts ->
            say(model, parts, QUESTION)
            robot.waitUntil(15_000) { FIVE[1] in model.phone.speech }
            audio.say(parts, "Тихо.")
            robot.waitUntil { model.phone.state == TalkState.STOPPED }
            val routed = chat.routed.size
            SystemClock.sleep(600)
            audio.say(parts, words)
            robot.waitUntil(30_000) { FIVE.last() in model.phone.speech }
            log += "«$words»: routing calls ${chat.routed.size} (before $routed), spoken ${parts.spoken}"
            assertEquals(routed, chat.routed.size)
        }
    }

    /** C5: a decision model that throws is no answer: the turn goes on to the routing step, and the voice says the answer. */
    @Test fun aDecisionModelErrorIsNoAnswer() {
        val chat = FixTalk(route = { _, request -> answer(request, FIRST_ANSWER) })
        val decisions = ScriptedDecisions(answers = { throw IllegalStateException("scripted model failure") })
        talk("model-error", chat, decisions) { _, parts ->
            say(OUTSIDE, parts, QUESTION)
            robot.waitUntil(15_000) { FIRST_ANSWER in parts.spoken }
            log += "model error: spoken ${parts.spoken}, decisions ${decisions.asked.size}"
            assertTrue(decisions.asked.isNotEmpty())
        }
    }

    // D2 -------------------------------------------------------------------------------------------------------------------------------

    /** D2: a stop word inside a longer sentence does not stop the reply. */
    @Test fun aStopWordInsideASentenceIsNoStop() {
        val chat = FixTalk(route = { _, request -> answer(request, FIVE.joinToString(" ")) })
        talk("stop-inside", chat, parts = ScriptedParts(sentenceMs = 1_500, pieceMs = 100)) { model, parts ->
            say(model, parts, QUESTION)
            robot.waitUntil(15_000) { FIVE[1] in model.phone.speech }
            audio.say(parts, "Там было очень тихо.")
            robot.waitUntil(30_000) { FIVE.last() in model.phone.speech || model.phone.state == TalkState.STOPPED }
            log += "stop word inside: state ${model.phone.state}, spoken ${parts.spoken}"
            assertEquals(FIVE, parts.spoken.filter { it in FIVE })
        }
    }

    /** D2: a name form inside a longer phrase is no call: in the follow window the phrase is a turn whole, and in the wait for the name it is none. */
    @Test fun aNameInsideAPhraseIsNoCall() {
        val chat = FixTalk(route = { _, request -> answer(request, FIRST_ANSWER) })
        talk("name-inside", chat) { model, parts ->
            say(model, parts, QUESTION)
            robot.waitUntil(15_000) { FIRST_ANSWER in parts.spoken && model.phone.state == TalkState.FOLLOW }
            SystemClock.sleep(600)
            audio.say(parts, STAR)
            robot.waitUntil(15_000) { chat.routed.size == 2 }
            val routed = chat.routed[1].decisionContext?.originalUserTurn?.text
            robot.waitUntil(FOLLOW_MS + 15_000) { model.phone.state == TalkState.WAIT_NAME }
            audio.say(parts, STAR_LATER)
            SystemClock.sleep(3_000)
            log += "name inside: routed «$routed», routing calls ${chat.routed.size}, state ${model.phone.state}"
            assertEquals(STAR, routed)
            assertEquals(2, chat.routed.size)
        }
    }

    // The talk ---------------------------------------------------------------------------------------------------------------------------

    /** The engine on the phone with [chat], [decisions], and the listener [listener]; [act] gets the model and the scripted parts. */
    private fun talk(name: String, chat: FixTalk, decisions: ScriptedDecisions = noCommand(), listener: Listener = Listener.CHILD_4_6,
        parts: ScriptedParts = ScriptedParts(sentenceMs = 600, pieceMs = 20), phoneParts: PhoneParts = parts,
        withScenario: ((androidx.test.core.app.ActivityScenario<com.alpha.assistant.CloudTestActivity>, ShellViewModel, ScriptedParts) -> Unit)? = null,
        act: (ShellViewModel, ScriptedParts) -> Unit) {
        VoiceSettings(fixture.context, fixture.voiceStore).listener = listener
        try {
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = chat, phoneVoice = PhoneVoiceSetup({ audio }, { phoneParts }, decisions,
                    PhoneTiming(followMs = FOLLOW_MS, listenMs = 3_000, pauseMs = 2_000)))
                fixture.launch().use { scenario ->
                    val model = checkNotNull(fixture.model)
                    robot.startPhone(scenario, model, audio)
                    if (withScenario != null) withScenario(scenario, model, parts) else act(model, parts)
                    scenario.onActivity { model.endLiveVoice() }
                }
            }
        } finally { localRecord("talk-fixes-$name", log) }
    }

    /** The person says [text]: after the name when the engine waits for it, else in the follow window, once the voice and the walk are quiet. */
    /**
     * [settleMs] after the quiet: a phrase that repeats the words of the last reply within [OWN_WINDOW_MS] of its sound is read as its
     * echo, so a request about the shown subject waits longer.
     */
    private fun say(model: ShellViewModel?, parts: ScriptedParts, text: String, settleMs: Long = 600) {
        if (model != null) robot.waitUntil(60_000) {
            model.phone.state in setOf(TalkState.FOLLOW, TalkState.LISTEN, TalkState.WAIT_NAME) && !model.liveWalking && !model.tools.busy
        }
        if (model == null || model.phone.state == TalkState.WAIT_NAME) {
            audio.say(parts, "Алфи.")
            if (model != null) robot.waitUntil { model.phone.state == TalkState.LISTEN } else SystemClock.sleep(1_000)
        }
        SystemClock.sleep(settleMs)
        // After a long settle the follow window can end first, so the phrase starts with the name, as a person says it then.
        audio.say(parts, if (settleMs > 600 && model != null && model.phone.state != TalkState.LISTEN) "Алфи, $text" else text)
    }

    /** The scene that the stage shows after the request, once its build ended. */
    private fun shownScene(model: ShellViewModel): com.alpha.assistant.tools.ToolRecord {
        val before = model.stageToolId
        robot.waitUntil(60_000) { model.stageToolId != null && model.stageToolId != before && !model.tools.busy }
        return model.tools.tools.first { it.id == model.stageToolId }
    }

    private fun headOf(model: ShellViewModel, record: com.alpha.assistant.tools.ToolRecord) =
        (model.tools.savedNarration(record) ?: appFileOf(record)).orEmpty().lineSequence().first()

    private fun messages(model: ShellViewModel) = model.snapshot.selected?.messages.orEmpty()

    private fun voiceLines() = robot.shell("logcat -d -s AlphyVoice:I").lines()

    /** The task text of a template call. */
    private fun task(request: CloudRequest) = request.turns.last().text

    private fun answer(request: CloudRequest, text: String) =
        JSONObject(chatDecision("answer", text)).apply { if (request.views.isNotEmpty()) put("view", "") }.toString()

    private fun screen(request: CloudRequest, text: String, view: String = "") =
        JSONObject(chatDecision("screen", text, "The screen of the request")).put("show", true).put("family", "explain")
            .apply { if (request.views.isNotEmpty()) put("view", view) }.toString()

    /** Scripted parts whose voice takes [waitMs] before the first sound of [slow], as a busy phone makes a long sentence. */
    private class SlowParts(private val inner: ScriptedParts, private val slow: String, private val waitMs: Long) : PhoneParts by inner {
        override fun speak(sentence: String, speaker: SileroSpeaker, chunk: (ShortArray) -> Unit) {
            if (sentence == slow) Thread.sleep(waitMs)
            inner.speak(sentence, speaker, chunk)
        }
    }

    /**
     * The scripted chat: [route] gives the routing decision of each request text after [routeMs], or after its gate of [hold]. [template] gives
     * the reply of each template call. A follow call gets no decision.
     */
    private class FixTalk(private val route: (String, CloudRequest) -> String, private val template: (CloudRequest) -> String = { NO_TEMPLATE }) : ChatProvider {
        val routed = CopyOnWriteArrayList<CloudRequest>()
        val templates = CopyOnWriteArrayList<CloudRequest>()
        @Volatile var hold: (String) -> CompletableDeferred<Unit>? = { null }
        @Volatile var routeMs = 0L
        /** The time of each template call, as a real template call takes seconds. */
        @Volatile var templateMs = 0L
        private val plans = AgentScriptProvider(appFilePlan("calc"))
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (request.follow) return
            val stage = request.generationStage
            if (stage == APP_FILE_TEMPLATE) {
                templates += request
                delay(templateMs)
                val reply = template(request)
                emit(CloudEvent.Text(reply))
                emit(CloudEvent.RoundComplete(reply, false))
                return
            }
            if (stage != null) return plans.respond(key, request, session, emit)
            routed += request
            val text = request.decisionContext?.originalUserTurn?.text.orEmpty()
            hold(text)?.await()
            delay(routeMs)
            emit(CloudEvent.RoundComplete(route(text, request), false))
        }
    }

    private companion object {
        const val FOLLOW_MS = 6_000L
        const val SETTLE_MS = OWN_WINDOW_MS + 300
        const val ROUTE_MS = 2_000L
        const val TEMPLATE_MS = 1_500L
        /** No model: [say] sends the name first and waits a fixed time. */
        val OUTSIDE: ShellViewModel? = null
        const val KITE = "Покажи, как ветер поднимает змея"
        const val SHORT_KITE = "Покажи ветер"
        const val KITE_ID = "test.screens.kite_wind"
        const val KITE_HEAD = "scene(\"Ветер и змей\""
        const val KITE_ANSWER = "Вот змей на ветру."
        const val TAKE_KITE = "take(\"$KITE_ID\", lang=\"ru\")"
        const val THING = "Покажи настоящего воздушного змея"
        const val RAIN = "Покажи дождь на стекле"
        const val RAIN_ID = "test.screens.rain_en"
        const val PLANETS = "Покажи планеты по порядку"
        const val PLANETS_ID = "space.sky.planets_order"
        const val SHIP_ANSWER = "Корабль полый внутри."
        const val SHIP_HEAD = "scene(\"$SHIP_TITLE\""
        const val BOAT = "Объясни, почему лодка не тонет"
        const val MILKY = "Что такое Млечный Путь?"
        const val MILKY_ANSWER = "Млечный Путь — это наша большая звёздная семья."
        const val QUESTION = "Сколько живёт черепаха?"
        const val FIRST_ANSWER = "Черепаха живёт очень долго."
        const val SECOND = "А сколько живёт слон?"
        const val SECOND_ANSWER = "Слон живёт около семидесяти лет."
        const val STAR = "Расскажи про звезду альфа Центавра."
        const val STAR_LATER = "Звезда альфа Центавра далеко."
        const val SLOW_FIRST = "Первое предложение ответа звучит сразу."
        const val SLOW_SECOND = "Второе предложение готовится долго."
        val FIVE = listOf("Вода течёт с горы в долину.", "В долине вода собирается в ручей.", "Ручьи сливаются и делают реку.",
            "Река несёт воду к морю.", "В море вода греется на солнце.")
        /** One paragraph of about 1,450 characters: the cap of the steps of a small child (1,500) with the direct answer. */
        val LONG = (1..24).map { "Шаг номер $it: вода течёт вниз по склону и бежит к реке." }
        val LONG_ANSWER = LONG.joinToString(" ")
        /** The ship template with its walk, as a template call gives it. */
        val SHIP: String get() = STEPPED + "\n" + NARRATION_LINES.joinToString("\n")
    }
}
