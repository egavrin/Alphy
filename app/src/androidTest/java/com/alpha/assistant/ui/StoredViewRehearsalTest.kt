package com.alpha.assistant.ui

import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.tools.three.StoredScene
import com.alpha.assistant.tools.three.ThreeSceneWebView
import com.alpha.assistant.voice.FakeLiveTransport
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.awaitCancellation
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test

/**
 * Views plan R6 and R7, a rehearsal with scripted replies: a view of the routing decision opens a stored scene or a ready screen with no screen
 * call, an unknown id runs the present path, a scene that fails gives its place to the drawn screen, and a spoken press runs an action of the
 * shown scene. The search is the word match of the test base, so the views do not depend on the embedding model.
 */
class StoredViewRehearsalTest {
    private val fixture = ShellFixture("stored-view")
    private val robot = ShellRobot("stored-view")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)

    @Before fun base() {
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
    }

    @After fun remove() {
        try { shell.remove() } finally {
            ContentBase.use(null)
            LibrarySearch.use(null)
            LibrarySearch.failedScenes.clear()
        }
    }

    /**
     * The scripted provider of a view talk. The routing call answers [NIGHT] and [MISSING] with a press, and each other request with a screen that
     * names the view that [view] picks from the listed views. A generation call of the early plan waits for its
     * cancel when [holdEarly] is true. [calls] holds each other generation call: a template call gets no template, and a plan call a free plan.
     */
    private class ViewTalk(private val view: (List<ChatToolReply.StoredView>) -> String, private val holdEarly: Boolean = true) : ChatProvider {
        val calls = CopyOnWriteArrayList<CloudRequest>()
        val views = CopyOnWriteArrayList<List<ChatToolReply.StoredView>>()
        /** The elapsed realtime of each routing reply. */
        val replied = CopyOnWriteArrayList<Long>()
        private val templates = AgentScriptProvider(com.alpha.assistant.ui.NO_TEMPLATE)
        private val plans = AgentScriptProvider(appFilePlan("calc"))
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            val stage = request.generationStage
            if (stage != null) {
                if (holdEarly && TemplateTalk.EARLY_BRIEF in request.turns.last().text) awaitCancellation()
                calls += request
                return (if (stage == APP_FILE_TEMPLATE) templates else plans).respond(key, request, session, emit)
            }
            views += request.views
            val decision = when (request.decisionContext?.originalUserTurn?.text) {
                NIGHT -> chatDecision("press", PRESSED, "Ночная сторона")
                MISSING -> chatDecision("press", PRESSED, "Взлететь")
                else -> JSONObject(chatDecision("screen", ANSWER, "The thing in 3D")).put("show", true).put("family", "explain")
                    .put("view", view(request.views)).toString()
            }
            replied += SystemClock.elapsedRealtime()
            emit(CloudEvent.RoundComplete(decision, false))
        }
    }

    /** The time of the next spoken turn of the talk: each turn comes later than the one before it. */
    private var spokenAt = 100L

    private fun spoken(model: ShellViewModel, text: String, id: String) {
        val count = shell.messages(model).size
        socket.say(text, id, spokenAt)
        spokenAt += 2_000
        shell.waitForTheAnswer(model, count)
    }

    /** The stored scene of the message of the latest answer, or null. A drawn screen completes its message before the list refresh. */
    private fun answerScene(model: ShellViewModel) = shell.messages(model).last().toolId?.let { id ->
        robot.waitUntil(10_000) { model.tools.tools.any { it.id == id } }
        shell.stored(model, id)
    }?.let { ToolSpec.availablePersisted(it)?.storedScene }

    @Test fun aListedSceneOpensWithNoScreenCallAndAPressRunsItsAction() {
        assumeTrue(ThreeSceneWebView.available())
        val talk = ViewTalk({ views -> views.single { it.id == EARTH_ID }.id })
        shell.live(talk) { _, model, _ ->
            spoken(model, EARTH, "d1")
            assertTrue(talk.views.first().any { it.id == EARTH_ID && it.line.contains("Actions: Night side, Clouds, Where we are.") })
            assertEquals(EARTH_ID, answerScene(model)?.id)
            assertEquals(ANSWER, shell.messages(model).last().text)
            assertEquals(shell.messages(model).last().toolId, model.stageToolId)
            assertEquals(emptyList<CloudRequest>(), talk.calls)
            // The stage has no button row: the actions are the controls of the shown screen.
            val screen = checkNotNull(com.alpha.assistant.tools.ShownScreen.of(shell.stored(model, checkNotNull(model.stageToolId))))
            assertEquals(listOf("Ночная сторона", "Облака", "Где мы"), screen.controls.map { it.label })
            assertFalse(robot.texts().contains("Ночная сторона"))
            robot.awaitFrames(30)
            val day = stageLight()
            spoken(model, NIGHT, "d2")
            assertEquals(PRESSED, shell.messages(model).last().text)
            robot.waitUntil(10_000) { stageLight() < day * 0.6 }
            spoken(model, MISSING, "d3")
            assertEquals(LiveVoiceBridge.PRESS_MISSING, shell.messages(model).last().text)
        }
    }

    @Test fun aListedReadyScreenOpensByItsTakeWithNoModelCall() {
        val talk = ViewTalk({ views -> views.single { it.id == KITE_ID }.id })
        shell.live(talk) { _, model, _ ->
            spoken(model, KITE, "d1")
            val app = checkNotNull(shell.messages(model).last().toolId)
            // The message completes at the commit, and the library list holds the app after its refresh.
            robot.waitUntil(10_000) { model.tools.tools.any { it.id == app } }
            val file = checkNotNull(shell.finalFile(model, app))
            val screen = robot.testAsset("content/entries/test/screens/kite_wind/screen.plan").lineSequence().takeWhile { it.isNotBlank() }.joinToString("\n")
            assertEquals(screen.trimEnd(), file.trimEnd())
            assertEquals(emptyList<CloudRequest>(), talk.calls)
        }
    }

    @Test fun anUnknownViewRunsThePresentScreenPath() {
        val talk = ViewTalk({ "space.scenes.mars" }, holdEarly = false)
        shell.live(talk) { _, model, _ ->
            val before = ChatToolReply.unlistedViews.get()
            spoken(model, EARTH, "d1")
            assertEquals(before + 1, ChatToolReply.unlistedViews.get())
            assertNull(answerScene(model))
            assertNotNull(shell.messages(model).last().toolId)
            assertTrue(talk.calls.isNotEmpty())
        }
    }

    /**
     * Views plan R9 (spec G2): a listed scene is visible at most 1.0 s after the routing reply, median of 10. The end of each time is the
     * verdict of the first frame check of the stage, which sees the content after it shows, so the time is at most the real one. The times
     * go to view-times.json in the external files directory of the app.
     */
    @Test fun aListedSceneIsVisibleWithinOneSecondOfTheRoutingReply() {
        assumeTrue(ThreeSceneWebView.available())
        val requests = listOf("Земля в 3D" to EARTH_ID, "Луна в 3D" to "space.scenes.moon", "Солнечная система в 3D" to "space.scenes.solar_system")
        var asked = EARTH_ID
        val talk = ViewTalk({ views -> views.single { it.id == asked }.id })
        val times = mutableListOf<Long>()
        shell.live(talk) { _, model, _ ->
            repeat(10) { index ->
                val (request, id) = requests[index % requests.size]
                asked = id
                val count = shell.messages(model).size
                var visible = 0L
                socket.say(request, "t$index", 100L + index * 2_000)
                val end = SystemClock.elapsedRealtime() + 30_000
                var watched = false
                while (SystemClock.elapsedRealtime() < end) {
                    // The shell waits for the first frame check of the stage: its verdict is the time that the scene shows content.
                    if (!watched) StoredScene.firstFrames.values.firstOrNull()?.let { check ->
                        watched = true
                        check.invokeOnCompletion { visible = SystemClock.elapsedRealtime() }
                    }
                    val messages = shell.messages(model)
                    if (messages.size == count + 2 && messages.last().status == "complete" && messages.last().toolId != null) break
                    SystemClock.sleep(2)
                }
                assertEquals(id, answerScene(model)?.id)
                assertTrue("no first frame check was seen", visible > 0)
                times += visible - talk.replied.last()
            }
        }
        val median = times.sorted().let { (it[4] + it[5]) / 2 }
        java.io.File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "view-times.json")
            .writeText(JSONObject().put("ms", org.json.JSONArray(times)).put("median", median).toString())
        assertTrue("median $median ms of $times", median <= 1_000)
    }

    /** Case 1 of R6: a scene that throws, and a scene with an empty first frame, give their place to the drawn screen, never an empty stage. */
    @Test fun aSceneThatFailsGivesItsPlaceToTheDrawnScreen() {
        assumeTrue(ThreeSceneWebView.available())
        val throws = "export async function createScene() { throw new Error(\"broken\"); }\n"
        val empty = """
            export async function createScene({ THREE, canvas, bindTexture, state }) {
              const renderer = new THREE.WebGLRenderer({ canvas });
              const scene = new THREE.Scene();
              const camera = new THREE.PerspectiveCamera(40, 1, 0.1, 10);
              const meshes = ["day", "night", "clouds"].map(() => new THREE.Mesh(new THREE.SphereGeometry(1, 8, 8), new THREE.MeshBasicMaterial()));
              for (const mesh of meshes) { mesh.visible = false; scene.add(mesh); }
              await bindTexture("day", meshes[0]);
              await bindTexture("night", meshes[1]);
              await bindTexture("clouds", meshes[2]);
              renderer.render(scene, camera);
              return { event() { renderer.render(scene, camera); }, frame() { renderer.render(scene, camera); }, snapshot() { return { state }; }, dispose() { renderer.dispose(); } };
            }
        """.trimIndent() + "\n"
        for ((index, source) in listOf(throws, empty).withIndex()) {
            ContentBase.use(withEarthScene(source))
            val talk = ViewTalk({ views -> views.single { it.id == EARTH_ID }.id })
            val socket = FakeLiveTransport()
            val failing = TemplateShell(ShellFixture("stored-view-fail-$index"), robot, socket)
            try {
                failing.live(talk) { _, model, _ ->
                    val count = messages(model).size
                    socket.say(EARTH, "d1", 100)
                    var shown = false
                    var emptied = false
                    robot.waitUntil(60_000) {
                        if (model.stageToolId != null) shown = true else if (shown) emptied = true
                        messages(model).size == count + 2 && messages(model).last().status !in unfinishedStatuses
                    }
                    val message = messages(model).last()
                    assertEquals("complete", message.status)
                    robot.waitUntil(10_000) { model.tools.tools.any { it.id == message.toolId } }
                    val app = model.tools.tools.first { it.id == message.toolId }
                    assertNull(ToolSpec.availablePersisted(app)?.storedScene)
                    assertEquals(app.id, model.stageToolId)
                    assertFalse("the stage was empty", emptied)
                    assertTrue(talk.calls.isNotEmpty())
                    assertTrue(EARTH_ID in LibrarySearch.failedScenes)
                    // The app of the scene that did not show leaves the library.
                    robot.waitUntil(10_000) { model.tools.tools.none { ToolSpec.availablePersisted(it)?.storedScene != null } }
                }
            } finally {
                failing.remove()
                LibrarySearch.failedScenes.clear()
            }
        }
    }

    /**
     * The look gate of the stored scenes (views plan): the stage with each scene in each theme at this screen size, look/stored-NAME-THEME-SIZE.png
     * in the external files directory of the app. It runs only with the instrumentation argument storedLook. With storedHold=N, the Earth stays
     * N seconds after its picture while the finger turns it, for a recording.
     */
    @Test fun storedSceneLookPictures() {
        val arguments = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        assumeTrue(arguments.getString("storedLook") != null && ThreeSceneWebView.available())
        val hold = arguments.getString("storedHold")?.toLong() ?: 0L
        val scenes = listOf("earth" to EARTH, "moon" to "Покажи Луну в 3D", "solar_system" to "Покажи Солнечную систему в 3D")
        robot.lookPictures { theme, file ->
            for ((name, request) in scenes) {
                val socket = FakeLiveTransport()
                val look = TemplateShell(ShellFixture("stored-look-$name"), robot, socket)
                try {
                    look.live(ViewTalk({ views -> views.single { it.id == "space.scenes.$name" }.id })) { _, model, _ ->
                        val count = messages(model).size
                        socket.say(request, "d1", 100)
                        look.waitForTheAnswer(model, count)
                        robot.awaitFrames(60)
                        SystemClock.sleep(1_500)
                        robot.saveScreen(file("stored-$name"))
                        if (name == "earth" && theme == "light" && hold > 0) {
                            val bounds = webViewBounds()
                            val end = SystemClock.elapsedRealtime() + hold * 1_000
                            while (SystemClock.elapsedRealtime() < end) {
                                robot.shell("input swipe ${bounds.left + bounds.width() / 4} ${bounds.centerY()} ${bounds.right - bounds.width() / 4} ${bounds.centerY()} 900")
                                SystemClock.sleep(600)
                            }
                        }
                    }
                } finally { look.remove() }
            }
        }
    }

    private fun messages(model: ShellViewModel) = model.snapshot.selected?.messages.orEmpty()

    /** The test base with the Earth scene whose scene.js is [source], as a broken copy of a fixed entry. */
    private fun withEarthScene(source: String): ContentBase {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val test = instrumentation.context.assets
        val app = instrumentation.targetContext.assets
        val bytes = source.toByteArray()
        val catalog = JSONObject(test.open("content/catalog.json").use { it.readBytes().decodeToString() })
        val entries = catalog.getJSONArray("entries")
        val path = (0 until entries.length()).map(entries::getJSONObject).single { it.getString("id") == EARTH_ID }.getJSONObject("file").also {
            it.put("sha256", MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { byte -> "%02x".format(byte) }).put("bytes", bytes.size)
        }.getString("path")
        return ContentBase(catalog.toString()) { asked ->
            if (asked == "content/$path") bytes.inputStream() else try { test.open(asked) } catch (_: java.io.IOException) { app.open(asked) }
        }
    }

    /** The bounds of the scene WebView on the screen. */
    private fun webViewBounds(): Rect {
        val bounds = Rect()
        fun find(node: AccessibilityNodeInfo?): Boolean {
            node ?: return false
            if (node.className == "android.webkit.WebView") { node.getBoundsInScreen(bounds); return true }
            return (0 until node.childCount).any { find(node.getChild(it)) }
        }
        check(find(InstrumentationRegistry.getInstrumentation().uiAutomation.rootInActiveWindow) && !bounds.isEmpty) { "No scene WebView on the screen" }
        return bounds
    }

    /** The mean light (0 to 255) of the scene WebView on the screen. */
    private fun stageLight(): Double {
        val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
        val bounds = webViewBounds()
        val picture: Bitmap = checkNotNull(automation.takeScreenshot())
        try {
            var sum = 0.0
            var count = 0
            for (y in bounds.top until bounds.bottom step 4) for (x in bounds.left until bounds.right step 4) {
                val pixel = picture.getPixel(x.coerceIn(0, picture.width - 1), y.coerceIn(0, picture.height - 1))
                sum += 0.299 * (pixel shr 16 and 255) + 0.587 * (pixel shr 8 and 255) + 0.114 * (pixel and 255)
                count++
            }
            return sum / count
        } finally { picture.recycle() }
    }

    private companion object {
        const val EARTH = "Покажи Землю в 3D"
        const val EARTH_ID = "space.scenes.earth"
        const val KITE = "Покажи, как ветер поднимает змея"
        const val KITE_ID = "test.screens.kite_wind"
        const val NIGHT = "Покажи ночную сторону"
        const val MISSING = "Пусть Земля взлетит"
        const val ANSWER = "Вот Земля, её можно крутить пальцем."
        const val PRESSED = "Включаю ночную сторону."
    }
}
