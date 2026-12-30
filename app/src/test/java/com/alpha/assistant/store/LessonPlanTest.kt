package com.alpha.assistant.store

import com.alpha.assistant.store.LessonFixtures.BIRDS
import com.alpha.assistant.store.LessonFixtures.material
import com.alpha.assistant.store.LessonFixtures.step
import com.alpha.assistant.store.LessonFixtures.text
import com.alpha.assistant.store.LessonFixtures.with
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The form of a made lesson and each check of the host on it, against the material that the agent read. */
class LessonPlanTest {
    private val lesson get() = LessonFixtures.lesson
    private fun faults(json: JsonObject, language: String = "ru") = LessonCheck.faults(checkNotNull(LessonPlan.parse(json)), material, language, 4..6)
    /** Exactly one fault, and it holds each of [words]. */
    private fun fault(json: JsonObject, vararg words: String) {
        val found = faults(json)
        assertEquals(found.toString(), 1, found.size)
        words.forEach { assertTrue(found.single(), it in found.single()) }
    }
    private fun bet(name: String, value: kotlinx.serialization.json.JsonElement) = lesson.with("bet", lesson.getValue("bet").jsonObject.with(name, value))

    @Test fun aLessonByTheInstructionsPasses() {
        val plan = checkNotNull(LessonPlan.parse(lesson))
        assertEquals(emptyList<String>(), LessonCheck.faults(plan, material, "ru", 4..6))
        assertEquals(10, plan.steps.size)
        assertEquals(BIRDS to "s1", plan.steps[0].subject to plan.steps[0].step)
        assertNull(plan.steps[5].source)
        assertTrue("${plan.seconds} s", plan.seconds in 120..180)
    }

    @Test fun aLessonComesBackFromItsJson() {
        val plan = checkNotNull(LessonPlan.parse(lesson))
        assertEquals(plan, LessonPlan.parse(Json.parseToJsonElement(plan.json().toString()).jsonObject))
        val plain = checkNotNull(LessonPlan.parse(lesson.with("bet", JsonNull)))
        assertNull(plain.bet)
        assertEquals(plain, LessonPlan.parse(plain.json()))
    }

    @Test fun anotherFormIsNoLesson() {
        assertNull(LessonPlan.parse(JsonObject(lesson - "steps")))
        assertNull(LessonPlan.parse(step(1, "say", JsonPrimitive(5))))
        assertNull(LessonPlan.parse(bet("after", text("three"))))
    }

    @Test fun theCountOfSteps() {
        val steps = lesson.getValue("steps").jsonArray
        assertTrue(faults(lesson.with("steps", JsonArray(steps.take(5))).with("bet", JsonNull)).any { "5 steps" in it })
        assertTrue(faults(lesson.with("steps", JsonArray(steps + steps.take(3)))).any { "13 steps" in it })
    }

    @Test fun aSourceIsAStepThatTheAgentRead() {
        fault(step(2, "source", text("$BIRDS#s7")), "step 2", "$BIRDS#s7")
        fault(step(2, "source", text("other.subject#s1")), "step 2", "other.subject#s1")
    }

    @Test fun aBridgeIsShortAndHasNoNumberAndNoCard() {
        val long = "А что же наш воробей? " + "Он сидит на ветке и смотрит вниз. ".repeat(5)
        assertTrue(faults(step(6, "say", text(long))).any { "step 6" in it && "160" in it && "${long.trim().length}" in it })
        fault(step(6, "say", text("А воробей остался. Он весит 30 граммов.")), "step 6", "30")
        fault(step(6, "cards", JsonArray(listOf(text("f1")))), "step 6", "cards")
    }

    @Test fun mostStepsHaveASource() {
        var json = lesson
        listOf(3, 4, 9, 10).forEach { n -> json = json.with("steps", JsonArray(json.getValue("steps").jsonArray.mapIndexed { index, one ->
            if (index == n - 1) one.jsonObject.with("source", JsonNull).with("cards", JsonArray(emptyList())) else one })) }
        assertTrue(faults(json).any { "5 steps have no source" in it })
    }

    @Test fun aNumberStandsInTheMaterialOfItsSubject() = fault(step(5, "say", text("Они летят туда, где тепло. Дорога очень длинная. " +
        "Они летят над полями, над горами и даже над морем. Они спят, просыпаются и снова летят. Весь путь длится около 70 дней.")), "step 5", "70")

    @Test fun aViewBelongsToASubjectThatTheAgentRead() = fault(step(4, "view", text("v.other")), "step 4", "v.other")

    @Test fun aCardBelongsToTheSubjectOfTheStep() = fault(step(7, "cards", JsonArray(listOf(text("f3")))), "step 7", "f3")

    @Test fun theLengthIsInsideTheAim() {
        var json = lesson
        (7..10).forEach { n -> json = json.with("steps", JsonArray(json.getValue("steps").jsonArray.mapIndexed { index, one ->
            if (index == n - 1) one.jsonObject.with("say", text("Воробей сидит.")) else one })) }
        fault(json, "characters", "1680")
    }

    @Test fun theOpeningIsNoAnnouncement() {
        listOf("Сегодня мы узнаем, куда улетают птицы. ", "Привет! ", "Этот урок про ласточек. ", "Давай поговорим о птицах. ").forEach { start ->
            fault(step(1, "say", text(start + "Утром на проводе сидело много ласточек. А вечером провод стал пустым.  Рядом на ветке остался один воробей.")), "step 1", "announce")
        }
    }

    /** The one telling of the store comes with its band, and the goals are those of its ages. A subject with no notes has none. */
    @Test fun theModelReadsTheWholeNotesOfASubject() {
        fun notes(brief: Boolean) = LessonFixtures.material.subject(BIRDS)!!.notes(brief).let { it.getValue("notes").jsonPrimitive.content to it.getValue("mistakes").toString() }
        fun telling(brief: Boolean) = """
            Goal at age 4-6: Называет причину.
            Idea for age 4-6: Стол опустел
            Hook: Куда все делись?
            Order of the telling: Провод. | Мошки.
            Comparison or story: Как пустая столовая
            Game: Мошка и ласточка.
            Questions: Кто на ветке?
            Check task: Почему улетели? Expect: Нет мошек.
            About these ways to tell: Сравнения придуманы.
        """.trimIndent().lines().filterNot { brief && (it.startsWith("Game") || it.startsWith("Questions")) }.joinToString("\n")
        val mistakes = """[{"mistake":"Птицы улетают только от холода","do":"Сказать про еду"}]"""
        assertEquals("Summary: Ласточки едят насекомых. Осенью их нет. Весной ласточки возвращаются.\n${telling(false)}\nFor the adult: Посмотрите на провода вместе." to mistakes, notes(false))
        // The plan of a course reads many subjects, so each gives the first paragraph of its summary, no game or question, and no note for the adult.
        assertEquals("Summary: Ласточки едят насекомых. Осенью их нет.\n${telling(true)}" to mistakes, notes(true))
        assertTrue("Весной ласточки возвращаются.\\nGoal" in LessonFixtures.material.json().toString())
        assertEquals("", LessonFixtures.material.subject(LessonFixtures.WINTER)!!.notes(false).getValue("notes").jsonPrimitive.content)
    }

    @Test fun noStepEndsWithAControlQuestion() {
        fault(step(8, "say", text("Ласточка ловит еду в воздухе, и осенью эта еда пропадает. Воробей собирает еду на земле, и она остаётся. Так почему улетела ласточка?")), "step 8", "question")
        fault(step(10, "say", text("И однажды утром на проводе снова станет тесно и шумно. А воробей будет сидеть рядом. Запомни, что ласточка улетает из-за еды.")), "step 10", "Запомни")
    }

    @Test fun aSentenceForASmallChildIsShort() = fault(step(4, "say", text("Поэтому ласточки собираются на проводе в большую стаю, ждут друг друга, шумят, машут крыльями, " +
        "а потом вся стая сразу поднимается в небо и летит далеко над полями.")), "step 4", "words")

    @Test fun eachSentenceIsInTheLanguageOfTheLesson() = fault(step(4, "say", text("Поэтому ласточки собираются в большую стаю. The flock leaves the wire together. А потом они сразу поднимаются в небо.")), "step 4", "Russian")

    @Test fun aBetHasOneRightOption() {
        val options = lesson.getValue("bet").jsonObject.getValue("options").jsonArray
        fun all(right: Boolean) = bet("options", JsonArray(options.map { it.jsonObject.with("right", JsonPrimitive(right)) }))
        fault(all(true), "bet", "3 right")
        fault(all(false), "bet", "0 right")
        fault(bet("options", JsonArray(options.take(1))), "bet", "1 option")
    }

    @Test fun aBetStandsBetweenTwoSteps() {
        fault(bet("after", JsonPrimitive(10)), "bet", "after")
        fault(bet("after", JsonPrimitive(0)), "bet", "after")
    }

    /** The spoken question of the bet names its options, and an answer finds its option by its words. A question with no known answer finds none. */
    @Test fun anAnswerFindsItsOption() {
        val bet = checkNotNull(checkNotNull(LessonPlan.parse(lesson)).bet)
        assertEquals("Как ты думаешь, что теперь сделает ласточка? Полетит искать мошек, уснёт до весны или станет есть снег?", bet.spoken("ru"))
        assertEquals("Уснёт до весны", bet.chosen("она уснет до весны")?.text)
        assertEquals("Полетит искать мошек", bet.chosen("Наверное, мошек искать")?.text)
        assertNull(bet.chosen("не знаю"))
    }

    @Test fun theContentsOfTwoReadsAreOneMaterial() {
        val one = LessonMaterial.parse("""{"subjects":[{"id":"$BIRDS","title":"t","line":"l","steps":[{"id":"s9","idea":"i","text":"Новый шаг.","cards":[],"show":null}],"cards":[],"views":[]}]}""")
        val both = material + one
        assertEquals(2, both.subjects.size)
        assertEquals(listOf("s1", "s2", "s3", "s9"), both.subjects.first().steps.map { it.id })
    }
}
