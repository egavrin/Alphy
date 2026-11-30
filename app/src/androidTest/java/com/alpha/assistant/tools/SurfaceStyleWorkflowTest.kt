package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.appfile.AppFileCompiler
import com.alpha.assistant.ui.AlphaDarkColors
import com.alpha.assistant.ui.AlphaLightColors
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The one style of a template scene on the host (docs/superpowers/specs/2026-11-30-one-style-design.md, sections 6 and 7): the contract takes
 * a soft shadow, round ends of a stroke, and a backdrop share, and the hardware path draws each of them. Device proof of the job: a shadow layer
 * and a blur mask of a bitmap draw nothing on the hardware path, so the shadow of a picture is its alpha, blurred on the CPU (PictureShadows).
 */
@RunWith(AndroidJUnit4::class)
class SurfaceStyleWorkflowTest {
    private val surface = ToolSurface("main", 200, 200)
    private fun frame(vararg commands: String) = GraphicsContract.frame("""{"commands":[${commands.joinToString(",")}]}""", "open")
    private fun refused(vararg commands: String) = runCatching { frame(*commands) }.isFailure

    /** The commands drawn on the hardware path (a picture that HWUI renders) over [background], as a bitmap that the test can read. */
    private fun drawn(vararg commands: String, roles: Map<String, Int> = emptyMap(), images: Map<String, Bitmap> = emptyMap(), background: Int = Color.WHITE): Bitmap {
        val picture = Picture()
        picture.beginRecording(200, 200).let { canvas ->
            canvas.drawColor(background)
            drawSurfaceFrame(canvas, surface, JSONArray("[${commands.joinToString(",")}]"), 200f, 200f, roles, images)
        }
        picture.endRecording()
        return Bitmap.createBitmap(picture).let { it.copy(Bitmap.Config.ARGB_8888, false).also { _ -> it.recycle() } }
    }
    private fun dark(pixel: Int) = Color.red(pixel) < 235

    @Test fun theContractTakesTheStyleFieldsAndRefusesEachOtherForm() {
        frame("""{"type":"circle","x":50,"y":50,"radius":20,"color":"#ff8800","shadow":{"y":3,"blur":5,"color":"#382b2410"}}""",
            """{"type":"line","x":0,"y":0,"x2":100,"y2":0,"stroke":3,"color":"default","cap":"round"}""",
            """{"type":"path","segments":[{"type":"move","x":0,"y":0},{"type":"line","x":10,"y":10}],"stroke":2.5,"color":"#bfc1da9e","cap":"round","backdrop":0.6}""",
            """{"type":"rect","x":-150,"y":-40,"width":600,"height":400,"color":"#99ffffff","backdrop":0.2}""",
            """{"type":"group","transform":[2,0,0,2,100,100],"children":[{"type":"image","id":"world.plants.flower","x":-50,"y":-50,"width":100,"height":100,"shadow":{"y":4,"blur":8,"color":"#291d2a40"}}]}""")
        val circle = """"type":"circle","x":50,"y":50,"radius":20,"color":"#ff8800""""
        assertTrue("round ends need a stroke", refused("""{$circle,"cap":"round"}"""))
        assertTrue("only round ends", refused("""{"type":"line","x":0,"y":0,"x2":100,"y2":0,"stroke":3,"color":"default","cap":"square"}"""))
        assertTrue("a shadow color is a hex", refused("""{$circle,"shadow":{"y":3,"blur":5,"color":"accent"}}"""))
        assertTrue("a shadow has y, blur, and color only", refused("""{$circle,"shadow":{"x":1,"y":3,"blur":5,"color":"#20000000"}}"""))
        assertTrue("a shadow has a blur", refused("""{$circle,"shadow":{"y":3,"blur":0,"color":"#20000000"}}"""))
        assertTrue("a backdrop is a share", refused("""{$circle,"backdrop":1.5}"""))
        assertTrue("an image has no backdrop", refused("""{"type":"image","id":"world.plants.flower","x":0,"y":0,"width":10,"height":10,"backdrop":0.5}"""))
    }

    @Test fun aShapeShadowFallsStraightDownInTheUnitsOfTheSurfaceInsideATurnedAndScaledGroup() {
        val shadow = """"shadow":{"y":6,"blur":2,"color":"#ff000000"}"""
        // The group scales by 3 and turns by 90 degrees: the shadow must still fall 6 units down, not to a side, and not 18.
        val shot = drawn("""{"type":"group","transform":[0,3,-3,0,100,100],"children":[{"type":"circle","x":0,"y":0,"radius":10,"color":"#ff0000",$shadow}]}""")
        // The circle covers 70..130. Below it the shadow shows to about 136 and no further; at its sides and above it, none.
        assertTrue("shadow under the circle", dark(shot.getPixel(100, 133)) && Color.green(shot.getPixel(100, 133)) < 200)
        assertFalse("no shadow past 6 units and the blur", dark(shot.getPixel(100, 142)))
        assertFalse("no shadow at the side", dark(shot.getPixel(134, 100)) || dark(shot.getPixel(66, 100)))
        assertFalse("no shadow above", dark(shot.getPixel(100, 67)))
        val plain = drawn("""{"type":"circle","x":100,"y":100,"radius":30,"color":"#ff0000"}""")
        assertFalse("no shadow without the field", dark(plain.getPixel(100, 133)))
    }

    @Test fun aLightShadedShapeCastsADarkShadowOnADarkCard() {
        // A shadow layer with a shader took the light colors of the shader, so the shape cast a glow (look sheets of 2026-11-30, dark predict).
        val card = 0xFF4A4466.toInt()
        val ball = """{"type":"circle","x":100,"y":100,"radius":30,"shadow":{"y":6,"blur":4,"color":"#80000000"},
            "gradient":{"type":"radial","x":95,"y":95,"radius":40,"stops":[{"offset":0,"color":"#ffffff"},{"offset":1,"color":"#e0e0f0"}]}}"""
        val shot = drawn(ball, background = card)
        val under = shot.getPixel(100, 134)
        assertTrue("a shadow darker than the card: ${Integer.toHexString(under)}", Color.red(under) < Color.red(card) - 8 && Color.blue(under) < Color.blue(card) - 8)
        assertTrue("the ball keeps its light shading: ${Integer.toHexString(shot.getPixel(95, 95))}", Color.red(shot.getPixel(95, 95)) > 240)
    }

    @Test fun theSoftShadowOfTheKitShowsOnADarkCard() {
        // The soft shadow of a thing (kit draw.js SHADOWS) moved a dark card by 4 levels, which nobody sees (dark look sheets of 2026-11-30).
        val card = 0xFF4A4466.toInt()
        val box = """{"type":"rect","x":40,"y":40,"width":120,"height":80,"color":"#5060ff","shadow":{"y":3,"blur":5,"color":"#382b2410"}}"""
        fun luma(pixel: Int) = 0.2126 * Color.red(pixel) + 0.7152 * Color.green(pixel) + 0.0722 * Color.blue(pixel)
        val under = drawn(box, roles = AlphaDarkColors.drawingRoles(androidx.compose.ui.graphics.Color(card)), background = card).getPixel(100, 122)
        assertTrue("a visible shadow on the dark card: ${Integer.toHexString(under)}", luma(card) - luma(under) > 10)
        val light = drawn(box, roles = AlphaLightColors.drawingRoles(AlphaLightColors.surface)).getPixel(100, 122)
        assertTrue("the light card keeps the shadow of the kit: ${Integer.toHexString(light)}", 255 - luma(light) in 10.0..60.0)
    }

    @Test fun aPictureShadowDrawsOnTheHardwarePath() {
        val image = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888).also { Canvas(it).drawCircle(50f, 50f, 30f, Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.RED }) }
        val images = mapOf(LibraryImages.key("world.plants.flower") to image)
        val picture = """"type":"image","id":"world.plants.flower","x":-50,"y":-50,"width":100,"height":100"""
        val shot = drawn("""{"type":"group","transform":[1,0,0,1,100,100],"children":[{$picture,"shadow":{"y":8,"blur":4,"color":"#80000000"}}]}""", images = images)
        val plain = drawn("""{"type":"group","transform":[1,0,0,1,100,100],"children":[{$picture}]}""", images = images)
        // The circle of the picture ends at 130: under it is the shadow, and the plain picture has none.
        assertTrue("shadow under the picture: ${Integer.toHexString(shot.getPixel(100, 134))}", Color.red(shot.getPixel(100, 134)) < 200)
        assertEquals(Color.WHITE, plain.getPixel(100, 134))
        assertTrue("the picture stays on top", Color.red(shot.getPixel(100, 100)) > 200 && Color.green(shot.getPixel(100, 100)) < 60)
    }

    @Test fun roundEndsReachPastTheEndOfALine() {
        val line = """"type":"line","x":50,"y":100,"x2":150,"y2":100,"stroke":20,"color":"#000000""""
        assertTrue(dark(drawn("""{$line,"cap":"round"}""").getPixel(156, 100)))
        assertFalse(dark(drawn("""{$line}""").getPixel(156, 100)))
    }

    @Test fun aDarkCardMixesTheSkyAndTheGroundTowardItselfAndALightCardKeepsThem() {
        val card = 0xFF2A4E3A.toInt()
        val darkRoles = AlphaDarkColors.drawingRoles(androidx.compose.ui.graphics.Color(card))
        val lightRoles = AlphaLightColors.drawingRoles(AlphaLightColors.surface)
        assertEquals(card, darkRoles[BACKDROP_ROLE])
        assertFalse(BACKDROP_ROLE in lightRoles)
        val ground = """{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"#93bf56","backdrop":0.4}"""
        assertEquals(backdropMix(0xFF93BF56.toInt(), card, 0.4f), drawn(ground, roles = darkRoles, background = card).getPixel(100, 100))
        assertEquals(0xFF93BF56.toInt(), drawn(ground, roles = lightRoles).getPixel(100, 100))
        // The ground keeps 40 % of its color (kit SOFT): a dark green near the target of mock.py (#3F6B2A to #5E8C3C).
        val mixed = backdropMix(0xFF93BF56.toInt(), card, 0.4f)
        assertEquals(listOf(0x54, 0x7B, 0x45), listOf(Color.red(mixed), Color.green(mixed), Color.blue(mixed)))
        // A tone of a role follows the theme by itself, so it does not mix.
        val tone = """{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"accent","backdrop":0.2}"""
        assertEquals(darkRoles.getValue("accent"), drawn(tone, roles = darkRoles, background = card).getPixel(100, 100))
    }

    @Test fun theMarkOfAKitTemplateIsTheTemplateHeadOfThePrompt() {
        val prompt = InstrumentationRegistry.getInstrumentation().targetContext.assets.open("appfile/prompt.json").use { JSONObject(it.readBytes().decodeToString()) }
        assertEquals(prompt.getString("templateHead"), KIT_FORM.pattern)
        assertTrue(KIT_FORM.containsMatchIn("compare(\"Planets\", lang=\"en\")") && !KIT_FORM.containsMatchIn("app(\"Planets\", \"1\")"))
    }

    @Test fun aStreamPreviewAndTheCompileFrameOfATemplateHaveTheMarkAndAFreePlanHasNot() {
        // The preview has the template controls of the live app, so a choice does not change its look when the live app takes its place.
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val text = instrumentation.context.assets.open("style/predict.plan").bufferedReader().use { it.readText() }
        val compiler = AppFileCompiler(instrumentation.targetContext, SandboxClient(instrumentation.targetContext))
        val preview = checkNotNull(runBlocking { compiler.preview(text, null, null) })
        val compiled = checkNotNull(runBlocking { compiler.compile(text) }.frame)
        val free = checkNotNull(runBlocking { compiler.compile(FREE_PLAN) }.frame)
        assertEquals(listOf(true, true, false), listOf(preview.spec.kitForm, compiled.spec.kitForm, free.spec.kitForm))
    }
}

private const val FREE_PLAN = """app("T", lang="en")
${'$'}/x = 1
root = Column([Text(${'$'}/x)])
"""
