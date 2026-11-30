package com.alpha.assistant.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The number format, the round ticks, and the place of a note of the data parts (brief-plot A2 and B), against the case table of the kit. */
class DataNumberTest {
    /** The case table that kit/test/template-plot.test.js reads too. Gradle runs a unit test in the module directory. */
    private val cases = Regex("""\["([a-z]+)",\s*([-+.\deE]+),\s*"([^"]*)"]""")
        .findAll(File("../kit/test/fixtures/data-numbers.json").readText()).map { it.groupValues }.toList()

    @Test fun eachCaseOfTheKitTableShowsAsTheKitShowsIt() {
        assertTrue(cases.size >= 20)
        assertEquals(cases.map { it[3] }, cases.map { dataNumber(it[2].toDouble(), it[1]) })
    }

    @Test fun noNumberShowsInTheExponentForm() {
        val numbers = listOf(1.8982e27, 9.007199254740992E15, 1.0792528488E9, 1.23e-5, -4.5e-9, 3.3011e23, 12372930.0, 0.1 + 0.2, 1e21, 7e-300)
        for (lang in listOf("ru", "en", "de", null)) for (x in numbers) {
            val shown = dataNumber(x, lang)
            assertTrue("$lang $x: $shown", shown.substringBefore(' ').none { it == 'e' || it == 'E' })
        }
        assertEquals("0,3", dataNumber(0.1 + 0.2, "ru"))
    }

    @Test fun ticksAreThreeToFiveRoundNumbersAroundTheValues() {
        assertEquals(listOf(0.0, 100.0, 200.0, 300.0, 400.0), roundTicks(0.0, 360.0, false))
        assertEquals(listOf(1960.0, 1980.0, 2000.0, 2020.0, 2040.0), roundTicks(1971.0, 2023.0, false))
        assertEquals(listOf(1e3, 1e6, 1e9, 1e12), roundTicks(2300.0, 1.34e11, true))
        assertEquals(listOf(10.0, 20.0, 50.0, 100.0), roundTicks(15.0, 40.0, true))
        // An axis that ends near its points has its round ticks inside, or none when no step gives 3 to 5 of them.
        assertEquals(listOf(2005.0, 2010.0, 2015.0, 2020.0), insideTicks(2000.2, 2022.8, false))
        assertEquals(listOf(0.0, 100.0, 200.0, 300.0), insideTicks(-14.4, 374.4, false))
        assertEquals(listOf(1e4, 1e6, 1e8, 1e10), insideTicks(1900.0, 1.8e11, true))
        assertEquals(null, insideTicks(15.0, 40.0, true))
        for ((low, high) in listOf(0.0 to 1.0, -3.2 to 7.9, 0.25 to 4.0, 45.0 to 120.0, 5.0 to 5.0, 1.5e9 to 1.75e11, -0.004 to 0.002)) {
            val ticks = roundTicks(low, high, false)
            val step = ticks[1] - ticks[0]
            val mantissa = step / Math.pow(10.0, Math.floor(Math.log10(step)))
            assertTrue("$low..$high: $ticks", ticks.size in 3..5 && ticks.first() <= low && ticks.last() >= high)
            assertTrue("$low..$high: $ticks", listOf(1.0, 2.0, 5.0).any { Math.abs(it - mantissa) < 1e-9 })
        }
    }

    /** The live screen of 2026-12-01: the note of the last point, at the top right, stood two rows down, under the dot of its neighbor. */
    @Test fun aNoteOfAPointAtAnEdgeStaysOnTheRowOfItsDot() {
        val area = Rect(100f, 50f, 900f, 450f)
        val text = Size(116f, 40f)
        val top = Rect(Offset(748f, 50f), text)
        assertEquals(top, noteSpot(Offset(880f, 60f), text, area, 16f, emptyList(), listOf(Offset(748f, 105f))))
        assertEquals(Rect(Offset(136f, 410f), text), noteSpot(Offset(120f, 445f), text, area, 16f, emptyList(), emptyList()))
        // A place that a placed note holds is not free, and a text wider than the area has no place.
        assertEquals(Rect(Offset(748f, 124f), text), noteSpot(Offset(880f, 60f), text, area, 16f, listOf(top), emptyList()))
        assertEquals(null, noteSpot(Offset(500f, 200f), Size(900f, 40f), area, 16f, emptyList(), emptyList()))
    }

    /** The note pictures of 2026-12-01: a note two rows below its dot, beside the note of a neighbor, read as a note of that neighbor. */
    @Test fun aNoteOffTheRowOfItsDotGetsALineToItsDot() {
        val text = Size(116f, 40f)
        // Below and at the left of the dot: the line ends at the top right corner of the text. Above and at the right: at its bottom left corner.
        assertEquals(Offset(864f, 124f), noteLeader(Offset(880f, 60f), Rect(Offset(748f, 124f), text)))
        assertEquals(Offset(136f, 290f), noteLeader(Offset(120f, 320f), Rect(Offset(136f, 250f), text)))
        // On the row of the dot, also at the edge of the plot area, the note needs no line.
        assertEquals(null, noteLeader(Offset(880f, 60f), Rect(Offset(748f, 50f), text)))
    }
}
