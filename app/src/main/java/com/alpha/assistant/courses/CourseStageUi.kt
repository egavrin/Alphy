package com.alpha.assistant.courses

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import com.alpha.assistant.R
import com.alpha.assistant.images.GeneratedImage
import com.alpha.assistant.images.GeneratedImageView
import com.alpha.assistant.tools.FilmKit
import com.alpha.assistant.tools.LibraryImages
import com.alpha.assistant.tools.ToolContent
import com.alpha.assistant.tools.ToolUiCatalog
import com.alpha.assistant.tools.WholeWordAutoSize
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.SheetBackHandler
import com.alpha.assistant.ui.alphaColorScheme
import com.alpha.assistant.voice.SlideVoice
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject

/*
 * The player of a course: a lesson that one listens to. The picture fills the window. The bar, the arrows, the one line of words, and the control lie on
 * it, the same in both themes. A portrait window has the words and the control under the picture.
 */

/** The parts of a slide that have their own places: the drawing, the words, and the controls. */
internal class StageParts(ui: JSONObject, state: JSONObject) {
    val canvas: String?
    val canvases: Int
    val words: String
    val controls: List<String>

    init {
        val leaves = buildList {
            fun visit(node: JSONObject) {
                if (!ToolUiCatalog.visible(node, state)) return
                val children = node.optJSONArray("children")
                if (children == null) add(node) else repeat(children.length()) { visit(children.getJSONObject(it)) }
            }
            visit(ui)
        }
        val texts = leaves.filter { it.optString("type") in setOf("text", "metric", "badge") }
        canvases = leaves.count { it.optString("type") == "canvas" }
        canvas = leaves.firstOrNull { it.optString("type") == "canvas" }?.toString()
        words = texts.joinToString(" ") { ToolUiCatalog.display(it, state) }.trim()
        controls = leaves.filter { it !in texts && it.optString("type") !in setOf("canvas", "emoji", "icon", "spacer", "divider") }.map { it.toString() }
    }
}

/** The most characters that the words of the stage show with no cut on a phone. */
private const val STAGE_CHARS = 160
private const val STAGE_ANSWERS = 3
private const val ANSWER_CHARS = 40
private const val STAGE_CONTROLS = 2

/**
 * A slide that the stage can show: a picture with one line of words, or a question with few short answers. Each other slide, such as a long text or a
 * typed answer, is a page that scrolls. The generator of a store course keeps the limits of the stage, so only other slides are measured here.
 */
internal val CoursePage.Slide.onStage: Boolean get() {
    val stored = course.outline.stored
    val parts = StageParts(JSONObject(ui), JSONObject(state))
    val prompt = prompt
    // The stage shows the question and not the other words of its slide.
    if (prompt != null) return prompt.kind == CourseSlideKind.CHOICE && prompt.options.size <= STAGE_ANSWERS &&
        listOfNotNull(prompt.question, prompt.wrongHint, prompt.correctFeedback).all { it.length <= STAGE_CHARS } &&
        (stored || prompt.options.all { it.label.length <= ANSWER_CHARS } && parts.words.none(Char::isLetter))
    if (scene != null) return stored || parts.canvases == 1 && parts.controls.size <= STAGE_CONTROLS && parts.words.length <= STAGE_CHARS
    return parts.controls.isEmpty() && parts.words.length <= STAGE_CHARS
}

/** The slide has a drawing or a picture of the host. */
internal val CoursePage.Slide.pictured: Boolean get() = scene != null || imageDefinition?.generatedImages?.singleOrNull() != null

/** The way back and on from the slide [number]. [speaking] is the voice, which never holds the way on. */
internal class StageNav(
    val course: CourseSnapshot, val number: Int, val ready: Boolean, val busy: Boolean, val speaking: Boolean, val onBack: () -> Unit, val onNext: () -> Unit,
) {
    private val steps = course.outline.steps()
    private val after = steps.getOrNull(number)
    /** The last slide of a lesson. */
    val ends = after == null || after.lessonId != steps[number - 1].lessonId

    @Composable fun label(): String = when {
        after == null -> stringResource(R.string.course_finish)
        ends -> stringResource(R.string.course_next_lesson, course.outline.lessons.indexOfFirst { it.id == after.lessonId } + 1)
        else -> stringResource(R.string.course_next)
    }
}

/**
 * The places of the stage. The [box] is the seen part of the picture, and a drawing of 4:3 with the size [drawing] covers it. With [under], the words and
 * the control have their own places under the picture. Without it they lie on the picture.
 */
private class StageSizes(val under: Boolean, val box: DpSize, val drawing: DpSize, val words: Dp, val control: Dp)

private val LocalStageSizes = compositionLocalOf<StageSizes> { error("No stage.") }
/** The way on as a pill, which a free place of the control shows at the end of a lesson. */
private val LocalStageEnd = compositionLocalOf<(@Composable () -> Unit)?> { null }
/** The opacity of the buttons over the picture. */
private val LocalStageLight = compositionLocalOf<State<Float>> { mutableFloatStateOf(1f) }

/** A picture of the store as a paper print on the cloth of the film look, over the place of the words. The drawings of a lesson have the same cloth and paper (tools/FilmKit). */
@Composable internal fun StagePrint(image: GeneratedImage) {
    val sizes = LocalStageSizes.current
    val context = LocalContext.current
    val linen by produceState<ImageBitmap?>(null) { value = withContext(Dispatchers.IO) { LibraryImages.load(context, FilmKit.LINEN)?.asImageBitmap() } }
    val ratio = image.width.toFloat() / image.height
    val below = if (sizes.under) 0.dp else sizes.words
    val width = minOf(sizes.box.width * PRINT, (sizes.box.height - below - (if (sizes.under) 0.dp else STAGE_BAR)) * PRINT * ratio)
    Box(Modifier.fillMaxSize().background(FILM_GROUND), Alignment.Center) {
        linen?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        Box(Modifier.padding(bottom = below).rotate(-2f).drawBehind { drawRect(PRINT_SHADOW, Offset(9.dp.toPx(), 10.dp.toPx())) }.background(PRINT_PAPER).padding(14.dp)) {
            GeneratedImageView(image, Modifier.width(width - 28.dp), height = (width - 28.dp) / ratio, framed = false)
        }
    }
}
private const val PRINT = 0.9f
private val FILM_GROUND = Color(0xFF073B49)
private val PRINT_PAPER = Color(0xFFEDE1C8)
private val PRINT_SHADOW = Color(0x9E031319)

/** The height of the seen part of a picture. */
@Composable internal fun stageHeight(): Dp = LocalStageSizes.current.box.height
/** The height of a whole drawing. */
@Composable internal fun drawingHeight(): Dp = LocalStageSizes.current.drawing.height

/** A drawing covers the box of the picture, so its left and right edges, or its top and bottom, can lie outside. */
@Composable private fun StageDrawing(content: @Composable () -> Unit) = Box(Modifier.requiredSize(LocalStageSizes.current.drawing), Alignment.Center) { content() }

/** The window of a slide on the stage: the picture to all edges, and [bar] on it. The buttons get quiet while the voice speaks and nobody touches the screen. */
@Composable internal fun StageFrame(modifier: Modifier, speaking: Boolean, slide: String?, bar: @Composable () -> Unit, content: @Composable () -> Unit) {
    var touches by remember { mutableIntStateOf(0) }
    var quiet by remember { mutableStateOf(false) }
    LaunchedEffect(touches, speaking, slide) { quiet = false; if (speaking) { delay(QUIET_AFTER_MS); quiet = true } }
    val light = animateFloatAsState(if (quiet) QUIET else 1f, label = "buttons")
    CompositionLocalProvider(LocalStageLight provides light) {
        Box(modifier.background(AlphaStyle.dark.canvas).pointerInput(Unit) {
            awaitPointerEventScope { while (true) if (awaitPointerEvent(PointerEventPass.Initial).type == PointerEventType.Press) touches++ }
        }) {
            content()
            Box(Modifier.align(Alignment.TopCenter).windowInsetsPadding(WindowInsets.displayCutout).graphicsLayer { alpha = light.value }) { bar() }
        }
    }
}

/** The stage in its window. [content] is the picture with its words and its control, and the arrows of [nav] lie over it. */
@Composable internal fun CourseStage(nav: StageNav, content: @Composable () -> Unit) = BoxWithConstraints(Modifier.fillMaxSize()) {
    val density = LocalDensity.current
    val scale = density.fontScale.coerceIn(1f, 1.6f)
    val cut = with(density) { WindowInsets.displayCutout.getTop(this).toDp() }
    // A portrait window has room under the picture for the words, three answers, and the arrows.
    val room = maxHeight - cut - STAGE_BAR - ARROWS - (96.dp + 196.dp) * scale
    val under = maxWidth < maxHeight && room >= maxWidth * 3 / 4 * SEEN
    // The picture covers the window, but at least SEEN of its width and height stays in view.
    val box = DpSize(minOf(maxWidth, maxHeight * 4 / 3 / SEEN), minOf(if (under) room else maxHeight, maxWidth * 3 / 4 / SEEN))
    val drawing = if (box.width >= box.height * 4 / 3) DpSize(box.width, box.width * 3 / 4) else DpSize(box.height * 4 / 3, box.height)
    // True after the voice of this slide, or when it does not start.
    var told by remember(nav.number) { mutableStateOf(false) }
    LaunchedEffect(nav.number, nav.speaking) { told = false; if (!nav.speaking) { delay(TOLD_AFTER_MS); told = true } }
    val on = nav.ready && !nav.busy
    val label = nav.label()
    val pill: (@Composable () -> Unit)? = if (!nav.ends || !told || !nav.ready) null else ({ StageGo(label, on, nav.onNext) })
    var ended by remember(nav.number) { mutableStateOf(false) }
    CompositionLocalProvider(LocalStageSizes provides StageSizes(under, box, drawing, (if (under) 96.dp else 80.dp) * scale, 196.dp * scale), LocalStageEnd provides pill,
        LocalStagePilled provides { ended = it }) { content() }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout).padding(bottom = if (under) 4.dp else 0.dp)) {
        val light = LocalStageLight.current
        StageArrow(stringResource(R.string.course_slide_previous), on = !nav.busy && nav.number > 1, back = true,
            Modifier.align(if (under) Alignment.BottomStart else Alignment.CenterStart).graphicsLayer { alpha = light.value }, onClick = nav.onBack)
        if (!ended) StageArrow(label, on, back = false, Modifier.align(if (under) Alignment.BottomEnd else Alignment.CenterEnd).graphicsLayer { alpha = light.value },
            accent = told, onClick = nav.onNext)
    }
}

/** Tells the stage that the pill stands in the place of the arrow. */
private val LocalStagePilled = compositionLocalOf<(Boolean) -> Unit> { {} }

/** A small round arrow in a large place to touch. Over the picture it is the same in both themes. */
@Composable private fun StageArrow(label: String, on: Boolean, back: Boolean, modifier: Modifier = Modifier, accent: Boolean = false, over: Boolean = true, onClick: () -> Unit) {
    val colors = AlphaStyle.colors(over || isSystemInDarkTheme())
    val strong = accent && on
    Box(modifier.size(72.dp, if (over) 96.dp else 72.dp).clip(AlphaStyle.card).clickable(enabled = on, role = Role.Button, onClick = onClick).semantics { contentDescription = label }, Alignment.Center) {
        Box(Modifier.size(52.dp).graphicsLayer { alpha = if (on) 1f else 0.35f }.clip(AlphaStyle.pill)
            .background(when { strong -> colors.accent; over -> AlphaStyle.photoPill; else -> colors.stage }), Alignment.Center) {
            AlphaIcon(Glyph.Chevron, if (back) Modifier.rotate(180f) else Modifier, color = when { strong -> colors.onAccent; over -> AlphaStyle.onPhoto; else -> colors.ink })
        }
    }
}

/** The way on at the end of a lesson, with the name of what comes. */
@Composable private fun StageGo(label: String, on: Boolean, onClick: () -> Unit) =
    StagePill(label, AlphaStyle.dark.accent, AlphaStyle.dark.onAccent, enabled = on, end = Glyph.Chevron, onClick = onClick)

/** Each thing to press over the picture except the arrows: an answer, a control of the drawing, and the end of a lesson. */
@Composable private fun StagePill(
    label: String, fill: Color, ink: Color, modifier: Modifier = Modifier, line: Color? = null, enabled: Boolean = true, style: TextStyle = AlphaStyle.heading,
    start: Glyph? = null, end: Glyph? = null, onClick: () -> Unit,
) = Surface(onClick, modifier.heightIn(min = 56.dp).semantics { role = Role.Button }, enabled, shape = AlphaStyle.pill, color = fill, contentColor = ink,
    border = line?.let { BorderStroke(2.dp, it) }) {
    Row(Modifier.padding(horizontal = PILL_SIDE, vertical = 6.dp), Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        start?.let { AlphaIcon(it, Modifier.size(20.dp), color = ink) }
        Text(label, Modifier.weight(1f, fill = false), style = style, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
        end?.let { AlphaIcon(it, Modifier.size(20.dp), color = ink) }
    }
}

/** The way back and on under a page, in the colors of the page. */
@Composable internal fun StageBottom(nav: StageNav) = Row(Modifier.widthIn(max = 720.dp).fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
    val on = nav.ready && !nav.busy
    StageArrow(stringResource(R.string.course_slide_previous), on = !nav.busy && nav.number > 1, back = true, over = false, onClick = nav.onBack)
    if (!nav.ends) StageArrow(nav.label(), on, back = false, accent = true, over = false, onClick = nav.onNext)
    else AlphaButton(nav.onNext, Modifier.heightIn(min = 52.dp), enabled = on) { Text(nav.label(), style = AlphaStyle.heading) }
}

/** The three places of the stage. A null [picture] is a quiet sign of work. With no [control], the end of a lesson can take its place. */
@Composable internal fun StageSlots(words: String, picture: (@Composable () -> Unit)?, live: Boolean = false, control: (@Composable () -> Unit)? = null) {
    val sizes = LocalStageSizes.current
    val end = LocalStageEnd.current
    val pilled = LocalStagePilled.current
    val shown = control ?: end
    val instead = control == null && end != null
    DisposableEffect(instead) { pilled(instead); onDispose { pilled(false) } }
    val page = AlphaStyle.dark.canvas
    val scene: @Composable () -> Unit = {
        Box(Modifier.size(sizes.box).clipToBounds().testTag("course_stage"), Alignment.Center) {
            if (picture == null) StageWait() else picture()
            // Under the bar the picture gets darker, so that the icons read. On a phone its edges run out into the page.
            Box(Modifier.fillMaxSize().background(if (sizes.under) Brush.verticalGradient(0f to page, 0.1f to page.copy(alpha = 0f), 0.85f to page.copy(alpha = 0f), 1f to page)
                else Brush.verticalGradient(0f to page.copy(alpha = 0.7f), 0.16f to page.copy(alpha = 0f))))
        }
    }
    val line: @Composable () -> Unit = {
        Box(Modifier.widthIn(max = 720.dp).fillMaxWidth().height(sizes.words).testTag("course_words"), Alignment.Center) {
            if (words.isNotEmpty()) Text(words, Modifier.semantics { if (live) liveRegion = LiveRegionMode.Polite else heading() }, color = AlphaStyle.onPhoto,
                // The line height goes with the size, so that a smaller text also takes less height.
                style = AlphaStyle.title.copy(lineBreak = LineBreak.Heading, lineHeight = 1.23.em), textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
                maxLines = when { words.length > captionChars(null) -> 4; words.length > CAPTION_CHARS || LocalDensity.current.fontScale > LARGE_TEXT -> 3; else -> 2 },
                autoSize = WholeWordAutoSize(AlphaStyle.body.fontSize, AlphaStyle.title.fontSize))
        }
    }
    if (sizes.under) Column(Modifier.fillMaxWidth().windowInsetsPadding(WindowInsets.displayCutout).padding(top = STAGE_BAR), horizontalAlignment = Alignment.CenterHorizontally) {
        scene()
        Box(Modifier.padding(horizontal = 16.dp)) { line() }
        Box(Modifier.fillMaxWidth().height(sizes.control).padding(horizontal = 16.dp).testTag("course_control"), Alignment.TopCenter) { shown?.invoke() }
    } else Box(Modifier.fillMaxSize(), Alignment.TopCenter) {
        scene()
        Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(0f to page.copy(alpha = 0f), 0.5f to page.copy(alpha = 0.8f), 1f to page.copy(alpha = 0.9f)))
            .windowInsetsPadding(WindowInsets.displayCutout).padding(start = 24.dp, end = 24.dp, top = 56.dp, bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.fillMaxWidth().testTag("course_control"), Alignment.Center) { shown?.invoke() }
            line()
        }
    }
}

@Composable internal fun StageWait() {
    val time = rememberInfiniteTransition(label = "stage")
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        repeat(3) { at ->
            val light by time.animateFloat(0.25f, 0.9f, infiniteRepeatable(tween(700, delayMillis = at * 180), RepeatMode.Reverse), label = "dot")
            Box(Modifier.size(14.dp).graphicsLayer { alpha = light }.clip(AlphaStyle.pill).background(AlphaStyle.dark.accent))
        }
    }
}

/** The drawing and the controls of a running scene, in their places. [press] gets the action of a button. Each other control draws itself through [controls]. */
@Composable internal fun StageScene(ui: String, state: String, enabled: Boolean, press: (String) -> Unit, controls: @Composable (String) -> Unit) {
    val parts = remember(ui, state) { StageParts(JSONObject(ui), JSONObject(state)) }
    val values = remember(state) { JSONObject(state) }
    val nodes = remember(parts) { parts.controls.map(::JSONObject) }
    val (buttons, others) = nodes.partition { it.optString("type") == "button" }
    StageSlots(parts.words, { StageCanvas(parts, state, enabled) }, control = if (nodes.isEmpty()) null else ({
        Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(8.dp), Alignment.CenterHorizontally) {
            // The controls lie on the dark picture in both themes.
            if (others.isNotEmpty()) MaterialTheme(alphaColorScheme(true), shapes = MaterialTheme.shapes, typography = MaterialTheme.typography) {
                CompositionLocalProvider(LocalContentColor provides AlphaStyle.onPhoto) { others.forEach { controls(it.toString()) } }
            }
            if (buttons.isNotEmpty()) FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEach { node ->
                    StagePill(ToolUiCatalog.display(node, values), AlphaStyle.photoPill, AlphaStyle.onPhoto, line = AlphaStyle.onPhoto.copy(alpha = 0.7f),
                        enabled = enabled && ToolUiCatalog.enabled(node, values)) { press(node.getString("action")) }
                }
            }
        }
    }))
}

@Composable internal fun StageCanvas(parts: StageParts, state: String, enabled: Boolean) {
    parts.canvas?.let { ui -> StageDrawing { ToolContent(ui = ui, state = state, enabled = enabled, embedded = true, event = { _, _ -> }) } }
}

/** In place of a picture: the symbols of a question, large, or the sign of a lesson. The words of a question are already in their own place. */
@Composable internal fun StageSign(slide: CoursePage.Slide) {
    val signs = remember(slide.ui, slide.state) { if (slide.prompt == null) "" else StageParts(JSONObject(slide.ui), JSONObject(slide.state)).words.takeIf { it.none(Char::isLetter) }.orEmpty() }
    if (signs.isEmpty()) AlphaIcon(Glyph.Learn, Modifier.size(96.dp), color = AlphaStyle.dark.accent)
    else Text(signs, Modifier.padding(24.dp), color = AlphaStyle.onPhoto, style = AlphaStyle.title.copy(lineHeight = 1.23.em), textAlign = TextAlign.Center, maxLines = 3,
        overflow = TextOverflow.Ellipsis, autoSize = WholeWordAutoSize(AlphaStyle.body.fontSize, with(LocalDensity.current) { (stageHeight() / 3).toSp() }))
}

/** A slide with no scene: its [picture], and a question with its answers. */
@Composable internal fun StageStill(slide: CoursePage.Slide, busy: Boolean, picture: (@Composable () -> Unit)?, onChoice: (String) -> Unit) {
    val parts = remember(slide.ui, slide.state) { StageParts(JSONObject(slide.ui), JSONObject(slide.state)) }
    val prompt = slide.prompt
    val correct = slide.feedback?.correct
    val reply = if (prompt == null || correct == null) null else (if (correct) prompt.correctFeedback else prompt.wrongHint)
        ?: stringResource(if (correct) R.string.course_answer_correct else R.string.course_answer_wrong)
    StageSlots(reply ?: prompt?.question ?: parts.words, picture, live = reply != null, control = if (prompt == null) null else ({
        StageAnswers(prompt.options, (slide.feedback?.answer as? CourseAnswer.Choice)?.optionId, correct, enabled = !busy && correct != true, onChoice)
    }))
}

/** A symbol at the start of an answer, such as an emoji with a space after it. */
private val answerSign = Regex("""^[\p{So}\p{Sk}\p{Cn}\p{Cf}\p{M}]+\s+""")

/** The answers of one question look alike: one text size, and a symbol before each of them or before none. They stand in a row, or under each other. */
@Composable private fun StageAnswers(options: List<CourseExerciseOption>, chosen: String?, correct: Boolean?, enabled: Boolean, onChoice: (String) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth(), Alignment.TopCenter) {
    val sizes = LocalStageSizes.current
    val labels = remember(options) {
        options.map { it.label }.let { all -> if (all.all(answerSign::containsMatchIn)) all else all.map { it.replaceFirst(answerSign, "") } }
    }
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val width = minOf(maxWidth, if (sizes.under) maxWidth else 720.dp)
    // The sign of the right answer has its room from the start, so that no answer moves.
    val sides = PILL_SIDE * 2 + 26.dp
    val gaps = 10.dp * (options.size - 1)
    fun px(size: Dp) = with(density) { size.roundToPx() }.coerceAtLeast(0)
    fun fits(room: Dp, style: TextStyle) = labels.all { label ->
        measurer.measure(label, style, constraints = Constraints(maxWidth = px(room))).lineCount <= 2 &&
            label.split(' ').all { measurer.measure(it, style, maxLines = 1).size.width <= px(room) }
    }
    val base = AlphaStyle.heading
    val row = remember(labels, width, density, sizes.under) {
        !sizes.under && labels.sumOf { measurer.measure(it, base, maxLines = 1).size.width } + px(sides * options.size + gaps) <= px(width)
    }
    val even = (width - gaps) / options.size
    val halves = remember(labels, width, density, sizes.under) { !sizes.under && !row && fits(even - sides, base) }
    val column = minOf(width, if (sizes.under) width else 480.dp)
    val style = remember(labels, column, density, row, halves) {
        if (row || halves) base else generateSequence(base.fontSize.value) { it - 1 }.takeWhile { it >= AlphaStyle.small.fontSize.value }
            .map { base.copy(fontSize = it.sp, lineHeight = 1.35.em) }.let { all -> all.firstOrNull { fits(column - sides, it) } ?: all.last() }
    }
    val answer: @Composable (Int, Modifier) -> Unit = { at, modifier ->
        val option = options[at]
        val picked = option.id == chosen
        val right = picked && correct == true
        val state = stringResource(if (right) R.string.course_answer_correct else R.string.course_answer_wrong)
        val light = AlphaStyle.light
        // A wrong answer is quiet: the voice says why, and the other answers stay open.
        StagePill(labels[at], when { right -> light.success.soft; picked -> AlphaStyle.photoPill; else -> AlphaStyle.onPhoto },
            when { right -> light.success.onSoft; picked -> AlphaStyle.onPhoto; else -> light.ink },
            // A screen reader and the tests read the saved label.
            modifier.semantics { if (labels[at] != option.label) contentDescription = option.label; if (picked) { selected = true; stateDescription = state } },
            line = if (right) light.success.ink else null, enabled = enabled, style = style, start = if (right) Glyph.Check else null) { onChoice(option.id) }
    }
    if (row || halves) Row(Modifier.width(width), Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
        options.indices.forEach { answer(it, if (halves) Modifier.weight(1f) else Modifier) }
    } else Column(Modifier.width(column), Arrangement.spacedBy(8.dp)) {
        options.indices.forEach { answer(it, Modifier.fillMaxWidth().then(if (sizes.under) Modifier.height((sizes.control - 16.dp) / STAGE_ANSWERS) else Modifier)) }
    }
}

/**
 * The bar of the player: the place in the lesson as a thin line at the top edge, and small icons for the rest. It lies on the picture when [over], and
 * otherwise over a page. An icon with nothing to do on [slide] is off and keeps its place.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun StageBar(
    course: CourseSnapshot, step: CourseStep, number: Int, slide: CoursePage.Slide?, voice: SlideVoice?, busy: Boolean, backLabel: Int, over: Boolean,
    onBack: () -> Unit, onLessons: () -> Unit, onChat: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val steps = course.outline.steps()
    val lessons = course.outline.lessons
    val large = LocalDensity.current.fontScale > LARGE_TEXT
    val lesson = stringResource(if (large) R.string.course_lesson_position_short else R.string.course_lesson_position, lessons.indexOfFirst { it.id == step.lessonId } + 1, lessons.size)
    val position = stringResource(R.string.course_slide_position, number, steps.size)
    var sources by rememberSaveable(step.slide.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(top = 6.dp)) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp).semantics(mergeDescendants = true) { contentDescription = position }, Arrangement.spacedBy(4.dp)) {
            steps.forEachIndexed { at, other ->
                // The line fills up to the present slide.
                if (other.lessonId == step.lessonId) Spacer(Modifier.testTag("course_segment").weight(1f).height(4.dp).clip(AlphaStyle.pill).background(when {
                    at < number -> if (over) AlphaStyle.onPhoto else colors.primary
                    else -> if (over) AlphaStyle.onPhoto.copy(alpha = 0.35f) else colors.outlineVariant
                }))
            }
        }
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            StageIcon(Glyph.Back, stringResource(backLabel), !busy, over, onClick = onBack)
            Text(lesson, Modifier.weight(1f).padding(horizontal = 6.dp), style = AlphaStyle.label, color = if (over) AlphaStyle.onPhoto else colors.onSurfaceVariant, maxLines = 1,
                overflow = TextOverflow.Ellipsis)
            // A course with no voice at all has no control of it.
            if (voice != null && (course.outline.stored || slide?.narration != null)) StageIcon(if (voice.muted) Glyph.VoiceOff else Glyph.Voice,
                stringResource(if (voice.muted) R.string.course_voice_on else R.string.course_voice_off), slide?.narration != null, over, accent = voice.speaking) { voice.mute(!voice.muted) }
            StageIcon(Glyph.Info, stringResource(R.string.course_sources), slide != null && (slide.sources.isNotEmpty() || slide.adaptationNote != null), over) { sources = true }
            StageIcon(Glyph.Layers, stringResource(R.string.course_lessons), slide != null && !busy, over, onClick = onLessons)
            StageIcon(Glyph.Chat, stringResource(R.string.course_tutor_open), slide != null && !busy, over, onClick = onChat)
        }
    }
    if (sources && slide != null) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val scope = rememberCoroutineScope()
        ModalBottomSheet({ sources = false }, sheetState = sheet, properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false)) {
            SheetBackHandler(sheet, scope, close = { sources = false })
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 24.dp), Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.course_sources), Modifier.semantics { heading() }, style = AlphaStyle.heading)
                slide.sources.forEach {
                    Column {
                        Text(it.title, style = AlphaStyle.body)
                        Text(it.url, style = AlphaStyle.small, color = colors.onSurfaceVariant)
                    }
                }
                slide.adaptationNote?.let {
                    Text(stringResource(R.string.course_adaptation), Modifier.semantics { heading() }, style = AlphaStyle.heading)
                    Text(it, style = AlphaStyle.body)
                }
            }
        }
    }
}

@Composable private fun StageIcon(glyph: Glyph, label: String, enabled: Boolean, over: Boolean, accent: Boolean = false, onClick: () -> Unit) {
    val colors = AlphaStyle.colors(over || isSystemInDarkTheme())
    IconButton(onClick, Modifier.size(48.dp).semantics { contentDescription = label }, enabled) {
        Box(Modifier.size(40.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.clip(AlphaStyle.pill).background(if (over) AlphaStyle.photoPill else Color.Transparent), Alignment.Center) {
            AlphaIcon(glyph, Modifier.size(22.dp), color = when { accent -> colors.accent; over -> AlphaStyle.onPhoto; else -> colors.muted })
        }
    }
}

/** The part of the width and of the height of a drawing that always stays in view. */
private const val SEEN = 0.82f
/** The buttons over the picture get quiet after this time with no touch, and only while the voice speaks. */
private const val QUIET_AFTER_MS = 3_000L
private const val QUIET = 0.35f
/** The voice starts within this time. */
private const val TOLD_AFTER_MS = 1_500L
/** The font scale of the phone from which a line of the player gets shorter or takes one more line. */
private const val LARGE_TEXT = 1.3f
/** The height of the bar over the picture. */
internal val STAGE_BAR = 66.dp
/** The height of the arrows under the answers of a phone. */
private val ARROWS = 100.dp
private val PILL_SIDE = 18.dp
