package com.alpha.assistant.tools

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.tools.three.StoredScene
import com.alpha.assistant.tools.three.ThreeSceneAssetCleanup
import com.alpha.assistant.tools.three.ThreeSceneAssets
import com.alpha.assistant.tools.three.ThreeSceneSession
import com.alpha.assistant.tools.three.ThreeSceneWebView
import com.alpha.assistant.tools.three.checkThreeScene
import com.alpha.assistant.tools.three.withThreeScene
import com.alpha.assistant.ui.ShellFixture
import java.security.MessageDigest
import kotlin.math.abs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The stored scenes of the content base (views plan R3 and R6): each scene passes the first frame check, and each action, a turn of the finger,
 * and a pinch change its picture. The controller runs this class at the phone size and at the fold size (wm size 2268x2440).
 * The title follows the language of the talk, and a stored app opens from its own copy when its entry is gone.
 */
@RunWith(AndroidJUnit4::class)
class StoredScenesTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val base by lazy { ContentBase.of(context.assets) }
    private suspend fun build(id: String, language: String, from: ContentBase = base) = StoredScene.build(from, id, language) { bytes, name, mime ->
        ThreeSceneAssets(context).importGenerated(bytes, name, mime)
    }

    @Test fun eachActionTurnAndPinchChangesThePicture() = runBlocking {
        assumeTrue("This device has no qualified WebView for 3D scenes", ThreeSceneWebView.available())
        val scenes = mapOf("space.scenes.earth" to listOf("night", "night", "clouds", "home"),
            "space.scenes.moon" to listOf("far", "near"), "space.scenes.solar_system" to listOf("orbits", "pause", "next", "all"))
        androidx.test.core.app.ActivityScenario.launch(com.alpha.assistant.MainActivity::class.java).use {
            ThreeSceneAssetCleanup(context).lease().use {
                for ((id, actions) in scenes) {
                    val spec = build(id, "ru")
                    assertEquals(actions.distinct(), spec.storedScene?.actions?.map { it.id })
                    // withThreeScene passes only after the first frame check.
                    withThreeScene(spec, "stored-$id", 1, spec.initialState, {}) { session, _ ->
                        var before = picture(session)
                        for (action in actions) {
                            if (action == "pause") {
                                // The planets move before the pause and stand after it. The planets are small in the overview, so both
                                // checks count PLANET_SAMPLES changed samples, not 1 %: the check of the pause is stricter with it.
                                run(session)
                                assertTrue("$id: the planets move", differs(before, picture(session), PLANET_SAMPLES))
                                session.event(JSONObject().put("type", "action").put("actionId", action).put("value", JSONObject.NULL))
                                run(session)
                                before = picture(session)
                                run(session)
                                assertFalse("$id: the planets stand after pause", differs(before, picture(session), PLANET_SAMPLES))
                                continue
                            }
                            session.event(JSONObject().put("type", "action").put("actionId", action).put("value", JSONObject.NULL))
                            run(session)
                            val after = picture(session)
                            assertTrue("$id: $action", differs(before, after))
                            before = after
                        }
                        drag(session, listOf(0.5 to 0.5, 0.65 to 0.5, 0.8 to 0.55))
                        run(session)
                        val turned = picture(session)
                        assertTrue("$id: turn", differs(before, turned))
                        pinch(session)
                        run(session)
                        assertTrue("$id: pinch", differs(turned, picture(session)))
                    }
                }
            }
        }
    }

    /**
     * Paths design 6.5: a scene entry with `code` opens with the code of the named scene, its own texture, and its own data file, which the
     * scene reads as the asset molecule.json of type application/json.
     */
    @Test fun aSharedCodeSceneBringsItsOwnDataFile() = runBlocking {
        val tests = ContentBase.of(instrumentation.context.assets)
        ThreeSceneAssetCleanup(context).lease().use {
            val twin = build("test.scenes.globe_twin", "ru", tests)
            val globe = build("test.scenes.globe", "ru", tests)
            assertEquals(globe.source, twin.source)
            assertEquals("test.scenes.globe_twin", twin.storedScene?.id)
            val data = twin.sceneAssets.single { it.mime == ThreeSceneAssets.JSON }
            assertEquals("molecule.json", data.name)
            assertEquals(listOf("C", "O"), ThreeSceneAssets(context).workerAssets(listOf(data)).first().open().use { input ->
                JSONObject(input.readBytes().decodeToString()).getJSONArray("atoms").let { atoms -> List(atoms.length()) { atoms.getJSONArray(it).getString(0) } }
            })
            assertTrue(globe.sceneAssets.none { it.mime == ThreeSceneAssets.JSON })
        }
    }

    /** Case 2 of R6: a talk language that the entry does not name uses en. */
    @Test fun aLanguageWithNoNameUsesEnglish() = runBlocking {
        ThreeSceneAssetCleanup(context).lease().use {
            val russian = build("space.scenes.moon", "ru")
            assertEquals("Луна в 3D", russian.title)
            assertEquals("ru", russian.appLanguage)
            assertEquals(listOf("Обратная сторона", "Видимая сторона"), russian.storedScene?.actions?.map { it.name })
            val german = build("space.scenes.moon", "de")
            assertEquals("Moon in 3D", german.title)
            assertEquals("en", german.appLanguage)
            assertEquals(listOf("Far side", "Near side"), german.storedScene?.actions?.map { it.name })
            // A model gets no host field of a stored scene.
            assertFalse(JSONObject(german.providerDefinition()).has(StoredScene.FIELD))
        }
    }

    /**
     * Case 3 of R6 and the copy: an old chat whose entry is gone opens the stored copy, and a newer checked entry replaces the copy at the
     * next open as a new revision.
     */
    @Test fun aGoneEntryOpensTheCopyAndANewerEntryReplacesIt() = runBlocking {
        assumeTrue("This device has no qualified WebView for 3D scenes", ThreeSceneWebView.available())
        val fixture = ShellFixture("stored-scenes")
        try {
            fixture.install()
            fixture.launch().use {
                val tools = checkNotNull(fixture.model).tools
                val moon = "space.scenes.moon"
                ContentBase.use(base)
                val record = tools.openStoredScene(moon, "ru", "chat", { true })
                val spec = ToolSpec.parsePersisted(record.spec)
                assertEquals(moon, spec.storedScene?.id)
                ContentBase.use(without(moon))
                assertNull(tools.refreshStoredScene(record, spec))
                withContext(Dispatchers.Main) { checkThreeScene(spec, record.id, record.revision, record.state) {} }
                ContentBase.use(fixed(moon))
                val next = checkNotNull(tools.refreshStoredScene(record, spec))
                assertEquals(record.revision + 1, next.revision)
                val stored = ToolSpec.parsePersisted(next.spec)
                assertNotNull(stored.storedScene)
                assertEquals(StoredScene.hashIn(ContentBase.get(context), moon), stored.storedScene?.hash)
                assertTrue(stored.source.endsWith("// fixed\n"))
                assertNull(tools.refreshStoredScene(next, stored))
            }
        } finally {
            ContentBase.use(null)
            fixture.remove()
        }
    }

    /** The base of the app with no entry [id]. */
    private fun without(id: String): ContentBase {
        val catalog = JSONObject(context.assets.open("content/catalog.json").use { it.readBytes().decodeToString() })
        val entries = catalog.getJSONArray("entries")
        for (index in entries.length() - 1 downTo 0) if (entries.getJSONObject(index).getString("id") == id) entries.remove(index)
        return ContentBase(catalog.toString()) { context.assets.open(it) }
    }

    /** The base of the app with a newer version of the scene [id]: one more line in its scene.js, and the hash of the index changed with it. */
    private fun fixed(id: String): ContentBase {
        val catalog = JSONObject(context.assets.open("content/catalog.json").use { it.readBytes().decodeToString() })
        val entries = catalog.getJSONArray("entries")
        val entry = (0 until entries.length()).map(entries::getJSONObject).single { it.getString("id") == id }
        val path = entry.getJSONObject("file").getString("path")
        val bytes = context.assets.open("content/$path").use { it.readBytes() } + "// fixed\n".toByteArray()
        fun sha(data: ByteArray) = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
        entry.getJSONObject("file").put("sha256", sha(bytes)).put("bytes", bytes.size)
        entry.put("hash", sha("${sha(bytes)} ${entry.getString("hash")}".toByteArray()))
        return ContentBase(catalog.toString()) { asked -> if (asked == "content/$path") bytes.inputStream() else context.assets.open(asked) }
    }

    /** 32 frames of 50 ms of scene time, so a flight ends. */
    private suspend fun run(session: ThreeSceneSession) = repeat(32) { session.frame(50) }

    private suspend fun drag(session: ThreeSceneSession, points: List<Pair<Double, Double>>) {
        session.event(session.pointer("pointerdown", 1, points.first().first, points.first().second))
        for ((x, y) in points.drop(1)) session.event(session.pointer("pointermove", 1, x, y))
        session.event(session.pointer("pointerup", 1, points.last().first, points.last().second))
    }

    private suspend fun pinch(session: ThreeSceneSession) {
        session.event(session.pointer("pointerdown", 1, 0.45, 0.5))
        session.event(session.pointer("pointerdown", 2, 0.55, 0.5))
        for (step in 1..6) {
            session.event(session.pointer("pointermove", 1, 0.45 - step * 0.05, 0.5))
            session.event(session.pointer("pointermove", 2, 0.55 + step * 0.05, 0.5))
        }
        session.event(session.pointer("pointerup", 1, 0.15, 0.5))
        session.event(session.pointer("pointerup", 2, 0.85, 0.5))
    }

    /** [GRID] x [GRID] samples of the scene WebView in a screenshot of the screen. */
    private suspend fun picture(session: ThreeSceneSession): IntArray {
        delay(150)
        val view = session.web.view
        val place = IntArray(2).also(view::getLocationOnScreen)
        val (width, height) = view.width to view.height
        val screen: Bitmap = withContext(Dispatchers.IO) { checkNotNull(instrumentation.uiAutomation.takeScreenshot()) }
        try {
            return IntArray(GRID * GRID) { index ->
                screen.getPixel((place[0] + index % GRID * width / GRID).coerceIn(0, screen.width - 1),
                    (place[1] + index / GRID * height / GRID).coerceIn(0, screen.height - 1))
            }
        } finally { screen.recycle() }
    }

    /**
     * True when at least [least] samples (1 % by default) differ by more than 48 in their three colors together (the measure of the first frame
     * check).
     */
    private fun differs(a: IntArray, b: IntArray, least: Int = a.size / 100) = a.indices.count { index ->
        (0..16 step 8).sumOf { shift -> abs((a[index] shr shift and 255) - (b[index] shr shift and 255)) } > 48
    } >= least

    private companion object {
        const val GRID = 128
        const val PLANET_SAMPLES = 16
    }
}
