package com.alpha.assistant.tools

import android.graphics.Matrix
import android.graphics.RectF
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.semantics.SemanticsPropertyKey
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import java.util.Collections
import java.util.WeakHashMap

/**
 * The record of the texts that the app draws on a canvas, for the one text check of the tests (docs/superpowers/specs/2026-12-01-text-check-design.md).
 * A test turns it on before a screen composes. Off, a draw pass reads [on] once and keeps nothing.
 */
internal object TextRecord {
    @Volatile @JvmField var on = false
    private val canvases = Collections.synchronizedMap(WeakHashMap<TextCanvas, Unit>())

    fun keep(canvas: TextCanvas) { canvases[canvas] = Unit }
    /** Each canvas that drew while the record was on and still stands in a window. Main thread. */
    fun canvases(): List<TextCanvas> = synchronized(canvases) { canvases.keys.toList() }.filter { it.coordinates?.isAttached == true }
    /** The count of kept canvases, also of those that left the screen: zero while the record was always off. */
    val kept get() = canvases.size
    fun clear() = canvases.clear()
}

/** The bars of the check, the values of NEAT in kit/src/neat.js: the overlap of two ink boxes in dp, and the least contrast as a ratio to 1. */
internal const val TEXT_MARGIN = 1
internal const val TEXT_CONTRAST = 3

/** The ink of a line of text from its baseline in em: Nunito reaches 0.72 em above the baseline and 0.17 em under it (kit/src/neat.js NEAT). */
internal const val INK_UP = 0.72f
internal const val INK_DOWN = 0.17f

/** The ink box of each line of [layout] at [at], from the left to the right end of the line and by the em of its size. */
internal fun inkLines(layout: TextLayoutResult, at: Offset = Offset.Zero): List<Rect> {
    val em = with(layout.layoutInput.density) { layout.layoutInput.style.fontSize.toPx() }
    return (0 until layout.lineCount).filter { layout.getLineEnd(it, visibleEnd = true) > layout.getLineStart(it) }.map { line ->
        val baseline = layout.getLineBaseline(line)
        Rect(at.x + layout.getLineLeft(line), at.y + baseline - INK_UP * em, at.x + layout.getLineRight(line), at.y + baseline + INK_DOWN * em)
    }
}

/** True when a line of [text] that ends at [end] breaks inside a word: a letter or a digit on both sides of the break, not in a web address. */
internal fun breaksInWord(text: String, end: Int): Boolean = end in 1 until text.length && text[end - 1].isLetterOrDigit() && text[end].isLetterOrDigit() &&
    "://" !in text.substring(text.lastIndexOf(' ', end - 1) + 1, text.indexOf(' ', end).takeIf { it >= 0 } ?: text.length)

/** True when two ink boxes overlap by more than [margin] in both directions. */
internal fun inkOverlap(a: Rect, b: Rect, margin: Float): Boolean =
    minOf(a.right, b.right) - maxOf(a.left, b.left) > margin && minOf(a.bottom, b.bottom) - maxOf(a.top, b.top) > margin

/**
 * One drawn text: its words, its ink boxes in pixels of its canvas, its color, the colors under it, the color of its edge, if any, the name
 * of its designed cut, if any (R10 of the text check), and true when a picture shows under its letters with no plate (SurfaceDrawing).
 */
internal class DrawnText(val text: String, val ink: List<Rect>, val color: Int, val under: Set<Int>, val edge: Int?, val designed: String? = null,
    val picture: Boolean = false)

/** One canvas on the screen: the part that placed its texts (chart, plot, or drawing), its place in the window, and the texts of its last draw pass. */
internal class TextCanvas(val part: String) {
    @Volatile var coordinates: LayoutCoordinates? = null
    @Volatile var texts: List<DrawnText> = emptyList()
        private set
    /** The lines and the arrows of a drawing in its last draw pass, in pixels of the canvas (S4). */
    @Volatile var lines: List<LabelLine> = emptyList()
        private set
    private var pass = ArrayList<DrawnText>()
    private var passLines = ArrayList<LabelLine>()
    private val origin = Matrix()
    private val now = Matrix()
    private val box = RectF()

    /** Starts a draw pass. On a native [canvas], its matrix now is the corner of the composable. */
    fun begin(canvas: android.graphics.Canvas? = null) {
        pass = ArrayList()
        passLines = ArrayList()
        @Suppress("DEPRECATION") canvas?.getMatrix(origin)
        origin.invert(origin)
    }
    fun end() { texts = pass; lines = passLines }

    /** A text that Compose laid out and drew at [at], on the color [under]. [designed] names its cut when the text ends in "…". */
    fun add(layout: TextLayoutResult, at: Offset, under: Color, designed: String? = null) {
        pass += DrawnText(layout.layoutInput.text.text, inkLines(layout, at), layout.layoutInput.style.color.toArgb(), setOf(under.toArgb()), null, designed)
    }

    /**
     * A text of a native [canvas] with its ink [ink] in the space of the canvas now. The matrix of each group is in that space. [picture] is
     * true when a picture shows under its letters.
     */
    @Suppress("DEPRECATION")
    fun add(canvas: android.graphics.Canvas, text: String, ink: RectF, color: Int, under: Set<Int>, edge: Int?, picture: Boolean = false) {
        canvas.getMatrix(now)
        now.postConcat(origin)
        box.set(ink)
        now.mapRect(box)
        pass += DrawnText(text, listOf(Rect(box.left, box.top, box.right, box.bottom)), color, under, edge, picture = picture)
    }

    /** A line of a drawing in the space of [canvas] now: its points are in the units of the drawing (SurfaceLabels). */
    @Suppress("DEPRECATION")
    fun addLine(canvas: android.graphics.Canvas, line: LabelLine) {
        canvas.getMatrix(now)
        now.postConcat(origin)
        val points = FloatArray(line.points.size * 2) { if (it % 2 == 0) line.points[it / 2].x else line.points[it / 2].y }
        now.mapPoints(points)
        val covers = line.covers.map { box.set(it.box.left, it.box.top, it.box.right, it.box.bottom); now.mapRect(box); Cover(Rect(box.left, box.top, box.right, box.bottom), it.round) }
        passLines += LabelLine(List(line.points.size) { Offset(points[2 * it], points[2 * it + 1]) }, now.mapRadius(line.half), line.curve, line.arrow, covers)
    }
}

/** The record of the canvas of [part] while the record is on, else null: so a draw pass with it off reads one null. */
@Composable internal fun rememberTextCanvas(part: String): TextCanvas? = if (TextRecord.on) remember(part) { TextCanvas(part).also(TextRecord::keep) } else null
/** The place of the canvas of [record] in its window. */
internal fun Modifier.textCanvas(record: TextCanvas?): Modifier = if (record == null) this else onGloballyPositioned { record.coordinates = it }

/** The part of the host that placed the texts in a node: chart, plot, legend, table, compare, card, button, and so on. */
internal val TextPartKey = SemanticsPropertyKey<String>("TextPart")
/** The name of a text that is cut by design: the check names it and gives no fault (R10 of the text check). */
internal val DesignedCutKey = SemanticsPropertyKey<String>("DesignedCut")
internal fun Modifier.textPart(name: String): Modifier = if (TextRecord.on) semantics { this[TextPartKey] = name } else this
internal fun Modifier.designedCut(name: String): Modifier = if (TextRecord.on) semantics { this[DesignedCutKey] = name } else this

// The designed cuts (R10 of the text check design): each one has its name here.
/** The title of an app on the dialogue stage has one line (Stage A, AH7). */
internal const val STAGE_TITLE_CUT = "stage title on one line"
/** The title of a goal in a list has three lines. The page of the goal has the whole text. */
internal const val LISTED_TITLE_CUT = "goal title in a list"
/** A chart label that has no room is shortened after a whole word (DataTextPlace): the description of the chart keeps the whole label. */
internal const val CHART_LABEL_CUT = "chart label at a word"
/**
 * A label that the kit cut at its cap after a whole word (kit/src/form-data.js cutLabel): a table head, a row label, a thing, an axis title,
 * or a note of a plot. Its whole words keep its meaning.
 */
internal const val KIT_LABEL_CUT = "label at its kit cap"
/** The mark of [KIT_LABEL_CUT] on a label that ends in "…". */
internal fun Modifier.kitCut(text: String): Modifier = if (text.endsWith("…")) designedCut(KIT_LABEL_CUT) else this
