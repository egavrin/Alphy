package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.SurfaceLabels
import com.alpha.assistant.tools.TextRecord
import com.alpha.assistant.tools.send
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.ui.TemplateTalk.Companion.APP_REQUEST
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.FakeLiveTransport
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The one text check (docs/superpowers/specs/2026-12-01-text-check-design.md) on screens of the stage of the voice mode: the red cases of the
 * design, the record when it is off, the gate of the fixed screens, and the survey of plans that adb pushes. A fault of a text that the host
 * placed fails the gate. A fault of a drawing of a model is counted in the output and fails nothing.
 */
class TextCheckTest {
    private val robot = ShellRobot("text-check")
    private val arguments = InstrumentationRegistry.getArguments()
    private val out by lazy { File(robot.instrumentation.targetContext.getExternalFilesDir(null), "text-check").apply { mkdirs() } }

    @After fun off() { TextRecord.on = false; TextRecord.clear(); SurfaceLabels.on = true }

    /**
     * The four known faults of the design, each a tracked fixture: the labels of the eight-bar chart over each other, the legend that cut a
     * series name, a light label on a pale ellipse of a picture in the dark theme, and a text on a text in a scene. Since S4 the host also
     * places the labels of a model, so the last two have no fault either.
     */
    @Test fun theRedCasesOfTheDesign() {
        val failures = ArrayList<String>()
        screens(listOf("eight-bars", "cut-legend", "text-on-text", "pale-ellipse").map(::fixture), widths = listOf(PHONE)) { plan, theme, _, result ->
            val faults = result.faults
            when (plan.name) {
                "eight-bars", "cut-legend" -> if (result.host.isNotEmpty()) failures += "${plan.name} $theme: ${result.host}"
                // S4: the later text of a scene of a model moves off the earlier one, and the light hex label on the pale ellipse gets an edge.
                "text-on-text", "pale-ellipse" -> if (faults.isNotEmpty()) failures += "${plan.name} $theme: $faults"
            }
        }
        assertEquals(failures.joinToString("\n"), emptyList<String>(), failures)
    }

    /**
     * S4 (docs/superpowers/plans/2026-12-01-system-fixes.md): the stored model screens of the survey with a label on a text (a chip of a part
     * and a label of a picture), on a line, on an arrow (the axis title of a survey screen put on its axis), past the edge, and faint in the light
     * and the dark theme. With the placement off each one has its fault, and with it on no screen has a fault of a drawing.
     */
    @Test fun theHostPlacesTheLabelsOfAModel() {
        val cases = mapOf("s4-chip-on-text" to (TextCheck.ON_A_TEXT to "изменение во времени"), "s4-label-on-text" to (TextCheck.ON_A_TEXT to "Тройная точка"),
            "s4-label-on-line" to (TextCheck.ON_A_LINE to "1-я оболочка"), "s4-label-on-arrow" to (TextCheck.ON_AN_ARROW to "Температура"),
            "s4-label-past-edge" to (TextCheck.CUT to "Критическая точка"), "s4-faint-label" to (TextCheck.FAINT to "Солнце"), "s4-faint-dark" to (TextCheck.FAINT to "≈ 68%"))
        val plans = cases.keys.map(::fixture)
        val before = HashSet<String>()
        val failures = ArrayList<String>()
        for (on in listOf(false, true)) {
            SurfaceLabels.on = on
            screens(plans, widths = listOf(PHONE)) { plan, theme, _, result ->
                val drawings = result.faults.filterNot { it.host }
                if (on) { if (drawings.isNotEmpty()) failures += "${plan.name} $theme: $drawings" }
                else { val (kind, text) = cases.getValue(plan.name); if (drawings.any { it.kind == kind && it.text == text }) before += plan.name }
            }
        }
        // Each red case is red with the placement off, in one theme at least.
        cases.keys.filterNot(before::contains).forEach { failures += "$it: no fault ${cases.getValue(it)} with the placement off" }
        assertEquals(failures.joinToString("\n"), emptyList<String>(), failures)
    }

    /**
     * The owner's galaxy of 2026-12-02: the label of a leader line on a dark picture. With the placement off it has the fault on a picture, and
     * with it on it stands on a plate and the drawing has no fault. The screens go to text-check/pictures for the look.
     */
    @Test fun aLabelOnAPictureStandsOnAPlate() {
        val failures = ArrayList<String>()
        for (on in listOf(false, true)) {
            SurfaceLabels.on = on
            screens(listOf(fixture("s4-label-on-picture")), widths = listOf(PHONE, WIDTHS.last()), pictures = if (on) "plate" else "bare") { _, theme, width, result ->
                val drawings = result.faults.filterNot { it.host }
                if (on && drawings.isNotEmpty()) failures += "$theme $width: $drawings"
                if (!on && drawings.none { it.kind == TextCheck.ON_A_PICTURE && it.text == "Солнечная система" }) failures += "$theme $width: no fault on a picture with the plate off: $drawings"
            }
        }
        assertEquals(failures.joinToString("\n"), emptyList<String>(), failures)
    }

    /** R2: with the record off, the screens draw and nothing is kept. */
    @Test fun theRecordKeepsNothingWhenItIsOff() {
        TextRecord.clear()
        screens(listOf("eight-bars", "cut-legend", "pale-ellipse").map(::fixture), widths = listOf(PHONE), themes = listOf("light"), record = false) { _, _, _, _ -> }
        assertEquals(0, TextRecord.kept)
    }

    /**
     * R7: the template plans of the tests and the tracked model screens in both themes at 360 dp, 411 dp, and the fold size. A fault of a text
     * that the host placed fails. The faults of drawings go to text-check/gate.json in the external files directory of the app.
     */
    @Test fun noFixedScreenHasAFaultOfAHostText() {
        val assets = robot.instrumentation.context.assets
        val plans = listOf("appfile/template", "style", "text-check").flatMap { folder ->
            checkNotNull(assets.list(folder)).filter { it.endsWith(".plan") }.sorted().map { Plan("$folder/${it.removeSuffix(".plan")}", robot.testAsset("$folder/$it")) }
        }
        val host = ArrayList<String>()
        val drawings = ArrayList<JSONObject>()
        screens(plans) { plan, theme, width, result ->
            result.host.forEach { host += "${plan.name} $theme $width: $it" }
            result.faults.filterNot { it.host }.forEach { drawings += it.json().put("plan", plan.name).put("theme", theme).put("width", width) }
        }
        File(out, "gate.json").writeText(JSONObject().put("screens", plans.size * 6).put("drawingFaults", drawings.size).put("faults", drawings).toString(2))
        println("text check gate: ${plans.size * 6} screens, ${drawings.size} faults of drawings, ${host.size} of host texts")
        assertEquals(host.joinToString("\n"), emptyList<String>(), host)
    }

    /**
     * R5: the survey of the plans in the folder text-plans of the external files directory, which adb puts there. Each screen gives one line
     * of text-check/survey-<tag>.jsonl, and with `-e textPictures true` its picture in text-check/pictures. Skipped with no `-e textTag`.
     */
    @Test fun eachPushedPlanGivesItsFaults() {
        val tag = arguments.getString("textTag")
        assumeTrue("no -e textTag", tag != null)
        val plans = robot.pushedPlans("text-plans").map { Plan(it.nameWithoutExtension, it.readText()) }
        assumeTrue("no files in text-plans", plans.isNotEmpty())
        val widths = arguments.getString("textWidths")?.split(',')?.map { name -> WIDTHS.single { it.name == name } } ?: WIDTHS
        val pictures = arguments.getString("textPictures") != null
        // `-e labelsOff true` draws the screens with no placement of model labels (S4), for the count and the pictures before.
        SurfaceLabels.on = arguments.getString("labelsOff") == null
        val survey = File(out, "survey-$tag.jsonl").apply { delete() }
        // A plan whose screen does not come gives a line with its error, and the survey goes on.
        val missed = { plan: Plan, theme: String, width: String, error: String ->
            survey.appendText(JSONObject().put("plan", plan.name).put("theme", theme).put("width", width).put("error", error.take(300)).toString() + "\n")
        }
        screens(plans, widths, pictures = if (pictures) tag else null, missed = missed) { plan, theme, width, result ->
            survey.appendText(JSONObject().put("plan", plan.name).put("theme", theme).put("width", width).put("faults", result.json())
                .put("exempt", org.json.JSONArray(result.exempt.sorted())).toString() + "\n")
        }
    }

    private class Plan(val name: String, val text: String) {
        /** A whole app (a free plan) takes the way of an app request. Each other text is the reply of a template call. */
        val app get() = text.lineSequence().first { it.isNotBlank() && !it.startsWith("#") }.trimStart().startsWith("app(")
    }

    /** A width of the screen: its name, its width in dp, and the size of `wm size` (null for the size of the device, 411 dp here). */
    private class Width(val name: String, val dp: Int, val size: ((Float) -> String)?)

    private fun fixture(name: String) = Plan(name, robot.testAsset("text-check/$name.plan"))

    /** The template call answers with the plan that the stage draws now, also its repair call. */
    private class CurrentPlan : ChatProvider {
        @Volatile var text = ""
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) = Scripted.Text(text).send(emit)
    }

    /**
     * Draws each plan on the stage of the voice mode at each of [widths] in each of [themes], reads the text check of its settled frame, and
     * gives it to [each] with the name of the theme and of the width. Template plans share a launch, [SCREENS_PER_LAUNCH] at most. With [pictures]
     * the screen of each plan goes to text-check/pictures/<plan>-<theme>-<width>-<pictures>.png.
     */
    private fun screens(plans: List<Plan>, widths: List<Width> = WIDTHS, themes: List<String>? = null, record: Boolean = true, pictures: String? = null,
        missed: ((Plan, String, String, String) -> Unit)? = null, each: (Plan, String, String, TextCheckResult) -> Unit) {
        TextRecord.on = record
        // The set and show plans name the test pictures of the base (StageSetTest).
        ContentBase.use(testContentBase())
        try { atWidths(widths) { width ->
            robot.inEachTheme(themes) { theme ->
                val (apps, templates) = plans.partition { it.app }
                (templates.chunked(SCREENS_PER_LAUNCH) + apps.map { listOf(it) }).forEach { group ->
                    draw(group, missed?.let { miss -> { plan: Plan, error: String -> miss(plan, theme, width.name, error) } }) { plan, result ->
                        if (pictures != null) robot.saveScreen(File(File(out, "pictures").apply { mkdirs() }, "${plan.name}-$theme-${width.name}-$pictures.png"))
                        each(plan, theme, width.name, result)
                    }
                }
            }
        } } finally { ContentBase.use(null) }
    }

    /**
     * One launch of the voice mode that shows [plans] one after another: a template plan by a spoken screen request, an app by an app request.
     * A screen that does not come fails, or goes to [missed] when it is given.
     */
    private fun draw(plans: List<Plan>, missed: ((Plan, String) -> Unit)? = null, each: (Plan, TextCheckResult) -> Unit) {
        val socket = FakeLiveTransport()
        val shell = TemplateShell(ShellFixture("text-check"), robot, socket)
        val current = CurrentPlan()
        val app = plans.singleOrNull()?.takeIf { it.app }
        try {
            shell.live(TemplateTalk(current, plans = AgentScriptProvider(app?.text ?: appFilePlan("calc")))) { scenario, model, _ ->
                plans.forEachIndexed { index, plan ->
                    current.text = plan.text
                    // A request may also change the screen on the stage: then its app keeps its id and gets a new revision.
                    fun stage() = model.stageToolId?.let { id -> id to model.tools.tools.firstOrNull { it.id == id }?.revision }
                    val before = stage()
                    socket.say(if (plan.app) APP_REQUEST else SCREEN_REQUEST, "d${index + 1}", 100L + index * 2_000)
                    val failure = runCatching { robot.waitUntil(60_000) { stage().let { it != null && it != before } && !model.tools.busy } }.exceptionOrNull()?.let {
                        AssertionError("${plan.name} ($index): stage ${stage()} before $before busy ${model.tools.busy} " +
                            shell.messages(model).takeLast(3).map { m -> "${m.role} ${m.status} ${m.text.take(80)}" }, it)
                    }
                    if (failure != null) { missed?.invoke(plan, failure.message.orEmpty()) ?: throw failure; return@forEachIndexed }
                    shell.finalFile(model, checkNotNull(model.stageToolId))
                    // A frame inside the open transition of the screen holds faint colors (PlotWorkflowTest settled).
                    robot.awaitFrames(40)
                    var result: TextCheckResult? = null
                    scenario.onActivity { result = TextCheck.read(robot, it) }
                    each(plan, checkNotNull(result))
                }
            }
        } finally { shell.remove() }
    }

    /** Runs [block] at each of [widths] by `wm size`, and gives the device its size of before at the end. */
    private fun atWidths(widths: List<Width>, block: (Width) -> Unit) {
        val before = Regex("""Override size: (\S+)""").find(robot.shell("wm size"))?.groupValues?.get(1)
        val density = robot.instrumentation.targetContext.resources.displayMetrics.density
        try {
            for (width in widths) {
                robot.shell("wm size ${width.size?.invoke(density) ?: "reset"}")
                robot.waitUntil { abs(robot.instrumentation.targetContext.resources.configuration.screenWidthDp - width.dp) <= 1 }
                block(width)
            }
        } finally { robot.shell("wm size ${before ?: "reset"}") }
    }

    private companion object {
        /** Each screen of a launch stays in its library: 227 screens in one launch ran out of memory. */
        const val SCREENS_PER_LAUNCH = 40
        val PHONE = Width("411dp", 411, null)
        /** 360 dp of a small phone, the device width, and the size of a fold that the look sheets use (chat-look.sh). */
        val WIDTHS = listOf(Width("360dp", 360) { density -> "${(360 * density).roundToInt()}x2400" }, PHONE, Width("fold", 756) { "1984x2160" })
    }
}
