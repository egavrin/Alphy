package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Picture
import androidx.compose.ui.graphics.toArgb
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.assistant.ui.AlphaDarkColors
import com.alpha.assistant.ui.AlphaLightColors
import org.json.JSONArray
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
/** [commands] of [surface] (200 by 200) drawn on the hardware path (a picture that HWUI renders) over [background], as a bitmap that a test can read. */
internal fun drawnSurface(surface: ToolSurface, commands: JSONArray, roles: Map<String, Int> = emptyMap(), images: Map<String, Bitmap> = emptyMap(), background: Int = Color.WHITE): Bitmap {
    val picture = Picture()
    picture.beginRecording(200, 200).let { canvas ->
        canvas.drawColor(background)
        drawSurfaceFrame(canvas, surface, commands, 200f, 200f, roles, images, ground = background)
    }
    picture.endRecording()
    return Bitmap.createBitmap(picture).let { it.copy(Bitmap.Config.ARGB_8888, false).also { _ -> it.recycle() } }
}

@RunWith(AndroidJUnit4::class)
class SurfaceStyleWorkflowTest {
    private val surface = ToolSurface("main", 200, 200)
    private fun frame(vararg commands: String) = GraphicsContract.frame("""{"commands":[${commands.joinToString(",")}]}""", "open")
    private fun refused(vararg commands: String) = runCatching { frame(*commands) }.isFailure

    private fun drawn(vararg commands: String, roles: Map<String, Int> = emptyMap(), images: Map<String, Bitmap> = emptyMap(), background: Int = Color.WHITE) =
        drawnSurface(surface, JSONArray("[${commands.joinToString(",")}]"), roles, images, background)
    private fun dark(pixel: Int) = Color.red(pixel) < 235
    /** The pixels of [shot] in the columns [xs] and the rows [ys]. */
    private fun region(shot: Bitmap, xs: IntRange, ys: IntRange = 60 until 140) = xs.flatMap { x -> ys.map { y -> shot.getPixel(x, y) } }
    /** The best contrast of a pixel of [pixels] with [ground]. */
    private fun reads(pixels: List<Int>, ground: Int) = pixels.maxOf { androidx.core.graphics.ColorUtils.calculateContrast(it, ground) }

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

    @Test fun theAccentOfADrawingStaysTheAccentOnTheDarkStage() {
        // A shape of a drawing needs 3 to 1, not the 4.5 to 1 of body text. The dark accent reads at 4.25 to 1 on the stage, and the rule of
        // body text swapped it for the ink: the cart of a task screen was white in the dark theme (stage 1 look sheets of 2026-11-30).
        val dark = com.alpha.assistant.ui.AlphaStyle.dark
        assertEquals(dark.accent.toArgb(), AlphaDarkColors.drawingRoles(dark.stage)["accent"])
        val light = com.alpha.assistant.ui.AlphaStyle.light
        assertEquals(light.accent.toArgb(), AlphaLightColors.drawingRoles(light.stage)["accent"])
    }

    /**
     * A text on a filled shape reads in both themes (the dark scheme sheets of 2026-11-30: the light label of a darker accent box was dark on
     * dark). The kit gives such a text one role for both themes (draw.js commandsOf), and a role changes its lightness with the theme. When the
     * text or the shape has a role color and their contrast is under 4.5 to 1, the drawer takes the ink or the surface of the theme, whichever
     * reads better. A faint hex text on a hex shape takes a color that reads too (S4 of docs/superpowers/plans/2026-12-01-system-fixes.md).
     */
    @Test fun aTextOnAShapeOfARoleReadsInBothThemes() {
        val night = com.alpha.assistant.ui.AlphaStyle.dark.stage
        val dark = AlphaDarkColors.drawingRoles(night)
        val light = AlphaLightColors.drawingRoles(com.alpha.assistant.ui.AlphaStyle.light.stage)
        fun box(fill: String) = """{"type":"rect","x":20,"y":20,"width":160,"height":160,"color":"$fill"}"""
        fun word(color: String, x: Int = 100, y: Int = 100, size: Int = 120) = """{"type":"text","x":$x,"y":$y,"size":$size,"text":"Ж","align":"center","baseline":"middle","color":"$color"}"""
        fun pixels(shot: Bitmap, range: IntProgression) = range.flatMap { x -> range.map { y -> shot.getPixel(x, y) } }
        /** The contrast of the word with its shape: the word is the pixel of the box that differs most from the corner of the box. */
        fun reads(roles: Map<String, Int>, fill: String, color: String): Double {
            val shot = drawn(box(fill), word(color), roles = roles, background = if (roles === dark) night.toArgb() else Color.WHITE)
            return pixels(shot, 30 until 170 step 2).maxOf { androidx.core.graphics.ColorUtils.calculateContrast(it, shot.getPixel(24, 24)) }
        }
        /** True when the word shows in the color of [role]: its own role when it keeps its color. */
        fun keeps(roles: Map<String, Int>, fill: String, color: String, role: String = color) =
            pixels(drawn(box(fill), word(color), roles = roles), 30 until 170).any { it == roles.getValue(role) }
        // The dark theme: a darker accent is a dark box, and a lighter accent is a light box.
        for ((fill, color) in listOf("accent-1" to "surface", "accent-2" to "surface", "accent+2" to "default", "accent+1" to "surface"))
            assertTrue("dark, $color on $fill: ${reads(dark, fill, color)}", reads(dark, fill, color) >= 4.5)
        // A middle tone has no text color at 4.5 to 1: the word takes the ink of the theme, which reads best there (4.3 to 1, from 3.3).
        assertTrue("light, surface on accent+1 takes the ink", keeps(light, "accent+1", "surface", "default"))
        // A text that reads keeps its color: the look of the light theme does not change.
        for (fill in listOf("accent", "accent-1", "default")) assertTrue("light, surface on $fill stays", keeps(light, fill, "surface"))
        assertTrue("light, default on accent+2 stays", keeps(light, "accent+2", "default"))
        assertTrue("dark, surface on accent stays", keeps(dark, "accent", "surface"))
        // S4: a faint label gets a color that reads, hex on hex too (the host moves each faint model label).
        assertTrue("hex on hex reads: ${reads(dark, "#444444", "#555555")}", reads(dark, "#444444", "#555555") >= 4.5)
        // A word beside a disk, in the corner of its bounding box, does not stand on the disk: it keeps the ink that reads on the card.
        val disk = """{"type":"circle","x":100,"y":100,"radius":80,"color":"accent+2"}"""
        val beside = drawn(disk, word("default", 36, 36, 30), roles = dark, background = night.toArgb())
        assertTrue("a word beside a disk keeps its ink", pixels(beside, 22 until 50).any { it == dark.getValue("default") })
    }

    /**
     * The owner's report of 2026-11-30 (an engine in the dark theme): a label in the ink of the theme stood partly on a pale part of a thing,
     * and its letters there were light on light. A text that stands on a shape only in part cannot take one color for both grounds: it gets
     * an edge in the opposite color of the theme. A free form counts as a shape: a text in the whole of one takes the color that reads.
     * A text beside a shape stays as it is.
     */
    @Test fun aTextPartlyOnAShapeReadsInBothThemes() {
        val night = com.alpha.assistant.ui.AlphaStyle.dark.stage
        val dark = AlphaDarkColors.drawingRoles(night)
        val light = AlphaLightColors.drawingRoles(com.alpha.assistant.ui.AlphaStyle.light.stage)
        fun form(from: Int, to: Int, color: String) = """{"type":"path","segments":[{"type":"move","x":$from,"y":40},{"type":"line","x":$to,"y":40},""" +
            """{"type":"line","x":$to,"y":160},{"type":"line","x":$from,"y":160},{"type":"close"}],"color":"$color"}"""
        fun word(x: Int, size: Int = 60) = """{"type":"text","x":$x,"y":100,"size":$size,"text":"ЖЖЖ","align":"center","baseline":"middle","color":"default"}"""
        // Dark: the light word stands with its left half on a pale form. The letters on the form have a dark edge there.
        val pale = 0xFFEBDFCC.toInt()
        val half = drawn(form(20, 100, "#EBDFCC"), word(100), roles = dark, background = night.toArgb())
        assertTrue("dark, a word half on a pale form: ${reads(region(half, 24..96), pale)}", reads(region(half, 24..96), pale) >= 4.5)
        // Light: the dark word stands with its left half on a dark form.
        val deep = 0xFF1E2B28.toInt()
        val shade = drawn(form(20, 100, "#1E2B28"), word(100), roles = light)
        assertTrue("light, a word half on a dark form: ${reads(region(shade, 24..96), deep)}", reads(region(shade, 24..96), deep) >= 4.5)
        // A word in the whole of a free form takes the color of the theme that reads there, as in a box.
        val whole = drawn(form(4, 196, "#EBDFCC"), word(100), roles = dark, background = night.toArgb())
        assertTrue("dark, a word in a pale form takes the surface", region(whole, 20..180).any { it == dark.getValue("surface") })
        // A word beside a form has no edge: its pixels equal those of the word alone.
        val beside = drawn(form(10, 40, "#EBDFCC"), word(130, 30), roles = dark, background = night.toArgb())
        val alone = drawn(word(130, 30), roles = dark, background = night.toArgb())
        assertEquals("a word beside a form stays as it is", region(alone, 80..190), region(beside, 80..190))
    }

    /**
     * The owner's picture of 2026-12-01: a planet stood under the middle of a line of text. The kit colors a text by the shape under its
     * anchor, so the whole line came in the surface color, light on the pale stage. A text in the surface role on no one shape takes the
     * color that reads on the ground under most of its letters. In the whole of a shape it keeps the surface color.
     */
    @Test fun aLineWiderThanTheShapeUnderItsMiddleReadsOnTheStage() {
        val stage = com.alpha.assistant.ui.AlphaStyle.light.stage
        val light = AlphaLightColors.drawingRoles(stage)
        val line = """{"type":"text","x":100,"y":100,"size":16,"text":"ЖЖЖЖЖЖЖЖЖЖ","align":"center","baseline":"middle","color":"surface"}"""
        val planet = drawn("""{"type":"circle","x":100,"y":104,"radius":14,"color":"accent"}""", line, roles = light, background = stage.toArgb())
        val beside = reads(region(planet, 30..70, 90 until 110), stage.toArgb())
        assertTrue("the letters beside the planet read on the stage: $beside", beside >= 4.5)
        val boxed = drawn("""{"type":"rect","x":0,"y":60,"width":200,"height":80,"color":"accent"}""", line, roles = light, background = stage.toArgb())
        assertTrue("a line in the whole of a box keeps the surface color", region(boxed, 30..170, 90 until 110).any { it == light.getValue("surface") })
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
        // The ground keeps 40 % of its color (SurfaceStyle ON_GROUND): a dark green near the target of mock.py (#3F6B2A to #5E8C3C).
        val mixed = backdropMix(0xFF93BF56.toInt(), card, 0.4f)
        assertEquals(listOf(0x54, 0x7B, 0x45), listOf(Color.red(mixed), Color.green(mixed), Color.blue(mixed)))
        // A tone of a role follows the theme by itself, so it does not mix.
        val tone = """{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"accent","backdrop":0.2}"""
        assertEquals(darkRoles.getValue("accent"), drawn(tone, roles = darkRoles, background = card).getPixel(100, 100))
    }
}
