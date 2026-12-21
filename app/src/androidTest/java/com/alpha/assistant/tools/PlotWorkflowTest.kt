package com.alpha.assistant.tools

import com.alpha.assistant.controls.R as ControlsR
import com.alpha.assistant.ui.seedOpenChat
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import com.alpha.assistant.R
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.ui.AlphaDarkColors
import com.alpha.assistant.ui.AlphaLightColors
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import androidx.compose.ui.graphics.toArgb
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The plot of the data form plot (brief-plot B): curves, a searched line with notes on a log scale, and a scatter, as saved apps in a chat. */
class PlotWorkflowTest {
    private val robot = ShellRobot("plot-workflow")

    @Test fun twoCurvesDrawInTheirOwnColorsWithALegend() {
        val xs = (0 until 48).map { it * 360.0 / 47 }
        val plot = plot("Синус и косинус", "Угол, °", "Значение", "ru", series("curve", "Синус", xs.map { it to sin(Math.toRadians(it)) }),
            series("curve", "Косинус", xs.map { it to cos(Math.toRadians(it)) }))
        withSavedPlot(plot) { _ ->
            val canvas = settled(plot)
            for (text in listOf("Синус", "Косинус", "Угол, °", "Значение")) assertInside(text, canvas)
            // Each series shows in its own color: primary for the first and tertiary for the second.
            val colors = colorsIn(canvas)
            assertTrue("primary $colors", colors.getValue("primary") > 40)
            assertTrue("tertiary $colors", colors.getValue("tertiary") > 40)
            assertFalse(robot.texts().contains(robot.text(R.string.tool_chart_log)))
        }
    }

    @Test fun aSearchedLineOfTwentyPointsWithNotesDrawsOnALogScale() {
        val years = listOf(1971, 1974, 1978, 1982, 1985, 1989, 1993, 1997, 1999, 2000, 2003, 2006, 2008, 2010, 2012, 2014, 2016, 2018, 2020, 2023)
        val counts = years.mapIndexed { index, year -> year.toDouble() to 2300.0 * Math.pow(10.0, index * 7.8 / 19) }
        val plot = plot("Transistors per chip", "Year", "Transistors", "en", series("line", "Transistors", counts), yScale = "log")
            .put("notes", JSONArray(listOf(note(1971.0, 2300.0, "Intel 4004"), note(2000.0, counts[9].second, "Pentium 4"), note(2023.0, counts.last().second, "M2 Ultra"))))
        withSavedPlot(plot) { _ ->
            val canvas = settled(plot)
            assertTrue(robot.texts().contains(robot.text(ControlsR.string.tool_chart_log_en)))
            assertTrue(description(plot), "Transistors: 20, 1971; 2300 – 2023; 145 billion." in description(plot))
            assertTrue(colorsIn(canvas).getValue("primary") > 40)
            assertInside("Year", canvas)
        }
    }

    @Test fun aScatterDrawsItsDots() {
        val points = (0 until 30).map { index -> (150.0 + index * 1.4) to (45.0 + index * 1.1 + (index % 5) * 2.5) }
        val plot = plot("Рост и вес", "Рост, см", "Вес, кг", "ru", series("dots", "Ученики", points))
        withSavedPlot(plot) { _ ->
            val canvas = settled(plot)
            assertTrue(colorsIn(canvas).getValue("primary") > 40)
            // One series has no legend.
            assertFalse(robot.texts().contains("Ученики"))
        }
    }

    /** The live screen of 2026-12-01: six of seven dots had a note, and the dark dot of each note hid the color of the series. */
    @Test fun aNoteOnADotKeepsTheColorOfItsSeries() {
        val points = listOf(2012.0 to 0.63, 2014.0 to 0.71, 2016.0 to 0.79)
        val plot = plot("ImageNet", "Год", "Доля", "ru", series("dots", "Модели", points))
            .put("notes", JSONArray(points.mapIndexed { index, (x, y) -> note(x, y, "M$index") }))
        withSavedPlot(plot) { _ -> assertTrue(colorsIn(settled(plot)).getValue("primary") > 40) }
    }

    /** The host refuses a wrong plot node: too many series, points, or notes, a point that is no pair of numbers, or a wrong kind or scale. */
    @Test fun aWrongPlotNodeIsRefused() {
        val line = series("line", "Ряд", (0 until 10).map { it.toDouble() to it * 2.0 })
        fun parses(plot: JSONObject) = runCatching { ToolSpec.parse(definition(plot).toString()) }.isSuccess
        assertTrue(parses(plot("T", "x", "y", "ru", line)))
        val wrong = linkedMapOf(
            "series" to plot("T", "x", "y", "ru", line, line, line, line),
            "points" to plot("T", "x", "y", "ru", series("dots", "Ряд", (0 until 65).map { it.toDouble() to 1.0 })),
            "pair" to plot("T", "x", "y", "ru", JSONObject(line.toString()).put("points", JSONArray("[[1, 2], [3, \"4\"]]"))),
            "kind" to plot("T", "x", "y", "ru", JSONObject(line.toString()).put("kind", "bar")),
            "scale" to plot("T", "x", "y", "ru", line, yScale = "ln"),
            "notes" to plot("T", "x", "y", "ru", line).put("notes", JSONArray((0 until 7).map { note(1.0, 2.0, "N$it") })),
        )
        for ((name, plot) in wrong) assertFalse(name, parses(plot))
    }

    private fun series(kind: String, text: String, points: List<Pair<Double, Double>>) =
        JSONObject().put("kind", kind).put("text", text).put("points", JSONArray(points.map { JSONArray(listOf(it.first, it.second)) }))

    private fun note(x: Double, y: Double, text: String) = JSONObject().put("x", x).put("y", y).put("text", text)

    private fun plot(title: String, xTitle: String, yTitle: String, lang: String, vararg series: JSONObject, yScale: String = "linear") =
        JSONObject().put("type", "plot").put("text", title).put("xTitle", xTitle).put("yTitle", yTitle).put("xScale", "linear").put("yScale", yScale)
            .put("lang", lang).put("series", JSONArray(series.toList())).put("notes", JSONArray())

    /** The description of NativePlot: the title, the axis titles, and each series with its count and its first and last point. */
    private fun description(plot: JSONObject) = buildString {
        val lang = plot.getString("lang")
        fun point(pair: JSONArray) = "${dataNumber(pair.getDouble(0), lang)}; ${dataNumber(pair.getDouble(1), lang)}"
        append("${plot.getString("text")}. ${plot.getString("xTitle")}, ${plot.getString("yTitle")}. ")
        val series = plot.getJSONArray("series")
        repeat(series.length()) {
            val one = series.getJSONObject(it); val points = one.getJSONArray("points")
            append("${one.getString("text")}: ${points.length()}, ${point(points.getJSONArray(0))} – ${point(points.getJSONArray(points.length() - 1))}. ")
        }
    }

    /** A text of the plot lies inside the width of its canvas, so no text stands outside the panel. */
    private fun assertInside(text: String, canvas: android.view.accessibility.AccessibilityNodeInfo) {
        val node = robot.reveal(text)
        val (outer, inner) = Rect().also(canvas::getBoundsInScreen) to Rect().also(node::getBoundsInScreen)
        assertTrue("$text $inner in $outer", node.isVisibleToUser && inner.left >= outer.left && inner.right <= outer.right)
    }

    /** The count of pixels of the canvas near the primary and the tertiary color of the light or the dark scheme. */
    private fun colorsIn(canvas: android.view.accessibility.AccessibilityNodeInfo): Map<String, Int> {
        val bounds = Rect().also(canvas::getBoundsInScreen)
        robot.awaitFrames(2)
        val image = checkNotNull(robot.automation.takeScreenshot())
        try {
            File(robot.instrumentation.targetContext.getExternalFilesDir(null), "plot-workflow").apply { mkdirs() }.let { folder ->
                File(folder, "plot-${System.nanoTime()}.png").outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }
            val targets = mapOf("primary" to listOf(AlphaLightColors.primary, AlphaDarkColors.primary), "tertiary" to listOf(AlphaLightColors.tertiary, AlphaDarkColors.tertiary))
            fun near(pixel: Int, color: Int) = abs(Color.red(pixel) - Color.red(color)) + abs(Color.green(pixel) - Color.green(color)) + abs(Color.blue(pixel) - Color.blue(color)) < 30
            val counts = targets.mapValues { 0 }.toMutableMap()
            for (y in bounds.top until bounds.bottom step 2) for (x in bounds.left until bounds.right step 2) {
                val pixel = image.getPixel(x, y)
                for ((name, colors) in targets) if (colors.any { near(pixel, it.toArgb()) }) counts[name] = counts.getValue(name) + 1
            }
            return counts
        } finally { image.recycle() }
    }

    /** The plot after the open transition of its screen: a screenshot inside the transition holds faint colors (run plot1 on a second emulator). */
    private fun settled(plot: JSONObject) = robot.waitFor(description(plot)).let { robot.awaitFrames(40); robot.waitFor(description(plot)) }

    // The plot binds no state: the one field keeps the definition valid.
    private fun definition(plot: JSONObject) = JSONObject().put("formatVersion", 3).put("title", "Графики").put("description", "Локальные данные").put("capabilities", JSONArray())
        .put("stateSchema", JSONObject().put("step", "number")).put("initialState", JSONObject().put("step", 0))
        .put("ui", JSONObject().put("type", "column").put("children", JSONArray(listOf(plot)))).put("source", "return {state: input.state};")

    private fun withSavedPlot(plot: JSONObject, exercise: (ToolStore) -> Unit) =
        withSavedDataTool(robot, "plot", ToolSpec.parse(definition(plot).toString())) { tools, _ -> exercise(tools) }
}
