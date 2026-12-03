package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.ui.AlphaDarkColors
import com.alpha.assistant.ui.AlphaLightColors
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs

/**
 * The rules of the one style of the host (docs/superpowers/specs/2026-11-30-one-style-host-design.md, R3, R5, and R11): each rule of the pass
 * over plain commands (SurfaceStyle), the pass over its own output, and the lift of a dark color on a dark card (SurfaceDrawing).
 * With the frames of the kit in files/style-golden/new-kit.json (kit/test/style-frames.js), the pass of each frame and the class of each command
 * go to files/style-golden/pass.json for the comparison with the goldens of Alpha 31 (R1) and the list of class changes (R6).
 */
@RunWith(AndroidJUnit4::class)
class SurfaceStyleRulesTest {
    private val scene = ToolSurface("picture_view", 300, 300, style = "scene")
    private fun pass(vararg commands: String, surface: ToolSurface = scene) = SurfaceStyle.pass(surface, JSONArray("[${commands.joinToString(",")}]"))
    private fun JSONArray.at(index: Int) = getJSONObject(index)
    private fun types(out: JSONArray) = (0 until out.length()).map { out.at(it).getString("type") }
    private fun stops(c: JSONObject) = c.getJSONObject("gradient").getJSONArray("stops").let { s -> (0 until s.length()).map { s.getJSONObject(it).getString("color") } }
    private fun shadow(c: JSONObject) = c.optJSONObject("shadow")?.let { listOf(it.getDouble("y"), it.getDouble("blur"), it.getString("color")) }
    private val soft = listOf(3.0, 5.0, "#382b2410")
    private val light = listOf(2.0, 3.5, "#29000000")
    private val lift = listOf(4.0, 8.0, "#291d2a40")
    private val land = """{"type":"rect","x":-150,"y":250,"width":600,"height":200,"color":"#65a30d"}"""
    private val sun = """{"type":"circle","x":150,"y":120,"radius":30,"color":"#facc15"}"""

    @Test fun groundHasAHillNearItsLineAShadeFromItsTopAndALightRoundEdge() {
        val out = pass(land)
        assertEquals(listOf("rect", "path", "path"), types(out))
        val (hill, edge) = out.at(1) to out.at(2)
        val top = hill.getJSONArray("segments").let { s -> (0 until 9).map { s.getJSONObject(it) } }
        assertTrue("the hill stays within 3.5 of the line", top.all { abs(it.getDouble("y") - 250) <= 3.5 })
        assertEquals(listOf(150.0, 249.0), listOf(top[4].getDouble("x"), Math.round(top[4].getDouble("y") * 100) / 100.0))
        assertEquals(listOf(0.4, "linear"), listOf(hill.getDouble("backdrop"), hill.getJSONObject("gradient").getString("type")))
        // 30 % toward white at the top and 25 % toward black at the bottom (kit draw.js colorOf).
        assertEquals(listOf("#93bf56", "#4c7a0a"), stops(hill))
        assertEquals(listOf(9, 2.5, "round", 0.4, "#bfc1da9e"), listOf(edge.getJSONArray("segments").length(), edge.getDouble("stroke"), edge.getString("cap"), edge.getDouble("backdrop"), edge.getString("color")))
        assertFalse("an edge is an open line", edge.getJSONArray("segments").toString().contains("close"))
    }

    @Test fun aSurfaceWithNoStyleHasLevelGroundAndWaterHasNoHill() {
        // A surface with no style has no sky: its ground comes first, level, with its edge.
        val level = pass(land, surface = ToolSurface("game", 300, 300))
        assertEquals(listOf("rect", "line"), types(level))
        assertEquals(listOf(0.4, 251.0, "round"), listOf(level.at(0).getDouble("backdrop"), level.at(1).getDouble("y"), level.at(1).getString("cap")))
        val water = pass("""{"type":"rect","x":-150,"y":230,"width":600,"height":220,"color":"#38bdf8"}""")
        assertEquals(listOf("rect", "rect", "line"), types(water))
        // Of two grounds only the upper one of land gets the hill.
        val two = pass(land, """{"type":"rect","x":-150,"y":200,"width":600,"height":250,"color":"#e7d3a8"}""")
        assertEquals(listOf("rect", "rect", "line", "path", "path"), types(two))
        assertEquals(listOf(0.4, 0.4, 0.4, 0.4), (1 until 5).map { two.at(it).getDouble("backdrop") })
    }

    @Test fun skyComesFirstAndAPlanThatFillsTheBoxKeepsItsOwnSky() {
        val out = pass(sun)
        val sky = out.at(0)
        assertEquals(listOf(-150.0, -300.0, 600.0, 660.0, 0.1), listOf("x", "y", "width", "height", "backdrop").map(sky::getDouble))
        assertEquals(listOf("#b3ffffff", "#00ffffff"), stops(sky))
        val own = """{"type":"rect","x":0,"y":0,"width":300,"height":300,"color":"#bfdbfe"}"""
        val kept = pass(own, sun)
        assertEquals(2, kept.length())
        assertEquals(JSONObject(own).toString(), kept.at(0).toString())
        // A surface with no style (an app, a game) draws on the page of the shell: no sky, and the sun keeps its volume.
        val page = pass(sun, surface = ToolSurface("orbit_view", 300, 300))
        assertEquals(listOf(1, true), listOf(page.length(), page.at(0).has("gradient")))
    }

    @Test fun volumeComesInEvenlyFrom5To8Units() {
        fun disk(size: Double) = pass("""{"type":"circle","x":150,"y":150,"radius":${size / 2},"color":"#facc15"}""").at(1)
        val (four, between, eight) = listOf(4.0, 6.5, 8.0).map(::disk)
        assertNull(four.optJSONObject("gradient"))
        assertEquals(light, shadow(four))
        // At 6.5 units the share is 0.5: the shading starts halfway to its lighter step, and the shadow is halfway to the soft shadow.
        assertEquals(listOf("#fbd438", "#facc15"), stops(between))
        assertEquals(listOf(2.5, 4.25, "#31161208"), shadow(between))
        assertEquals(listOf("#fcdb5b", "#facc15"), stops(eight))
        assertEquals(soft, shadow(eight))
        val g = eight.getJSONObject("gradient")
        assertEquals(listOf("radial", 149.04, 148.72, 6.4), listOf(g.getString("type"), g.getDouble("x"), g.getDouble("y"), g.getDouble("radius")))
    }

    @Test fun aLineOfAThingIsRoundWithAShadowAndALineOfADiagramIsRoundOnly() {
        val out = pass("""{"type":"line","x":20,"y":200,"x2":280,"y2":200,"stroke":2,"color":"#a16207"}""",
            """{"type":"line","x":20,"y":220,"x2":280,"y2":220,"stroke":2,"color":"default"}""",
            """{"type":"polyline","points":[[10,10],[60,10],[60,60],[10,10]],"stroke":2,"color":"#a16207"}""")
        assertEquals(listOf(3.0, "round"), listOf(out.at(1).getDouble("stroke"), out.at(1).getString("cap")))
        assertEquals(soft, shadow(out.at(1)))
        assertEquals(listOf(3.0, "round", null), listOf(out.at(2).getDouble("stroke"), out.at(2).getString("cap"), shadow(out.at(2))))
        assertEquals("the outline of a box keeps its width", 2.0, out.at(3).getDouble("stroke"), 0.0)
    }

    @Test fun aBoxOfARoleToneIsARoundThingAndAnArrowIsAPart() {
        val out = pass("""{"type":"rect","x":50,"y":50,"width":100,"height":60,"color":"accent"}""",
            """{"type":"path","segments":[{"type":"move","x":10,"y":10},{"type":"quad","cx":20,"cy":5,"x":30,"y":10},{"type":"line","x":20,"y":30},{"type":"close"}],"color":"warning"}""",
            """{"type":"circle","x":150,"y":250,"radius":20,"color":"muted"}""", """{"type":"circle","x":40,"y":250,"radius":20,"color":"surface@60"}""")
        val box = out.at(1)
        assertEquals(listOf("roundRect", 8.0), listOf(box.getString("type"), box.getDouble("radius")))
        assertEquals(listOf("accent+1", "accent-1"), stops(box))
        assertEquals(soft, shadow(box))
        assertEquals(listOf(null, light), listOf(out.at(2).optJSONObject("gradient"), shadow(out.at(2))))
        assertEquals("a faint tone stays plain", JSONObject("""{"type":"circle","x":150,"y":250,"radius":20,"color":"muted"}""").toString(), out.at(3).toString())
        assertEquals("a tone at a part alpha is a part", light, shadow(out.at(4)))
    }

    @Test fun aPictureInTheAirHasALiftAndAPictureOnAGroundStandsOnAContactShadow() {
        val picture = { y: Int -> """{"type":"group","transform":[1.3,0,0,1.3,150,$y],"children":[{"type":"image","id":"world.plants.flower","x":-50,"y":-40,"width":100,"height":80}]}""" }
        val air = pass(picture(100))
        assertEquals(lift, shadow(air.at(1).getJSONArray("children").at(0)))
        // The bottom of the picture is at 198 + 40 * 1.3 = 250: on the ground.
        val ground = pass(land, picture(198))
        assertEquals(listOf("rect", "path", "path", "path", "group"), types(ground))
        val contact = ground.at(3)
        assertEquals(listOf("#26221c0c", listOf(1.0, 6.0, "#4d221c0c")), listOf(contact.getString("color"), shadow(contact)))
        assertTrue(contact.getJSONArray("segments").toString().contains("cubic"))
        assertNull("the picture itself has no shadow on the ground", ground.at(4).getJSONArray("children").at(0).optJSONObject("shadow"))
    }

    @Test fun aFlatCommandOrGroupAndAFlatSurfaceStayAsTheyAre() {
        val flat = """{"type":"circle","x":150,"y":120,"radius":30,"color":"#facc15","flat":true}"""
        val group = """{"type":"group","flat":true,"children":[$sun]}"""
        val out = pass(flat, group)
        assertEquals(listOf(JSONObject(flat).toString(), JSONObject(group).toString()), listOf(out.at(1).toString(), out.at(2).toString()))
        val plain = JSONArray("[$land,$sun]")
        assertSame(plain, SurfaceStyle.pass(ToolSurface("m", 300, 300, style = "flat"), plain))
    }

    @Test fun aCardOfShapesHasNoSkyAndNoGround() {
        val out = pass(land, sun, """{"type":"image","id":"world.plants.flower","x":0,"y":0,"width":50,"height":50}""", surface = ToolSurface("v", 300, 300, style = "shapes"))
        assertEquals(listOf("rect", "circle", "image"), types(out))
        assertEquals(soft, shadow(out.at(0)))
        assertEquals(lift, shadow(out.at(2)))
        val declared = GraphicsContract.declaration(JSONObject("""{"id":"v","width":300,"height":300,"style":"shapes"}"""), JSONObject())
        assertEquals("shapes", declared.style)
        assertTrue(runCatching { GraphicsContract.declaration(JSONObject("""{"id":"v","width":300,"height":300,"style":"soft"}"""), JSONObject()) }.isFailure)
        assertTrue(runCatching { GraphicsContract.frame("""{"commands":[{"type":"circle","x":1,"y":1,"radius":1,"color":"#000000","flat":false}]}""", "open") }.isFailure)
        GraphicsContract.frame("""{"commands":[{"type":"group","flat":true,"children":[$sun]},{"type":"image","id":"world.plants.flower","x":0,"y":0,"width":10,"height":10,"flat":true}]}""", "open")
    }

    @Test fun lengthsScaleWithASurfaceOf600() {
        val big = ToolSurface("main", 600, 600, style = "scene")
        val out = pass("""{"type":"rect","x":-300,"y":500,"width":1200,"height":400,"color":"#65a30d"}""", """{"type":"circle","x":300,"y":200,"radius":60,"color":"#facc15"}""",
            """{"type":"circle","x":100,"y":100,"radius":6.5,"color":"#facc15"}""", surface = big)
        assertEquals(listOf(-300.0, -600.0, 1200.0, 1320.0), listOf("x", "y", "width", "height").map(out.at(0)::getDouble))
        assertEquals(5.0, out.at(2).getDouble("stroke"), 0.0)
        assertEquals(listOf(6.0, 10.0, "#382b2410"), shadow(out.at(3)))
        // A disk of 13 is 6.5 units of a box of 300: a share of 0.5.
        assertEquals(listOf(5.0, 8.5, "#31161208"), shadow(out.at(4)))
    }

    /** The pass runs after a glide mixes two frames: the layers of one list share the sky and the grounds of the mixed picture. */
    @Test fun aGlideFrameTakesTheStyleOfItsMixedPicture() {
        val glide = SurfaceGlide(75.0)
        val start = JSONArray("[$land,$sun]")
        val end = JSONArray("[$land,${sun.replace("\"radius\":30", "\"radius\":40").replace("#facc15", "#ef4444")}]")
        glide.retarget(start, 0L, false)
        glide.retarget(end, 0L, false)
        val now = SurfaceGlide.MIN_PRESS_NS / 2
        val shown = checkNotNull(glide.shown(now))
        val layers = SurfaceStyle.layers(scene, glide.frame(now), shown)
        // The sky, the ground run, and the cross-fade of the disk whose color changes.
        assertEquals(listOf(listOf("rect"), listOf("path", "path"), listOf("circle"), listOf("circle")), layers.map { types(it.commands) })
        assertEquals(0.1, layers[0].commands.at(0).getDouble("backdrop"), 0.0)
        assertEquals(listOf(soft, soft), layers.drop(2).map { shadow(it.commands.at(0)) })
        // After the glide, the frame is the whole target in its style.
        val after = SurfaceStyle.layers(scene, glide.frame(SurfaceGlide.PRESS_NS * 2), glide.shown(SurfaceGlide.PRESS_NS * 2))
        assertEquals(listOf(listOf("rect", "path", "path", "circle")), after.map { types(it.commands) })
    }

    @Test fun thePassOverItsOwnOutputChangesNothing() {
        val picture = """{"type":"group","transform":[1.3,0,0,1.3,150,198],"children":[{"type":"image","id":"world.plants.flower","x":-50,"y":-40,"width":100,"height":80}]}"""
        val once = pass(land, sun, picture, """{"type":"line","x":20,"y":220,"x2":280,"y2":220,"stroke":2,"color":"default"}""")
        assertSame(once, SurfaceStyle.pass(scene, once))
    }

    /** The drawing of [commands] on a surface of 200 in [scheme], on the card of the roles that the test builds from that scheme. */
    private fun drawn(scheme: androidx.compose.material3.ColorScheme, commands: String) =
        drawnSurface(ToolSurface("main", 200, 200), JSONArray(commands), scheme.drawingRoles(scheme.surface), background = scheme.surface.toArgb())
    /** The dark card of the drawing: the backdrop role of the dark roles, never a fixed color of one theme. */
    private val darkCard get() = AlphaDarkColors.drawingRoles(AlphaDarkColors.surface).getValue(BACKDROP_ROLE)
    private fun pixels(shot: Bitmap) = (0 until shot.width).flatMap { x -> (0 until shot.height).map { y -> shot.getPixel(x, y) } }
    private fun count(out: JSONArray, key: String): Int = (0 until out.length()).sumOf { index ->
        out.at(index).let { (if (it.has(key)) 1 else 0) + (it.optJSONArray("children")?.let { children -> count(children, key) } ?: 0) }
    }
    private fun text(x: Int, y: Int, color: String = "#000000") = """{"type":"text","x":$x,"y":$y,"size":18,"text":"A","color":"$color"}"""
    private fun backdrops(out: JSONArray) = (0 until out.length()).map { out.at(it) }.filter { it.getString("type") == "text" }.map { if (it.has("backdrop")) it.getDouble("backdrop") else null }

    /** R11: a near-black line shows on the dark card, a shape that covers the box keeps its color, and the light theme changes nothing. */
    @Test fun aDarkLineShowsOnTheDarkCard() {
        val line = """{"type":"line","x":0,"y":100,"x2":200,"y2":100,"stroke":12,"color":"#1a1a1a"}"""
        val dark = drawn(AlphaDarkColors, "[$line]").getPixel(100, 100)
        assertTrue("contrast ${ColorUtils.calculateContrast(dark, darkCard)}", ColorUtils.calculateContrast(dark, darkCard) >= 1.55)
        assertEquals(Color.rgb(0x1a, 0x1a, 0x1a), drawn(AlphaLightColors, "[$line]").getPixel(100, 100))
        // A text with no mark stands on a thing (the pass marks the others): it keeps the black that the kit gave it by that thing.
        val word = """[{"type":"circle","x":100,"y":100,"radius":90,"color":"#38bdf8"},{"type":"text","x":100,"y":100,"size":120,"text":"Ж","align":"center","baseline":"middle","color":"#000000"}]"""
        assertTrue("no black pixel of the word", pixels(drawn(AlphaDarkColors, word)).any { it == Color.BLACK })
        val cover = """{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"#141414"}"""
        assertEquals(Color.rgb(0x14, 0x14, 0x14), drawn(AlphaDarkColors, "[$cover]").getPixel(20, 20))
    }

    /** R8: a frame whose pass gives more than 24 commands a shadow draws no shadow, and its surface keeps no shadow from then on. */
    @Test fun aSurfaceOfMoreThan24ShadowsDrawsNoShadowFromThenOn() {
        fun disks(n: Int) = JSONArray((0 until n).joinToString(",", "[", "]") { """{"type":"circle","x":${10 + it * 9},"y":100,"radius":4,"color":"#facc15"}""" })
        val budget = SurfaceStyle.Budget()
        assertEquals(24, count(SurfaceStyle.styled(scene, disks(24), budget), "shadow"))
        val many = SurfaceStyle.styled(scene, disks(25), budget)
        assertEquals(0, count(many, "shadow"))
        // The shading of each disk, the sky with its gradient and its backdrop mark stay.
        assertEquals(listOf(26, 0.1), listOf(count(many, "gradient"), many.at(0).getDouble("backdrop")))
        assertEquals("no shadow comes back", 0, count(SurfaceStyle.styled(scene, disks(3), budget), "shadow"))
        assertEquals("another surface has its own budget", 3, count(SurfaceStyle.styled(scene, disks(3), SurfaceStyle.Budget()), "shadow"))
        // A glide frame counts the shadows of its layers.
        val glide = SurfaceGlide(75.0)
        glide.retarget(disks(30), 0L, false)
        glide.retarget(JSONArray(disks(30).toString().replace("\"y\":100", "\"y\":120")), 0L, false)
        val now = SurfaceGlide.MIN_PRESS_NS / 2
        val fresh = SurfaceStyle.Budget()
        assertEquals(0, SurfaceStyle.layers(scene, glide.frame(now), glide.shown(now), fresh).sumOf { count(it.commands, "shadow") })
        assertTrue(fresh.over)
    }

    /** T1: a hex text on the bare card, on the sky, or on a ground takes the backdrop mark of what is under it, and a text on a thing does not. */
    @Test fun aTextOnTheCardTheSkyOrAGroundTakesTheBackdropUnderIt() {
        val picture = """{"type":"image","id":"world.plants.flower","x":200,"y":20,"width":60,"height":60}"""
        // On the ground, in the sky, on the sun, on a picture, and a role color (the theme keeps it readable).
        val out = pass(land, sun, picture, text(40, 280), text(40, 40), text(150, 120), text(230, 50), text(60, 60, "default"))
        assertEquals(listOf(0.4, 0.1, null, null, null), backdrops(out))
        // A text in a group stands where the group puts it.
        val moved = pass(land, """{"type":"group","transform":[1,0,0,1,0,240],"children":[${text(40, 40)}]}""")
        assertEquals(0.4, moved.at(moved.length() - 1).getJSONArray("children").at(0).getDouble("backdrop"), 0.0)
        // A card of shapes has no sky: a text on it stands on the bare card. A flat text stays as it is.
        val card = SurfaceStyle.pass(ToolSurface("v", 300, 300, style = "shapes"), JSONArray("[$sun,${text(40, 40)},${text(150, 120)}]"))
        assertEquals(listOf(0.0, null), backdrops(card))
        assertEquals(listOf<Double?>(null), backdrops(pass(text(40, 40).replace("}", ",\"flat\":true}"))))
        assertSame("the pass over its own output changes nothing", out, SurfaceStyle.pass(scene, out))
    }

    /** T1: in the dark theme a marked hex text reads at 4.5:1 on what can be under it: the card, or the lightest ground that the card mixes. */
    @Test fun aMarkedTextReadsInTheDarkTheme() {
        fun word(keep: Double) = """[{"type":"text","x":100,"y":100,"size":160,"text":"Ж","align":"center","baseline":"middle","color":"#000000","backdrop":$keep}]"""
        // The color of the word is the pixel that differs most from the card (the edges of the glyph mix with the card).
        fun ink(keep: Double) = pixels(drawn(AlphaDarkColors, word(keep))).maxBy { ColorUtils.calculateContrast(it, darkCard) }
        val onCard = ColorUtils.calculateContrast(ink(0.0), darkCard)
        assertTrue("on the card $onCard", onCard >= 4.45 && onCard < 5.0)
        val lightestGround = backdropMix(Color.WHITE, darkCard, 0.4f)
        // The text of a ground stands on that ground: since S4 a text on the bare card takes the color that reads on the card. The drawer mixes
        // a white ground of the same mark into the lightest ground, and no card pixel reads at 4.45 on it, so the most distinct pixel is the word.
        val ground = """{"type":"rect","x":10,"y":10,"width":180,"height":180,"color":"#FFFFFF","backdrop":0.4}"""
        val onGround = ColorUtils.calculateContrast(pixels(drawn(AlphaDarkColors, word(0.4).replace("[{", "[$ground,{")))
            .maxBy { ColorUtils.calculateContrast(it, lightestGround) }, lightestGround)
        assertTrue("on a ground $onGround", onGround >= 4.45)
        assertTrue("the light theme changes nothing", pixels(drawn(AlphaLightColors, word(0.4))).any { it == Color.BLACK })
    }

    /**
     * Review of 2026-12-02, item 6: S4 gives a faint label an ink that reads, but a text at half alpha or less, such as a shadow copy or a
     * watermark, is faint on purpose and keeps its color.
     */
    @Test fun aTranslucentTextKeepsItsColor() {
        fun word(color: String) = """[{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"#ffffff"},""" +
            """{"type":"text","x":100,"y":100,"size":160,"text":"Ж","align":"center","baseline":"middle","color":"$color"}]"""
        fun ink(color: String) = pixels(drawn(AlphaLightColors, word(color))).maxOf { ColorUtils.calculateContrast(it, Color.WHITE) }
        val translucent = ink("#33000000")
        assertTrue("a translucent word $translucent", translucent < 2.0)
        val faint = ink("#eeeeee")
        assertTrue("an opaque faint word $faint", faint >= 4.45)
    }

    /** A frame with its own cover is lit by it, not by the card: no backdrop mark, and no lift in the dark theme. A cover of a role is the card. */
    @Test fun aFrameWithItsOwnCoverHasNoBackdropAndNoLift() {
        val own = """{"type":"rect","x":-150,"y":-150,"width":600,"height":600,"gradient":{"type":"linear","x":150,"y":0,"x2":150,"y2":300,"stops":[{"offset":0,"color":"#afe5fc"},{"offset":1,"color":"surface"}]}}"""
        val out = pass(own, land, text(40, 280))
        assertEquals(listOf("rect", "path", "path", "text"), types(out))
        assertEquals(0, count(out, "backdrop"))
        val role = pass("""{"type":"rect","x":-150,"y":-150,"width":600,"height":600,"color":"surface"}""", land, text(40, 280))
        assertEquals(listOf(0.4), backdrops(role))
        assertEquals(listOf(0.4, 0.4), listOf(role.at(1).getDouble("backdrop"), role.at(2).getDouble("backdrop")))
        val line = """{"type":"line","x":0,"y":100,"x2":200,"y2":100,"stroke":12,"color":"#1a1a1a"}"""
        val sky = """{"type":"rect","x":0,"y":0,"width":200,"height":200,"color":"#bfdbfe"}"""
        assertEquals(Color.rgb(0x1a, 0x1a, 0x1a), drawn(AlphaDarkColors, "[$sky,$line]").getPixel(100, 100))
    }

    /** R3 for frames that can keep no shadow, cap, or backdrop: a lit frame over the shadow budget, and a lit frame of a ground with no edge. */
    @Test fun aLitFrameWithNoMarkIsStyledOneTime() {
        val own = """{"type":"rect","x":0,"y":0,"width":300,"height":300,"color":"#0b1a3a"}"""
        val disks = (0 until 30).joinToString(",") { """{"type":"circle","x":${10 + it * 9},"y":100,"radius":4,"color":"#facc15"}""" }
        val budget = SurfaceStyle.Budget()
        val once = SurfaceStyle.styled(scene, JSONArray("[$own,$disks]"), budget)
        assertTrue(budget.over)
        assertEquals(once.toString(), SurfaceStyle.styled(scene, once, budget).toString())
        val ground = """{"type":"polygon","points":[[-10,220],[310,220],[310,310],[-10,310]],"color":"#4d7c0f"}"""
        val lit = pass(own, ground)
        assertEquals(lit.toString(), SurfaceStyle.pass(scene, lit).toString())
    }

    /** The pass of each frame of the kit, with the class of each command, for the comparisons of R1 and R6 (no pushed file: skipped). */
    @Test fun thePassOfEachKitFrameIsWritten() {
        val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "style-golden")
        val input = File(folder, "new-kit.json")
        assumeTrue("no style-golden/new-kit.json", input.exists())
        val screens = JSONArray(input.readText())
        val out = JSONArray()
        var styled = 0
        for (index in 0 until screens.length()) {
            val screen = screens.getJSONObject(index)
            val surfaces = screen.getJSONArray("surfaces").let { list -> (0 until list.length()).map { list.getJSONObject(it) } }
                .associate { it.getString("id") to ToolSurface(it.getString("id"), it.getInt("width"), it.getInt("height"), style = if (it.has("style")) it.getString("style") else null) }
            val frames = screen.getJSONArray("frames")
            val passed = JSONArray()
            for (at in 0 until frames.length()) {
                val frame = frames.getJSONObject(at)
                val commands = frame.getJSONObject("commands")
                val each = JSONObject()
                val classes = JSONObject()
                for (id in commands.keys()) {
                    val surface = checkNotNull(surfaces[id]) { id }
                    val list = mutableListOf<String>()
                    val result = SurfaceStyle.pass(surface, commands.getJSONArray(id), list)
                    // R3: the pass over its own output changes nothing.
                    assertEquals("${screen.getString("name")} $at $id", result.toString(), SurfaceStyle.pass(surface, result).toString())
                    if (result !== commands.getJSONArray(id)) styled++
                    each.put(id, result)
                    classes.put(id, JSONArray(list))
                }
                passed.put(JSONObject().put("commands", each).put("classes", classes))
            }
            out.put(JSONObject().put("name", screen.getString("name")).put("frames", passed))
        }
        File(folder, "pass.json").writeText(out.toString())
        assertTrue(styled > 0)
        // R3: each frame that Alpha 31 styled stays as it is.
        val a31 = File(folder, "a31-styled.json")
        if (!a31.exists()) return
        val old = JSONArray(a31.readText())
        for (index in 0 until old.length()) {
            val screen = old.getJSONObject(index)
            val surfaces = screen.getJSONArray("surfaces").let { list -> (0 until list.length()).map { list.getJSONObject(it) } }
                .associate { it.getString("id") to ToolSurface(it.getString("id"), it.getInt("width"), it.getInt("height"), style = "scene") }
            val frames = screen.getJSONArray("frames")
            for (at in 0 until frames.length()) {
                val commands = frames.getJSONObject(at).getJSONObject("commands")
                for (id in commands.keys()) {
                    val list = commands.getJSONArray(id)
                    if (list.toString().contains("\"shadow\"") || list.toString().contains("\"backdrop\"")) assertSame("${screen.getString("name")} $at $id", list, SurfaceStyle.pass(surfaces.getValue(id), list))
                }
            }
        }
    }
}
