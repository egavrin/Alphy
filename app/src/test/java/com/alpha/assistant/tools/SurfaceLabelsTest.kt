package com.alpha.assistant.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * The placement of model labels (docs/superpowers/plans/2026-12-01-system-fixes.md, S4) on plain geometry. Each red case is a label of a
 * stored model screen of the text check survey, in units of its drawing of 300.
 */
class SurfaceLabelsTest {
    private val area = Rect(0f, 0f, 300f, 300f)
    private val width = { text: String, size: Float -> labelWidth(text, size) }

    /** A label of [text] at the size [size] centered at ([x], [y]) as the kit draws it: the ink by the width table. */
    private fun label(text: String, x: Float, y: Float, size: Float = 12f, align: Float = .5f, movable: Boolean = true): LabelText {
        val w = labelWidth(text, size)
        val box = Rect(x - align * w, y - .45f * size, x - align * w + w, y + .45f * size)
        return LabelText(text, box, box, size, align, movable)
    }
    private fun circle(cx: Float, cy: Float, r: Float, half: Float = 1f) =
        LabelLine(List(73) { Offset(cx + r * cos(it * Math.PI / 36).toFloat(), cy + r * sin(it * Math.PI / 36).toFloat()) }, half, curve = true)
    private fun line(x1: Float, y1: Float, x2: Float, y2: Float, half: Float = 1f, arrow: Boolean = false) =
        LabelLine(sampled(listOf(Offset(x1, y1), Offset(x2, y2))), half, curve = false, arrow = arrow)

    /** sci-a-s4-step-1: the chip «изменение во времени» of a part lies on the formula «iℏ ∂ψ/∂t». The chip moves off it, and the formula stays. */
    @Test fun aChipOnATextMovesOffIt() {
        val formula = label("iℏ ∂ψ/∂t", 52f, 120f, 18f)
        val chip = Rect(4f, 112f, 157.36f, 132f)
        val name = LabelText("изменение во времени", label("изменение во времени", 80.68f, 122f).box, chip, 12f, .5f, true)
        val ring = circle(72f, 146f, 8f, 4f)
        val moves = placeLabels(listOf(formula, name), listOf(ring), area, width)
        assertNull(moves[0])
        val moved = checkNotNull(moves[1]).room
        assertFalse(inkOverlap(moved, formula.box, TEXT_MARGIN.toFloat()))
        assertFalse(overLine(moved, ring.points, ring.half, TEXT_MARGIN.toFloat()))
        assertTrue(area.contains(moved.topLeft) && area.contains(moved.bottomRight))
    }

    /** sci-y-s8-step-5: «1-я оболочка» lies over the outer shell, a circle. It moves off the circle and keeps the clearance of a curve. */
    @Test fun aLabelOverACurveMovesOffItWithTheClearanceOfACurve() {
        val shell = circle(150f, 157f, 106f)
        val name = label("1-я оболочка", 26f, 103f, align = 0f)
        assertTrue(overLine(name.box, shell.points, shell.half, 1f))
        val moved = checkNotNull(placeLabels(listOf(name), listOf(shell), area, width)[0]).room
        assertFalse(overLine(moved, shell.points, shell.half, 1f))
        assertTrue(gap(moved, shell) >= CURVE_CLEARANCE - .01f)
    }

    /**
     * sci-c-s10-step-3 (a drawing 720 wide): the value «1,5 млрд» lies on a straight grid line. It moves off with the clearance of a straight
     * line. With no such place near, it takes the nearest place off the line, closer than the clearance, and no leader.
     */
    @Test fun aLabelOverAStraightLineKeepsTheClearanceOfALineWhenAPlaceNearHasIt() {
        val grid = line(250f, 42f, 250f, 290f, .5f)
        val value = label("1,5 млрд", 260f, 94f)
        val wide = checkNotNull(placeLabels(listOf(value), listOf(grid), Rect(0f, 0f, 400f, 300f), width)[0])
        assertTrue(gap(wide.room, grid) >= LINE_CLEARANCE - .01f)
        val tight = checkNotNull(placeLabels(listOf(value), listOf(grid), area, width)[0])
        assertFalse(overLine(tight.room, grid.points, grid.half, 1f))
        assertNull(tight.leader)
    }

    /** A label that an arrow crosses moves off the arrow. */
    @Test fun aLabelOnAnArrowMovesOffIt() {
        val arrow = line(40f, 150f, 260f, 150f, 3f, arrow = true)
        val name = label("Ток", 150f, 150f)
        val moved = checkNotNull(placeLabels(listOf(name), listOf(arrow), area, width)[0]).room
        assertFalse(overLine(moved, arrow.points, arrow.half, 1f))
    }

    /** sci-x-s7-step-3: «Тройная точка» lies on «Пар». The later label moves, and its own leader, which ends at it, is no obstacle. */
    @Test fun theLaterOfTwoTextsMovesAndItsOwnLeaderIsNoObstacle() {
        val vapor = label("Пар", 184f, 225f, 14f, align = 0f)
        val triple = label("Тройная точка", 130f, 217f, align = 0f)
        val leader = line(108f, 193f, 129f, 212f, .5f)
        val moves = placeLabels(listOf(vapor, triple), listOf(leader), area, width)
        assertNull(moves[0])
        val moved = checkNotNull(moves[1])
        assertFalse(inkOverlap(moved.room, vapor.box, 1f))
        // The leader of the model still reaches the new place, or a line goes on from its end to it.
        assertTrue(leads(moved.room, leader.points, leader.half, LEADER_REACH * 12f) || moved.leader?.first() == Offset(129f, 212f))
    }

    /**
     * sci-w-s5-step-4: the chip «медиана» stands over a line of the plot, and the kit draws the chip after the line. The chip hides the line
     * there (kit/src/neat.js hidden), so the label stays; the same line with no chip over it moves the label.
     */
    @Test fun aLineUnderAnOpaqueChipIsNoObstacle() {
        val chip = Rect(100f, 90f, 160f, 110f)
        val name = LabelText("медиана", label("медиана", 130f, 100f).box, chip, 12f, .5f, true)
        val hidden = LabelLine(sampled(listOf(Offset(40f, 100f), Offset(260f, 100f))), 1f, curve = false, covers = listOf(Cover(chip)))
        assertEquals(listOf<LabelMove?>(null), placeLabels(listOf(name), listOf(hidden), area, width))
        assertNotNull(placeLabels(listOf(name), listOf(line(40f, 100f, 260f, 100f)), area, width).single())
        // A disk holds a text whole only inside its ellipse.
        assertTrue(Cover(Rect(0f, 0f, 40f, 40f), round = true).holds(Rect(12f, 15f, 28f, 25f)))
        assertFalse(Cover(Rect(0f, 0f, 40f, 40f), round = true).holds(Rect(2f, 2f, 38f, 12f)))
    }

    /** sci-y-s8-step-5: the ring crosses «ядро», and its own leader ends at its first letter. At its new place the leader still does not run into it. */
    @Test fun aMovedLabelKeepsItsOwnLeaderOutOfIt() {
        val core = label("ядро", 220f, 212f, align = 0f)
        val leader = line(176f, 179f, 218f, 212f, half = .5f)
        val move = checkNotNull(placeLabels(listOf(core), listOf(circle(150f, 157f, 106f), leader), area, width).single())
        assertFalse(overLine(move.room, leader.points, leader.half, 1f))
    }

    /**
     * sci-a-s1-step-3: the grid line at 100 ends at the right end of «405 млрд [5]» and runs through the whole label. It is no leader of the
     * label: the label moves off it. A line that stops at a label stays its leader.
     */
    @Test fun aLineThatRunsThroughALabelIsNoLeader() {
        val value = label("405 млрд [5]", 425f, 108f, 11f)
        val grid = line(65f, 110f, value.box.right - 1f, 110f, half = .5f)
        assertFalse(leads(value.box, grid.points, grid.half, LEADER_REACH * 11f))
        assertNotNull(placeLabels(listOf(value), listOf(grid), area, width).single())
        assertTrue(leads(value.box, line(300f, 140f, value.box.left - 1f, 108f).points, 1f, LEADER_REACH * 11f))
    }

    /** sci-y-s8-step-5: «1-я оболочка» moves off the shell, never onto an electron dot (a mark). With every place on a mark, it stays. */
    @Test fun aMovedLabelKeepsOffAMark() {
        val shell = circle(150f, 157f, 106f)
        val name = label("1-я оболочка", 26f, 103f, align = 0f)
        val first = checkNotNull(placeLabels(listOf(name), listOf(shell), area, width).single()).room
        val dot = Cover(Rect(first.center.x - 6f, first.center.y - 6f, first.center.x + 6f, first.center.y + 6f), round = true)
        val moved = checkNotNull(placeLabels(listOf(name), listOf(shell), area, width, listOf(dot)).single()).room
        assertFalse("on the dot: $moved", dot.box.overlaps(moved))
        val dots = List(30) { x -> List(30) { y -> Cover(Rect(x * 10f, y * 10f, x * 10f + 4f, y * 10f + 4f), round = true) } }.flatten()
        assertNull(placeLabels(listOf(name), listOf(shell), area, width, dots).single())
    }

    /**
     * sci-c-s10-step-3 (a drawing 720 wide): the values at 675 share one anchor, and the grid line at 10 000 crosses «340 млн» and
     * «1,6 трлн». The whole column moves by one offset, and no value of it crosses the line.
     */
    @Test fun aColumnOfValuesMovesByOneOffset() {
        val grid = line(650f, 42f, 650f, 333f, .5f)
        val values = listOf("340 млн", "1,5 млрд", "175 млрд", "1,6 трлн", "540 млрд", "до 70 млрд", "405 млрд", "117 млрд")
            .mapIndexed { index, text -> label(text, 675f, 56f + index * 34f) }
        assertTrue(values.any { overLine(it.box, grid.points, grid.half, 0f) })
        val moves = placeLabels(values, listOf(grid), Rect(0f, 0f, 720f, 390f), width)
        val offsets = values.zip(moves).map { (value, move) -> checkNotNull(move).room.let { Offset(it.left - value.room.left, it.top - value.room.top) } }
        assertEquals(1, offsets.distinct().size)
        for (move in moves) assertFalse(overLine(move!!.room, grid.points, grid.half, 0f))
    }

    /**
     * sci-y-s7-step-3: one path of the model runs from the triple point down and on under «Тройная точка», and the line of a phase crosses
     * the label. The label moves, its underline goes with the old place, and a new leader runs from the triple point. A straight line
     * along a label, such as a grid line, is no underline.
     */
    @Test fun aMovedLabelTakesItsUnderlineAlong() {
        val name = LabelText("Тройная точка", Rect(50f, 195.4f, 50f + labelWidth("Тройная точка", 12f), 206f), Rect(50f, 195.4f, 50f + labelWidth("Тройная точка", 12f), 206f), 12f, 0f, true)
        val underline = LabelLine(sampled(listOf(Offset(115f, 190f), Offset(104f, 207f), Offset(58f, 207f))), .5f, curve = false, source = 9 to 0)
        val phase = LabelLine(sampled(List(13) { val t = it / 12f; val u = 1 - t; Offset(u * u * 49f + 2 * u * t * 78f + t * t * 115f, u * u * 235f + 2 * u * t * 220f + t * t * 190f) }), 1.5f, curve = true)
        assertTrue(underlines(name.box, underline.points, underline.half, LEADER_REACH * 12f))
        val move = checkNotNull(placeLabels(listOf(name), listOf(phase, underline), area, width).single())
        assertTrue(move.drop.single() === underline)
        move.leader?.let { assertEquals(Offset(115f, 190f), it.first()) }
        assertFalse(overLine(move.room, phase.points, phase.half, 0f))
        assertFalse(underlines(name.box, line(20f, 207f, 90f, 207f, .5f).points, .5f, LEADER_REACH * 12f))
        // A line of a ready thing (no source) never goes.
        val fixed = LabelLine(underline.points, .5f, curve = false)
        assertTrue(checkNotNull(placeLabels(listOf(name), listOf(phase, fixed), area, width).single()).drop.isEmpty())
    }

    /**
     * sci-y-s7-step-3: the line of a phase crosses «Критическая точка», and the leader of the model from the critical point stops 7 units
     * short of it, past the reach. The label moves far, and its new leader goes on from the end of that leader, not from its old place.
     */
    @Test fun aFarLabelTakesItsLineFromALeaderThatStopsShort() {
        val width = labelWidth("Критическая точка", 12f)
        val box = Rect(183f, 107.36f, 183f + width, 118.04f)
        val name = LabelText("Критическая точка", box, box, 12f, 0f, true)
        val phase = LabelLine(sampled(List(13) { val t = it / 12f; val u = 1 - t
            Offset(u * u * u * 115f + 3 * u * u * t * 145f + 3 * u * t * t * 190f + t * t * t * 231f, u * u * u * 190f + 3 * u * u * t * 151f + 3 * u * t * t * 112f + t * t * t * 83f) }), 1.5f, curve = true)
        val stub = LabelLine(sampled(listOf(Offset(231f, 83f), Offset(246f, 100f))), .5f, curve = false, source = 8 to 1)
        assertFalse(leads(box, stub.points, stub.half, LEADER_REACH * 12f))
        val move = checkNotNull(placeLabels(listOf(name), listOf(phase, stub), area, width = this.width).single())
        assertTrue(move.drop.isEmpty())
        assertEquals(Offset(246f, 100f), checkNotNull(move.leader).first())
    }

    /** A label with no fault keeps its place, and a label inside a ready thing (a group) is no label that the host moves. */
    @Test fun aLabelWithNoFaultAndALabelOfAGroupStay() {
        val axis = line(40f, 215f, 290f, 215f)
        val tick = label("0", 40f, 232f)
        val fixed = label("50", 150f, 150f, movable = false)
        val over = label("50", 150f, 150f)
        assertEquals(listOf<LabelMove?>(null, null), placeLabels(listOf(tick, fixed), listOf(axis), area, width))
        assertNotNull(placeLabels(listOf(fixed, over), emptyList(), area, width)[1])
    }

    /** sci-z-s7-step-3: «Критическая точка» leaves the drawing. It shifts inside, and a label wider than the drawing is cut after a whole word. */
    @Test fun aLabelPastTheEdgeShiftsInsideOrIsCutAfterAWholeWord() {
        val critical = label("Критическая точка", 222f, 126f, align = 0f)
        val moved = checkNotNull(placeLabels(listOf(critical), emptyList(), area, width)[0])
        assertEquals("Критическая точка", moved.text)
        assertTrue(moved.room.right <= 300f && moved.room.left >= 0f)
        val narrow = Rect(0f, 0f, 100f, 300f)
        val cut = checkNotNull(placeLabels(listOf(label("Критическая точка", 50f, 100f)), emptyList(), narrow, width)[0])
        assertEquals("Критическая…", cut.text)
        assertTrue(cut.room.left >= 0f && cut.room.right <= 100f)
    }

    /** On a curve that goes down, a label goes above it. On a curve that goes up, below it. */
    @Test fun aLabelGoesAboveACurveThatGoesDownAndBelowOneThatGoesUp() {
        val down = LabelLine(sampled(List(31) { Offset(60f + it * 6f, 100f + it * 4f) }), 1f, curve = true)
        val up = LabelLine(sampled(List(31) { Offset(60f + it * 6f, 220f - it * 4f) }), 1f, curve = true)
        val onDown = checkNotNull(placeLabels(listOf(label("спад", 150f, 160f)), listOf(down), area, width)[0]).room
        val onUp = checkNotNull(placeLabels(listOf(label("рост", 150f, 160f)), listOf(up), area, width)[0]).room
        assertTrue("above: $onDown", onDown.center.y < 160f)
        assertTrue("below: $onUp", onUp.center.y > 160f)
    }

    /** The width table of the host is the one of the kit (kit/src/neat.js WIDTHS), with its Cyrillic letters. */
    @Test fun theWidthTableIsTheOneOfTheKit() {
        val kit = File("../kit/src/neat.js").readText()
        val table = checkNotNull(Regex("""const WIDTHS = new Map\(Object\.entries\(\{(.*?)\}\)\.flatMap""", RegexOption.DOT_MATCHES_ALL).find(kit)).groupValues[1]
        val entries = Regex("""(\d+): "((?:[^"\\]|\\.)*)"""").findAll(table).toList()
        assertEquals(19, entries.size)
        for (entry in entries) {
            val chars = entry.groupValues[2].replace(Regex("""\\u([0-9a-fA-F]{4})""")) { it.groupValues[1].toInt(16).toChar().toString() }.replace("\\\"", "\"").replace("\\\\", "\\")
            for (char in chars) assertEquals("width of «$char»", entry.groupValues[1].toFloat() / 100f, labelWidth(char.toString(), 1f), .001f)
        }
        assertEquals(.75f + .55f + .65f, labelWidth("Пар", 1f), .001f)
        // A character of another script is not in the table: the host measures it with the font itself.
        assertNull(tableWidth("כלב", 12f))
    }
}
