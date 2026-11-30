package com.alpha.assistant.tools

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaStyle
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10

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

/** The languages with a decimal comma, the words of 10^6, 10^9, and 10^12, and the digits of a power (kit/src/form-data.js dataNumber). */
private val COMMA = setOf("de", "es", "it", "pt", "tr", "ru", "fr", "pl", "uk")
private val WORDS = mapOf("ru" to listOf("млн", "млрд", "трлн"), "en" to listOf("million", "billion", "trillion"))
private const val SUPER = "⁰¹²³⁴⁵⁶⁷⁸⁹"

/** The value of JavaScript Number(x.toPrecision(digits)): the exact double rounded half up. */
private fun precision(x: Double, digits: Int) = BigDecimal(x).round(MathContext(digits, RoundingMode.HALF_UP)).toDouble()
/** The double of the literal 1e[power], as JavaScript Number(`1e${power}`) reads it. */
private fun tenTo(power: Int) = "1e$power".toDouble()

/**
 * A number of a data part as a person reads it (brief-plot A2), never in the exponent form with "E": the same function as dataNumber of
 * kit/src/form-data.js, and both read the case table kit/test/fixtures/data-numbers.json. A whole number under 10^6 is its digits, with a thin
 * space between groups of three from 5 digits. Each other number has at most 4 significant digits, 10^6 to 10^15 has the words of ru and en
 * (each other language gets its whole digits), and a number from 10^15 or under 10^-4 is 1,9·10²⁷. The decimal mark follows [lang].
 */
internal fun dataNumber(x: Double, lang: String?): String {
    if (x == 0.0) return "0"
    if (!x.isFinite()) return x.toString()
    val point = if (lang in COMMA) "," else "."
    val sign = if (x < 0) "-" else ""
    val a = abs(x)
    fun plain(value: Double): String {
        val text = BigDecimal(value.toString()).stripTrailingZeros().toPlainString().replace(".", point)
        val whole = text.takeWhile(Char::isDigit)
        return if (whole.length >= 5) whole.reversed().chunked(3).joinToString(" ").reversed() + text.drop(whole.length) else text
    }
    val words = WORDS[lang]
    if (a >= 1e6 && a < 1e15 && words == null) return sign + plain(Math.round(a).toDouble())
    if (a >= 1e6 && a < 1e15 && words != null) {
        var step = floor(log10(a) / 3).toInt() - 2
        var shown = precision(a / tenTo((step + 2) * 3), 3)
        if (shown >= 1000) { step++; shown = precision(shown / 1000, 3) }
        if (step < 3) return sign + plain(shown) + " " + words[step]
    }
    if (a >= 1e6 || a < 1e-4) {
        var power = floor(log10(a)).toInt()
        var shown = precision(a / tenTo(power), 2)
        if (shown >= 10) { power++; shown = precision(shown / 10, 2) }
        return sign + plain(shown) + "·10" + power.toString().map { if (it == '-') '⁻' else SUPER[it - '0'] }.joinToString("")
    }
    return sign + plain(if (a % 1.0 == 0.0) a else precision(a, 4))
}

/**
 * 3 to 5 round ticks that hold [low] to [high], the first and the last at the ends of the axis: 1, 2, or 5 times a power of ten, or on a log
 * axis the powers of ten (one decade gets 1, 2, and 5 times its power too).
 */
internal fun roundTicks(low: Double, high: Double, log: Boolean): List<Double> {
    if (log) {
        val first = floor(log10(low)).toInt()
        val decades = (ceil(log10(high)).toInt() - first).coerceAtLeast(1)
        if (decades == 1) return listOf(1.0, 2.0, 5.0, 10.0).map { it * tenTo(first) }
        val every = ceil(decades / 4.0).toInt()
        return (0..(decades + every - 1) / every).map { tenTo(first + it * every) }
    }
    val margin = if (high > low) 0.0 else maxOf(1.0, abs(low) * 0.1)
    val (from, to) = low - margin to high + margin
    val base = floor(log10(to - from)).toInt() - 1
    for (power in base..base + 2) for (times in listOf(1.0, 2.0, 5.0)) {
        val step = times * tenTo(power)
        val first = floor(from / step + 1e-9).toLong()
        val last = ceil(to / step - 1e-9).toLong()
        if (last - first <= 4) return (first..last).map { it * step }
    }
    return listOf(from, to)
}

/**
 * 3 to 5 round ticks inside [low] to [high] (1, 2, or 5 times a power of ten, or the powers of ten of a log axis, each second or third one
 * when there are more), or null when no step gives 3 to 5 of them: then the axis takes the ends of [roundTicks].
 */
internal fun insideTicks(low: Double, high: Double, log: Boolean): List<Double>? {
    if (!(high > low)) return null
    if (log) {
        val powers = (ceil(log10(low) - 1e-9).toInt()..floor(log10(high) + 1e-9).toInt()).toList()
        return (1..3).map { every -> powers.filter { (it - powers.first()) % every == 0 } }.firstOrNull { it.size in 3..5 }?.map(::tenTo)
    }
    val base = floor(log10(high - low)).toInt() - 1
    for (power in base..base + 2) for (times in listOf(1.0, 2.0, 5.0)) {
        val step = times * tenTo(power)
        val ticks = (ceil(low / step - 1e-9).toLong()..floor(high / step + 1e-9).toLong()).map { it * step }
        if (ticks.size in 3..5) return ticks
        if (ticks.size < 3) return null
    }
    return null
}

/** The quiet line of a log scale under the title of a chart or a plot, in the language of its data form, else of the app (brief-plot A3). */
@Composable internal fun LogScaleLine(lang: String?) =
    CompositionLocalProvider(LocalMiniAppControlsLanguage provides (lang ?: LocalMiniAppControlsLanguage.current)) {
        Text(miniAppString(R.string.tool_chart_log), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }

/** One axis of a plot: its ends, its ticks, and the share of the axis length at a value. */
private class PlotAxis(val low: Double, val high: Double, val ticks: List<Double>, val log: Boolean) {
    fun share(value: Double) = if (log) (log10(value) - log10(low)) / (log10(high) - log10(low)) else (value - low) / (high - low)
    fun holds(value: Double) = value.isFinite() && (!log || value > 0) && share(value) in -1e-9..1.0 + 1e-9
}
private class PlotSeries(val kind: String, val text: String, val points: List<Pair<Double, Double>>)
private class PlotNote(val x: Double, val y: Double, val text: String)

/**
 * The axis of [values]: a log axis when [log] and each value is above 0. The axis holds the values with 4 percent of room at each end and its
 * round ticks inside, so it ends near the first and the last point. When no step gives 3 to 5 ticks inside, it ends at round ticks.
 */
private fun axisOf(values: List<Double>, log: Boolean): PlotAxis {
    val logged = log && values.all { it > 0 }
    val (low, high) = if (logged) log10(values.min()) to log10(values.max()) else values.min() to values.max()
    val room = (high - low) * 0.04
    val ends = if (logged) Math.pow(10.0, low - room) to Math.pow(10.0, high + room) else low - room to high + room
    insideTicks(ends.first, ends.second, logged)?.let { return PlotAxis(ends.first, ends.second, it, logged) }
    val ticks = roundTicks(values.min(), values.max(), logged)
    return PlotAxis(ticks.first(), ticks.last(), ticks, logged)
}

/**
 * The plot of a data form (brief-plot B, kit/templates/plot.js): 1 to 3 series on two number axes, each a line, dots, or a sampled curve,
 * with round ticks, quiet grid lines, the axis titles, a legend for 2 or 3 series, and notes that never stand on each other. The y axis is a
 * log axis when the form states it, or when no series is a curve and each value is above 0 with a largest to smallest ratio of 1000 or more.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable internal fun NativePlot(node: JSONObject, modifier: Modifier, heading: String?) {
    val lang = node.optString("lang").ifEmpty { null }
    val series = remember(node.toString()) {
        val all = node.getJSONArray("series")
        List(all.length()) { index ->
            val one = all.getJSONObject(index); val points = one.getJSONArray("points")
            PlotSeries(one.getString("kind"), one.getString("text"), List(points.length()) { points.getJSONArray(it).let { pair -> pair.getDouble(0) to pair.getDouble(1) } })
        }
    }
    val notes = remember(node.toString()) {
        val all = node.optJSONArray("notes")
        List(all?.length() ?: 0) { all!!.getJSONObject(it).let { note -> PlotNote(note.getDouble("x"), note.getDouble("y"), note.getString("text")) } }
    }
    val xs = series.flatMap { one -> one.points.map { it.first } }
    val ys = series.flatMap { one -> one.points.map { it.second } }
    val yLog = node.optString("yScale") == "log" || series.none { it.kind == "curve" } && ys.all { it > 0 } && ys.max() / ys.min() >= 1000
    val xAxis = remember(node.toString()) { axisOf(xs, node.optString("xScale") == "log") }
    val yAxis = remember(node.toString()) { axisOf(ys, yLog) }
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primary, scheme.tertiary, scheme.secondary)
    val title = node.optString("text")
    val (xTitle, yTitle) = node.optString("xTitle") to node.optString("yTitle")
    fun point(pair: Pair<Double, Double>) = "${dataNumber(pair.first, lang)}; ${dataNumber(pair.second, lang)}"
    val description = buildString {
        append(title); append(". "); append(xTitle); append(", "); append(yTitle); append(". ")
        series.forEach { one -> append("${one.text}: ${one.points.size}, ${point(one.points.first())} – ${point(one.points.last())}. ") }
    }
    val measurer = rememberTextMeasurer()
    val tickStyle = MaterialTheme.typography.labelSmall.copy(color = scheme.onSurfaceVariant, fontFeatureSettings = "tnum")
    val noteStyle = MaterialTheme.typography.labelMedium.copy(color = scheme.onSurface)
    val grid = scheme.outlineVariant
    // A note text stands on the color under the plot, so a line under it does not cross its letters.
    val under = LocalToolBackground.current.takeOrElse { scheme.surfaceVariant }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (showsToolHeading(title, heading)) Text(title, style = MaterialTheme.typography.titleMedium)
        if (xAxis.log || yAxis.log) LogScaleLine(lang)
        DataPanel {
          Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            if (yTitle.isNotBlank()) Text(yTitle, style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant)
            Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT).semantics { contentDescription = description }) {
                val gap = 6.dp.toPx()
                val yLabels = yAxis.ticks.map { measurer.measure(dataNumber(it, lang), tickStyle) }
                val xLabels = xAxis.ticks.map { measurer.measure(dataNumber(it, lang), tickStyle) }
                val left = yLabels.maxOf { it.size.width } + gap
                val area = Rect(left, yLabels.first().size.height / 2f, size.width - maxOf(gap, xLabels.last().size.width / 2f),
                    size.height - xLabels.maxOf { it.size.height } - gap)
                fun at(x: Double, y: Double) = Offset((area.left + xAxis.share(x) * area.width).toFloat(), (area.bottom - yAxis.share(y) * area.height).toFloat())
                /** The points of a series inside both axes. */
                fun inside(points: List<Pair<Double, Double>>) = points.filter { xAxis.holds(it.first) && yAxis.holds(it.second) }
                // Quiet grid lines at the ticks, and the two axes.
                drawLine(grid, Offset(area.left, area.bottom), Offset(area.right, area.bottom), strokeWidth = 1.5f.dp.toPx())
                drawLine(grid, Offset(area.left, area.top), Offset(area.left, area.bottom), strokeWidth = 1.5f.dp.toPx())
                yAxis.ticks.forEachIndexed { index, tick ->
                    val y = at(xAxis.low, tick).y
                    drawLine(grid, Offset(area.left, y), Offset(area.right, y), strokeWidth = 1.dp.toPx(), alpha = .5f)
                    val label = yLabels[index]
                    drawText(label, topLeft = Offset(left - gap - label.size.width, (y - label.size.height / 2f).coerceIn(0f, size.height - label.size.height)))
                }
                var labelEnd = Float.NEGATIVE_INFINITY
                xAxis.ticks.forEachIndexed { index, tick ->
                    val x = at(tick, yAxis.low).x
                    drawLine(grid, Offset(x, area.top), Offset(x, area.bottom), strokeWidth = 1.dp.toPx(), alpha = .5f)
                    val label = xLabels[index]
                    val start = (x - label.size.width / 2f).coerceIn(0f, size.width - label.size.width)
                    // A tick label that would stand on the one before it is left out.
                    if (start >= labelEnd + gap) { drawText(label, topLeft = Offset(start, area.bottom + gap)); labelEnd = start + label.size.width }
                }
                clipRect(area.left - 6.dp.toPx(), area.top - 6.dp.toPx(), area.right + 6.dp.toPx(), area.bottom + 6.dp.toPx()) {
                    series.forEachIndexed { index, one ->
                        val color = colors[index % colors.size]
                        val shown = inside(one.points)
                        if (one.kind == "dots") shown.forEach { drawCircle(color, 4.dp.toPx(), at(it.first, it.second)) }
                        else drawPath(Path().apply { shown.forEachIndexed { i, p -> at(p.first, p.second).let { o -> if (i == 0) moveTo(o.x, o.y) else lineTo(o.x, o.y) } } },
                            color, style = Stroke(3.dp.toPx(), join = StrokeJoin.Round, cap = StrokeCap.Round))
                    }
                }
                // A note is a dot and its text beside it inside the plot area, at the place that covers the fewest points of the lines. A note
                // whose text finds no place free of the other notes is left out. The points of a line are its points and steps of 4 dp between them.
                val step = 4.dp.toPx()
                val traced = series.filter { it.kind != "dots" }.flatMap { one ->
                    inside(one.points).map { at(it.first, it.second) }.zipWithNext { a, b ->
                        val count = maxOf(1, ((b - a).getDistance() / step).toInt())
                        (0 until count).map { a + (b - a) * (it.toFloat() / count) }
                    }.flatten()
                } + series.filter { it.kind == "dots" }.flatMap { one -> inside(one.points).map { at(it.first, it.second) } }
                val placed = mutableListOf<Rect>()
                notes.filter { xAxis.holds(it.x) && yAxis.holds(it.y) }.forEach { note ->
                    val dot = at(note.x, note.y)
                    val laid = measurer.measure(note.text, noteStyle)
                    val spot = noteSpot(dot, Size(laid.size.width.toFloat(), laid.size.height.toFloat()), area, gap, placed, traced) ?: return@forEach
                    placed += spot
                    noteLeader(dot, spot)?.let { end ->
                        val reach = (end - dot).getDistance()
                        val from = 6.dp.toPx()
                        if (reach > from) drawLine(scheme.onSurfaceVariant, dot + (end - dot) * (from / reach), end, strokeWidth = 1.dp.toPx())
                    }
                    // The dark dot marks a place on a line. A point of a dots series keeps its dot in the color of the series.
                    val onDot = series.any { one -> one.kind == "dots" && one.points.any { it.first == note.x && it.second == note.y } }
                    if (!onDot) { drawCircle(under, 6.dp.toPx(), dot); drawCircle(scheme.onSurface, 4.dp.toPx(), dot) }
                    drawRect(under, spot.topLeft, spot.size, alpha = .85f)
                    drawText(laid, topLeft = spot.topLeft)
                }
            }
            if (xTitle.isNotBlank()) Text(xTitle, Modifier.fillMaxWidth(), style = MaterialTheme.typography.labelSmall, color = scheme.onSurfaceVariant, textAlign = TextAlign.End)
            if (series.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(AlphaStyle.space2), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                series.forEachIndexed { index, one ->
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Box(Modifier.size(10.dp).background(colors[index % colors.size], AlphaStyle.pill))
                        Text(one.text, style = MaterialTheme.typography.labelMedium, color = scheme.onSurface)
                    }
                }
            }
          }
        }
    }
}
