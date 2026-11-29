package com.alpha.assistant.ui

import android.graphics.Bitmap
import androidx.compose.ui.semantics.SemanticsConfiguration
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.LibraryImages
import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.appfile.AppFileCompiler
import com.alpha.assistant.voice.FakeLiveTransport
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ready screens of the content base (content base plan, C3): a spoken take shows and stores a complete template file.
 * Changed lines keep the other lines, the picture draws, and the stored file compiles with no request.
 * The controller runs this class at the phone size and at the fold size (wm size 2268x2440).
 */
class StageReadyScreenTest {
    private val fixture = ShellFixture("stage-ready-screen")
    private val robot = ShellRobot("stage-ready-screen")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    private val source get() = InstrumentationRegistry.getInstrumentation().context.assets
        .open("content/entries/test/screens/kite_wind/screen.plan").bufferedReader().use { it.readText() }
    private val take = "take(\"test.screens.kite_wind\", lang=\"ru\")\n"

    @After fun remove() = shell.remove()

    /** Waits until the stage shows each of the texts. */
    private fun awaitTexts(vararg texts: String) { robot.waitUntil(30_000) { stageTexts(robot).containsAll(texts.toList()) } }

    /** The canvas of the kite screen: a screen reader gets its title as the name. */
    private fun kiteCanvas(config: SemanticsConfiguration) = config.getOrNull(SemanticsProperties.ContentDescription)
        ?.any { name -> name == "Ветер и змей" || name.startsWith("Ветер и змей.") } == true

    @Test fun aTakenScreenShowsAsItIs() {
        ContentBase.use(testContentBase())
        try {
            shell.live(TemplateTalk(AgentScriptProvider(take))) { _, model, _ ->
                val app = shell.screen(model)
                val stored = checkNotNull(shell.finalFile(model, app.id))
                awaitTexts("Ветер и змей", "Слабый ветер держит змея низко.")
                val russian = source.lineSequence().takeWhile { it.isNotBlank() }.joinToString("\n")
                assertEquals(russian.trimEnd(), stored.trimEnd())
            }
        } finally { ContentBase.use(null) }
    }

    @Test fun aTakeInAChangeReplyReplacesTheShownScreen() {
        ContentBase.use(testContentBase())
        try {
            val first = """
                show("Змей", lang="ru", palette="blue")
                picture = picture("test.things.kite")
                caption = "Змей."
                say = "Посмотри."
            """.trimIndent() + "\n"
            val talk = TemplateTalk(AgentScriptProvider(listOf(Scripted.Text(first), Scripted.Text(take))))
            shell.live(talk) { _, model, _ ->
                val firstApp = shell.screen(model)
                shell.finalFile(model, firstApp.id)
                val count = shell.messages(model).size
                socket.say(TemplateTalk.CHANGE_REQUEST, "d2", 2_000)
                shell.waitForTheAnswer(model, count)
                val newest = shell.shown(model)
                awaitTexts("Ветер и змей", "Слабый ветер держит змея низко.")
                assertEquals(2, talk.calls.size)
                assertFalse("the taken screen is a new app", newest.id == firstApp.id)
                val stored = checkNotNull(shell.finalFile(model, newest.id))
                val russian = source.lineSequence().takeWhile { it.isNotBlank() }.joinToString("\n")
                assertEquals(russian.trimEnd(), stored.trimEnd())
                assertTrue("the first app stays in the store", model.tools.tools.any { it.id == firstApp.id })
            }
        } finally { ContentBase.use(null) }
    }

    @Test fun aTakenScreenWithChangedLinesShowsThem() {
        ContentBase.use(testContentBase())
        try {
            val reply = """
                take("test.screens.kite_wind", lang="en", title="A kite on the wind")
                caption = "The wind lifts the kite into the sky."
                say = "Watch the kite."
            """.trimIndent() + "\n"
            shell.live(TemplateTalk(AgentScriptProvider(reply))) { _, model, _ ->
                val app = shell.screen(model)
                val stored = checkNotNull(shell.finalFile(model, app.id)).lines()
                awaitTexts("A kite on the wind", "The wind lifts the kite into the sky.")
                assertEquals("scene(\"A kite on the wind\", lang=\"en\", palette=\"blue\")", stored.first())
                assertTrue("caption = \"The wind lifts the kite into the sky.\"" in stored)
                assertTrue("say = \"Watch the kite.\"" in stored)
                val english = source.substringAfter("\n\n").lines()
                for (name in listOf("s1", "s2")) {
                    assertEquals(english.first { it.startsWith("$name = ") }, stored.first { it.startsWith("$name = ") })
                }
            }
        } finally { ContentBase.use(null) }
    }

    @Test fun aTakenScreenDrawsAPictureOfTheBase() {
        ContentBase.use(testContentBase())
        try {
            shell.live(TemplateTalk(AgentScriptProvider(take))) { scenario, model, _ ->
                val app = shell.screen(model)
                shell.finalFile(model, app.id)
                awaitTexts("Ветер и змей", "Слабый ветер держит змея низко.")
                val stored = shell.stored(model, app.id)
                val spec = ToolSpec.parsePersisted(stored.spec)
                val drawn = runBlocking {
                    SandboxClient(fixture.context).execute(spec.source, JSONObject().put("artifactId", stored.id)
                        .put("revision", stored.revision).put("state", JSONObject(stored.state))
                        .put("event", JSONObject().put("type", "open")).toString())
                }
                assertEquals(drawn.message, "OK", drawn.status)
                val surfaces = JSONObject(checkNotNull(drawn.json)).getJSONObject("surfaces")
                assertTrue(surfaces.toString(), "test.things.kite" in LibraryImages.ids(surfaces))
                robot.waitUntil(30_000) {
                    readStage(robot) { nodes -> nodes.any { kiteCanvas(it.config) } }
                }
                robot.awaitFrames(30)
                val canvas = checkNotNull(robot.composedBoundsIn(scenario, "dialogue_stage") { kiteCanvas(it) })
                val origin = IntArray(2)
                scenario.onActivity { it.window.decorView.getLocationOnScreen(origin) }
                val shot = checkNotNull(robot.automation.takeScreenshot())
                try {
                    val size = if (fixture.context.resources.configuration.smallestScreenWidthDp < 600) "phone" else "fold"
                    File(checkNotNull(fixture.context.getExternalFilesDir("ready-screen")), "kite-wind-$size.png").outputStream().use {
                        check(shot.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                    // The upper middle of the canvas holds the kite above its string.
                    val width = canvas.width() / 3
                    val height = canvas.height() / 4
                    val pixels = IntArray(width * height)
                    shot.getPixels(pixels, 0, width, origin[0] + canvas.left + canvas.width() / 3,
                        origin[1] + canvas.top + canvas.height() / 3, width, height)
                    assertTrue("the kite area has more than one color", pixels.any { it != pixels.first() })
                } finally { shot.recycle() }
            }
        } finally { ContentBase.use(null) }
    }

    @Test fun aStoredTakenScreenCompilesAgainWithNoRequest() {
        ContentBase.use(testContentBase())
        try {
            shell.live(TemplateTalk(AgentScriptProvider(take))) { _, model, _ ->
                val app = shell.screen(model)
                val stored = checkNotNull(shell.finalFile(model, app.id))
                assertFalse(stored.contains("take("))
                val base = ContentBase.get(fixture.context)
                assertTrue(base.named(stored).any { it.getString("id") == "test.things.kite" })
                // A candidate line of the task alone gives the screen with no text, and a reply that takes it gives its text and its pictures.
                assertFalse(base.named("- test.screens.kite_wind (screen): a kite").single { it.getString("id") == "test.screens.kite_wind" }.has("text"))
                val taken = base.named(null, take)
                assertTrue(taken.single { it.getString("id") == "test.screens.kite_wind" }.has("text"))
                assertTrue(taken.any { it.getString("id") == "test.things.kite" })
                val compiler = AppFileCompiler(fixture.context, SandboxClient(fixture.context))
                assertEquals("", compiler.task)
                val compiled = runBlocking { compiler.compile(stored) }
                assertEquals(compiled.faults.toString(), "ok", compiled.status)
                assertEquals("scene", compiled.template)
            }
        } finally { ContentBase.use(null) }
    }
}
