package com.alpha.assistant.next

import android.os.NetworkOnMainThreadException
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The parts of the next step with no model call (next-step plan P1, I1, C1 to C3, F1, D1, V3): the profile store, the idea call, the short list,
 * the decision, and the base with no path.
 */
class NextStepTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @After fun remove() { context.deleteDatabase(DB) }

    /** P1: the events stay after a close, a failed embedding keeps the event with no vector, and a new embedding model makes the vectors again. */
    @Test fun theProfileKeepsItsEventsAfterAReopen() = runBlocking {
        var fail = false
        val first = InterestProfile(context, DB, embed = { texts -> if (fail) error("no model") else texts.map { floatArrayOf(1f, 0f) } }, clock = { 1_000L })
        first.record(EventKind.QUESTION, " Почему небо голубое? ")
        first.record(EventKind.VIEW, "Небо", "world.weather.sky_blue_scene", seconds = 12)
        fail = true
        first.record(EventKind.REFUSED, "Музыка")
        first.close()
        val second = InterestProfile(context, DB, embed = { texts -> texts.map { floatArrayOf(1f, 0f) } })
        val kept = second.events(renew = false)
        assertEquals(listOf(EventKind.QUESTION to "Почему небо голубое?", EventKind.VIEW to "Небо", EventKind.REFUSED to "Музыка"), kept.map { it.kind to it.text })
        assertEquals(listOf(1_000L, 1_000L, 1_000L), kept.map { it.at })
        assertEquals("world.weather.sky_blue_scene" to 12, kept[1].ref to kept[1].seconds)
        assertEquals(listOf(true, true, false), kept.map { it.vector?.contentEquals(floatArrayOf(1f, 0f)) == true })
        // A read with renew gives the event with no vector its vector.
        assertTrue(second.events().all { it.vector?.contentEquals(floatArrayOf(1f, 0f)) == true })
        second.close()
        val newModel = InterestProfile(context, DB, embed = { texts -> texts.map { floatArrayOf(0f, 1f) } }, signature = "another model")
        assertTrue(newModel.events(renew = false).all { it.vector == null })
        assertTrue(newModel.events().all { it.vector?.contentEquals(floatArrayOf(0f, 1f)) == true })
        newModel.clear()
        assertEquals(emptyList<Event>(), newModel.events())
        newModel.close()
    }

    /**
     * I1: the default idea call leaves the main thread, where the view model starts it. The fixture key gets a refusal or no answer, and no
     * main-thread fault (the paid walk of the next-step job found this fault).
     */
    @Test fun theIdeaCallLeavesTheMainThread() = runBlocking(Dispatchers.Main) {
        val request = NextIdeas.request(listOf(CloudTurn("user", "Почему небо голубое?"), CloudTurn("assistant", "Из-за рассеяния света.")), null,
            emptyList(), emptyList())
        val failure = runCatching { NextIdeas.ask("alpha-test-only", request, CloudSession()) }.exceptionOrNull()
        assertFalse("$failure", failure is NetworkOnMainThreadException)
    }

    /**
     * I1, C3: the idea call gets the talk up to the latest question of the person (it starts when the turn ends, before the answer), the topic on
     * the stage, the interest lines, and the liked topics as plain lines that only hint at the taste, and nothing that marks what the base has.
     * F1: the app keeps at most three ideas in all, a liked topic at most once, each with each field, a short hint, and no answer words, and
     * refuses a question after an offer that was a question.
     */
    @Test fun theIdeaCallKnowsNoBaseAndKeepsOnlyAllowedIdeas() {
        val turns = listOf(CloudTurn("user", "Почему лист зелёный?", images = listOf("data:image/png;base64,AAAA")))
        val liked = listOf("Синяя рыбка с хвостом и плавниками", "Подсолнух растёт в поле")
        val request = NextIdeas.request(turns, "Лист под микроскопом", listOf("Interests: космос; вулканы", "Refused: музыка"), liked)
        assertEquals(listOf("user", "user"), request.turns.map { it.role })
        assertEquals(NextIdeas.TASK, request.turns.last().text)
        assertTrue(request.turns.all { it.images.isEmpty() })
        assertTrue(request.jsonObject && !request.search)
        val text = request.systemInstructions
        listOf("TOPIC_ON_THE_STAGE: Лист под микроскопом", "INTERESTS: космос; вулканы", "REFUSED: музыка",
            "LIKED_TOPICS: 1: Синяя рыбка с хвостом и плавниками; 2: Подсолнух растёт в поле", "It is a hint, not a question",
            "They only hint at the taste of the person", "never write a sentence only to reach a liked topic", "1 to 3 ideas in all",
            "you do not see that answer").forEach {
            assertTrue(it, it in text)
        }
        assertTrue(NextIdeas.instructions(null, emptyList()).let { "TOPIC_ON_THE_STAGE: none" in it && "INTERESTS: none" in it && "LIKED_TOPICS: none" in it })
        // The call does not know what Alphy has ready: no entry id of the base, and no word of readiness.
        val all = request.turns.joinToString { it.text } + text
        val ids = ContentBase.of(context.assets).entries.map { it.getString("id") }
        assertTrue(ids.size > 100)
        assertFalse(ids.filter { it in all }.toString(), ids.any { it in all })
        assertFalse(all, listOf("entry", "stored", "content base").any { it in all.lowercase() })

        val hint = "Кстати, у осени свой секрет: зелёный цвет уходит из листа, и видно другие краски."
        fun idea(topic: Any?, sentence: Any?, request: Any? = "Покажи осенний лист", liked: Int? = null) =
            JSONObject().put("topic", topic).put("sentence", sentence).put("request", request).apply { liked?.let { put("liked", it) } }
        val answer = JSONObject().put("ideas", JSONArray()
            .put(idea("осенний лист", hint))
            .put(idea("свет и лист", "А какой свет ловит лист?"))
            .put(idea("корни", "Скажи «да», и я покажу корни."))
            .put(idea("клетка", "x".repeat(NextIdeas.MAX_SENTENCE + 1)))
            .put(idea("", hint))
            .put(idea("устьица", hint, request = 5))
            .put(idea("пчёлы", "Пчёлы видят этот цвет иначе, и это можно показать."))
            .put(idea("рыбка", "А под водой тоже есть зелень, и рыбки в ней прячутся.", liked = 1))
            .put(idea("рыбка ещё раз", "Рыбки любят тень листьев.", liked = 1))
            .put(idea("чужое", "Это можно посмотреть.", liked = 3))
            .put(idea("осень", "Осенью лес меняет цвет, и это можно увидеть."))).toString()
        assertEquals(listOf("осенний лист" to 0, "свет и лист" to 0, "пчёлы" to 0), NextIdeas.parse(answer, liked = 2).map { it.topic to it.liked })
        // F1: after an offer that was a question, the question idea is left out, and the liked idea keeps its place in the answer.
        assertEquals(listOf("осенний лист" to 0, "пчёлы" to 0, "рыбка" to 1), NextIdeas.parse(answer, lastWasQuestion = true, liked = 2).map { it.topic to it.liked })
        // A liked topic counts once.
        val twice = JSONObject().put("ideas", JSONArray().put(idea("рыбка", hint, liked = 1)).put(idea("рыбка ещё раз", hint, liked = 1))).toString()
        assertEquals(listOf("рыбка"), NextIdeas.parse(twice, liked = 1).map { it.topic })
        // With no liked topics, a liked number is unknown.
        assertFalse(NextIdeas.parse(answer).any { it.liked > 0 })
        assertEquals(emptyList<NextIdeas.Idea>(), NextIdeas.parse("не JSON"))
        assertEquals(emptyList<NextIdeas.Idea>(), NextIdeas.parse(null))
        assertEquals(emptyList<NextIdeas.Idea>(), NextIdeas.parse("{\"ideas\": 3}"))
    }

    /**
     * C1, C2: the short list keeps at most five candidates and drops the entry on the stage, an offered topic or entry, and a seen view. The ids are
     * neutral and the order does not follow the source, so the decision input does not show which candidate is ready. C3: the liked topics are the
     * free interest entries with a line in the language of the talk. The offer text is the sentences of the ideas, with no text of the app.
     */
    @Test fun theShortListHidesItsSourcesAndKeepsTheRules() {
        val base = testContentBase()
        fun idea(topic: String, sentence: String) = NextIdeas.Idea(topic, sentence, "Покажи $topic")
        val ideas = listOf(
            idea("молекула хлорофилла", "Кстати, зелёный цвет листу даёт одна молекула, и её можно рассмотреть.") to null,
            idea("змей на ветру", "Змей держится на ветру, и это можно разобрать.") to KITE,
            idea("глобус", "Земля вертится, и её можно покрутить.") to GLOBE,
            idea("Маяк", "Маяк светит кораблям, и его свет можно увидеть.") to null,
            idea("солнце в небе", "Солнце за день проходит по небу целую дугу, и её можно проследить.") to SKY,
            idea("рыбка", "Рыбка дышит прямо в воде, и это можно увидеть.") to FISH,
            idea("подсолнух", "Подсолнух поворачивается за солнцем, и это видно.") to "test.plants.sunflower",
            idea("домик", "У домика красная крыша, и под ней есть чердак.") to "test.things.house",
            idea("корни", "Корни пьют воду из земли, и это можно показать.") to null,
        )
        val list = NextCandidates.build(ideas, stage = KITE, offered = setOf("маяк"), seen = setOf(GLOBE))
        assertEquals(listOf("c1", "c2", "c3", "c4", "c5"), list.map { it.id })
        assertEquals(setOf("молекула хлорофилла", "солнце в небе", "рыбка", "подсолнух", "домик"), list.map { it.topic }.toSet())
        assertEquals(list.sortedBy { it.sentence.hashCode() }, list)
        assertEquals("Покажи молекула хлорофилла", list.single { it.entry == null }.request)
        // An offered entry is no candidate either.
        assertFalse(NextCandidates.build(ideas, null, setOf(SKY), emptySet()).any { it.entry == SKY })
        // The decision input: neutral ids, topics, and sentences, with no entry and no source.
        val input = NextStepDecider.input("Почему змей летит?", "Ветер и змей", listOf("taken"), NextCandidates.lines(list))
        assertFalse(input, list.mapNotNull { it.entry }.any { it in input })
        assertFalse(input, listOf("ready", "entry", "idea", "source", "interest").any { it in input.lowercase() })
        list.forEach { assertTrue(input, "${it.id}: ${it.topic}. «${it.sentence}»" in input) }
        // C3: the liked topics, with no stage, offered, or seen entry, and no entry with no line in the language of the talk.
        val interest = listOf(KITE, FISH, FISH, "body.human.brain", GLOBE, "test.things.lighthouse", "test.plants.sunflower")
        assertEquals(listOf(FISH to "Синяя рыбка с хвостом и плавниками", "test.things.lighthouse" to "Маяк светит кораблям ночью"),
            NextCandidates.liked(base, interest, "ru", KITE, setOf("маяк"), setOf(GLOBE), count = 2))
        assertEquals(listOf("body.human.brain" to "the brain"), NextCandidates.liked(base, listOf("body.human.brain"), "en", null, emptySet(), emptySet(), 2))
        // The offer text is the sentences that the idea call wrote: one, or two in order.
        assertEquals(list[0].sentence, NextCandidates.sentence(list.take(1)))
        assertEquals("${list[0].sentence} ${list[1].sentence}", NextCandidates.sentence(list.take(2)))
        assertEquals(emptyList<Candidate>(), NextCandidates.build(emptyList(), null, emptySet(), emptySet()))
    }

    /** D1: the decision reads none, one, or two listed picks over the confidence floor, with two questions and the choices of the list and none. */
    @Test fun theDecisionReadsOnlyListedPicks() {
        val ids = listOf("c1", "c2", "c3")
        fun answer(name: String, choice: String, confidence: Double) = JSONObject().put("name", name).put("choice", choice).put("confidence", confidence)
        val first = NextStepDecider.FIRST
        val second = NextStepDecider.SECOND
        assertEquals(listOf("c2", "c3"), NextStepDecider.picks(listOf(answer(first, "c2", 0.8), answer(second, "c3", 0.7)), ids))
        assertEquals(listOf("c2"), NextStepDecider.picks(listOf(answer(first, "c2", 0.8), answer(second, "c3", 0.3)), ids))
        assertEquals(listOf("c2"), NextStepDecider.picks(listOf(answer(first, "c2", 0.8), answer(second, "c2", 0.9)), ids))
        assertEquals(emptyList<String>(), NextStepDecider.picks(listOf(answer(first, "c2", 0.4), answer(second, "c3", 0.9)), ids))
        assertEquals(emptyList<String>(), NextStepDecider.picks(listOf(answer(first, "c9", 0.9)), ids))
        assertEquals(emptyList<String>(), NextStepDecider.picks(listOf(answer(first, "none", 0.9)), ids))
        assertEquals(emptyList<String>(), NextStepDecider.picks(null, ids))
        val questions = NextStepDecider.questions(ids)
        assertEquals(listOf(first, second), List(questions.length()) { questions.getJSONObject(it).getString("name") })
        val choices = questions.getJSONObject(0).getJSONArray("choices")
        assertEquals(ids + "none", List(choices.length()) { choices.getJSONObject(it).getString("value") })
        val input = NextStepDecider.input(" Почему? ", null, emptyList(), listOf(NextStepDecider.Line("c1", "клетка", "Клетку можно рассмотреть.")))
        assertEquals("The person said: «Почему?»\nOn the stage: nothing\nThe last offers: none yet\nThe next steps:\nc1: клетка. «Клетку можно рассмотреть.»", input)
    }

    /** V3: the shipped base has no kind path and no entry with stops, crosses, a bridge, or a hook, and the scenes of the former paths stay. */
    @Test fun theBaseHasNoPath() {
        for (base in listOf(ContentBase.of(context.assets), testContentBase())) {
            assertEquals(emptyList<String>(), base.entries.filter { entry ->
                entry.optString("kind") == "path" || listOf("stops", "crosses", "bridge", "hook").any(entry::has)
            }.map { it.getString("id") })
        }
        val shipped = ContentBase.of(context.assets)
        for (id in listOf("space.sky.milky_way_scene", "space.scenes.solar_system", "world.plants.leaf_cell_scene", "chem.molecules.heme_scene")) {
            assertEquals(id, "scene", shipped.entry(id)?.optString("kind"))
        }
    }

    private companion object {
        const val DB = "next-step-test.db"
        const val KITE = "test.screens.kite_wind"
        const val SKY = "test.screens.sky_steps"
        const val GLOBE = "test.scenes.globe"
        const val FISH = "test.animals.fish"
    }
}
