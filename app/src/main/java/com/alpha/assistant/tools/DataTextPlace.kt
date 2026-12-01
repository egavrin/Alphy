package com.alpha.assistant.tools

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size

// The one place of the rules that put the texts of the data parts that the app draws: the notes of a plot and the labels of a chart
// (docs/superpowers/specs/2026-12-01-text-check-design.md, R6). A text never lies on another text and never breaks inside a word.

/**
 * The place of the text of a note beside its dot: at the right or the left of the dot, on its row or one or two rows above or below. The
 * place lies inside the plot [area], crosses no [placed] note, and covers the fewest [traced] points of the series. Null when no place is free.
 */
internal fun noteSpot(dot: Offset, text: Size, area: Rect, gap: Float, placed: List<Rect>, traced: List<Offset>): Rect? =
    listOf(0f, -1f, 1f, -2f, 2f).flatMap { shift ->
        // A row that would leave the area moves to its edge, so the note of a point at the top or the bottom stays beside its dot.
        val top = (dot.y - text.height / 2f + shift * (text.height + 2f)).coerceAtMost(area.bottom - text.height).coerceAtLeast(area.top)
        listOf(dot.x + gap, dot.x - gap - text.width).map { x -> Rect(Offset(x, top), text) }
    }.filter { rect ->
        rect.left >= area.left && rect.right <= area.right && rect.top >= area.top && rect.bottom <= area.bottom && placed.none { it.inflate(2f).overlaps(rect) }
    }.minByOrNull { rect -> traced.count { rect.inflate(2f).contains(it) } }

/**
 * The end of the thin line from a dot to its note: the corner of the text place nearest to the dot. A note that a line or the note of a
 * neighbor pushed one or two rows away reads as the note of that neighbor without this line. Null when the text stands on the row of its dot.
 */
internal fun noteLeader(dot: Offset, spot: Rect): Offset? =
    if (dot.y in spot.top..spot.bottom) null else Offset(dot.x.coerceIn(spot.left, spot.right), if (dot.y < spot.top) spot.top else spot.bottom)

/**
 * The room of each label of a chart under its point, in a chart [total] wide: a cell of one point in one row, or of two points in two staggered
 * rows, with [gap] between two cells. The first and the last label of a staggered row stand at the edge of the chart, so their room ends [gap]
 * before the neighbor of their row, as the neighbor stands in its cell with its width of [widths]. A label in its room meets no other label,
 * and a label that meets no neighbor keeps the room that it had before this rule.
 */
internal fun chartLabelRooms(widths: List<Float>, total: Float, gap: Float, staggered: Boolean): List<ClosedFloatingPointRange<Float>> {
    val count = widths.size
    val each = total / count
    val half = (if (staggered) each else each / 2f) - gap / 2f
    fun center(index: Int) = (index + .5f) * each
    // The left edge of a label of the width of [widths] centered in its cell and kept inside the chart.
    fun left(index: Int): Float = minOf(widths[index], 2 * half).let { width -> (center(index) - width / 2f).coerceIn(0f, maxOf(0f, total - width)) }
    return List(count) { index ->
        when {
            !staggered -> center(index) - half..center(index) + half
            index == 0 -> 0f..(if (count < 3) 2 * half else minOf(2 * half, left(2) - gap))
            index == count - 1 -> when (count) {
                2 -> total - 2 * half
                // With three labels the first one ends before the predicted place of the last one, so the last one starts there.
                3 -> maxOf(total - 2 * half, left(2))
                else -> maxOf(total - 2 * half, left(index - 2) + minOf(widths[index - 2], 2 * half) + gap)
            }..total
            else -> center(index) - half..center(index) + half
        }
    }
}

/** The left edge of a text [width] wide centered at [center] and kept inside this room. */
internal fun ClosedFloatingPointRange<Float>.place(center: Float, width: Float) = (center - width / 2f).coerceIn(start, maxOf(start, endInclusive - width))

/** The label itself when it [fits], else its first whole words with "…" that fit, else null: the label is left out. */
internal fun labelAtWords(label: String, fits: (String) -> Boolean): String? {
    if (fits(label)) return label
    val words = label.split(' ')
    return (words.size - 1 downTo 1).asSequence().map { words.take(it).joinToString(" ") + "…" }.firstOrNull(fits)
}
