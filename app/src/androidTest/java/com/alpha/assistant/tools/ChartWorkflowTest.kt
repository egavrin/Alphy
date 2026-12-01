package com.alpha.assistant.tools

import com.alpha.assistant.ui.seedOpenChat
import android.graphics.Bitmap
import android.graphics.Rect
import com.alpha.assistant.R
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import java.io.File
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A chat with one saved app [id] of [spec] in a fixture named after it, opened from its chat card: [exercise] runs on the open app. The app
 * stays in the store, and no model call runs. The chart and the plot tests share it.
 */
internal fun withSavedDataTool(robot: ShellRobot, id: String, spec: ToolSpec, exercise: (ToolStore, ShellFixture) -> Unit) {
    val fixture = ShellFixture("plan11-$id")
    try {
        ToolStore(fixture.context, "${fixture.name}.db-tools.db").use { tools ->
            tools.saveTool(ToolRecord(id, 1, 1, spec.json, spec.initialState, spec.ui.toString(), "chat", true), true)
            fixture.store.saveConversation(Conversation("chat", "Графики", 1, 1, messages = listOf(
                Message("artifact", "assistant", "", 1, "complete", toolId = id, toolRevision = 1),
            )))
            fixture.store.seedOpenChat("chat")
            fixture.install()
            fixture.launch().use {
                robot.click(robot.text(R.string.tool_open))
                robot.waitUntil { fixture.model?.tools?.busy == false }
                exercise(tools, fixture)
                assertFalse(checkNotNull(tools.tool(id)).archived)
                assertEquals(0, fixture.provider.calls)
            }
        }
    } finally { fixture.remove() }
}

class ChartWorkflowTest {
    private val robot = ShellRobot("plan11-charts")
    private val title = "Продажи по месяцам"
    private val series = "Продажи"
    private val categories = listOf("Янв", "Фев", "Мар")
    private val next = "Следующий набор"

    @Test fun areaAndPieDrawTheirShapesAndFollowSavedNativeUpdates() {
        for (kind in listOf("area", "pie")) {
            val first = if (kind == "area") listOf(-4, 4, 2) else listOf(1, 3, 0)
            val second = if (kind == "area") listOf(5, 5, 5) else listOf(2, 0, 2)
            val state = state(categories, first).put("step", 0)
            val source = """
                if (input.event.actionId === 'next') {
                    var step = ++input.state.step;
                    if (step === 1) input.state.values = ${JSONArray(second)};
                    if (step === 2) {
                        input.state.categories = Array.from({length: 256}, (_, i) => String(i + 1));
                        input.state.values = Array.from({length: 256}, (_, i) => i % 2 + 1);
                    }
                    if (step === 3) {
                        input.state.categories = ${if (kind == "area") "[]" else JSONArray(categories)};
                        input.state.values = ${if (kind == "area") "[]" else "[0,0,0]"};
                    }
                    if (step === 4) { input.state.categories = []; input.state.values = []; }
                }
                return {state: input.state};
            """.trimIndent()
            val spec = ToolSpec.parse(definition(ui(kind, listOf(button(next, "next"))), state, source).toString())
            withSavedChart(spec) { store, _ ->
                inspectShape(kind, "initial", description(categories, first))
                robot.click(next)
                robot.waitUntil { JSONObject(checkNotNull(store.tool("chart")).state).getInt("step") == 1 }
                inspectShape(kind, "updated", description(categories, second))
                robot.click(next)
                val maximumLabels = (1..256).map(Int::toString)
                val maximumValues = List(256) { it % 2 + 1 }
                robot.waitFor(description(maximumLabels, maximumValues))
                assertVisible(description(maximumLabels, maximumValues))
                assertEquals(256, JSONObject(checkNotNull(store.tool("chart")).state).getJSONArray("values").length())
                robot.click(next)
                val empty = robot.text(R.string.tool_chart_empty)
                robot.waitFor(empty)
                assertVisible(empty)
                if (kind == "pie") {
                    assertVisible("$empty. ${description(categories, listOf(0, 0, 0))}")
                    robot.click(next)
                    robot.waitUntil { JSONObject(checkNotNull(store.tool("chart")).state).getJSONArray("categories").length() == 0 }
                    robot.waitUntil { robot.find(empty)?.let { it.isVisibleToUser && it.contentDescription == null } == true }
                }
            }
        }
    }

    // L3 decision 1 (showcase-lang-budget-es-v5b): the kit names the one series of a chart with the title of the chart,
    // so "Gastos por categoría" showed as the heading over the chart and again as the caption under it.
    @Test fun aChartShowsTheCaptionOfItsOneSeriesOnlyWhenTheHeadingDoesNotNameIt() {
        val values = listOf(1, 3, 2)
        // The texts of the series, and how many nodes show each text: the heading counts once, and each caption once more.
        val cases = listOf(
            listOf(title) to mapOf(title to 1),
            listOf(series) to mapOf(title to 1, series to 1),
            listOf(series, title) to mapOf(title to 2, series to 1),
        )
        for ((texts, counts) in cases) {
            val spec = ToolSpec.parse(definition(chart("bar", texts), state(categories, values)).toString())
            withSavedChart(spec) { _, _ ->
                robot.waitFor(description(categories, values, texts))
                val shown = robot.texts()
                assertEquals("Series $texts", counts, counts.keys.associateWith { text -> shown.count { it == text } })
            }
        }
    }

    @Test fun invalidChartsLeaveTheSavedAppAndRevisionIntact() {
        val initial = state(categories, listOf(1, 3, 0))
        val invalid = linkedMapOf(
            "unequal" to "input.state.values = [1];",
            "nonfinite" to "input.state.values = [1e309, 3, 0];",
            "negative" to "input.state.values = [-1, 3, 0];",
            "kind" to "return {state: input.state, ui: ${chart("unknown")}};",
            "series" to "return {state: input.state, ui: ${chart("pie", listOf(series, "Второй ряд"))}};",
            "points" to "input.state.categories = Array(257).fill('A'); input.state.values = Array(257).fill(1);",
            "work" to """
                input.state.categories = Array(256).fill('A');
                input.state.values = Array(256).fill(1);
                return {state: input.state, ui: {type: 'column', children: Array(8).fill(${chart("pie")})}};
            """.trimIndent(),
        )
        val source = invalid.entries.joinToString("\n", postfix = "\nreturn {state: input.state};") { (id, js) ->
            "if (input.event.actionId === '$id') { $js }"
        }
        val spec = ToolSpec.parse(definition(ui("pie", invalid.keys.map { button("Проверить $it", it) }), initial, source).toString())
        // JSON cannot carry Infinity through a JavaScript result. Also exercise the raw spec boundary.
        val overflowingNumber = definition(chart("pie"), initial).toString()
            .replace("\"values\":[1,3,0]", "\"values\":[1e309,3,0]")
        assertTrue("The fixture must contain the nonfinite literal", "1e309" in overflowingNumber)
        assertTrue(runCatching { ToolSpec.parse(overflowingNumber) }.isFailure)
        withSavedChart(spec) { store, fixture ->
            val before = checkNotNull(store.tool("chart"))
            val revisions = store.revisions("chart")
            for (id in invalid.keys) {
                val label = "Проверить $id"
                robot.reveal(label)
                robot.click(label)
                robot.waitUntil { fixture.model?.tools?.let { !it.busy && it.error != null } == true }
                assertEquals(id, before, store.tool("chart"))
                assertEquals(id, revisions, store.revisions("chart"))
                robot.click(robot.text(R.string.tool_dismiss))
                robot.waitUntil { fixture.model?.tools?.error == null }
            }
            assertVisible(description(categories, listOf(1, 3, 0)))
        }
    }

    private fun inspectShape(kind: String, stage: String, label: String) {
        val canvas = assertVisible(label)
        val bounds = Rect().also(canvas::getBoundsInScreen)
        val density = robot.instrumentation.targetContext.resources.displayMetrics.density
        // The plot of a chart in its card is 160 dp high (stage 5 look). A pie keeps 180 dp.
        val least = if (kind == "pie") 180 else 160
        assertTrue("Chart is not clipped: $bounds", bounds.height() >= (least * density).toInt() && bounds.width() >= (120 * density).toInt())
        robot.awaitFrames(2)
        val image = checkNotNull(robot.automation.takeScreenshot())
        try {
            fun sample(x: Float, y: Float) = image.getPixel(bounds.left + (x * bounds.width()).toInt(), bounds.top + (y * bounds.height()).toInt())
            val background = sample(.05f, .05f)
            if (kind == "area") {
                val fill = sample(.65f, .30f)
                assertNotEquals("Pixels between the value line and zero must be filled", background, fill)
                val outside = if (stage == "initial") sample(.65f, .75f) else sample(.65f, .05f)
                assertEquals("Pixels outside the area must retain the background", background, outside)
            } else {
                val first = sample(.56f, .35f)
                val second = sample(.44f, .65f)
                assertNotEquals("First slice", background, first)
                assertNotEquals("Second slice", background, second)
                assertNotEquals("Slices must be visually distinct", first, second)
                assertEquals("The pie leaves the canvas corners clear", background, sample(.05f, .95f))
            }
            val directory = File(robot.instrumentation.targetContext.getExternalFilesDir(null), "plan11-charts").apply { mkdirs() }
            File(directory, "$kind-$stage.png").outputStream().use {
                assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it))
            }
        } finally { image.recycle() }
    }

    /**
     * The chart of the population of Moscow by years from a search (the probe of 2026-11-30): a chart with more points than it labels
     * shows the range of its values, and that line read "1.237293E7 — 1.3274285E7".
     */
    @Test fun theRangeLineOfAChartShowsWholeNumbersAsDigits() {
        val years = (2016..2025).map(Int::toString)
        val people = listOf(12372930, 12480152, 12662615, 12827700, 12946607, 12979418, 13015126, 13104177, 13149803, 13274285)
        val spec = ToolSpec.parse(definition(chart("line"), state(years, people)).toString())
        withSavedChart(spec) { _, _ ->
            robot.waitFor(description(years, people))
            val shown = robot.texts()
            // The digits stand in groups of three with a thin space between them (dataValue).
            assertTrue(shown.toString(), shown.any { text -> text.filter { it.isDigit() || it == '—' } == "12372930—13274285" && 'E' !in text })
        }
    }

    /**
     * The masses of the planets (sci-a-s8 step 1, brief-plot A1 and A3): the values of a data form stand in the node, the chart draws on a log
     * scale with its quiet line, and each bar has a visible height. The state held 2^53 for each planet before.
     */
    @Test fun theMassesOfThePlanetsDrawOnALogScaleWithEachBarVisible() {
        val planets = listOf("Меркурий", "Венера", "Земля", "Марс", "Юпитер", "Сатурн", "Уран", "Нептун")
        val masses = listOf(3.3011e23, 4.8675e24, 5.9724e24, 6.4171e23, 1.8982e27, 5.6834e26, 8.681e25, 1.02413e26)
        val node = JSONObject().put("type", "chart").put("kind", "bar").put("text", title).put("categories", "categories").put("lang", "ru")
            .put("series", JSONArray(listOf(JSONObject().put("text", title).put("values", JSONArray(masses)))))
        val spec = ToolSpec.parse(definition(node, JSONObject().put("categories", JSONArray(planets)).put("values", JSONArray(List(8) { 0 }))).toString())
        // A series with a value for each category and no other: 7 values or a text value are refused.
        for (values in listOf(JSONArray(masses.drop(1)), JSONArray(masses.map { it.toString() }))) {
            val wrong = JSONObject(node.toString()).put("series", JSONArray(listOf(JSONObject().put("text", title).put("values", values))))
            assertTrue(runCatching { ToolSpec.parse(definition(wrong, JSONObject().put("categories", JSONArray(planets)).put("values", JSONArray(List(8) { 0 }))).toString()) }.isFailure)
        }
        withSavedChart(spec) { _, _ ->
            val canvas = robot.waitFor("$title. $title: " + planets.zip(masses).joinToString("") { (planet, mass) -> "$planet $mass; " })
            assertTrue(robot.texts().contains(robot.text(R.string.tool_chart_log)))
            val bounds = Rect().also(canvas::getBoundsInScreen)
            robot.awaitFrames(2)
            val image = checkNotNull(robot.automation.takeScreenshot())
            try {
                val background = image.getPixel(bounds.left + 2, bounds.top + bounds.height() / 2)
                val low = bounds.bottom - (bounds.height() * .06f).toInt()
                val bars = planets.indices.map { index -> image.getPixel(bounds.left + ((index + .5f) * bounds.width() / planets.size).toInt(), low) }
                assertTrue("Each bar has a visible height: $bars on $background", bars.none { it == background })
            } finally { image.recycle() }
        }
    }

    /** A4 (sci-a-s8 step 2): a point label never breaks inside a word. A long word gets smaller, else it is cut with "…", on one line. */
    @Test fun aLongOneWordLabelNeverBreaksInsideTheWord() {
        val labels = listOf("Кислород", "Кремний", "Алюминий", "Железо", "Кальций", "Натрий", "Электрокардиограф", "Fe")
        val values = listOf(46, 28, 8, 5, 4, 3, 2, 2)
        val spec = ToolSpec.parse(definition(chart("bar"), state(labels, values)).toString())
        withSavedChart(spec) { _, _ ->
            robot.waitFor(description(labels, values))
            // A word that fits no room at the floor size is left out of the labels (R6 of the text check): the description keeps it, and no
            // text shows a piece of it.
            val long = "Электрокардиограф"
            if (robot.find(long) == null) assertTrue(robot.texts().toString(), robot.texts().none { it.startsWith(long.take(6)) && it != long && !it.startsWith("$title.") })
            val heights = (labels.filter { it != long || robot.find(long) != null }).associateWith { label -> Rect().also(robot.reveal(label)::getBoundsInScreen).height() }
            for (label in heights.keys) assertTrue("$label: $heights", heights.getValue(label) <= heights.getValue("Fe") + 2)
        }
    }

    private fun assertVisible(label: String) = robot.reveal(label).also { assertTrue(label, it.isVisibleToUser) }

    private fun withSavedChart(spec: ToolSpec, exercise: (ToolStore, ShellFixture) -> Unit) = withSavedDataTool(robot, "chart", spec, exercise)

    private fun description(labels: List<String>, values: List<Int>, texts: List<String> = listOf(series)) = buildString {
        append("$title. ")
        texts.forEach { text -> append("$text: "); labels.zip(values).forEach { (label, value) -> append("$label $value; ") } }
    }

    private fun chart(kind: String, texts: List<String> = listOf(series)) = JSONObject().put("type", "chart").put("kind", kind)
        .put("text", title).put("categories", "categories")
        .put("series", JSONArray(texts.map { JSONObject().put("text", it).put("bind", "values") }))

    private fun ui(kind: String, controls: List<JSONObject>) = JSONObject().put("type", "column")
        .put("children", JSONArray(controls + chart(kind)))

    private fun button(text: String, id: String) = JSONObject().put("type", "button").put("text", text).put("action", id)

    private fun state(labels: List<String>, values: List<Int>) = JSONObject()
        .put("categories", JSONArray(labels)).put("values", JSONArray(values))

    private fun definition(ui: JSONObject, state: JSONObject, source: String = "return {state: input.state};") = JSONObject()
        .put("formatVersion", 3).put("title", "Графики").put("description", "Локальные данные").put("capabilities", JSONArray())
        .put("stateSchema", JSONObject("""{"categories":{"type":"array","maxItems":257,"items":"string"},"values":{"type":"array","maxItems":257,"items":"number"},"step":"number"}"""))
        .put("initialState", state.put("step", 0)).put("ui", ui).put("source", source)
}
