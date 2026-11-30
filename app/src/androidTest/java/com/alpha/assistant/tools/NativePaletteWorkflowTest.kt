package com.alpha.assistant.tools

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import androidx.core.view.WindowCompat
import com.alpha.assistant.R
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.appfile.AppFileCompiler
import kotlin.math.abs
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.alphaColorScheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * One style sheet for the whole app (docs/superpowers/specs/2026-11-30-style-system-design.md, R4). Failure case of Alpha 31: the model picked
 * `palette=` from ten vibrant schemes, so each card in the chat had its own loud color. The format still accepts a palette and a preset, because
 * the prompt names them, but neither changes a color: every generated screen takes the accent and the surfaces of the source.
 */
class NativePaletteWorkflowTest {
    private val robot = ShellRobot("native-palette")

    private fun app(theme: String, vararg children: String) =
        """{"type":"theme",$theme,"children":[{"type":"column","style":{"gap":"medium","padding":"large"},"children":[${children.joinToString(",")}]}]}"""

    /** Renders the apps one below the other, and returns a screenshot. */
    private fun render(vararg uis: String, state: String = "{}", check: (Bitmap) -> Unit) =
        robot.renderApps("palette", uis.toList(), state, Regex("\"text\":\"([^\"]+)\"").findAll(uis.last()).last().groupValues[1], check = check)

    /** A pixel inside the left part of a control, away from its label. */
    // The bounds can be those of the label inside a control, so the samples use the screen edges.
    private fun Bitmap.fill(label: String): Int = getPixel(width - 82, robot.bounds(label).centerY())

    /** A pixel of the app background, in the left padding beside a control. */
    private fun Bitmap.backgroundBeside(label: String): Int = getPixel(8, robot.bounds(label).centerY())

    private val night get() = (robot.instrumentation.targetContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES

    @Test fun eachPaletteNameAndPresetOfACompiledPlanGivesTheSameColors() {
        val compiler = AppFileCompiler(robot.instrumentation.targetContext, SandboxClient(robot.instrumentation.targetContext))
        val presets = listOf("clean", "soft", "playful")
        val frames = ToolPalettes.names.mapIndexed { index, palette ->
            val plan = """app("Palette $palette", lang="en", preset="${presets[index % presets.size]}", palette="$palette")
                |${'$'}/count = 0
                |root = Column([Text("Count " + ${'$'}/count), Button("Go $palette", action=inc(${'$'}/count), variant="filled")])
                |""".trimMargin()
            palette to checkNotNull(runBlocking { compiler.compile(plan) }.frame) { "plan of $palette" }
        }
        val shell = alphaColorScheme(night)
        val colors = mutableMapOf<String, Pair<Int, Int>>()
        // A phone shows about six apps at once.
        for (batch in frames.chunked(6)) render(*batch.map { it.second.ui }.toTypedArray(), state = batch.first().second.state) { shot ->
            for ((palette, _) in batch) colors[palette] = shot.fill("Go $palette") to shot.backgroundBeside("Go $palette")
        }
        assertEquals(ToolPalettes.names.toSet(), colors.keys)
        for ((palette, pair) in colors) {
            assertSameColor("$palette button", pair.first, shell.primary.toArgb())
            assertSameColor("$palette background", pair.second, shell.surface.toArgb())
        }
    }

    @Test fun successAndWarningStayGreenAndAmberInARedPalette() {
        render(app(""""preset":"technical","palette":"red"""",
            """{"type":"badge","text":"Saved","style":{"tone":"success"}}""",
            """{"type":"badge","text":"Over budget","style":{"tone":"warning"}}""")) { shot ->
            val success = FloatArray(3).also { ColorUtils.colorToHSL(shot.fill("Saved"), it) }
            val warning = FloatArray(3).also { ColorUtils.colorToHSL(shot.fill("Over budget"), it) }
            assertTrue("success ${success.toList()}", success[0] in 80f..160f)
            assertTrue("warning ${warning.toList()}", warning[0] in 25f..60f)
        }
    }

    @Test fun darkDrawsADarkAppInALightShell() {
        render(app(""""preset":"expressive","palette":"indigo","dark":true""", """{"type":"button","text":"Spin","action":"spin"}""")) { shot ->
            val background = shot.backgroundBeside("Spin")
            assertSameColor("the dark canvas of the source", background, alphaColorScheme(true).background.toArgb())
        }
    }

    @Test fun theCatalogAcceptsKnownPalettesAndTheGuideNamesThem() {
        fun validate(theme: String): String? {
            var diagnostic: ToolUiDiagnostic? = null
            val trace = ToolUiValidationTrace(ToolUiValidationStage.DEFINITION) { diagnostic = it }
            return runCatching { ToolUiCatalog.validate(JSONObject(app(theme, """{"type":"text","text":"Hi"}""")), JSONObject(), JSONObject(), trace) }
                .exceptionOrNull()?.let { "$it $diagnostic" }
        }
        for (name in ToolPalettes.names) assertEquals(name, null, validate(""""preset":"soft","palette":"$name","dark":false"""))
        assertEquals(null, validate(""""preset":"soft""""))
        assertTrue(validate(""""preset":"soft","dark":"yes"""") != null)
        assertTrue(validate(""""preset":"soft","palette":"neon"""") != null)
        val guidance = ToolUiCatalog.modelGuidance()
        assertTrue(ToolPalettes.names.all { it in guidance })
    }

    /** Opens a saved app with this theme in the full view. The check gets a screenshot and the status bar icon mode. */
    private fun openFullView(theme: String, check: (shot: Bitmap, lightIcons: Boolean) -> Unit) {
        val fixture = ShellFixture("native-palette-full")
        val ui = app(theme, """{"type":"button","text":"Log water","action":"log"}""")
        val spec = ToolSpec.parsePersisted("""{"formatVersion":3,"title":"Water log","description":"Palette fixture","capabilities":[],
            "stateSchema":{"count":"number"},"initialState":{"count":0},"ui":$ui,
            "source":"if(input.event.actionId==='log') input.state.count++; return {state:input.state};"}""")
        try {
            ToolStore(fixture.context, "${fixture.name}.db-tools.db").use {
                it.commitTool(ToolRecord("water", 1, 1, spec.json, spec.initialState, spec.ui.toString(), null, true), null, revision = true)
            }
            fixture.install()
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.waitUntil { !model.loading && !model.tools.busy }
                robot.instrumentation.runOnMainSync { model.openSurface("water") }
                robot.waitFor("Log water")
                robot.awaitFrames(3)
                var lightIcons = false
                scenario.onActivity { lightIcons = !WindowCompat.getInsetsController(it.window, it.window.decorView).isAppearanceLightStatusBars }
                val shot = checkNotNull(robot.automation.takeScreenshot())
                try {
                    val output = fixture.context.getExternalFilesDir("palette")
                    File(output, "full-view-${theme.hashCode()}.png").outputStream().use { shot.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    check(shot, lightIcons)
                } finally { shot.recycle() }
            }
        } finally { fixture.remove() }
    }

    private fun near(a: Int, b: Int) =
        abs(Color.red(a) - Color.red(b)) <= 2 && abs(Color.green(a) - Color.green(b)) <= 2 && abs(Color.blue(a) - Color.blue(b)) <= 2

    /**
     * Failure case: the full view drew the app color only inside the app. The status bar, the top bar with the menu, and the side margins
     * stayed the shell color. With one style sheet a palette gives the shell canvas, and the full view stays one surface.
     */
    @Test fun theFullViewPaintsTheStatusBarTopBarAndMarginsWithTheAppBackground() {
        openFullView(""""preset":"soft","palette":"green"""") { shot, _ ->
            val expected = alphaColorScheme(night).background.toArgb()
            val topBar = robot.bounds(robot.text(R.string.tool_refine)).centerY()
            for ((place, pixel) in listOf("status bar" to shot.getPixel(shot.width / 4, 4), "top bar" to shot.getPixel(8, topBar),
                    "margin" to shot.backgroundBeside("Log water")))
                assertTrue("$place ${Integer.toHexString(pixel)}, app ${Integer.toHexString(expected)}", near(pixel, expected))
        }
    }

    @Test fun aDarkAppInALightShellGetsLightStatusBarIcons() {
        openFullView(""""preset":"expressive","palette":"indigo","dark":true""") { shot, lightIcons ->
            val statusBar = shot.getPixel(shot.width / 4, 4)
            assertTrue("status bar ${Integer.toHexString(statusBar)}", ColorUtils.calculateLuminance(statusBar) < 0.1)
            assertTrue("dark status bar icons on a dark app", lightIcons)
        }
    }

    /**
     * Failure case (L1 item 6): a box in the surface color stayed white in a dark theme, and a text in surface on a light ink was white on pink.
     * On each canvas of each theme, the surface role of a drawing follows the theme, and each ink reads on it. The kit draws a text on a muted
     * shape in the default ink, which reads on that shape too: SurfaceDrawing draws it as the muted ink at MUTED_SHAPE_ALPHA.
     */
    @Test fun eachDrawingInkReadsOnTheSurfaceRoleAndTheDefaultInkOnAMutedShape() {
        val low = mutableListOf<String>()
        for (dark in listOf(false, true)) {
            val s = alphaColorScheme(dark)
            val tones = com.alpha.assistant.ui.AlphaStyle.colors(dark)
            // The canvas takes the background of the app, a card, a hero, the stage, or a role surface (NativeToolUi.ToolRoleSurface).
            val canvases = mapOf("background" to s.background, "surface" to s.surface, "surfaceContainer" to s.surfaceContainer,
                "surfaceContainerHigh" to s.surfaceContainerHigh, "secondaryContainer" to s.secondaryContainer, "primaryContainer" to s.primaryContainer,
                "surfaceVariant" to s.surfaceVariant, "errorContainer" to s.errorContainer,
                "successContainer" to tones.success.soft, "warningContainer" to tones.warning.soft)
            for ((canvas, background) in canvases) {
                val roles = s.drawingRoles(background)
                val surface = roles.getValue("surface")
                if ((ColorUtils.calculateLuminance(surface) < 0.5) != dark) low += "dark=$dark $canvas: surface ${Integer.toHexString(surface)}"
                val muted = ColorUtils.compositeColors(ColorUtils.setAlphaComponent(roles.getValue("muted"), MUTED_SHAPE_ALPHA), background.toArgb())
                if (ColorUtils.calculateContrast(roles.getValue("default"), muted) < 4.5) low += "dark=$dark $canvas: default on muted"
                for (tone in ToolUiCatalog.tones)
                    if (ColorUtils.calculateContrast(roles.getValue(tone), surface) < 4.5) low += "dark=$dark $canvas: $tone on surface"
            }
        }
        assertEquals(emptyList<String>(), low)
    }
}
