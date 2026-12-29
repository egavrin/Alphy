package com.alpha.assistant.courses

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.voice.ElevenChoice
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.SileroAccentor
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The sound of a course that is made at its preparation, against a local server in place of ElevenLabs. */
class CourseVoiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val directory = File(context.cacheDir, "course-voice-test")
    private val sounds = CourseSounds(directory)
    private val bodies = CopyOnWriteArrayList<JSONObject>()
    @Volatile private var code = 200
    private val closed = CountDownLatch(1)
    private val server = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                bodies += JSONObject(checkNotNull(request.body).utf8())
                if (code == HANGS) { closed.await(); return MockResponse.Builder().code(500).build() }
                return if (code == 200) MockResponse.Builder().body(Buffer().apply { repeat(3) { writeShortLe(it - 1) } }).build() else MockResponse.Builder().code(code).build()
            }
        }
        start()
    }
    private var choice: ElevenChoice? = ElevenChoice("test-key", "voice1")
    private val voice = CourseVoice(sounds, { choice }, ElevenVoice(Endpoints { "http://127.0.0.1:${server.port}" })) { SileroAccentor(context.assets) }

    private val log = PreparationLog(context, "course-voice-test")
    private val slides = SlideSounds(voice, log, textMs = 700)

    @After fun close() { closed.countDown(); server.close(); directory.deleteRecursively(); context.deleteSharedPreferences("course-preparation-course-voice-test") }

    /** Makes the sounds of a slide of the course «one» that is made during its play. */
    private fun slide(text: String, correct: String? = null, wrong: String? = null, lesson: String = "lesson1") = runBlocking {
        val kind = if (correct == null) CourseSlideKind.EXPLANATION else CourseSlideKind.CHOICE
        val definition = lessonSlide(kind).apply {
            put("formatVersion", 3).put("capabilities", JSONArray()).remove("language")
            getJSONObject("stateSchema").put(NARRATION_FIELD, "string")
            getJSONObject("initialState").put(NARRATION_FIELD, JSONObject().put("text", text).put("correct", correct).put("wrong", wrong).toString())
        }
        slides.make("one", CourseStep(lesson, "Урок", CourseSlidePlan("slide", kind, "Мост")), CourseSlideContent(definition.toString(), "{}", "{}"))
    }
    private fun said() = bodies.map { it.getString("text").replace("\u0301", "") }

    @Test fun aSlideOfThePlayGetsTheSoundOfItsTextAndItsReplies() {
        slide("Что держит мост?", "Да, тросы.", "Нет, тросы.")
        assertEquals(listOf("Что держит мост?", "Да, тросы.", "Нет, тросы."), said())
        assertTrue(said().all { sounds.has("one", it) })
        assertEquals(3, checkNotNull(log.read("one")).getInt(PreparationLog.ELEVEN_REQUESTS))
        assertEquals("ru", bodies.last().getString("language_code"))
        // The letters do not tell a language other than Russian, so none is named.
        slide("El viejo puente es de piedra.")
        assertFalse(bodies.last().has("language_code"))
    }

    @Test fun withNoChoiceASlideOfThePlaySendsNothing() {
        choice = null
        slide("Мост стоит.")
        assertTrue(bodies.isEmpty())
        assertNull(log.read("one"))
        // The person can add the key in the middle of a lesson.
        choice = ElevenChoice("test-key", "voice1")
        slide("Мост стоит.")
        assertEquals(1, bodies.size)
    }

    /** The budget is the one of the whole course, so the slides count together. */
    @Test fun theBudgetOfTheCourseStopsTheRequestsOfItsSlides() {
        log.change("one") { put(PreparationLog.ELEVEN_CHARACTERS, CoursePreparation.ELEVEN_COURSE - 20) }
        slide("The old crow sat.")
        slide("The hedgehog slept.", lesson = "lesson2")
        assertEquals(listOf("The old crow sat."), said())
    }

    /** Two failures, and then the lesson keeps the voice of the phone, with no request and no wait. The next lesson tries again. */
    @Test fun afterAFailureTheLessonKeepsTheVoiceOfThePhone() {
        code = 500
        slide("Мост стоит.")
        code = 200
        slide("Вода течёт.")
        assertEquals(listOf("Мост стоит.", "Мост стоит."), said())
        slide("Вода течёт.", lesson = "lesson2")
        assertTrue(sounds.has("one", "Вода течёт."))
    }

    /** A server that does not answer holds the slide for the limit only. The characters that left the phone count. */
    @Test fun aSlowAnswerHoldsTheSlideForTheLimitOnly() {
        code = HANGS
        val from = SystemClock.elapsedRealtime()
        slide("The old crow sat.")
        assertTrue(SystemClock.elapsedRealtime() - from < 5_000)
        slide("The hedgehog slept.")
        assertEquals(1, bodies.size)
        assertEquals(17, checkNotNull(log.read("one")).getInt(PreparationLog.ELEVEN_CHARACTERS))
        assertFalse(sounds.has("one", "The old crow sat."))
    }

    private companion object { const val HANGS = 0 }

    private fun make(texts: List<String>, room: Int = 40_000, language: String = "ru", course: String = "one") = runBlocking { voice.make(course, texts, language, room) }

    @Test fun eachTextIsMadeOnceWithTheStressOfItsWords() {
        val texts = listOf("Старая ворона сидит на ветке, а ёж спит.", "Вот и всё.")
        assertEquals(2, make(texts).requests)
        assertEquals(texts, bodies.map { it.getString("text").replace("\u0301", "") })
        val words = bodies.first().getString("text").split(" ")
        assertEquals(listOf("Ста\u0301рая", "воро\u0301на", "сиди\u0301т", "на", "ве\u0301тке,", "а", "ёж", "спит."), words)
        assertTrue(bodies.all { it.getString("model_id") == "eleven_v4" && it.getString("language_code") == "ru" })
        assertArrayEquals(shortArrayOf(-1, 0, 1), checkNotNull(sounds.read("one", texts[0])))
        // A second run makes nothing, and a changed text gets its own sound.
        assertEquals(0, make(texts).requests)
        assertNull(sounds.read("one", "Другой текст."))
        assertEquals(1, make(texts + "Другой текст.").requests)
        assertNull("another course has its own sounds", sounds.read("two", texts[0]))
        sounds.keepOnly(setOf("two"))
        assertNull(sounds.read("one", texts[0]))
    }

    @Test fun theRoomOfACourseIsALimit() {
        val made = make(listOf("The old crow sat.", "The hedgehog slept."), room = 20, language = "en")
        assertEquals(1 to 17, made.requests to made.characters)
        assertEquals("The old crow sat.", bodies.single().getString("text"))
    }

    /** With no key nothing leaves the phone. A failed call has one more try, and then the voice of the phone speaks for the rest. */
    @Test fun withNoKeyOrNoAnswerThereIsNoSound() {
        choice = null
        assertEquals(0, make(listOf("Раз.")).requests)
        assertTrue(bodies.isEmpty())
        choice = ElevenChoice("test-key", "voice1")
        code = 500
        assertEquals(2, make(listOf("Раз.", "Два.", "Три.")).requests)
        assertNull(sounds.read("one", "Раз."))
        assertFalse(File(directory, "one").listFiles().orEmpty().isNotEmpty())
    }
}
