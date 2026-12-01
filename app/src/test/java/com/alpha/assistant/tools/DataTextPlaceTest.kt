package com.alpha.assistant.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** The placement of the labels of a chart (DataTextPlace.kt): the text check found labels on labels at the ends of a staggered row. */
class DataTextPlaceTest {
    /** The left edge of each label of [widths] in its room, as the chart places it. */
    private fun lefts(widths: List<Float>, total: Float, gap: Float, staggered: Boolean): List<Float> {
        val rooms = chartLabelRooms(widths, total, gap, staggered)
        val each = total / widths.size
        return widths.indices.map { rooms[it].place((it + .5f) * each, minOf(widths[it], rooms[it].endInclusive - rooms[it].start)) }
    }

    /** No label of a row comes nearer than [gap] to the next label of its row. */
    private fun assertApart(widths: List<Float>, total: Float, gap: Float, staggered: Boolean) {
        val rooms = chartLabelRooms(widths, total, gap, staggered)
        val shown = widths.indices.map { minOf(widths[it], rooms[it].endInclusive - rooms[it].start) }
        val left = lefts(widths, total, gap, staggered)
        val step = if (staggered) 2 else 1
        for (i in 0 until widths.size - step) assertTrue("$i: $left $shown in $total", left[i] + shown[i] + gap <= left[i + step] + .01f)
        for (i in widths.indices) assertTrue("$i: $left $shown in $total", left[i] >= -.01f && left[i] + shown[i] <= total + .01f)
    }

    @Test fun theEndLabelsOfAStaggeredRowStayOffTheirNeighbors() {
        // The eight bars at 360 dp (sci-w-s5 step 5): each label as wide as two points, so the first and the last one met their neighbor.
        val widths = List(8) { 76f }
        val rooms = chartLabelRooms(widths, 320f, 4f, staggered = true)
        assertEquals(0f..58f, rooms[0])
        assertEquals(262f..320f, rooms[7])
        assertEquals(22f..98f, rooms[1])
        assertApart(widths, 320f, 4f, staggered = true)
    }

    @Test fun aLabelThatMeetsNoNeighborKeepsItsPlace() {
        // A short third label leaves the first one its whole width: the chart draws as before.
        val widths = listOf(70f, 20f, 16f, 20f, 20f, 20f, 20f, 20f)
        val rooms = chartLabelRooms(widths, 320f, 4f, staggered = true)
        assertTrue(rooms[0].toString(), rooms[0].endInclusive - rooms[0].start >= 76f)
        assertEquals(listOf(0f), lefts(widths, 320f, 4f, staggered = true).take(1))
    }

    @Test fun oneRowGivesEachLabelItsCell() {
        val rooms = chartLabelRooms(List(4) { 30f }, 200f, 4f, staggered = false)
        assertEquals(listOf(2f..48f, 52f..98f, 102f..148f, 152f..198f), rooms)
    }

    @Test fun anyWidthsGiveLabelsApart() {
        val random = Random(7)
        repeat(500) {
            val count = random.nextInt(2, 13)
            val total = random.nextInt(200, 900).toFloat()
            val staggered = random.nextBoolean() || count == 2
            val cell = total / count * (if (staggered) 2 else 1) - 4f
            assertApart(List(count) { random.nextFloat() * cell }, total, 4f, staggered)
        }
    }

    @Test fun aLabelIsShortenedAtAWordOrLeftOut() {
        val fits = { text: String -> text.length <= 8 }
        assertEquals("ResNet", labelAtWords("ResNet", fits))
        assertEquals("Swin-T…", labelAtWords("Swin-T 2021 large", fits))
        assertNull(labelAtWords("Электрокардиограф", fits))
    }
}
