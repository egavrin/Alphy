package com.alpha.assistant.next

import com.alpha.assistant.cloud.NextIdeas
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** P2, M1, and F1 of the next-step plan: the interests, the seen views, the rhythm, and the shares from fixed events, and the filter of an idea sentence. */
class InterestsTest {
    private val now = 100 * DAY_MS

    /** A unit vector of the topic [index]: the topics are orthogonal, so each event moves its own topic only. */
    private fun topic(index: Int) = FloatArray(TOPICS.size) { if (it == index) 1f else 0f }

    private fun event(kind: EventKind, index: Int, daysAgo: Long = 0, ref: String = "", at: Long = now - daysAgo * DAY_MS) =
        Event(at, kind, TOPICS[index], ref, vector = topic(index))

    /** P2: an own question moves most, a taken offer raises, a fresh event counts more, and a refusal lowers more than no answer or a lost option. */
    @Test fun theInterestOfATopicFollowsTheKindAndTheAgeOfItsEvents() {
        val events = listOf(
            event(EventKind.QUESTION, 0),
            event(EventKind.TAKEN, 1),
            event(EventKind.REFUSED, 2),
            event(EventKind.NO_ANSWER, 3),
            event(EventKind.LOST, 4),
            event(EventKind.QUESTION, 5, daysAgo = 14),
            event(EventKind.OFFER, 6),
        )
        val order = TOPICS.indices.sortedByDescending { Interests.score(events, topic(it), now) }.map { TOPICS[it] }
        // An offer alone moves nothing, no answer and a lost option lower a topic by the same small step, and a refusal lowers most.
        assertEquals(listOf("космос", "растения", "вулканы", "погода"), order.take(4))
        assertEquals(setOf("море", "спорт"), order.subList(4, 6).toSet())
        assertEquals("музыка", order.last())
        fun score(index: Int) = Interests.score(events, topic(index), now)
        assertTrue(score(0) > score(1) && score(1) > score(5) && score(5) > 0.0)
        assertEquals(0.0, score(6), 1e-9)
        assertEquals(score(3), score(4), 1e-9)
        assertTrue(score(2) < score(3) && score(3) < 0.0)
        // An old question counts half after each half-life.
        assertEquals(0.25, score(5), 1e-6)
        assertEquals(listOf("Interests: космос; растения; вулканы", "Refused: музыка"), Interests.lines(events, now))
        assertEquals(emptyList<String>(), Interests.lines(emptyList(), now))
    }

    /** A refused topic that a later question raised again is no refused line, and the lines skip events with no vector. */
    @Test fun aLaterQuestionLiftsARefusal() {
        val events = listOf(event(EventKind.REFUSED, 2, daysAgo = 1), event(EventKind.QUESTION, 2), Event(now, EventKind.QUESTION, "без вектора"))
        assertEquals(listOf("Interests: музыка"), Interests.lines(events, now))
    }

    /** C2: a view seen in the last 7 days. */
    @Test fun theSeenViewsAreTheViewsOfTheLastSevenDays() {
        val events = listOf(event(EventKind.VIEW, 0, daysAgo = 1, ref = "space.scenes.earth"), event(EventKind.VIEW, 1, daysAgo = 8, ref = "world.plants.leaf"),
            event(EventKind.VIEW, 2, ref = ""))
        assertEquals(setOf("space.scenes.earth"), Interests.seen(events, now))
    }

    /** M1 and the rhythm: an offer of two and its result for each option count once. */
    @Test fun theSharesCountEachOfferOnce() {
        val events = listOf(
            event(EventKind.OFFER, 0, at = 1), event(EventKind.OFFER, 1, at = 1), event(EventKind.TAKEN, 0, at = 2), event(EventKind.LOST, 1, at = 2),
            event(EventKind.OFFER, 2, at = 3), event(EventKind.REFUSED, 2, at = 4),
            event(EventKind.OFFER, 3, at = 5), event(EventKind.OFFER, 4, at = 5), event(EventKind.NO_ANSWER, 3, at = 6), event(EventKind.NO_ANSWER, 4, at = 6),
            event(EventKind.OFFER, 5, at = 7), event(EventKind.TAKEN, 5, at = 8),
        )
        val shares = Interests.shares(events)
        println("M1 shares: $shares")
        assertEquals(OfferShares(4, 0.5, 0.25, 0.25), shares)
        assertEquals(listOf(EventKind.REFUSED, EventKind.NO_ANSWER, EventKind.TAKEN), Interests.rhythm(events))
        assertEquals(OfferShares(0, 0.0, 0.0, 0.0), Interests.shares(emptyList()))
    }

    /** F1: the app refuses an idea sentence that asks for the answer words or a choice, and a question after an offer that was a question. */
    @Test fun theFilterRefusesAnswerWordsAndASecondQuestion() {
        val hint = "Кстати, зелёный цвет этим зёрнам даёт одна молекула, и её можно рассмотреть."
        val question = "А какой свет ловит лист?"
        val cases = listOf(
            Triple(hint, false, true), Triple(hint, true, true),
            Triple(question, false, true), Triple(question, true, false),
            Triple("Скажи да или нет, и я покажу молекулу.", false, false),
            Triple("Выбери: клетка или свет.", false, false),
            Triple("Хочешь посмотреть? Скажи «да».", false, false),
            Triple("Say yes to see the molecule.", false, false),
            Triple("Choose the cell or the light.", false, false),
            Triple("By the way, one molecule gives the grains their color, and we can look at it.", true, true),
        )
        for ((sentence, lastWasQuestion, allowed) in cases) assertEquals(sentence, allowed, NextIdeas.allowed(sentence, lastWasQuestion))
        assertTrue(NextIdeas.isQuestion(question))
        assertFalse(NextIdeas.isQuestion(hint))
    }

    private companion object {
        val TOPICS = listOf("космос", "растения", "музыка", "море", "спорт", "вулканы", "погода")
    }
}
