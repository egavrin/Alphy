package com.alpha.assistant.ui

import android.app.Activity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.core.graphics.ColorUtils
import com.alpha.assistant.tools.DesignedCutKey
import com.alpha.assistant.tools.INK_DOWN
import com.alpha.assistant.tools.INK_UP
import com.alpha.assistant.tools.LEADER_REACH
import com.alpha.assistant.tools.TEXT_CONTRAST
import com.alpha.assistant.tools.TEXT_MARGIN
import com.alpha.assistant.tools.TextPartKey
import com.alpha.assistant.tools.TextRecord
import com.alpha.assistant.tools.breaksInWord
import com.alpha.assistant.tools.inkLines
import com.alpha.assistant.tools.inkOverlap
import com.alpha.assistant.tools.leads
import com.alpha.assistant.tools.overLine
import org.json.JSONArray
import org.json.JSONObject

/**
 * One fault of the text check (docs/superpowers/specs/2026-12-01-text-check-design.md): its kind, its text, the part that placed the text,
 * and for a fault "on a text" the other text. A part is a host part (chart, plot, legend, table, compare, card, button, and so on) or
 * [TextCheck.DRAWING], a text command of a drawing that a model placed.
 */
internal data class TextFault(val kind: String, val text: String, val part: String, val other: String? = null) {
    val host get() = part != TextCheck.DRAWING
    fun json(): JSONObject = JSONObject().put("kind", kind).put("text", text).put("part", part).apply { other?.let { put("other", it) } }
    override fun toString() = "$kind, $part: «$text»" + (other?.let { " on «$it»" } ?: "")
}

/** The faults of one screen and the names of the designed cuts that the check passed over (R10). */
internal class TextCheckResult(val faults: List<TextFault>, val exempt: Set<String>) {
    val host get() = faults.filter { it.host }
    fun json(): JSONArray = JSONArray(faults.map { it.json() })
}

/**
 * The one check of the texts of the content of a screen as the app draws them: Compose texts from the semantics tree, and the texts of a
 * canvas from the record of the host (TextRecord, on while the check runs). It reads a settled frame, and it reads the content of the stage,
 * not the shell around it. The bars are those of NEAT in kit/src/neat.js: the margin in dp and the least contrast.
 */
internal object TextCheck {
    const val ON_A_TEXT = "on a text"
    const val CUT = "cut"
    const val BROKEN = "broken"
    const val FAINT = "faint"
    /** A line or an arrow of a drawing crosses the text (S4). A line that ends at the text is its leader, and a ready thing holds its own pairs. */
    const val ON_A_LINE = "on a line"
    const val ON_AN_ARROW = "on an arrow"
    /** A picture shows under the letters of a text of a drawing, with no plate (the owner's galaxy of 2026-12-02). */
    const val ON_A_PICTURE = "on a picture"
    const val DRAWING = "drawing"
    /** A Compose text with no part of a node around it, such as the source line of the stage. */
    const val HOST = "host"
    /** The content of the voice mode. */
    const val STAGE = "dialogue_stage"
    /** The items of the shell inside the stage: the line that the voice speaks and the character. */
    private val SHELL = setOf("live_voice_speech", "live_voice_character")

    /**
     * A text of the content: its words, its part, its ink lines in the window, its faults of its own, and the input field that holds it. The
     * label and the value of a field are one control of the platform, which draws its floating label scaled, so they are no pair.
     */
    private class Seen(val text: String, val part: String, val ink: List<Rect>, val own: List<String>, val field: Int? = null)

    /** The faults of the texts under the node with the tag [root] of [activity]. Main thread. */
    fun read(robot: ShellRobot, activity: Activity, root: String = STAGE): TextCheckResult {
        val nodes = robot.nodes(activity)
        val top = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == root } ?: return TextCheckResult(emptyList(), emptySet())
        val margin = TEXT_MARGIN * activity.resources.displayMetrics.density
        val seen = ArrayList<Seen>()
        val exempt = HashSet<String>()
        fun visit(node: SemanticsNode, part: String, cut: String?, field: Int?) {
            if (node.config.getOrNull(SemanticsProperties.TestTag) in SHELL) return
            val own = node.config.getOrNull(TextPartKey) ?: part
            val designed = node.config.getOrNull(DesignedCutKey) ?: cut
            val input = if (SemanticsProperties.EditableText in node.config) node.id else field
            composeText(node, own, designed, exempt, input)?.let(seen::add)
            node.children.forEach { visit(it, own, designed, input) }
        }
        visit(top, HOST, null, null)
        val area = top.boundsInWindow
        val lined = ArrayList<TextFault>()
        for (canvas in TextRecord.canvases()) {
            val coordinates = canvas.coordinates ?: continue
            val box = coordinates.boundsInWindow()
            if (!box.overlaps(area)) continue
            val at = coordinates.positionInWindow()
            val size = coordinates.size
            val whole = Rect(-margin, -margin, size.width + margin, size.height + margin)
            for (drawn in canvas.texts) {
                val ends = drawn.text.trimEnd().endsWith("…")
                if (ends && drawn.designed != null) exempt += drawn.designed
                val faults = buildList {
                    if (drawn.ink.any { !whole.contains(it.topLeft) || !whole.contains(it.bottomRight) } || (ends && drawn.designed == null)) add(CUT)
                    // A text with an edge reads on any ground: its edge has the color that differs most from its own.
                    val reads = { under: Int -> ColorUtils.calculateContrast(ColorUtils.compositeColors(drawn.color, under), under) >= TEXT_CONTRAST }
                    val edged = drawn.edge?.let(reads) == true
                    if (!edged && !drawn.under.all(reads)) add(FAINT)
                    if (drawn.picture) add(ON_A_PICTURE)
                }
                // The ink of a text of a drawing is one line: its em is its height over the ink of a line. A cover hides the line, or holds the text
                // with it in one ready thing; the slack of a pixel takes the rounding of the two boxes.
                if (canvas.lines.isNotEmpty()) drawn.ink.firstOrNull()?.let { ink ->
                    val em = ink.height / (INK_UP + INK_DOWN)
                    for (line in canvas.lines) {
                        if (!line.shows(ink, 1f) || leads(ink, line.points, line.half, LEADER_REACH * em) || !overLine(ink, line.points, line.half, margin)) continue
                        lined += TextFault(if (line.arrow) ON_AN_ARROW else ON_A_LINE, drawn.text, canvas.part)
                    }
                }
                seen += Seen(drawn.text, canvas.part, drawn.ink.map { it.translate(at) }, faults)
            }
        }
        val faults = LinkedHashSet<TextFault>()
        for (one in seen) for (kind in one.own) faults += TextFault(kind, one.text, one.part)
        faults += lined
        for ((index, b) in seen.withIndex()) for (a in seen.subList(0, index)) {
            if ((a.field != null && a.field == b.field) || a.ink.none { one -> b.ink.any { inkOverlap(one, it, margin) } }) continue
            // A text of a drawing stands inside its canvas: the host cannot move it, so a pair with one is a fault of the drawing.
            val part = if (a.part == DRAWING || b.part == DRAWING) DRAWING else if (a.part == b.part) a.part else "${a.part}/${b.part}"
            faults += TextFault(ON_A_TEXT, b.text, part, a.text)
        }
        return TextCheckResult(faults.toList(), exempt)
    }

    /** The text of a Compose node with its ink lines inside the part of the window that shows it, or null for no text or a text out of view. */
    private fun composeText(node: SemanticsNode, part: String, designed: String?, exempt: MutableSet<String>, field: Int?): Seen? {
        val read = node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action ?: return null
        val layouts = mutableListOf<TextLayoutResult>()
        if (!read(layouts)) return null
        val layout = layouts.firstOrNull() ?: return null
        val shown = node.boundsInWindow
        if (shown.width <= 0f || shown.height <= 0f) return null
        val text = layout.layoutInput.text.text
        // The layout of the semantics has the paragraph width of the parent, so a centered or end line stands right of where the screen draws it.
        val extra = layout.multiParagraph.width - layout.size.width
        val shift = if (extra <= 0f) 0f else when (layout.layoutInput.style.textAlign) {
            TextAlign.Center -> -extra / 2f; TextAlign.End, TextAlign.Right -> -extra; else -> 0f
        }
        val ink = inkLines(layout, node.positionInWindow + Offset(shift, 0f)).mapNotNull { line -> line.intersect(shown).takeIf { it.width > 0f && it.height > 0f } }
        if (ink.isEmpty()) return null
        val faults = ArrayList<String>()
        // For the same reason hasVisualOverflow says nothing: a line wider than the box of the text, or a last line under it, is clipped.
        val last = layout.lineCount - 1
        val clipped = layout.layoutInput.overflow == TextOverflow.Clip && last >= 0 &&
            ((0..last).any { layout.getLineRight(it) - layout.getLineLeft(it) > layout.size.width + 1 } || layout.getLineBottom(last) > layout.size.height + 1)
        if ((0 until layout.lineCount).any(layout::isLineEllipsized) || clipped || text.trimEnd().endsWith("…")) {
            if (designed != null) exempt += designed else faults += CUT
        }
        if ((0 until layout.lineCount - 1).any { breaksInWord(text, layout.getLineEnd(it)) }) faults += BROKEN
        return Seen(text, part, ink, faults, field)
    }
}
