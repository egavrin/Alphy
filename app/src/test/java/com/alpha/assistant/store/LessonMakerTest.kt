package com.alpha.assistant.store

import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.store.LessonFixtures.BIRDS
import com.alpha.assistant.store.LessonFixtures.WINTER
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The loop of the lesson agent with a scripted model and a scripted store: its calls, its caps, its one retry, and its honest miss. */
class LessonMakerTest {
    private val talks = ArrayList<List<CloudTurn>>()
    private val finds = ArrayList<Pair<String, List<String>>>()
    private val reads = ArrayList<List<String>>()
    private fun hit(query: String, miss: Boolean = false) = """{"query":"$query","miss":$miss,"results":[{"kind":"view","id":"v.wire","score":0.6,"file":{"name":"a.png","hash":"secret"}}]}"""
    private fun maker(vararg answers: String?, find: (String) -> String? = { hit(it) }, contents: (List<String>) -> String? = { LessonFixtures.CONTENTS }): LessonMaker {
        val left = answers.toMutableList()
        return LessonMaker({ talks += it; if (left.size > 1) left.removeAt(0) else left.single() }, { query, kinds -> finds += query to kinds; find(query) }, { reads += it; contents(it) })
    }
    private fun LessonMaker.run() = runBlocking { make("Сделай урок про ласточек", "Swallows", "ru", 4..6) }

    private val search = """{"calls":[{"tool":"store_find","query":"ласточки осенью"},{"tool":"store_find","query":"воробей зимой","kinds":["subject"]}]}"""
    private val read = """{"calls":[{"tool":"store_contents","ids":["$BIRDS","$WINTER"]}]}"""
    private val lesson = """{"lesson":${LessonFixtures.LESSON}}"""
    private val bad = """{"lesson":${LessonFixtures.LESSON.replace("v.flight", "v.none")}}"""

    @Test fun theAgentSearchesReadsAndMakesALesson() {
        val maker = maker(search, read, lesson)
        val made = maker.run() as LessonMaker.Made
        assertEquals("Куда пропали ласточки", made.plan.title)
        assertEquals(listOf(BIRDS, WINTER), made.material.subjects.map { it.id })
        assertEquals(listOf("ласточки осенью" to listOf("subject", "step", "view"), "воробей зимой" to listOf("subject")), finds)
        assertEquals(listOf(listOf(BIRDS, WINTER)), reads)
        assertEquals(3, maker.turns)
        assertTrue(talks[0].single().text.startsWith("REQUEST: Сделай урок про ласточек\nTHEME: Swallows"))
        // The model reads the results with no file data, and the source as a lesson names it.
        assertTrue(talks[1].last().text, "v.wire" in talks[1].last().text && "secret" !in talks[1].last().text)
        assertTrue(talks[2].last().text, "$BIRDS#s1" in talks[2].last().text && "licence" !in talks[2].last().text)
        assertTrue(talks[2].last().text.endsWith("Each spoken word is in Russian."))
    }

    @Test fun oneCallWithNoListStillRuns() {
        // A model can return the call itself, or one call where the list belongs.
        val maker = maker("""{"tool":"store_find","query":"ласточки осенью"}""", """{"calls":{"tool":"store_contents","ids":["$BIRDS","$WINTER"]}}""", lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertEquals(listOf("ласточки осенью"), finds.map { it.first })
        assertEquals(listOf(listOf(BIRDS, WINTER)), reads)
    }

    @Test fun twoObjectsInOneAnswerRunTheFirst() {
        // A live model wrote the calls and a miss in one answer, before it saw a result.
        val maker = maker(search + """{"miss":true}""", read, lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertEquals(2, finds.size)
    }

    @Test fun anAnswerOfAnotherFormDoesNotEndTheSearch() {
        val maker = maker("Конечно! Вот урок.", search, read, bad, lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertTrue(talks[1].last().text, "one JSON object" in talks[1].last().text)
        assertEquals(5, maker.turns)
    }

    @Test fun aPhoneWithNo3dGetsNoSceneViews() {
        val scenes = LessonFixtures.CONTENTS.replace(""""id":"v.wire","viewKind":"picture"""", """"id":"v.wire","viewKind":"scene"""")
        // The lesson of the fixture shows v.wire, so the host refuses it: the phone cannot show that view.
        val maker = LessonMaker({ talks += it; listOf(search, read, lesson).getOrElse(talks.size - 1) { lesson } }, { _, _ -> hit("q") }, { scenes }, scenes = false)
        assertTrue((maker.run() as LessonMaker.Failed).faults.any { "v.wire" in it })
        assertFalse(talks[2].last().text, "v.wire" in talks[2].last().text.substringAfter("RESULTS"))
    }

    @Test fun anAnswerOfAnotherFormIsKeptForTheLog() {
        val maker = maker("Конечно! Вот урок.")
        assertTrue(maker.run() is LessonMaker.Failed)
        // One new ask for the form, then the one retry of the lesson.
        assertEquals(List(3) { "Конечно! Вот урок." }, maker.strange)
    }

    @Test fun aLessonWithFaultsGetsOneRetryWithTheFaults() {
        val maker = maker(search, read, bad, lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertTrue(talks[3].last().text, "FAULTS" in talks[3].last().text && "v.none" in talks[3].last().text)
        assertEquals(1, maker.faults.size)
    }

    @Test fun aSecondFaultFails() {
        val maker = maker(search, read, bad)
        assertTrue((maker.run() as LessonMaker.Failed).faults.any { "v.none" in it })
        assertEquals(4, maker.turns)
    }

    @Test fun aStoreWithNoMaterialIsAMiss() {
        assertEquals(LessonMaker.Miss, maker(search, """{"miss":true}""", find = { hit(it, miss = true) }).run())
        // An invented lesson after a miss is a miss too, with no retry.
        val invented = maker(search, lesson, find = { hit(it, miss = true) })
        assertEquals(LessonMaker.Miss, invented.run())
        assertEquals(2, invented.turns)
    }

    @Test fun aLessonWithNoReadMaterialIsNotTaken() {
        val maker = maker(lesson, search, read, lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertTrue(talks[1].last().text, "store_find" in talks[1].last().text)
    }

    @Test fun aStoreOrAModelThatDoesNotAnswerFails() {
        assertTrue(maker(search, find = { null }).run() is LessonMaker.Failed)
        assertTrue(maker(read, contents = { "no json" }).run() is LessonMaker.Failed)
        assertTrue(maker(null).run() is LessonMaker.Failed)
        assertTrue(maker("""{"miss":true}""").run() is LessonMaker.Failed)
    }

    @Test fun theCallsAndTheTurnsHaveACap() {
        val many = """{"calls":[${List(9) { """{"tool":"store_find","query":"q$it"}""" }.joinToString()}]}"""
        val maker = maker(many)
        assertTrue(maker.run() is LessonMaker.Failed)
        assertEquals(LessonMaker.MAX_TURNS, maker.turns)
        assertTrue("${finds.size}", finds.size <= LessonMaker.MAX_CALLS)
        assertTrue(talks.last().last().text, "no calls left" in talks.last().last().text)
    }

    @Test fun anUnknownToolGetsAnError() {
        val maker = maker("""{"calls":[{"tool":"web_search","query":"x"}]}""", search, read, lesson)
        assertTrue(maker.run() is LessonMaker.Made)
        assertTrue("error" in talks[1].last().text)
        assertEquals(2, finds.size)
    }

    @Test fun theInstructionsFollowTheListenerAndTheLanguage() {
        val child = LessonMaker.instructions("ru", 4..6)
        assertTrue(child.startsWith(LessonMaker.MARK) && "a child of 4 to 6 years" in child && "in Russian" in child)
        assertFalse("Russian letters" in LessonMaker.instructions("en", null))
    }
}
