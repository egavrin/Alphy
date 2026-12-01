package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.appfile.AppFileCompiler
import com.alpha.assistant.tools.appfile.AppFileRead
import com.alpha.assistant.tools.appfile.plan
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The pictures of the content base (stage 6, I4, and content base plan, C1.3 and T4): each one loads from the base and draws, the id of a
 * moved object of Alpha 26 names its entry, a photo covers the large card, and a picture whose file the base cannot open is a fault of the kit.
 */
@RunWith(AndroidJUnit4::class)
class LibraryImagesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun image(id: String, width: Int, height: Int = width) =
        JSONObject().put("type", "image").put("id", id).put("x", 0).put("y", 0).put("width", width).put("height", height)
    private fun checked(vararg commands: JSONObject) = GraphicsContract.frame(JSONObject().put("commands", JSONArray(commands.toList())).toString(), "frame").getJSONArray("commands")
    private fun drawn(base: ContentBase, id: String, side: Int = 64): Int {
        val picture = checkNotNull(LibraryImages.load(base, id)) { id }
        val target = Bitmap.createBitmap(side, side, Bitmap.Config.ARGB_8888)
        drawSurfaceFrame(Canvas(target), ToolSurface("main", side, side), checked(image(id, side)), side.toFloat(), side.toFloat(), emptyMap(), mapOf(LibraryImages.key(id) to picture))
        return IntArray(side * side).also { target.getPixels(it, 0, side, 0, 0, side, side) }.count { Color.alpha(it) > 0 }
    }

    @Test fun eachPictureOfTheBaseLoadsAndDrawsPixels() {
        val base = ContentBase.of(context.assets)
        // A screen entry has a file too (content base plan, C3): its text is no picture.
        val pictures = base.entries.filter { it.has("file") && it.optString("kind") == "picture" }
        // The 20 pictures of Alpha 22 are the moved objects with a file. A fill adds entries with no alias, so this count stays.
        assertEquals(20, pictures.count { it.has("alias") })
        for (entry in pictures) {
            val id = entry.getString("id")
            val file = entry.getJSONObject("file")
            val picture = checkNotNull(LibraryImages.load(base, id)) { id }
            assertEquals(id, file.getInt("width") to file.getInt("height"), picture.width to picture.height)
            // A long thin object covers the least: the flute of the content fill draws 469 of 4096 pixels on the emulator (Alpha 34 suite).
            // The floor still fails an empty or a broken picture.
            val count = drawn(base, id)
            assertTrue("$id draws $count of 4096 pixels", count > 4096 / 16)
        }
        // The five test pictures of the test base load too, and an opaque photo covers each pixel of its box.
        val test = testContentBase()
        for (id in listOf("test.things.house", "test.things.lighthouse", "test.plants.sunflower")) assertEquals(id, 4096, drawn(test, id))
        for (id in listOf("test.animals.fish", "test.things.kite")) assertTrue(id, drawn(test, id) in 4096 / 8 until 4096)
        // A picture that is not decoded yet draws nothing, and a command that names no entry id is a fault of the contract.
        val empty = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        drawSurfaceFrame(Canvas(empty), ToolSurface("main", 16, 16), checked(image("body.human.heart", 16)), 16f, 16f, emptyMap())
        assertEquals(0, IntArray(256).also { empty.getPixels(it, 0, 16, 0, 0, 16, 16) }.count { Color.alpha(it) > 0 })
        assertTrue(runCatching { checked(image("../heart", 16)) }.isFailure)
        assertEquals(setOf("body.human.heart"), LibraryImages.ids(JSONObject().put("main", JSONObject().put("commands",
            JSONArray().put(JSONObject().put("type", "group").put("children", JSONArray().put(image("body.human.heart", 16))))))))
    }

    /** A stored app of Alpha 26 draws its stored definition: the id body.heart of its image names the moved heart, and its kept file compiles again. */
    @Test fun aStoredSceneOfAlpha26DrawsTheMovedPictureAndItsFileCompilesFromTheIndex() = runBlocking {
        val stored = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("library/alpha26-heart.json").use { it.readBytes().decodeToString() })
        val base = ContentBase.of(context.assets)
        assertEquals(base.entry("body.human.heart"), base.entry("body.heart"))
        val record = ToolSpec.parse(stored.getJSONObject("definition").toString()).let { ToolRecord("alpha26", 1, 1, it.json, it.initialState, it.ui.toString(), null, true) }
        assertEquals("Сердце", ShownScreen.of(record)?.title)
        assertTrue(drawn(base, "body.heart") > 4096 / 8)
        val compiled = AppFileCompiler(context, SandboxClient(context)).compile(stored.getString("appFile"))
        assertEquals(compiled.faults.toString(), "ok", compiled.status)
        assertTrue(checkNotNull(compiled.expanded).contains("\"body.human.heart\""))
    }

    /** A photo that fills its whole box covers the large card, with its focus, and a cut-out or a drawing with more commands does not. */
    @Test fun onlyAnOpaquePhotoThatFillsItsBoxCoversTheCard() {
        val base = testContentBase()
        assertEquals(0.5f to 0.5f, LibraryImages.cover(base, JSONArray().put(image("test.things.house", 300, 200)), 300, 200))
        assertNull(LibraryImages.cover(base, JSONArray().put(image("test.animals.fish", 300)), 300, 300))
        assertNull(LibraryImages.cover(base, JSONArray().put(image("test.things.house", 200, 100)), 300, 200))
        assertNull(LibraryImages.cover(base, JSONArray().put(image("test.things.house", 300, 200)).put(image("test.things.lighthouse", 10)), 300, 200))
        assertNotNull(base.cover("test.things.lighthouse"))
    }

    /** The base gives the kit no entry whose file it cannot open, so a show of it and a scene of it are faults that the repair call gets. */
    @Test fun aPictureWhoseFileTheBaseCannotOpenIsAFaultOfTheKit() = runBlocking {
        val missing = testContentBase { path -> "test/things/house" !in path && "body/human/eye" !in path }
        val compiler = AppFileCompiler(context, SandboxClient(context)) { missing }
        val show = compiler.compileReply(plan("template/show-house")) as AppFileRead.Plan
        assertTrue(show.compilation.faults.toString(), show.compilation.faults.first().contains("the base has no picture \"test.things.house\""))
        val scene = """
            scene("Eye", lang="en", palette="blue")
            control = slider("Size", 1, 10, 1, 5)
            s1 = use("eye", 150, 150, 160, parts=true, visible=${'$'}/v > 0)
            caption = "The lens bends the light."
            say = "Look."
        """.trimIndent() + "\n"
        assertEquals(emptyList<String>(), AppFileCompiler(context, SandboxClient(context)) { testContentBase() }.compile(scene).faults)
        // The miss comes first. The scene then has no shape that reads $/v, so the control and the scene get their usual faults too.
        val faults = compiler.compile(scene).faults
        assertTrue(faults.toString(), faults.first().contains("the library has no \"eye\". Draw it with shapes, or with an emoji"))
        // The show of a photo whose file opens has no fault.
        val shown = AppFileCompiler(context, SandboxClient(context)) { testContentBase() }.compileReply(plan("template/show-house")) as AppFileRead.Plan
        assertEquals(emptyList<String>(), shown.compilation.faults)
    }
}
