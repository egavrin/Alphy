package com.alpha.assistant.tools

import com.alpha.assistant.ui.AlphaStyle
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * The one style of a drawing (docs/superpowers/specs/2026-11-30-one-style-host-design.md, section 5, with the eight look rules of
 * 2026-11-30-one-style-design.md): one pure pass over the commands of one surface, for each producer. It adds only gradient, shadow, cap,
 * backdrop, and its own shapes (a sky, a ground with its hill and its edge, the contact shadow of a picture). It adds no color of the theme:
 * the drawer resolves the role tones, the dark mix of a backdrop, and the dark shadow strength (SurfaceDrawing.kt).
 *
 * The producer marks facts, not rules. The surface style is "scene" (sky, ground with a hill, shapes, pictures), "shapes" (shapes and
 * pictures, a card of tiles), "flat" (no style), or none (the scene rules with no sky and no hill: an app or a game draws on the page of the
 * shell, and its floor stays level). A command or a group
 * with flat: true stays as it is with its children. Lengths are in units of a box of 300 and scale with the shorter side of the surface.
 */
internal object SurfaceStyle {
    /** The classes of the commands of a pass (R6, R7), in the order of [pass] over its input, and the sky first when the pass adds one. */
    const val SKY = "sky"; const val GROUND = "ground"; const val COVER = "cover"; const val THING = "thing"; const val SOME = "some-volume"
    const val PART = "part"; const val ARROW = "arrow"; const val THING_LINE = "thing-line"; const val PART_LINE = "part-line"
    const val AIR = "picture-air"; const val STANDS = "picture-ground"; const val PLAIN = "plain"; const val FLAT = "flat"; const val GROUP = "group"

    /** The soft shadows of the look target (evidence/style-target-2026-11-30/mock.py), straight down: y, blur, color of the style sheet. */
    private class Shadow(val y: Double, val blur: Double, val color: Int)
    private val SOFT = Shadow(3.0, 5.0, AlphaStyle.shadowSoft)
    private val LIGHT = Shadow(2.0, 3.5, AlphaStyle.shadowLight)
    private val LIFT = Shadow(4.0, 8.0, AlphaStyle.shadowLift)
    private val CONTACT = Shadow(1.0, 6.0, AlphaStyle.shadowContact)
    /** The roles that the dark theme makes light: their shading ends one step darker (dark look sheets of 2026-11-30, flat white wheels). */
    private val LIGHT_IN_DARK = setOf("default", "accent", "success", "warning", "error")
    private val ROLE_TONE = Regex("([a-z]+)([+-][123])?")
    private val ALPHA = Regex("@(\\d+)$")
    private val STYLED = listOf("shadow", "cap", "backdrop")

    /** The surface styles that a declaration may name (GraphicsContract.declaration). */
    val STYLES = setOf("scene", "shapes", "flat")

    /** The most commands with a shadow that a frame draws (R8): a shadow costs a blur at each draw of a running surface. */
    const val SHADOW_BUDGET = 24
    /** The keep share of the backdrop under a text: a ground, the sky of the host, or the bare card (the drawer lifts a text on it in dark). */
    private const val ON_GROUND = 0.4; private const val ON_SKY = 0.1; private const val ON_CARD = 0.0

    private const val CACHED = 16
    private class Styled(val commands: JSONArray, val surface: ToolSurface, val shadows: Boolean, val out: JSONArray)

    // The last results. A weak map would keep each picture for ever, because a result has the commands of its input in it.
    private val cache = ArrayDeque<Styled>()

    /** True for a filled shape that covers the box of [surface]: a sky or a card of the drawing itself (R11 keeps its colors). */
    fun covers(surface: ToolSurface, command: JSONObject): Boolean = filled(command) && Run(surface, null).let { it.covers(it.box(command)) }

    /**
     * True when [commands] have their own cover: a shape with a hex color that covers the box, such as a sky of the plan or the background of a
     * game, and no backdrop mark. Such a picture is lit by its cover, not by the card: no backdrop mark, and no lift in the dark theme. A cover
     * in role colors only is the card itself.
     */
    fun ownCover(surface: ToolSurface, commands: JSONArray): Boolean = Run(surface, null).let { run ->
        (0 until commands.length()).map(commands::getJSONObject).any { c ->
            !c.has("backdrop") && filled(c) && run.covers(run.box(c)) &&
                (GraphicsContract.gradientOf(c)?.getJSONArray("stops")?.let { s -> (0 until s.length()).any { hex(s.getJSONObject(it).getString("color")) } } ?: hex(c.getString("color")))
        }
    }

    /**
     * The shadow budget of one surface on the screen (R8). Once a frame of the surface gives more than [SHADOW_BUDGET] commands a shadow, the
     * surface draws no shadow for the rest of its life on the screen, so shadows never blink. Shading, caps, the sky, and the grounds stay.
     */
    class Budget { var over = false }

    /** [pass] behind a cache on the identity of [commands], in the shadow [budget] of the surface: a static screen pays one time. */
    fun styled(surface: ToolSurface, commands: JSONArray, budget: Budget = Budget()): JSONArray = synchronized(cache) {
        cache.firstOrNull { it.commands === commands && it.surface == surface && it.shadows == !budget.over }?.let { return@synchronized it.out }
        var out = pass(surface, commands, shadows = !budget.over)
        if (!budget.over && shadows(out) > SHADOW_BUDGET) { budget.over = true; out = pass(surface, commands, shadows = false) }
        out.also { cache.addFirst(Styled(commands, surface, !budget.over, it)); if (cache.size > CACHED) cache.removeLast() }
    }

    /** The count of commands with a shadow, in groups too. */
    private fun shadows(commands: JSONArray): Int = (0 until commands.length()).sumOf { index ->
        commands.getJSONObject(index).let { (if (it.has("shadow")) 1 else 0) + (it.optJSONArray("children")?.let(::shadows) ?: 0) }
    }

    /**
     * The commands of [surface] in the one style. A surface whose commands have a shadow, a cap, or a backdrop is styled already, as each
     * screen that Alpha 31 saved: it stays as it is, so the pass over its own output changes nothing. [classes] takes the class of each input
     * command in its order, depth first.
     */
    fun pass(surface: ToolSurface, commands: JSONArray, classes: MutableList<String>? = null, shadows: Boolean = true): JSONArray {
        if (surface.style == "flat" || commands.length() == 0 || styledAlready(commands)) return commands
        val run = Run(surface, classes, shadows)
        val scene = Scene(run, commands)
        val out = JSONArray()
        if (scene.sky) { out.put(run.sky()); classes?.add(SKY) }
        for (index in 0 until commands.length()) scene.top(commands.getJSONObject(index)).forEach(out::put)
        return out
    }

    /**
     * The layers of a glide frame (SurfaceGlide) in the one style. The pass runs after the glide mixes two frames, so each frame of a glide has
     * the style of its own numbers. [shown] is the whole picture of a glide of one list of shapes at this frame: its layers are parts of one
     * picture, so their sky, grounds, and pictures on a ground come from [shown], and the sky is a layer of its own under them. With no [shown],
     * each layer is a whole picture.
     */
    fun layers(surface: ToolSurface, layers: List<GlideLayer>, shown: JSONArray?, budget: Budget = Budget()): List<GlideLayer> {
        if (shown == null) return layers.map { GlideLayer(styled(surface, it.commands, budget), it.alpha, it.opaque) }
        if (surface.style == "flat" || shown.length() == 0 || styledAlready(shown)) return layers
        fun styledLayers(shadows: Boolean): List<GlideLayer> {
            val run = Run(surface, null, shadows)
            val scene = Scene(run, shown)
            val sky = if (scene.sky) listOf(GlideLayer(JSONArray().put(run.sky()), 1f)) else emptyList()
            return sky + layers.map { layer ->
                GlideLayer(JSONArray().apply { repeat(layer.commands.length()) { scene.top(layer.commands.getJSONObject(it)).forEach(::put) } }, layer.alpha, layer.opaque)
            }
        }
        val out = styledLayers(!budget.over)
        if (budget.over || out.sumOf { shadows(it.commands) } <= SHADOW_BUDGET) return out
        budget.over = true
        return styledLayers(false)
    }

    /** The facts of one picture that the style of each top-level command reads: its grounds, the ground with the hill, and its sky. */
    private class Scene(private val run: Run, commands: JSONArray) {
        /** The rules of a scene (a sky and grounds) apply: the surface is not a card of shapes. */
        private val scenery = run.surface.style != "shapes"
        private val top = (0 until commands.length()).map { commands.getJSONObject(it) }
        private val grounds = if (scenery) top.filter { !it.optBoolean("flat") && run.ground(it) }.map { run.box(it)!! to blue(colorOf(it)) } else emptyList()
        /** The boxes of the grounds, where a picture can stand. */
        private val stands = grounds.map { it.first }
        // Only the upper ground of land gets the hill, and only a box: a ground of water stays level.
        private val hill = if (run.surface.style == "scene") grounds.filterNot { it.second }.minByOrNull { it.first.top }?.first else null
        /**
         * A sky goes first in a scene, unless the picture fills the box itself. A surface with no style draws on the page of the shell, which has
         * no card to light: a sky there shows as a card in the page (DialogueStageContentTest, the one surface of the stage).
         */
        val sky = run.surface.style == "scene" && top.none { filled(it) && run.covers(run.box(it)) }

        init {
            run.lit = ownCover(run.surface, commands)
            run.onSky = sky
        }

        /** One top-level command in its style: a ground with its edge, a contact shadow and the picture over it, or one command. */
        fun top(command: JSONObject): List<JSONObject> = when {
            command.optBoolean("flat") -> { run.mark(command, FLAT); run.record(command, Matrix()); listOf(command) }
            scenery && run.ground(command) -> { run.classes?.add(GROUND); run.groundOf(command, hill != null && run.box(command) == hill && command.getString("type") in BOXES) }
            scenery && filled(command) && run.covers(run.box(command)) -> { run.mark(command, COVER); listOf(command) }
            else -> { val before = mutableListOf<JSONObject>(); val one = run.style(command, Matrix(), stands, before); before + one }
        }
    }

    private fun styledAlready(array: JSONArray): Boolean = (0 until array.length()).any {
        val command = array.getJSONObject(it)
        STYLED.any(command::has) || command.optJSONArray("children")?.let(::styledAlready) == true
    }

    private val BOXES = setOf("rect", "roundRect")
    /** A command that draws a filled area: a box, a disk, a polygon, or a path with no stroke. */
    private fun filled(c: JSONObject) = !c.has("stroke") && c.getString("type") in setOf("rect", "roundRect", "circle", "polygon", "path")
    /** The color of a command: its color, or the first stop of its own gradient. */
    private fun colorOf(c: JSONObject): String = GraphicsContract.gradientOf(c)?.getJSONArray("stops")?.getJSONObject(0)?.getString("color") ?: c.getString("color")
    private fun hex(color: String) = color.startsWith("#")
    private fun opaqueHex(color: String) = hex(color) && (color.length == 7 || color.startsWith("#ff", ignoreCase = true))
    /** A role tone that the drawer shows faint: muted (SurfaceDrawing MUTED_SHAPE_ALPHA), or 50 % alpha or less. */
    private fun faint(color: String) = color.startsWith("muted") || (ALPHA.find(color)?.groupValues?.get(1)?.toInt() ?: 100) <= 50
    /** A shape that the style can take: an opaque hex color, or a role tone that is not faint. */
    private fun solid(color: String) = if (hex(color)) opaqueHex(color) else !faint(color)
    private fun blue(color: String) = argb(color).let { (_, r, g, b) -> b > r + 30 && b > g }

    /** The affine transform of the groups around a command: x' = a x + c y + e, y' = b x + d y + f (GraphicsContract.frame). */
    private class Matrix(val m: DoubleArray = doubleArrayOf(1.0, 0.0, 0.0, 1.0, 0.0, 0.0)) {
        fun then(raw: JSONArray?): Matrix {
            raw ?: return this
            val n = DoubleArray(6) { raw.getDouble(it) }
            return Matrix(doubleArrayOf(m[0] * n[0] + m[2] * n[1], m[1] * n[0] + m[3] * n[1], m[0] * n[2] + m[2] * n[3], m[1] * n[2] + m[3] * n[3],
                m[0] * n[4] + m[2] * n[5] + m[4], m[1] * n[4] + m[3] * n[5] + m[5]))
        }
        /** The scale of the transform: a size of 1 inside is this size on the surface. */
        val scale get() = sqrt(abs(m[0] * m[3] - m[1] * m[2]))
        fun point(x: Double, y: Double) = m[0] * x + m[2] * y + m[4] to m[1] * x + m[3] * y + m[5]
        fun box(b: Box) = listOf(b.left to b.top, b.right to b.top, b.left to b.bottom, b.right to b.bottom)
            .map { (x, y) -> m[0] * x + m[2] * y + m[4] to m[1] * x + m[3] * y + m[5] }
            .let { p -> Box(p.minOf { it.first }, p.minOf { it.second }, p.maxOf { it.first }, p.maxOf { it.second }) }
    }
    private data class Box(val left: Double, val top: Double, val right: Double, val bottom: Double) {
        val width get() = right - left
        val height get() = bottom - top
        fun contains(p: Pair<Double, Double>) = p.first in left..right && p.second in top..bottom
    }

    /** One pass over one surface: its size, its unit, the classes that it takes, and whether its frame draws shadows (R8). */
    private class Run(val surface: ToolSurface, val classes: MutableList<String>?, val shadows: Boolean = true) {
        val w = surface.width.toDouble()
        val h = surface.height.toDouble()
        val k = min(w, h) / 300
        /** The frame has its own cover (no backdrop mark), and the host gives it a sky. */
        var lit = false
        var onSky = false
        /** The boxes on the surface of the filled shapes and the pictures drawn so far: a text over one of them reads on it. */
        private val things = mutableListOf<Box>()

        /** Notes the filled shapes and the pictures of [c], inside groups of [at], as things that a later text can stand on. */
        fun record(c: JSONObject, at: Matrix) {
            val type = c.getString("type")
            if (type == "group") c.getJSONArray("children").let { list -> val inside = at.then(c.optJSONArray("transform")); repeat(list.length()) { record(list.getJSONObject(it), inside) } }
            else if (filled(c) || type == "image" || type == "bitmap") box(c)?.let { things += at.box(it) }
        }

        /**
         * A hex text that stands on no thing takes the backdrop mark of what is under it: a ground, the sky, or the bare card. In the dark theme the
         * drawer lifts it until it reads there (SurfaceDrawing). A text on a thing keeps the color that the producer gave it by that thing.
         * shortcut: a thing is its bounding box, so a text near the corner of a disk reads as on the disk; test the shape when a label shows it.
         */
        private fun text(c: JSONObject, at: Matrix, grounds: List<Box>): JSONObject {
            if (lit || !hex(c.getString("color"))) return c
            val place = at.point(c.getDouble("x"), c.getDouble("y"))
            if (things.any { it.contains(place) }) return c
            return copy(c).put("backdrop", if (grounds.any { it.contains(place) }) ON_GROUND else if (onSky) ON_SKY else ON_CARD)
        }

        /** The class of a command, and of each command inside a group. */
        fun mark(c: JSONObject, kind: String) {
            classes?.add(kind)
            c.optJSONArray("children")?.let { list -> repeat(list.length()) { mark(list.getJSONObject(it), kind) } }
        }

        /** The box of a command by its own numbers, with the ends of the segments of a path (the points of the producer). */
        fun box(c: JSONObject): Box? {
            fun d(key: String) = c.getDouble(key)
            return when (c.getString("type")) {
                "rect", "roundRect", "arc", "image", "bitmap" -> Box(d("x"), d("y"), d("x") + d("width"), d("y") + d("height"))
                "circle" -> Box(d("x") - d("radius"), d("y") - d("radius"), d("x") + d("radius"), d("y") + d("radius"))
                "line" -> Box(min(d("x"), d("x2")), min(d("y"), d("y2")), max(d("x"), d("x2")), max(d("y"), d("y2")))
                "polygon", "polyline" -> points(c.getJSONArray("points").let { p -> (0 until p.length()).map { p.getJSONArray(it).getDouble(0) to p.getJSONArray(it).getDouble(1) } })
                "path" -> points(c.getJSONArray("segments").let { s -> (0 until s.length()).map(s::getJSONObject).filter { it.has("x") }.map { it.getDouble("x") to it.getDouble("y") } })
                else -> null
            }
        }
        private fun points(list: List<Pair<Double, Double>>) = if (list.isEmpty()) null else Box(list.minOf { it.first }, list.minOf { it.second }, list.maxOf { it.first }, list.maxOf { it.second })

        val near get() = 5 * k
        fun covers(b: Box?) = b != null && b.left <= near && b.top <= near && b.right >= w - near && b.bottom >= h - near
        /** A ground: a box, a polygon, or a closed path in an opaque hex color from edge to edge of the box, ending at its bottom, in its lower part. */
        fun ground(c: JSONObject): Boolean {
            val b = box(c) ?: return false
            val closed = c.getString("type") != "path" || c.getJSONArray("segments").let { s -> (0 until s.length()).any { s.getJSONObject(it).getString("type") == "close" } }
            return filled(c) && closed && c.getString("type") != "circle" && opaqueHex(colorOf(c)) &&
                b.left <= near && b.right >= w - near && b.bottom >= h - near && b.top >= h * 0.4 && b.top < h - near
        }

        /** The sky: the card is lighter at its top, and the whitening fades toward the ground. It reaches far past the box for a tall stage. */
        fun sky(): JSONObject = JSONObject().put("type", "rect").put("x", -w / 2).put("y", -h).put("width", 2 * w).put("height", 2.2 * h)
            .put("gradient", linear(Box(-w / 2, -h, 1.5 * w, 1.2 * h), AlphaStyle.skyTop, AlphaStyle.skyEnd)).put("backdrop", 0.1)

        /**
         * A ground: shaded from its top in its own color, with a light edge, keeping 0.4 of its colors on a dark card. The [hill] ground is a
         * long low wave near its line: highest at x 40, on the line less 1 at the center, lowest at x 260 (the look target, mock.py).
         */
        fun groundOf(c: JSONObject, hill: Boolean): List<JSONObject> {
            val b = box(c)!!
            val color = colorOf(c)
            val edge = toneHex(color, 2, 75)
            val top = (0..8).map { index -> val x = b.left + b.width * index / 8; fixed(x) to fixed(b.top - k - 2.5 * k * cos(2 * PI * (x - 40 * k) / (440 * k))) }
            if (hill) {
                val shape = JSONObject().put("type", "path").put("segments", segments(top + listOf(b.right to b.bottom, b.left to b.bottom), smooth = false, closed = true))
                return listOf(backdrop(shaded(shape, c, true)),
                    backdrop(JSONObject().put("type", "path").put("segments", segments(top, smooth = false, closed = false)).put("stroke", 2.5 * k)
                        .put("color", edge).put("cap", "round")))
            }
            val ground = backdrop(shaded(copy(c), c, false))
            if (c.getString("type") !in BOXES) return listOf(ground)
            return listOf(ground, backdrop(JSONObject().put("type", "line").put("x", fixed(b.left)).put("y", fixed(b.top + k)).put("x2", fixed(b.right)).put("y2", fixed(b.top + k))
                .put("stroke", 2.5 * k).put("color", edge).put("cap", "round")))
        }
        /** A ground keeps 0.4 of its colors on a dark card, unless the frame has its own cover. */
        private fun backdrop(shape: JSONObject) = if (lit) shape else shape.put("backdrop", ON_GROUND)
        /** [shape] with the shading of a ground from its top, from the color of [from], or with the own gradient of [from] over its new box. */
        private fun shaded(shape: JSONObject, from: JSONObject, moved: Boolean): JSONObject {
            val own = GraphicsContract.gradientOf(from)
            shape.remove("color")
            if (own != null && !moved) return shape
            val stops = own?.getJSONArray("stops") ?: colorOf(from).let { JSONArray().put(stop(0.0, toneHex(it, 1))).put(stop(1.0, toneHex(it, -1))) }
            if (own != null) shape.remove("gradient")
            return shape.put("gradient", linear(drawnBox(shape), stops))
        }

        /**
         * One command in its style, inside groups of [at]. [grounds] are the boxes of the grounds of the scene, and [before] takes the contact
         * shadows that go before the top command of a picture on a ground.
         */
        fun style(c: JSONObject, at: Matrix, grounds: List<Box>, before: MutableList<JSONObject>): JSONObject {
            if (c.optBoolean("flat")) { mark(c, FLAT); record(c, at); return c }
            val type = c.getString("type")
            if (type == "group") {
                classes?.add(GROUP)
                val inside = at.then(c.optJSONArray("transform"))
                val children = c.getJSONArray("children")
                return copy(c).put("children", JSONArray().apply { repeat(children.length()) { put(style(children.getJSONObject(it), inside, grounds, before)) } })
            }
            if (type == "text") { classes?.add(PLAIN); return text(c, at, grounds) }
            record(c, at)
            if (type == "image") {
                val real = at.box(box(c)!!)
                val x = (real.left + real.right) / 2
                if (grounds.any { abs(real.bottom - it.top) <= 14 * k && x >= it.left && x <= it.right }) {
                    classes?.add(STANDS)
                    val rx = fixed(max(8 * k, real.width * 0.27))
                    if (shadows) before += JSONObject().put("type", "path").put("segments", segments(ellipse(fixed(x), fixed(real.bottom - k), rx, fixed(max(3 * k, rx * 0.12))), smooth = true, closed = true))
                        .put("color", AlphaStyle.contactMark).put("shadow", shadow(CONTACT))
                    return c
                }
                classes?.add(AIR)
                return copy(c).put("shadow", shadow(LIFT))
            }
            if (type == "bitmap" || !c.has("color") && GraphicsContract.gradientOf(c) == null) { classes?.add(PLAIN); return c }
            val color = colorOf(c)
            if (!solid(color)) { classes?.add(PLAIN); return c }
            val g = at.scale
            if (c.has("stroke")) {
                val out = copy(c)
                // A line, an arc, or an open path is 3 wide at least. The outline of a box (polyline) and of a disk (a whole arc from 0) keeps its width.
                val outline = type == "polyline" || type == "arc" && c.getDouble("start") == 0.0 && c.getDouble("sweep") == 360.0
                if (!outline && c.getDouble("stroke") * g < 3 * k) out.put("stroke", fixed(3 * k / g))
                out.put("cap", "round")
                if (hex(color)) { classes?.add(THING_LINE); out.put("shadow", shadow(SOFT)) } else classes?.add(PART_LINE)
                return out
            }
            if (!filled(c)) { classes?.add(PLAIN); return c }
            val b = box(c)!!
            var out = copy(c)
            // A box of a role tone has round corners, as the honey cells of the target.
            if (!hex(color) && type == "rect" && min(b.width, b.height) >= 4) out.put("type", "roundRect").put("radius", fixed(minOf(8 * k / g, b.width / 4, b.height / 4)))
            // A solid arrow (the only kit shape with quad segments) and a role tone at a part alpha are diagram parts: a light shadow only.
            val arrow = type == "path" && c.getJSONArray("segments").let { s -> (0 until s.length()).any { s.getJSONObject(it).getString("type") == "quad" } }
            val share = if (arrow || !hex(color) && ALPHA.containsMatchIn(color)) 0.0 else ((min(b.width, b.height) * g - 5 * k) / (3 * k)).coerceIn(0.0, 1.0)
            classes?.add(if (arrow) ARROW else if (share == 0.0) PART else if (share == 1.0) THING else SOME)
            if (share > 0 && GraphicsContract.gradientOf(c) == null) out = volume(out, color, share)
            return out.put("shadow", shadow(LIGHT, SOFT, share))
        }

        /**
         * The volume of a thing: lighter at its upper left. A hex color shades from one step lighter to its own color, and a role tone from one
         * step lighter to one step darker for a role that the dark theme makes light, else to its own color. With a share below 1 the shading
         * comes in evenly: a hex color mixes toward its shading, and a role tone keeps its own color over the middle of the shape.
         */
        private fun volume(shape: JSONObject, color: String, share: Double): JSONObject {
            val stops = if (hex(color)) {
                val light = toneHex(color, 1)
                JSONArray().put(stop(0.0, if (share < 1) mixHex(color, light, share) else light)).put(stop(1.0, color))
            } else {
                val (role, step) = ROLE_TONE.matchEntire(color)!!.destructured.let { (name, steps) -> name to (steps.toIntOrNull() ?: 0) }
                val tone = { n: Int -> role + (if (n > 0) "+$n" else if (n < 0) "$n" else "") }
                val light = tone(min(3, step + 1)); val dark = tone(if (role in LIGHT_IN_DARK) max(-3, step - 1) else step)
                if (share < 1) JSONArray().put(stop(0.0, light)).put(stop(share / 2, color)).put(stop(1 - share / 2, color)).put(stop(1.0, dark))
                else JSONArray().put(stop(0.0, light)).put(stop(1.0, dark))
            }
            shape.remove("color")
            val b = drawnBox(shape)
            return shape.put("gradient", JSONObject().put("type", "radial").put("x", fixed(b.left + b.width * 0.38)).put("y", fixed(b.top + b.height * 0.34))
                .put("radius", fixed(max(0.1, max(b.width, b.height) * 0.8))).put("stops", stops))
        }

        /** The box of a command as the kit's gradient reads it (kinds.js boxOf): a path with the controls of its cubic segments. */
        private fun drawnBox(c: JSONObject): Box = if (c.getString("type") == "path") c.getJSONArray("segments").let { s ->
            points((0 until s.length()).map(s::getJSONObject).flatMap { one -> listOf("x" to "y", "cx1" to "cy1", "cx2" to "cy2").filter { one.has(it.first) }.map { one.getDouble(it.first) to one.getDouble(it.second) } })!!
        } else box(c)!!

        private fun linear(b: Box, vararg colors: String) = linear(b, JSONArray().put(stop(0.0, colors[0])).put(stop(1.0, colors[1])))
        private fun linear(b: Box, stops: JSONArray) = JSONObject().put("type", "linear").put("x", fixed(b.left + b.width / 2)).put("y", fixed(b.top))
            .put("x2", fixed(b.left + b.width / 2)).put("y2", fixed(b.top + max(b.height, 0.1))).put("stops", stops)
        private fun stop(offset: Double, color: String) = JSONObject().put("offset", offset).put("color", color)

        /** A shadow of the look target, scaled with the surface, or the shadow between [from] (share 0) and [to] (share 1). None past the budget. */
        fun shadow(from: Shadow, to: Shadow = from, share: Double = 1.0): JSONObject? {
            if (!shadows) return null
            fun mix(a: Double, b: Double) = a + (b - a) * share
            fun channel(shift: Int) = Math.round(mix(((from.color ushr shift) and 255).toDouble(), ((to.color ushr shift) and 255).toDouble())).toInt()
            return JSONObject().put("y", fixed(mix(from.y, to.y) * k)).put("blur", fixed(mix(from.blur, to.blur) * k))
                .put("color", "#" + listOf(24, 16, 8, 0).joinToString("") { "%02x".format(channel(it)) })
        }
    }

    private fun copy(c: JSONObject) = JSONObject(c, c.keys().asSequence().toList().toTypedArray())
    /** A number with 2 decimals, as the kit's numbers (kinds.js fixed). */
    private fun fixed(value: Double) = Math.round(value * 100) / 100.0

    /** The points of an ellipse at 8 places around its center, with 1 decimal (library.js ellipse). */
    private fun ellipse(cx: Double, cy: Double, rx: Double, ry: Double) = (0 until 8).map {
        Math.round((cx + rx * cos(it * PI / 4)) * 10) / 10.0 to Math.round((cy + ry * kotlin.math.sin(it * PI / 4)) * 10) / 10.0
    }
    /** The segments of a path through [points]: straight lines, or a smooth curve through each point (kinds.js segmentsOf). */
    private fun segments(points: List<Pair<Double, Double>>, smooth: Boolean, closed: Boolean): JSONArray {
        val count = points.size
        fun point(index: Int) = points[if (closed) (index + count) % count else index.coerceIn(0, count - 1)]
        fun at(o: JSONObject, p: Pair<Double, Double>) = o.put("x", fixed(p.first)).put("y", fixed(p.second))
        val out = JSONArray().put(at(JSONObject().put("type", "move"), points[0]))
        for (index in 1 until count + (if (closed) 1 else 0)) {
            val (a, b, c, d) = listOf(point(index - 2), point(index - 1), point(index), point(index + 1))
            if (!smooth) { out.put(at(JSONObject().put("type", "line"), c)); continue }
            out.put(at(JSONObject().put("type", "cubic").put("cx1", fixed(b.first + (c.first - a.first) / 6)).put("cy1", fixed(b.second + (c.second - a.second) / 6))
                .put("cx2", fixed(c.first - (d.first - b.first) / 6)).put("cy2", fixed(c.second - (d.second - b.second) / 6)), c))
        }
        if (closed) out.put(JSONObject().put("type", "close"))
        return out
    }

    /** A hex color as [alpha, red, green, blue]. */
    private fun argb(color: String): IntArray {
        val digits = if (color.length == 7) "ff" + color.substring(1) else color.substring(1)
        return IntArray(4) { digits.substring(2 * it, 2 * it + 2).toInt(16) }
    }
    private fun hex2(value: Double) = "%02x".format(Math.round(value).toInt().coerceIn(0, 255))
    /** A tone of a hex color, as the kit mixes it (draw.js colorOf): 30 % toward white for each step up, 25 % toward black for each step down. */
    private fun toneHex(color: String, step: Int, alpha: Int = 100): String {
        val (a, r, g, b) = argb(color)
        val mix = if (step > 0) 0.3 * step else -0.25 * step
        val channels = listOf(r, g, b).joinToString("") { hex2(it + ((if (step > 0) 255 else 0) - it) * mix) }
        return if (a == 255 && alpha == 100) "#$channels" else "#${hex2(a * alpha / 100.0)}$channels"
    }
    /** The hex color between [from] and [to] at [share]. */
    private fun mixHex(from: String, to: String, share: Double): String {
        val (a1, r1, g1, b1) = argb(from); val (a2, r2, g2, b2) = argb(to)
        fun m(x: Int, y: Int) = hex2(x + (y - x) * share)
        return if (a1 == 255 && a2 == 255) "#${m(r1, r2)}${m(g1, g2)}${m(b1, b2)}" else "#${m(a1, a2)}${m(r1, r2)}${m(g1, g2)}${m(b1, b2)}"
    }
}
