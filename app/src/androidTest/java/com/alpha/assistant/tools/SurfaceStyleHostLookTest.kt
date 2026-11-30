package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Picture
import android.os.SystemClock
import androidx.compose.material3.ColorScheme
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.GraphicsSession
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.appfile.AppFileCompiler
import com.alpha.assistant.ui.AlphaDarkColors
import com.alpha.assistant.ui.AlphaLightColors
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * R7 and R8 of the style pass (docs/superpowers/specs/2026-11-30-one-style-host-design.md, section 5.2). Each fixture is drawn by a real
 * producer: two kit apps with drawings, a kit game and a JS game, a JS screen, and a course scene (a JS slide scene). With `-e styleTag TAG`
 * the open frame of each surface goes through the drawer of the stage at phone and fold size, light and dark, into
 * look/host-<fixture>-<theme>-<size>-<tag>.png of the external files directory. With `-e styleTiming TAG` the test draws 200 frames of a
 * game with more than 100 shapes and logs the median draw time. With neither argument both tests are skipped.
 */
@RunWith(AndroidJUnit4::class)
class SurfaceStyleHostLookTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private fun asset(path: String) = instrumentation.context.assets.open(path).bufferedReader().use { it.readText() }

    /** The surfaces and the open frame of a kit app file. */
    private fun kit(path: String): List<Pair<ToolSurface, JSONArray>> {
        val frame = checkNotNull(runBlocking { AppFileCompiler(context, SandboxClient(context)).compile(asset(path)) }.frame) { path }
        val drawing = JSONObject(checkNotNull(frame.drawing))
        return frame.spec.surfaces.values.map { it to drawing.getJSONObject(it.id).getJSONArray("commands") }
    }

    /** The surfaces and a frame of a JS definition after [frames] frame events, with a viewport of [viewport] for a viewport surface. */
    private fun js(definition: JSONObject, frames: Int, viewport: Pair<Int, Int>? = null, start: Boolean = false): List<Pair<ToolSurface, JSONArray>> = runBlocking {
        val session = GraphicsSession(context)
        try {
            val declared = definition.getJSONArray("surfaces").let { list -> (0 until list.length()).map { list.getJSONObject(it) } }
                .map { ToolSurface(it.getString("id"), it.getInt("width"), it.getInt("height"), sizing = it.optString("sizing", "fixed")) }
            val surfaces = declared.map { if (it.sizing == "viewport" && viewport != null) it.copy(width = viewport.first, height = viewport.second) else it }
            var json = JSONObject(checkNotNull(session.open(definition.getString("source"), definition.getJSONObject("initialState").toString()).json))
            suspend fun send(event: JSONObject) { json = JSONObject(checkNotNull(session.event(event, json.getJSONObject("state").toString()).json) { event.toString() }) }
            surfaces.filter { it.sizing == "viewport" }.forEach { send(GraphicsContract.viewport(it)) }
            if (start) send(GraphicsContract.event("start", surfaceId = surfaces[0].id))
            repeat(frames) { send(GraphicsContract.event("frame", 16, surfaceId = surfaces[0].id)) }
            surfaces.map { it to json.getJSONObject("surfaces").getJSONObject(it.id).getJSONArray("commands") }
        } finally { session.close() }
    }

    private val fixtures: Map<String, (Boolean) -> List<Pair<ToolSurface, JSONArray>>> = linkedMapOf(
        "app-lesson" to { _ -> kit("appfile/lesson.plan") },
        "app-shapes" to { _ -> kit("appfile/shapes.plan") },
        "game-bridge" to { _ -> kit("style-host/game-bridge.plan") },
        "game-arkanoid" to { fold -> js(JSONObject(asset("runtime-replay/s4-r1-97175fb354df.json")), 40, if (fold) 900 to 1000 else 412 to 800, start = true) },
        "js-stars" to { _ -> js(JSONObject(asset("behavior-replay/grid-with-progress-surface.json")).getJSONObject("spec"), 0) },
        "course-moon" to { _ -> js(JSONObject(asset("style-host/course-moon.json")), 30) },
    )

    /** The drawing of the stage: the pass of the one style and the drawer, as NativeToolSurface draws a surface. */
    private fun draw(canvas: Canvas, surface: ToolSurface, commands: JSONArray, width: Float, height: Float, roles: Map<String, Int>) =
        drawSurfaceFrame(canvas, surface, SurfaceStyle.styled(surface, commands), width, height, roles)

    @Test fun eachProducerGivesItsPictureInBothThemes() {
        val tag = InstrumentationRegistry.getArguments().getString("styleTag")
        assumeTrue("no -e styleTag", tag != null)
        val out = File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val counts = File(out, "classes-$tag.txt").apply { writeText("") }
        for ((name, made) in fixtures) for ((size, width) in listOf("phone" to 1000, "fold" to 1800)) {
            val surfaces = made(size == "fold")
            // R7: the classes of the commands of each fixture, as the pass gives them.
            for ((surface, commands) in surfaces) {
                val classes = mutableListOf<String>()
                SurfaceStyle.pass(surface, commands, classes)
                counts.appendText("$name ${surface.id} $size ${classes.groupingBy { it }.eachCount().toSortedMap()}\n")
            }
            for ((theme, scheme) in listOf("light" to AlphaLightColors, "dark" to AlphaDarkColors)) for ((surface, commands) in surfaces)
                picture(File(out, "host-$name-${surface.id}-$theme-$size-$tag.png"), surface, commands, width, scheme)
        }
    }

    /**
     * The pictures of the differences of R1 that no named difference explains. With `-e styleFrames "screen:frame,..."` each named frame of
     * files/style-golden/a31-styled.json (Alpha 31) and of files/style-golden/pass.json (the pass) goes to the drawer at phone size, light and
     * dark, into look/golden-<screen>-<frame>-<a31|host>-<theme>.png. Both lists are styled already, so the drawer gets them with no pass.
     */
    @Test fun theNamedGoldenFramesGiveTheirPictures() {
        val names = InstrumentationRegistry.getArguments().getString("styleFrames")
        assumeTrue("no -e styleFrames", names != null)
        val folder = File(context.getExternalFilesDir(null), "style-golden")
        val out = File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        fun screens(file: String) = JSONArray(File(folder, file).readText()).let { list -> (0 until list.length()).map { list.getJSONObject(it) } }.associateBy { it.getString("name") }
        val sources = listOf("a31" to screens("a31-styled.json"), "host" to screens("pass.json"))
        for (one in checkNotNull(names).split(",")) {
            val (name, at) = one.split(":").let { it[0] to it[1].toInt() }
            val declared = checkNotNull(sources[0].second[name]) { name }.getJSONArray("surfaces").getJSONObject(0)
            val surface = ToolSurface(declared.getString("id"), declared.getInt("width"), declared.getInt("height"))
            for ((source, screens) in sources) {
                val commands = checkNotNull(screens[name]) { name }.getJSONArray("frames").getJSONObject(at).getJSONObject("commands").getJSONArray(surface.id)
                for ((theme, scheme) in listOf("light" to AlphaLightColors, "dark" to AlphaDarkColors))
                    picture(File(out, "golden-${name.replace('/', '_')}-$at-$source-$theme.png"), surface, commands, 1000, scheme, pass = false)
            }
        }
    }

    /** The picture of [commands] on [surface] at [width] pixels on the surface color of [scheme] into [file], through the pass when [pass]. */
    private fun picture(file: File, surface: ToolSurface, commands: JSONArray, width: Int, scheme: ColorScheme, pass: Boolean = true) {
        val height = Math.round(width * surface.height.toFloat() / surface.width)
        val roles = scheme.drawingRoles(scheme.surface)
        val picture = Picture()
        picture.beginRecording(width, height).let { canvas ->
            canvas.drawColor(scheme.surface.toArgb())
            if (pass) draw(canvas, surface, commands, width.toFloat(), height.toFloat(), roles)
            else drawSurfaceFrame(canvas, surface, commands, width.toFloat(), height.toFloat(), roles)
        }
        picture.endRecording()
        val shot = Bitmap.createBitmap(picture)
        file.outputStream().use { shot.copy(Bitmap.Config.ARGB_8888, false).compress(Bitmap.CompressFormat.PNG, 100, it) }
        shot.recycle()
    }

    @Test fun aGameFrameOfMoreThan100ShapesDrawsInItsTime() {
        val tag = InstrumentationRegistry.getArguments().getString("styleTiming")
        assumeTrue("no -e styleTiming", tag != null)
        val definition = JSONObject(asset("style-host/bricks.json"))
        val surface = ToolSurface("main", 360, 640)
        val frames = runBlocking {
            val session = GraphicsSession(context)
            try {
                var state = definition.getJSONObject("initialState").toString()
                var json = JSONObject(checkNotNull(session.open(definition.getString("source"), state).json))
                (0 until 200).map {
                    json = JSONObject(checkNotNull(session.event(GraphicsContract.event("frame", 16), json.getJSONObject("state").toString()).json))
                    json.getJSONObject("surfaces").getJSONObject("main").getJSONArray("commands")
                }
            } finally { session.close() }
        }
        check(frames[0].length() >= 100) { "the game draws ${frames[0].length()} shapes" }
        val log = File(File(context.getExternalFilesDir(null), "look").apply { mkdirs() }, "timing-$tag.txt").apply { writeText("") }
        for ((theme, scheme) in listOf("light" to AlphaLightColors, "dark" to AlphaDarkColors)) {
            // One budget for the life of the game on the screen (R8). Each frame is a new array, as each reply of a running game.
            val budget = SurfaceStyle.Budget()
            val spans = frames.map { commands -> span(surface, JSONArray(commands.toString()), scheme) { SurfaceStyle.styled(surface, it, budget) } }
            log.appendText("style timing $tag $theme game shapes=${frames[0].length()} ${medians(spans)}\n")
        }
        // A resting and a running template scene: Alpha 31 drew its styled frames (a31-styled.json), the host draws the pass of the kit frames
        // (new-kit.json). A resting scene draws one array again and again, a running one a new array of its next frame each time.
        val golden = File(context.getExternalFilesDir(null), "style-golden")
        if (!File(golden, "new-kit.json").exists() || !File(golden, "a31-styled.json").exists()) return
        fun screen(file: String, name: String) = JSONArray(File(golden, file).readText()).let { list -> (0 until list.length()).map(list::getJSONObject).first { it.getString("name") == name } }
        for ((label, name) in listOf("resting" to "style/tree.plan", "running" to "style/ramp.plan")) for ((theme, scheme) in listOf("light" to AlphaLightColors, "dark" to AlphaDarkColors)) {
            // The before and after draws alternate, so that a slow phase of the emulator falls on both.
            val sources = listOf("before" to "a31-styled.json", "after" to "new-kit.json").map { (source, file) ->
                val one = screen(file, name)
                val declared = one.getJSONArray("surfaces").getJSONObject(0)
                val scene = ToolSurface(declared.getString("id"), declared.getInt("width"), declared.getInt("height"), style = declared.optString("style").ifEmpty { null })
                Triple(source, scene, one.getJSONArray("frames").let { list -> (0 until list.length()).map { list.getJSONObject(it).getJSONObject("commands").getJSONArray(scene.id) } })
            }
            val budget = SurfaceStyle.Budget()
            val spans = sources.map { mutableListOf<List<Double>>() }
            for (at in 0 until 200) sources.forEachIndexed { index, (source, scene, lists) ->
                val commands = if (label == "running") JSONArray(lists[at % lists.size].toString()) else lists[0]
                spans[index] += span(scene, commands, scheme) { if (source == "after") SurfaceStyle.styled(scene, it, budget) else it }
            }
            sources.forEachIndexed { index, (source, _, lists) ->
                log.appendText("style timing $tag $theme $label ${name.substringAfter('/')} $source frames=${lists.size} ${medians(spans[index])}\n")
            }
        }
    }

    /** The times in us of one draw of [commands] on [surface] at a width of 1000 in [scheme]: all, the [style] step, the record, the render. */
    private fun span(surface: ToolSurface, commands: JSONArray, scheme: ColorScheme, style: (JSONArray) -> JSONArray): List<Double> {
        val width = 1000
        val height = Math.round(width * surface.height.toFloat() / surface.width)
        val picture = Picture()
        val canvas = picture.beginRecording(width, height)
        // The span holds the pass, the drawer, and the render of its picture: a shadow and a gradient cost at the render.
        val start = SystemClock.elapsedRealtimeNanos()
        val styled = style(commands)
        val passed = SystemClock.elapsedRealtimeNanos()
        drawSurfaceFrame(canvas, surface, styled, width.toFloat(), height.toFloat(), scheme.drawingRoles(scheme.surface))
        picture.endRecording()
        val recorded = SystemClock.elapsedRealtimeNanos()
        val shot = Bitmap.createBitmap(picture)
        val end = SystemClock.elapsedRealtimeNanos()
        shot.recycle()
        return listOf(end - start, passed - start, recorded - passed, end - recorded).map { it / 1000.0 }
    }

    private fun medians(spans: List<List<Double>>): String {
        fun at(index: Int, share: Double) = spans.map { it[index] }.sorted()[(spans.size * share).toInt()]
        return "median_us=${at(0, 0.5)} p90_us=${at(0, 0.9)} pass_us=${at(1, 0.5)} record_us=${at(2, 0.5)} render_us=${at(3, 0.5)}"
    }
}
