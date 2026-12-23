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
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clipToBounds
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
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaCard
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.MapArt
import com.alpha.assistant.ui.RussianHyphenation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The trail of one land (knowledge map plan, job 1, R9): the landscape, the roads with their done part, the stops with their picture or the sign of
 * the area, name plate, star, lock, «Ты здесь!» and «новое», the fog line, and the header. It opens on «Ты здесь!». [start] starts the lesson of a
 * stop; [voiceMessage] is the end status of a voice mode that did not start (the present voice-key message).
 */
@Composable internal fun TrailScreen(state: MapState, client: ContentStoreClient?, back: () -> Unit, start: (Subject) -> Unit, voiceMessage: String?) {
    val colors = MaterialTheme.colorScheme
    val land = state.land
    val trail = state.trail()
    var chosen by remember(state.topic) { mutableStateOf<String?>(null) }
    Box(Modifier.fillMaxSize().background(colors.background).testTag("trail")) {
        Column(Modifier.fillMaxSize()) {
            TrailHeader(land?.name.orEmpty(), trail, back)
            when {
                land == null || trail == null -> Column(Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    if (state.failed) NoStore(enabled = true) { state.topic?.let(state::open) }
                    else { CircularProgressIndicator(); Text(stringResource(R.string.map_wait), color = colors.onSurfaceVariant) }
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
    val colors = MaterialTheme.colorScheme
    Surface(color = colors.surfaceContainer, shape = AlphaStyle.header) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically) {
            val backLabel = stringResource(R.string.map_back)
            Box(Modifier.size(48.dp).clip(CircleShape).background(colors.surfaceVariant).clickable(role = Role.Button, onClickLabel = backLabel, onClick = back)
                .semantics { contentDescription = backLabel }, contentAlignment = Alignment.Center) {
                AlphaIcon(Glyph.Back, color = colors.onSurface)
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(name, Modifier.semantics { heading() }, style = AlphaStyle.heading, color = colors.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                LinearProgressIndicator({ if (trail == null || trail.stops.isEmpty()) 0f else got.toFloat() / trail.stops.size },
                    Modifier.fillMaxWidth().height(10.dp).clip(AlphaStyle.pill), color = colors.primary, trackColor = colors.surfaceVariant,
                    drawStopIndicator = {}, gapSize = 0.dp)
            }
            Text(stringResource(R.string.map_stars, got), Modifier.background(colors.primaryContainer, AlphaStyle.pill).padding(horizontal = 12.dp, vertical = 6.dp),
                color = colors.primary, style = AlphaStyle.label)
        }
    }
}

/** The height of one row of the trail at this font: the largest stop with «Ты здесь!» above it, and a name plate of [plateLines] lines below the stop under it. */
@Composable private fun rowStep(): Dp = with(LocalDensity.current) {
    val lines = plateLines()
    maxOf(118.dp, HERE + hereRise() + 5.dp + (PLATE.sp * 1.25f * lines).toDp() + 16.dp)
}

/** How far «Ты здесь!» stands above the top of its stop. */
@Composable private fun hereRise(): Dp = with(LocalDensity.current) { AlphaStyle.small.lineHeight.toDp() } + 12.dp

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
                    Text(stringResource(scenery.fogTitle), color = scenery.fog, style = AlphaStyle.heading, textAlign = TextAlign.Center)
                    Text(pluralStringResource(R.plurals.map_fog_count, trail.fog, trail.fog, stringResource(scenery.fogPlace)), color = scenery.fog,
                        style = AlphaStyle.small, textAlign = TextAlign.Center)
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
    // The done part has no gap below «Ты здесь!» at a stop with no lesson.
    val passed = generateSequence(trail.here) { byId[it]?.from }.toSet()
    Canvas(Modifier.fillMaxSize()) {
        for (done in listOf(false, true)) for (stop in trail.stops) {
            val from = byId[stop.from ?: continue] ?: continue
            if (done && !(stop.state == StopState.Got || stop.subject.id in passed)) continue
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
    val colors = MaterialTheme.colorScheme
    // A stop with no lesson has no gold ring, and no lock because nothing is to do before it.
    val quiet = stop.state == StopState.Shut || stop.state == StopState.Open && !stop.subject.ready
    val ring = when { stop.state == StopState.Got -> MapArt.completedRing; quiet -> MapArt.lockedRing; else -> MapArt.gold }
    Box(modifier.width(PLATE_WIDTH).testTag("stop:${stop.subject.id}")) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = press), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(Modifier.size(size).scale(pop.value)) {
                StopCircle(stop.subject.picture, client, scenery.sign, size, ring, if (stop.column == 0 || here) 6.dp else 5.dp,
                    if (quiet) MapArt.lockedFill else MapArt.white, if (quiet) .45f else 1f)
                if (stop.state != StopState.Open) Badge(stop.state, Modifier.align(Alignment.TopEnd).offset(8.dp, (-8).dp))
            }
            Text(stop.subject.name, Modifier.testTag("plate:${stop.subject.id}").background(
                if (quiet) colors.surfaceVariant else colors.surfaceContainer, AlphaStyle.block).padding(horizontal = 8.dp, vertical = 3.dp),
                color = if (quiet) colors.onSurfaceVariant else colors.onSurface, fontSize = (if (stop.column == 0) PLATE else PLATE - 1).sp,
                lineHeight = ((if (stop.column == 0) PLATE else PLATE - 1) * 1.2f).sp, fontWeight = if (quiet) FontWeight.Normal else FontWeight.SemiBold,
                textAlign = TextAlign.Center, maxLines = plateLines(), overflow = TextOverflow.Ellipsis)
        }
        if (here) Tag(R.string.map_here, Modifier.align(Alignment.TopCenter).offset(y = -hereRise()).testTag("here-label"))
        if (fresh) Tag(R.string.map_new, Modifier.align(Alignment.TopStart))
    }
}

@Composable private fun Tag(@StringRes text: Int, modifier: Modifier = Modifier) = Text(stringResource(text),
    modifier.background(MaterialTheme.colorScheme.primaryContainer, AlphaStyle.pill).padding(horizontal = 8.dp, vertical = 2.dp),
    color = MaterialTheme.colorScheme.primary, style = AlphaStyle.small, maxLines = 1)

/** The circle of a stop: the store picture of [hash], else the [sign] of the area. */
@Composable private fun StopCircle(hash: String?, client: ContentStoreClient?, sign: String, size: Dp, ring: Color, ringWidth: Dp, fill: Color = MapArt.white,
    dim: Float = 1f) {
    val picture by produceState<ImageBitmap?>(null, hash, client) {
        hash ?: return@produceState
        value = withContext(Dispatchers.IO) { runCatching { client?.file(hash)?.let { BitmapFactory.decodeFile(it.path)?.asImageBitmap() } }.getOrNull() }
    }
    Box(Modifier.size(size).clip(CircleShape).background(fill).border(ringWidth, ring, CircleShape), contentAlignment = Alignment.Center) {
        picture?.let { Image(it, null, Modifier.fillMaxSize().padding(ringWidth).clip(CircleShape), contentScale = ContentScale.Crop, alpha = dim) }
            ?: Text(sign, fontSize = (size.value * .45f).sp, color = MapArt.black.copy(alpha = dim))
    }
}

/** The star of a got stop, or the lock of a shut one. */
@Composable private fun Badge(state: StopState, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val earned = state == StopState.Got
    Box(modifier.size(26.dp).clip(CircleShape).background(if (earned) colors.primary else colors.onSurfaceVariant)
        .border(2.dp, colors.surfaceContainer, CircleShape), contentAlignment = Alignment.Center) {
        if (earned) Text("★", color = colors.onPrimary, style = AlphaStyle.small)
        else AlphaIcon(Glyph.Lock, Modifier.size(14.dp), color = colors.surfaceContainer)
    }
}

private val STOP = 70.dp
private val SIDE_STOP = 56.dp
private val HERE = 84.dp
private val PLATE_WIDTH = 112.dp
private val SIDE_X = 60.dp
private const val PLATE = 12.5f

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

/** «Нет связи с хранилищем» with a retry, on the trail and in Workspace. */
@Composable internal fun NoStore(enabled: Boolean, retry: () -> Unit) = AlphaCard(Modifier.fillMaxWidth()) {
    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.map_no_store), color = MaterialTheme.colorScheme.onSurface, style = AlphaStyle.heading)
        AlphaButton(retry, Modifier.heightIn(min = 48.dp), outlined = true, enabled = enabled) { Text(stringResource(R.string.retry)) }
    }
}

/**
 * The card «Продолжить» of the row "now" of Workspace (knowledge map plan, job 1, R14): a small landscape with the stop of «Ты здесь!», the name
 * of the land with the count of its stars, and the name of that stop. With no last land it says «Начать путешествие». A press opens the trail.
 */
@Composable internal fun ContinueCard(offer: MapState.Offer, state: MapState, client: ContentStoreClient?) {
    val (land, trail) = offer.land to offer.trail
    val next = trail.next
    val title = when {
        !offer.last -> stringResource(R.string.map_start)
        next == null -> stringResource(R.string.map_all_done)
        else -> next.subject.name
    }
    val colors = MaterialTheme.colorScheme
    Box(Modifier.fillMaxWidth().heightIn(min = 84.dp).clip(AlphaStyle.card).background(colors.surfaceContainer)
        .border(1.dp, colors.outlineVariant, AlphaStyle.card).clickable(role = Role.Button) { state.open(land.id) }
        .testTag("map-card"), contentAlignment = Alignment.CenterStart) {
        // The text sets the height of the card, and the picture fills it.
        Box(Modifier.matchParentSize()) {
            Box(Modifier.width(92.dp).fillMaxHeight().clipToBounds(), contentAlignment = Alignment.Center) {
                Landscape(land.area, Modifier.matchParentSize())
                StopCircle(next?.subject?.picture, client, if (next == null) "★" else sceneryOf(land.area).sign, 58.dp, MapArt.gold, 5.dp)
            }
        }
        Column(Modifier.padding(start = 104.dp, top = 10.dp, bottom = 10.dp, end = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            if (offer.last) Text(stringResource(R.string.map_card_land, land.name, trail.stops.count { it.state == StopState.Got }), color = colors.onSurfaceVariant,
                style = AlphaStyle.small)
            Text(title, color = colors.onSurface, style = AlphaStyle.heading.merge(RussianHyphenation))
            // The button sits under the title, and under the tag at a large font, so each word stays on one line.
            if (offer.last) FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp),
                itemVerticalAlignment = Alignment.CenterVertically) {
                if (next != null) Tag(R.string.map_here_chip)
                Text(stringResource(R.string.map_continue), Modifier.background(colors.primary, AlphaStyle.pill)
                    .padding(horizontal = 12.dp, vertical = 6.dp), color = colors.onPrimary, style = AlphaStyle.label)
            }
        }
    }
}
