package com.alpha.assistant.ui.world

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R

/**
 * The landscape of an area (knowledge map plan, job 1, R13): a drawn vector scene behind the trail, its road colors, the colors of the fog line,
 * the sign of a stop with no store picture, and the words of its fog. The table goes by area id only; an area with no scene gets the meadow.
 * The scenes follow `scenery` and `spaceScene` of the drawn target (one-loop.html).
 */
internal class Scenery(val road: Color, val done: Color, val fog: Color, val sign: String, @StringRes val fogTitle: Int, @StringRes val fogPlace: Int,
    val draw: DrawScope.(Float) -> Unit)

internal fun sceneryOf(area: String): Scenery = SCENES[area] ?: MEADOW

/** The scene of [area] over the whole size of [modifier]: the sky at the top, the ground at the bottom. */
@Composable internal fun Landscape(area: String, modifier: Modifier = Modifier) {
    val scenery = sceneryOf(area)
    Canvas(modifier) { scenery.draw(this, size.width / WIDTH) }
}

/** The width of the drawn target in its own units: [Scenery.draw] gets the factor from it to the screen. */
private const val WIDTH = 374f

/** Sky, sun, clouds and mountains at the top, hills with trees below, a meadow at the bottom. */
private val MEADOW = Scenery(Color(0xFFF3E2B8), Color(0xFFFFB84D), Color(0xFF4A5273), "✨", R.string.map_fog_clouds, R.string.map_fog_up) { k ->
    val w = size.width
    val h = size.height
    drawRect(Brush.verticalGradient(0f to Color(0xFFAEDBFF), (420f * k / h).coerceIn(0f, 1f) to Color(0xFFD8F0FF),
        (520f * k / h).coerceIn(0f, 1f) to Color(0xFFBFE5A8), 1f to Color(0xFF9FD488)))
    drawCircle(Color(0xFFFFD76A), 30f * k, Offset(318f * k, 64f * k))
    for ((x, y, s) in listOf(Triple(60f, 60f, 1f), Triple(220f, 110f, .8f), Triple(120f, 200f, .7f), Triple(300f, 230f, .6f))) {
        for ((dx, dy, rx) in listOf(Triple(0f, 0f, 34f), Triple(26f, 6f, 26f), Triple(-24f, 8f, 22f))) {
            val c = Offset((x + dx * s) * k, (y + dy * s) * k)
            drawOval(Color.White.copy(alpha = .9f), c - Offset(rx * s * k, 15f * s * k), Size(2 * rx * s * k, 30f * s * k))
        }
    }
    for ((x, mw, mh) in listOf(Triple(70f, 170f, 190f), Triple(230f, 200f, 240f), Triple(340f, 140f, 160f))) {
        val y = 470f * k
        drawPath(Path().apply { moveTo((x - mw / 2) * k, y); lineTo(x * k, y - mh * k); lineTo((x + mw / 2) * k, y); close() }, Color(0xFF9DB3C8))
        drawPath(Path().apply {
            moveTo((x - mw * .13f) * k, y - mh * .74f * k); lineTo(x * k, y - mh * k); lineTo((x + mw * .13f) * k, y - mh * .74f * k)
            lineTo((x + mw * .05f) * k, y - mh * .8f * k); lineTo(x * k, y - mh * .7f * k); lineTo((x - mw * .06f) * k, y - mh * .8f * k); close()
        }, Color.White)
    }
    val greens = listOf(Color(0xFFBFE5A8), Color(0xFFA9DB93), Color(0xFFB6E19C), Color(0xFF9FD488))
    var y = 400f * k
    var i = 0
    while (y < h) {
        val a = (if (i % 2 == 1) 40f else -40f) * k
        drawPath(Path().apply {
            moveTo(0f, y + 40f * k); cubicTo(w * .3f, y + a, w * .7f, y + 80f * k - a, w, y + 30f * k); lineTo(w, h); lineTo(0f, h); close()
        }, greens[i % 4])
        for (x in if (i % 2 == 1) listOf(150f, 330f) else listOf(24f, 236f)) {
            val ty = y + 95f * k
            drawRect(Color(0xFF8A6A4A), Offset((x - 2) * k, ty), Size(4f * k, 12f * k))
            drawCircle(Color(0xFF6FBF73), 11f * k, Offset(x * k, ty - 6f * k))
            drawCircle(Color(0xFF7FCB80), 7f * k, Offset((x + 7) * k, ty))
        }
        y += 230f * k
        i++
    }
}

/** A dark sky with stars, a ringed planet, a moon, and a comet; the Earth is the ground at the bottom. */
private val SPACE = Scenery(Color(0xFF4A5890), Color(0xFFFFC857), Color(0xFFC9D2F0), "🚀", R.string.map_fog_stars, R.string.map_fog_deep_space) { k ->
    val w = size.width
    val h = size.height
    drawRect(Brush.verticalGradient(0f to Color(0xFF0B1030), .55f to Color(0xFF1D2647), 1f to Color(0xFF3B2E6B)))
    // The places of the stars come from a fixed rule, so the picture is the same each time.
    val count = (h / (9f * k)).toInt()
    for (n in 0 until count) {
        val x = (n * 97 % WIDTH.toInt()) * k
        val y = (n * 211f * k) % h
        drawCircle(if (n % 5 == 0) Color(0xFFFFE9A8) else Color.White, (if (n % 7 == 0) 2f else 1f) * k, Offset(x, y), alpha = .35f + (n % 4) * .2f)
    }
    rotate(-18f, Offset(300f * k, 150f * k)) { drawOval(Color(0xFFE9C98A), Offset(254f * k, 139f * k), Size(92f * k, 22f * k), style = Stroke(5f * k)) }
    drawCircle(Color(0xFFE7A86B), 26f * k, Offset(300f * k, 150f * k))
    drawCircle(Color(0xFFE8EAF2), 22f * k, Offset(58f * k, h * .45f))
    drawCircle(Color(0xFF141B33), 20f * k, Offset(68f * k, h * .45f - 6f * k))
    drawLine(Color(0xFF9FD0FF).copy(alpha = .6f), Offset(20f * k, 250f * k), Offset(92f * k, 222f * k), 3f * k)
    drawCircle(Color(0xFFDDF0FF), 5f * k, Offset(94f * k, 221f * k))
    val earth = Offset(w / 2, h + 250f * k)
    drawCircle(Color(0xFF2E7BD6), 380f * k, earth)
    drawPath(Path().apply {
        moveTo(40f * k, h - 70f * k); relativeQuadraticTo(50f * k, -40f * k, 110f * k, -22f * k); relativeQuadraticTo(30f * k, 30f * k, -20f * k, 60f * k); close()
        moveTo(230f * k, h - 96f * k); relativeQuadraticTo(60f * k, -10f * k, 90f * k, 30f * k); relativeQuadraticTo(-40f * k, 50f * k, -90f * k, 20f * k); close()
    }, Color(0xFF5DBB7A))
    drawCircle(Color(0xFF8FD0FF).copy(alpha = .35f), 388f * k, earth, style = Stroke(8f * k))
}

private val SCENES = mapOf("space" to SPACE)

/** The height of the ground under the first stop and of the sky above the last one. */
internal val GROUND: Dp = 70.dp
internal val SKY: Dp = 150.dp
