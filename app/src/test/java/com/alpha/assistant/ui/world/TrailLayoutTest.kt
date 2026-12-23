package com.alpha.assistant.ui.world

import com.alpha.assistant.store.Land
import com.alpha.assistant.store.Subject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The trail of a land (knowledge map plan, job 1, R4 to R8): the stops and the fog, the state of a stop, the layout from the bottom up, the cut at
 * 40 stops, and «Ты здесь!». The ids are invented, except in the two lands of the drawn target (fixtures of GET /api/land of 2026-12-09).
 */
class TrailLayoutTest {
    private fun s(id: String, vararg needs: String) = Subject(id, "t", id, "", 5, needs.toList(), true, null)
    private fun land(vararg subjects: Subject) = Land("t", "Земля", null, "t", subjects.toList())
    private fun Trail.stop(id: String) = stops.single { it.subject.id == id }
    private fun Trail.places() = stops.map { it.subject.id to (it.column to it.row) }

    /** Each stop has its own place, and each road comes from a stop of the trail or from nowhere. */
    private fun Trail.checkPlaces() {
        assertEquals(stops.size, stops.map { it.column to it.row }.toSet().size)
        stops.forEach { stop -> stop.from?.let { from -> assertTrue(stops.any { it.subject.id == from }) } }
    }

    @Test fun aChainIsTheMainRoadFromTheBottomUp() {
        val t = trail(land(s("a"), s("b", "a"), s("c", "b")), emptySet(), null)
        assertEquals(listOf("a" to (0 to 0f), "b" to (0 to 1f), "c" to (0 to 2f)), t.places())
        assertEquals(listOf(StopState.Open, StopState.Shut, StopState.Shut), t.stops.map { it.state })
        assertEquals(listOf(null, "a", "b"), t.stops.map { it.from })
        assertEquals("a", t.here)
        assertEquals(0, t.fog)
        val next = trail(land(s("a"), s("b", "a"), s("c", "b")), setOf("a"), null)
        assertEquals(listOf(StopState.Got, StopState.Open, StopState.Shut), next.stops.map { it.state })
        assertEquals("b", next.here)
    }

    @Test fun aForkOfSixGoesLeftAndRightInTurn() {
        val t = trail(land(s("r"), *(1..6).map { s("k$it", "r") }.toTypedArray()), setOf("r"), null)
        assertEquals(listOf("r" to (0 to 0f), "k1" to (0 to 3.8f), "k2" to (-1 to 0.8f), "k3" to (1 to 0.8f), "k4" to (-1 to 1.8f),
            "k5" to (1 to 1.8f), "k6" to (-1 to 2.8f)), t.places())
        t.checkPlaces()
        assertTrue(t.stops.filter { it.subject.id != "r" }.all { it.from == "r" && it.state == StopState.Open })
        assertEquals("k1", t.here)
    }

    @Test fun aSideRoadOfTwoStepsGoesOnUpwardInItsColumn() {
        val t = trail(land(s("r"), s("m1", "r"), s("m2", "m1"), s("m3", "m2"), s("s1", "r"), s("s2", "s1")), emptySet(), null)
        assertEquals(-1 to 0.8f, t.stop("s1").let { it.column to it.row })
        assertEquals(-1 to 1.8f, t.stop("s2").let { it.column to it.row })
        assertEquals("s1", t.stop("s2").from)
        assertEquals(listOf("r", "m1", "m2", "m3"), t.stops.filter { it.column == 0 }.sortedBy { it.row }.map { it.subject.id })
        t.checkPlaces()
    }

    @Test fun aStopWithTwoNeedsHangsOnTheDeepestAndOpensWhenBothAreGot() {
        val l = land(s("a"), s("b", "a"), s("c", "a", "b"), s("x", "a"))
        val t = trail(l, setOf("a"), null)
        assertEquals("b", t.stop("c").from)
        assertEquals(StopState.Shut, t.stop("c").state)
        assertEquals(StopState.Open, trail(l, setOf("a", "b"), null).stop("c").state)
    }

    /** A stop with no lesson can give no star, so it passes the question on to its own needs. */
    @Test fun aStopWithNoLessonBlocksNoLaterStop() {
        val soon = s("b", "a").copy(ready = false)
        val l = land(s("a"), soon, s("c", "b"), s("d", "c"))
        val start = trail(l, emptySet(), null)
        assertEquals(listOf(StopState.Open, StopState.Shut, StopState.Shut, StopState.Shut), start.stops.map { it.state })
        val next = trail(l, setOf("a"), null)
        assertEquals(listOf(StopState.Got, StopState.Open, StopState.Open, StopState.Shut), next.stops.map { it.state })
        // «Ты здесь» stands on a stop with a lesson.
        assertEquals("c", next.here)
        assertEquals("b", trail(land(s("a").copy(ready = false), s("b", "a")), emptySet(), null).here)
        // The layout does not depend on the lessons.
        assertEquals(trail(land(s("a"), s("b", "a"), s("c", "b"), s("d", "c")), emptySet(), null).places(), start.places())
        // A cycle of stops with no lesson ends the walk.
        assertEquals(StopState.Open, trail(land(s("x", "y").copy(ready = false), s("y", "x").copy(ready = false), s("z", "x")), emptySet(), null).stop("z").state)
    }

    @Test fun aLandWithNoLinksIsAllFog() {
        val t = trail(land(s("a"), s("b"), s("c")), emptySet(), null)
        assertEquals(emptyList<TrailStop>(), t.stops)
        assertEquals(3, t.fog)
        assertNull(t.here)
        assertEquals(0, trail(land(s("a"), s("b", "a"), s("free")), emptySet(), null).stops.count { it.subject.id == "free" })
        assertEquals(1, trail(land(s("a"), s("b", "a"), s("free")), emptySet(), null).fog)
    }

    @Test fun twoHundredLinkedStopsShowAtMostFortyAroundHere() {
        val chain = land(*(0 until 200).map { if (it == 0) s("s0") else s("s$it", "s${it - 1}") }.toTypedArray())
        fun ids(t: Trail) = t.stops.map { it.subject.id.removePrefix("s").toInt() }.sorted()
        // here at the bottom: only the 12 rows above it.
        val bottom = trail(chain, emptySet(), null)
        assertEquals((0..12).toList(), ids(bottom))
        assertEquals(187, bottom.fog)
        assertEquals("s0", bottom.here)
        // here in the middle: 12 rows above it, and the nearest rows below it up to 40 stops.
        val middle = trail(chain, (0 until 100).map { "s$it" }.toSet(), null)
        assertEquals((73..112).toList(), ids(middle))
        assertEquals(160, middle.fog)
        assertEquals("s100", middle.here)
        // here at the top.
        val top = trail(chain, (0 until 199).map { "s$it" }.toSet(), null)
        assertEquals((160..199).toList(), ids(top))
        // The rows start at 0 at the bottom of the shown part, and keep their order.
        assertEquals(0f, middle.stops.minOf { it.row })
        assertEquals((0 until 40).map { it.toFloat() }, middle.stops.sortedBy { it.row }.map { it.row })
        assertTrue(listOf(bottom, middle, top).all { it.stops.size <= 40 })
    }

    @Test fun aNeedOutsideTheLandCountsAsMet() {
        val t = trail(land(s("a"), s("b", "a", "other.land.x")), setOf("a"), null)
        assertEquals(StopState.Open, t.stop("b").state)
        assertEquals("a", t.stop("b").from)
    }

    @Test fun aCycleEndsAndItsStopsAreShut() {
        val t = trail(land(s("r"), s("a", "r", "b"), s("b", "a")), setOf("r"), null)
        assertEquals(StopState.Shut, t.stop("a").state)
        assertEquals(StopState.Shut, t.stop("b").state)
        t.checkPlaces()
        assertNull(t.here)
        assertEquals(3, t.stops.size)
    }

    @Test fun aStarOfAnAbsentSubjectIsIgnored() {
        val t = trail(land(s("a"), s("b", "a")), setOf("gone.subject", "a"), null)
        assertEquals(listOf(StopState.Got, StopState.Open), t.stops.map { it.state })
        assertEquals(2, t.stops.size)
    }

    @Test fun hereFollowsTheGoal() {
        val l = land(s("r"), s("m1", "r"), s("m2", "m1"), s("m3", "m2"), s("s1", "r"), s("g", "s1"))
        val free = trail(l, setOf("r"), null)
        assertEquals("m1", free.here)
        assertNull(free.goal)
        assertEquals(0, free.left)
        val goal = trail(l, setOf("r"), "g")
        assertEquals("s1", goal.here)
        assertEquals("g", goal.goal)
        assertEquals(2, goal.left)
        assertEquals(setOf("s1", "g"), goal.stops.filter { it.onGoalRoad }.map { it.subject.id }.toSet())
        // A goal that is got, or that the land does not have, leads nowhere.
        assertEquals(null to "m1", trail(l, setOf("r", "s1", "g"), "g").let { it.goal to it.here })
        assertEquals(null to "m1", trail(l, setOf("r"), "gone").let { it.goal to it.here })
        // With no open stop on the main road, the first open stop.
        assertEquals("s1", trail(l, setOf("r", "m1", "m2", "m3"), null).here)
    }

    @Test fun theLandsOfTheDrawnTargetHaveItsOrderOfStops() {
        // The output of the rule of trail() of one-loop.html on the same fixture, with no stars: (id, column, row).
        val number = listOf("counting" to (0 to 0f), "comparison" to (-1 to 0.8f), "composition" to (1 to 0.8f), "ordinal" to (-1 to 2.8f),
            "manipulatives" to (1 to 1.8f), "even_and_odd" to (-1 to 3.8f), "estimation" to (1 to 2.8f), "concept" to (0 to 4.8f),
            "conservation" to (-1 to 1.8f), "numeral" to (0 to 5.8f), "place_value" to (-1 to 6.6f), "zero" to (1 to 6.6f),
            "comparing_numbers" to (0 to 7.6f), "ordering" to (0 to 8.6f), "negative" to (0 to 10.4f), "skip_counting" to (-1 to 9.4f))
            .map { (id, place) -> "math.number.$id" to place }
        val math = trail(fixture("land-math.number.json"), emptySet(), null)
        assertEquals(number, math.places())
        assertEquals(32, math.fog)
        assertEquals("math.number.counting", math.here)
        val space = listOf("space.sky.objects" to (0 to 0f), "space.solar_system.planets" to (-1 to 0.8f), "space.sky.sunrise_and_sunset" to (0 to 1.8f),
            "space.earth.day_and_night" to (0 to 2.8f), "space.earth.seasons" to (0 to 4.6f), "space.moon.phases" to (1 to 3.6f))
        val sky = trail(fixture("land-space.json"), emptySet(), null)
        assertEquals(space, sky.places())
        assertEquals(38, sky.fog)
        assertEquals("space", sky.land)
    }

    private fun fixture(name: String): Land =
        checkNotNull(Land.parse(checkNotNull(javaClass.classLoader?.getResource("knowledge-map/$name")).readText()))
}
