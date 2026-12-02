package com.alpha.assistant.tools

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import androidx.core.graphics.ColorUtils
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.json.JSONArray
import org.json.JSONObject
import java.util.WeakHashMap
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

// The host places the labels of a drawing of a model (docs/superpowers/plans/2026-12-01-system-fixes.md, S4) by the rules of its own texts
// (DataTextPlace.kt): a label on a text, over a line, over an arrow, or past the edge of the drawing takes the smallest free shift, the other
// side, or a place further away with a leader line. A label wider than the drawing is cut after a whole word. The geometry here is plain, in
// units of the drawing, and [SurfaceLabels] reads it from the commands and writes the moves back.

/**
 * The spacing limits of S4 for a label of [LABEL_FONT] units, from the house style of github.com/bybit-exchange/svg-diagram (MIT). They
 * scale with the size of the label. A move aims for them. The text check counts a label that crosses a line, not a label inside them: 193
 * labels of the stored screens stand inside them with no crossing, most of them tick labels of an axis 5 to 8 units off by design.
 */
internal const val LABEL_FONT = 12f
internal const val LINE_CLEARANCE = 10f
internal const val CURVE_CLEARANCE = 15f
/** A line whose end comes this near to a label, as a share of its size, leads to that label: it is its leader, no obstacle. */
internal const val LEADER_REACH = .5f
/** The distance of the samples along a line, as in kit/src/neat.js NEAT.step. */
private const val STEP = 1.5f

/**
 * An opaque shape drawn after a line, or a text of the ready thing of the line: a text that it holds whole hides the line there or belongs
 * with it, as kit/src/neat.js hidden reads it. [round] means the ellipse in [box].
 */
internal class Cover(val box: Rect, val round: Boolean = false) {
    /** True when each corner of [text], [slack] inside it, lies in the cover. */
    fun holds(text: Rect, slack: Float = 0f): Boolean = listOf(Offset(text.left + slack, text.top + slack), Offset(text.right - slack, text.top + slack),
        Offset(text.left + slack, text.bottom - slack), Offset(text.right - slack, text.bottom - slack)).all { p ->
        if (!round) p.x >= box.left && p.x <= box.right && p.y >= box.top && p.y <= box.bottom
        else ((p.x - box.center.x) / (box.width / 2)).let { it * it } + ((p.y - box.center.y) / (box.height / 2)).let { it * it } <= 1f
    }
}

/**
 * A line or an arrow of a drawing: its points in the units of the drawing, half its width, and the [covers] where a text hides it. [source]
 * is the index of its command at the top and of its run in a path (-1 for a whole command), or null for a line of a ready thing or an arrow.
 */
internal class LabelLine(val points: List<Offset>, val half: Float, val curve: Boolean, val arrow: Boolean = false, val covers: List<Cover> = emptyList(),
    val source: Pair<Int, Int>? = null) {
    val bounds = Rect(points.minOf { it.x } - half, points.minOf { it.y } - half, points.maxOf { it.x } + half, points.maxOf { it.y } + half)
    /** True when the line shows at the text [box]: no cover holds it. */
    fun shows(box: Rect, slack: Float = 0f) = covers.none { it.holds(box, slack) }
}

/**
 * A text of a drawing: its words, its ink [box] as it is drawn, the [room] that it takes when it moves (its chip, or the box of the width
 * table), its size, its alignment as a share of its width (0 start, 0.5 center, 1 end), and whether the host may move it.
 */
internal class LabelText(val text: String, val box: Rect, val room: Rect, val size: Float, val align: Float, val movable: Boolean)

/**
 * The new place of a label: its [room] there, its words (cut after a whole word, or as before), the leader line to it, if any, and the model
 * lines that go with the old place: its leader or its underline.
 */
internal class LabelMove(val room: Rect, val text: String, val leader: List<Offset>?, val drop: List<LabelLine> = emptyList())

/** Points along a polyline, one each [STEP], so a short line has its ends and a long one has no gap. */
internal fun sampled(points: List<Offset>): List<Offset> = if (points.size < 2) points else buildList {
    add(points[0])
    for (i in 1 until points.size) {
        val a = points[i - 1]; val b = points[i]
        val count = max(1, ceil(hypot(b.x - a.x, b.y - a.y) / STEP).toInt())
        for (k in 1..count) add(Offset(a.x + (b.x - a.x) * k / count, a.y + (b.y - a.y) * k / count))
    }
}

/** True when a line of [points] and half width [half] crosses [box] by more than [margin]: the test of kit/src/neat.js for a line through a text. */
internal fun overLine(box: Rect, points: List<Offset>, half: Float, margin: Float): Boolean = points.any {
    it.x > box.left - half + margin && it.x < box.right + half - margin && it.y > box.top - half + margin && it.y < box.bottom + half - margin
}

/** The distance from [point] to [box], 0 inside it. */
private fun distance(point: Offset, box: Rect) = hypot(max(0f, max(box.left - point.x, point.x - box.right)), max(0f, max(box.top - point.y, point.y - box.bottom)))

/**
 * True when an end of the line of [points] comes within [reach] of [box] past its half width [half], and the line stops there: it leads to the
 * text of the box. A line that runs on through the text further than [reach] from that end, such as a grid line under a label, is no leader.
 */
internal fun leads(box: Rect, points: List<Offset>, half: Float, reach: Float): Boolean {
    if (points.isEmpty()) return false
    val end = if (distance(points.first(), box) <= distance(points.last(), box)) points.first() else points.last()
    return distance(end, box) - half <= reach && !overLine(box, points.filter { hypot(it.x - end.x, it.y - end.y) > reach + half }, half, TEXT_MARGIN.toFloat())
}

/** The room between [box] and the edge of [line]. */
internal fun gap(box: Rect, line: LabelLine): Float = line.points.minOf { distance(it, box) } - line.half

/** The width of [text] at [size] by the width table, or null when it has a character of another script: then the font itself measures it. */
internal fun tableWidth(text: String, size: Float): Float? {
    var em = 0f
    var at = 0
    while (at < text.length) {
        val point = text.codePointAt(at)
        em += if (point >= 0x1f000) 1.25f else WIDTHS[point] ?: return null
        at += Character.charCount(point)
    }
    return em * size
}

/** The width of [text] at [size] by the width table, 1 em for a character of another script, as kit/src/neat.js widthOf counts it. */
internal fun labelWidth(text: String, size: Float): Float = tableWidth(text, size) ?: text.codePoints().toArray().sumOf { (WIDTHS[it] ?: if (it >= 0x1f000) 1.25f else 1f).toDouble() }.toFloat() * size

/**
 * The width of a character in em on the wide side, the table of kit/src/neat.js WIDTHS: the advance of Nunito at weight 800 to the nearest
 * 0.05 em, with a column of Cyrillic letters (the table of svg-diagram has only Latin and CJK). SurfaceLabelsTest holds the two tables equal.
 */
private val WIDTHS: Map<Int, Float> = mapOf(25 to "ij.,:;!'·  ", 30 to "I | ", 35 to "lJ/\\", 40 to "frt()[]{}°²³", 45 to "г?-*", 50 to "cszстэ\"–_•↑↓ ",
    55 to "aekvxyFLаеёзухьяГ«»", 60 to "0123456789bdghnopquEZбвийклнопчЕЁ+×÷=<>#^~$€₽", 65 to "PSTYдрцъЗРТУ", 70 to "BCKRXмБВКСХЧЬЭЯ", 75 to "ADGNUVАИЙЛП&",
    80 to "HOQыДНОЦЪ…", 85 to "wжфшю", 90 to "mMщМФ", 95 to "Ы%@½", 100 to "—→←★ ", 105 to "ЖЮ", 110 to "WШ№", 115 to "Щ")
    .flatMap { (width, chars) -> chars.codePoints().toArray().map { it to width / 100f } }.toMap()

/**
 * The new place of each of [texts] in their order of draw, or null where a text stays: a text that cannot move, a text with no fault, or a
 * text with no free place. A text has a fault when its ink lies on an earlier text, when a line or an arrow crosses it, or when it leaves
 * [area]. The later text of two moves, so a label that a model adds over its picture gives way to the picture. A free place lies in [area],
 * meets no earlier text, no line, and no mark of [marks] in part, and keeps the clearance of S4 from each line; with no such place near, the
 * nearest place that only meets nothing. Texts of one column, such as the values of a chart, move by one offset or stay. [width] measures a
 * text at a size on the wide side, for the cut of a label that is wider than [area].
 */
internal fun placeLabels(texts: List<LabelText>, lines: List<LabelLine>, area: Rect, width: (String, Float) -> Float, marks: List<Cover> = emptyList()): List<LabelMove?> {
    val margin = TEXT_MARGIN.toFloat()
    val placed = ArrayList<Rect>()
    fun inside(box: Rect) = box.left >= area.left - margin && box.top >= area.top - margin && box.right <= area.right + margin && box.bottom <= area.bottom + margin
    // A line crosses a text by any part of its width: the text check counts a pixel, finer than a unit of the drawing.
    fun crosses(box: Rect, among: List<LabelLine>) = among.any { it.bounds.overlaps(box) && overLine(box, it.points, it.half, 0f) && it.shows(box) }

    /** One text of [texts] with the lines around it and its room after a cut. */
    class Fit(val t: LabelText) {
        val reach = LEADER_REACH * t.size
        val own = lines.filter { leads(t.box, it.points, it.half, reach) }
        val others = lines.filter { line -> own.none { it === line } }
        // A thin model line of the top that leads to the label, or that underlines it and turns to its thing, goes when the label moves: the
        // host draws the leader again from its thing. A line of a ready thing or an arrow stays.
        val drop = lines.filter { it.source != null && 2 * it.half <= 1.5f * max(1f, t.size / LABEL_FONT) &&
            (own.any { o -> o === it } || underlines(t.box, it.points, it.half, reach)) }
        val kept = own.filter { line -> drop.none { it === line } }
        val obstacles = others.filter { line -> drop.none { it === line } }
        val faulty get() = placed.any { inkOverlap(it, t.box, margin) } || crosses(t.box, others) || !inside(t.box)
        val text = if (t.room.width > area.width - 2 * margin) labelAtWords(t.text) { width(it, t.size) <= area.width - 2 * margin } ?: t.text else t.text
        // A chip keeps its padding around a cut text, and the anchor of the alignment stays.
        val wide = if (text == t.text) t.room.width else width(text, t.size) + t.room.width - width(t.text, t.size)
        val anchor = t.room.left + t.align * t.room.width
        val room = Rect(anchor - t.align * wide, t.room.top, anchor - t.align * wide + wide, t.room.bottom)
        val scale = t.size / LABEL_FONT
        val row = room.height + 2 * margin
        fun clear(box: Rect) = obstacles.none { gap(box, it) < (if (it.curve) CURVE_CLEARANCE else LINE_CLEARANCE) * scale && it.shows(box) }
        // The kept leader of a label may end at it, never run into it at its new place.
        fun free(box: Rect) = inside(box) && placed.none { inkOverlap(it, box, margin) } && !crosses(box, obstacles) &&
            kept.none { overLine(box, it.points, it.half, margin) } && marks.none { it.box.overlaps(box) && !it.holds(box) }
        // A near place keeps a part of the columns of the old place and moves at most one and a half rows: it reads as the same label with no line.
        fun near(box: Rect) = box.left < room.right && box.right > room.left && abs(box.top - room.top) <= 1.5f * row
        fun spots() = spots(room, area, row, curveSide(room, obstacles, CURVE_CLEARANCE * scale + row))
        fun move(spot: Rect): LabelMove {
            // A dropped line gives a new leader from its thing, unless all of it lies at the label, as an underline. A kept leader that no
            // longer reaches the label gets a line from its end. A label far from its place with neither gets a line from its anchor.
            val thing = drop.map { l -> listOf(l.points.first(), l.points.last()).maxBy { distance(it, t.box) } }.firstOrNull { distance(it, t.box) > reach }
            val from = thing ?: kept.flatMap { listOf(it.points.first(), it.points.last()) }.minByOrNull { distance(it, t.box) }
            // A thin model line that stops short of the label within its size, past the reach, is its leader there: the line to the far place
            // goes on from its end. It stays, as a tick or the end of a grid line may stop there too.
            val short = lines.filter { it.source != null && 2 * it.half <= 1.5f * max(1f, t.size / LABEL_FONT) && leads(t.box, it.points, it.half, t.size) }
                .flatMap { listOf(it.points.first(), it.points.last()) }.minByOrNull { distance(it, t.box) }
            val start = short ?: Offset(anchor, t.box.center.y)
            val leader = when {
                from != null -> listOf(from, nearest(from, spot)).takeIf { distance(from, spot) > reach }
                !near(spot) -> listOf(start, nearest(start, spot))
                else -> null
            }
            return LabelMove(spot, text, leader, drop)
        }
    }

    val fits = texts.map(::Fit)
    val moves = arrayOfNulls<LabelMove>(texts.size)
    val done = BooleanArray(texts.size)
    for ((index, fit) in fits.withIndex()) {
        if (done[index]) continue
        val column = column(texts, index)
        if (column.size > 1) {
            column.forEach { done[it] = true }
            val members = column.map(fits::get)
            val offset = if (members.none { it.faulty }) null else {
                val union = members.map { it.room }.reduce { a, b -> Rect(min(a.left, b.left), min(a.top, b.top), max(a.right, b.right), max(a.bottom, b.bottom)) }
                val row = members.maxOf { it.row }
                val offsets = spots(union, area, row, 0).filter { it.left < union.right && it.right > union.left && abs(it.top - union.top) <= 1.5f * row }
                    .map { Offset(it.left - union.left, it.top - union.top) }
                    .filter { o -> members.all { it.free(it.room.translate(o)) } }
                offsets.firstOrNull { o -> members.all { it.clear(it.room.translate(o)) } } ?: offsets.firstOrNull()
            }
            for ((at, member) in column.zip(members)) {
                if (offset == null) { placed += member.t.box; continue }
                val spot = member.room.translate(offset)
                placed += spot
                moves[at] = member.move(spot)
            }
            continue
        }
        done[index] = true
        if (!fit.t.movable || !fit.faulty) { placed += fit.t.box; continue }
        val (close, far) = fit.spots().filter(fit::free).partition(fit::near)
        val spot = close.firstOrNull(fit::clear) ?: close.firstOrNull() ?: far.firstOrNull(fit::clear) ?: far.firstOrNull()
        if (spot == null) { placed += fit.t.box; continue }
        placed += spot
        moves[index] = fit.move(spot)
    }
    return moves.toList()
}

/**
 * The column of the text [index] of [texts]: the movable texts with its anchor, alignment, and size, each at most three rows below the one
 * before, as the values or the names of the rows of a chart. A text alone is a column of one.
 */
private fun column(texts: List<LabelText>, index: Int): List<Int> {
    val t = texts[index]
    if (!t.movable) return listOf(index)
    fun anchor(o: LabelText) = Math.round(2 * (o.room.left + o.align * o.room.width)) / 2f
    val same = texts.indices.filter { val o = texts[it]; o.movable && o.align == t.align && o.size == t.size && anchor(o) == anchor(t) }.sortedBy { texts[it].box.top }
    val row = 3 * (t.box.height + 2 * TEXT_MARGIN)
    var first = same.indexOf(index)
    var last = first
    while (first > 0 && texts[same[first]].box.top - texts[same[first - 1]].box.top <= row) first--
    while (last < same.lastIndex && texts[same[last + 1]].box.top - texts[same[last]].box.top <= row) last++
    return same.subList(first, last + 1)
}

/**
 * True when the line of [points] ends at [box] in an underline: from its end within [reach], it runs along the box with no crossing for a
 * quarter of the width of the box, and it bends away to its thing. A straight line along a text, such as a grid line, is no underline.
 */
internal fun underlines(box: Rect, points: List<Offset>, half: Float, reach: Float): Boolean {
    if (points.size < 2) return false
    val run = if (distance(points.first(), box) <= distance(points.last(), box)) points else points.asReversed()
    if (distance(run.first(), box) - half > reach) return false
    val along = run.takeWhile { distance(it, box) - half <= reach && !overLine(box, listOf(it), half, TEXT_MARGIN.toFloat()) }
    if (along.isEmpty() || along.maxOf { it.x } - along.minOf { it.x } < box.width / 4) return false
    val a = run.first()
    val b = run.last()
    val length = hypot(b.x - a.x, b.y - a.y)
    return length > 0f && run.any { abs((b.x - a.x) * (a.y - it.y) - (a.x - it.x) * (b.y - a.y)) / length > 2 * TEXT_MARGIN + half }
}

/** The point of [box] nearest to [point]. */
private fun nearest(point: Offset, box: Rect) = Offset(point.x.coerceIn(box.left, box.right), point.y.coerceIn(box.top, box.bottom))

/**
 * The side of the nearest curve within [range] of [room] where a label goes: -1 above a curve that goes down, 1 below a curve that goes up,
 * and 0 with no curve near or a level one.
 */
private fun curveSide(room: Rect, lines: List<LabelLine>, range: Float): Int {
    var best: Pair<LabelLine, Int>? = null
    var least = range
    for (line in lines) if (line.curve) line.points.forEachIndexed { index, point ->
        val far = distance(point, room)
        if (far < least) { least = far; best = line to index }
    }
    val (line, index) = best ?: return 0
    val a = line.points[maxOf(0, index - 2)]; val b = line.points[minOf(line.points.lastIndex, index + 2)]
    if (abs(b.x - a.x) < 1e-3f) return 0
    val slope = (b.y - a.y) / (b.x - a.x)
    return if (abs(slope) < .05f) 0 else if (slope > 0) -1 else 1
}

/**
 * The places of [room] that a move tries, nearest first: shifts of half a [row] up to 3 rows up and down, and of a quarter of its width up to
 * the other side, each kept in [area]. A place on the side of [side] comes before the place at the same distance on the other side.
 */
private fun spots(room: Rect, area: Rect, row: Float, side: Int): List<Rect> {
    val step = room.width + 2f
    return listOf(0f, .5f, 1f, 1.5f, 2f, 3f).flatMap { if (it == 0f) listOf(0f) else listOf(it, -it) }.flatMap { dy ->
        listOf(0f, .25f, .5f, .75f, 1f, 1.25f).flatMap { if (it == 0f) listOf(0f) else listOf(it, -it) }.map { dx -> room.translate(dx * step, dy * row) }
    }.map { box ->
        // A place past the edge moves inside the area, so a label at the edge of a drawing stays beside its place.
        val x = if (box.width >= area.width) area.left - box.left else (area.left - box.left).coerceAtLeast(0f) + (area.right - box.right).coerceAtMost(0f)
        val y = (area.top - box.top).coerceAtLeast(0f) + (area.bottom - box.bottom).coerceAtMost(0f)
        box.translate(x, y)
    }.distinct().sortedBy { box ->
        val dy = box.center.y - room.center.y
        hypot(box.left - room.left, dy) + if (side != 0 && dy != 0f && (dy > 0) != (side > 0)) row / 2 else 0f
    }
}

/**
 * The placement of model labels on the commands of one surface (S4). It runs after the one style (SurfaceStyle) on each frame that the host
 * draws, behind a cache on the identity of the commands, so a still screen pays one time. It never changes the commands that it gets: a moved
 * label is a copy, and the description of the drawing keeps each whole label. [on] is a switch of the tests, for the pictures before.
 */
internal object SurfaceLabels {
    @Volatile @JvmField var on = true

    /**
     * The commands of a frame with their labels placed, null when no label moves, and the lines and arrows of those commands for the text check.
     * A value of the cache never holds its key, so a frame of a game goes when it is not drawn.
     */
    class Placed(val commands: JSONArray?, val lines: List<LabelLine>)

    /**
     * The label places of one surface across its frames (review of 2026-12-02, item 5). A label with the words, the box, and the size of a
     * label of an earlier frame keeps the place of that frame, so a line that moves past a still label in a game or a glide does not make it
     * jump, also while a score or a timer changes its words. A frame with another count of texts, lines, or marks, such as the next part of a
     * screen that streams in, places all labels again.
     */
    class Memory {
        private var scene: String? = null
        // A label of a moving thing gives a new key on each frame: the oldest keys go.
        private val places = object : LinkedHashMap<String, Kept>(16, .75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Kept>) = size > 64
        }
        /** The move of a label, null for a label that stays. */
        private class Kept(val move: LabelMove?)

        /**
         * The moves of [texts]: the kept move of a label of an earlier frame, which drops the [lines] of this frame with the sources of the lines
         * that it dropped, else the [fresh] move.
         */
        internal fun moves(texts: List<LabelText>, lines: List<LabelLine>, marks: Int, fresh: List<LabelMove?>): List<LabelMove?> {
            val now = "${texts.size} ${lines.size} $marks"
            if (now != scene) { places.clear(); scene = now }
            val sources = lines.filter { it.source != null }.associateBy { it.source }
            return texts.mapIndexed { index, t ->
                places.getOrPut(with(t) { "$text $box $room $size $align $movable" }) { Kept(fresh[index]) }.move
                    ?.let { LabelMove(it.room, it.text, it.leader, it.drop.mapNotNull { line -> sources[line.source] }) }
            }
        }
    }

    /**
     * [commands] of [surface] with their labels placed. With a [record] of the text check, the lines and the arrows of the frame go to it in the
     * space of [canvas] now, which is the space of the surface. A frame with no label at the top, such as most frames of a game, pays nothing.
     */
    fun placed(surface: ToolSurface, commands: JSONArray, canvas: Canvas, record: TextCanvas?, memory: Memory? = null): JSONArray {
        if (record == null && (!on || (0 until commands.length()).none { commands.getJSONObject(it).optString("type") == "text" })) return commands
        val placed = placed(surface, commands, memory)
        record?.let { r -> placed.lines.forEach { r.addLine(canvas, it) } }
        return placed.commands ?: commands
    }

    private val cache = WeakHashMap<JSONArray, Pair<ToolSurface, Placed>>()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    fun placed(surface: ToolSurface, commands: JSONArray, memory: Memory? = null): Placed = synchronized(cache) {
        cache[commands]?.takeIf { it.first == surface && on }?.second?.let { return it }
        val items = Items(surface).apply { walk(commands, null, -1) }
        if (!on) return Placed(null, items.lines)
        val labels = items.texts.map { it.label }
        val fresh = placeLabels(labels, items.lines, Rect(0f, 0f, surface.width.toFloat(), surface.height.toFloat()), { text, size -> wide(text, size) },
            items.marks.map { it.second })
        val moves = memory?.moves(labels, items.lines, items.marks.size, fresh) ?: fresh
        val moved = HashMap<Int, Pair<Found, LabelMove>>()
        items.texts.forEachIndexed { index, found -> moves[index]?.let { moved[found.index] = found to it } }
        if (moved.isEmpty()) return Placed(null, items.lines).also { cache[commands] = surface to it }
        val chips = moved.values.mapNotNull { (found, move) -> found.chip?.let { it to (found to move) } }.toMap()
        val dropped = moved.values.flatMap { it.second.drop }
        val runs = dropped.mapNotNull { it.source }.groupBy({ it.first }, { it.second })
        val leaders = ArrayList<LabelLine>()
        val out = JSONArray()
        for (index in 0 until commands.length()) {
            val c = commands.getJSONObject(index)
            runs[index]?.let { gone ->
                if (-1 !in gone) withoutRuns(c, gone.toSet())?.let(out::put)
                continue
            }
            val entry = chips[index] ?: moved[index]
            if (entry == null) { out.put(c); continue }
            val (found, move) = entry
            val copy = shifted(c, move.room.left - found.label.room.left, move.room.top - found.label.room.top)
            if (found.index != index) { out.put(copy); continue }
            move.leader?.let { (a, b) ->
                val stroke = max(1f, found.label.size / LABEL_FONT)
                out.put(JSONObject().put("type", "line").put("x", a.x.toDouble()).put("y", a.y.toDouble()).put("x2", b.x.toDouble()).put("y2", b.y.toDouble())
                    .put("stroke", stroke.toDouble()).put("color", "default").put("flat", true))
                leaders += LabelLine(sampled(listOf(a, b)), stroke / 2, curve = false)
            }
            // A cut label keeps the anchor of its alignment in its new room. A chip is never wider than the drawing, so its text is never cut.
            if (move.text != found.label.text && found.chip == null) copy.put("text", move.text).put("x", (move.room.left + found.align * move.room.width).toDouble())
            out.put(copy)
        }
        Placed(out, items.lines.filter { line -> dropped.none { it === line } } + leaders).also { cache[commands] = surface to it }
    }

    /** A copy of the path [c] with no segment of the [gone] runs, as [Items.flat] counts the runs, or null when no run is left. */
    private fun withoutRuns(c: JSONObject, gone: Set<Int>): JSONObject? {
        val segments = c.getJSONArray("segments")
        val kept = JSONArray()
        var run = -1
        for (index in 0 until segments.length()) {
            val s = segments.getJSONObject(index)
            if (s.getString("type") == "move" || run < 0) run++
            if (run !in gone) kept.put(s)
        }
        return if (kept.length() == 0) null else JSONObject(c.toString()).put("segments", kept)
    }

    /**
     * S4: a label that the text check would call faint, hex on hex too, takes a color that reads, never an edge or a halo. A text with an
     * [edge] that reads keeps its color. Else the color reads on the ground under most of its letters (a shape, or [bare], the ground of
     * the drawing): a gray text takes the ink of the theme of [roleColors] when it reads there, and the color mixes toward white or black.
     * [grounds] gives the colors under the letters of a box, and [most] the color under most of them.
     */
    fun readable(c: JSONObject, paint: Paint, edge: Int?, roleColors: Map<String, Int>, bare: Int?, grounds: (RectF) -> List<Int>, most: (RectF) -> Int?) {
        // A text at half alpha or less, the faint bound of SurfaceStyle, such as a shadow copy or a watermark, is faint on purpose (review of
        // 2026-12-02, item 6).
        if (Color.alpha(paint.color) < 128) return
        val place = surfaceTextPlace(c, paint)
        val size = c.getDouble("size").toFloat()
        val ink = RectF(place.box.left, place.baseline - INK_UP * size, place.box.right, place.baseline + INK_DOWN * size)
        fun reads(ground: Int) = ColorUtils.calculateContrast(ColorUtils.compositeColors(paint.color, ground), ground) >= TEXT_CONTRAST
        if (edge?.let(::reads) == true || grounds(ink).all(::reads)) return
        val ground = (most(ink) ?: bare)?.takeIf { Color.alpha(it) == 255 } ?: return
        // A gray text takes the ink of the theme. A colored text, such as the name of a series, keeps its hue.
        val hsl = FloatArray(3).also { ColorUtils.colorToHSL(paint.color, it) }
        paint.color = readableMix(if (hsl[1] < .2f) readableOn(paint.color, ground, roleColors) else paint.color, ground)
    }

    /** A copy of [c] moved by ([dx], [dy]). */
    private fun shifted(c: JSONObject, dx: Float, dy: Float) = JSONObject(c.toString()).apply {
        put("x", getDouble("x") + dx); put("y", getDouble("y") + dy)
    }

    /** [color], or its ink on the opaque [ground] mixed toward white or black until it reads there at [LEAST_TEXT_CONTRAST] to 1. */
    internal fun readableMix(color: Int, ground: Int): Int {
        val ink = ColorUtils.compositeColors(color, ground)
        if (ColorUtils.calculateContrast(ink, ground) >= LEAST_TEXT_CONTRAST) return color
        val far = listOf(Color.WHITE, Color.BLACK).maxBy { ColorUtils.calculateContrast(it, ground) }
        var low = 0f
        var high = 1f
        repeat(12) { val mid = (low + high) / 2; if (ColorUtils.calculateContrast(ColorUtils.blendARGB(ink, far, mid), ground) >= LEAST_TEXT_CONTRAST) high = mid else low = mid }
        return ColorUtils.blendARGB(ink, far, high)
    }

    /** The width of a text on the wide side: the width table, or the font itself for another script. */
    private fun wide(text: String, size: Float): Float = tableWidth(text, size) ?: synchronized(paint) { paint.typeface = DrawingFont.typeface; paint.textSize = size; paint.measureText(text) }

    /** A text of the drawing: the index of its command at the top, the index of its chip there, if any, its alignment, and its label. */
    private class Found(val index: Int, val chip: Int?, val align: Float, val label: LabelText)

    /** The texts and the lines of the commands of [surface] in their order of draw. */
    private class Items(val surface: ToolSurface) {
        val texts = ArrayList<Found>()
        /** The lines and the arrows, each with its covers: the opaque shapes drawn after it, and the texts of its ready thing. */
        val lines: List<LabelLine> by lazy { raw.map { LabelLine(it.points, it.half, it.curve, it.arrow, solids.subList(it.solids, solids.size) + groupTexts[it.owner].orEmpty(), it.source) } }
        /** The opaque marks, such as dots, disks, and boxes, each with the index of its command at the top; a chip of a text is no mark. */
        val marks = ArrayList<Pair<Int, Cover>>()
        /** A line as the walk finds it: its top group, or -1, the count of the opaque shapes before it, and its [LabelLine.source]. */
        private class Raw(val points: List<Offset>, val half: Float, val curve: Boolean, val arrow: Boolean, val owner: Int, val solids: Int, val source: Pair<Int, Int>?)
        private val raw = ArrayList<Raw>()
        private val solids = ArrayList<Cover>()
        private val groupTexts = HashMap<Int, MutableList<Cover>>()
        private val point = FloatArray(2)

        private fun add(points: List<Offset>, half: Float, curve: Boolean, owner: Int, arrow: Boolean = false, source: Pair<Int, Int>? = null) {
            raw += Raw(sampled(points), half, curve, arrow, owner, solids.size, source)
        }

        /** [at] is the matrix of the groups around [commands], and [owner] the index of the top group, or -1 at the top. */
        fun walk(commands: JSONArray, at: Matrix?, owner: Int) {
            for (index in 0 until commands.length()) {
                val c = commands.getJSONObject(index)
                val type = c.getString("type")
                if (type == "group") {
                    val inner = c.optJSONArray("transform")?.let { m ->
                        val own = Matrix().apply { setValues(floatArrayOf(m.getDouble(0).toFloat(), m.getDouble(2).toFloat(), m.getDouble(4).toFloat(),
                            m.getDouble(1).toFloat(), m.getDouble(3).toFloat(), m.getDouble(5).toFloat(), 0f, 0f, 1f)) }
                        at?.let { Matrix(it).apply { preConcat(own) } } ?: own
                    } ?: at
                    walk(c.getJSONArray("children"), inner, if (owner >= 0) owner else index)
                    continue
                }
                if (faint(c)) continue
                val top = if (owner >= 0) owner else index
                if (type == "text") text(c, at, owner, index, commands) else { line(c, at, owner, top.takeIf { owner < 0 }); solid(c, at, top) }
            }
        }

        private fun map(x: Float, y: Float, at: Matrix?): Offset {
            point[0] = x; point[1] = y
            at?.mapPoints(point)
            return Offset(point[0], point[1])
        }
        private fun scale(at: Matrix?): Float = at?.let { FloatArray(9).also(it::getValues).let { v -> sqrt(abs(v[0] * v[4] - v[1] * v[3])) } } ?: 1f

        private fun text(c: JSONObject, at: Matrix?, owner: Int, index: Int, list: JSONArray) {
            val words = c.getString("text")
            if (words.isBlank()) return
            val size = c.getDouble("size").toFloat()
            val place = synchronized(paint) { surfaceTextPlace(c, paint) }
            val align = when (c.optString("align")) { "center" -> .5f; "end" -> 1f; else -> 0f }
            val top = place.baseline - INK_UP * size
            val bottom = place.baseline + INK_DOWN * size
            val drawn = Rect(place.box.left, top, place.box.right, bottom)
            val wideWidth = max(drawn.width, wide(words, size))
            val anchor = drawn.left + align * drawn.width
            val room = Rect(anchor - align * wideWidth, top, anchor - align * wideWidth + wideWidth, bottom)
            if (at != null || owner >= 0) {
                // A text of a ready thing stays: it is an obstacle in the space of the drawing.
                val corners = listOf(map(drawn.left, top, at), map(drawn.right, top, at), map(drawn.left, bottom, at), map(drawn.right, bottom, at))
                val box = Rect(corners.minOf { it.x }, corners.minOf { it.y }, corners.maxOf { it.x }, corners.maxOf { it.y })
                texts += Found(-1, null, align, LabelText(words, box, box, size * scale(at), align, false))
                groupTexts.getOrPut(owner) { ArrayList() } += Cover(box)
                return
            }
            // A chip is the small box of a kit mark right before its text (a part name): they move as one. The kit marks the box flat, not the text.
            val chip = list.optJSONObject(index - 1)?.takeIf { holder ->
                holder.getString("type") in setOf("rect", "roundRect") && !holder.has("stroke") && holder.optBoolean("flat") &&
                    holder.getDouble("x") <= drawn.left + 1 && holder.getDouble("y") <= top + 1 && holder.getDouble("x") + holder.getDouble("width") >= drawn.right - 1 &&
                    holder.getDouble("y") + holder.getDouble("height") >= bottom - 1 && holder.getDouble("height") <= 3 * size && holder.getDouble("width") <= drawn.width + 4 * size
            }
            if (chip != null) marks.removeAll { it.first == index - 1 }
            val chipBox = chip?.let { Rect(it.getDouble("x").toFloat(), it.getDouble("y").toFloat(), (it.getDouble("x") + it.getDouble("width")).toFloat(), (it.getDouble("y") + it.getDouble("height")).toFloat()) }
            // A text in a box of a scheme, or on another shape narrower than the drawing that holds it, belongs to that shape: it stays.
            val held = chip == null && (0 until index).any { other -> holds(list.getJSONObject(other), drawn) }
            texts += Found(index, chipBox?.let { index - 1 }, align, LabelText(words, drawn, chipBox ?: room, size, align, !held))
        }

        private fun holds(shape: JSONObject, box: Rect): Boolean {
            if (shape.has("stroke") || shape.getString("type") !in setOf("rect", "roundRect") || faint(shape)) return false
            val x = shape.getDouble("x").toFloat(); val y = shape.getDouble("y").toFloat(); val w = shape.getDouble("width").toFloat(); val h = shape.getDouble("height").toFloat()
            return w < .8f * surface.width && x <= box.left && y <= box.top && x + w >= box.right && y + h >= box.bottom
        }

        /** [top] is the index of a command at the top, null in a group: a line of the top may go with its label. */
        private fun line(c: JSONObject, at: Matrix?, owner: Int, top: Int?) {
            fun f(key: String) = c.getDouble(key).toFloat()
            val width = (if (c.has("stroke")) f("stroke") else 0f) * scale(at)
            val shape: Pair<List<Offset>, Boolean> = when (c.getString("type")) {
                "line" -> listOf(Offset(f("x"), f("y")), Offset(f("x2"), f("y2"))) to false
                "polyline" -> c.getJSONArray("points").let { p -> List(p.length()) { Offset(p.getJSONArray(it).getDouble(0).toFloat(), p.getJSONArray(it).getDouble(1).toFloat()) } } to false
                "arc" -> {
                    val rx = f("width") / 2; val ry = f("height") / 2; val sweep = f("sweep")
                    val count = max(2, ceil(abs(sweep) / 6f).toInt())
                    List(count + 1) { val angle = Math.toRadians((f("start") + sweep * it / count).toDouble())
                        Offset(f("x") + rx + rx * kotlin.math.cos(angle).toFloat(), f("y") + ry + ry * kotlin.math.sin(angle).toFloat()) } to true
                }
                "path" -> {
                    val segments = c.getJSONArray("segments")
                    val quads = (0 until segments.length()).map(segments::getJSONObject).filter { it.getString("type") == "quad" }
                    if (arrow(c)) {
                        // The solid arrow of kinds.js: seven rounded corners, from one side of the tail to the other, its tip the fourth.
                        val q = quads.map { Offset(it.getDouble("cx").toFloat(), it.getDouble("cy").toFloat()) }
                        val tail = Offset((q[0].x + q[6].x) / 2, (q[0].y + q[6].y) / 2)
                        add(listOf(tail, q[3]).map { map(it.x, it.y, at) }, hypot(q[0].x - q[6].x, q[0].y - q[6].y) * scale(at) / 2, curve = false, owner, arrow = true)
                        return
                    }
                    if (!c.has("stroke")) return
                    // Each move starts a line of its own: one path of a model often holds several leaders.
                    val curve = (0 until segments.length()).any { segments.getJSONObject(it).getString("type") in setOf("quad", "cubic") }
                    flat(segments).forEachIndexed { run, it -> if (it.size >= 2) add(it.map { p -> map(p.x, p.y, at) }, width / 2, curve, owner, source = top?.let { i -> i to run }) }
                    return
                }
                else -> return
            }
            if (shape.first.size < 2) return
            add(shape.first.map { map(it.x, it.y, at) }, width / 2, shape.second, owner, source = top?.let { it to -1 })
        }

        /** The solid arrow of kinds.js: a filled path of seven rounded corners. */
        private fun arrow(c: JSONObject): Boolean = c.getString("type") == "path" && !c.has("stroke") &&
            c.getJSONArray("segments").let { s -> (0 until s.length()).count { s.getJSONObject(it).getString("type") == "quad" } == 7 }

        /**
         * An opaque box, disk, polygon, or run of a free form: a mark of the command [top] that a moved label keeps off. A box or a disk also
         * hides the lines drawn before it under a text that it holds whole.
         */
        private fun solid(c: JSONObject, at: Matrix?, top: Int) {
            if (c.has("stroke") || alpha(c) < .9f || arrow(c)) return
            fun f(key: String) = c.getDouble(key).toFloat()
            fun bounds(points: List<Offset>) = Rect(points.minOf { it.x }, points.minOf { it.y }, points.maxOf { it.x }, points.maxOf { it.y })
            val type = c.getString("type")
            val shapes = when (type) {
                "rect", "roundRect" -> listOf(Rect(f("x"), f("y"), f("x") + f("width"), f("y") + f("height")))
                "circle" -> listOf(Rect(f("x") - f("radius"), f("y") - f("radius"), f("x") + f("radius"), f("y") + f("radius")))
                "polygon" -> c.getJSONArray("points").let { p -> listOf(bounds(List(p.length()) { Offset(p.getJSONArray(it).getDouble(0).toFloat(), p.getJSONArray(it).getDouble(1).toFloat()) })) }
                // Each run of a free form is a mark of its own, such as the dots of one path.
                "path" -> flat(c.getJSONArray("segments")).filter { it.size >= 2 }.map(::bounds)
                else -> return
            }
            for (box in shapes) {
                val corners = listOf(map(box.left, box.top, at), map(box.right, box.top, at), map(box.left, box.bottom, at), map(box.right, box.bottom, at))
                val cover = Cover(bounds(corners), type == "circle")
                marks += top to cover
                // shortcut: a polygon or a filled path hides no line here, and a turned box covers its whole bounds; add them when a stored screen needs it.
                if (type != "polygon" && type != "path") solids += cover
            }
        }

        /** The points of each run of the segments of a path from a move, each curve at 6 points, as kit/src/neat.js flatOf reads them. */
        private fun flat(segments: JSONArray): List<List<Offset>> {
            val runs = ArrayList<MutableList<Offset>>()
            for (index in 0 until segments.length()) {
                val s = segments.getJSONObject(index)
                fun p(key: String) = s.getDouble(key).toFloat()
                if (s.getString("type") == "move" || runs.isEmpty()) runs += ArrayList<Offset>()
                val run = runs.last()
                val from = run.lastOrNull()
                when (s.getString("type")) {
                    "move", "line" -> run.add(Offset(p("x"), p("y")))
                    "close" -> run.firstOrNull()?.let(run::add)
                    "quad" -> if (from != null) for (i in 1..6) { val t = i / 6f; val u = 1 - t
                        run.add(Offset(u * u * from.x + 2 * u * t * p("cx") + t * t * p("x"), u * u * from.y + 2 * u * t * p("cy") + t * t * p("y"))) }
                    "cubic" -> if (from != null) for (i in 1..6) { val t = i / 6f; val u = 1 - t
                        run.add(Offset(u * u * u * from.x + 3 * u * u * t * p("cx1") + 3 * u * t * t * p("cx2") + t * t * t * p("x"),
                            u * u * u * from.y + 3 * u * u * t * p("cy1") + 3 * u * t * t * p("cy2") + t * t * t * p("y"))) }
                }
            }
            return runs
        }

        /** A shape or a text under 15 % opacity counts for nothing, as in kit/src/neat.js NEAT.faint. */
        private fun faint(c: JSONObject): Boolean = alpha(c) < .15f

        /** The opacity of the color of [c]; a gradient counts as opaque. */
        private fun alpha(c: JSONObject): Float {
            val color = GraphicsContract.gradientOf(c)?.let { return 1f } ?: c.optString("color")
            return when {
                color.startsWith("#") && color.length == 9 -> color.substring(1, 3).toInt(16) / 255f
                "@" in color -> color.substringAfter("@").toIntOrNull()?.div(100f) ?: 1f
                else -> 1f
            }
        }
    }
}
