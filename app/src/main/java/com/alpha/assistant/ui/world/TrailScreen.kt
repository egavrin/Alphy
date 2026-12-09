package com.alpha.assistant.ui.world

import androidx.annotation.StringRes
import android.graphics.BitmapFactory
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alpha.assistant.R
import com.alpha.assistant.store.ContentStoreClient
import com.alpha.assistant.store.Subject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** The colors of the drawn target (one-loop.html). */
internal object MapColors {
    val paper = Color(0xFFFBF6EC)
    val ink = Color(0xFF1F2430)
    val soft = Color(0xFF5E6472)
    val rule = Color(0xFFE6DFD0)
    val stage = Color(0xFF141B33)
    val stageInk = Color(0xFFEEF1FA)
    val sun = Color(0xFFFFC857)
    val leaf = Color(0xFF6FCF97)
    val coral = Color(0xFFFF7A66)
    val shut = Color(0xFFC9CCD6)
    val shutInk = Color(0xFF8B90A0)
    val starChip = Color(0xFFFFF0C7)
    val starInk = Color(0xFF6B5200)
}

/**
 * The trail of one land (knowledge map plan, job 1, R9): the landscape, the roads with their done part, the stops with their picture or the sign of
 * the area, name plate, star, lock, «Ты здесь!» and «новое», the fog line, and the header. It opens on «Ты здесь!». [start] starts the lesson of a
 * stop; [voiceMessage] is the end status of a voice mode that did not start (the present voice-key message).
 */
@Composable internal fun TrailScreen(state: MapState, client: ContentStoreClient?, back: () -> Unit, start: (Subject) -> Unit, voiceMessage: String?) {
    val land = state.land
    val trail = state.trail()
    var chosen by remember(state.topic) { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(MapColors.paper).testTag("trail")) {
        Column(Modifier.fillMaxSize()) {
            TrailHeader(land?.name.orEmpty(), trail, back)
            when {
                land == null || trail == null -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.failed) Text(stringResource(R.string.map_no_store), color = MapColors.ink, fontWeight = FontWeight.Bold)
                    else { CircularProgressIndicator(); Text(stringResource(R.string.map_wait), color = MapColors.soft) }
                }
                else -> TrailMap(trail, land.area, state, client) { chosen = it }
            }
        }
        val stop = trail?.stops?.find { it.subject.id == chosen }
        if (stop != null) StopSheet(stop, trail.stops.map { it.subject } + land!!.subjects, state.stars, voiceMessage, close = { chosen = null }) { start(stop.subject) }
    }
}

@Composable private fun TrailHeader(name: String, trail: Trail?, back: () -> Unit) {
    val got = trail?.stops?.count { it.state == StopState.Got } ?: 0
    Surface(color = Color.White, shape = RoundedCornerShape(bottomStart = 18.dp, bottomEnd = 18.dp), shadowElevation = 4.dp) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val backLabel = stringResource(R.string.map_back)
            Box(Modifier.size(48.dp).clip(CircleShape).background(MapColors.paper).clickable(role = Role.Button, onClickLabel = backLabel, onClick = back)
                .semantics { contentDescription = backLabel }, contentAlignment = Alignment.Center) {
                Text("‹", fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, color = MapColors.ink)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Modifier.semantics { heading() }, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, color = MapColors.ink,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator({ if (trail == null || trail.stops.isEmpty()) 0f else got.toFloat() / trail.stops.size },
                    Modifier.fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), color = MapColors.leaf, trackColor = Color(0xFFE9E2D2),
                    drawStopIndicator = {}, gapSize = 0.dp)
            }
            Text(stringResource(R.string.map_stars, got), Modifier.background(MapColors.starChip, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
                color = MapColors.starInk, fontWeight = FontWeight.ExtraBold)
        }
    }
}

/** The height of one row of the trail at this font: the largest stop with «Ты здесь!» above it, and a name plate of [plateLines] lines below the stop under it. */
@Composable private fun rowStep(): Dp = with(LocalDensity.current) {
    val lines = plateLines()
    maxOf(118.dp, HERE + hereRise() + 5.dp + (PLATE.sp * 1.25f * lines).toDp() + 16.dp)
}

/** How far «Ты здесь!» stands above the top of its stop. */
@Composable private fun hereRise(): Dp = with(LocalDensity.current) { (HERE_LABEL.sp * 1.3f).toDp() } + 12.dp

/** Two lines of a name plate, three at a large font. */
@Composable private fun plateLines(): Int = if (LocalDensity.current.fontScale > 1.3f) 3 else 2

@Composable private fun TrailMap(trail: Trail, area: String, state: MapState, client: ContentStoreClient?, choose: (String) -> Unit) {
    val scenery = sceneryOf(area)
    val step = rowStep()
    val density = LocalDensity.current
    val scroll = rememberScrollState()
    val top = trail.stops.maxOfOrNull { it.row } ?: 0f
    val fogRoom = if (trail.fog > 0) 110.dp else 0.dp
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val view = maxHeight
        val full = maxWidth
        val width = minOf(full, 420.dp)
        val height = maxOf(view, SKY + fogRoom + step * top + STOP + GROUND + 60.dp)
        fun x(column: Int): Dp = when (column) { -1 -> SIDE_X; 1 -> width - SIDE_X; else -> width / 2 }
        fun y(row: Float): Dp = height - GROUND - 60.dp - step * row
        // The screen opens on «Ты здесь!» (R9).
        LaunchedEffect(trail.land, trail.here, height) {
            val here = trail.stops.find { it.subject.id == trail.here } ?: trail.stops.firstOrNull() ?: return@LaunchedEffect
            scroll.scrollTo(with(density) { (y(here.row) - view / 2).roundToPx() }.coerceAtLeast(0))
        }
        Box(Modifier.fillMaxSize().verticalScroll(scroll)) {
            Box(Modifier.width(full).height(height)) {
                Landscape(area, Modifier.fillMaxSize())
                if (trail.fog > 0) Column(Modifier.fillMaxWidth().padding(top = 96.dp, start = 16.dp, end = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(scenery.fogTitle), color = scenery.fog, fontSize = 17.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Text(pluralStringResource(R.plurals.map_fog_count, trail.fog, trail.fog, stringResource(scenery.fogPlace)), color = scenery.fog,
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                }
                Box(Modifier.width(width).height(height).align(Alignment.TopCenter)) {
                    Roads(trail, scenery, ::x, ::y)
                    trail.stops.forEach { stop ->
                        Stop(stop, stop.subject.id == trail.here, stop.subject.id in state.fresh, stop.subject.id in state.changed, scenery, client,
                            Modifier.offset(x(stop.column) - PLATE_WIDTH / 2, y(stop.row) - (if (stop.subject.id == trail.here) HERE else if (stop.column == 0) STOP else SIDE_STOP) / 2)) {
                            choose(stop.subject.id)
                        }
                    }
                }
            }
        }
    }
}

/** The roads: each stop is joined to the stop its road comes from; a side road leaves its stop upward, then turns out. The done part has its own color. */
@Composable private fun Roads(trail: Trail, scenery: Scenery, x: (Int) -> Dp, y: (Float) -> Dp) {
    val byId = trail.stops.associateBy { it.subject.id }
    Canvas(Modifier.fillMaxSize()) {
        for (done in listOf(false, true)) for (stop in trail.stops) {
            val from = byId[stop.from ?: continue] ?: continue
            if (done && !(stop.state == StopState.Got || stop.subject.id == trail.here)) continue
            val a = Offset(x(from.column).toPx(), y(from.row).toPx())
            val b = Offset(x(stop.column).toPx(), y(stop.row).toPx())
            val side = a.x != b.x
            val path = Path().apply { moveTo(a.x, a.y); if (side) cubicTo(a.x, b.y, a.x, b.y, b.x, b.y) else lineTo(b.x, b.y) }
            val width = (if (done) (if (side) 7.dp else 10.dp) else (if (side) 14.dp else 22.dp)).toPx()
            drawPath(path, if (done) scenery.done else scenery.road, style = Stroke(width, cap = StrokeCap.Round))
        }
    }
}

@Composable private fun Stop(stop: TrailStop, here: Boolean, fresh: Boolean, moved: Boolean, scenery: Scenery, client: ContentStoreClient?,
    modifier: Modifier, press: () -> Unit) {
    val size = if (here) HERE else if (stop.column == 0) STOP else SIDE_STOP
    // R12: a stop whose state the last star changed moves one time.
    val pop = remember(stop.subject.id) { Animatable(1f) }
    LaunchedEffect(moved, stop.state, here) { if (moved) { pop.snapTo(.6f); pop.animateTo(1f, spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessLow)) } }
    val ring = when (stop.state) { StopState.Got -> MapColors.leaf; StopState.Open -> MapColors.sun; StopState.Shut -> MapColors.shut }
    Box(modifier.width(PLATE_WIDTH).testTag("stop:${stop.subject.id}")) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = press), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(size).scale(pop.value)) {
                StopCircle(stop.subject.picture, client, scenery.sign, size, ring, if (stop.column == 0 || here) 6.dp else 5.dp,
                    if (stop.state == StopState.Shut) Color(0xFFEEF0F4) else Color.White, if (stop.state == StopState.Shut) .45f else 1f)
                if (stop.state != StopState.Open) Badge(stop.state, Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp))
            }
            Text(stop.subject.name, Modifier.testTag("plate:${stop.subject.id}").background(
                if (stop.state == StopState.Shut) Color(0xFFEDEBE6) else Color.White, RoundedCornerShape(10.dp)).padding(horizontal = 8.dp, vertical = 3.dp),
                color = if (stop.state == StopState.Shut) MapColors.shutInk else MapColors.ink, fontSize = (if (stop.column == 0) PLATE else PLATE - 1).sp,
                lineHeight = ((if (stop.column == 0) PLATE else PLATE - 1) * 1.2f).sp, fontWeight = if (stop.state == StopState.Shut) FontWeight.Bold else FontWeight.ExtraBold,
                textAlign = TextAlign.Center, maxLines = plateLines(), overflow = TextOverflow.Ellipsis)
        }
        if (here) Tag(R.string.map_here, HERE_LABEL, Modifier.align(Alignment.TopCenter).offset(y = -hereRise()).testTag("here-label"))
        if (fresh) Tag(R.string.map_new, 10.5f, Modifier.align(Alignment.TopStart))
    }
}

/** A coral tag of the trail and the card: «Ты здесь!», «Ты здесь», «новое». */
@Composable private fun Tag(@StringRes text: Int, size: Float, modifier: Modifier = Modifier) = Text(stringResource(text),
    modifier.background(MapColors.coral, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 2.dp), color = Color.White,
    fontWeight = FontWeight.ExtraBold, fontSize = size.sp, maxLines = 1)

/** The circle of a stop: the store picture of [hash], else the [sign] of the area. */
@Composable private fun StopCircle(hash: String?, client: ContentStoreClient?, sign: String, size: Dp, ring: Color, ringWidth: Dp, fill: Color = Color.White,
    dim: Float = 1f) {
    val picture by produceState<ImageBitmap?>(null, hash, client) {
        hash ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { client?.file(hash)?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }.getOrNull() }
    }
    Box(Modifier.size(size).clip(CircleShape).background(fill).border(ringWidth, ring, CircleShape), contentAlignment = Alignment.Center) {
        picture?.let { Image(it, null, Modifier.fillMaxSize().padding(ringWidth).clip(CircleShape), contentScale = ContentScale.Crop, alpha = dim) }
            ?: Text(sign, fontSize = (size.value * .45f).sp, color = Color.Black.copy(alpha = dim))
    }
}

/** The star of a got stop, or the lock of a shut one. */
@Composable private fun Badge(state: StopState, modifier: Modifier) {
    Box(modifier.size(26.dp).clip(CircleShape).background(if (state == StopState.Got) MapColors.leaf else MapColors.shutInk).border(2.dp, Color.White, CircleShape),
        contentAlignment = Alignment.Center) {
        if (state == StopState.Got) Text("★", color = Color.White, fontSize = 13.sp)
        else Canvas(Modifier.size(13.dp)) {
            val u = size.width / 24f
            drawArc(Color.White, 180f, 180f, false, Offset(7 * u, 3 * u), androidx.compose.ui.geometry.Size(10 * u, 10 * u), style = Stroke(3 * u))
            drawRoundRect(Color.White, Offset(5 * u, 11 * u), androidx.compose.ui.geometry.Size(14 * u, 10 * u), androidx.compose.ui.geometry.CornerRadius(3 * u))
        }
    }
}

private val STOP = 70.dp
private val SIDE_STOP = 56.dp
private val HERE = 84.dp
private val PLATE_WIDTH = 112.dp
private val SIDE_X = 60.dp
private const val PLATE = 12.5f
private const val HERE_LABEL = 13f

/**
 * The trail as an entry of the shell (knowledge map plan, job 1): a lesson start asks for the microphone and starts the voice mode as the voice
 * button does (R11). A mode that ends at once shows its end status in the sheet, such as the message of a missing voice key.
 */
@Composable internal fun LandEntry(model: com.alpha.assistant.ui.ShellViewModel, back: () -> Unit) {
    val voiceStart = com.alpha.assistant.ui.rememberLiveVoiceStart(model)
    var pressed by remember { mutableStateOf(false) }
    val message = model.liveVoice.status.takeIf { pressed && it.isNotBlank() && !model.liveVoice.active }
    TrailScreen(model.world, model.mapClient(), back, start = { pressed = true; model.startLandLesson(it); voiceStart() }, message)
}

/**
 * The card «Продолжить» of the row "now" of «Мой стол» (knowledge map plan, job 1, R14): a small landscape with the stop of «Ты здесь!», the name
 * of the last land with the count of its stars, and the name of that stop. With no last land it says «Начать путешествие». A press opens the trail.
 */
@Composable internal fun ContinueCard(state: MapState, client: ContentStoreClient?) {
    // The files of my map are read again only when the map changed.
    val last = remember(state.version, state.stars) { state.last() }
    val here = last?.second?.let { trail -> trail.stops.find { it.subject.id == trail.here } }
    val title = when {
        last == null -> stringResource(R.string.map_start)
        here == null -> stringResource(R.string.map_all_done)
        else -> here.subject.name
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFFFFF6DC))
        .border(2.dp, MapColors.sun, RoundedCornerShape(16.dp)).clickable(role = Role.Button) { last?.let { state.open(it.first.id) } ?: state.continueJourney() }
        .testTag("map-card"), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.width(92.dp).heightIn(min = 84.dp), contentAlignment = Alignment.Center) {
            Landscape(last?.first?.area.orEmpty(), Modifier.matchParentSize())
            StopCircle(here?.subject?.picture, client, if (last != null && here == null) "★" else sceneryOf(last?.first?.area.orEmpty()).sign, 58.dp,
                MapColors.sun, 5.dp)
        }
        Column(Modifier.weight(1f).padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            last?.let { (land, trail) ->
                Text(stringResource(R.string.map_card_land, land.name, trail.stops.count { it.state == StopState.Got }), color = MapColors.soft,
                    fontWeight = FontWeight.Bold, fontSize = 12.sp)
            }
            Text(title, color = MapColors.ink, fontWeight = FontWeight.ExtraBold, fontSize = 17.sp, lineHeight = 20.sp)
            // The button sits under the title, so a long name keeps the width of the card at 360 dp.
            Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (here != null) Tag(R.string.map_here_chip, 11.5f)
                if (last != null) Text(stringResource(R.string.map_continue), Modifier.background(MapColors.sun, RoundedCornerShape(50))
                    .padding(horizontal = 12.dp, vertical = 6.dp), color = Color(0xFF2A2000), fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
            }
        }
    }
}
