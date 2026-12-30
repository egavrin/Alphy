package com.alpha.assistant.courses

import android.content.Intent
import android.graphics.BitmapFactory
import androidx.compose.ui.graphics.toArgb
import android.graphics.Rect
import android.os.SystemClock
import android.util.Base64
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.memory.AgentStopReceiver
import com.alpha.assistant.store.LessonMaterial
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.store.ContentStoreClient
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreFixtures.ARCH
import com.alpha.assistant.store.StoreFixtures.ARCH_PICTURE
import com.alpha.assistant.store.StoreFixtures.ARCH_SIDE
import com.alpha.assistant.store.StoreFixtures.ARCH_STEPS
import com.alpha.assistant.store.StoreFixtures.CABLE
import com.alpha.assistant.store.StoreFixtures.CABLE_PICTURE
import com.alpha.assistant.store.StoreFixtures.CABLE_STEPS
import com.alpha.assistant.store.StoreFixtures.DECK
import com.alpha.assistant.tools.agentAppAccepted
import com.alpha.assistant.tools.agentFixtureFinish
import com.alpha.assistant.tools.agentWrite
import com.alpha.assistant.tools.three.ThreeSceneAssetRef
import com.alpha.assistant.ui.PhoneVoiceSetup
import com.alpha.assistant.ui.ScriptedParts
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.SpeechRecord
import com.alpha.assistant.ui.noCommand
import com.alpha.assistant.ui.phoneAudio
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.SileroText
import com.alpha.assistant.voice.SileroVoice
import com.alpha.assistant.voice.SpeechSound
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A lesson of the lesson mode from the Content Store: a fake store on loopback and a scripted chat model (the chat decision, the outline, and the
 * app agent of each slide). Each test writes course-record.json and its pictures to store-course/ in the external files directory of the app.
 * With `storeStayMs`, each slide stays for that time, so record-lesson.sh --course --rehearse can record the walk with no paid call.
 */
class StoreCourseWorkflowTest {
    private val fixture = ShellFixture("store-course")
    private val robot = ShellRobot("store-course")
    private val store = StoreFixtures.FakeStore()
    private val arguments = InstrumentationRegistry.getArguments()
    private val directory = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "store-course/" + (arguments.getString("liveRunId") ?: "last"))
    private val walk = StoreCourseWalk(robot, fixture, directory)
    /** `storeVoice=real` (the rehearsal of the record): the voice of the phone says each sentence, and the sound goes to speech.wav. */
    private val record = if (arguments.getString("storeVoice") == "real") SpeechRecord(directory, SileroVoice.SAMPLE_RATE) else null
    private val calls = CopyOnWriteArrayList<CloudRequest>()
    private val texts get() = calls.filter { !it.chatDecision && it.generationStage == null }
    private fun prompts(start: String) = texts.map { it.turns.single().text }.filter { it.startsWith(start) }
    /** The calls that write the text of a whole lesson, and those that hear it. */
    private val scripts get() = prompts(WRITER)
    private val heard get() = prompts(READER)
    private val chains get() = prompts(CHAIN)
    private val planning get() = texts.filter { request -> listOf(WRITER, READER, CHAIN, WHY_READER, PLAN_READER, SHEET, PEOPLE, PROOF).none { request.turns.single().text.startsWith(it) } }
    private var chained: () -> String = { "Не знаю" }
    /** The first answers to the question for the place of a lesson. The later ones are [FILM_SHEET]. */
    private var sheets = emptyList<String>()
    /** The pictures of drawings that a writer looked at. */
    private val looks get() = agent.filter { LOOK in it.turns.last().text }
    /** What the judge of the pictures gets, and what it says to the first one. */
    private val judged get() = calls.filter { it.generationStage == null && it.turns.single().text.startsWith(JUDGE) }
    private var verdict = "{\"faults\":[]}"
    /** What the proofreader of the whole course says, one answer for each reading. With none left, it finds nothing. */
    private var proofs = emptyList<String>()
    /** The slides that the writer gives for the faults of the proofreader. With none, it gives the whole lesson again. */
    private var repaired: JSONArray? = null
    /** The writer gives a field of its repair two times. */
    private var twice = false
    /** What the reader of a touch says, one answer for each reading. With none left, it finds nothing. */
    private var touches = emptyList<String>()
    /** Changes the source of a picture with a touch, by the number of its paintings so far. */
    private var touchSource: (Int, String) -> String = { _, source -> source }
    private var touchPaintings = 0
    /** The slide whose writer cannot be reached. */
    @Volatile private var failing: Int? = null
    private val outlines get() = planning.filter { SEARCH !in it.turns.single().text }
    private val asked get() = planning.map { it.turns.single().text }.filter { SEARCH in it }
    /** The answers of the model to the two questions for searches. With none, it gives a text of no use. */
    private var searches = emptyList<String>()
    private val agent get() = calls.filter { it.generationStage == CloudGenerationStage.AGENT }
    @Volatile private var outline = outline(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s1"),
        slide("CHOICE", "Угадать, что держит другой мост", "$CABLE#s1"), slide("EXAMPLE", "Снова каменный мост", "$ARCH#s2", "$ARCH#s1"))
    /** The plans that the model gives before [outline]. */
    private var firstOutlines = emptyList<String>()
    /** The slide that waits for its release, so that the learner waits for it. */
    private var held: Int? = null
    private val release = CompletableDeferred<Unit>()
    /** The versions of slide 1 that the agent writes before the right one. */
    private var broken = emptyList<JSONObject>()
    /** The line of words on a drawn slide. */
    private var words = "Машина едет по мосту."
    /** The drawn slides have a narration. */
    private var told = true
    /** The narration of the slides that are made during the play. */
    @Volatile private var say = FIRST
    /** The narration of the slides after the first one, when it is another one. */
    @Volatile private var sayNext: String? = null
    /** The text of the lesson that [prompt] asks for: the first slide of the course has [FIRST], a guess has [GUESS], and each other one has [LAST]. */
    private fun script(prompt: String): String {
        val context = lessonContext(prompt)
        val lesson = context.getInt("lesson")
        val plan = context.getJSONArray("plan")
        return JSONObject().put("scene", SCENE).put("slides", JSONArray(List(plan.length()) { at ->
            val kind = plan.getJSONObject(at).getString("kind")
            val first = lesson == 1 && at == 0
            if (kind == "CHOICE") scripted(GUESS, "Что держит этот мост?").put("options", JSONArray(listOf("before", "after"))).put("right", 2).put("correct", RIGHT).put("wrong", WRONG).put("reply", "Его держат тросы.")
            else scripted(if (first) FIRST else LAST, if (first) words else "Мост $lesson-$at стоит.", if (kind == "EXAMPLE" && plan.getJSONObject(at).isNull("ready")) "Груз растёт" else "")
        })).toString()
    }
    /** The drawn slides have a dark theme around their page. */
    private var dark = false
    private var parts = ScriptedParts(sentenceMs = 100)
    private val sounds = CopyOnWriteArrayList<FakeSound>()
    /** The voice of the cloud. No test reaches ElevenLabs, and a test that wants its sound gives an own server and a key. */
    private var speech = ElevenVoice(Endpoints { "http://127.0.0.1:1" })
    private class FakeSound : SpeechSound {
        @Volatile var stopped = false
        val played = CopyOnWriteArrayList<Short>()
        override fun play(samples: ShortArray) { if (stopped) throw CancellationException(); played += samples.toList() }
        override suspend fun finish() {}
        override fun stop() { stopped = true }
        override fun close() {}
    }

    private val chat = object : ChatProvider {
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            calls += request
            when {
                request.chatDecision -> emit(CloudEvent.RoundComplete("", false, MessageProvenance.CLEAN, courseTopic = TOPIC))
                request.generationStage == null && request.turns.single().text.startsWith(PROOF) -> emit(CloudEvent.RoundComplete(proofs.getOrElse(prompts(PROOF).size - 1) { "{\"parts\":[],\"faults\":[]}" }, false))
                request.generationStage == null && request.turns.single().text.let { it.startsWith(WRITER) && (ONLY_FAULTS in it || "Картинка уже показывает" in it) } && repaired != null -> emit(CloudEvent.RoundComplete(JSONObject().put("slides", repaired).toString().let { if (twice) it.replaceFirst("\"text\":", "\"text\":\"\",\"text\":") else it }, false))
                request.generationStage == null && request.turns.single().text.startsWith(WRITER) -> emit(CloudEvent.RoundComplete(script(request.turns.single().text), false))
                request.generationStage == null && request.turns.single().text.startsWith(READER) -> emit(CloudEvent.RoundComplete(HEARD, false))
                request.generationStage == null && request.turns.single().text.startsWith(PLAN_READER) -> emit(CloudEvent.RoundComplete("{\"faults\":[]}", false))
                request.generationStage == null && request.turns.single().text.startsWith(WHY_READER) -> emit(CloudEvent.RoundComplete("{\"open\":[]}", false))
                request.generationStage == null && request.turns.single().text.startsWith(JUDGE) -> emit(CloudEvent.RoundComplete(if (judged.size == 1) verdict else "{\"faults\":[]}", false))
                request.generationStage == null && request.turns.single().text.startsWith(TOUCH_READER) -> emit(CloudEvent.RoundComplete(touches.getOrElse(prompts(TOUCH_READER).size - 1) { "{\"faults\":[]}" }, false))
                request.generationStage == null && request.turns.single().text.startsWith(PEOPLE) -> emit(CloudEvent.RoundComplete("{\"people\":[]}", false))
                request.generationStage == null && request.turns.single().text.startsWith(SHEET) -> emit(CloudEvent.RoundComplete(sheets.getOrElse(prompts(SHEET).size - 1) { FILM_SHEET }, false))
                request.generationStage == null && request.turns.single().text.startsWith(CHAIN) -> emit(CloudEvent.RoundComplete(chained(), false))
                request.generationStage == null -> emit(CloudEvent.RoundComplete(
                    if (SEARCH in request.turns.single().text) searches.getOrElse(asked.size - 1) { "Не знаю" } else firstOutlines.getOrElse(outlines.size - 1) { outline }, false))
                else -> {
                    val number = checkNotNull(request.slideNumber)
                    val step = agent.count { it.slideNumber == number } - 1
                    if (number == failing) throw CloudFailure("offline", "Нет связи")
                    if (number == held) release.await()
                    if (number == 1) assertTrue("a slide that is not ready says nothing", parts.spoken.isEmpty())
                    val sources = if ("Available IDs: s1" in request.systemInstructions) listOf("s1") else emptyList()
                    val prompt = request.turns.first().text
                    val touch = Regex("touch\\\\*\":").containsMatchIn(prompt)
                    val made = drawing(touch, Regex("words\\\\*\":\\\\*\"([^\"\\\\]+)").find(prompt)?.groupValues?.get(1) ?: words).apply {
                            if (touch) put("source", touchSource(touchPaintings, getString("source")))
                            if (dark) put("ui", JSONObject().put("type", "theme").put("preset", "soft").put("dark", true).put("children", JSONArray().put(getJSONObject("ui"))))
                            if (told && NARRATION_FIELD in request.systemInstructions) telling(if (number == 1) say else sayNext ?: say) }
                    val wrong = broken.getOrNull(step).takeIf { number == 1 }
                    emit(CloudEvent.Text(if (wrong != null) agentWrite(wrong.toString()) else if (!request.agentAppAccepted && LOOK !in request.turns.last().text) agentWrite(made.toString()).also { if (touch) touchPaintings++ }
                        else JSONObject(agentFixtureFinish).apply { if (LOOK in request.turns.last().text) remove("checks"); if (sources.isNotEmpty()) put("sources", JSONArray(sources)) }.toString()))
                }
            }
        }
    }

    @After fun remove() {
        VoiceSettings(fixture.context, fixture.voiceStore).listener = Listener.ADULT
        try { record?.close(); walk.remove() } finally { store.close() }
    }

    private fun shell(address: String? = store.base, listener: Listener = Listener.CHILD_4_6, test: (ActivityScenario<CloudTestActivity>) -> Unit) {
        VoiceSettings(fixture.context, fixture.voiceStore).apply { storeAddress = address.orEmpty(); this.listener = listener }
        fixture.install(chat = walk.watched(chat), phoneVoice = record?.let { recordedNarration(fixture, parts, it) }
            ?: PhoneVoiceSetup({ phoneAudio() }, { parts }, noCommand(), slideSound = { FakeSound().also { sounds += it } }, slideSpeech = speech))
        fixture.launch().use { 
            try { test(it) } catch (failure: Throwable) {
                // The page of a failed slide has a fixed text, so the last answers of the host to the agent go with the failure.
                throw AssertionError("Agent steps: " + agent.filter { it.turns.size > 1 }.takeLast(3).map { it.turns.last().text.take(600) } +
                    ". Screen: ${robot.texts()}", failure)
            } finally { walk.write() }
        }
    }

    private fun play(lessons: Int = 1) = walk.play(checkNotNull(fixture.model), REQUEST, arguments.getString("storeStayMs")?.toLong() ?: 600, lessons)
    private fun course() = checkNotNull(fixture.model).courseStore.courses().single()

    @Test fun aTypedRequestMakesDrawnSlidesFromTheStore() = shell {
        // The cable subject fits only by one of its steps, in the form of the store.
        store.find = { query ->
            val step = JSONObject().put("kind", "step").put("id", "$CABLE#s2").put("subject", CABLE).put("score", 0.7).put("title", "Вантовый мост").put("line", CABLE_STEPS[1])
            JSONObject(StoreFixtures.found(query)).apply { put("results", JSONArray().put(getJSONArray("results").getJSONObject(0)).put(step)) }.toString()
        }
        play()
        // The search has the whole theme and each part of it, in the language of the listener. Its age is one band above the listener of 5,
        // because the later stages of a course go up. It reads the found subjects one time.
        assertEquals(listOf(TOPIC, "Каменный", "вантовый мост"), store.finds.map { it.getString("query") })
        assertTrue(store.finds.all { it.getInt("age") == 8 && it.getString("lang") == "ru" && it.getJSONArray("kinds").toString() == """["subject","step"]""" })
        assertEquals(listOf(ARCH, CABLE), store.reads.first())
        assertEquals("a lesson of the lesson mode asks for no ready lesson or view", 0, store.questions.size + store.idRequests.size + store.fileReads.size)
        assertEquals(TOPIC, store.courseRequests.single().getString("q"))
        assertTrue(calls.filter { !it.chatDecision }.none { it.search })
        assertEquals("a useless answer to a question does not stop the course", 2, asked.size)
        // The outline call has the steps with their ids and the rules for the listener.
        val plan = outlines.first().turns.single().text
        for (text in ARCH_STEPS + CABLE_STEPS + listOf("$ARCH#s1", "$CABLE#s2", "Арочный мост", "4 to 6 years")) assertTrue(text, text in plan)
        // Each slide, also a prepared one, has the texts and the cards of its own steps only.
        val steps = listOf(listOf("$ARCH#s1"), listOf("$CABLE#s1"), listOf("$ARCH#s2", "$ARCH#s1"))
        assertEquals("one time for the text of the lesson, and one time for its slides", steps + steps, store.reads.drop(1))
        // One writer gets the facts of the whole lesson, before anything is drawn. The painter gets the text and no facts.
        val script = scripts.first()
        for (text in listOf(ARCH_STEPS[0], "Карточка c1.", CABLE_STEPS[0], "4 to 6 years", "60 to 450 characters", "at most one new word", "never the answer", "Talk as to a friend", "The language is Russian")) assertTrue(text, text in script)
        assertTrue(calls.indexOfFirst { it.generationStage == CloudGenerationStage.AGENT } > calls.indexOfLast { it.generationStage == null && !it.chatDecision && it !in judged && !it.turns.single().text.startsWith(TOUCH_READER) })
        // The writer and its reader have one rule for the opening and one for the flow of the talk.
        for (rule in listOf(com.alpha.assistant.store.LessonTelling.OPENING, com.alpha.assistant.store.LessonTelling.FLOW)) assertTrue(rule, rule in script && rule in heard.first())
        val first = agent.first()
        assertTrue(ARCH_STEPS[0] !in first.turns.first().text && FIRST in first.turns.first().text && SCENE in first.turns.first().text)
        for (rule in listOf("x 80..720, y 80..450", "No arrows", "Film(input,SHEET)")) assertTrue(rule, rule in first.systemInstructions)
        assertTrue("each painter gets the same place", agent.filter { it.turns.size == 1 }.all { LessonSheet.plain(FILM_SHEET) in LessonSheet.plain(it.turns.first().text) })
        assertEquals("a question needs no painter", setOf(1, 3), agent.map { it.slideNumber }.toSet())
        assertTrue("the next picture goes on from the one before", "beginAtTheBridge" in agent.first { it.slideNumber == 3 }.turns.first().text && "beginAtTheBridge" !in first.turns.first().text)
        val course = course()
        assertTrue(course.progress.isComplete)
        val saved = course.outline.lessons.single().slides
        assertEquals(listOf("$ARCH#s2", "$ARCH#s1"), saved.last().sources)
        assertEquals(CourseSourceReference("Арочный мост", "https://example.org/c1"), content(saved.first()).sources.single())
        assertEquals(CourseSourceReference("Вантовый мост", "https://example.org/c3"), content(saved[1]).sources.single())
        // The picture is generated content of the slide: a canvas with commands, not a view of the store.
        val spec = parseCourseSpec(content(saved.first()), CourseSlideKind.EXPLANATION)
        assertTrue(spec.surfaces.isNotEmpty() && "canvas" in spec.json && StoreFixtures.ARCH_PICTURE !in spec.json)
        assertEquals(listOf(true, false, true), (0 until walk.slides.length()).map { walk.slides.getJSONObject(it).getBoolean("drawn") })
        assertEquals("after", walk.slides.getJSONObject(1).getString("pressed"))
        assertEquals("the way back has one place", 1, walk.places.drop(1).toSet().size)
        assertEquals("the picture has one place", 1, walk.drawings.toSet().size)
        assertEquals(LOAD_LABEL, walk.slides.getJSONObject(2).getString("pressed"))
        assertEquals("the whole narration of each slide and the reply to the answer", sentences(FIRST) + sentences(GUESS) + sentences(RIGHT) + sentences(LAST) + sentences(AFTER), parts.spoken.toList())
    }

    /**
     * Three subjects that stand on each other: the deck needs the cable bridge, which needs the arch. Only the deck is found. The cable bridge comes
     * as its need, and the arch from the course of the theme. The plan gets them with the base first, and the walk goes through all three stages.
     */
    @Test fun theStagesOfACourseGoFromTheBaseUp() {
        stages()
        outline = lessons(listOf(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s1"), slide("EXAMPLE", "Камни давят друг на друга", "$ARCH#s2")),
            listOf(slide("EXPLANATION", "Рядом с каменным мостом стоит другой", "$ARCH#s3", "$CABLE#s1"), slide("EXAMPLE", "Тросы тянут мост", "$CABLE#s2")),
            listOf(slide("EXPLANATION", "По мосту на тросах едет машина", "$CABLE#s2", "$DECK#s1"), slide("CHOICE", "Что держит настил?", "$DECK#s1"), slide("EXAMPLE", "Настил гнётся", "$DECK#s2")))
        shell {
            play(lessons = 3)
            assertEquals(listOf(listOf(DECK), listOf(CABLE, "eng.bridges.absent", ARCH)), store.reads.take(2))
            val prompt = outlines.first().turns.single().text
            val material = JSONObject(prompt.substringAfter("Course context:\n")).getJSONArray("material").let { list -> List(list.length(), list::getJSONObject) }
            assertEquals(listOf(ARCH to "[]", CABLE to """["$ARCH"]""", DECK to """["$CABLE"]"""), material.map { it.getString("id") to it.getJSONArray("needs").toString() })
            assertEquals(listOf(5, 5, 7), material.map { it.getInt("age") })
            val course = course()
            assertTrue(course.progress.isComplete)
            val plan = course.outline.lessons.map { lesson -> lesson.slides.map { slide -> slide.sources.map { it.substringBefore('#') } } }
            assertEquals(listOf(listOf(listOf(ARCH), listOf(ARCH)), listOf(listOf(ARCH, CABLE), listOf(CABLE)), listOf(listOf(CABLE, DECK), listOf(DECK), listOf(DECK))), plan)
            assertTrue("stage 2 starts from the thing of stage 1", ARCH in plan[1].first())
            assertEquals(listOf(1, 1, 2, 2, 3, 3, 3), List(walk.slides.length()) { walk.slides.getJSONObject(it).getInt("lesson") })
            // The first slide of a stage has the steps of the stage before, so its picture can go on with the same thing.
            fun script(lesson: Int) = scripts.first { lessonContext(it).getInt("lesson") == lesson }
            assertTrue(ARCH_STEPS[2] in script(2) && CABLE_STEPS[0] in script(2))
            // The writer of a lesson reads what the learner heard in the lessons before, the place and the people of them, and the wrong ideas of its subjects.
            val before = (1..3).map { lessonContext(script(it)).getJSONObject("before") }
            assertEquals(listOf(listOf(), listOf(FIRST, LAST), listOf(FIRST, LAST, LAST, LAST)), before.map { it.getJSONArray("told").let { list -> List(list.length()) { list.getString(it).removeSuffix(" $AFTER") } } })
            assertEquals("a lesson knows the guesses that come after it", listOf(1, 1, 0), (1..3).map { lessonContext(script(it)).getJSONArray("later").length() })
            assertTrue("what a touch did is told too", AFTER in before[1].toString())
            assertEquals(listOf("", SCENE, SCENE), before.map { it.getString("scene") })
            assertTrue(GLUE in script(2) && GLUE in prompt && GLUE !in script(3))
        }
    }

    /**
     * The words of the request find only the arch. The searches of the model find the cable bridge, and after the first read the deck. One search
     * fails, and the others go on. The subject beside the deck comes last.
     */
    @Test fun theModelNamesTheSearchesOfACourse() {
        searches = listOf(queries("висячие мосты", "опоры моста", "  ", "ОПОРЫ МОСТА"), queries("балка гнётся", "опоры моста"))
        store.find = { query -> when (query) {
            "висячие мосты" -> found(CABLE)
            "балка гнётся" -> found(DECK)
            "опоры моста" -> null
            else -> found(ARCH)
        } }
        store.contents = { ids -> StoreFixtures.contents(ids, related = mapOf(DECK to listOf("eng.bridges.beside"))) }
        outline = lessons(listOf(slide("EXPLANATION", "Каменный мост", "$ARCH#s1")), listOf(slide("EXPLANATION", "Настил", "$ARCH#s1", "$DECK#s1")))
        shell {
            robot.edit(robot.text(R.string.composer_label), REQUEST)
            robot.click(robot.text(R.string.composer_send))
            robot.waitFor(robot.text(R.string.course_prepare))
            assertEquals(listOf("висячие мосты", "опоры моста", TOPIC, "Каменный", "вантовый мост", "балка гнётся"), store.finds.map { it.getString("query") })
            assertEquals(listOf(listOf(CABLE, ARCH), listOf(DECK), listOf("eng.bridges.beside")), store.reads.toList())
            assertEquals("a third question with no answer ends the search", 3, asked.size)
            assertTrue(REQUEST in asked[0] && "4 to 6 years" in asked[0])
            for (text in listOf("Вантовый мост", CABLE, "висячие мосты")) assertTrue(text, text in asked[1] && text !in asked[0])
            assertTrue(DECK_STEP in outlines.first().turns.single().text)
            val calls = checkNotNull(fixture.model).courseMaterial.calls
            assertTrue(listOf("висячие мосты", "балка гнётся").all { "find: $it" in calls })
        }
    }

    /** Nine searches are the limit of the first round, and four of each of the two later ones. Each search of the first round gives its best subject, and the theme itself is always searched. */
    @Test fun theSearchesHaveALimit() = runBlocking {
        val first = List(20) { "первый $it" }
        val second = List(20) { "второй $it" }
        store.find = { query -> found("eng.first.${query.substringAfter(' ')}", "eng.next.${query.substringAfter(' ')}") }
        store.contents = { StoreFixtures.contents(listOf(ARCH)) }
        val prompts = mutableListOf<String>()
        val material = CourseMaterial({ client() }, { 5 })
        assertNotNull(material.search(SETUP, null) { prompts += it; queries(*(if (prompts.size == 1) first else second).toTypedArray()) })
        assertEquals(first.take(8) + TOPIC + second.take(8), store.finds.map { it.getString("query") })
        assertEquals(List(8) { "eng.first.$it" }, store.reads.first().take(8))
        assertTrue(store.reads.flatten().size <= 12)
        assertEquals(3, prompts.size)
        // The model fails: the words of the request still search.
        store.finds.clear()
        assertNotNull(material.search(SETUP, null) { error("no answer") })
        assertEquals(listOf(TOPIC, "Каменный", "вантовый мост"), store.finds.map { it.getString("query") })
    }

    /** The writer of a slide gets the way of the store to tell its subject at this age, and it knows which subject is for an older child. */
    @Test fun theWriterGetsTheTellingOfItsSubject() = runBlocking {
        store.contents = { ids -> JSONObject(StoreFixtures.contents(ids, ages = mapOf(ARCH to 8))).apply {
            getJSONArray("subjects").getJSONObject(0).put("summary", JSONArray("""[[{"text":"Арка держит мост.","cards":[]}],[{"text":"Она из камней.","cards":[]}]]"""))
                .put("telling", JSONObject().put("band", "4-6").put("idea", "Камни держатся вместе.").put("hook", "Почему мост не падает?").put("game", "Сложите арку из кубиков.")
                .put("questions", JSONArray(listOf("Что держит мост?"))))
        }.toString() }
        val slide = CourseSlidePlan("one", CourseSlideKind.EXPLANATION, "Мост стоит", listOf("$ARCH#s1", "$ARCH#s2"))
        val texts = checkNotNull(CourseMaterial({ client() }, { 5 }).sources(SETUP, slide)).joinToString("\n") { it.summary }
        for (text in listOf(CourseMaterial.TELLING_LABEL, "Summary: Арка держит мост. Она из камней.", "Hook: Почему мост не падает?", "Камни держатся вместе.", "Сложите арку из кубиков.", "Что держит мост?", "a child of 8")) assertEquals(text, 2, texts.split(text).size)
        // An older learner gets no note about the age of the subject.
        assertFalse("a child of 8" in checkNotNull(CourseMaterial({ client() }, { 9 }).sources(SETUP, slide)).joinToString { it.summary })
    }

    /** The request to change a course has the old plan and its material, and a course of four long lessons still fits. */
    @Test fun aLongCourseOfStagesCanBeChanged() = runBlocking {
        stages()
        // The material of a live course has about 25 KB.
        store.contents = { ids -> JSONObject(StoreFixtures.contents(ids)).apply {
            val subjects = getJSONArray("subjects")
            for (at in 0 until subjects.length()) if (subjects.getJSONObject(at).getString("id") == ARCH) subjects.getJSONObject(at).put("line", "Мост стоит. ".repeat(1_100))
        }.toString() }
        CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db").use { courses ->
            val goal = "Каменный мост держит тяжёлую машину над водой. ".repeat(10).trim()
            fun plan(ids: Boolean) = JSONObject().put("lessons", JSONArray(List(4) { lesson -> JSONObject().put("id", if (ids) lesson + 1 else JSONObject.NULL).put("title", "Урок")
                .put("slides", JSONArray(List(8) { slide("EXPLANATION", goal, "$ARCH#s1").put("id", if (ids) lesson * 8 + it + 1 else JSONObject.NULL) })) })).toString()
            outline = plan(ids = false)
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            outline = plan(ids = true)
            assertEquals(course.outline, service.proposeRefinement(course.id, course.revision, "Покажи машину крупнее").outline)
        }
    }

    @Test fun aPlanAgainstTheOrderOfTheStagesIsRefused() {
        stages()
        fun plan(vararg lessons: List<List<String>>): CourseOutlineError? {
            outline = lessons(*lessons.map { lesson -> lesson.map { slide("EXPLANATION", "Мост", *it.toTypedArray()) } }.toTypedArray())
            return (runCatching { runBlocking { service().propose(SETUP) } }.exceptionOrNull() as CourseOutlineException?)?.reason
        }
        val arch = listOf("$ARCH#s1"); val cable = listOf("$CABLE#s1"); val deck = listOf("$DECK#s1")
        assertNull(plan(listOf(arch), listOf(arch + cable), listOf(cable + deck)))
        assertNull("one stage can teach a subject and its base", plan(listOf(arch, cable, deck)))
        assertNull("a base that no stage teaches does not stop the plan", plan(listOf(cable), listOf(cable + deck)))
        assertEquals("the base comes later", CourseOutlineError.INVALID_OUTPUT, plan(listOf(cable), listOf(cable + arch)))
        assertEquals("the base of the base comes later", CourseOutlineError.INVALID_OUTPUT, plan(listOf(deck), listOf(deck + arch)))
        assertEquals("a stage starts with nothing of the stage before", CourseOutlineError.INVALID_OUTPUT, plan(listOf(arch), listOf(cable, arch)))
    }

    /**
     * The material stands in the order of the searches, and each subject comes after those that it needs. Neither the age of a subject nor the course
     * of the store moves it, because the plan follows what happens in the answer.
     */
    @Test fun theMaterialKeepsTheOrderOfTheSearches() = runBlocking {
        store.find = { found(DECK, ARCH) }
        store.course = StoreFixtures.course(listOf(ARCH), listOf(CABLE), listOf(DECK))
        store.contents = { StoreFixtures.contents(it, needs = mapOf(DECK to listOf(CABLE)), ages = mapOf(DECK to 8)) }
        val material = checkNotNull(CourseMaterial({ client() }, { 5 }).search(SETUP, null) { "Не знаю" })
        assertEquals(listOf(CABLE, DECK, ARCH), material.subjects.map { it.id })
    }

    /** A thin plan and a refused plan go back to the model one time with the reason. A second answer that is no better does not stop the course. */
    @Test fun aThinPlanGoesBackToTheModelTwice() = runBlocking {
        val full = lessons(List(5) { slide(if (it == 2) "CHOICE" else "EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        val thin = lessons(listOf(slide("EXPLANATION", "Мост", "$ARCH#s1")), listOf(slide("EXPLANATION", "Тросы", "$ARCH#s1", "$CABLE#s1")))
        val refused = outline(slide("EXPLANATION", "Мост", "$ARCH#s404"))
        val prompts = mutableListOf<String>()
        fun plan(vararg answers: String, previous: CourseOutline? = null): Result<CourseOutline> = runBlocking {
            prompts.clear()
            runCatching { service { prompts += it; answers.getOrElse(prompts.size - 1) { answers.last() } }.propose(SETUP, previous = previous, change = if (previous == null) "" else "Короче").outline }
        }
        assertEquals(5, plan(thin, full).getOrThrow().steps().size)
        val reason = prompts[1].removePrefix(prompts[0])
        for (text in listOf("1, 1 slides", "at least 5", "$ARCH#s2", "$CABLE#s2", "Тросы")) assertTrue("$text in $reason", text in reason)
        // An explanation with no honest wrong idea has no guess, and that is a full plan.
        val told = lessons(List(5) { slide("EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        assertEquals(5, plan(told).getOrThrow().steps().size)
        assertEquals(1, prompts.size)
        // The player keeps the picture of the slide before a question, so a question does not open a lesson. A summary becomes a slide that can have a drawing.
        val bare = lessons(List(5) { slide(listOf("CHOICE", "EXPLANATION", "EXAMPLE", "EXAMPLE", "SUMMARY")[it], "Мост $it", "$ARCH#s${it % 3 + 1}") })
        assertEquals(CourseSlideKind.EXPLANATION, plan(bare, bare).getOrThrow().steps().last().slide.kind)
        prompts[1].removePrefix(prompts[0]).let { assertTrue(it, "Lesson 1 begins with a CHOICE" in it) }
        assertEquals("the second answer is as thin", 2, plan(thin, thin).getOrThrow().steps().size)
        assertEquals("the second answer is refused", 2, plan(thin, refused).getOrThrow().steps().size)
        assertEquals(5, plan(refused, full).getOrThrow().steps().size)
        assertTrue("not read" in prompts[1])
        // A plan out of order comes back with all its reasons at once.
        assertEquals(5, plan(lessons(listOf(slide("EXPLANATION", "Мост", "$ARCH#s1")), listOf(slide("EXPLANATION", "Тросы", "$CABLE#s1"))), full).getOrThrow().steps().size)
        for (text in listOf("starts with nothing of the stage before", "at least 5")) assertTrue(text, text in prompts[1])
        assertEquals(CourseOutlineError.INVALID_OUTPUT, (plan(refused, refused).exceptionOrNull() as CourseOutlineException).reason)
        assertEquals("a full plan is not asked again", 1, plan(full).getOrThrow().lessons.size)
        val short = plan(full).getOrThrow()
        assertEquals("a person can ask for a short course", 1, plan(outline(slide("EXPLANATION", "Мост", "$ARCH#s1")), previous = short).getOrThrow().steps().size)
        assertEquals(1, prompts.size)
    }

    /** The card of the course has one line for each lesson. It is saved with the plan, goes to the writer of a change, and a line that is too long stays out. */
    @Test fun aLessonHasOneLineForItsCard() = runBlocking {
        fun with(vararg lines: String?) = JSONObject(lessons(*Array(lines.size) { listOf(slide("EXPLANATION", "Мост $it", "$ARCH#s1")) })).also { root ->
            lines.forEachIndexed { at, line -> line?.let { root.getJSONArray("lessons").getJSONObject(at).put("summary", it) } }
        }.toString()
        val prompts = mutableListOf<String>()
        CourseStore(fixture.context, "course-line.db").use { courses ->
            try {
                val service = service(courses) { prompts += it; with(LINE, "Мост. ".repeat(40), null) }
                val course = service.create(service.propose(SETUP))
                assertEquals(listOf(LINE, "", ""), courses.course(course.id)!!.outline.lessons.map { it.summary })
                assertTrue("\"summary\"" in prompts.first())
                prompts.clear()
                service.propose(SETUP, previous = course.outline, change = "Добавь тросы")
                assertTrue(LINE in prompts.first())
            } finally { fixture.context.deleteDatabase("course-line.db") }
        }
    }

    /** One picture of the store comes one time unchanged and one time changed in a whole course. The next slide with it gets an own drawing. */
    @Test fun aStorePictureDoesNotComeBack() = runBlocking {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "timer.svg", CABLE_PICTURE to "steps.svg")) }
        fun one(route: String, vararg views: String) = slide("EXPLANATION", "Мост $route", "$ARCH#s1").visual(route, *views)
        outline = lessons(listOf(one("store", ARCH_PICTURE), one("adapted", ARCH_PICTURE), one("store", ARCH_PICTURE)),
            listOf(one("adapted", ARCH_PICTURE), one("adapted", CABLE_PICTURE, ARCH_PICTURE), one("adapted", CABLE_PICTURE)))
        assertEquals(listOf("STORE", "ADAPTED", "DRAWN", "DRAWN", "DRAWN", "ADAPTED"), service().propose(SETUP).outline.steps().map { it.slide.visual!!.route.name })
    }

    /** The model puts a dark theme around its slide. The page stays the page of the player, so that all slides of a course have one look. */
    @Test fun aSlideWithADarkThemeKeepsThePageOfThePlayer() {
        dark = true
        shell {
            begin()
            shown()
            // The player opens with a cross-fade.
            android.os.SystemClock.sleep(1_000)
            val title = Rect().also { robot.waitFor("Машина едет по мосту.").getBoundsInScreen(it) }
            val screen = checkNotNull(robot.instrumentation.uiAutomation.takeScreenshot())
            // The words of a phone stand on the page of the player, which is dark in both themes.
            val page = screen.getPixel(title.left - 8, title.centerY())
            assertEquals(Integer.toHexString(AlphaStyle.dark.canvas.toArgb()), Integer.toHexString(page))
        }
    }

    /**
     * A course of the store is made whole before it plays. The person agrees once, sees how far it is, and can leave the chat. No text of the finished
     * course says that something is made, the player calls no model, and the picture and the buttons keep their place from slide to slide.
     */
    @Test fun aCourseIsMadeWholeBeforeItPlays() {
        held = 3
        verdict = "{\"seen\":[],\"end\":\"Машина стоит на мосту.\",\"faults\":[\"«Мост висит в воздухе»\"]}"
        shell {
            ask()
            robot.waitFor(robot.text(R.string.course_preparing, 1, 1, 2, 3))
            directory.mkdirs(); robot.saveScreen(File(directory, "preparing-card.png"))
            assertNull("nothing plays before it is ready", robot.find(robot.text(R.string.course_begin)))
            assertTrue("notice", robot.shell("dumpsys notification --noredact").contains(robot.text(R.string.course_preparing_notice)))
            // The list of the work of Alphy has the course too.
            robot.click(robot.text(R.string.res_workspace))
            robot.waitFor(robot.text(R.string.goalwork_list))
            robot.waitFor(robot.text(R.string.course_preparing, 1, 1, 2, 3))
            // The work goes on behind another app.
            it.moveToState(Lifecycle.State.CREATED)
            release.complete(Unit)
            robot.waitUntil(120_000) { state()?.state == CoursePrepared.State.READY }
            it.moveToState(Lifecycle.State.RESUMED)
            assertEquals(3, state()!!.ready)
            assertEquals("another reader sees each drawing, and its painter only the faults", listOf(2, 1), listOf(judged.size, looks.size))
            judged.first().turns.single().text.let { text -> for (part in listOf("Рисунок: Машина едет по мосту.", FIRST)) assertTrue(text, part in text) }
            assertTrue("«Мост висит в воздухе»" in looks.single().turns.last().text)
            // The end that the reader saw is where the next picture starts, for its painter and for its reader.
            val start = "\"startsFrom\":\"Машина стоит на мосту.\""
            assertTrue("startsFrom", "\"startsFrom\":" !in agent.first().turns.first().text && start in agent.last { it.turns.size == 1 }.turns.first().text && start in judged.last().turns.single().text)
            assertEquals("the second picture is seen beside the one before", listOf(1, 2), judged.map { it.turns.single().images.size })
            // The picture has the ground, the bridge, and the car of the drawing, and not an empty page.
            val seen = Base64.decode(judged.first().turns.single().images.single().substringAfter("base64,"), Base64.DEFAULT)
            File(directory, "writer-look.jpg").writeBytes(seen)
            val drawing = BitmapFactory.decodeByteArray(seen, 0, seen.size)
            assertEquals("the picture at its start, and under it the same one later", drawing.width * 3 * 2, drawing.height * 4)
            assertTrue("the painter and its look know what must be seen", judged.all { "\"mustShow\":[\"мост\"]" in it.turns.single().text } && "\"mustShow\":[\"мост\"]" in agent.first().turns.first().text)
            assertTrue("some seconds later" in judged.first().turns.single().text && "after the touch" in judged.last().turns.single().text)
            val rows = List(2) { half -> List(40) { drawing.getPixel(drawing.width / 2, drawing.height / 2 * half + it * drawing.height / 80) } }
            assertTrue("both pictures are drawn", rows.all { it.toSet().size > 2 })
            val colors = buildSet { for (x in 0 until drawing.width step 8) for (y in 0 until drawing.height step 8) add(drawing.getPixel(x, y) and 0xF0F0F0) }
            assertTrue("${colors.size} colors", colors.size > 5)
            assertTrue(chains.size == 1 && heard.isNotEmpty())
            val before = calls.size
            // The card of the list opens the course too.
            open()
            shown()
            next(); walk.pressable("after"); next()
            shown()
            assertEquals("the player makes nothing", before, calls.size)
        }
    }

    @Test fun aStoppedPreparationGoesOnFromWhatItHas() {
        held = 3
        shell {
            ask()
            robot.waitFor(robot.text(R.string.course_preparing, 1, 1, 2, 3))
            robot.click(robot.text(R.string.agent_stop))
            robot.waitFor(robot.text(R.string.course_prepare_stopped, 2, 3))
            val first = agent.count { it.slideNumber == 1 }
            val written = scripts.size
            release.complete(Unit)
            robot.click(robot.text(R.string.course_prepare_again))
            robot.waitUntil(120_000) { state()?.state == CoursePrepared.State.READY }
            assertEquals("a made slide is not made again", first, agent.count { it.slideNumber == 1 })
            assertEquals("the lesson keeps its text", written, scripts.size)
            open()
            shown()
        }
    }

    /** «Остановить» of the notice sends this message. */
    @Test fun theNoticeStopsAPreparation() {
        held = 3
        shell {
            ask()
            robot.waitFor(robot.text(R.string.course_preparing, 1, 1, 2, 3))
            fixture.context.sendBroadcast(Intent(fixture.context, AgentStopReceiver::class.java).putExtra(AgentStopReceiver.COURSE, course().id)
                .putExtra(AgentStopReceiver.DATABASE, checkNotNull(fixture.model).courseStore.databaseName))
            robot.waitFor(robot.text(R.string.course_prepare_stopped, 2, 3))
            release.complete(Unit)
        }
    }

    /** The writer of the second lesson cannot be reached. The first lesson plays, its end is quiet, and the learner can ask for the rest. */
    @Test fun aLessonThatIsReadyPlaysWhenTheNextOneFails() {
        outline = lessons(listOf(slide("EXPLANATION", "Каменный мост", "$ARCH#s1")), listOf(slide("EXPLANATION", "Другой мост", "$ARCH#s2", "$CABLE#s1")))
        failing = 2
        shell {
            ask()
            robot.waitUntil(60_000) { state()?.state == CoursePrepared.State.FAILED }
            robot.waitFor(robot.text(R.string.course_prepare_failed, 1, 2))
            open()
            shown()
            next()
            val again = robot.waitFor(robot.text(R.string.course_prepare_again))
            for (id in listOf(R.string.course_generation_waiting, R.string.course_slide_missing, R.string.course_slide_generation_failed)) assertNull(robot.find(robot.text(id)))
            failing = null
            assertTrue(again.isEnabled)
            robot.click(robot.text(R.string.course_prepare_again))
            shown()
            assertEquals(1, course().progress.completedSlides)
        }
    }

    private val kinds = listOf(CourseSlideKind.EXPLANATION, CourseSlideKind.CHOICE, CourseSlideKind.EXAMPLE, CourseSlideKind.EXPLANATION)
    /** A lesson with no fault that a program can count. Each text of a slide has 230 characters or more. */
    private fun good(change: (JSONArray) -> Unit = {}) = JSONObject().put("scene", SCENE).put("slides", JSONArray()
        .put(scripted(FIRST + FULL, "Машина едет по мосту.")).put(scripted(GUESS + FULL, "Что держит мост?").put("options", JSONArray(listOf("Камни", "Тросы"))).put("right", 2).put("correct", RIGHT).put("wrong", WRONG).put("reply", "Его держат тросы."))
        .put(scripted(BETTER + FULL, "Грузовик на мосту.", "Груз растёт.")).put(scripted(LAST + FULL, "Снова тот же мост.")).also(change)).toString()
    private fun heard(answer: String = "Мост держится только за берега, и никто его не подпирает.", weakest: String = "", vararg faults: Triple<Int, String, String>) = JSONObject().put("question", "Что держит мост?")
        .put("answer", answer).put("weakest", weakest).put("faults", JSONArray(faults.map { JSONObject().put("slide", it.first).put("quote", it.second).put("fault", it.third) })).toString()

    /** [answers] are those of the writer and of the reader in turn. Gives the lesson, the notes, and the prompts. */
    private fun write(vararg answers: String): Triple<LessonScript, JSONArray, List<String>> = runBlocking {
        val prompts = mutableListOf<String>()
        val task = LessonTask(JSONObject().put("facts", ARCH_STEPS[0]).put("plan", JSONArray(kinds.map { JSONObject().put("goal", "Цель $it") })), kinds, kinds.map { it.allowsScene }, setOf(LessonWriter.letters("Мост из прошлого урока")), "ru")
        val (script, notes) = LessonWriter({ 4..6 }) { prompt, _, _ -> prompts += prompt; answers.getOrElse(prompts.size - 1) { answers[answers.size - 2 + (it - answers.size) % 2] } }.write(task, "key", CloudSession())
        Triple(script, notes, prompts)
    }
    private fun JSONObject.list(name: String) = getJSONArray(name).let { list -> List(list.length()) { list.getString(it) } }

    /** The first version comes back also with no fault, because its weakest line can be told better. A second version with no fault stays. */
    @Test fun aLessonIsToldAgainWithTheNotesOfItsReader() {
        val (script, notes, prompts) = write(good(), heard(weakest = "«Внизу бежит вода»: слышно, как она шумит"), good { it.getJSONObject(3).put("words", "И снова наш мост.") }, heard())
        assertEquals(4, prompts.size)
        assertTrue(prompts[2], "слышно, как она шумит" in prompts[2] && FIRST in prompts[2] && prompts[2].startsWith(prompts[0]))
        assertTrue("the reader hears whether a cause of the plan was lost", "Цель CHOICE" in prompts[1])
        assertEquals("И снова наш мост.", script.slides.last().words)
        assertEquals(listOf(0, 0), List(notes.length()) { notes.getJSONObject(it).list("faults").size })
        assertEquals("nothing to tell better", 2, write(good(), heard()).third.size)
    }

    /** After two whole tellings, only the slides with a fault are written again, and the host keeps each other one as it stands. */
    @Test fun aLateRepairChangesOnlyTheSlidesWithAFault() {
        val open = heard(faults = arrayOf(Triple(4, LAST, "why: nothing says why")))
        val patch = JSONObject().put("slides", JSONArray().put(scripted("Мост стоит, потому что камни прижаты друг к другу. $FULL", "Снова тот же мост.").put("slide", 4)).put(scripted("Лишняя правка. $FULL", "Другая строка.").put("slide", 1))).toString()
        val (script, notes, prompts) = write(good(), open, good(), open, patch, heard())
        assertEquals(3, notes.length())
        assertTrue(prompts[4], "Return only" in prompts[4])
        assertTrue(script.slides[3].narration.text.startsWith("Мост стоит, потому что камни"))
        assertTrue("a slide with no fault stays", script.slides[0].narration.text.startsWith(FIRST))
    }

    /** Each fault that a program finds goes back to the writer. */
    @Test fun theHostCountsTheFaultsOfALesson() {
        val bad = good { slides ->
            slides.getJSONObject(0).put("words", "Мост из прошлого урока!").put("text", "Привет! Мост стоит.")
            slides.getJSONObject(1).put("reply", "Его держат тросы, а не камни, и никто его снизу не подпирает.")
            slides.getJSONObject(2).put("touch", "").put("after", "Лишнее.").put("words", "Снова тот же мост.").put("text", BETTER)
            slides.getJSONObject(3).put("text", LAST)
        }
        val (_, notes, prompts) = write(bad, heard(), good(), heard())
        val faults = notes.getJSONObject(0).list("faults")
        for (part in listOf("slide 3: after is told after a touch", "slide 1: the line «Мост из прошлого урока!»", "slide 1: text has 19 characters", "slide 1: greets", "slide 2: «Его держат тросы, а не камни", "slide 3: an EXAMPLE has a touch", "slide 4: the line «Снова тот же мост.»", "needs at least"))
            assertTrue("$part in $faults", faults.any { part.substringAfter(": ") in it && it.startsWith(part.substringBefore(": ").takeIf { ":" in part } ?: "") })
        assertTrue(faults.all { it in prompts[2] })
        val english = good { slides -> for (at in 0..3) slides.getJSONObject(at).put("text", "The old bridge stands over the river, and a car drives over it every single morning. Nobody holds it from below. ".repeat(3)) }
        assertTrue(write(english, heard(), good(), heard()).second.getJSONObject(0).list("faults").any { "must be in" in it })
    }

    /** A quotation that stands nowhere proves nothing. A lesson with no answer after its guess is a fault. The version with the fewest faults stays. */
    @Test fun theBestVersionOfALessonStays() {
        val first = heard("", "", Triple(1, "Внизу бежит вода", "describe"), Triple(2, "такого текста нет", "repeat"), Triple(9, "Внизу бежит вода", "away"))
        val second = good { it.getJSONObject(0).put("words", "Вторая.") }
        val (script, notes) = write(good(), first, second, heard(faults = arrayOf(Triple(3, "Каждый камень давит", "describe"), Triple(3, "Мост держится только за берега", "term"))), good(), heard("Камень давит на соседа.", "", Triple(1, "Каждый камень", "hint"), Triple(1, "крепко держатся", "hint")))
        assertEquals("a fault that stands in a later version counts there too", listOf(2, 2, 5), List(3) { notes.getJSONObject(it).list("faults").size })
        assertTrue(notes.getJSONObject(0).list("faults")[0], "Что держит мост?" in notes.getJSONObject(0).list("faults")[0])
        assertEquals("Вторая.", script.slides.first().words)
    }

    /** A lesson that still has a fault is written up to six times. The late versions change only the named slides. A hint is worse than two flat sentences. */
    @Test fun aLessonComesBackWhileItHasAFault() {
        val flat = heard(faults = arrayOf(Triple(1, "Каждый камень", "describe: flat"), Triple(1, "крепко держатся", "speech: flat")))
        val hint = heard(faults = arrayOf(Triple(1, "Машина едет по мосту.", "hint: names the cause")))
        val best = good { it.getJSONObject(0).put("words", "Лучшая.").put("picture", "Рисунок: мост.") }
        val (script, notes, prompts) = write(good(), hint, best, flat, good(), hint, good(), hint, good(), hint, good(), hint)
        assertEquals(LessonWriter.VERSIONS, notes.length())
        assertEquals("Лучшая.", script.slides.first().words)
        assertTrue("Tell the lesson again" in prompts[2] && "Tell the lesson again" !in prompts[6] && "Return only the slides that have a fault" in prompts[6])
        assertTrue("a late version starts from the best one", "Лучшая." in prompts[6] && "«Каждый камень» describe: flat" in prompts[6])
        assertEquals("a good version ends the work", 3, write(good(), hint, good(), hint, best, heard()).second.length())
    }

    /** A form that the host cannot read comes back with its reason, and with no other version the lesson ends. */
    @Test fun aLessonOfAWrongFormComesBack() {
        val short = good { it.remove(3) }
        val alone = good { it.getJSONObject(1).put("options", JSONArray(listOf("Камни"))) }
        val (_, notes, prompts) = write(short, alone, good(), heard())
        assertTrue("3 slides, and its plan has 4" in prompts[1] && "slide 2" in prompts[2] && "2 or 3 different options" in prompts[2])
        assertEquals(3, notes.length())
        assertEquals(CourseWorkflowError.INVALID_OUTPUT, (runCatching { write(short, "Не знаю", alone) }.exceptionOrNull() as CourseWorkflowException).reason)
    }

    /** A second reader hears the story of a plan. Its faults go back with those of the host in one request. */
    @Test fun theReaderOfAPlanSendsItBack() = runBlocking {
        val prompts = mutableListOf<String>()
        val full = lessons(List(5) { slide(if (it == 2) "CHOICE" else "EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        val material = CourseMaterial({ client() }, { 5 })
        val service = CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), material, { 4..6 }) {
            prompts += it.prompt
            if (SEARCH in it.prompt || it.prompt.startsWith(CHAIN)) "Не знаю" else if (it.prompt.startsWith(PLAN_READER)) JSONObject().put("faults", JSONArray(listOf("Lesson 1, slide 2: names the cause"))).put("chain", JSONArray(listOf(JSONObject().put("link", "Мост стоит").put("slide", "1.1"), JSONObject().put("link", "Трос тянет вверх").put("slide", "")))).put("parts", JSONArray(listOf(JSONObject().put("part", "Вантовый мост").put("slide", "")))).put("open", JSONArray(listOf(JSONObject().put("slide", "1.2").put("why", "Почему трос не рвётся?")))).toString() else full
        }
        service.propose(SETUP)
        assertEquals("the reader reads each plan, and the writer has four repairs", 5, prompts.count { it.startsWith(PLAN_READER) })
        assertEquals(5, prompts.count { "Course context:" in it })
        assertTrue("Мост 4" in prompts.first { it.startsWith(PLAN_READER) })
        val plans = prompts.filter { "Course context:" in it }
        assertTrue("a why with no answer goes back", "«Почему трос не рвётся?»" in prompts.last { "Course context:" in it })
        assertEquals("what stays open goes to the record", listOf("1.2", "Почему трос не рвётся?"), listOf("slide", "why").map(material.unexplained.single()::getString))
        assertTrue("a part of the request with no slide is the first fault", plans.last().let { "The request asks «Вантовый мост»" in it && it.indexOf("«Вантовый мост»") < it.indexOf("«Трос тянет вверх»") })
        assertTrue("the planner reads what proves a step", "\"proof\":" in prompts.first { "Course context:" in it })
        assertTrue("a link of the answer with no slide is a fault", "«Трос тянет вверх»" in plans.last() && "«Мост стоит»" !in plans.last())
        assertTrue("Lesson 1, slide 2: names the cause" in plans.last() && "Course context:" in plans.last())
    }

    /** A store picture with a person shows other people than the course, so the painter draws it again. A picture of a thing stays a print. */
    @Test fun aStorePictureWithPeopleIsDrawnAgain() = runBlocking {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "timer.svg", CABLE_PICTURE to "steps.svg")) }
        val full = lessons(List(5) { at -> slide(if (at == 2) "CHOICE" else "EXPLANATION", "Мост $at", if (at == 3) "$CABLE#s1" else "$ARCH#s${at % 3 + 1}").let { if (at == 0) it.visual("store", ARCH_PICTURE) else if (at == 3) it.visual("store", CABLE_PICTURE) else it } })
        fun plan(answer: String): Pair<List<CourseVisualRoute>, String> {
            var seen = ""
            val made = runBlocking { service { if (it.startsWith(PEOPLE)) { seen = it; answer } else full }.propose(SETUP) }
            return made.outline.steps().mapNotNull { it.slide.visual?.route } to seen
        }
        val (routes, prompt) = plan("""{"people":["$CABLE_PICTURE","no.such.picture"]}""")
        assertEquals(listOf(CourseVisualRoute.STORE, CourseVisualRoute.ADAPTED), listOf(routes[0], routes[3]))
        assertTrue(ARCH_PICTURE in prompt && "<svg" in prompt)
        assertEquals("with no answer the print stays", CourseVisualRoute.STORE, plan("Не знаю").first[3])
    }

    /** Two lessons over much material come back, because each link of the answer needs its own lesson. */
    @Test fun aPlanWithTooFewLessonsIsThin() {
        fun material(steps: Int) = LessonMaterial(listOf(LessonMaterial.Subject("a", "Мост", "Мост", List(steps) { LessonMaterial.Step("s$it", "Мост", "Мост", emptyList(), null) },
            emptyMap(), emptyList(), null, emptyMap())))
        fun plan(lessons: Int) = CourseOutline(List(lessons) { at -> CourseLessonPlan("l$at", "Мост", List(6) {
            CourseSlidePlan("$at-$it", if (it == 2) CourseSlideKind.CHOICE else CourseSlideKind.EXPLANATION, "Мост", listOf("a#s$it")) }) })
        assertTrue("its own lesson" in CourseMaterial.thin(plan(2), material(15)).orEmpty())
        assertNull(CourseMaterial.thin(plan(3), material(15)))
        assertNull(CourseMaterial.thin(plan(2), material(14)))
    }

    /** Every slide says a cause or a consequence. The first one says only what one sees, and a guess asks. */
    @Test fun aSlideThatExplainsNothingComesBack() {
        fun reading(retell: String, vararg quotes: Pair<Int, String>) = JSONObject(heard()).put("retell", retell)
            .put("whys", JSONArray(quotes.map { JSONObject().put("quote", it.second).put("answer", if (it.first == 4 && retell.isEmpty()) "" else "Камни тяжёлые") }))
            .put("because", JSONArray(quotes.map { JSONObject().put("slide", it.first).put("quote", it.second) })).toString()
        val (_, notes, prompts) = write(good(), reading("", 3 to "такого текста нет", 4 to "Поэтому мост стоит крепко"), good { it.getJSONObject(3).put("text", LAST.replace("Поэтому мост стоит крепко", "Поэтому мост крепкий") + FULL) }, reading("Камни упираются друг в друга", 3 to "потому что упираются друг в друга", 4 to "Поэтому мост крепкий"))
        val faults = notes.getJSONObject(0).list("faults")
        assertEquals(faults.toString(), 3, faults.size)
        assertTrue(faults[2], "«Поэтому мост стоит крепко» why" in faults[2])
        assertTrue(faults[0], "retell" in faults[0])
        assertTrue(faults[1], faults[1].startsWith("slide 3: ") && "«потому что»" in faults[1])
        assertTrue(faults.all { it in prompts[2] })
        assertEquals(0, notes.getJSONObject(1).list("faults").size)
    }

    private fun link(what: String, source: String, query: String = "") = JSONObject().put("what", what).put("because", "потому что $what").put("known", "Тяжёлое падает").put("explained", "").put("source", source).put("query", query)
    private fun chain(vararg links: JSONObject) = JSONObject().put("parts", JSONArray(listOf(JSONObject().put("asks", "Мост asks").put("see", "Мост see").put("question", "Почему?")
        .put("links", JSONArray(links.toList())).put("then", "Мост then").put("idea", "")))).toString()

    /** The links of the answer are found before the plan. A link that no step proves is searched one more time, and the new subject is read with the others. */
    @Test fun theChainOfACourseIsFoundBeforeItsPlan() = runBlocking {
        val prompts = mutableListOf<String>()
        val answers = ArrayDeque(listOf(chain(link("Камни держат", "$ARCH#s1"), link("Настил гнётся", "$ARCH#s404", "настил")), chain(link("Камни держат", "$ARCH#s1"), link("Настил гнётся", "$DECK#s1"))))
        store.find = { query -> if (query == "настил") found(DECK) else found(ARCH) }
        val full = lessons(List(5) { slide(if (it == 2) "CHOICE" else "EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        val material = CourseMaterial({ client() }, { 5 })
        val service = CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), material, { 4..6 }) {
            prompts += it.prompt
            if (SEARCH in it.prompt) "Не знаю" else if (it.prompt.startsWith(PLAN_READER)) "{\"faults\":[]}" else if (it.prompt.startsWith(WHY_READER)) "{\"open\":[]}" else if (it.prompt.startsWith(CHAIN)) answers.removeFirst() else full
        }
        service.propose(SETUP)
        val asked = prompts.filter { it.startsWith(CHAIN) }
        assertEquals(2, asked.size)
        assertTrue(ARCH_STEPS[0] in asked[0] && DECK_STEP !in asked[0] && DECK_STEP in asked[1])
        assertTrue(prompts.last { "Course context:" in it }.let { "\"see\":\"Мост see\"" in it && DECK_STEP in it && "\"source\":\"$DECK#s1\"" in it })
        assertEquals("the store has each link", 0, material.gaps.size)
    }

    /** Each link ends at something that the listener knows from life. One that only names two things comes back, with the whys of a second reader, and what is still open goes to the record. */
    @Test fun aLinkWithNoWhyComesBack() = runBlocking {
        fun bare(what: String, explained: String) = link(what, "$ARCH#s1").put("known", "").put("explained", explained)
        val prompts = mutableListOf<String>()
        val full = lessons(List(5) { slide("EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        fun propose(vararg answers: String, whys: String = "{\"open\":[]}") = runBlocking {
            prompts.clear()
            CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), CourseMaterial({ client() }, { 5 }), { 4..6 }) {
                prompts += it.prompt
                if (SEARCH in it.prompt || it.prompt.startsWith(PLAN_READER)) "Не знаю" else if (it.prompt.startsWith(WHY_READER)) whys
                else if (it.prompt.startsWith(CHAIN)) answers.getOrElse(prompts.count { one -> one.startsWith(CHAIN) } - 1) { answers.last() } else full
            }.propose(SETUP)
            prompts.filter { it.startsWith(CHAIN) }
        }
        assertEquals("a link that another one explains is closed", 1, propose(chain(bare("Мост стоит", "1.2"), link("Камни держат", "$ARCH#s1"))).size)
        val again = propose(chain(bare("Мост стоит", "1.2"), bare("Камни держат", "1.1")), chain(link("Мост стоит", "$ARCH#s1")))
        assertEquals("two links that only explain each other are open", 2, again.size)
        for (text in listOf("«Мост стоит»", "«Камни держат»", "Your last answer:")) assertTrue(text, text in again[1])
        val circle = link("Мост стоит", "$ARCH#s1").put("known", "Мост стоит на берегах")
        assertEquals("what one knows is not the link again", 2, propose(chain(circle), chain(link("Мост стоит", "$ARCH#s1"))).size)
        val why = propose(chain(link("Мост стоит", "$ARCH#s1")), whys = """{"open":[{"link":"Мост стоит","why":"Почему камни не падают?","answer":"Камни держат друг друга"}]}""")
        assertEquals("the chain has three repairs", 4, why.size)
        assertTrue("«Почему камни не падают?»" in why[1])
        assertTrue("the answer of the reader comes back with the question", "«Камни держат друг друга»" in why[1])
    }

    /** A why that is still open after the last repair goes to the writer with the answer of its reader: in the goal of its slide, or after a guess. */
    @Test fun anOpenWhyGoesToTheWriterWithItsAnswer() = runBlocking {
        val plan = lessons(listOf(slide("EXPLANATION", "Мост 0", "$ARCH#s1"), slide("CHOICE", "Мост 1", "$ARCH#s2")) + List(4) { slide("EXPLANATION", "Мост ${it + 2}", "$ARCH#s${it % 3 + 1}") })
        val material = CourseMaterial({ client() }, { 5 })
        val made = CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), material, { 4..6 }) {
            if (SEARCH in it.prompt || it.prompt.startsWith(CHAIN)) "Не знаю" else if (it.prompt.startsWith(PLAN_READER))
                """{"faults":[],"open":[{"slide":"1.2","why":"Почему?","answer":"Камни держат."},{"slide":"1.5","why":"Почему?","answer":"Камни тяжёлые."},{"slide":"9.9","why":"Почему?","answer":"Нет."}]}""" else plan
        }.propose(SETUP).outline.lessons.single().slides.map { it.goal }
        assertEquals(listOf("Мост 0", "Мост 1", "Мост 2 Камни держат.", "Мост 3", "Мост 4 Камни тяжёлые.", "Мост 5"), made)
        assertEquals("the record still has them", 3, material.unexplained.size)
    }

    /** A repair that loses a part of the request does not take the place of a plan that has it. When no plan has all parts, the record says so. */
    @Test fun aPartOfTheRequestIsNeverLostInSilence() = runBlocking {
        val part = JSONObject(chain(link("Мост стоит", "$ARCH#s1"))).getJSONArray("parts").getJSONObject(0).toString()
        val parts = JSONObject().put("parts", JSONArray(listOf(JSONObject(part), JSONObject(part).put("asks", "Трос asks")))).toString()
        val one = lessons(List(5) { slide("EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") })
        val two = lessons(List(5) { slide("EXPLANATION", "Мост $it", "$ARCH#s${it % 3 + 1}") }, List(5) { slide("EXPLANATION", "Трос $it", if (it == 0) "$ARCH#s1" else "$CABLE#s${it % 2 + 1}") })
        fun propose(vararg plans: String): Pair<Int, CourseMaterial> {
            val material = CourseMaterial({ client() }, { 5 })
            var asked = 0
            val made = runBlocking { CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), material, { 4..6 }) {
                when {
                    SEARCH in it.prompt -> "Не знаю"
                    it.prompt.startsWith(CHAIN) -> parts
                    it.prompt.startsWith(WHY_READER) -> "{\"open\":[]}"
                    it.prompt.startsWith(PLAN_READER) -> "{\"faults\":[\"why: slide 1.2\"]}"
                    else -> plans.getOrElse(asked++) { plans.last() }
                }
            }.propose(SETUP) }
            return made.outline.lessons.size to material
        }
        val (kept, whole) = propose(two, one)
        assertEquals("the shorter repair is not taken", 2, kept)
        assertTrue(whole.missing.isEmpty())
        assertEquals(listOf("Мост asks", "Трос asks"), propose(one).second.missing)
    }

    /** What the store lacks is told as common knowledge: marked in the plan, with no source shown, and in the list of the gaps of the store. */
    @Test fun aLinkThatTheStoreLacksIsCommonKnowledge() {
        chained = { chain(link("Мост стоит", "$ARCH#s1"), link(OWN, "", "ржавый трос")) }
        fun own(goal: String) = slide("EXPLANATION", goal).put("sources", JSONArray()).put("own", true)
        outline = outline(slide("EXPLANATION", "Каменный мост", "$ARCH#s1"), own(OWN), slide("EXPLANATION", "Снова мост", "$ARCH#s2"))
        shell {
            play()
            assertTrue("ржавый трос" in store.finds.map { it.getString("query") })
            val gap = checkNotNull(fixture.model).courseMaterial.gaps.single()
            assertEquals(listOf(REQUEST, "$OWN потому что $OWN", "ржавый трос"), listOf("request", "link", "query").map(gap::getString))
            val plan = course().outline.lessons.single().slides
            assertEquals(listOf(false, true, false), plan.map { it.own })
            assertEquals(0, content(plan[1]).sources.size)
            assertTrue(content(plan[0]).sources.isNotEmpty())
            assertTrue("${CourseMaterial.OWN_LABEL} $OWN" in lessonContext(scripts.first()).getString("facts"))
        }
        // Common knowledge has no number, leaves a third of a lesson to the store, and comes only where the store has a gap.
        fun refused(plan: String, found: String = chain(link(OWN, "", "ржавый трос"))) = runBlocking {
            runCatching { CourseOutlineService(CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), CourseMaterial({ client() }, { 5 }), { 4..6 }) {
                if (SEARCH in it.prompt || it.prompt.startsWith(PLAN_READER) || it.prompt.startsWith(WHY_READER)) "Не знаю" else if (it.prompt.startsWith(CHAIN)) found else plan }.propose(SETUP) }.exceptionOrNull() is CourseOutlineException
        }
        assertFalse(refused(outline))
        assertTrue(refused(outline(slide("EXPLANATION", "Мост", "$ARCH#s1"), own("Трос держит 40 машин"), slide("EXPLANATION", "Мост", "$ARCH#s2"))))
        assertTrue(refused(outline(own(OWN), own(OWN), own(OWN), slide("EXPLANATION", "Мост", "$ARCH#s1"))))
        assertTrue(refused(outline, chain(link("Мост стоит", "$ARCH#s1"))))
    }

    /** A writer that never makes a good slide ends at the limit of the lesson, and a course that used its time does not start again by itself. */
    @Test fun thePreparationHasALimitOfCallsAndOfTime() = runBlocking {
        val name = "${fixture.store.databaseName}-courses.db"
        VoiceSettings(fixture.context, fixture.voiceStore).apply { storeAddress = store.base; listener = Listener.CHILD_4_6 }
        CourseStore(fixture.context, name).use { courses ->
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            val asks = mutableListOf<String>()
            val bad = object : ChatProvider {
                override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                    asks += key
                    if (request.slideNumber == 1 || request.generationStage == null) chat.respond(key, request, session, emit)
                    else emit(CloudEvent.Text(agentWrite(lessonSlide(CourseSlideKind.EXPLANATION, "Только слова", "ru").toString())))
                }
            }
            fun preparation(log: PreparationLog) = CoursePreparation(courses, CourseMaking(fixture.context, bad, { "key" }, VoiceSettings(fixture.context, fixture.voiceStore)), log)
            val log = PreparationLog(fixture.context, name)
            assertTrue(runCatching { preparation(log).run(course.id) }.isFailure)
            assertTrue("${asks.size} calls", asks.size <= CoursePreparation.LESSON_CALLS)
            assertEquals(asks.size, log.read(course.id)!!.getJSONObject(PreparationLog.CALLS).let { calls -> calls.keys().asSequence().sumOf(calls::getInt) })
            assertEquals("the made slides stay", 2, courses.slideIds(course.id).size)
            var used = asks.size
            log.change(course.id) { getJSONObject(PreparationLog.CALLS).let { calls -> calls.put(calls.keys().next(), CoursePreparation.LESSON_CALLS - 3) } }
            assertTrue(runCatching { preparation(log).run(course.id) }.isFailure)
            assertEquals("a run that goes on keeps its count", 3, asks.size - used)
            used = asks.size
            log.change(course.id) { put(PreparationLog.MS, CoursePreparation.COURSE_MS) }
            assertFalse(preparation(log).run(course.id))
            assertTrue(asks.size - used <= 1)
        }
    }

    private fun proof(vararg faults: Triple<String, String, String>, absent: String? = null) = JSONObject().put("parts", JSONArray(listOfNotNull(absent).map { JSONObject().put("part", it).put("slide", "") }))
        .put("faults", JSONArray(faults.map { JSONObject().put("slide", it.first).put("quote", it.second).put("kind", "why").put("fault", it.third).put("repair", "Скажи, что камни прижаты друг к другу") })).toString()

    /** The course of two lessons after its preparation, with the record of its proofreader. */
    private fun proofread(check: (CourseStore, CourseSnapshot, JSONObject) -> Unit) {
        outline = lessons(listOf(slide("EXPLANATION", "Каменный мост", "$ARCH#s1"), slide("CHOICE", "Что держит мост?", "$CABLE#s1")), listOf(slide("EXPLANATION", "Другой мост", "$ARCH#s2", "$CABLE#s1"), slide("EXPLANATION", "Тросы", "$CABLE#s2")))
        proofreadOutline(check)
    }
    private fun proofreadOutline(check: (CourseStore, CourseSnapshot, JSONObject) -> Unit) = runBlocking {
        val name = "${fixture.store.databaseName}-courses.db"
        VoiceSettings(fixture.context, fixture.voiceStore).apply { storeAddress = store.base; listener = Listener.CHILD_4_6 }
        CourseStore(fixture.context, name).use { courses ->
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            calls.clear()
            val log = PreparationLog(fixture.context, name)
            assertTrue(CoursePreparation(courses, CourseMaking(fixture.context, chat, { "key" }, VoiceSettings(fixture.context, fixture.voiceStore)), log).run(course.id))
            check(courses, course, log.read(course.id)!!.getJSONObject(PreparationLog.PROOFREAD))
        }
    }
    private fun JSONObject.texts(field: String) = getJSONArray(field).let { list -> List(list.length(), list::getString) }

    /**
     * One reader has the texts of all lessons and the request, before the first picture. Its fault goes to the writer of that lesson, and only that slide
     * changes. A fault with a quotation that stands nowhere, or on no slide, is none.
     */
    @Test fun theWholeCourseIsReadBeforeItIsPainted() {
        proofs = listOf(proof(Triple("2.1", LAST, "Нет причины"), Triple("1.1", "такого текста нет", "Выдумка"), Triple("9.9", LAST, "Нет такого слайда")))
        repaired = JSONArray().put(scripted("Мост стоит, потому что камни прижаты друг к другу. $FULL", "Новая строка.").put("slide", 1)).put(scripted("Лишняя правка. $FULL", "Лишняя.").put("slide", 2))
        proofread { courses, course, record ->
            val reads = prompts(PROOF)
            assertEquals("one pass, and no second reading after the repair", 1, reads.size)
            for (text in listOf(REQUEST, FIRST, LAST, RIGHT, WRONG, "Другой мост", "\"slide\":\"2.2\"")) assertTrue(text, text in reads[0])
            val order = calls.toList()
            assertTrue("no picture is painted before", order.indexOfLast { it.generationStage == null && it.turns.single().text.startsWith(PROOF) } < order.indexOfFirst { it.generationStage == CloudGenerationStage.AGENT || it.turns.first().text.startsWith(SHEET) })
            assertTrue("this one call has the strongest model", order.filter { it.generationStage == null && it.careful }.map { it.turns.single().text }.toSet() == reads.toSet())
            val repair = scripts.single { ONLY_FAULTS in it }
            assertEquals(2, lessonContext(repair).getInt("lesson"))
            for (text in listOf("slide 1: «$LAST»", "Нет причины", "Скажи, что камни прижаты")) assertTrue(text, text in repair)
            assertTrue("the writer of the second lesson knows the text of the first, which has no slide yet", FIRST in lessonContext(repair).getJSONObject("before").getJSONArray("told").toString())
            fun told(lesson: Int, at: Int) = course.outline.lessons[lesson].slides[at].let { CourseNarration.read(parseCourseSpec(checkNotNull(courses.slide(course.id, it.id)).content, it.kind), it.kind)!!.text }
            assertTrue(told(1, 0).startsWith("Мост стоит, потому что камни"))
            assertEquals("a slide with no fault stays", LAST, told(1, 1))
            assertTrue(record.texts("faults").single().let { it.startsWith("2.1") && "Нет причины" in it })
            assertEquals(listOf<String>(), record.texts("open"))
        }
    }

    /** The repair is one call for a lesson. What the program still sees after it is in the record, with no further call: a part that no slide got, a repair that cannot be read, and a text with a broken form. */
    @Test fun aFaultThatStaysIsInTheRecord() {
        proofs = listOf(proof(Triple("1.1", FIRST, "Нет причины"), Triple("1.1", FIRST, "Нет причины"), Triple("2.1", LAST, "Нет причины"), absent = "куда уходит река"))
        repaired = JSONArray().put(scripted("Коротко.", "Новая строка.").put("slide", 1))
        proofread { courses, course, record ->
            assertEquals(1, prompts(PROOF).size)
            assertEquals(listOf(1, 2), scripts.filter { ONLY_FAULTS in it }.map { lessonContext(it).getInt("lesson") })
            assertEquals("each fault stands one time", 2, record.texts("faults").count { "Нет причины" in it })
            val open = record.texts("open")
            assertTrue("$open", open.size == 4 && open.any { "куда уходит река" in it } && open.any { "stands on an earlier slide" in it } && listOf("1.1", "2.1").all { slide -> open.any { it.startsWith("$slide ") && "characters" in it } })
            assertEquals(4, courses.slideIds(course.id).size)
        }
        repaired = JSONArray().put(scripted("Мост стоит, потому что камни прижаты друг к другу. $FULL", "Новая строка.").put("slide", 1))
        twice = true
        proofs = List(2) { proof(Triple("1.1", FIRST, "Нет причины")) }
        proofread { _, _, record -> assertEquals("a field that stands two times does not lose the repair", listOf<String>(), record.texts("open")) }
        twice = false
        repaired = JSONArray().put(JSONObject().put("slide", 7))
        proofs = List(2) { proof(Triple("1.1", FIRST, "Нет причины")) }
        proofread { _, _, record -> assertTrue("${record.texts("open")}", record.texts("open").single().let { it.startsWith("1.1 ") && "repair" in it }) }
    }

    /** The links of the plan are tested by the program too: a link that nothing closes, and a part that has no lesson. */
    @Test fun anOpenLinkOfThePlanIsInTheRecord() = runBlocking {
        val setup = SETUP
        val open = JSONObject(chain(link("Мост стоит", "$ARCH#s1"), link("Камни держат", "$ARCH#s1").put("known", "")))
        assertEquals(1, CourseOutlineService.unclosed(open, setup).size)
        assertEquals(0, CourseOutlineService.unclosed(JSONObject(chain(link("Мост стоит", "$ARCH#s1"))), setup).size)
        val plain = link("Мост стоит", "$ARCH#s1").put("because", "Камни тяжёлые").put("known", "Камни тяжёлые")
        assertEquals("a cause that is a plain fact closes its link", 0, CourseOutlineService.unclosed(JSONObject(chain(plain)), setup).size)
    }

    /** Prepares one lesson with a touch and a guess, and gives the record of the pass over what the learner does. */
    private fun interactive(slides: List<JSONObject> = listOf(slide("EXPLANATION", "Каменный мост", "$ARCH#s1"), slide("CHOICE", "Что держит мост?", "$CABLE#s1"), slide("EXAMPLE", "Груз на мосту", "$ARCH#s2"), slide("EXPLANATION", "Тросы", "$CABLE#s2")), check: (CourseStore, CourseSnapshot, JSONObject) -> Unit) = runBlocking {
        outline = lessons(slides)
        val name = "${fixture.store.databaseName}-courses.db"
        VoiceSettings(fixture.context, fixture.voiceStore).apply { storeAddress = store.base; listener = Listener.CHILD_4_6 }
        CourseStore(fixture.context, name).use { courses ->
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            calls.clear()
            touchPaintings = 0
            val log = PreparationLog(fixture.context, name)
            assertTrue(CoursePreparation(courses, CourseMaking(fixture.context, chat, { "key" }, VoiceSettings(fixture.context, fixture.voiceStore)), log).run(course.id))
            check(courses, course, log.read(course.id)!!.getJSONObject(PreparationLog.INTERACTIVE))
        }
    }
    private fun saved(courses: CourseStore, course: CourseSnapshot, at: Int) = course.outline.lessons.single().slides[at].let { parseCourseSpec(checkNotNull(courses.slide(course.id, it.id)).content, it.kind) }

    /** The host touches each picture that has a touch, and a reader sees it before and after. A guess is read with the picture that stands behind it. */
    @Test fun eachTouchIsCheckedOneTimeAfterItsPicture() = interactive { _, _, record ->
        val reads = calls.filter { it.generationStage == null && it.turns.single().text.startsWith(TOUCH_READER) }.map { it.turns.single() }
        assertEquals("one reading for the guess and one for the touch", 2, reads.size)
        for (text in listOf(GUESS, RIGHT, WRONG)) assertTrue(text, text in reads[0].text)
        for (text in listOf(LAST, AFTER, "Груз растёт")) assertTrue(text, text in reads[1].text)
        assertEquals(listOf(1, 1), reads.map { it.images.size })
        val order = calls.toList()
        val touched = order.indexOfFirst { it.turns.first() === reads[1] }
        assertTrue("it is a step of its own after the reader of the picture", order.indexOfFirst { it.slideNumber == 3 } < touched && touched < order.indexOfFirst { it.slideNumber == 4 })
        assertEquals(listOf("1.2", "1.3"), record.texts("checked"))
        assertEquals(listOf<String>(), record.texts("faults") + record.texts("open"))
    }

    /** A guess at the start of a lesson has no picture behind it, so nobody compares it, and the record does not say so. */
    @Test fun aGuessWithNoPictureIsNotCompared() = interactive(listOf(slide("CHOICE", "Что держит мост?", "$CABLE#s1"), slide("EXPLANATION", "Каменный мост", "$ARCH#s1"))) { _, _, record ->
        assertEquals(0, prompts(TOUCH_READER).size)
        assertEquals(listOf<String>(), record.texts("checked") + record.texts("open"))
    }

    /** A fault of the reader goes back to the painter one time, with its source, and nobody reads the touch again. */
    @Test fun aFaultOfATouchIsPaintedOnce() {
        touches = listOf("{\"faults\":[]}", "{\"faults\":[\"Мошек столько же, как до касания\"]}", "{\"faults\":[\"Второе чтение\"]}")
        touchSource = { made, source -> if (made == 0) source else source.replace("beginAtTheBridge=0", "secondBridge=0") }
        interactive { courses, course, record ->
            assertEquals(2, prompts(TOUCH_READER).size)
            val again = agent.map { it.turns.first().text }.distinct().single { "Мошек столько же" in it }
            assertTrue("the painter gets its picture back", "beginAtTheBridge" in again)
            assertTrue("the repaired picture is the one of the slide", "secondBridge" in saved(courses, course, 2).source)
            assertTrue(record.texts("faults").single().let { it.startsWith("1.3 ") && "Мошек" in it })
            assertEquals(listOf<String>(), record.texts("open"))
        }
    }

    /** A touch that changes nothing needs no reader to be refused, and one that still changes nothing after its repair is open in the record. */
    @Test fun aDeadTouchIsRefusedAndStaysInTheRecord() {
        fun dead(source: String) = source.replace("s.load=input.event.value", "s.load=2")
        touchSource = { made, source -> if (made == 0) dead(source) else source }
        interactive { courses, course, record ->
            assertTrue("s.load=input.event.value" in saved(courses, course, 2).source)
            assertTrue(record.texts("faults").single().let { it.startsWith("1.3 ") && "changes nothing" in it })
            assertEquals(listOf<String>(), record.texts("open"))
            assertEquals("the repaired touch has its one reading", 2, prompts(TOUCH_READER).size)
        }
        touchSource = { _, source -> dead(source) }
        interactive { _, _, record -> assertTrue(record.texts("open").single().let { it.startsWith("1.3 ") && "changes nothing" in it }) }
    }

    /** A guess has no picture of its own, so its fault goes to the writer of its words. */
    @Test fun aFaultOfAGuessIsToldAgainOnce() {
        touches = listOf("{\"faults\":[\"Картинка уже показывает тросы\"]}")
        repaired = JSONArray().put(scripted("$GUESS $FULL", "Что держит этот мост?").put("options", JSONArray(listOf("камни", "тросы"))).put("right", 2).put("correct", RIGHT).put("wrong", "Мост держат тросы, потому что они тянут его вверх.").put("reply", "Его держат тросы.").put("slide", 2))
        interactive { courses, course, record ->
            assertTrue("slide 2: " in scripts.single { "Картинка уже показывает" in it })
            assertEquals("Мост держат тросы, потому что они тянут его вверх.", CourseNarration.read(saved(courses, course, 1), CourseSlideKind.CHOICE)!!.wrong)
            assertTrue(record.texts("faults").single().startsWith("1.2 "))
            assertEquals(2, prompts(TOUCH_READER).size)
        }
    }

    /** The host plays a picture with its touch and without it, to the same moment. So a bird that flies on by itself hides no dead touch. */
    @Test fun theHostTouchesAPicture() = runBlocking {
        val service = com.alpha.assistant.tools.ToolGenerationService(chat, com.alpha.assistant.sandbox.SandboxClient(fixture.context))
        suspend fun faults(change: (String) -> String): List<String> {
            val spec = com.alpha.assistant.tools.ToolSpec.parsePersisted(drawing(true, words).let { it.put("formatVersion", 3).put("capabilities", JSONArray()).put("source", change(LessonSheet.into(it.getString("source"), JSONObject(FILM_SHEET)))).toString() }.let(::JSONObject).apply { remove("language") }.toString())
            return service.touch(spec, null).faults
        }
        assertEquals(listOf<String>(), faults { it })
        assertTrue(faults { it.replace("s.load=input.event.value", "s.load=2") }.single().let { "changes nothing" in it })
        assertTrue(faults { it.replace("s.load=input.event.value", "missing.load=1") }.single().let { "error" in it || "failed" in it })
        assertTrue(faults { it.replace("s.load=input.event.value", "{s.load=input.event.value;s.t=0}") }.single().let { "starts again" in it })
        assertTrue(faults { it.replace("const f=Film", "if(s.load>5)return {state:s,surfaces:{picture:{commands:[{type:'circle',x:400,y:300,radius:90,color:'#FFFFFF'}]}}};const f=Film") }.single().let { "loses" in it })
    }

    /** What a painter takes over from a near view would lie over a wide one, so such a source says what it is. */
    @Test fun aNearViewIsMarkedForTheNextPainter() {
        val wide = "const f=Film(input,SHEET);f.place();"
        assertEquals(wide, earlierSource(wide))
        for (near in listOf("f.camera(400,300,1.5);", "f.camera(400, 300, 2);")) assertTrue(earlierSource(wide + near).let { it.startsWith("// A view from near") && it.endsWith(near) })
    }

    /** What the last picture shows goes on: to the sheet of the next lesson, and to each later picture, also over a guess or two. */
    @Test fun aStateGoesOnIntoTheNextLesson() {
        outline = lessons(listOf(slide("EXPLANATION", "Каменный мост", "$ARCH#s1"), slide("CHOICE", "Что держит мост?", "$CABLE#s1"), slide("CHOICE", "Что держит другой?", "$CABLE#s1")), listOf(slide("EXPLANATION", "Другой мост", "$ARCH#s2")))
        verdict = "{\"faults\":[],\"end\":\"Дерево голое.\"}"
        proofreadOutline { _, _, _ ->
            val sheets = prompts(SHEET)
            assertTrue("now" , "\"now\"" !in sheets[0].substringAfter("Input:") && "Дерево голое." in sheets[1].substringAfter("Input:"))
            assertTrue("\"startsFrom\":\"Дерево голое.\"" in agent.first { it.slideNumber == 4 }.turns.first().text)
        }
    }

    /** A changed plan takes away each slide that was made ahead, and keeps those that the learner had. */
    @Test fun aChangedPlanForgetsTheSlidesAhead() = runBlocking {
        val name = "${fixture.store.databaseName}-courses.db"
        CourseStore(fixture.context, name).use { courses ->
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            val steps = course.outline.steps()
            val content = lessonSlide(CourseSlideKind.EXPLANATION, "Мост", "ru").let { CourseSlideContent(it.toString(), it.getJSONObject("ui").toString(), it.getJSONObject("initialState").toString()) }
            for (step in steps) assertTrue(courses.savePrepared(course.id, course.outlineRevision, step.slide.id, content))
            assertFalse("a made slide stays", courses.savePrepared(course.id, course.outlineRevision, steps[0].slide.id, content))
            val on = courses.advance(course.id, course.revision, steps[0].slide.id)
            assertFalse("a done slide never changes", courses.savePrepared(course.id, course.outlineRevision, steps[0].slide.id, content, replace = true))
            val lesson = on.outline.lessons.single()
            courses.editOutline(course.id, on.revision, on.outline.copy(lessons = listOf(lesson.copy(slides = lesson.slides.dropLast(1)))))
            assertEquals(setOf(steps[0].slide.id), courses.slideIds(course.id))
        }
    }

    /** The four kinds of slides at the size of a phone and of an open fold phone. The pictures are the evidence of the look. */
    @Test fun theStageOnAPhone() = look("phone", "1080x2400", 420)
    @Test fun theStageOnAFold() = look("fold", "2480x2248", 320)
    @Test fun theStageOnAPhoneOnItsSide() = look("phone-side", "2400x1080", 420)

    private fun look(name: String, size: String, density: Int) {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "timer.svg", CABLE_PICTURE to "steps.svg")) }
        outline = outline(slide("EXPLANATION", "Каменный мост", "$ARCH#s1").visual("store", ARCH_PICTURE), slide("CHOICE", "Что держит другой мост", "$CABLE#s1"),
            slide("EXAMPLE", "Тросы держат мост", "$CABLE#s2").visual("adapted", CABLE_PICTURE), slide("EXAMPLE", "Снова каменный мост", "$ARCH#s2"))
        try {
            robot.shell("wm size $size"); robot.shell("wm density $density")
            shell {
                play()
                assertEquals(1, walk.places.drop(1).toSet().size)
                assertEquals(1, walk.drawings.toSet().size)
            }
            directory.copyRecursively(File(directory.parentFile, "look-$name"), overwrite = true)
        } finally { robot.shell("wm size reset"); robot.shell("wm density reset") }
    }

    /** The longest line of words, with the normal and with the largest text of the phone: no text is cut, and the picture stays. */
    @Test fun theLongestLineFits() = longest(1f)
    @Test fun theLongestLineFitsWithLargeText() = longest(2f)

    private fun longest(size: Float) {
        words = "Капли появились снаружи холодного стаканчика."
        assertEquals(CAPTION_CHARS, words.length)
        val scale = fixture.context.resources.configuration.fontScale
        try {
            robot.shell("settings put system font_scale $size")
            robot.waitUntil { fixture.context.resources.configuration.fontScale == size }
            shell { begin(); shown(); fits(words, "longest-$size") }
        } finally { robot.shell("settings put system font_scale $scale") }
    }

    private fun fits(line: String, name: String) {
        val screen = Rect().also { robot.diagnostics.freshRoot()!!.getBoundsInScreen(it) }
        for (label in listOf(line, robot.text(R.string.course_next))) assertTrue("$label ${robot.bounds(label)}", screen.contains(robot.bounds(label)))
        assertFalse("the way on is not on the words", Rect.intersects(robot.bounds(line), robot.bounds(robot.text(R.string.course_next))))
        directory.mkdirs()
        robot.saveScreen(File(directory, "$name.png"))
    }

    /** Three slides, one for each way to a picture: the store picture as it is, a drawing made from a store picture, and an own drawing. */
    @Test fun aSlideShowsAStorePictureAnAdaptedOneOrItsOwnDrawing() {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "timer.svg", CABLE_PICTURE to "steps.svg")) }
        outline = outline(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s1").visual("store", ARCH_PICTURE),
            slide("EXAMPLE", "Тросы держат мост, один трос светится", "$CABLE#s1").visual("adapted", CABLE_PICTURE).drawing("Один трос ярче других."),
            slide("EXAMPLE", "Снова каменный мост", "$ARCH#s2").visual("drawn"))
        shell {
            play()
            val plan = outlines.first().turns.single().text
            for (text in listOf(ARCH_PICTURE, CABLE_PICTURE, "ванты", "\"adapted\"")) assertTrue(text, text in plan)
            val slides = course().outline.lessons.single().slides
            val (stored, adapted, drawn) = slides.map { parseCourseSpec(content(it), it.kind) }
            assertEquals(StoreFixtures.hash("timer.svg"), stored.generatedImages.single().asset.id)
            assertTrue(stored.surfaces.isEmpty())
            for (spec in listOf(adapted, drawn)) assertTrue(spec.surfaces.isNotEmpty() && spec.generatedImages.isEmpty() && "<svg" !in spec.json)
            assertEquals("each drawing opens on its slide", listOf(true, true), listOf(1, 2).map { walk.slides.getJSONObject(it).getBoolean("opened") })
            fun prompt(number: Int) = agent.first { it.slideNumber == number }.turns.first().text
            val lines = StoreFixtures.files.getValue("steps.svg").decodeToString().replace('"', '\'')
            val part = Regex("points='[^']{20,}'|d='[^']{20,}'|<rect [^>]{20,}").find(lines)!!.value.take(40)
            assertTrue("the agent reads the source of the picture that it changes", "<svg" in prompt(2) && part in prompt(2))
            // The direction for the drawing goes to the writer of the slide, and the plan that the learner reads has no such text.
            assertEquals("Один трос ярче других.", lessonContext(scripts.first()).getJSONArray("plan").getJSONObject(1).getString("idea for the picture"))
            assertEquals(listOf("", "Один трос ярче других.", ""), slides.map { it.visual!!.drawing })
            assertTrue(slides.none { "ярче" in it.goal } && walk.planTexts.isNotEmpty() && walk.planTexts.none { "ярче" in it })
            assertTrue("<svg" !in prompt(3))
            assertTrue("the host shows the picture of the store", agent.none { it.slideNumber == 1 })
            assertTrue("Film(input,SHEET)" in agent.first { it.slideNumber == 3 }.systemInstructions)
            assertEquals(listOf("store" to ARCH_PICTURE, "adapted" to CABLE_PICTURE, "drawn" to ""), List(3) { at -> walk.slides.getJSONObject(at).let { it.getString("route") to it.getJSONArray("views").optString(0) } })
        }
    }

    @Test fun theStorePictureIsOnTheSlide() {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "timer.svg")) }
        outline = outline(slide("EXPLANATION", "Каменный мост", "$ARCH#s1").visual("store", ARCH_PICTURE))
        shell {
            begin()
            robot.waitUntil(60_000) { robot.find("арка")?.isVisibleToUser == true }
            robot.assertScreenshotShows("арка")
        }
    }

    /** A view that was not read, a file that the store does not give, a raster picture, a file over the limit, and a drawing on a question. */
    @Test fun aPictureThatCannotBeUsedBecomesAnOwnDrawing() = runBlocking {
        store.contents = { StoreFixtures.contents(it, shown = mapOf(ARCH_PICTURE to "arch.png", ARCH_SIDE to StoreFixtures.LARGE_VECTOR, CABLE_PICTURE to "steps.svg")) }
        val material = CourseMaterial({ client() }, { 5 }, { bytes, name, mime -> ThreeSceneAssetRef(ContentStoreClient.sha256(bytes), name, mime, bytes.size.toLong()) })
        suspend fun route(kind: String, visual: JSONObject.() -> JSONObject): String {
            outline = outline(slide(kind, "Мост", "$ARCH#s1").visual())
            val plan = service().propose(SETUP).outline.lessons.single().slides.single()
            return material.picture(checkNotNull(plan.visual)).visual.route.name
        }
        assertEquals("DRAWN", route("EXPLANATION") { visual("store", "eng.bridges.unknown") })
        assertEquals("DRAWN", route("EXPLANATION") { visual("other", ARCH_PICTURE) })
        assertEquals("DRAWN", route("EXPLANATION") { this })
        assertEquals("a raster picture has no source to change", "DRAWN", route("EXPLANATION") { visual("adapted", ARCH_PICTURE) })
        assertEquals("the source is over the limit", "DRAWN", route("EXPLANATION") { visual("adapted", ARCH_SIDE) })
        assertEquals("a question has no canvas", "DRAWN", route("CHOICE") { visual("adapted", CABLE_PICTURE) })
        assertEquals("STORE", route("CHOICE") { visual("store", ARCH_PICTURE) })
        assertEquals("STORE", route("EXPLANATION") { visual("store", ARCH_SIDE) })
        assertEquals("ADAPTED", route("EXAMPLE") { visual("adapted", CABLE_PICTURE) })
        // The file goes away after the plan was made.
        val gone = CourseVisual(CourseVisualRoute.STORE, listOf(CourseStoreView("eng.bridges.gone", "мост", "gone.svg", "0".repeat(64))))
        assertEquals("DRAWN", material.picture(gone).visual.route.name)
    }

    @Test fun theSlideShowsItsDrawingAndItsSources() = shell {
        begin()
        shown()
        robot.assertScreenshotShows(CANVAS)
        assertNull("no source on the stage of a child", robot.find("https://example.org/c1"))
        robot.click(robot.text(R.string.course_sources))
        robot.waitFor("https://example.org/c1")
        assertNotNull(robot.find("Арочный мост"))
    }

    /** The painter gives one picture of 800 by 600, the one line of words of the script, and a control only for a touch of the script. */
    /** A drawing whose clock stops starts again by itself. When it stops each time, its last picture stays, with no words about a session. */
    @Test fun aDrawingThatStopsKeepsItsPicture() {
        // The painter hears of a stop in the first seconds. This drawing then stops later.
        broken = listOf(4, 8).map { at -> drawing(false, words).apply { put("source", getString("source").replace("const f=Film", "if(s.t>$at)for(;;);const f=Film")) } }
        shell {
            begin()
            shown()
            assertTrue("The picture stops some seconds after its start" in agent.filter { it.slideNumber == 1 }[1].turns.last().text)
            repeat(40) {
                SystemClock.sleep(500)
                val texts = robot.texts()
                assertTrue("$texts", robot.text(R.string.tool_session_stopped) !in texts && texts.any { words in it })
            }
            assertTrue("it stopped", robot.shell("logcat -d -s AlphyCourseScene").contains("event=timer stage=evaluate"))
            robot.assertScreenshotShows(CANVAS)
            next()
        }
    }

    /** The clock of a drawing runs as long as the slide is open, and each step leaves nothing behind. */
    @Test fun aDrawingThatPlaysForLongKeepsTheMemory() = shell {
        begin()
        shown()
        fun used(): Long { repeat(3) { Runtime.getRuntime().gc(); System.runFinalization(); SystemClock.sleep(300) }; return Runtime.getRuntime().run { totalMemory() - freeMemory() } / 1024 }
        SystemClock.sleep(3_000)
        val first = used()
        SystemClock.sleep(20_000)
        val grown = used() - first
        if (grown >= 8_000) android.os.Debug.dumpHprofData(java.io.File(checkNotNull(fixture.context.getExternalFilesDir(null)), "scene.hprof").path)
        assertTrue("20 s of a drawing keep $grown KB", grown < 8_000)
    }

    @Test fun aPictureThatIsNotOfTheScriptGoesBackToItsPainter() {
        val other = drawing(false, words).apply { getJSONArray("surfaces").getJSONObject(0).put("width", 400) }
        val own = drawing(false, words).apply { put("source", getString("source").replace("SHEET={}", "SHEET=0||{}")) }
        val bare = drawing(false, words).apply { getJSONArray("surfaces").getJSONObject(0).remove("style") }
        fun with(call: String) = drawing(false, words).apply { put("source", getString("source").replace("f.place();", "f.place();$call;")) }
        broken = listOf(lessonSlide(CourseSlideKind.EXPLANATION, words, "ru"), other, drawing(false, "Другие слова"), drawing(true, words), own, bare,
            drawing(false, words).apply { put("source", "const s=input.state,SHEET={};const f=Film(input,SHEET);f.place();return f.done();") },
            with("f.boat(1,2)"), with("f.thing([{shape:'box',x:0,y:0,w:40,ink:'red'}],{at:[300,300]})"), with("f.thing([{shape:'star',x:0,y:0}],{at:[300,300]})"))
        shell {
            begin()
            shown()
            val refusals = agent.filter { it.slideNumber == 1 }.drop(1).map { it.turns.last().text }
            for ((at, reason) in listOf("surface", "800 by 600", "exactly one text node", "has no touch", "SHEET in the source", "The kit Film", "The picture has only the place", "f.boat is not a function", "f.thing: a box has a wrong or missing number", "f.thing has no shape star").withIndex()) assertTrue("$at: ${refusals[at]}", reason in refusals[at])
            val slide = parseCourseSpec(content(course().outline.lessons.single().slides.first()), CourseSlideKind.EXPLANATION)
            assertTrue("the host writes the sheet into the source", LessonSheet.plain(FILM_SHEET) in LessonSheet.plain(slide.source))
            assertTrue("the words of the voice are beside the picture", FIRST !in slide.initialState && CourseNarration.read(slide, CourseSlideKind.EXPLANATION)!!.text == FIRST)
        }
    }

    @Test fun theVoiceTellsEachSlideAndAnswersTheGuess() {
        parts = ScriptedParts(sentenceMs = 6_000, pieceMs = 100)
        shell { scenario ->
            val voice = checkNotNull(fixture.model).slideVoice
            fun says(text: String) = robot.waitUntil(20_000) { parts.spoken.lastOrNull() == sentences(text).first() }
            fun times(text: String) = parts.spoken.count { it == sentences(text).first() }
            begin()
            shown()
            says(FIRST)
            next()
            says(GUESS)
            assertTrue("the next slide stops the voice", sounds.first().stopped && sentences(FIRST).last() !in parts.spoken)
            walk.pressable("before")
            says(WRONG)
            walk.pressable("after")
            says(RIGHT)
            assertEquals(1, times(GUESS))
            // An earlier slide that comes back is told again, also after a pause of the app.
            robot.click(robot.text(R.string.course_slide_previous))
            robot.waitUntil(20_000) { times(FIRST) == 2 }
            scenario.moveToState(Lifecycle.State.STARTED)
            robot.waitUntil { !voice.speaking && sounds.all { it.stopped } }
            scenario.moveToState(Lifecycle.State.RESUMED)
            robot.waitUntil(20_000) { times(FIRST) == 3 }
            robot.back()
            robot.waitUntil(20_000) { !voice.speaking && parts.closes.get() == parts.opens.get() }
        }
    }

    /** The voice invites to the touch, and what comes of it is told only after the touch, one time. */
    @Test fun theVoiceTellsWhatATouchDidAfterTheTouch() {
        parts = ScriptedParts(sentenceMs = 300, pieceMs = 100)
        outline = outline(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s1"), slide("EXAMPLE", "Снова каменный мост", "$ARCH#s2"))
        shell {
            begin()
            shown()
            next()
            robot.waitUntil(30_000) { parts.spoken.lastOrNull() == sentences(LAST).last() }
            SystemClock.sleep(1_500)
            assertTrue("nothing about the touch before it", sentences(AFTER).none { it in parts.spoken })
            for (most in listOf(true, false)) {
                walk.drag(LOAD_LABEL, most)
                robot.waitUntil(20_000) { parts.spoken.lastOrNull() == sentences(AFTER).last() }
                SystemClock.sleep(1_000)
            }
            assertEquals(1, parts.spoken.count { it == sentences(AFTER).first() })
        }
    }

    /** With a key of ElevenLabs, the preparation makes the sound of each text and each reply, and the player plays it with no call and no voice of the phone. */
    @Test fun theSoundOfTheCloudIsMadeWithTheCourse() {
        val asked = CopyOnWriteArrayList<String>()
        val server = mockwebserver3.MockWebServer().apply {
            dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): mockwebserver3.MockResponse {
                    asked += JSONObject(checkNotNull(request.body).utf8()).getString("text").replace("\u0301", "")
                    return mockwebserver3.MockResponse.Builder().body(okio.Buffer().apply { repeat(2_400) { writeShortLe(asked.size) } }).build()
                }
            }
            start()
        }
        server.use {
            speech = ElevenVoice(Endpoints { "http://127.0.0.1:${server.port}" })
            check(fixture.eleven.saveSearchKey("test-only-key").isSuccess)
            shell {
                play()
                assertEquals(listOf(FIRST, GUESS, RIGHT, WRONG, LAST, AFTER), asked.toList())
                assertTrue("the voice of the phone is quiet", parts.spoken.isEmpty() && parts.opens.get() == 0)
                assertEquals(listOf<Short>(1, 2, 3, 5, 6), sounds.filter { it.played.isNotEmpty() }.map { it.played.toSet().single() })
                val log = PreparationLog(fixture.context, checkNotNull(fixture.model).courseStore.databaseName).read(course().id)!!
                assertEquals(6, log.getInt(PreparationLog.ELEVEN_REQUESTS))
                assertTrue(log.getInt(PreparationLog.ELEVEN_CHARACTERS) > listOf(FIRST, GUESS, RIGHT, WRONG, LAST, AFTER).sumOf { it.length })
                assertTrue("test-only-key" !in log.toString())
            }
        }
    }

    @Test fun aMutedVoiceSaysNothingUntilItIsOn() {
        parts = ScriptedParts(sentenceMs = 6_000, pieceMs = 100)
        shell {
            begin()
            shown()
            robot.waitUntil(20_000) { parts.spoken.size == 1 }
            robot.click(robot.text(R.string.course_voice_off))
            robot.waitUntil { sounds.single().stopped }
            next()
            robot.waitFor("Что держит этот мост?")
            SystemClock.sleep(1_000)
            assertEquals(1, parts.spoken.size)
            robot.click(robot.text(R.string.course_voice_on))
            robot.waitUntil(20_000) { parts.spoken.last() == sentences(GUESS).first() }
        }
    }

    @Test fun aThemeWithNoMaterialTakesThePresentPath() {
        store.find = { StoreFixtures.found(it, miss = true) }
        outline = outline(slide("EXPLANATION", "Каменный мост"))
        robot.shell("logcat -c")
        shell {
            assertEquals("the store answered", emptyList<String>(), noticesOfThePlan(R.string.shell_course_start))
            robot.click(robot.text(R.string.shell_course_start))
            shown()
            assertTrue(store.finds.isNotEmpty())
            assertTrue(store.reads.isEmpty())
            assertFalse(outlines.first().turns.single().text.contains("SUBJECT#STEP"))
            assertTrue(content(course().outline.lessons.single().slides.single()).sources.isEmpty())
            assertEquals(1, robot.shell("logcat -d -s AlphyStore").lines().count { "course with no store material" in it })
        }
    }

    /** A course with no store has the sound of the cloud too. With an answer [code] that is no sound, the voice of the phone tells the lesson. */
    private fun cloudVoice(code: Int, test: (List<String>) -> Unit) {
        val asked = CopyOnWriteArrayList<String>()
        val server = mockwebserver3.MockWebServer().apply {
            dispatcher = object : mockwebserver3.Dispatcher() {
                override fun dispatch(request: mockwebserver3.RecordedRequest): mockwebserver3.MockResponse {
                    asked += JSONObject(checkNotNull(request.body).utf8()).getString("text").replace("\u0301", "")
                    return mockwebserver3.MockResponse.Builder().code(code).body(okio.Buffer().apply { repeat(2_400) { writeShortLe(6 + asked.size) } })
                        .headersDelay(1_500, java.util.concurrent.TimeUnit.MILLISECONDS).build()
                }
            }
            start()
        }
        server.use {
            speech = ElevenVoice(Endpoints { "http://127.0.0.1:${server.port}" })
            check(fixture.eleven.saveSearchKey("test-only-key").isSuccess)
            sayNext = LAST
            outline = outline(slide("EXPLANATION", "Каменный мост"), slide("EXAMPLE", "Вантовый мост"))
            shell(address = null) { start(); shown(); test(asked) }
        }
    }

    @Test fun theSoundOfTheCloudIsMadeForACourseWithNoStore() = cloudVoice(200) { asked ->
        robot.waitUntil { sounds.any { it.played.isNotEmpty() } }
        next()
        robot.waitUntil { sounds.count { it.played.isNotEmpty() } == 2 }
        assertTrue("the voice of the phone is quiet", parts.spoken.isEmpty() && parts.opens.get() == 0)
        assertEquals("each slide has its own sound, and waits for it", listOf<Short>(7, 8), sounds.filter { it.played.isNotEmpty() }.map { it.played.toSet().single() })
        assertEquals(listOf(FIRST, LAST), asked)
    }

    @Test fun withNoSoundOfTheCloudThePhoneTellsACourseWithNoStore() = cloudVoice(500) { asked ->
        robot.waitUntil { parts.spoken.isNotEmpty() }
        next()
        robot.waitUntil { sentences(LAST).first() in parts.spoken }
        assertEquals("two tries for the lesson", listOf(FIRST, FIRST), asked)
    }

    /** The voice of the phone reads only Russian. A slide in another language says so, and the hyphen of «well-known» is no text to read. */
    @Test fun aSlideThatTheVoiceOfThePhoneCannotReadSaysSo() {
        say = "A well-known stone bridge stands on two banks, and each stone presses on the next one."
        outline = outline(slide("EXPLANATION", "Каменный мост"), slide("EXAMPLE", "Вантовый мост"))
        shell(address = null) {
            start()
            shown()
            robot.waitFor(robot.text(R.string.course_voice_russian_only))
            assertTrue(parts.spoken.isEmpty() && parts.opens.get() == 0 && sounds.all { it.played.isEmpty() })
            next()
            robot.waitFor(robot.text(R.string.course_voice_russian_only))
        }
    }

    @Test fun aRussianSlideHasNoLineAboutTheVoice() {
        outline = outline(slide("EXPLANATION", "Каменный мост"))
        shell(address = null) {
            start()
            shown()
            robot.waitUntil { parts.spoken.isNotEmpty() }
            assertNull(robot.find(robot.text(R.string.course_voice_russian_only)))
        }
    }

    /** Asks for a course from the chat. Gives the lines about the store that its plan shows with the button [action]. */
    private fun noticesOfThePlan(action: Int): List<String> {
        robot.waitFor(robot.text(R.string.composer_label))
        robot.edit(robot.text(R.string.composer_label), REQUEST)
        robot.click(robot.text(R.string.composer_send))
        robot.waitFor(robot.text(action))
        return storeNotices()
    }
    private fun storeNotices() = listOf(R.string.shell_course_store_absent, R.string.shell_course_store_failed).map { robot.text(it) }.filter { robot.find(it) != null }

    /** The plan says that it has no store, also after a change of the plan, which asks no store. */
    @Test fun thePlanSaysThatNoStoreIsConnected() {
        outline = outline(slide("EXPLANATION", "Каменный мост"))
        shell(address = null) {
            assertEquals(listOf(robot.text(R.string.shell_course_store_absent)), noticesOfThePlan(R.string.shell_course_start))
            robot.edit(robot.text(R.string.composer_label), "Короче")
            robot.click(robot.text(R.string.composer_send))
            robot.waitUntil { outlines.size == 2 && robot.find(robot.text(R.string.shell_course_start))?.isEnabled == true }
            assertEquals(listOf(robot.text(R.string.shell_course_store_absent)), storeNotices())
        }
    }

    /** The searches of the store fail, as for a refused key or a store that is off. */
    @Test fun thePlanSaysThatTheStoreDidNotAnswer() {
        store.find = { null }
        outline = outline(slide("EXPLANATION", "Каменный мост"))
        shell { assertEquals(listOf(robot.text(R.string.shell_course_store_failed)), noticesOfThePlan(R.string.shell_course_start)) }
    }

    @Test fun aPlanFromTheStoreHasNoLineAboutIt() = shell {
        assertEquals(emptyList<String>(), noticesOfThePlan(R.string.course_prepare))
        assertTrue(store.reads.isNotEmpty())
    }

    /** The slide has no narration, as a slide of a course from before the voice: it is silent and has no control of the voice. */
    @Test fun withNoStoreAddressNothingReachesAStore() {
        told = false
        outline = outline(slide("EXPLANATION", "Каменный мост"))
        shell(address = null) {
            start()
            shown()
            assertEquals(0, store.requests)
            assertTrue(asked.isEmpty())
            assertNull(robot.find(robot.text(R.string.course_voice_off)))
            assertTrue(parts.spoken.isEmpty() && parts.opens.get() == 0)
            assertFalse(outlines.first().turns.single().text.contains("SUBJECT#STEP"))
        }
    }

    @Test fun aPlanWithAStepThatWasNotReadIsRefused() {
        for (sources in listOf(listOf("$ARCH#s404"), listOf(ARCH), emptyList())) {
            outline = outline(slide("EXPLANATION", "Каменный мост", "$ARCH#s1"), slide("EXAMPLE", "Другой мост", *sources.toTypedArray()))
            val service = service()
            val failure = runCatching { runBlocking { service.propose(SETUP) } }.exceptionOrNull()
            assertEquals("$sources", CourseOutlineError.INVALID_OUTPUT, (failure as? CourseOutlineException)?.reason)
        }
        shell {
            robot.edit(robot.text(R.string.composer_label), REQUEST)
            robot.click(robot.text(R.string.composer_send))
            robot.waitFor(robot.text(R.string.shell_course_plan_failed))
            assertTrue(checkNotNull(fixture.model).courseStore.courses().isEmpty())
        }
    }

    /** A change of a saved course reads the subjects of its plan again. A kept slide keeps its steps, and a new slide names steps that were read. */
    @Test fun aChangeOfTheCourseStaysOnItsMaterial() = runBlocking {
        val db = "${fixture.store.databaseName}-courses.db"
        CourseStore(fixture.context, db).use { courses ->
            val service = service(courses)
            val course = service.create(service.propose(SETUP))
            assertEquals(course, courses.course(course.id))
            store.finds.clear(); store.reads.clear()
            outline = JSONObject().put("lessons", JSONArray().put(JSONObject().put("id", 1).put("title", "Урок").put("slides", JSONArray()
                .put(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s3").put("id", 1))
                .put(slide("EXAMPLE", "Тросы тянут мост вверх", "$CABLE#s2"))))).toString()
            val changed = service.apply(service.proposeRefinement(course.id, course.revision, "Короче")).outline.lessons.single().slides
            assertEquals(listOf(listOf("$ARCH#s1"), listOf("$CABLE#s2")), changed.map { it.sources })
            assertTrue(store.finds.isEmpty())
            assertEquals(listOf(listOf(ARCH, CABLE)), store.reads.toList())
            // A person asks for another picture: the slide gets a new goal and route, and keeps its steps.
            store.contents = { StoreFixtures.contents(it, shown = mapOf(CABLE_PICTURE to "steps.svg")) }
            val saved = courses.course(course.id)!!
            outline = JSONObject().put("lessons", JSONArray().put(JSONObject().put("id", 1).put("title", "Урок").put("slides", JSONArray()
                .put(slide("EXPLANATION", "Каменный мост держит машину", "$ARCH#s1").put("id", 1))
                .put(slide("EXAMPLE", "Тросы тянут мост вверх", "$CABLE#s2").put("id", 2).visual("adapted", CABLE_PICTURE))))).toString()
            val redrawn = service.apply(service.proposeRefinement(course.id, saved.revision, "На слайде 2 покажи тросы крупнее")).outline.lessons.single().slides
            assertEquals(saved.outline.lessons.single().slides.map { it.id to it.sources }, redrawn.map { it.id to it.sources })
            assertEquals(listOf(CourseVisualRoute.DRAWN, CourseVisualRoute.ADAPTED), redrawn.map { it.visual?.route })
            assertEquals("the plan comes back as it was saved", redrawn, courses.course(course.id)!!.outline.lessons.single().slides)
            // The store does not answer: the plan is not changed without its material.
            store.contents = { null }
            val failure = runCatching { service.proposeRefinement(course.id, courses.course(course.id)!!.revision, "Длиннее") }.exceptionOrNull()
            assertEquals(CourseOutlineError.UNAVAILABLE, (failure as? CourseOutlineException)?.reason)
        }
    }

    private fun stages() {
        store.find = { query -> JSONObject(StoreFixtures.found(query)).apply { put("results", JSONArray().put(getJSONArray("results").getJSONObject(0).put("id", DECK))) }.toString() }
        store.course = StoreFixtures.course(listOf(ARCH), listOf(CABLE), listOf(DECK))
        store.contents = { StoreFixtures.contents(it, needs = mapOf(CABLE to listOf(ARCH), DECK to listOf(CABLE, "eng.bridges.absent")), ages = mapOf(DECK to 7), mistakes = mapOf(ARCH to GLUE)) }
    }

    private fun start() {
        robot.waitFor(robot.text(R.string.composer_label))
        robot.edit(robot.text(R.string.composer_label), REQUEST)
        robot.click(robot.text(R.string.composer_send))
        robot.waitFor(robot.text(R.string.shell_course_start))
        robot.click(robot.text(R.string.shell_course_start))
    }

    private fun state() = checkNotNull(fixture.model).courseWork.values.singleOrNull()

    /** Asks for the course and starts its preparation. */
    private fun ask() {
        robot.waitFor(robot.text(R.string.composer_label))
        robot.edit(robot.text(R.string.composer_label), REQUEST)
        robot.click(robot.text(R.string.composer_send))
        robot.waitFor(robot.text(R.string.course_prepare))
        robot.click(robot.text(R.string.course_prepare))
        robot.waitUntil { state() != null }
    }

    private fun begin() {
        ask()
        robot.waitUntil(120_000) { state()?.state == CoursePrepared.State.READY }
        open()
    }

    private fun open() {
        robot.waitFor(robot.text(R.string.course_begin))
        robot.click(robot.text(R.string.course_begin))
    }

    private fun shown() = robot.waitUntil(60_000) { robot.find(CANVAS)?.isVisibleToUser == true }

    private fun next() {
        // At the end of a lesson, the button names the next one.
        val labels = listOf(robot.text(R.string.course_next)) + (2..4).map { robot.text(R.string.course_next_lesson, it) }
        robot.waitUntil(60_000) { labels.any { robot.find(it)?.isEnabled == true } }
        robot.click(labels.first { robot.find(it) != null })
    }

    private fun content(plan: CourseSlidePlan) = checkNotNull(checkNotNull(fixture.model).courseStore.slide(course().id, plan.id)).content

    /** One child, one adult, and one place for a lesson. The people of the first lesson stay, and an answer of no use leaves the place that was there. */
    @Test fun aLessonHasOnePlaceAndTheCourseHasTheSamePeople() = runBlocking {
        val answers = ArrayDeque(listOf("Не знаю", FILM_SHEET, FILM_SHEET.replace("red", "green").replace("steel", "brass").replace("house", "tree"), "{}", """{"place":[["rocket",1,2]]}""", "{}"))
        val asked = mutableListOf<String>()
        val writer = LessonWriter({ 4..6 }) { prompt, _, _ -> asked += prompt; answers.removeFirst() }
        val told = LessonScript.parse(JSONObject(script("Context:\n" + JSONObject().put("lesson", 1).put("plan", JSONArray(listOf(JSONObject().put("kind", "EXPLANATION")))))), listOf(CourseSlideKind.EXPLANATION))
        val first = writer.sheet(told, null, null, "key", CloudSession())
        assertEquals(LessonSheet.plain(FILM_SHEET), LessonSheet.plain(LessonSheet.forPainter(first, 0).toString()))
        assertTrue(SCENE in asked.first() && "Рисунок: " in asked.first())
        // A thing of parts can stand in the place, and the sheet has one state of the main thing for each picture. A painter gets the state of its own picture.
        val whole = LessonSheet.parse(JSONObject(FILM_SHEET).apply {
            getJSONArray("place").put(JSONArray("""["thing",[{"shape":"box","x":-60,"y":-90,"w":120,"h":90,"ink":"wood"}],{"at":[200,430]}]"""))
            getJSONObject("main").put("states", JSONArray(listOf("it stands before the bridge", "it is over the bridge")))
        }, null)
        assertEquals("it is over the bridge", LessonSheet.state(whole, 1))
        assertEquals("", LessonSheet.state(whole, 2))
        assertTrue("states" !in LessonSheet.forPainter(whole, 0).toString() && "\"thing\"" in LessonSheet.forPainter(whole, 0).toString())
        // A lesson can go to a second place. Each painter gets the place of its own picture, and the next lesson reads all places of the course.
        val walk = LessonSheet.parse(JSONObject(FILM_SHEET).put("other", JSONArray("""[["land",430,{"ink":"wood","floor":"wood","deck":100}]]""")).put("at", JSONArray(listOf("place", "other"))), whole)
        assertEquals(listOf(452, 430, 452), listOf(0, 1, 2).map { LessonSheet.forPainter(walk, it).getJSONArray("place").getJSONArray(0).getInt(1) })
        assertEquals(setOf("place", "child", "adult", "main"), LessonSheet.forPainter(walk, 1).keys().asSequence().toSet())
        assertEquals("the place with the thing, the first place, and the second one", 3, walk.getJSONArray("places").length())
        // What breaks the look of a lesson comes back: a crown of wood, a child with grey hair, and states that are not those of the pictures.
        for (change in listOf<(JSONObject) -> Unit>({ it.getJSONArray("place").put(JSONArray("""["tree",240,424,300,{"ink":"wood"}]""")) }, { it.getJSONObject("child").put("hairInk", "ivory") }, { it.getJSONArray("place").put(JSONArray("""["thing",[{"shape":"box","x":1,"y":1,"w":9}],{"at":[200,430]}]""")) },
            { it.getJSONObject("main").put("states", JSONArray(listOf("one"))) }, { it.getJSONObject("main").put("call", JSONArray("""["tree",240,424,300,{"to":["amber","steel"]}]""")) }))
            assertTrue(runCatching { LessonSheet.parse(JSONObject(FILM_SHEET).also(change), null, 2) }.isFailure)
        LessonSheet.parse(JSONObject(FILM_SHEET).apply { getJSONObject("main").put("call", JSONArray("""["tree",240,424,300,{"to":["amber","red"]}]""")).put("states", JSONArray(listOf("a", "b"))) }, null, 2)
        val second = writer.sheet(told, first, null, "key", CloudSession())
        assertTrue("red" in second.getJSONObject("child").toString() && "steel" in second.getJSONObject("adult").toString() && "tree" in second.getJSONArray("place").toString())
        assertTrue("the places of the course", asked[2].substringAfter("Input:").let { "\"places\"" in it && "house" in it })
        assertEquals(second.toString(), writer.sheet(told, second, null, "key", CloudSession()).toString())
        assertEquals(6, asked.size)
        assertTrue("the reason goes back", "The host refuses it" in asked.last())
    }

    private fun service(courses: CourseStore = CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db"), answer: (String) -> String = { outline }): CourseOutlineService {
        val client = client()
        return CourseOutlineService(courses, CourseMaterial({ client }, { 5 }), { 4..6 }) { if (SEARCH in it.prompt || it.prompt.startsWith(CHAIN) || it.prompt.startsWith(PLAN_READER) || it.prompt.startsWith(WHY_READER)) "Не знаю" else answer(it.prompt) }
    }
    private fun client() = ContentStoreClient(store.base, File(fixture.context.cacheDir, "store-course"))

    private companion object {
        const val REQUEST = "Сделай урок про каменный и вантовый мост"
        const val TOPIC = "Каменный и вантовый мост"
        const val CANVAS = "Мост. "
        const val SEARCH = "{\"queries\":["
        val DECK_STEP = StoreFixtures.DECK_STEPS[0]
        fun queries(vararg queries: String) = JSONObject().put("queries", JSONArray(queries)).toString()
        fun found(vararg subjects: String): String = JSONObject(StoreFixtures.found("мост")).apply {
            val one = getJSONArray("results").getJSONObject(0).toString()
            put("results", JSONArray(subjects.map { JSONObject(one).put("id", it) }))
        }.toString()
        const val PROOF = "You are the proofreader of a whole course"
        const val ONLY_FAULTS = "Say there: "
        const val WRITER = "You explain how things work."
        const val READER = "You are the last reader of a lesson"
        const val PLAN_READER = "You read the plan of a course"
        const val WHY_READER = "You ask why like the listener"
        const val PEOPLE = "You look at pictures of a store"
        const val SCENE = "Река и старый каменный мост. Водитель Пётр в синей кепке."
        const val HEARD = "{\"question\":\"Что держит мост?\",\"answer\":\"Поэтому мост стоит крепко и не падает в воду.\",\"weakest\":\"\",\"faults\":[]}"
        /** Fills a text up to the length of a slide in a full lesson. */
        const val FULL = " Мы стоим на берегу и слушаем, как внизу шумит вода. Ветер гонит по ней мелкие волны, а мы держимся за перила."
        fun lessonContext(prompt: String) = JSONObject(prompt.substringAfter("Context:\n").substringBefore("\n\nYour last version:"))
        fun scripted(text: String, words: String, touch: String = "") = JSONObject().put("text", text).put("words", words).put("picture", "Рисунок: $words").put("shows", JSONArray(listOf("мост"))).put("touch", touch).put("after", if (touch.isEmpty()) "" else AFTER)
        const val CHAIN = "You find the explanation that a course gives"
        const val TOUCH_READER = "You check what one touch"
        const val SHEET = "You fix the place of one lesson"
        const val FILM_SHEET = """{"place":[["land",452,{"ink":"graphite","floor":"steel","deck":100}],["house",620,380,140]],"child":{"hair":"short","skin":"fair","top":"red","legs":"graphite","hairInk":"wood"},"adult":{"hair":"short","skin":"fair","top":"steel","legs":"graphite","hairInk":"ivory"},"main":{"what":"a car","call":null,"changes":"it drives over the bridge"}}"""
        const val LOOK = "finish: REVIEW"
        const val JUDGE = "You look at one picture"
        const val OWN = "Трос не рвётся, потому что он свит из многих проволок"
        const val GLUE = "Думает, что камни держит клей."
        fun JSONObject.drawing(text: String): JSONObject = apply { getJSONObject("visual").put("drawing", text) }
        const val LINE = "Почему мост из камней не падает"
        const val FIRST = "Машина едет по каменному мосту. Внизу бежит вода, и мост стоит только на двух берегах. Каждый камень давит на соседа, и вместе они крепко держатся. А есть мост совсем без камней внизу?"
        const val BETTER = "По старому каменному мосту едет машина, а внизу бежит вода. Мост держится только за берега, и никто его не подпирает. А камни не падают, потому что упираются друг в друга. Но бывает мост и без камней?"
        const val GUESS = "Вот другой мост, и под ним ничего нет. Он длинный, а посередине стоят только высокие столбы. По нему тоже едут большие и тяжёлые машины, и он не падает. Как ты думаешь, что держит этот мост?"
        const val AFTER = "Вот это груз! Мост только скрипнул, а грузовик всё равно проехал на другой берег."
        const val RIGHT = "Да, его держат тросы. Они тянут мост вверх."
        const val WRONG = "Камней под ним нет. Этот мост держат тросы."
        const val LAST = "Снова каменный мост, и по нему едет большой тяжёлый грузовик. Камни давят друг на друга ещё сильнее. Поэтому мост стоит крепко и не падает в воду. Подвинь груз и посмотри, что будет."
        fun sentences(text: String) = SileroText.sentences(text, words = false)
        val SETUP = CourseSetup(TOPIC, "Подстроится", REQUEST)

        fun slide(kind: String, goal: String, vararg sources: String): JSONObject = JSONObject().put("id", JSONObject.NULL).put("kind", kind).put("goal", goal)
            .apply { if (sources.isNotEmpty()) put("sources", JSONArray(sources)) }
        fun JSONObject.visual(route: String, vararg views: String): JSONObject = put("visual", JSONObject().put("route", route).put("views", JSONArray(views)))
        /** The slide with its narration, and with the replies to an answer when it has them. */
        fun JSONObject.telling(text: String, correct: String? = null, wrong: String? = null): JSONObject = apply {
            getJSONObject("stateSchema").put(NARRATION_FIELD, "string")
            getJSONObject("initialState").put(NARRATION_FIELD, JSONObject().put("text", text).put("correct", correct).put("wrong", wrong).toString())
        }
        fun outline(vararg slides: JSONObject) = lessons(slides.toList())
        fun lessons(vararg lessons: List<JSONObject>) = JSONObject().put("lessons", JSONArray(lessons.mapIndexed { index, slides ->
            JSONObject().put("id", JSONObject.NULL).put("title", if (index == 0) "Урок" else "Урок ${index + 1}").put("slides", JSONArray(slides))
        })).toString()
    }
}

internal const val LOAD_LABEL = "Груз"

/** A slide that a model could write (its source gives back only the state fields that it knows): short words, a canvas with a car that moves over the bridge by itself, and with [touch] a slider. */
internal fun drawing(touch: Boolean, words: String): JSONObject = JSONObject("""
    {"title":"Мост","description":"Мост держит машину","language":"ru",
    "stateSchema":{"load":"number","t":"number"},"initialState":{"load":2,"t":0},
    "surfaces":[{"id":"picture","width":800,"height":600,"style":"flat"}],
    "ui":{"type":"column","children":[{"type":"text","text":"Машина едет по мосту.","style":{"emphasis":"headline"}},
      {"type":"canvas","text":"Мост","surfaces":["picture"]}]},
    "source":""}
""".trimIndent().replace("Машина едет по мосту.", words)).also { slide ->
    slide.put("source", """const beginAtTheBridge=0,s=input.state,SHEET={};if(input.event.type==='liveInput')s.load=input.event.value;const f=Film(input,SHEET);f.place();
        f.thing([{shape:'box',x:-60,y:-60,w:120,h:40,round:12,ink:'amber'},{shape:'oval',x:-32,y:-14,w:28,h:28,ink:'graphite'},{shape:'oval',x:32,y:-14,w:28,h:28,ink:'graphite'}],{at:[180+f.loop(8)*50,440],scale:1+s.load*.15});return f.done();""")
    if (touch) slide.getJSONObject("ui").getJSONArray("children").put(JSONObject().put("type", "slider").put("text", LOAD_LABEL).put("bind", "load")
        .put("action", "load_edit").put("inputMode", "live").put("min", 1).put("max", 10).put("step", 1))
}
