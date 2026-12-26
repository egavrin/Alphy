package com.alpha.assistant.tools

import com.alpha.assistant.capabilities.actionSummary
import com.alpha.assistant.controls.R as ControlsR
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaField
import com.alpha.assistant.ui.SheetBackHandler
import com.alpha.assistant.ui.alphaFieldColors
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.PHOTO_DOTS_HEIGHT
import com.alpha.assistant.ui.alphaColorScheme
import com.alpha.assistant.semantic.ContentBase
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.res.Configuration
import android.graphics.Bitmap
import android.widget.NumberPicker
import androidx.core.view.allViews
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.res.stringResource
import com.alpha.assistant.R
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.isSpecified
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.em
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.StatusLine
import com.alpha.assistant.ui.StrokeIcon
import com.alpha.assistant.capabilities.OwnedCalendarUiHost
import com.alpha.assistant.capabilities.OwnedCalendarSnapshot
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.roundToInt

private val LocalEmbeddedTool = staticCompositionLocalOf { false }
internal val LocalToolBackground = staticCompositionLocalOf { Color.Unspecified }
/** True where the page is of the host, as in a course: a dark theme of an app then changes nothing. */
internal val LocalToolKeepsPage = staticCompositionLocalOf { false }
private val LocalRouteSystemBack = staticCompositionLocalOf { true }
/** The technical preset aligns digits in columns with tabular figures. */
private val LocalToolTabularDigits = staticCompositionLocalOf { false }
private val LocalLiveUi = staticCompositionLocalOf<NativeLiveUi?> { null }
private val LocalLiveRow = staticCompositionLocalOf<String?> { null }
private val LocalTimerClock = staticCompositionLocalOf<NativeTimerClock?> { null }
private val LocalForegroundTimer = staticCompositionLocalOf<com.alpha.assistant.timer.ForegroundTimerUiHost?> { null }
private val LocalVideoUi = staticCompositionLocalOf<NativeVideoUi?> { null }
/** The modifier that the host adds to a node, such as the mark of a new part on the dialogue stage. Null adds none. */
internal val LocalNodeMark = staticCompositionLocalOf<(@Composable (JSONObject) -> Modifier)?> { null }

private class NativeVideoUi(val host: NativeVideoUiHost, val root: JSONObject, val allowAction: () -> Boolean)

private class NativeTimerClock {
    var visibleTimers by mutableIntStateOf(0)
    var nowMillis by mutableLongStateOf(System.currentTimeMillis())
}

internal class NativeLiveInput private constructor(
    val record: ToolRecord,
    val active: Boolean,
    val channel: LiveArtifactUiHost?,
    private val snapshot: ArtifactSnapshot?,
    private val fallback: (suspend (ToolRecord, String, Any?, () -> Boolean) -> LiveInputResult)?,
) {
    val identity get() = Triple(record.id, record.revision, snapshot?.sessionGeneration)

    suspend fun submit(action: String, value: Any?, finish: Boolean, active: () -> Boolean): LiveInputSubmission {
        if (!active()) return LiveInputSubmission.Rejected(LiveInputRejection.Inactive)
        if (channel != null) {
            val shown = checkNotNull(snapshot)
            return if (finish) channel.finishLiveInput(shown, action, value, active)
                else channel.offerLiveInput(shown, action, value, active)
        }
        check(finish)
        return LiveInputSubmission.Pending(CompletableDeferred(checkNotNull(fallback)(record, action, value, active)))
    }

    companion object {
        fun automatic(channel: LiveArtifactUiHost, snapshot: ArtifactSnapshot, active: Boolean) =
            NativeLiveInput(snapshot.tool, active, channel, snapshot, null)

        fun apply(record: ToolRecord, active: Boolean, submit: suspend (ToolRecord, String, Any?, () -> Boolean) -> LiveInputResult) =
            NativeLiveInput(record, active, null, null, submit)
    }
}

private class NativeLiveAccess {
    private val active = AtomicBoolean()
    var available by mutableStateOf(false)
        private set

    fun set(value: Boolean): Boolean = (active.getAndSet(value) != value).also { available = value }
    fun isActive(): Boolean = active.get()
}

private enum class NativeLiveStatus { Pending, Unsaved }

private class NativeLiveEdits(noticeState: MutableState<Int?>,
    private val report: (unfinished: Boolean, unsaved: Boolean) -> Unit) {
    private val unfinished = mutableStateListOf<NativeLiveDraft>()
    var notice by noticeState
    val waiting get() = unfinished.any { it.status == NativeLiveStatus.Pending }

    fun isOpen(draft: NativeLiveDraft) = draft in unfinished

    fun start(draft: NativeLiveDraft) {
        unfinished.add(draft)
        if (unfinished.size == 1) report(true, false)
    }

    /** An action waits only for a value that is not stored yet. It ends an edit with a stored value, because the finish button can be off the screen. */
    fun allowAction(channel: LiveArtifactUiHost?): Boolean {
        if (unfinished.none { it.uncommitted }) interrupt(channel)
        if (unfinished.isEmpty()) return true
        notice = R.string.tool_live_input_finish_first
        return false
    }

    fun remove(draft: NativeLiveDraft, unsaved: Boolean = false) {
        val removed = unfinished.remove(draft)
        val idle = unfinished.isEmpty()
        if (idle && notice == R.string.tool_live_input_finish_first) notice = null
        if (unsaved || removed && idle) report(!idle, unsaved)
    }

    fun interrupt(channel: LiveArtifactUiHost?) {
        if (unfinished.isEmpty()) return
        val unsaved = unfinished.any { it.uncommitted }
        if (unsaved) notice = R.string.tool_live_input_unsaved
        else if (notice == R.string.tool_live_input_finish_first) notice = null
        unfinished.forEach { it.interrupt() }
        unfinished.clear()
        channel?.cancelLiveInput()
        report(false, unsaved)
    }
}

private class NativeLiveUi(val adapter: NativeLiveInput?, val access: NativeLiveAccess, val edits: NativeLiveEdits,
    private val root: JSONObject, private val state: JSONObject, val stage: Boolean) {
    fun allows(action: String, payload: Any?): Boolean =
        runCatching { ToolUiCatalog.validateLiveInput(root, action, payload, state) }.isSuccess
}

private class NativeLiveDraft(private val edits: NativeLiveEdits, private val scope: CoroutineScope) {
    private class Request(val sequence: Long, val adapter: NativeLiveInput, val action: String, val payload: Any?,
        val finish: Boolean, val active: () -> Boolean)

    var value by mutableStateOf<Any?>(null)
        private set
    var status by mutableStateOf<NativeLiveStatus?>(null)
        private set
    var finishing by mutableStateOf(false)
        private set
    private var acceptedVersion by mutableStateOf<Int?>(null)
    private var sequence = 0L
    private var guard = AtomicBoolean(true)
    private var waiting: Request? = null
    private var worker: Job? = null
    private var fallbackBase: NativeLiveInput? = null
    val open get() = edits.isOpen(this)
    val uncommitted get() = value != null && acceptedVersion == null

    fun shown(original: Any, shownVersion: Int?): Any {
        if (!open && acceptedVersion?.let { shownVersion != null && shownVersion >= it } == true) return original
        return value ?: original
    }

    fun edit(value: Any, action: String, row: String?, ui: NativeLiveUi, finish: Boolean) {
        val adapter = ui.adapter ?: return
        if (!ui.access.isActive() || finishing) return
        val payload = if (row == null) value else JSONObject().put("key", row).put("value", value)
        this.value = value
        acceptedVersion = null
        if (!ui.allows(action, payload)) {
            reject()
            return
        }
        if (status == NativeLiveStatus.Unsaved && !finish) return
        if (!open) edits.start(this)
        edits.notice = null
        if (adapter.channel == null && !finish) {
            if (fallbackBase == null) fallbackBase = adapter
            return
        }
        finishing = finish
        status = NativeLiveStatus.Pending
        val currentGuard = guard
        val access = ui.access
        waiting = Request(++sequence, fallbackBase ?: adapter, action, payload, finish) {
            currentGuard.get() && access.isActive()
        }
        if (worker?.isActive != true) worker = scope.launch {
            while (true) {
                val request = waiting ?: break
                waiting = null
                val submission = try {
                    request.adapter.submit(request.action, request.payload, request.finish, request.active)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (_: Exception) {
                    LiveInputSubmission.Rejected(LiveInputRejection.Failed)
                }
                when (submission) {
                    is LiveInputSubmission.Pending -> scope.launch { complete(request, submission.receipt.await()) }
                    is LiveInputSubmission.Rejected -> complete(request, LiveInputResult.Rejected(submission.reason))
                }
            }
        }
    }

    private fun complete(request: Request, result: LiveInputResult) {
        if (request.sequence != sequence) return
        if (result is LiveInputResult.Accepted && request.active()) {
            acceptedVersion = result.snapshot.tool.stateVersion
            status = null
            finishing = false
            if (request.finish) {
                fallbackBase = null
                edits.remove(this)
            }
        } else reject()
    }

    private fun reject() {
        interrupt()
        edits.remove(this, unsaved = status == NativeLiveStatus.Unsaved)
    }

    fun interrupt() {
        guard.set(false)
        guard = AtomicBoolean(true)
        sequence++
        waiting = null
        fallbackBase = null
        finishing = false
        status = if (uncommitted) NativeLiveStatus.Unsaved else null
        if (status == null) value = null
    }
}

private data class ToolRole(val ink: Color, val background: Color, val foreground: Color)

private fun ColorScheme.toolRole(name: String?) = when (name) {
    "muted" -> ToolRole(onSurfaceVariant, surfaceVariant, onSurfaceVariant)
    "accent" -> ToolRole(primary, primaryContainer, onPrimaryContainer)
    "success", "warning" -> AlphaStyle.colors(background.luminance() < 0.5f).let { if (name == "success") it.success else it.warning }
        .let { ToolRole(it.ink, it.soft, it.onSoft) }
    "error" -> ToolRole(error, errorContainer, onErrorContainer)
    else -> ToolRole(onSurface, surfaceContainer, onSurface)
}

internal fun ColorScheme.toolInk(name: String, background: Color, floor: Float = 4.5f): Color {
    val role = toolRole(name)
    val base = background.luminance()
    fun readable(color: Color): Boolean {
        val luminance = color.luminance()
        return (maxOf(luminance, base) + 0.05f) / (minOf(luminance, base) + 0.05f) >= floor
    }
    return when {
        readable(role.ink) -> role.ink
        readable(role.foreground) -> role.foreground
        readable(onSurface) -> onSurface
        else -> inverseOnSurface
    }
}

/**
 * The colors of the roles of a drawing on a canvas of this background: each tone as its readable ink, and surface as the lowest
 * container of the theme. That is white in a light theme and near black in a dark one, so a shape in surface follows the theme, and a
 * text in surface reads on a shape in an ink (L1 item 6).
 */
internal const val DRAWING_FLOOR = 3f

internal fun ColorScheme.drawingRoles(background: Color): Map<String, Int> =
    // A shape and a large text of a drawing need 3 to 1, not the 4.5 to 1 of body text: the dark accent reads at 4.25 to 1 on the stage.
    ToolUiCatalog.tones.associateWith { toolInk(it, background, DRAWING_FLOOR).toArgb() } + (GraphicsContract.SURFACE_ROLE to surfaceContainerLowest.toArgb()) +
        // A dark card takes the sky and the ground of a template scene toward its own color (SurfaceDrawing backdrop, one style section 6).
        (if (background.luminance() < 0.5f) mapOf(BACKDROP_ROLE to background.toArgb()) else emptyMap())

@Composable private fun toolInk(name: String?): Color = when (name) {
    null, "", "default" -> LocalContentColor.current
    else -> MaterialTheme.colorScheme.toolInk(name, LocalToolBackground.current)
}

/** A progress track on a hero card uses the card color, because the usual tracks and the canvas are close to the hero container. */
@Composable private fun progressTrack(usual: Color) =
    MaterialTheme.colorScheme.let { if (LocalToolBackground.current == it.secondaryContainer) it.surfaceContainerLowest else usual }

@Composable private fun ToolRoleSurface(modifier: Modifier, role: ToolRole, content: @Composable () -> Unit) {
    Surface(modifier, shape = MaterialTheme.shapes.medium, color = role.background, contentColor = role.foreground) {
        CompositionLocalProvider(LocalToolBackground provides role.background, content = content)
    }
}

@Composable private fun TonedContainer(modifier: Modifier, tone: String, content: @Composable (Modifier) -> Unit) {
    if (tone.isEmpty()) content(modifier)
    else ToolRoleSurface(modifier, MaterialTheme.colorScheme.toolRole(tone)) {
        content(Modifier.fillMaxWidth().padding(12.dp))
    }
}

private val rowTextTypes = setOf("text", "metric", "badge", "fact")

/** True for a part of a fixed row that shares the free width of the row: a text, or a part with a weight. */
private fun sharesRow(part: JSONObject) = part.optString("type") in rowTextTypes || part.optJSONObject("layout")?.has("weight") == true

/** The parts of a row that take the whole width of their labels before a text gets its share. */
private val LABELED_PARTS = setOf("button", "checkbox", "toggle")

/** The least share of a text in a fixed row: a narrower share breaks a word such as "Walk" into one letter on each line. */
private val ROW_TEXT_FLOOR = 72.dp

/**
 * True when each text of a fixed row of [parts] gets less than ROW_TEXT_FLOOR of [width]. The estimate gives a button its label with the
 * padding of a button, a check its box with its label, and an icon a touch target. It gives another part no width.
 */
@Composable private fun rowSqueezesText(parts: List<JSONObject>, width: Dp, gap: Dp): Boolean {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val button = MaterialTheme.typography.labelLarge
    val body = LocalTextStyle.current
    fun label(text: String, style: TextStyle) = with(density) { measurer.measure(text, style, maxLines = 1).size.width.toDp() }
    val fixed = parts.filterNot(::sharesRow).fold(0.dp) { sum, part ->
        sum + when (part.optString("type")) {
            "button" -> maxOf(ButtonDefaults.MinWidth, label(part.optString("text"), button) + 48.dp + if (part.has("icon")) 32.dp else 0.dp)
            "checkbox", "toggle" -> 58.dp + label(part.optString("text"), body)
            "icon" -> 48.dp
            else -> 0.dp
        }
    }
    return (width - fixed - gap * (parts.size - 1)) / parts.count(::sharesRow) < ROW_TEXT_FLOOR
}

/** A metric value or a text up to this length is a number with a unit, a name, or a short phrase. */
private const val COMPACT_METRIC_LENGTH = 24

/**
 * Shrinks a label until it fits without a line break inside a word. StepBased accepts a break inside a word.
 * With [oneLineFirst], the label first shrinks to fit one line. It breaks between words only when one line cannot fit at [min].
 */
internal data class WholeWordAutoSize(val min: TextUnit, val max: TextUnit, val oneLineFirst: Boolean = false, val wordsOnly: Boolean = false) : TextAutoSize {
    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        val sizes = generateSequence(if (max.isSpecified) max.value else 14f) { it - 1f }.takeWhile { it >= min.value }.map { it.sp }
        fun fits(size: TextUnit, oneLine: Boolean): Boolean {
            val layout = performLayout(constraints, text, size)
            // [wordsOnly]: a text with its own line cap, such as a caption, gets smaller for a word that no line holds. For a line above its cap it
            // gets smaller too, but not below the small text style.
            if (if (wordsOnly) size > AlphaStyle.small.fontSize && layout.multiParagraph.didExceedMaxLines else layout.hasVisualOverflow) return false
            return if (oneLine) layout.lineCount == 1 else (0 until layout.lineCount - 1).all { line ->
                val end = layout.getLineEnd(line)
                end >= text.length || text[end - 1].isWhitespace() || text[end - 1] == '-' || text[end].isWhitespace()
            }
        }
        if (oneLineFirst) sizes.firstOrNull { fits(it, true) }?.let { return it }
        return sizes.firstOrNull { fits(it, false) } ?: min
    }
}

internal val LocalMiniAppControlsLanguage = staticCompositionLocalOf<String?> { null }

// True inside a row without wrap. Its children share a fixed width, so a short text there shrinks before a word breaks.
private val LocalFixedRow = staticCompositionLocalOf { false }
/** Text inside a ring or a level gauge is centered unless its style sets an alignment. */
private val LocalCenteredContent = staticCompositionLocalOf { false }
@Composable private fun textAlignOf(style: JSONObject?) = when(style?.optString("align")) {
    "center" -> TextAlign.Center; "end" -> TextAlign.End; "start" -> TextAlign.Start
    else -> if (LocalCenteredContent.current) TextAlign.Center else TextAlign.Start
}

// The text for an app in another language than Russian. values/ holds English, and values-<language>/ holds translations.
private val miniAppOtherLanguage = mapOf(
    R.string.tool_generated_apply to ControlsR.string.tool_generated_apply_en,
    R.string.tool_generated_search to ControlsR.string.tool_generated_search_en,
    R.string.tool_generated_remove to ControlsR.string.tool_generated_remove_en,
    R.string.tool_live_input_finish to ControlsR.string.tool_live_input_finish_en,
    R.string.tool_number_increase to ControlsR.string.tool_number_increase_en,
    R.string.tool_number_decrease to ControlsR.string.tool_number_decrease_en,
    R.string.tool_live_input_pending to ControlsR.string.tool_live_input_pending_en,
    R.string.tool_live_input_unsaved to ControlsR.string.tool_live_input_unsaved_en,
    R.string.tool_live_input_unavailable to ControlsR.string.tool_live_input_unavailable_en,
    R.string.tool_live_input_finish_first to ControlsR.string.tool_live_input_finish_first_en,
    R.string.tool_timer_idle to ControlsR.string.tool_timer_idle_en,
    R.string.tool_timer_expired to ControlsR.string.tool_timer_expired_en,
    R.string.tool_timer_unavailable to ControlsR.string.tool_timer_unavailable_en,
    R.string.tool_timer_remaining to ControlsR.string.tool_timer_remaining_en,
    R.string.tool_timer_elapsed to ControlsR.string.tool_timer_elapsed_en,
    R.string.tool_timer_clock_days to ControlsR.string.tool_timer_clock_days_en,
    R.string.foreground_timer_start to ControlsR.string.foreground_timer_start_en,
    R.string.foreground_timer_resume to ControlsR.string.foreground_timer_resume_en,
    R.string.foreground_timer_reset to ControlsR.string.foreground_timer_reset_en,
    R.string.foreground_timer_ready to ControlsR.string.foreground_timer_ready_en,
    R.string.foreground_timer_paused to ControlsR.string.foreground_timer_paused_en,
    R.string.foreground_timer_vibration to ControlsR.string.foreground_timer_vibration_en,
    R.string.foreground_timer_notification to ControlsR.string.foreground_timer_notification_en,
    R.string.foreground_timer_denied to ControlsR.string.foreground_timer_denied_en,
    R.string.foreground_timer_unavailable to ControlsR.string.foreground_timer_unavailable_en,
    R.string.foreground_timer_uncertain to ControlsR.string.foreground_timer_uncertain_en,
    R.string.foreground_timer_suppressed to ControlsR.string.foreground_timer_suppressed_en,
    R.string.foreground_timer_failed to ControlsR.string.foreground_timer_failed_en,
    R.string.tool_records_empty to ControlsR.string.tool_records_empty_en,
    R.string.tool_chart_empty to ControlsR.string.tool_chart_empty_en,
    R.string.tool_chart_log to ControlsR.string.tool_chart_log_en,
    R.string.tool_generated_dialog_close to ControlsR.string.tool_generated_dialog_close_en,
    R.string.tool_route_back to ControlsR.string.tool_route_back_en,
    R.string.tool_page to ControlsR.string.tool_page_en,
    R.string.tool_page_previous to ControlsR.string.tool_page_previous_en,
    R.string.tool_page_next to ControlsR.string.tool_page_next_en,
    R.string.tool_part_count to ControlsR.string.tool_part_count_en,
    R.string.tool_rows_more to ControlsR.string.tool_rows_more_en,
    R.string.tool_reorder_handle to ControlsR.string.tool_reorder_handle_en,
    R.string.tool_reorder_move_up to ControlsR.string.tool_reorder_move_up_en,
    R.string.tool_reorder_move_down to ControlsR.string.tool_reorder_move_down_en,
    R.string.tool_image_unavailable to ControlsR.string.tool_image_unavailable_en,
    R.string.tool_game_start to ControlsR.string.tool_game_start_en,
    R.string.tool_game_pause to ControlsR.string.tool_game_pause_en,
    R.string.tool_game_resume to ControlsR.string.tool_game_resume_en,
    R.string.tool_game_restart to ControlsR.string.tool_game_restart_en,
    R.string.tool_scene_paused to ControlsR.string.tool_scene_paused_en,
)

/** Host text inside a mini-app in the app language. A language without a translation gets English. */
@Composable internal fun miniAppString(resource: Int, vararg args: Any): String {
    val tag = LocalMiniAppControlsLanguage.current
    if (tag == null) return stringResource(resource, *args)
    val control = if (tag == "ru") resource else miniAppOtherLanguage[resource] ?: return stringResource(resource, *args)
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val resources = remember(context, configuration, tag) {
        context.createConfigurationContext(android.content.res.Configuration(configuration).apply {
            setLocale(java.util.Locale.forLanguageTag(tag))
        }).resources
    }
    return resources.getString(control, *args)
}

@Composable internal fun ToolContent(ui: String, state: String, enabled: Boolean,
    heading: String? = null, imageVersion: Any? = null, imageLoader: suspend (String) -> Bitmap? = {null}, imageAvailable: suspend (String) -> Boolean = {false}, calendarHost: OwnedCalendarUiHost? = null, embedded: Boolean = false, background: Color = MaterialTheme.colorScheme.surface,
    routeSystemBackEnabled: Boolean = true,
    liveInput: NativeLiveInput? = null,
    onLiveInputState: (unfinished: Boolean, unsaved: Boolean) -> Unit = { _, _ -> },
    videoHost: NativeVideoUiHost? = null,
    timerHost: com.alpha.assistant.timer.ForegroundTimerUiHost? = null,
    appLanguage: String? = null,
    courseSceneLayout: Boolean = false,
    // Non-null lays the app out for the dialogue stage with this title (plan D, Da2).
    dialogueTitle: String? = null,
    // True lays the app out as the preview of a chat card (C1 to C3): a stage, a step control, and one text, or its whole parts in order.
    chatPreview: Boolean = false,
    event: (String,Any?) -> Unit) {
    val root=remember(ui) {JSONObject(ui)}
    val values=remember(state) {JSONObject(state)}
    val withinLimits=remember(ui,state) {runCatching {ToolUiCatalog.validateRenderedWork(root,values)}.isSuccess}
    if(!withinLimits) {Text(stringResource(R.string.tool_render_limit)); return}
    val sceneSlot = remember(root, courseSceneLayout) { if (courseSceneLayout) courseSceneSlot(root) else null }
    val split = remember(root, dialogueTitle) { dialogueTitle?.let { dialogueSplit(root) } }
    val preview = remember(root, chatPreview) { if (chatPreview) chatPreviewOf(root) else null }
    // A recreation can report interrupted input without restoring or sending any draft value.
    val notice = rememberSaveable { mutableStateOf<Int?>(null) }
    val reportLiveInput by rememberUpdatedState(onLiveInputState)
    val edits = remember(notice) { NativeLiveEdits(notice) { unfinished, unsaved -> reportLiveInput(unfinished, unsaved) } }
    val channel = liveInput?.channel
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val timerClock = remember { NativeTimerClock() }
    val timerActive = timerClock.visibleTimers > 0 && LocalMiniAppLiveAllowed.current
    LaunchedEffect(lifecycle, timerActive) {
        if (timerActive) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val now = System.currentTimeMillis()
                timerClock.nowMillis = now
                delay(1000L - Math.floorMod(now, 1000L))
            }
        }
    }
    val allowLive = enabled && liveInput?.active == true
    val access = remember(lifecycle, channel, liveInput?.identity, allowLive) { NativeLiveAccess() }
    DisposableEffect(access) {
        fun refresh() {
            val active = allowLive && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
            if (access.set(active) && !active) edits.interrupt(channel)
        }
        val observer = LifecycleEventObserver { _, _ -> refresh() }
        lifecycle.addObserver(observer)
        refresh()
        onDispose {
            access.set(false)
            edits.interrupt(channel)
            lifecycle.removeObserver(observer)
        }
    }
    val waiting = edits.waiting
    LaunchedEffect(channel, access, waiting) {
        if (channel != null) while (access.isActive() && edits.waiting) withFrameNanos(channel::liveInputFrame)
    }
    val guardedCalendar = remember(calendarHost, edits, channel) {
        calendarHost?.let { host -> object : OwnedCalendarUiHost by host {
            override fun deleteAll(action: String, snapshot: OwnedCalendarSnapshot) {
                if (edits.allowAction(channel)) host.deleteAll(action, snapshot)
            }
        } }
    }
    val videoUi = remember(videoHost, root, edits, channel) { videoHost?.let { NativeVideoUi(it, root) { edits.allowAction(channel) } } }
    // A control can keep the event lambda of an earlier composition, such as a choice of the dialogue stage that was composed while the
    // controller was busy. The gate reads the newest values, so a tap of an enabled control is not lost (job C2: set-6-en lost it in 9 of 22 runs).
    val gate by rememberUpdatedState<(String, Any?) -> Unit> { id, payload ->
        if(enabled && runCatching {ToolUiCatalog.validateAction(root,id,payload,values)}.isSuccess && edits.allowAction(channel)) event(id,payload)
    }
    Surface(Modifier.fillMaxWidth(), color = background) {
        CompositionLocalProvider(LocalEmbeddedTool provides embedded, LocalToolBackground provides background,
            LocalRouteSystemBack provides (routeSystemBackEnabled && !embedded),
            LocalLiveUi provides NativeLiveUi(liveInput, access, edits, root, values, stage = dialogueTitle != null), LocalTimerClock provides timerClock,
            LocalVideoUi provides videoUi, LocalForegroundTimer provides timerHost,
            LocalMiniAppControlsLanguage provides appLanguage, LocalChatPreview provides chatPreview) {
            Column(Modifier.fillMaxWidth()) {
                edits.notice?.let { NativeLiveMessage(it) }
                // A root with no split gets the title above it.
                if (dialogueTitle != null && split == null) DialogueTitle(dialogueTitle, Modifier.padding(bottom = 12.dp))
                val node: @Composable () -> Unit = {
                    NativeNode(root,values,enabled,imageVersion,imageLoader,imageAvailable,guardedCalendar,false,heading,courseSceneSlot=sceneSlot,
                        dialogueSplit=split,dialogueTitle=dialogueTitle,chatPreview=preview) { id,payload -> gate(id,payload) }
                }
                // A preview of a root with no column shows the root whole.
                if (chatPreview && preview == null) WholeParts(content = node) else node()
            }
        }
    }
}
private fun space(value: String?, default: Int = 0) = when(value) {"none" -> 0.dp; "small" -> AlphaStyle.space1; "medium" -> AlphaStyle.space2
    "large" -> AlphaStyle.space3; else -> default.dp}
private fun alignment(style: JSONObject?) = when(style?.optString("align")) {"center" -> Alignment.CenterHorizontally; "end" -> Alignment.End; else -> Alignment.Start}
internal fun showsToolHeading(text: String, hostHeading: String?) =
    text.isNotBlank() && !text.trim().equals(hostHeading?.trim(), ignoreCase = true)
private val titledChoices = setOf("singleChoice","multiChoice","segmented","select")
/** The end of the texts after a leading large emoji in a hero card, or 0 when the card does not start with one. */
private fun heroEmojiSide(children: JSONArray): Int {
    val first = children.optJSONObject(0) ?: return 0
    if (first.getString("type") != "emoji" || first.optString("size") != "large") return 0
    return (1 until children.length()).firstOrNull { children.getJSONObject(it).getString("type") !in setOf("text","metric","badge") } ?: children.length()
}

@Composable private fun textStyle(style: JSONObject?, metric: Boolean = false) = when(style?.optString("emphasis")) {
    "title" -> MaterialTheme.typography.titleLarge
    "headline" -> MaterialTheme.typography.headlineMedium
    "label" -> MaterialTheme.typography.labelLarge
    // The source line of a data form (stage 5 look): one small line with a link icon before it.
    "source" -> MaterialTheme.typography.labelSmall
    // The caption of a stage scene (Stage A, AH6): one muted text in the body size, at most captionLines() + 1 lines (NativeReadableText).
    "caption" -> MaterialTheme.typography.bodyLarge
    "number" -> MaterialTheme.typography.displaySmall
    "display" -> MaterialTheme.typography.displayMedium
    // A plain metric is a secondary value in the heading style, so the number and display emphases stand out above it in the title style.
    else -> if(metric) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyLarge
}
@Composable private fun metricStyle(style: JSONObject?): androidx.compose.ui.text.TextStyle {
    val value = textStyle(style, metric = true)
    return value.copy(fontFamily = MaterialTheme.typography.bodyLarge.fontFamily,
        fontFeatureSettings = if (LocalToolTabularDigits.current) "tnum" else null)
}

@Composable private fun ToolStatusText(text: String, tone: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    val glyph = when (tone) {
        "success" -> Glyph.Check
        "warning" -> Glyph.Bell
        "error" -> Glyph.Close
        else -> null
    }
    if (glyph == null) Text(text, modifier, style = style)
    else ProvideTextStyle(style) { StatusLine(glyph, LocalContentColor.current, text, modifier) }
}

/**
 * A large progress ring of about 200 dp with its children centered inside. It grows when the children need more room.
 * When its cell is too narrow to grow, the children shrink to fit inside the circle.
 */
@Composable private fun NativeRing(progress: Float, description: String, amount: String, content: @Composable () -> Unit) {
    val stroke = 14.dp
    Layout(content = {
        CircularProgressIndicator(progress = { progress }, strokeWidth = stroke, strokeCap = StrokeCap.Round,
            trackColor = progressTrack(MaterialTheme.colorScheme.surfaceContainerHighest),
            modifier = Modifier.semantics { contentDescription = description; stateDescription = amount })
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
    }) { measurables, constraints ->
        val base = 200.dp.roundToPx()
        val inset = (stroke + 12.dp).roundToPx()
        val inner = measurables[1].measure(Constraints(maxWidth = (minOf(constraints.maxWidth, base) - 2 * inset).coerceAtLeast(0)))
        val diagonal = kotlin.math.hypot(inner.width.toFloat(), inner.height.toFloat())
        val size = maxOf(base, (diagonal + 2 * inset).toInt()).coerceAtMost(constraints.maxWidth)
        val scale = if (diagonal > 0f) minOf(1f, (size - 2 * inset).coerceAtLeast(0) / diagonal) else 1f
        val ring = measurables[0].measure(Constraints.fixed(size, size))
        layout(size, size) {
            ring.place(0, 0)
            inner.placeWithLayer((size - inner.width) / 2, (size - inner.height) / 2) { scaleX = scale; scaleY = scale }
        }
    }
}

/** A level gauge: a tank that fills from the bottom, with its children centered inside. */
@Composable private fun NativeLevel(progress: Float, description: String, amount: String, content: @Composable () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(Modifier.widthIn(max = 180.dp).fillMaxWidth().heightIn(min = 220.dp).clip(MaterialTheme.shapes.large).background(scheme.surfaceContainerHigh)
        .semantics { contentDescription = description; stateDescription = amount }) {
        Box(Modifier.matchParentSize()) {
            Box(Modifier.fillMaxWidth().fillMaxHeight(progress).align(Alignment.BottomCenter).background(scheme.primary.copy(alpha = 0.45f)))
        }
        Column(Modifier.align(Alignment.Center).padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) { content() }
    }
}

/** The leading icon of a field-like button, such as a select or a date input. */
@Composable private fun RowScope.NativeButtonIcon(node: JSONObject) {
    val icon = node.optString("icon")
    if (icon.isNotEmpty()) { ToolGlyph(icon, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
}

/** Value pills above the thumbs of a range slider. The track insets its ends by about 10 dp. */
@Composable private fun SliderValueLabels(node: JSONObject, values: List<Double>, low: Double, high: Double) {
    Layout(content = {
        values.forEach { value ->
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                Text(nativeSliderText(node, value), Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                    style = MaterialTheme.typography.labelMedium)
            }
        }
    }, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val pills = measurables.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
        val inset = 10.dp.roundToPx()
        val width = constraints.maxWidth
        layout(width, pills.maxOf { it.height }) {
            pills.forEachIndexed { index, pill ->
                val fraction = ((values[index] - low) / (high - low)).coerceIn(0.0, 1.0)
                val center = inset + ((width - 2 * inset) * fraction).toInt()
                pill.place((center - pill.width / 2).coerceIn(0, maxOf(0, width - pill.width)), 0)
            }
        }
    }
}

/** Draws a catalog icon: a shell glyph or a domain icon. */
@Composable private fun ToolGlyph(name: String, modifier: Modifier = Modifier, color: Color = LocalContentColor.current) =
    StrokeIcon(Glyph.entries.firstOrNull { it.name == name }?.path ?: checkNotNull(ToolIcons.paths[name]), modifier, color)

/** A decorative icon in a tinted circle, at the start of a card, a row, or an empty state. The text beside it is the label. */
@Composable private fun IconBadge(name: String, color: Color, size: Dp = 40.dp) {
    Box(Modifier.size(size).background(color.copy(alpha = 0.14f), CircleShape), contentAlignment = Alignment.Center) {
        ToolGlyph(name, Modifier.size(size * 0.55f), color)
    }
}

private fun secondaryButtons(children: JSONArray, state: JSONObject, groupEnabled: Boolean): Set<Int> {
    val buttons = (0 until children.length()).filter { index ->
        val node = children.getJSONObject(index)
        node.getString("type") == "button" && ToolUiCatalog.visible(node, state)
    }
    if (buttons.size < 2) return emptySet()
    val unstyled = buttons.filterNot { children.getJSONObject(it).has("variant") }
    val available = buttons.filter { groupEnabled && ToolUiCatalog.enabled(children.getJSONObject(it), state) }
    val hasPrimary = available.any { children.getJSONObject(it).optString("variant") in setOf("filled", "fab", "extendedFab") }
    val primary = if (hasPrimary) null else available.firstOrNull { it in unstyled }
    return unstyled.filterNot { it == primary }.toSet()
}

@Composable private fun nativeLayout(node: JSONObject,placement: Modifier,compact: Boolean): Modifier {
    val layout=node.optJSONObject("layout") ?: JSONObject()
    var result=placement
    result=result.widthIn(min=if(layout.has("minWidth")) layout.getInt("minWidth").dp else Dp.Unspecified,max=if(layout.has("maxWidth")) layout.getInt("maxWidth").dp else Dp.Unspecified)
        .heightIn(min=if(layout.has("minHeight")) layout.getInt("minHeight").dp else Dp.Unspecified,max=if(layout.has("maxHeight")) layout.getInt("maxHeight").dp else Dp.Unspecified)
    if(layout.has("width")) result=result.width(layout.getInt("width").dp)
    else if(layout.optBoolean("fillWidth",!compact)) result=result.fillMaxWidth()
    else if(compact) result=result.widthIn(max=300.dp)
    if(layout.has("height")) result=result.height(layout.getInt("height").dp)
    if(layout.has("aspectRatio")) result=result.aspectRatio(layout.getDouble("aspectRatio").toFloat())
    result=when(layout.optString("insets")) {
        "safeDrawing" -> result.windowInsetsPadding(WindowInsets.safeDrawing)
        "ime" -> result.imePadding()
        "safeDrawingAndIme" -> result.windowInsetsPadding(WindowInsets.safeDrawing.union(WindowInsets.ime))
        else -> result
    }
    return result
}
private fun boxAlignment(value: String?)=when(value) {"center" -> Alignment.Center; "end" -> Alignment.BottomEnd; else -> Alignment.TopStart}
private fun verticalAlignment(value: String?)=when(value) {"center" -> Alignment.CenterVertically; "end" -> Alignment.Bottom; else -> Alignment.Top}
private fun horizontalArrangement(style: JSONObject?,gap: Dp): Arrangement.Horizontal=when(style?.optString("arrangement")) {
    "center" -> Arrangement.spacedBy(gap,Alignment.CenterHorizontally)
    "end" -> Arrangement.spacedBy(gap,Alignment.End)
    "between" -> Arrangement.SpaceBetween
    "around" -> Arrangement.SpaceAround
    "evenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gap)
}
private fun verticalArrangement(style: JSONObject?,gap: Dp): Arrangement.Vertical=when(style?.optString("arrangement")) {
    "center" -> Arrangement.spacedBy(gap,Alignment.CenterVertically)
    "end" -> Arrangement.spacedBy(gap,Alignment.Bottom)
    "between" -> Arrangement.SpaceBetween
    "around" -> Arrangement.SpaceAround
    "evenly" -> Arrangement.SpaceEvenly
    else -> Arrangement.spacedBy(gap)
}
@Composable private fun NativeReadableText(node: JSONObject,label: String,enabled: Boolean,modifier: Modifier,event: (String,Any?) -> Unit) {
    val style=node.optJSONObject("style")
    val spans=node.optJSONArray("spans")
    val annotated=AnnotatedString.Builder(label)
    if(spans != null) repeat(spans.length()) {index ->
        val span=spans.getJSONObject(index); val start=span.getInt("start"); val end=span.getInt("end")
        annotated.addStyle(SpanStyle(color=if(span.has("tone")) toolInk(span.getString("tone")) else Color.Unspecified,
            fontWeight=if(span.optString("emphasis") == "bold") FontWeight.Bold else null,
            fontStyle=if(span.optString("emphasis") == "italic") FontStyle.Italic else null,
            fontFamily=if(span.optString("emphasis") == "code") FontFamily.Monospace else null),start,end)
        if(span.has("action")) {
            val linkStyle=SpanStyle(color=toolInk(if(enabled) "accent" else "muted"),textDecoration=TextDecoration.Underline)
            if (enabled) annotated.addLink(
                LinkAnnotation.Clickable(span.getString("action"),TextLinkStyles(style=linkStyle)) { event(span.getString("action"),span.getString("url")) },start,end)
            else annotated.addStyle(linkStyle,start,end)
        }
    }
    val selectable=enabled && node.optBoolean("selectable")
    val caption=style?.optString("emphasis") == "caption"
    // A caption on a wide stage stands in the center (Stage A, AH6).
    val centered=caption && LocalLiveUi.current?.stage == true && LocalConfiguration.current.smallestScreenWidthDp >= DIALOGUE_WIDE_DP && !LocalTaskPanel.current
    val textModifier=(if(selectable) Modifier else modifier).then(if(centered) Modifier.fillMaxWidth() else Modifier)
    // A short text in a row, such as a name beside a stepper, shrinks so that no word breaks. Other text keeps its size and wraps.
    val short=LocalFixedRow.current && label.length <= COMPACT_METRIC_LENGTH
    // A short display value, such as a time in a ring, shrinks to fit one line.
    val display=style?.optString("emphasis") == "display" && label.length <= COMPACT_METRIC_LENGTH
    val base=textStyle(style)
    val shortStyle=if((short || display) && base.lineHeight.isSp && base.fontSize.isSp) base.copy(lineHeight=(base.lineHeight.value / base.fontSize.value).em) else base
    val content: @Composable () -> Unit = {
        Text(annotated.toAnnotatedString(),if(!enabled && spans != null) textModifier.semantics {disabled()} else textModifier,style=shortStyle,color=toolInk(style?.optString("tone")),
            textAlign=if(centered) TextAlign.Center else textAlignOf(style),
            maxLines=if(caption) captionLines() + 1 else node.optInt("maxLines",Int.MAX_VALUE),softWrap=node.optBoolean("softWrap",true),
            // Under the large picture, a caption keeps its room of captionLines() lines, as the stream keeps it (AH9): the picture does not change its
            // height when the caption comes or when a choice gives a caption of other length (stage A, join). In a task panel the controls under
            // the caption keep their place when the feedback comes (stage B, B5).
            minLines=if(caption && (LocalLargeStage.current || LocalTaskPanel.current)) captionLines() else 1,
            overflow=if(caption || node.optString("overflow") == "ellipsis") TextOverflow.Ellipsis else TextOverflow.Clip,
            lineHeight=if(node.has("lineHeight")) node.getDouble("lineHeight").sp else androidx.compose.ui.unit.TextUnit.Unspecified,
            // A caption with a word longer than its line gets smaller until the word fits (the text check): never a break inside a word.
            autoSize=if(display) WholeWordAutoSize(AlphaStyle.small.fontSize,base.fontSize,oneLineFirst=true) else if(short) WholeWordAutoSize(AlphaStyle.fitFloor,base.fontSize)
                else if(caption) WholeWordAutoSize(AlphaStyle.fitFloor,base.fontSize,wordsOnly=true) else null)
    }
    if(selectable) SelectionContainer(modifier=modifier) {content()} else content()
}
/** The smallest screen width in dp of a wide dialogue stage: the fold and the tablet (plan D, values table). */
internal const val DIALOGUE_WIDE_DP = 600

/**
 * The parts of an app on the dialogue stage by their role (plan D, Da2): indices of the children of the column under the theme root.
 * [drawing] is true when the main visual is a drawing (a canvas, or a card that holds only canvases), which can take the height that the
 * other parts leave (stage 6, F1). [play] is the index of the play row of a moving scene in [main] (playRow), or null. [panel] is the index
 * in [main] of the title of a task screen (a text with the emphasis task, stage B, B5): each part after it forms the task panel. [joined] is
 * the index of the row of controls of a task screen that shares one row with the button after it on a compact width (fix round 1, L1).
 */
internal data class DialogueSplit(val leading: List<Int>, val main: List<Int>, val side: List<Int>, val drawing: Boolean = false,
    val play: Int? = null, val panel: Int? = null, val joined: Int? = null)

/**
 * The mark of the stage height in a bound (stage 6, F1): the phone stage measures its column with a maximum height of its own height plus
 * this mark, so each part above the app and each padding takes its part, and DialogueColumns reads what is left. A real bound of a phone
 * never reaches it, and it stays inside the bound that Constraints can hold for a phone width.
 */
internal const val STAGE_FIT_MARK = 1 shl 17

/**
 * The least side of the picture in a fitted stage column (fix list 2, G1): 0.6 of the smaller of the column width and the height that the stage
 * leaves for the column (Stage A, F4), so a landscape stage does not scroll by rule. The canvas holds it, because only the canvas knows the
 * card and the padding around it; under it the stage scrolls.
 */
internal val LocalPictureFloor = staticCompositionLocalOf { 0.dp }

/** True inside the column of the large stage picture (Stage A): an inline choice there is at most 440 dp wide, in the center (F3). */
private val LocalLargeStage = staticCompositionLocalOf { false }

/** True inside the panel of a task screen on a wide stage (stage B, B5): its caption stands at the start, and its answers stand one in each row. */
private val LocalTaskPanel = staticCompositionLocalOf { false }

/** True inside a task screen on the stage (stage B): its answers have equal widths (fix round 1, L3). */
private val LocalTaskScreen = staticCompositionLocalOf { false }

/**
 * The padding of an answer of a task in a row of answers. The side padding of a Material 3 button (24 dp) let three short answers of the
 * phone, such as «Не изменится», fit in no row, and the picture of the screen got about half as high (fix round 1, L7).
 */
private val ANSWER_SIDE = 8.dp
private val ANSWER_ROW_PADDING = PaddingValues(horizontal = ANSWER_SIDE, vertical = 8.dp)
/** The padding of a button in a row without wrap, whose children share a fixed width. */
private val FIXED_ROW_PADDING = PaddingValues(horizontal = AlphaStyle.space2, vertical = 8.dp)

/** True for an answer of a task in a row of answers: the button has [ANSWER_ROW_PADDING]. */
private val LocalAnswerRow = staticCompositionLocalOf { false }

/** True for the buttons of a row of two or more buttons that are the answers of a task, each an option row of rule 8. */
private val LocalAnswerSet = staticCompositionLocalOf { false }

/** The action of an answer of the answers and question parts of the kit (kit/src/parts.js): the part name, "_opt", and the answer index. */
private val ANSWER_ACTION = Regex("(.+)_opt\\d+")

/**
 * Two or more buttons of one answers or question part of the kit, each tonal or filled (the chosen answer), and at least one tonal: the
 * answers of a task. A row of a filled main button and a tonal second button of a free app has other action names, so it keeps its buttons.
 */
private fun answerSet(children: JSONArray): Boolean {
    val buttons = (0 until children.length()).map { children.getJSONObject(it) }
    val variants = buttons.map { it.takeIf { child -> child.optString("type") == "button" }?.optString("variant") }
    val parts = buttons.map { ANSWER_ACTION.matchEntire(it.optString("action"))?.groupValues?.get(1) }.toSet()
    return variants.size >= 2 && variants.all { it == "tonal" || it == "filled" } && "tonal" in variants && parts.size == 1 && null !in parts
}

/**
 * An info card (the card of a data form, target `.fact`, C6): a card with no tone, no icon, and no title of its own that holds a title text
 * and one plain text.
 */
private fun factCard(node: JSONObject, tone: String): Boolean {
    val children = node.optJSONArray("children")?.let { List(it.length(), it::getJSONObject) }.orEmpty()
    return node.optString("variant") != "hero" && tone.isEmpty() && node.optString("icon").isEmpty() && node.optString("text").isEmpty() &&
        children.size == 2 && children.all { it.optString("type") == "text" } &&
        children[0].optJSONObject("style")?.optString("emphasis") == "title" && children[1].optJSONObject("style")?.has("emphasis") != true
}

/** An info card (target `.fact`): the card color with a line, the block corner, its title in the label style, and its text in the body style. */
@Composable private fun NativeFact(modifier: Modifier, title: String, text: String) =
    Surface(modifier.fillMaxWidth(), shape = AlphaStyle.block, color = MaterialTheme.colorScheme.surfaceContainer,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        Column(Modifier.padding(horizontal = AlphaStyle.space3, vertical = AlphaStyle.space2)) {
            // Each text is a block of the full width (target `.fact b`): a shorter text layout reports a width overflow, as a cut text.
            Text(title, Modifier.fillMaxWidth().semantics { heading() }, style = MaterialTheme.typography.labelLarge)
            Text(text, Modifier.fillMaxWidth(), style = MaterialTheme.typography.bodyLarge)
        }
    }

/** The corner of a choice cell and of an option row of rule 8. */
private val OPTION_SHAPE = AlphaStyle.block

/**
 * The lines of room of a caption (Stage A, F2): 3 on a compact width, 2 on a wide stage. A caption at the kit cap of 110 characters with wide
 * letters or a long word needs one line more on a phone, so the text takes at most one line above its room before it is cut.
 */
@Composable private fun captionLines() = if (LocalConfiguration.current.smallestScreenWidthDp >= DIALOGUE_WIDE_DP) 2 else 3

/**
 * True inside the drawing of the large stage picture (Stage A, AH2 and AH3): a stage drawing with no side part. Its picture card has no
 * padding, and its canvas takes the whole height that the stage leaves, with the box in the center and no clip at the box.
 */
internal val LocalStagePicture = staticCompositionLocalOf { false }

/** True while a stage preview streams its lines (Stage A, AH9): the large picture keeps room for one control row and a whole caption. */
internal val LocalStageStream = staticCompositionLocalOf { false }

/** True inside the play row that lies over the large stage picture (Stage A, AH5): no label line, and one speed chip in place of the speeds. */
private val LocalOverPicture = staticCompositionLocalOf { false }

/** The test tag of the large stage picture card. */
internal const val STAGE_PICTURE_TAG = "stage_picture"

/** The test tag of the panel of a task screen on a wide stage (stage B, B5). */
internal const val STAGE_TASK_PANEL_TAG = "stage_task_panel"

/**
 * The height that a bound with STAGE_FIT_MARK leaves, at least 0, or null for another bound. The paddings and the parts inside the mark can
 * take more than is left, so a bound down to half the mark still holds it: a real bound of a phone never reaches that.
 */
internal fun fitSpace(maxHeight: Int): Int? =
    maxHeight.takeIf { it != Constraints.Infinity && it >= STAGE_FIT_MARK / 2 }?.let { (it - STAGE_FIT_MARK).coerceAtLeast(0) }

/**
 * The canvas of the large stage picture (Stage A, AH3) in its card of [width] x [height]: the drawing keeps its [ratio] in the center. A photo
 * that covers the card ([cover], LibraryImages.cover) fills the whole card and keeps its ratio, with its point [cover] in view as far as the card
 * allows (content base plan, C1.7).
 */
internal fun largeCanvas(width: Dp, height: Dp, ratio: Float, cover: Pair<Float, Float>?): Modifier {
    if (cover == null) return Modifier.width(minOf(width, height * ratio)).aspectRatio(ratio)
    val (w, h) = if (width / height > ratio) width to width / ratio else height * ratio to height
    // The offset from the center that brings the point to the center of the card, at most the part of the photo outside the card.
    val dx = (w * (0.5f - cover.first)).coerceIn(-(w - width) / 2, (w - width) / 2)
    val dy = (h * (0.5f - cover.second)).coerceIn(-(h - height) / 2, (h - height) / 2)
    return Modifier.requiredSize(w, h).offset(dx, dy)
}

/** The side of a picture in a fitted phone column: the height that its bound leaves, at most [cap], at least LocalPictureFloor; else null. */
@Composable internal fun fittedPicture(constraints: Constraints, cap: Dp): Dp? {
    val floor = LocalPictureFloor.current
    val density = LocalDensity.current
    return fitSpace(constraints.maxHeight)?.let { maxOf(floor, minOf(cap, with(density) { it.toDp() })) }
}

/**
 * The split of a theme over one column, or of a column. The kind label leads. The main visual (a drawing, a 3D model, or a deck) and each
 * next part up to the first card or list go to [DialogueSplit.main], and each other part goes to [DialogueSplit.side]. Null for another
 * root, and for a column whose style or children place the parts themselves.
 */
internal fun dialogueSplit(root: JSONObject): DialogueSplit? {
    val column = when (root.optString("type")) {
        "column" -> root
        "theme" -> root.optJSONArray("children")?.takeIf { it.length() == 1 }?.getJSONObject(0)?.takeIf { it.optString("type") == "column" }
        else -> null
    } ?: return null
    val items = column.optJSONArray("children")?.let { List(it.length(), it::getJSONObject) } ?: return null
    if (placesItsOwnParts(column, items)) return null
    val label = items.firstOrNull()?.let { it.optString("type") == "text" && it.optJSONObject("style")?.optString("emphasis") == "label" } == true
    val leading = if (label) listOf(0) else emptyList()
    val main = (leading.size until items.size).firstOrNull { mainVisual(items[it]) }?.let { start ->
        (start until items.size).takeWhile { it == start || items[it].optString("type") !in setOf("card", "list") }
    }.orEmpty()
    val drawing = main.firstOrNull()?.let { items[it].optString("type") != "section" } == true
    val panel = main.drop(1).firstOrNull { items[it].optString("type") == "text" && items[it].optJSONObject("style")?.optString("emphasis") == "task" }
        ?.takeIf { drawing }
    val joined = panel?.let { main.zipWithNext().lastOrNull() }
        ?.takeIf { (row, button) -> items[row].optString("type") == "row" && items[button].optString("type") == "button" }?.first
    return DialogueSplit(leading, main, (leading.size until items.size).filter { it !in main }, drawing, main.drop(1).firstOrNull { playRow(items[it]) },
        panel, joined)
}

/**
 * The play row of a moving scene (stage 7, M2): a row of a round icon button (a button with the variant tonalIcon) and an inline choice of the
 * speeds, alone or in a column under text lines (its label line).
 */
private fun playRow(node: JSONObject): Boolean {
    val inner = node.optJSONArray("children")?.let { List(it.length(), it::getJSONObject) }.orEmpty()
    return isPlayRow(node) || node.optString("type") == "column" && inner.lastOrNull()?.let(::isPlayRow) == true && inner.dropLast(1).all { it.optString("type") == "text" }
}

/** The row of a round icon button (a button with the variant tonalIcon) and the inline choice of the speeds of a play control (stage 7, M2). */
internal fun isPlayRow(node: JSONObject): Boolean = node.optString("type") == "row" && node.optJSONArray("children")?.let {
    it.length() == 2 && it.getJSONObject(0).let { button -> button.optString("type") == "button" && button.optString("variant") == "tonalIcon" } &&
        it.getJSONObject(1).optString("variant") == "inline"
} == true

/** A column with a layout, an align or arrangement style, or a part with a layout places its parts itself, so no split moves them. */
private fun placesItsOwnParts(column: JSONObject, items: List<JSONObject>) =
    column.has("layout") || column.optJSONObject("style")?.let { it.has("align") || it.has("arrangement") } == true || items.any { it.has("layout") }

/** A drawing or a 3D model is a card that holds only a canvas, so a timer card with its bar is not one. A deck is a section with a hero card. */
private fun mainVisual(node: JSONObject): Boolean {
    val children = node.optJSONArray("children")?.let { List(it.length(), it::getJSONObject) }.orEmpty()
    return when (node.optString("type")) {
        "canvas" -> true
        "card" -> children.isNotEmpty() && children.all { it.optString("type") == "canvas" }
        "section" -> children.any { it.optString("type") == "card" && it.optString("variant") == "hero" }
        else -> false
    }
}

/**
 * The parts of an app in the preview of a chat card (docs/superpowers/specs/2026-11-30-style-system-design.md, C1 to C3): indices of the
 * children of the column under the theme root. [stage] is the main drawing, [control] the first choice of the screen, [texts] the caption and
 * the task texts, of which the first that shows a text is the one text, and [data] a table or a chart with the card after it. With none of
 * them, [whole] is true: the preview shows the whole parts of the app in their order, as many as fit (WholeParts). Other controls show only
 * on the opened screen.
 */
internal data class ChatPreview(val stage: Int?, val control: Int?, val texts: List<Int>, val data: List<Int>) {
    val whole: Boolean get() = stage == null && control == null && data.isEmpty()
}

/** The preview of the column of [root] (a column, or a theme over one column), or null for another root. */
internal fun chatPreviewOf(root: JSONObject): ChatPreview? {
    val column = when (root.optString("type")) {
        "column" -> root
        "theme" -> root.optJSONArray("children")?.takeIf { it.length() == 1 }?.getJSONObject(0)?.takeIf { it.optString("type") == "column" }
        else -> null
    } ?: return null
    val items = column.optJSONArray("children")?.let { List(it.length(), it::getJSONObject) } ?: return null
    if (placesItsOwnParts(column, items)) return ChatPreview(null, null, emptyList(), emptyList())
    fun emphasis(index: Int) = items[index].takeIf { it.optString("type") == "text" }?.optJSONObject("style")?.optString("emphasis")
    val stage = items.indices.firstOrNull { mainVisual(items[it]) && items[it].optString("type") != "section" }
    val control = items.indices.firstOrNull { items[it].optString("type") in setOf("singleChoice", "segmented", "select") }
    val texts = items.indices.filter { emphasis(it) == "caption" } + items.indices.filter { emphasis(it) == "task" }
    val data = items.indices.firstOrNull { items[it].optString("type") in setOf("table", "chart", "plot") }?.let { at ->
        listOf(at) + listOfNotNull(items.indices.firstOrNull { it > at && items[it].optString("type") == "card" })
    }.orEmpty()
    return ChatPreview(stage, control, texts, data)
}

/** The test tags of the stage of a chat card and of a panel of its preview (C1, C2). */
internal const val CHAT_STAGE_TAG = "chat_stage"
internal const val CHAT_PANEL_TAG = "chat_panel"

/** True inside the preview of a chat card (C3): a table shows PREVIEW_ROWS whole rows and a line with the count of the others. */
internal val LocalChatPreview = staticCompositionLocalOf { false }

/** The height of the stage of a chat card, which a canvas in it fills (C2), or null outside such a stage. */
internal val LocalPreviewStage = staticCompositionLocalOf<Dp?> { null }

/** A chat card at least this wide has a stage of 2 to 1. A narrower one, as on a phone, has a stage of 4 to 3 (C2). */
private val CHAT_WIDE_STAGE = 520.dp

/** The most height of the whole parts of a preview of a chat card: a part that does not fit whole is left out, and each part after it too (C3). */
private val CHAT_PREVIEW_HEIGHT = 320.dp

/**
 * The preview of a chat card (C1 to C3): the stage with the drawing, then the control and the one text. A list with no drawing stands with its
 * text in one stage panel, and a table or a chart stands with its card in one stage panel. An app with none of these shows its whole parts.
 */
@Composable private fun ChatPreviewColumn(items: JSONArray, preview: ChatPreview, state: JSONObject, renderChild: @Composable (Int, Modifier) -> Unit,
    renderNode: @Composable (JSONObject, Modifier) -> Unit) {
    if (preview.whole) {
        // A screen of photos has no picture: its photos stand over its caption, as high as the stage of a card (photo skip, R5).
        val photos = LocalStagePhotos.current
        if (photos == null) WholeParts { repeat(items.length()) { renderChild(it, Modifier) } }
        else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2)) {
            BoxWithConstraints(Modifier.fillMaxWidth()) { photos(maxWidth / (if (maxWidth >= CHAT_WIDE_STAGE) 2f else 4f / 3f) + PHOTO_DOTS_HEIGHT) }
            WholeParts { repeat(items.length()) { renderChild(it, Modifier) } }
        }
        return
    }
    val text = preview.texts.firstOrNull { ToolUiCatalog.display(items.getJSONObject(it), state).isNotBlank() }
    val body: @Composable () -> Unit = {
        preview.control?.let { renderChild(it, Modifier) }
        text?.let { renderChild(it, Modifier) }
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2)) {
        preview.stage?.let { index ->
            val main = items.getJSONObject(index)
            val canvas = if (main.optString("type") == "canvas") main else main.getJSONArray("children").getJSONObject(0)
            ChatStage { height -> renderNode(canvas, Modifier.fillMaxWidth().height(height)) }
        }
        when {
            preview.data.isNotEmpty() -> ChatPanel { preview.data.forEach { renderChild(it, Modifier) } }
            preview.stage == null -> ChatPanel(body)
            else -> body()
        }
    }
}

/** The stage of a chat card (C2): the stage color and the block corner, 2 to 1 on a wide card and 4 to 3 on a phone. Its drawing fills its height. */
@Composable private fun ChatStage(content: @Composable (Dp) -> Unit) = BoxWithConstraints(Modifier.fillMaxWidth()) {
    val height = maxWidth / if (maxWidth >= CHAT_WIDE_STAGE) 2f else 4f / 3f
    val stage = MaterialTheme.colorScheme.surfaceVariant
    Box(Modifier.fillMaxWidth().height(height).clip(AlphaStyle.block).background(stage).testTag(CHAT_STAGE_TAG), contentAlignment = Alignment.Center) {
        CompositionLocalProvider(LocalToolBackground provides stage, LocalPreviewStage provides height) { content(height) }
    }
}

/** One stage panel of a chat card (target `.stage.pad`): a list with its text, or a data part with its card. A data part draws no panel of its own. */
@Composable private fun ChatPanel(content: @Composable () -> Unit) {
    val stage = MaterialTheme.colorScheme.surfaceVariant
    Surface(Modifier.fillMaxWidth().testTag(CHAT_PANEL_TAG), shape = AlphaStyle.block, color = stage) {
        Column(Modifier.padding(AlphaStyle.space3), verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2)) {
            CompositionLocalProvider(LocalToolBackground provides stage, LocalInDataPanel provides true, content = content)
        }
    }
}

/**
 * The whole parts of a preview in their order (C3): each part that fits [height] whole, and none after the first that does not. A first part
 * that is higher than [height] shows whole, so no part is ever cut.
 */
@Composable private fun WholeParts(height: Dp = CHAT_PREVIEW_HEIGHT, content: @Composable () -> Unit) {
    val gap = AlphaStyle.space2
    Layout(content, Modifier.fillMaxWidth()) { measurables, constraints ->
        val loose = constraints.copy(minHeight = 0, maxHeight = Constraints.Infinity)
        val limit = height.roundToPx()
        val space = gap.roundToPx()
        val placeables = measurables.map { it.measure(loose) }.filter { it.height > 0 }
        var used = 0
        val shown = placeables.takeWhile { part ->
            val next = used + (if (used > 0) space else 0) + part.height
            (used == 0 || next <= limit).also { fits -> if (fits) used = next }
        }
        layout(constraints.maxWidth, used) {
            var y = 0
            shown.forEach { part -> part.placeRelative(0, y); y += part.height + space }
        }
    }
}

/**
 * The photo card of a screen of the template photos, or null (photo skip, R4 and R5): it waits for its first photo, or shows the photos, with
 * its dots at most the given height high. The screen has no picture, so the card stands in its place: under the title on the stage, and over
 * the caption in a chat card and in the app pane. Only a screen with photos, or one that waits for them, gets one.
 */
internal val LocalStagePhotos = staticCompositionLocalOf<(@Composable (height: Dp) -> Unit)?> { null }

/** The title of an app on the dialogue stage, on one line (Stage A, AH7): a designed cut. The stage draws no title of its own. */
@Composable internal fun DialogueTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier.fillMaxWidth().semantics { heading() }.designedCut(STAGE_TITLE_CUT), style = MaterialTheme.typography.titleLarge, maxLines = 1,
        overflow = TextOverflow.Ellipsis)

/**
 * The column of an app on the dialogue stage: the kind label, the title, then the main visual with its controls at the left (3/5) and the
 * other parts at the right (2/5) at the fold and the tablet size (plan D, values table), or each part in its order in one column.
 * A drawing with no side part is the large picture at each width (Stage A, AH1 to AH5): its card reaches past the column [padding] to the
 * gutter of the stage, and its play row lies over its bottom left corner. The column padding stays around the other parts.
 */
@Composable private fun DialogueColumns(modifier: Modifier, split: DialogueSplit, title: String?, gap: Dp, padding: Dp,
    renderChild: @Composable (Int, Modifier) -> Unit) {
    BoxWithConstraints(modifier) {
        val wide = maxWidth >= DIALOGUE_WIDE_DP.dp && LocalConfiguration.current.smallestScreenWidthDp >= DIALOGUE_WIDE_DP && LocalDensity.current.fontScale <= 1.3f
        val pair = split.main.isNotEmpty() && split.side.isNotEmpty() && wide
        val large = split.drawing && split.side.isEmpty()
        // The height that the stage leaves for this column (STAGE_FIT_MARK), or null: then the parts stand in an unbounded column.
        val space = if (split.drawing && !pair) fitSpace(constraints.maxHeight) else null
        if (split.panel != null && large && wide && space != null) {
            CompositionLocalProvider(LocalTaskScreen provides true) { TaskColumns(split, title, gap, padding, space, renderChild) }
            return@BoxWithConstraints
        }
        // While a preview streams, the room of one control row and a whole caption under the picture (AH9, F2). A task needs none: each of its
        // parts is in its place from the first frame of its stream (kit `first`, fix round 1, R6).
        val reserve = if (!large || !LocalStageStream.current || split.panel != null) 0.dp
            else 48.dp + gap * 2 + with(LocalDensity.current) { MaterialTheme.typography.bodyLarge.lineHeight.toDp() } * captionLines()
        val floor = minOf(maxWidth, with(LocalDensity.current) { (space ?: 0).toDp() }) * 0.6f
        // A screen of photos has no picture: its photo card stands under the title as the large picture and takes the height that the caption
        // leaves (photo skip, R4). The card reaches the gutter, as the large picture does.
        val photos = LocalStagePhotos.current
        val fitted = if (photos != null && !pair) fitSpace(constraints.maxHeight) else space
        if (fitted != null) FittedColumn(fitted, gap, if (large || photos != null) padding else 0.dp, reserve) {
            CompositionLocalProvider(LocalLargeStage provides (large || photos != null), LocalTaskScreen provides (split.panel != null)) {
            split.leading.forEach { renderChild(it, Modifier) }
            title?.let { DialogueTitle(it) }
            photos?.let { card -> BoxWithConstraints(Modifier.layoutId(DRAWING)) { card(with(LocalDensity.current) { (fitSpace(constraints.maxHeight) ?: 0).toDp() }) } }
            // The title of a task shows only as the title of the screen. Its controls row and its button share one row (fix round 1, L1).
            (split.main + split.side).sorted().filter { it != split.panel && (split.joined == null || it != split.joined + 1) }.forEach {
                when {
                    it == split.main.firstOrNull() -> CompositionLocalProvider(LocalPictureFloor provides floor, LocalStagePicture provides large) {
                        renderChild(it, Modifier.layoutId(DRAWING))
                    }
                    large && it == split.play -> CompositionLocalProvider(LocalOverPicture provides true) { renderChild(it, Modifier.layoutId(PLAY)) }
                    it == split.joined -> Row(horizontalArrangement = Arrangement.spacedBy(gap), verticalAlignment = Alignment.CenterVertically) {
                        renderChild(it, Modifier.weight(1f))
                        renderChild(it + 1, Modifier.weight(1f))
                    }
                    else -> renderChild(it, Modifier)
                }
            }
        } } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
            split.leading.forEach { renderChild(it, Modifier) }
            title?.let { DialogueTitle(it) }
            if (pair) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(Modifier.weight(3f), verticalArrangement = Arrangement.spacedBy(gap)) { split.main.forEach { renderChild(it, Modifier) } }
                Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(gap)) { split.side.forEach { renderChild(it, Modifier) } }
            } else (split.main + split.side).sorted().forEach { renderChild(it, Modifier) }
        }
    }
}

/**
 * A task screen on a wide stage (stage B, B5): the title of the screen over both columns, as on each other stage screen (fix round 1, L2).
 * Under it, the picture at the left (3/5) in the height that the stage leaves, and one panel at the right (2/5) of the height of the picture
 * with the hint, the controls, and the button. The panel is in its place from the first frame of a stream, so no part moves when a later line
 * comes. The picture keeps the rules of the large picture (Stage A): it fills its column, and the row reaches [padding] past the column at
 * each side to the gutter of the stage.
 */
@Composable private fun TaskColumns(split: DialogueSplit, title: String?, gap: Dp, padding: Dp, space: Int, renderChild: @Composable (Int, Modifier) -> Unit) =
    FittedColumn(space, gap, padding, 0.dp) {
        split.leading.forEach { renderChild(it, Modifier) }
        title?.let { DialogueTitle(it) }
        Layout({
            BoxWithConstraints {
                val left = fitSpace(constraints.maxHeight) ?: 0
                val floor = minOf(maxWidth, with(LocalDensity.current) { left.toDp() }) * 0.6f
                FittedColumn(left, gap, 0.dp, 0.dp) {
                    CompositionLocalProvider(LocalPictureFloor provides floor, LocalStagePicture provides true) {
                        renderChild(split.main.first(), Modifier.layoutId(DRAWING))
                    }
                }
            }
            Surface(Modifier.testTag(STAGE_TASK_PANEL_TAG), shape = AlphaStyle.card, color = MaterialTheme.colorScheme.surface,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(gap)) {
                    CompositionLocalProvider(LocalTaskPanel provides true) { split.main.drop(1).filter { it != split.panel }.forEach { renderChild(it, Modifier) } }
                }
            }
        }, Modifier.layoutId(DRAWING)) { (picture, panel), constraints ->
            val gapPx = gap.roundToPx()
            val width = constraints.maxWidth
            val left = (width - gapPx) * 3 / 5
            val drawn = picture.measure(Constraints(minWidth = left, maxWidth = left, maxHeight = constraints.maxHeight))
            val side = panel.measure(Constraints(minWidth = width - gapPx - left, maxWidth = width - gapPx - left, minHeight = drawn.height))
            layout(width, maxOf(drawn.height, side.height)) { drawn.placeRelative(0, 0); side.placeRelative(left + gapPx, 0) }
        }
    }

private const val DRAWING = "drawing"
private const val PLAY = "play"

/**
 * A column of the stage whose drawing (the part with the layout id DRAWING) takes the height of [space] that the other parts leave, in
 * one layout pass: the other parts are measured first. The drawing gets that height plus STAGE_FIT_MARK, so each card and padding around
 * the canvas takes its part, and the canvas reads what is left. The canvas keeps its square at least LocalPictureFloor; under that floor
 * the stage scrolls (stage 6, F1; fix list 2, G1).
 * The large picture (Stage A) reaches [bleed] past the column at each side. The parts under it take at least [reserve] (AH9), and the
 * play row (the layout id PLAY) takes no height: it lies over the bottom left corner of the picture (AH5).
 */
@Composable private fun FittedColumn(space: Int, gap: Dp, bleed: Dp, reserve: Dp, content: @Composable () -> Unit) =
    Layout(content, Modifier.fillMaxWidth()) { parts, constraints ->
    val width = constraints.maxWidth
    val loose = Constraints(maxWidth = width)
    val gapPx = gap.roundToPx()
    val bleedPx = bleed.roundToPx()
    val placed = arrayOfNulls<Placeable>(parts.size)
    parts.forEachIndexed { index, part -> if (part.layoutId != DRAWING) placed[index] = part.measure(loose) }
    val column = parts.indices.filter { parts[it].layoutId != PLAY }
    val drawing = parts.indexOfFirst { it.layoutId == DRAWING }
    val under = column.filter { it > drawing }.sumOf { checkNotNull(placed[it]).height + gapPx }
    val others = column.filter { it != drawing }.sumOf { checkNotNull(placed[it]).height } + gapPx * (column.size - 1).coerceAtLeast(0) +
        (reserve.roundToPx() - under).coerceAtLeast(0)
    if (drawing >= 0) placed[drawing] = parts[drawing].measure(loose.copy(maxWidth = width + 2 * bleedPx,
        maxHeight = (space - others).coerceAtLeast(0) + STAGE_FIT_MARK))
    val shown = column.map { checkNotNull(placed[it]) }
    layout(width, shown.sumOf { it.height } + gapPx * (shown.size - 1).coerceAtLeast(0)) {
        var y = 0
        var bottom = 0
        column.forEach { index ->
            val part = checkNotNull(placed[index])
            part.placeRelative(if (index == drawing) -bleedPx else 0, y)
            if (index == drawing) bottom = y + part.height
            y += part.height + gapPx
        }
        val inset = 12.dp.roundToPx()
        parts.indices.filter { parts[it].layoutId == PLAY }.forEach { index ->
            val row = checkNotNull(placed[index])
            row.placeRelative(inset - bleedPx, bottom - row.height - inset, zIndex = 1f)
        }
    }
}

private val courseSceneControls = setOf("slider", "numberInput", "toggle", "checkbox", "button", "select", "segmented")

private fun courseSceneSlot(root: JSONObject): Int? {
    if (root.optString("type") != "column") return null
    val children = root.optJSONArray("children") ?: return null
    val items = List(children.length(), children::getJSONObject)
    if (placesItsOwnParts(root, items)) return null
    val index = items.indices.singleOrNull { canvasSurfaceIds(items[it]).isNotEmpty() } ?: return null

    fun canvasOnly(node: JSONObject): Boolean {
        if (node.has("action")) return false
        if (node.getString("type") == "canvas") return true
        if (node.getString("type") !in setOf("column", "row", "box")) return false
        val nested = node.optJSONArray("children") ?: return false
        return (0 until nested.length()).all { canvasOnly(nested.getJSONObject(it)) }
    }

    val trailing = items.drop(index + 1)
    return index.takeIf {
        canvasOnly(items[index]) &&
            items.take(index).none { it.getString("type") in courseSceneControls } &&
            trailing.isNotEmpty() && trailing.all { it.getString("type") in courseSceneControls }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun CourseSceneSlots(
    modifier: Modifier, sceneSlot: Int, count: Int, gap: Dp,
    renderChild: @Composable (Int, Modifier) -> Unit,
) {
    BoxWithConstraints(modifier) {
        val density = LocalDensity.current
        val pair = maxWidth >= 640.dp && density.fontScale <= 1.3f &&
            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val panel = if (pair) Modifier.width(with(density) { ((constraints.maxWidth - gap.roundToPx()) / 2).toDp() })
            else Modifier.fillMaxWidth()
        FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) {
            if (sceneSlot > 0) {
                Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                    repeat(sceneSlot) { renderChild(it, Modifier) }
                }
            }
            Box(panel) { renderChild(sceneSlot, Modifier) }
            Column(panel, verticalArrangement = Arrangement.spacedBy(gap)) {
                for (index in sceneSlot + 1 until count) renderChild(index, Modifier)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class,ExperimentalMaterial3Api::class)
@Composable private fun NativeNode(node: JSONObject, state: JSONObject, parentEnabled: Boolean, imageVersion: Any?,
    imageLoader: suspend (String) -> Bitmap?, imageAvailable: suspend (String) -> Boolean, calendarHost: OwnedCalendarUiHost?, compact: Boolean, heading: String?, placement: Modifier = Modifier,
    secondaryButton: Boolean = false, namedByTitle: Boolean = false, courseSceneSlot: Int? = null, dialogueSplit: DialogueSplit? = null,
    dialogueTitle: String? = null, chatPreview: ChatPreview? = null, event: (String,Any?) -> Unit) {
    if(!ToolUiCatalog.visible(node,state)) return
    val type=node.getString("type")
    val definition=ToolUiCatalog.component(type)
    val enabled=parentEnabled && ToolUiCatalog.enabled(node,state)
    val text=node.optString("text")
    val style=node.optJSONObject("style")
    // The play row over the large stage picture has no label line (Stage A, AH5).
    if(LocalOverPicture.current && type == "text" && style?.optString("emphasis") == "label") return
    val tone=style?.optString("tone").orEmpty()
    val binding=node.optString("bind")
    // A card draws a background, so its padding is inside it. For other nodes, padding is outside.
    val outerPadding=if(type == "card") 0.dp else space(style?.optString("padding"))
    val modifier=nativeInteractions(node,enabled,event,nativeLayout(node,placement,compact || type in setOf("spacer","icon","emoji")).padding(outerPadding))
        .then(LocalNodeMark.current?.let { mark -> mark(node) } ?: Modifier).textPart(type)
    val gap=space(style?.optString("gap"),12)
    val action=node.optString("action")
    val children=node.optJSONArray("children")
    val group = type == "section" || type == "card"
    val secondary = if (children != null && group) secondaryButtons(children, state, enabled) else emptySet()
    // The only list under a shown title, and a choice with the same name as the title, take their name from that title.
    // So the page does not name one thing twice.
    val named = if (children != null && group && showsToolHeading(text, heading)) buildSet {
        val nodes = (0 until children.length()).map { children.getJSONObject(it) }
        nodes.indices.singleOrNull { nodes[it].getString("type") in ToolUiCatalog.recordTypes }?.let(::add)
        addAll(nodes.indices.filter { nodes[it].getString("type") in titledChoices && !showsToolHeading(text, nodes[it].optString("text")) })
    } else emptySet()
    val renderChildren: @Composable (IntRange) -> Unit = { range ->
        for (index in range) NativeNode(checkNotNull(children).getJSONObject(index),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,
            secondaryButton = index in secondary, namedByTitle = index in named, event=event)
    }
    val content: @Composable () -> Unit = { if (children != null) renderChildren(0 until children.length()) }
    if (LocalEmbeddedTool.current && type in ToolUiCatalog.modalTypes) {
        val scheme = MaterialTheme.colorScheme
        ToolRoleSurface(modifier, ToolRole(scheme.onSurface, scheme.surfaceContainerHigh, scheme.onSurface)) {
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(text, style = MaterialTheme.typography.titleMedium)
                content()
                TextButton(onClick = { event(node.getString("dismissAction"), null) }, enabled = enabled,
                    modifier = Modifier.heightIn(min = 48.dp)) { Text(miniAppString(R.string.tool_generated_dialog_close, text)) }
            }
        }
        return
    }
    when(definition.type) {
        "canvas" -> LocalToolCanvas.current?.let { render ->
            val ids = node.getJSONArray("surfaces")
            render(List(ids.length()) { ids.getString(it) }, text, modifier, enabled)
        } ?: Text(text, modifier)
        "appBar" -> TopAppBar(title={if (showsToolHeading(text, heading)) Text(text)},modifier=modifier,actions={content()})
        "bottomBar" -> BottomAppBar(modifier=modifier) {content()}
        "routeStack" -> NativeRouteStack(node, state, enabled, modifier, event) { route ->
            NativeNode(route,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event)
        }
        "dialog" -> AlertDialog(onDismissRequest={if(enabled)event(node.getString("dismissAction"),null)},title={Text(text)},
            text={Column(Modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                CompositionLocalProvider(LocalToolBackground provides MaterialTheme.colorScheme.surfaceContainerHigh, content = content)
            }},
            confirmButton={TextButton(onClick={event(node.getString("dismissAction"),null)},enabled=enabled) {Text(miniAppString(R.string.tool_generated_dialog_close, text))}})
        "bottomSheet" -> {
            val sheet = rememberModalBottomSheetState()
            val scope = rememberCoroutineScope()
            val dismiss = {if(enabled)event(node.getString("dismissAction"),null)}
            ModalBottomSheet(onDismissRequest=dismiss,sheetState=sheet,sheetGesturesEnabled=enabled,
                properties=ModalBottomSheetProperties(shouldDismissOnBackPress=false)) {
                SheetBackHandler(sheet,scope,canClose={enabled},close=dismiss)
                Column(modifier.heightIn(max=640.dp).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)) {
                    Text(text,style=MaterialTheme.typography.titleLarge)
                    content()
                    TextButton(onClick={event(node.getString("dismissAction"),null)},enabled=enabled) {Text(miniAppString(R.string.tool_generated_dialog_close, text))}
                }
            }
        }
        "transition" -> NativeTransition(node,state,modifier) {content()}
        "pager" -> NativePager(node,state,enabled,modifier,event) {page ->
            NativeNode(checkNotNull(children).getJSONObject(page),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event)
        }
        "theme" -> NativePreset(node.getString("preset"), node.optBoolean("dark")) {
            Column(modifier,verticalArrangement=verticalArrangement(style,gap),horizontalAlignment=alignment(style)) {
                // A split of the dialogue stage, and the preview of a chat card, are of the single column of the theme.
                if (dialogueSplit == null && chatPreview == null) content()
                else NativeNode(checkNotNull(children).getJSONObject(0),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,
                    dialogueSplit=dialogueSplit,dialogueTitle=dialogueTitle,chatPreview=chatPreview,event=event)
            }
        }
        // Motion animates its children as one group. A Box would draw them on top of each other.
        "motion" -> NativeMotion(node,state,modifier) {
            Column(verticalArrangement=verticalArrangement(style,gap),horizontalAlignment=alignment(style),content={content()})
        }
        "transform" -> NativeTransform(node,state,modifier) {content()}
        "stage" -> NativeStage(node,state,modifier) {leaf -> NativeNode(leaf,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event)}
        "column","form" -> TonedContainer(modifier, tone) { containerModifier ->
            val items = checkNotNull(children)
            val secondary = secondaryButtons(items, state, enabled)
            val renderChild: @Composable (Int, Modifier) -> Unit = { index, slot ->
                NativeNode(items.getJSONObject(index),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,
                    placement=slot,secondaryButton = index in secondary,event=event)
            }
            val weighted = type == "column" && (0 until items.length()).any { items.getJSONObject(it).optJSONObject("layout")?.has("weight") == true }
            val column: @Composable (Modifier) -> Unit = { position ->
                @Composable fun body(modifier: Modifier, useWeights: Boolean) =
                    Column(modifier,verticalArrangement=verticalArrangement(style,gap),horizontalAlignment=alignment(style)) {
                        if(type == "form" && showsToolHeading(text, heading)) Text(text,Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium)
                        repeat(items.length()) { index ->
                            val layout = items.getJSONObject(index).optJSONObject("layout")
                            var slot: Modifier=Modifier
                            if(type == "column") {
                                if(useWeights && layout?.has("weight") == true) slot=slot.weight(layout.getDouble("weight").toFloat())
                                if(layout?.has("align") == true) slot=slot.align(alignment(JSONObject().put("align",layout.getString("align"))))
                            }
                            renderChild(index, slot)
                        }
                    }
                // A weight shares a bounded height. In a scrolling screen the height is unbounded, and a weight would give its child 0 dp.
                if (weighted) BoxWithConstraints(position, propagateMinConstraints = true) { body(Modifier, constraints.hasBoundedHeight) }
                else body(position, false)
            }
            when {
                dialogueSplit != null -> DialogueColumns(containerModifier, dialogueSplit, dialogueTitle, gap, outerPadding, renderChild)
                chatPreview != null -> ChatPreviewColumn(items, chatPreview, state, renderChild) { node, slot ->
                    NativeNode(node,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,placement=slot,event=event)
                }
                courseSceneSlot == null -> column(containerModifier)
                else -> CourseSceneSlots(containerModifier, courseSceneSlot, items.length(), gap, renderChild)
            }
        }
        "box" -> Box(modifier,contentAlignment=boxAlignment(style?.optString("align"))) {
            repeat(checkNotNull(children).length()) {index ->
                val child=children.getJSONObject(index)
                val slot=child.optJSONObject("layout")?.optString("align")?.takeIf {it.isNotEmpty()}?.let {Modifier.align(boxAlignment(it))} ?: Modifier
                NativeNode(child,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,true,heading,placement=slot,event=event)
            }
        }
        "row","flowRow" -> CompositionLocalProvider(LocalAnswerSet provides answerSet(checkNotNull(children))) {
            val items = checkNotNull(children)
            val secondary = secondaryButtons(items, state, enabled)
            val flow: @Composable (Modifier) -> Unit = { flowModifier ->
                FlowRow(flowModifier,horizontalArrangement=horizontalArrangement(style,gap),verticalArrangement=Arrangement.spacedBy(gap)) {
                    repeat(items.length()) {index ->
                        NativeNode(items.getJSONObject(index),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,true,heading,
                            placement=Modifier.align(verticalAlignment(style?.optString("crossAlign"))),secondaryButton = index in secondary,event=event)
                    }
                }
            }
            if(type == "row" && !node.optBoolean("wrap",true)) {
                // A divider between row items is a vertical line across the row. The row draws it from the place of a thin spacer,
                // because items such as facts cannot report the intrinsic height that a full-height divider needs.
                val dividerX = remember(node) { mutableStateMapOf<Int, Float>() }
                val dividerColor = DividerDefaults.color
                val fixedRow: @Composable (Modifier) -> Unit = { rowModifier -> Row(rowModifier.drawBehind {
                    val thickness = DividerDefaults.Thickness.toPx()
                    dividerX.values.forEach { x -> drawLine(dividerColor, Offset(x + thickness / 2, 0f), Offset(x + thickness / 2, size.height), thickness) }
                },horizontalArrangement=horizontalArrangement(style,gap),verticalAlignment=verticalAlignment(style?.optString("crossAlign"))) {
                    // Over the stage picture the row takes the width of its parts, so the speed chip takes no weight.
                    val overPicture = LocalOverPicture.current
                    CompositionLocalProvider(LocalFixedRow provides true) { repeat(items.length()) {index ->
                        val child=items.getJSONObject(index); val layout=child.optJSONObject("layout")?.takeUnless { overPicture }
                        if (child.optString("type") == "divider") {
                            Spacer(Modifier.width(DividerDefaults.Thickness).onPlaced { dividerX[index] = it.positionInParent().x })
                            return@repeat
                        }
                        var slot: Modifier=Modifier
                        if(layout?.has("weight") == true) slot=slot.weight(layout.getDouble("weight").toFloat())
                        // Text without a weight shares the free width, so one long text cannot squeeze the next to one letter per line.
                        else if(child.optString("type") in rowTextTypes) slot=slot.weight(1f, fill = false)
                        if(layout?.has("align") == true) slot=slot.align(verticalAlignment(layout.getString("align")))
                        NativeNode(child,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,true,heading,placement=slot,
                            secondaryButton = index in secondary,event=event)
                    } }
                } }
                // A text beside buttons or checks wraps the parts of the row when its share is too narrow for a word (stage 1 report: "Walk" in one
                // letter on each line on a phone).
                val parts = remember(items) { List(items.length(), items::getJSONObject) }
                if (parts.any { sharesRow(it) } && parts.any { it.optString("type") in LABELED_PARTS }) BoxWithConstraints(modifier) {
                    if (rowSqueezesText(parts, maxWidth, gap)) flow(Modifier) else fixedRow(Modifier)
                } else fixedRow(modifier)
            } else if(type == "flowRow" && LocalTaskScreen.current && List(items.length(), items::getJSONObject).all { it.optString("type") == "button" }) {
                // The answers of a task have equal widths (fix round 1, L3): 2 or 3 answers stand in one row when each label fits on one line in
                // its share, and each other set, also each set in the wide panel, stands one answer in each row. Never a ragged wrap.
                val measurer = rememberTextMeasurer()
                val labelStyle = MaterialTheme.typography.labelLarge
                val density = LocalDensity.current
                val stacked = LocalTaskPanel.current
                BoxWithConstraints(modifier.fillMaxWidth()) {
                    val count = items.length()
                    val share = (maxWidth - gap * (count - 1)) / count
                    val oneRow = !stacked && count <= 3 && List(count) { items.getJSONObject(it).optString("text") }.all { label ->
                        with(density) { measurer.measure(label, labelStyle, maxLines = 1).size.width.toDp() } + ANSWER_SIDE * 2 <= share
                    }
                    if (oneRow) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                        CompositionLocalProvider(LocalAnswerRow provides true) { repeat(count) { index ->
                            NativeNode(items.getJSONObject(index),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,true,heading,
                                placement=Modifier.weight(1f),secondaryButton = index in secondary,event=event)
                        } }
                    } else Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(gap)) {
                        repeat(count) { index ->
                            NativeNode(items.getJSONObject(index),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,true,heading,
                                placement=Modifier.fillMaxWidth(),secondaryButton = index in secondary,event=event)
                        }
                    }
                }
            } else flow(modifier)
        }
        "grid" -> BoxWithConstraints(modifier) {
            val items = checkNotNull(children)
            val shortButtons = (0 until items.length()).all { index ->
                val child = items.getJSONObject(index)
                child.optString("type") == "button" && child.optString("text").length in 1..3 && !child.has("icon")
            }
            val scaledButtonWidth = if (shortButtons) 48 * LocalDensity.current.fontScale.coerceAtLeast(1f) else 0f
            // An explicit column count, for example a 3 by 3 board, keeps its columns while each cell keeps 80 dp.
            val minWidth = maxOf(scaledButtonWidth, node.optInt("minCellWidth", if (shortButtons) 48 else if (node.has("columns")) 80 else 144).toFloat())
            val fittingColumns = ((maxWidth.value + gap.value) / (minWidth + gap.value)).toInt().coerceAtLeast(1)
            val columns = minOf(node.optInt("columns", 2), fittingColumns)
            Column(verticalArrangement=Arrangement.spacedBy(gap)) {
                val count=items.length()
                for(start in 0 until count step columns) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(gap)) {
                    repeat(columns) {offset -> Box(Modifier.weight(1f)) {
                        if(start+offset < count) NativeNode(items.getJSONObject(start+offset),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event)
                    }}
                }
            }
        }
        "scroll" -> Column(modifier.heightIn(max=480.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(gap)) {content()}
        "facts" -> TonedContainer(modifier, tone) { containerModifier ->
            BoxWithConstraints(containerModifier) {
                val columns=if(maxWidth >= 480.dp) 2 else 1
                Column(verticalArrangement=Arrangement.spacedBy(gap)) {
                    if(showsToolHeading(text, heading)) Text(text,Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium)
                    val items=checkNotNull(children)
                    for(start in 0 until items.length() step columns) Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(gap)) {
                        repeat(columns) {offset -> Box(Modifier.weight(1f)) {if(start+offset < items.length()) NativeNode(items.getJSONObject(start+offset),state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event)}}
                    }
                }
            }
        }
        "timeline","listGroup" -> TonedContainer(modifier, tone) { containerModifier ->
            Column(containerModifier,verticalArrangement=Arrangement.spacedBy(if(type == "listGroup") 0.dp else gap)) {
                if(showsToolHeading(text, heading)) Text(text,Modifier.semantics {heading()},style=MaterialTheme.typography.titleMedium)
                var previousVisible: JSONObject? = null
                repeat(checkNotNull(children).length()) {index ->
                    val child = children.getJSONObject(index)
                    if (ToolUiCatalog.visible(child, state)) {
                        if (type == "listGroup" && previousVisible?.optString("type")?.let { it != "listItem" } == true) HorizontalDivider()
                        previousVisible = child
                    }
                    key(index) { NativeNode(child,state,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=event) }
                }
            }
        }
        "timelineItem" -> Row(modifier,verticalAlignment=Alignment.Top,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
            Column(horizontalAlignment=Alignment.CenterHorizontally) {
                Text(if(node.has("timeBind")) ToolUiCatalog.value(state,node.getString("timeBind")).toString() else node.optString("time"),style=MaterialTheme.typography.labelMedium)
                Box(Modifier.padding(top=8.dp).size(10.dp).background(MaterialTheme.colorScheme.primary,AlphaStyle.pill))
                Box(Modifier.width(2.dp).height(32.dp).background(MaterialTheme.colorScheme.outlineVariant))
            }
            val selection=if(action.isNotEmpty()) Modifier.clickable(enabled=enabled,role=Role.Button) {event(action,null)} else Modifier
            Column(selection.weight(1f).heightIn(min=48.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(ToolUiCatalog.display(node,state),style=MaterialTheme.typography.titleMedium)
                if(node.has("detail") || node.has("detailBind")) Text(if(node.has("detailBind")) ToolUiCatalog.value(state,node.getString("detailBind")).toString() else node.getString("detail"),color=toolInk("muted"))
            }
        }
        "fact" -> BoxWithConstraints(modifier) {
            val value=if(binding.isNotEmpty()) ToolUiCatalog.boundText(node,state) else ""
            if(maxWidth < 220.dp) Column(verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(text,style=MaterialTheme.typography.labelLarge,color=toolInk("muted"))
                Text(value,style=MaterialTheme.typography.bodyLarge)
            } else Row(horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                Text(text,Modifier.weight(1f),style=MaterialTheme.typography.labelLarge,color=toolInk("muted"))
                Text(value,Modifier.weight(1f),style=MaterialTheme.typography.bodyLarge,textAlign=TextAlign.End)
            }
        }
        "banner","emptyState" -> {
            val empty = type == "emptyState"
            val neutral = empty && tone in setOf("", "default", "muted")
            val explicitIcon = (0 until (children?.length() ?: 0)).any { index ->
                val child = checkNotNull(children).getJSONObject(index)
                child.getString("type") == "icon" && !child.has("action") && ToolUiCatalog.visible(child, state)
            }
            val ownIcon = node.optString("icon")
            val message: @Composable (Modifier) -> Unit = { box ->
                Column(box.padding(horizontal = if (neutral) 0.dp else 16.dp, vertical = if (empty) 20.dp else 16.dp),
                    horizontalAlignment = if (empty) Alignment.CenterHorizontally else Alignment.Start,
                    verticalArrangement = Arrangement.spacedBy(gap)) {
                    if (ownIcon.isNotEmpty()) IconBadge(ownIcon, if (neutral) MaterialTheme.colorScheme.primary else LocalContentColor.current, if (empty) 64.dp else 40.dp)
                    if (text.isNotBlank()) {
                        val titleStyle = MaterialTheme.typography.titleMedium.copy(textAlign = if (empty) TextAlign.Center else TextAlign.Start)
                        ToolStatusText(text, if (explicitIcon || ownIcon.isNotEmpty()) "" else tone, titleStyle, Modifier.semantics { heading() })
                    }
                    content()
                }
            }
            if (neutral) message(modifier)
            else ToolRoleSurface(modifier, MaterialTheme.colorScheme.toolRole(tone)) { message(Modifier.fillMaxWidth()) }
        }
        "section" -> Column(modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = alignment(style)) {
            if (showsToolHeading(text, heading)) Text(text, Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleLarge, color = toolInk(tone))
            content()
        }
        "card" -> if (factCard(node, tone)) {
            val (title, body) = List(2) { ToolUiCatalog.display(checkNotNull(children).getJSONObject(it), state) }
            NativeFact(modifier, title, body)
        } else {
          val hero = node.optString("variant") == "hero"
          val centered = style?.optString("align") == "center"
          val scheme = MaterialTheme.colorScheme
          // A hero card holds the main result in the palette's secondary container. The primary container is neon in some palettes.
          ToolRoleSurface(modifier, if (hero) ToolRole(scheme.secondary, scheme.secondaryContainer, scheme.onSecondaryContainer) else scheme.toolRole(tone)) {
           // Text in a centered card is centered too, so it lines up with a centered emoji or icon.
           CompositionLocalProvider(LocalCenteredContent provides (centered || LocalCenteredContent.current)) {
            // The card of the large stage picture has no padding, so the tint of the drawing reaches its edges (Stage A, AH3).
            val padding = if (hero && LocalStagePicture.current) 0.dp else space(style?.optString("padding"), if (hero) 20 else 16)
            Column(Modifier.padding(padding), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = alignment(style)) {
                val icon = node.optString("icon")
                val title = showsToolHeading(text, heading)
                val badge = if (tone in setOf("", "default", "muted")) MaterialTheme.colorScheme.primary else LocalContentColor.current
                // A card with an icon and no title of its own, such as the nodata card of a data form, shows the icon at the left of its first heading (stage 5 look).
                val besideHeading = icon.isNotEmpty() && !title && children?.optJSONObject(0)?.let {
                    it.optString("type") == "text" && it.optJSONObject("style")?.optString("emphasis") == "title"
                } == true
                if (icon.isNotEmpty() && !besideHeading || title) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (icon.isNotEmpty()) IconBadge(icon, badge)
                    if (title) Text(text, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                }
                val beside = if (hero && !centered && children != null) heroEmojiSide(children) else 0
                if (besideHeading) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        IconBadge(icon, badge)
                        Box(Modifier.weight(1f)) { renderChildren(0..0) }
                    }
                    renderChildren(1 until checkNotNull(children).length())
                } else if (beside > 1) BoxWithConstraints {
                    // A large emoji stands at the end of the texts that follow it. Below 300 dp it stays above them.
                    val wide = maxWidth >= 300.dp
                    Column(verticalArrangement = Arrangement.spacedBy(gap)) {
                        if (!wide) content() else {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap)) { renderChildren(1 until beside) }
                                renderChildren(0..0)
                            }
                            renderChildren(beside until checkNotNull(children).length())
                        }
                    }
                } else content()
            }
           }
          }
        }
        "listItem" -> Column(modifier) {
            val click = if (action.isNotEmpty()) Modifier.clickable(enabled = enabled, role = Role.Button) { event(action, null) } else Modifier
            Row(click.fillMaxWidth().heightIn(min = 48.dp).padding(vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                node.optString("icon").takeIf { it.isNotEmpty() }?.let { IconBadge(it, MaterialTheme.colorScheme.primary) }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gap), horizontalAlignment = alignment(style)) {
                    if (showsToolHeading(text, heading)) Text(text, style = MaterialTheme.typography.titleMedium, color = toolInk(tone))
                    content()
                }
            }
            HorizontalDivider()
        }
        "spacer" -> Spacer(modifier.size(node.optInt("size",12).dp))
        "text","metric","badge" -> {
            val label=ToolUiCatalog.display(node,state)
            val align=textAlignOf(style)
            if(type == "badge") {
                val role = MaterialTheme.colorScheme.toolRole(tone)
                Surface(modifier,shape=MaterialTheme.shapes.small,color=role.background,contentColor=role.foreground) {
                    val icon = node.optString("icon")
                    if (icon.isEmpty()) ToolStatusText(label, tone, MaterialTheme.typography.labelLarge.copy(textAlign = align), Modifier.padding(horizontal=10.dp,vertical=6.dp))
                    // An own icon replaces the tone glyph.
                    else Row(Modifier.padding(horizontal=10.dp,vertical=6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        ToolGlyph(icon, Modifier.size(16.dp))
                        Text(label, style = MaterialTheme.typography.labelLarge.copy(textAlign = align))
                    }
                }
            } else if(type == "text" && style?.optString("emphasis") == "task") {
                // The title of a task screen (stage B, B5) only marks the screen: the title of the screen above the picture shows the same text (fix round 1, L2).
            } else if(type == "metric" && node.has("bind")) Column(modifier,verticalArrangement=Arrangement.spacedBy(4.dp),
                horizontalAlignment = if (LocalCenteredContent.current && style?.has("align") != true) Alignment.CenterHorizontally else alignment(style)) {
                val icon = node.optString("icon")
                if (icon.isNotEmpty() || showsToolHeading(text, heading)) Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (icon.isNotEmpty()) ToolGlyph(icon, Modifier.size(18.dp), MaterialTheme.colorScheme.primary)
                    if (showsToolHeading(text, heading)) Text(text,style=MaterialTheme.typography.labelLarge,color=toolInk("muted"))
                }
                val value=ToolUiCatalog.boundText(node,state)
                // A short value, such as 56.7–76.3 or 10,000 steps, shrinks to fit one line instead of breaking between a number and its unit.
                // At a large font scale it can break between words. The line height follows the shrunk font, so no empty space stays.
                val compact = value.length <= COMPACT_METRIC_LENGTH
                val base=metricStyle(style)
                val metric=if (compact && base.lineHeight.isSp && base.fontSize.isSp) base.copy(lineHeight = (base.lineHeight.value / base.fontSize.value).em) else base
                Text(value,style=metric,color=toolInk(tone),textAlign=align,maxLines=if(compact) 2 else Int.MAX_VALUE,
                    overflow=TextOverflow.Ellipsis,autoSize=if(compact) WholeWordAutoSize(AlphaStyle.small.fontSize,base.fontSize,oneLineFirst=true) else null)
            } else if(node.has("bind") || showsToolHeading(text, heading)) {
                if(type == "text" && style?.optString("emphasis") == "source") Row(modifier,horizontalArrangement=Arrangement.spacedBy(4.dp),verticalAlignment=Alignment.CenterVertically) {
                    ToolGlyph("Link",Modifier.size(14.dp),toolInk(style?.optString("tone")))
                    NativeReadableText(node,label,enabled,Modifier,event)
                } else if(type == "text") NativeReadableText(node,label,enabled,modifier,event)
                else Text(label,modifier,style=textStyle(style),color=toolInk(style?.optString("tone")),textAlign=align)
            }
        }
        "calendar" -> {
            if(node.getString("capability")=="calendar.deleteAllOwned") {
                val snapshot by produceState<OwnedCalendarSnapshot?>(null,calendarHost,imageVersion) {value=null;value=calendarHost?.snapshot()}
                Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.tool_calendar_delete_all_title),style=MaterialTheme.typography.titleSmall)
                    if(snapshot==null)Text(stringResource(R.string.tool_calendar_open_snapshot))
                    snapshot?.let {selected ->
                        Text(stringResource(R.string.tool_calendar_snapshot, selected.entries.size))
                        if(selected.entries.isNotEmpty())Column(Modifier.fillMaxWidth().heightIn(max=240.dp).verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                            selected.entries.forEach {entry ->
                                val args=JSONObject(entry.details.toString()).put("version",1).put("eventRef",entry.eventRef)
                                Text(LocalContext.current.actionSummary(com.alpha.assistant.capabilities.CapabilityRequest("selected","calendar.deleteOwned",args)))
                            }
                        }
                        AlphaButton(onClick={calendarHost?.deleteAll(action,selected)},enabled=enabled,modifier=Modifier.fillMaxWidth().heightIn(min=48.dp)) {
                            Text(stringResource(R.string.tool_calendar_delete_all, selected.entries.size))
                        }
                    }
                }
            } else AlphaButton(onClick={event(action,null)},enabled=enabled,modifier=modifier.heightIn(min=48.dp)) {
                Text(LocalContext.current.actionSummary(com.alpha.assistant.capabilities.OwnedCalendarContract.request(node)))
            }
        }
        "medicine" -> AlphaButton(onClick={event(action,null)},enabled=enabled,modifier=modifier.heightIn(min=48.dp)) {
            Text(LocalContext.current.actionSummary(com.alpha.assistant.capabilities.MedicineContract.request(node)))
        }
        "navigation" -> AlphaButton(onClick={event(action,null)},enabled=enabled,modifier=modifier.heightIn(min=48.dp)) {
            Text(LocalContext.current.actionSummary(com.alpha.assistant.capabilities.NavigationContract.request(node)))
        }
        "button" -> {
            val label: @Composable () -> Unit = {
                if(node.has("icon")) {ToolGlyph(node.getString("icon"));Spacer(Modifier.width(8.dp))}
                // A narrow button shrinks its label, so a word such as "Down" does not break.
                Text(text,textAlign=TextAlign.Center,autoSize=WholeWordAutoSize(AlphaStyle.fitFloor,LocalTextStyle.current.fontSize))
            }
            val click={event(action,null)}
            val buttonModifier=modifier.heightIn(min=48.dp)
            val fallback = if (secondaryButton) "outlined" else "filled"
            // In a row of fixed widths, such as four direction buttons, the side padding of 24 dp left no room for a word in the bold
            // font of the style sheet: "Down" broke as "Dow/n" (device suite on Alpha 32).
            val padding = if (LocalAnswerRow.current) ANSWER_ROW_PADDING else if (LocalFixedRow.current) FIXED_ROW_PADDING else ButtonDefaults.ContentPadding
            val variant = node.optString("variant", fallback)
            val scheme = MaterialTheme.colorScheme
            // Answers keep their option shape and selection fill. Other actions use the shared button styles.
            if (LocalAnswerSet.current && variant == "tonal") OutlinedButton(click,buttonModifier,enabled=enabled,shape=OPTION_SHAPE,contentPadding=padding,
                border=BorderStroke(1.5.dp,scheme.outlineVariant),colors=ButtonDefaults.outlinedButtonColors(contentColor=scheme.onSurface)) {label()}
            else if (LocalAnswerSet.current) Button(click,buttonModifier,enabled=enabled,shape=OPTION_SHAPE,contentPadding=padding,
                colors=ButtonDefaults.buttonColors(scheme.primaryContainer,scheme.onPrimaryContainer)) {label()}
            else when(variant) {
                "outlined" -> AlphaButton(click,buttonModifier,enabled=enabled,contentPadding=padding, outlined = true) {label()}
                "text" -> TextButton(click,buttonModifier,enabled=enabled) {label()}
                "tonal" -> FilledTonalButton(click,buttonModifier,enabled=enabled,contentPadding=padding) {label()}
                // Over the stage picture the tonal container has the tint of the picture card, so the button takes the surface color (AH5).
                "tonalIcon" -> FilledTonalIconButton(click,modifier.size(48.dp).semantics {contentDescription=text},enabled=enabled,
                    colors=if(LocalOverPicture.current) IconButtonDefaults.filledTonalIconButtonColors(MaterialTheme.colorScheme.surface,MaterialTheme.colorScheme.onSurface)
                        else IconButtonDefaults.filledTonalIconButtonColors()) {ToolGlyph(node.getString("icon"))}
                "elevated" -> ElevatedButton(click,buttonModifier,enabled=enabled) {label()}
                "fab","extendedFab" -> if(enabled) {
                    if(node.getString("variant")=="fab") FloatingActionButton(click,modifier.semantics {contentDescription=text}) {ToolGlyph(node.getString("icon"))}
                    else ExtendedFloatingActionButton(click,buttonModifier) {label()}
                } else FilledTonalButton(click,buttonModifier,enabled=false) {label()}
                else -> AlphaButton(click,buttonModifier,enabled=enabled,contentPadding=padding) {label()}
            }
        }
        "actionChip" -> if(node.optString("variant")=="suggestion") SuggestionChip(onClick={event(action,null)},label={Text(text)},enabled=enabled,modifier=modifier.heightIn(min=48.dp))
            else AssistChip(onClick={event(action,null)},label={Text(text)},enabled=enabled,modifier=modifier.heightIn(min=48.dp))
        "icon" -> {
            val icon: @Composable () -> Unit = {ToolGlyph(node.getString("name"),Modifier.semantics {contentDescription=text},
                if(style?.has("tone") == true) toolInk(style.optString("tone")) else MaterialTheme.colorScheme.onSurfaceVariant)}
            if(action.isNotEmpty()) IconButton(onClick={event(action,null)},enabled=enabled,modifier=modifier.sizeIn(minWidth=48.dp,minHeight=48.dp)) {icon()}
            else Box(modifier) {icon()}
        }
        "toggle","checkbox" -> if(node.optString("variant") == "circle") {
            val checked=ToolUiCatalog.value(state,binding) as Boolean
            val scheme=MaterialTheme.colorScheme
            // A day of a week row: the label above a round check, as in habit trackers.
            Column(modifier.widthIn(min=48.dp).toggleable(checked,enabled=enabled,role=Role.Checkbox) {event(action,it)}.semantics {contentDescription=text},
                horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(4.dp)) {
                Text(text,Modifier.clearAndSetSemantics {},style=MaterialTheme.typography.labelMedium,maxLines=1)
                Box(Modifier.size(36.dp).clip(CircleShape).background(if(checked) scheme.primary else Color.Transparent)
                    .border(2.dp,if(checked) scheme.primary else scheme.outline,CircleShape),contentAlignment=Alignment.Center) {
                    if(checked) AlphaIcon(Glyph.Check,Modifier.size(20.dp),color=scheme.onPrimary)
                }
            }
        } else Row(modifier.heightIn(min=48.dp),verticalAlignment=Alignment.CenterVertically) {
            val checked=ToolUiCatalog.value(state,binding) as Boolean
            val label=Modifier.semantics {contentDescription=text}
            if(type == "toggle") Switch(checked,{event(action,it)},label,enabled=enabled)
            else Checkbox(checked,{event(action,it)},label,enabled=enabled)
            // The label wraps inside the free width but does not fill it, so a row keeps width for its other children.
            Text(text,Modifier.padding(start=10.dp).weight(1f, fill = false))
        }
        "chip" -> {
            val checked=ToolUiCatalog.value(state,binding) as Boolean
            val removeLabel = miniAppString(R.string.tool_generated_remove, text)
            val dismiss: (@Composable () -> Unit)?=node.optString("dismissAction").takeIf {it.isNotEmpty()}?.let {id -> {IconButton(onClick={event(id,null)},enabled=enabled,modifier=Modifier.size(48.dp)) {AlphaIcon(Glyph.Close,Modifier.semantics {contentDescription=removeLabel})}}}
            val leading: (@Composable () -> Unit)? = node.optString("icon").takeIf { it.isNotEmpty() }?.let { icon -> { ToolGlyph(icon, Modifier.size(18.dp)) } }
            if(node.optString("variant")=="input") InputChip(selected=checked,onClick={event(action,!checked)},label={Text(text)},leadingIcon=leading,trailingIcon=dismiss,enabled=enabled,modifier=modifier.heightIn(min=48.dp))
            else FilterChip(selected=checked,onClick={event(action,!checked)},label={Text(text)},leadingIcon=leading,trailingIcon=dismiss,enabled=enabled,modifier=modifier.heightIn(min=48.dp))
        }
        "rangeSlider" -> {
            val original=ToolUiCatalog.value(state,binding) as JSONArray;val (low,high)=ToolUiCatalog.bounds(node)
            var range by remember(original.toString(),binding) {mutableStateOf(original.getDouble(0)..original.getDouble(1))}
            Column(modifier) {
                Text("$text: ${nativeSliderText(node, range.start)} – ${nativeSliderText(node, range.endInclusive)}")
                SliderValueLabels(node, listOf(range.start, range.endInclusive), low, high)
                RangeSlider(value=((range.start-low)/(high-low)).toFloat().coerceIn(0f,1f)..((range.endInclusive-low)/(high-low)).toFloat().coerceIn(0f,1f),
                    onValueChange={range=nativeSliderValue(node,it.start)..nativeSliderValue(node,it.endInclusive)},enabled=enabled,modifier=Modifier.semantics {contentDescription=text})
                if (range.start!=original.getDouble(0) || range.endInclusive!=original.getDouble(1))
                    TextButton(onClick={event(action,JSONArray().put(range.start).put(range.endInclusive))},
                        modifier=Modifier.heightIn(min=48.dp),enabled=enabled) {Text(miniAppString(R.string.tool_generated_apply, text))}
            }
        }
        "dateRangeInput" -> NativeDateRange(node,state,enabled,modifier,event)
        "singleChoice","multiChoice","segmented","navigationBar","navigationRail","menu" -> NativeChoices(node,state,enabled,modifier,namedByTitle,event)
        "input","numberInput","search" -> NativeInput(node,state,enabled,modifier,event)
        "timeInput","dateInput" -> {
            val context=LocalContext.current
            val compactTimePicker=LocalConfiguration.current.screenHeightDp in 1..399
            val current=ToolUiCatalog.value(state,binding)
            val label=if(type == "timeInput") (current as Number).toInt().let {"%02d:%02d".format(java.util.Locale.ROOT,it/60,it%60)} else current.toString()
            AlphaButton(onClick={
                if(type == "timeInput") {
                    val minutes=(current as Number).toInt()
                    val theme=if(compactTimePicker) R.style.Theme_Alpha_CompactTimePicker else 0
                    val picker=TimePickerDialog(context,theme,{_,hour,minute -> event(action,hour*60+minute)},
                        minutes/60,minutes%60,android.text.format.DateFormat.is24HourFormat(context))
                    picker.show()
                    if(compactTimePicker) picker.window?.decorView?.allViews?.filterIsInstance<NumberPicker>()?.forEach { numberPicker ->
                        // Android reapplies the fade on layout. It lowers the contrast of enabled values.
                        numberPicker.isVerticalFadingEdgeEnabled = false
                        numberPicker.addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                            view.isVerticalFadingEdgeEnabled = false
                        }
                    }
                } else {
                    val date=LocalDate.parse(current.toString())
                    DatePickerDialog(context,{_,year,month,day -> event(action,LocalDate.of(year,month+1,day).toString())},date.year,date.monthValue-1,date.dayOfMonth).show()
                }
            },enabled=enabled,modifier=modifier.heightIn(min=48.dp), outlined = true) {NativeButtonIcon(node); Text("$text: $label")}
        }
        "slider" -> {
            val (low,high)=ToolUiCatalog.bounds(node)
            val original=(ToolUiCatalog.value(state,binding) as Number).toDouble()
            val editor = if (ToolUiCatalog.isLiveInput(node)) liveEditor(node, enabled) else null
            var draft by remember(original,binding) {mutableDoubleStateOf(original)}
            val value = (editor?.shown(original) as? Number)?.toDouble() ?: draft
            Column(modifier) {
                Text("$text: ${nativeSliderText(node, value)}")
                Slider(value=((value-low)/(high-low)).toFloat().coerceIn(0f,1f),onValueChange={ fraction ->
                    val next = nativeSliderValue(node,fraction)
                    if (editor == null) draft = next else editor.change(next)
                },onValueChangeFinished=editor?.takeIf { it.automatic }?.let { live -> { live.finish(explicit = false) } },
                    enabled=editor?.canEdit ?: enabled,modifier=Modifier.semantics {contentDescription=text})
                if (editor == null) {
                    if (value != original) TextButton(onClick={event(action,value)},modifier=Modifier.heightIn(min=48.dp),enabled=enabled) {
                        Text(miniAppString(R.string.tool_generated_apply, text))
                    }
                } else NativeLiveActions(editor, text, finishButton = false)
            }
        }
        "select","tabs" -> {
            val options=node.getJSONArray("options"); val selected=ToolUiCatalog.value(state,binding)
            // A tab row shows its options instead of its name, and so does a select that the title above names.
            // The name stays for screen readers.
            val unlabeled=type == "tabs" || namedByTitle
            Column(if(unlabeled) modifier.semantics {contentDescription=text} else modifier,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(!unlabeled) Text(text,style=MaterialTheme.typography.labelLarge)
                if(type == "tabs") ScrollableTabRow(
                    selectedTabIndex=(0 until options.length()).first {scalarEqual(selected,options.getJSONObject(it).get("value"))},
                    modifier=Modifier.fillMaxWidth(),edgePadding=0.dp) {
                    repeat(options.length()) {index -> val option=options.getJSONObject(index); val value=option.get("value")
                        Tab(selected=scalarEqual(selected,value),onClick={event(action,value)},text={Text(option.getString("text"))},enabled=enabled,
                            modifier=Modifier.heightIn(min=48.dp).semantics(mergeDescendants=true) {contentDescription=option.getString("text");role=Role.Tab;this.selected=scalarEqual(selected,value)})
                    }
                } else {
                    var expanded by remember {mutableStateOf(false)}
                    Box {
                        AlphaButton(onClick={expanded=true},enabled=enabled,modifier=Modifier.heightIn(min=48.dp), outlined = true) {
                            val option=(0 until options.length()).map {options.getJSONObject(it)}.first {scalarEqual(it.get("value"),selected)}
                            NativeButtonIcon(node)
                            Text(option.getString("text"))
                        }
                        DropdownMenu(expanded && enabled,onDismissRequest={expanded=false}) {
                            repeat(options.length()) {index -> val option=options.getJSONObject(index)
                                DropdownMenuItem(text={Text(option.getString("text"))},onClick={expanded=false; event(action,option.get("value"))},
                                    modifier=Modifier.heightIn(min=48.dp))
                            }
                        }
                    }
                }
            }
        }
        "list","table","groupedList","lazyList","lazyGrid" -> NativeRecords(node,state,enabled,modifier,heading,namedByTitle,event=event) {template,row,dispatch ->
            NativeNode(template,row,enabled,imageVersion,imageLoader,imageAvailable,calendarHost,false,heading,event=dispatch)
        }
        "progress","progressRing" -> {
            val (low,high)=ToolUiCatalog.bounds(node)
            val progress=if(binding.isNotEmpty()) (((ToolUiCatalog.value(state,binding) as Number).toDouble()-low)/(high-low)).toFloat().coerceIn(0f,1f) else 0f
            val amount=if(binding.isNotEmpty()) ToolUiCatalog.boundText(node,state) else ""
            if(ToolUiCatalog.holdsChildren(node)) Column(modifier.fillMaxWidth(),horizontalAlignment=Alignment.CenterHorizontally,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                CompositionLocalProvider(LocalCenteredContent provides true) {
                    if(type == "progressRing") NativeRing(progress,text,amount,content) else NativeLevel(progress,text,amount,content)
                }
                // The frame already announces the label, so the caption is visible only.
                if(showsToolHeading(text, heading)) Text(text,Modifier.clearAndSetSemantics {},style=MaterialTheme.typography.titleMedium,color=toolInk("muted"))
            } else if(node.optString("variant") == "dots") Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
                Text(ToolUiCatalog.display(node,state))
                val filled=(ToolUiCatalog.value(state,binding) as Number).toInt()
                // A dot is 20 dp. In a narrow row, all dots shrink by the same amount, so every step stays visible.
                Row(Modifier.fillMaxWidth().semantics {contentDescription=text; stateDescription=amount},horizontalArrangement=Arrangement.spacedBy(8.dp)) {
                    repeat(high.toInt()) {index ->
                        Box(Modifier.weight(1f, fill = false).widthIn(max = 20.dp).aspectRatio(1f).clip(CircleShape)
                            .background(if(index < filled) MaterialTheme.colorScheme.primary else progressTrack(MaterialTheme.colorScheme.surfaceContainerHighest)))
                    }
                }
            } else Column(modifier,verticalArrangement=Arrangement.spacedBy(6.dp)) {
                Text(ToolUiCatalog.display(node,state))
                if(node.optBoolean("indeterminate")) {
                    if(type == "progress") LinearProgressIndicator(modifier=Modifier.fillMaxWidth().height(10.dp).semantics {contentDescription=text},
                        trackColor=progressTrack(ProgressIndicatorDefaults.linearTrackColor))
                    else CircularProgressIndicator(modifier=Modifier.size(56.dp).semantics {contentDescription=text})
                } else if(type == "progress") LinearProgressIndicator(progress={progress},modifier=Modifier.fillMaxWidth().height(10.dp).semantics {contentDescription=text},
                    trackColor=progressTrack(ProgressIndicatorDefaults.linearTrackColor))
                else CircularProgressIndicator(progress={progress},modifier=Modifier.size(56.dp).semantics {contentDescription=text},
                    trackColor=progressTrack(ProgressIndicatorDefaults.circularDeterminateTrackColor))
            }
        }
        "timer" -> if (node.has("foreground")) {
            val timer = remember(node) { com.alpha.assistant.timer.ForegroundTimerSpec.parse(node) }
            com.alpha.assistant.timer.ForegroundTimerUi(text, timer, enabled, LocalForegroundTimer.current, modifier)
        } else NativeTimer(node, state, modifier)
        "chart" -> NativeChart(node,state,enabled,modifier,heading,event)
        "plot" -> NativePlot(node,modifier,heading)
        "video" -> NativeVideo(node, state, enabled, modifier)
        "image" -> {
            val handle = when {
                node.has("assetSlot") -> "slot:" + node.getString("assetSlot")
                binding.isNotEmpty() -> ToolUiCatalog.value(state,binding).toString()
                else -> node.getString("resourceId")
            }
            val loader by rememberUpdatedState(imageLoader)
            val available by rememberUpdatedState(imageAvailable)
            val lifecycle=LocalLifecycleOwner.current.lifecycle
            val vectors = LocalVectorPictures.current
            val vector = remember(handle,imageVersion,vectors) { vectors(handle) }
            if(vector != null) StoredPictureFrame(modifier,vector.width,vector.height) { VectorPictureView(vector,text,it) }
            else key(handle,imageVersion,lifecycle) {
                val image by produceState<Bitmap?>(null) {
                    observeNativeImage(lifecycle,available={available(handle)},load={loader(handle)},display={value=it})
                }
                if(image == null) Surface(modifier.height(160.dp),color=MaterialTheme.colorScheme.surfaceVariant) {
                    Box(contentAlignment=Alignment.Center) {Text(miniAppString(R.string.tool_image_unavailable, text),Modifier.padding(16.dp))}
                } else if(node.optString("fit") == "width") {
                    val bitmap = checkNotNull(image)
                    StoredPictureFrame(modifier,bitmap.width,bitmap.height) { Image(bitmap.asImageBitmap(),text,it,contentScale=ContentScale.Fit) }
                } else Image(checkNotNull(image).asImageBitmap(),text,modifier.heightIn(min=80.dp,max=280.dp),contentScale=if(node.optString("fit") == "crop") ContentScale.Crop else ContentScale.Fit)
            }
        }
        "emoji" -> {
            val value=if(binding.isNotEmpty()) ToolUiCatalog.value(state,binding).toString() else node.optString("value")
            // An empty value, or one that the fonts cannot draw as one glyph, leaves the tile empty instead of drawing a box.
            val glyph=remember(value) { value.takeIf { it.isNotEmpty() && android.graphics.Paint().hasGlyph(it) } }
            val size=node.optString("size")
            val tile=when(size) {"small" -> 40.dp; "large" -> 112.dp; else -> 64.dp}
            // A large emoji is an illustration. Smaller ones, and a large one with nothing to draw, sit on a tile like an icon badge.
            val back=if(size == "large" && glyph != null) Modifier else Modifier.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh)
            Box(modifier.size(tile).then(back).clearAndSetSemantics {contentDescription=text},contentAlignment=Alignment.Center) {
                if(glyph != null) Text(glyph,fontSize=with(LocalDensity.current) {(tile*0.6f).toSp()},maxLines=1)
            }
        }
        "divider" -> HorizontalDivider(modifier)
        "skeleton","spinner" -> {
            val loading = text.ifEmpty { stringResource(R.string.tool_loading) }
            if(type == "skeleton") Box(modifier.height(24.dp).background(MaterialTheme.colorScheme.surfaceVariant,MaterialTheme.shapes.small).semantics {contentDescription=loading})
            else Box(modifier) {CircularProgressIndicator(modifier=Modifier.size(32.dp).semantics {contentDescription=loading})}
        }
        "snackbar" -> Snackbar(
            modifier = modifier,
            actionOnNewLine = action.isNotEmpty(),
            action = if (action.isNotEmpty()) {{
                TextButton(
                    onClick = { event(action, null) },
                    enabled = enabled,
                    colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionContentColor),
                ) { Text(stringResource(R.string.tool_dismiss)) }
            }} else null,
        ) { Text(text) }
    }
}

@Composable private fun NativeVideo(node: JSONObject, state: JSONObject, enabled: Boolean, modifier: Modifier) {
    val title = node.getString("text")
    val video = LocalVideoUi.current
    val handle = ToolUiCatalog.value(state, node.getString("bind")) as String
    val action = node.getString("action")
    val canPlay = remember(node, state, video, enabled) {
        enabled && video != null && runCatching { ToolUiCatalog.validateVideoAction(video.root, action, handle, state) }.isSuccess
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        if (video == null) {
            Text(stringResource(R.string.tool_video_open_app), style = MaterialTheme.typography.bodySmall)
        } else if (!enabled) {
            Text(stringResource(R.string.tool_video_unavailable), style = MaterialTheme.typography.bodySmall)
        } else if (handle.isEmpty()) {
            Text(stringResource(R.string.tool_video_no_selection), style = MaterialTheme.typography.bodySmall)
        } else if (canPlay) {
            val host = video.host
            val control = remember(host, action, handle) { NativeVideoControl(action, handle) }
            key(control) {
                var surfaceLease by remember { mutableStateOf<NativeVideoSurfaceLease?>(null) }
                var inWindow by remember { mutableStateOf(false) }
                val surfaceHost = remember {
                    object : NativeVideoSurfaceHost {
                        override fun onSurfaceAvailable(lease: NativeVideoSurfaceLease) {
                            surfaceLease = lease
                            host.onSurfaceAvailable(control, lease)
                        }
                        override fun onSurfaceLost(lease: NativeVideoSurfaceLease) {
                            surfaceLease = null
                            host.onSurfaceLost(control, lease)
                        }
                    }
                }
                val active = inWindow && LocalMiniAppLiveAllowed.current
                val status = surfaceLease?.let { host.status(control, it) } ?: NativeVideoStatus.Preparing
                NativeVideoSurface(surfaceHost, active, status,
                    Modifier.fillMaxWidth().heightIn(min = 96.dp, max = 240.dp).aspectRatio(16f / 9f)
                        .onGloballyPositioned { inWindow = !it.boundsInWindow().isEmpty })
                val ready = status == NativeVideoStatus.Idle || status == NativeVideoStatus.Failed
                AlphaButton(onClick = {
                    val current = surfaceLease
                    if (active && current?.isCurrent == true && video.allowAction()) host.play(control, current)
                }, enabled = active && ready && surfaceLease != null, modifier = Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)) {
                    Text(stringResource(R.string.tool_video_play, title))
                }
            }
        }
    }
}

@Composable private fun NativeTimer(node: JSONObject, state: JSONObject, modifier: Modifier) {
    val timer = remember(node, state) { ToolUiCatalog.timerBinding(node, state) }
    val clock = checkNotNull(LocalTimerClock.current)
    var inWindow by remember { mutableStateOf(false) }
    val active = inWindow && LocalMiniAppLiveAllowed.current && timer != null && timer.timestampMillis != 0L
    DisposableEffect(clock, active) {
        if (active) clock.visibleTimers++
        onDispose { if (active) clock.visibleTimers-- }
    }
    var lastShownMillis by remember(timer) { mutableLongStateOf(System.currentTimeMillis()) }
    val now = if (active) clock.nowMillis else lastShownMillis
    SideEffect { lastShownMillis = now }
    val seconds = timer?.secondsAt(now)
    val duration = seconds?.let {
        val days = it / 86_400
        val hours = it / 3600 % 24
        val minutes = it / 60 % 60
        val remainder = it % 60
        if (days > 0) miniAppString(R.string.tool_timer_clock_days, days, hours, minutes, remainder)
            else stringResource(R.string.tool_timer_clock, hours, minutes, remainder)
    }
    val note = when {
        timer == null -> miniAppString(R.string.tool_timer_unavailable)
        seconds == null -> miniAppString(R.string.tool_timer_idle)
        timer.countdown && seconds == 0L -> miniAppString(R.string.tool_timer_expired)
        else -> null
    }
    val status = note ?: miniAppString(if (checkNotNull(timer).countdown) R.string.tool_timer_remaining else R.string.tool_timer_elapsed,
        checkNotNull(duration))
    val style = node.optJSONObject("style")
    TimerDisplay(node.getString("text"), duration, note, stringResource(R.string.tool_timer_value, node.getString("text"), status),
        modifier.onGloballyPositioned { inWindow = !it.boundsInWindow().isEmpty }, style?.optString("tone"), alignment(style))
}

/** The text style of the clock of a timer: the display emphasis, which is the title size of the style sheet. */
private val CLOCK_STYLE = JSONObject().put("emphasis", "display")

/** A timer shows its label, a large clock, and a short status. Assistive technology reads the whole state as one sentence. */
@Composable internal fun TimerDisplay(label: String, clock: String?, status: String?, spoken: String, modifier: Modifier = Modifier,
    tone: String? = null, align: Alignment.Horizontal = Alignment.Start) {
    Column(modifier.semantics(mergeDescendants = true) { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(2.dp), horizontalAlignment = align) {
        if (label.isNotBlank()) Text(label, style = MaterialTheme.typography.labelLarge, color = toolInk("muted"))
        // The clock has the title size: a plain metric has the heading size, and the clock was then hardly larger than its label.
        if (clock != null) Text(clock, style = metricStyle(CLOCK_STYLE), color = toolInk(tone), maxLines = 1)
        if (status != null) Text(status, style = MaterialTheme.typography.bodyMedium, color = toolInk("muted"))
    }
}

/** Cache pixels only while resumed. Access metadata is checked each second without decoding again. */
internal suspend fun observeNativeImage(lifecycle: Lifecycle, available: suspend () -> Boolean,
    load: suspend () -> Bitmap?, display: (Bitmap?) -> Unit) {
    lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
        var image: Bitmap?=null
        var attempted=false
        display(null)
        try {
            while(true) {
                if(!available()) {image=null; attempted=false; display(null)}
                else if(!attempted) {
                    attempted=true
                    val decoded=load()
                    currentCoroutineContext().ensureActive()
                    val stillAvailable=available()
                    attempted=stillAvailable
                    image=if(stillAvailable) decoded else null
                    display(image)
                }
                delay(1000)
            }
        } finally {display(null)}
    }
}
/** Native sliders use unit fractions. Keep declared endpoints and snapped state in Double precision. */
internal fun nativeSliderValue(node:JSONObject,fraction:Float):Double {
    val (low,high)=ToolUiCatalog.bounds(node)
    if(fraction <= 0f)return low
    if(fraction >= 1f)return high
    val proposed=low+fraction.toDouble()*(high-low)
    return (if(node.has("step")) low+round((proposed-low)/node.getDouble("step"))*node.getDouble("step") else proposed).coerceIn(low,high)
}

/** The shown number of a slider value: with a step, the decimals of the step and the bounds, which each value it sends has; else at most 2. */
internal fun nativeSliderText(node: JSONObject, value: Double): String {
    val decimals = if (node.has("step")) ToolUiCatalog.bounds(node).toList().plus(node.getDouble("step"))
        .maxOf { BigDecimal.valueOf(it).stripTrailingZeros().scale() }.coerceAtLeast(0) else 2
    return BigDecimal.valueOf(value).setScale(decimals, java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString()
}

internal fun nativeNumberStep(node: JSONObject, current: Double?, increase: Boolean): Double? {
    if (!node.has("step") || current == null) return null
    val (low, high) = ToolUiCatalog.bounds(node)
    if (current !in low..high) return null
    val step = node.getDouble("step")
    // The validated values fit in a Double. Decimal arithmetic avoids drift between steps.
    val delta = BigDecimal.valueOf(if (increase) step else -step)
    val adjusted = BigDecimal.valueOf(current).add(delta)
        .coerceIn(BigDecimal.valueOf(low), BigDecimal.valueOf(high)).toDouble()
    return adjusted.takeIf { it != current }
}

private fun scalarEqual(a: Any,b: Any) = if(a is Number && b is Number) a.toDouble() == b.toDouble() else a == b

private class NativeLiveEditor(private val ui: NativeLiveUi, val draft: NativeLiveDraft,
    private val action: String, private val row: String?, private val enabled: Boolean) {
    val canEdit get() = enabled && ui.access.available && !draft.finishing
    val automatic get() = ui.adapter?.channel != null
    val unavailable get() = ui.adapter == null || !ui.adapter.active
    /** A control on the dialogue stage with no live host and no edit: a stream preview, or the live app before its first snapshot. */
    val stagePreview get() = ui.stage && unavailable && draft.status == null
    fun shown(original: Any) = draft.shown(original, ui.adapter?.record?.stateVersion)
    fun change(value: Any) {
        if (canEdit) draft.edit(value, action, row, ui, finish = false)
    }
    fun finish(explicit: Boolean) {
        if (canEdit && (draft.open || explicit && draft.status == NativeLiveStatus.Unsaved)) {
            draft.value?.let { draft.edit(it, action, row, ui, finish = true) }
        }
    }
}

@Composable private fun liveEditor(node: JSONObject, enabled: Boolean): NativeLiveEditor {
    val ui = checkNotNull(LocalLiveUi.current)
    val row = LocalLiveRow.current
    val action = node.getString("action")
    val scope = rememberCoroutineScope()
    val draft = remember(ui.adapter?.identity, action, row, node.getString("bind")) { NativeLiveDraft(ui.edits, scope) }
    DisposableEffect(draft, enabled) {
        onDispose { if (draft.open) ui.edits.interrupt(ui.adapter?.channel) }
    }
    return NativeLiveEditor(ui, draft, action, row, enabled)
}

@Composable private fun NativeLiveMessage(resource: Int) {
    Text(miniAppString(resource), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        color = toolInk(if (resource == R.string.tool_live_input_pending) "muted" else "warning"),
        style = MaterialTheme.typography.bodyMedium)
}

@Composable private fun NativeLiveActions(editor: NativeLiveEditor, label: String, finishButton: Boolean) {
    // The stage shows no input note and no Apply for a preview, so the screen does not jump when the live app comes (plan "one scene", decision 22).
    if (editor.stagePreview) return
    when (editor.draft.status) {
        NativeLiveStatus.Pending -> NativeLiveMessage(R.string.tool_live_input_pending)
        NativeLiveStatus.Unsaved -> NativeLiveMessage(R.string.tool_live_input_unsaved)
        null -> if (editor.unavailable) NativeLiveMessage(R.string.tool_live_input_unavailable)
    }
    val apply = !editor.automatic || editor.draft.status == NativeLiveStatus.Unsaved
    if (apply || finishButton && editor.draft.open) {
        TextButton(onClick = { editor.finish(explicit = true) }, modifier = Modifier.heightIn(min = 48.dp),
            enabled = editor.canEdit && (editor.draft.open || editor.draft.status == NativeLiveStatus.Unsaved)) {
            Text(miniAppString(if (apply) R.string.tool_generated_apply else R.string.tool_live_input_finish, label))
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable private fun NativeInput(node: JSONObject, state: JSONObject, enabled: Boolean, modifier: Modifier, event: (String,Any?) -> Unit) {
    val binding=node.getString("bind"); val original=ToolUiCatalog.value(state,binding)
    val numeric=node.getString("type") == "numberInput"
    val search=node.getString("type") == "search"
    val keyboard=if(numeric) KeyboardType.Decimal else when(node.optString("keyboard")) {"email" -> KeyboardType.Email; "uri" -> KeyboardType.Uri; "phone" -> KeyboardType.Phone; "number" -> KeyboardType.Number; "password" -> KeyboardType.Password; else -> KeyboardType.Text}
    val ime=when(node.optString("imeAction",if(search) "search" else "done")) {"next" -> ImeAction.Next; "search" -> ImeAction.Search; else -> ImeAction.Done}
    val editor = if (ToolUiCatalog.isLiveInput(node)) liveEditor(node, enabled) else null
    var ordinaryDraft by remember(original,binding) {mutableStateOf(original.toString())}
    val draft = editor?.shown(original)?.toString() ?: ordinaryDraft
    val payload=if(numeric) draft.toDoubleOrNull() else draft
    val valid=editor != null || runCatching {ToolUiCatalog.validateAction(node,node.getString("action"),payload,state)}.isSuccess
    val changed=if(numeric) payload != (original as Number).toDouble() else payload != original
    val apply={if(enabled && valid && (changed || search)) event(node.getString("action"),payload)}
    val keyboardActions = if (editor == null) KeyboardActions(onDone = { apply() }, onSearch = { apply() })
        else KeyboardActions(
            onDone = { editor.finish(explicit = true); defaultKeyboardAction(ImeAction.Done) },
            onNext = { editor.finish(explicit = true); defaultKeyboardAction(ImeAction.Next) },
            onSearch = { editor.finish(explicit = true); defaultKeyboardAction(ImeAction.Search) },
        )
    val label = node.getString("text")
    // Apply shows only for an unsaved edit, so a form of unchanged fields has no disabled buttons.
    @Composable fun ApplyDraft() {
        if (!changed && !search) return
        TextButton(onClick = apply, modifier = Modifier.heightIn(min = 48.dp), enabled = enabled && valid && (changed || search)) {
            Text(miniAppString(if (search) R.string.tool_generated_search else R.string.tool_generated_apply, label))
        }
    }
    val field: @Composable (Modifier) -> Unit = { fieldModifier ->
        AlphaField(draft,{if(it.length <= if(numeric) 40 else node.optInt("maxLength",2048)) {
                if (editor == null) ordinaryDraft = it else editor.change(it)
            }},
            enabled=editor?.canEdit ?: enabled,label={Text(label)},modifier=fieldModifier,
            leadingIcon=node.optString("icon").takeIf { it.isNotEmpty() }?.let { icon -> { ToolGlyph(icon, Modifier.size(20.dp)) } },singleLine=numeric || node.optInt("maxLines",if(search) 1 else 8) == 1,maxLines=if(numeric) 1 else node.optInt("maxLines",if(search) 1 else 8),
            visualTransformation=if(node.optString("keyboard") == "password") PasswordVisualTransformation() else VisualTransformation.None,
            isError=draft.isNotEmpty() && !valid,keyboardOptions=KeyboardOptions(keyboardType=keyboard,imeAction=ime),
            keyboardActions=keyboardActions)
    }
    Column(modifier) {
        if (numeric && node.has("step")) {
            val current = payload as? Double
            @Composable fun StepButton(increase: Boolean) {
                val description = miniAppString(if (increase) R.string.tool_number_increase else R.string.tool_number_decrease, label)
                val next = nativeNumberStep(node, current, increase)
                FilledTonalIconButton(onClick = {
                    nativeNumberStep(node, ordinaryDraft.toDoubleOrNull(), increase)?.let {
                        val adjusted = BigDecimal.valueOf(it).stripTrailingZeros()
                        ordinaryDraft = adjusted.toPlainString().takeIf { value -> value.length <= 40 } ?: adjusted.toString()
                    }
                }, enabled = enabled && next != null,
                    modifier = Modifier.size(48.dp).semantics { contentDescription = description }) {
                    if (increase) AlphaIcon(Glyph.Plus, color = LocalContentColor.current)
                    else HorizontalDivider(Modifier.width(16.dp), thickness = 2.dp, color = LocalContentColor.current)
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                // A half-width cell still fits the field and both buttons on one line.
                val inline = maxWidth >= 168.dp && LocalDensity.current.fontScale < 1.5f
                // Leave room for the two 48 dp buttons and the gaps before measuring the field.
                val fieldSize = if (inline) Modifier.width(maxWidth - 110.dp) else Modifier.fillMaxWidth()
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp),
                    maxItemsInEachRow = if (inline) 3 else Int.MAX_VALUE) {
                    field(fieldSize.align(Alignment.CenterVertically))
                    StepButton(increase = false)
                    StepButton(increase = true)
                    ApplyDraft()
                }
            }
        } else {
            field(Modifier.fillMaxWidth())
            if (editor == null) ApplyDraft() else NativeLiveActions(editor, label, finishButton = true)
        }
    }
}
private data class NativeRecordEntry(val key: String,val group: String? = null,val record: JSONObject? = null,val divider: Boolean = false)
@OptIn(ExperimentalFoundationApi::class)
@Composable private fun NativeRecords(node: JSONObject, state: JSONObject, enabled: Boolean, modifier: Modifier, heading: String?, namedByTitle: Boolean,
    event: (String,Any?) -> Unit, renderTemplate: @Composable (JSONObject,JSONObject,(String,Any?) -> Unit) -> Unit) {
    val rows=ToolUiCatalog.records(node,state); val type=node.getString("type")
    val columns=if(type == "lazyGrid") null else node.optJSONArray("columns"); val action=node.optString("action")
    val selected=if(node.has("selectedKeyBind")) ToolUiCatalog.value(state,node.getString("selectedKeyBind")) as String else ""
    val dividerRows = type != "lazyGrid" && !node.has("rowTemplate")
    val entries=if(type == "table") emptyList() else buildList {
        val groups=(0 until rows.length()).map {rows.getJSONObject(it)}.groupBy {if(node.has("groupBy")) ToolUiCatalog.value(it,node.getString("groupBy")).toString() else ""}
        groups.forEach {(group,records) ->
            if(node.has("groupBy")) add(NativeRecordEntry("group:$group",group=group))
            records.forEachIndexed { index, record ->
                add(NativeRecordEntry("row:${ToolUiCatalog.stableKey(record)}", record = record,
                    divider = dividerRows && index < records.lastIndex))
            }
        }
    }
    val reorder = node.optJSONObject("reorder")
    val reorderTracker = reorder?.let { remember(it.getString("action")) { NativeRecordReorder() } }
    val eligibleKeys = if (reorder == null) emptyList() else entries.mapNotNull { entry ->
        entry.record?.takeIf { ToolUiCatalog.rowReorderAvailable(reorder, it) }?.let(ToolUiCatalog::stableKey)
    }
    val rowContent: @Composable (NativeRecordEntry) -> Unit = {entry ->
        if(entry.group != null) Text(entry.group,Modifier.padding(top=8.dp).semantics {heading()},style=MaterialTheme.typography.titleMedium)
        else entry.record?.let {record ->
            val selection=if(node.has("selectedKeyBind")) Modifier.semantics {this.selected=selected == ToolUiCatalog.stableKey(record)} else Modifier
            Column(Modifier.fillMaxWidth()) {
                Box(selection.fillMaxWidth()) {
                    if (reorder != null && reorderTracker != null && ToolUiCatalog.rowReorderVisible(reorder, record)) {
                        NativeReorderRow(reorder, record, enabled, eligibleKeys, reorderTracker, event) {
                            NativeRecordRow(node, record, columns, enabled, event, renderTemplate)
                        }
                    } else NativeRecordRow(node, record, columns, enabled, event, renderTemplate)
                }
                if (entry.divider) HorizontalDivider()
            }
        }
    }
    val name=node.getString("text")
    // A list named by the title above it keeps its name for screen readers only.
    Column(if(namedByTitle) modifier.semantics {contentDescription=name} else modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(!namedByTitle && showsToolHeading(name, heading)) Text(name,style=MaterialTheme.typography.titleMedium,modifier=Modifier.semantics {heading()})
        // A streamed frame gets its rows later, such as the frame of a searched form (move A), so it shows no empty-list text.
        if(rows.length() == 0 && !LocalStageStream.current) Text(node.optString("emptyText",miniAppString(R.string.tool_records_empty)),
            Modifier.padding(vertical = 12.dp), color = toolInk("muted"))
        if(type == "table" && node.optString("variant") == "compare") NativeCompare(node,checkNotNull(columns),rows,selected,enabled,event)
        else if(type == "table") BoxWithConstraints {
            val count=checkNotNull(columns).length()
            // The preview of a chat card shows whole rows and a line with the count of the others (C3).
            val preview=LocalChatPreview.current
            val records=(0 until rows.length()).map {rows.getJSONObject(it)}.let {if(preview) it.take(PREVIEW_ROWS) else it}
            val fields=(0 until count).map {columns.getJSONObject(it).getString("field")}
            // A column where each cell starts with a number aligns to the right, and its head too.
            val numeric=fields.map {field -> records.isNotEmpty() && records.all {leadingNumber(ToolUiCatalog.value(it,field).toString()) != null}}
            // The marked row and its marked cell (block 2 plan, D8). With visibleRows, more rows scroll inside the box, so the page does not scroll.
            val markColumn=node.optString("markColumn")
            // A compact width shows at most 6 rows, so a data form at its caps leaves its card above the strip (controller ruling, stage 5).
            val shownRows=node.optInt("visibleRows").let {if(LocalConfiguration.current.smallestScreenWidthDp < DIALOGUE_WIDE_DP) minOf(it,COMPACT_TABLE_ROWS) else it}
            val rowsScroll=rememberScrollState()
            val box=if(node.has("visibleRows") && !preview) Modifier.heightIn(max=(TABLE_ROW_DP*shownRows).dp).testTag(TABLE_ROWS_TAG).verticalScroll(rowsScroll) else Modifier
            // The top and the bottom of the marked row in the box: a mark under the shown rows scrolls into the box.
            var markedRow by remember { mutableStateOf<IntRange?>(null) }
            // A mark under the shown rows stops above the fade of the bottom edge.
            val fade=with(LocalDensity.current) {16.dp.roundToPx()}
            LaunchedEffect(selected, markedRow, rowsScroll.viewportSize) {
                val row=markedRow ?: return@LaunchedEffect
                if(row.last+fade > rowsScroll.value+rowsScroll.viewportSize) rowsScroll.scrollTo(row.last+fade-rowsScroll.viewportSize)
                else if(row.first < rowsScroll.value) rowsScroll.scrollTo(row.first)
            }
            val scheme=MaterialTheme.colorScheme
            val shape=AlphaStyle.block
            val cellStyle=MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings="tnum")
            val smallStyle=MaterialTheme.typography.bodySmall.copy(fontFeatureSettings="tnum")
            val headStyle=MaterialTheme.typography.labelMedium
            val measurer=rememberTextMeasurer()
            val density=LocalDensity.current
            val boxWidth=if(constraints.hasBoundedWidth) maxWidth else null
            // A number stays on one line, so its column has the width of its longest number. A text column needs TABLE_TEXT_DP at most,
            // because a text wraps. A head needs its longest word. When the columns do not fit the box, the cells use the small style with
            // less padding. When they still do not fit, the table scrolls sideways (stage 5 look).
            // The fit measures the shown rows and a reserve, not each of up to 512 rows: shortcut: a wider cell below them wraps or scrolls
            // sideways, measure more rows when a live check shows one (stage 6, B1).
            val measured=records.take((if(node.has("visibleRows")) shownRows else 0)+TABLE_FIT_RESERVE)
            val fit=remember(columns.toString(),rows.toString(),markColumn,boxWidth,cellStyle,smallStyle,headStyle,density) {
                fun wide(text: String,style: TextStyle)=with(density) {measurer.measure(text,style,softWrap=false,maxLines=1).size.width.toDp()}+1.dp
                // The least width and the full width of each column: the full width holds each cell on one line.
                fun needs(style: TextStyle,pad: Dp)=(0 until count).map {index ->
                    val head=columns.getJSONObject(index).getString("text").split(' ').maxOf {wide(it,headStyle)}
                    val texts=measured.map {ToolUiCatalog.value(it,fields[index]).toString()}
                    val cell=(texts.maxOfOrNull {wide(it,style.copy(fontWeight=FontWeight.Medium))} ?: 0.dp)+if(fields[index] == markColumn) 16.dp else 0.dp
                    // A text column is never narrower than its longest word, so no word of a cell breaks (the text check).
                    val word=texts.maxOfOrNull {text -> text.split(' ').maxOf {wide(it,style.copy(fontWeight=FontWeight.Medium))}} ?: 0.dp
                    maxOf(head,if(numeric[index]) cell else minOf(cell,maxOf(TABLE_TEXT_DP.dp,word)))+pad*2 to maxOf(head,cell)+pad*2
                }
                fun least(columns: List<Pair<Dp,Dp>>)=columns.fold(0.dp) {sum,it -> sum+it.first}
                val normal=needs(cellStyle,12.dp)
                val small=boxWidth != null && least(normal) > boxWidth
                val chosen=if(small) needs(smallStyle,8.dp) else normal
                // Spare width goes to each text column first, up to its full width. Each column takes an equal part of the rest.
                var spare=if(boxWidth == null) 0.dp else (boxWidth-least(chosen)).coerceAtLeast(0.dp)
                val grown=chosen.map {(least,full) -> minOf(spare,full-least).let {add -> spare-=add; least+add}}
                TableFit(if(small) smallStyle else cellStyle,if(small) 8.dp else 12.dp,grown.map {it+spare/count})
            }
            fun width(index: Int)=fit.widths[index]
            // The sideways scroll gives no bounded width, so the hairlines and the fade take the width of the columns.
            val total=fit.widths.fold(0.dp) {sum,it -> sum+it}
            // The table is one stage panel (C6), or no panel inside one.
            val panel=if(noDataPanel()) LocalToolBackground.current else scheme.surfaceVariant
            Column(verticalArrangement=Arrangement.spacedBy(AlphaStyle.space1)) {
            Box(Modifier.clip(shape).background(panel)) {
                Column(Modifier.horizontalScroll(rememberScrollState())) {
                    Row {
                        repeat(count) {val head=columns.getJSONObject(it).getString("text")
                            Text(head,Modifier.width(width(it)).kitCut(head).padding(horizontal=fit.pad,vertical=10.dp),
                            style=MaterialTheme.typography.labelMedium,color=scheme.onSurfaceVariant,textAlign=if(numeric[it]) TextAlign.End else TextAlign.Start,
                            maxLines=2,overflow=TextOverflow.Ellipsis)}
                    }
                    Box {
                        Column(box) {
                            records.forEach {record ->
                                HorizontalDivider(Modifier.width(total),thickness=Dp.Hairline,color=scheme.outlineVariant)
                                val marked=node.has("selectedKeyBind") && selected == ToolUiCatalog.stableKey(record)
                                val rowModifier=if(action.isNotEmpty()) Modifier.clickable(enabled=enabled,role=Role.Button) {event(action,ToolUiCatalog.stableKey(record))} else Modifier
                                val markModifier=if(!node.has("selectedKeyBind")) Modifier else Modifier.semantics {this.selected=marked}
                                    .then(if(marked) Modifier.background(scheme.primaryContainer) else Modifier)
                                val place=if(marked) Modifier.onGloballyPositioned {val top=it.positionInParent().y.toInt(); markedRow=top..top+it.size.height} else Modifier
                                Row(rowModifier.then(markModifier).then(place).heightIn(min=TABLE_ROW_DP.dp),verticalAlignment=Alignment.CenterVertically) {
                                    repeat(count) {
                                        val cellMarked=marked && fields[it] == markColumn
                                        val text=ToolUiCatalog.value(record,fields[it]).toString()
                                        Box(Modifier.width(width(it)).then(if(it == 0) Modifier.kitCut(text) else Modifier).padding(horizontal=fit.pad,vertical=6.dp),contentAlignment=if(numeric[it]) Alignment.CenterEnd else Alignment.CenterStart) {
                                            // A number stays on one line and loses no character: a cut number reads as a wrong number. A text takes a second line.
                                            val align=if(numeric[it]) TextAlign.End else TextAlign.Start
                                            val lines=if(numeric[it]) 1 else 2
                                            val over=if(numeric[it]) TextOverflow.Visible else TextOverflow.Ellipsis
                                            // The marked cell is a pill in the accent color.
                                            if(cellMarked) Text(text,Modifier.semantics {this.selected=true}.background(scheme.primary,AlphaStyle.pill).padding(horizontal=8.dp,vertical=2.dp),
                                                style=fit.style,color=scheme.onPrimary,fontWeight=FontWeight.Medium,textAlign=align,maxLines=lines,softWrap=!numeric[it],overflow=over)
                                            else Text(text,style=fit.style,color=if(marked) scheme.onPrimaryContainer else Color.Unspecified,
                                                fontWeight=if(it == 0 || marked) FontWeight.Medium else null,textAlign=align,maxLines=lines,softWrap=!numeric[it],overflow=over)
                                        }
                                    }
                                }
                            }
                        }
                        // Rows under the box: a fade at its bottom edge shows that the table goes on.
                        if(rowsScroll.canScrollForward) Box(Modifier.align(Alignment.BottomStart).width(total).height(16.dp)
                            .background(Brush.verticalGradient(listOf(Color.Transparent,panel))))
                    }
                }
            }
            if(preview && rows.length() > PREVIEW_ROWS) Text(miniAppString(R.string.tool_rows_more,rows.length()-PREVIEW_ROWS),
                style=MaterialTheme.typography.bodySmall,color=scheme.onSurfaceVariant)
            }
        } else if(type == "lazyList" || type == "lazyGrid") {
            val target=if(node.has("scrollToKeyBind")) ToolUiCatalog.value(state,node.getString("scrollToKeyBind")) as String else ""
            val keys=entries.map {it.key}
            val targetIndex=if(target.isEmpty()) -1 else keys.indexOf("row:$target")
            val viewport=Modifier.fillMaxWidth().height(node.optInt("viewportHeight",360).dp)
            if(type == "lazyList") {
                val scroll=rememberLazyListState()
                LaunchedEffect(target,keys) {if(targetIndex >= 0) scroll.scrollToItem(targetIndex)}
                LazyColumn(viewport,state=scroll,verticalArrangement=Arrangement.spacedBy(if (dividerRows) 0.dp else 8.dp)) {
                    entries.forEach {entry ->
                        if(entry.group != null && node.optBoolean("stickyHeaders")) stickyHeader(key=entry.key) {
                            Surface(Modifier.fillMaxWidth()) {rowContent(entry)}
                        } else item(key=entry.key) {rowContent(entry)}
                    }
                }
            } else BoxWithConstraints(viewport) {
                val count=minOf(node.optInt("columns",2),((maxWidth.value+8)/(node.optInt("minCellWidth",144)+8)).toInt().coerceAtLeast(1))
                val scroll=rememberLazyGridState()
                LaunchedEffect(target,keys) {if(targetIndex >= 0) scroll.scrollToItem(targetIndex)}
                LazyVerticalGrid(columns=GridCells.Fixed(count),state=scroll,horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    items(entries.size,key={entries[it].key},span={index ->
                        val entry=entries[index]
                        GridItemSpan(if(entry.group != null) maxLineSpan else if(node.has("spanField")) (ToolUiCatalog.value(checkNotNull(entry.record),node.getString("spanField")) as Number).toInt().coerceIn(1,maxLineSpan) else 1)
                    }) {index -> rowContent(entries[index])}
                }
            }
        } else Column(verticalArrangement = Arrangement.spacedBy(if (dividerRows) 0.dp else 8.dp)) {
            entries.forEach {entry -> key(entry.key) {rowContent(entry)}}
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun NativeRecordRow(node: JSONObject,record: JSONObject,columns: JSONArray?,enabled: Boolean,event: (String,Any?) -> Unit,renderTemplate: @Composable (JSONObject,JSONObject,(String,Any?) -> Unit) -> Unit) {
    val template=node.optJSONObject("rowTemplate")
    if(template != null) {
        val key = ToolUiCatalog.stableKey(record)
        // Each template row is a card on the page, as in phone list apps.
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Box(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp), contentAlignment = Alignment.CenterStart) {
                CompositionLocalProvider(LocalLiveRow provides key) {
                    renderTemplate(template,record) {id,value -> event(id,JSONObject().put("key",key).put("value",value ?: JSONObject.NULL))}
                }
            }
        }
        return
    }
    val action=node.optString("action")
    val selection=if(action.isNotEmpty()) Modifier.clickable(enabled=enabled,role=Role.Button) {event(action,ToolUiCatalog.stableKey(record))} else Modifier
    val swipe=node.optString("swipeAction")
    val latestEvent by rememberUpdatedState(event)
    val swipeEnabled=enabled && swipe.isNotEmpty() && node.optJSONArray("rowActions")?.let {actions -> (0 until actions.length()).map {actions.getJSONObject(it)}.firstOrNull {it.getString("action") == swipe}?.let {ToolUiCatalog.rowActionEnabled(it,record)}} == true
    val swipeModifier=if(swipeEnabled) Modifier.pointerInput(ToolUiCatalog.stableKey(record),swipe,swipeEnabled) {
        var distance=0f
        detectHorizontalDragGestures(onDragStart={distance=0f},onDragCancel={distance=0f},onDragEnd={if(abs(distance) >= 72.dp.toPx()) latestEvent(swipe,ToolUiCatalog.stableKey(record));distance=0f}) {change,delta -> change.consume();distance+=delta}
    } else Modifier
    val tile = node.getString("type") == "lazyGrid"
    val row: @Composable (Modifier) -> Unit = { rowModifier ->
        Column(rowModifier.fillMaxWidth().padding(horizontal = if (tile) 16.dp else 8.dp, vertical = if (tile) 16.dp else 8.dp),
            verticalArrangement=Arrangement.spacedBy(if (tile) 12.dp else 6.dp)) {
            Column(selection.fillMaxWidth().heightIn(min=48.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                if(columns != null) repeat(columns.length()) {column ->
                    val field=columns.getJSONObject(column)
                    Text(ToolUiCatalog.value(record,field.getString("field")).toString(),
                        style=if(column == 0) MaterialTheme.typography.titleMedium else MaterialTheme.typography.bodyMedium,
                        color=if (column == 0 && tile) MaterialTheme.colorScheme.onSurface
                            else if (column == 0) LocalContentColor.current else toolInk("muted"))
                } else {
                    val fields=if(record.has("key") && record.has("token") && record.has("value")) record.getJSONObject("value") else record
                    Text(fields.keys().asSequence().filter {it != "id"}.joinToString(" · ") {"$it: ${fields.get(it)}"},style=MaterialTheme.typography.bodyLarge)
                }
            }
            node.optJSONArray("rowActions")?.let {actions ->
                FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(8.dp)) {
                    repeat(actions.length()) {index ->
                        val rowAction=actions.getJSONObject(index)
                        val available=enabled && ToolUiCatalog.rowActionEnabled(rowAction,record)
                        val dispatch={event(rowAction.getString("action"),ToolUiCatalog.stableKey(record))}
                        if(rowAction.optString("emphasis") == "primary") AlphaButton(onClick=dispatch,enabled=available,modifier=Modifier.heightIn(min=48.dp)) {Text(rowAction.getString("text"))}
                        else AlphaButton(onClick=dispatch,enabled=available,modifier=Modifier.heightIn(min=48.dp), outlined = true) {Text(rowAction.getString("text"))}
                    }
                }
            }
        }
    }
    if (tile) {
        val scheme = MaterialTheme.colorScheme
        ToolRoleSurface(swipeModifier.fillMaxWidth(), ToolRole(scheme.onSurfaceVariant, scheme.surfaceVariant, scheme.onSurfaceVariant)) {
            row(Modifier)
        }
    } else row(swipeModifier)
}
/** The row height of a table, and the tag of the box of its rows that scrolls when it has more than visibleRows rows (block 2 plan, D3). */
internal const val TABLE_ROW_DP=48
private const val COMPACT_TABLE_ROWS=6
/** The rows under the shown rows that the column fit of a table measures too (stage 6, B1). */
private const val TABLE_FIT_RESERVE=24
internal const val TABLE_ROWS_TAG="tool_table_rows"
/** The rows of a table in the preview of a chat card (C3). */
internal const val PREVIEW_ROWS=3
/** The most that a text column of a table needs before spare width: a longer text wraps to a second line. */
private const val TABLE_TEXT_DP=96
/** The text style, the side padding of a cell, and the width of each column of a table. */
private class TableFit(val style: TextStyle,val pad: Dp,val widths: List<Dp>)
/** The tag of each bar under a value of a comparison (stage 5 look). */
internal const val COMPARE_BAR_TAG="tool_compare_bar"
private val LEADING_NUMBER=Regex("^[-−+]?\\d+(?:[    ]\\d{3})*(?:[.,]\\d+)?")
private val GROUP_SPACE=Regex("[    ]")
/** The number at the start of a data value, such as 12742 of "12 742 км", or null when the value starts with no number. */
internal fun leadingNumber(text: String): Double? =
    LEADING_NUMBER.find(text.trim())?.value?.replace(GROUP_SPACE,"")?.replace('−','-')?.replace(',','.')?.toDoubleOrNull()
/**
 * The value of a chart point as its label shows it: an integer of 5 or more digits gets a thin space between groups of three ("12 742").
 * A table shows each cell as written, because its digits can be a code. The kit groups the numbers of a data form (form-data.js tableLine).
 */
internal fun dataValue(text: String): String {
    val parts=Regex("([-−]?)(\\d{5,})").matchEntire(text) ?: return text
    return parts.groupValues[1]+parts.groupValues[2].reversed().chunked(3).joinToString(" ").reversed()
}

/**
 * A comparison (a table node with the variant compare, stage 5 look, and the target `.cmp` of the style system, C6): a head cell with the ready
 * picture or the sign and the name of each thing (C5), then one block for each row with its label and a value of each thing over a bar. A bar is
 * the share of the value of the largest number of its row, and a row where a value has no number has no bars. A tap on a row marks it: the
 * marked row is soft accent, and its bars that are not the largest are accent at 28 percent.
 */
@Composable private fun NativeCompare(node: JSONObject,columns: JSONArray,rows: JSONArray,selected: String,enabled: Boolean,event: (String,Any?) -> Unit) {
    val scheme=MaterialTheme.colorScheme
    val action=node.optString("action")
    val signs=node.optJSONArray("signs")
    val things=(1 until columns.length()).map {columns.getJSONObject(it)}
    val context=LocalContext.current
    // The sign of each thing: its ready picture by its name, else its sign, else the first letter of its name.
    val shown=remember(columns.toString(),signs?.toString()) {
        val base=ContentBase.get(context)
        thingSigns(base,things.mapIndexed {index,thing -> thing.getString("text").let {name -> Triple(name,signs?.optString(index).orEmpty(),name.trim().take(1).uppercase())}})
    }
    // The stage of the voice mode has the shorter rows, so a comparison at its caps and its card fit the stage on a phone and on a fold.
    val stage=LocalLiveUi.current?.stage == true
    // At 360 dp the card has more lines, and three values side by side have no room for the large style.
    val tight=stage && LocalConfiguration.current.screenWidthDp < COMPARE_TIGHT_DP
    val valueStyle=(if(tight) MaterialTheme.typography.titleSmall else MaterialTheme.typography.titleMedium).copy(fontFeatureSettings="tnum")
    val nameStyle=MaterialTheme.typography.labelLarge
    val measurer=rememberTextMeasurer()
    val (rowTop,rowBottom)=if(tight) TIGHT_COMPARE_ROW else if(stage) STAGE_COMPARE_ROW else COMPARE_ROW
    DataPanel {
    Column(verticalArrangement=Arrangement.spacedBy(if(tight) 2.dp else COMPARE_ROW_GAP)) {
        BoxWithConstraints(Modifier.padding(start=AlphaStyle.space2,end=AlphaStyle.space2,bottom=if(tight) 0.dp else 6.dp)) {
        // Each name stands beside its sign when the longest word of every name fits there, else each name stands under its sign.
        val besideRoom=with(LocalDensity.current) { ((maxWidth-AlphaStyle.space2*(things.size-1))/things.size.coerceAtLeast(1)-COMPARE_PICTURE-AlphaStyle.space1).roundToPx() }
        val beside=remember(columns.toString(),besideRoom,nameStyle) {
            things.all {thing -> thing.getString("text").split(' ').all {word -> measurer.measure(word,nameStyle,softWrap=false).size.width <= besideRoom}}
        }
        Row(horizontalArrangement=Arrangement.spacedBy(AlphaStyle.space2)) {
            things.forEachIndexed {index,thing ->
                val name=thing.getString("text")
                val (picture,sign)=shown[index]
                val mark: @Composable () -> Unit = {
                    if(picture != null) ThingPicture(picture,COMPARE_PICTURE)
                    else Box(Modifier.size(COMPARE_SIGN).background(scheme.primaryContainer,AlphaStyle.pill).clearAndSetSemantics {},contentAlignment=Alignment.Center) {
                        Text(sign,style=MaterialTheme.typography.labelLarge,color=scheme.onPrimaryContainer,maxLines=1,overflow=TextOverflow.Ellipsis)
                    }
                }
                // A word of the name does not break: the name gets smaller, down to the fit floor, until its longest word fits one line.
                val label: @Composable (Modifier) -> Unit = {place -> BoxWithConstraints(place) {
                    val room=constraints.maxWidth
                    val fit=remember(name,room,nameStyle) {
                        generateSequence(nameStyle.fontSize.value) {it-1f}.takeWhile {it >= AlphaStyle.fitFloor.value}.firstOrNull {size ->
                            name.split(' ').all {word -> measurer.measure(word,nameStyle.copy(fontSize=size.sp),softWrap=false).size.width <= room}
                        } ?: AlphaStyle.fitFloor.value
                    }
                    Text(name,Modifier.kitCut(name),style=nameStyle.copy(fontSize=fit.sp,lineHeight=(fit*1.4f).sp),maxLines=2,overflow=TextOverflow.Ellipsis)
                } }
                if(beside) Row(Modifier.weight(1f),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(AlphaStyle.space1)) {
                    mark(); label(Modifier.weight(1f))
                } else Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(4.dp)) { mark(); label(Modifier.fillMaxWidth()) }
            }
        }
        }
        repeat(rows.length()) {index ->
            val record=rows.getJSONObject(index)
            val key=ToolUiCatalog.stableKey(record)
            val marked=node.has("selectedKeyBind") && selected == key
            val values=things.map {ToolUiCatalog.value(record,it.getString("field")).toString()}
            val numbers=values.map(::leadingNumber)
            val top=if(numbers.all {it != null}) numbers.maxOf {checkNotNull(it)}.takeIf {it > 0} else null
            val press=if(action.isNotEmpty()) Modifier.clickable(enabled=enabled,role=Role.Button) {event(action,key)} else Modifier
            val mark=if(node.has("selectedKeyBind")) Modifier.semantics {this.selected=marked} else Modifier
            Column(Modifier.fillMaxWidth().clip(AlphaStyle.block).then(if(marked) Modifier.background(scheme.primaryContainer) else Modifier)
                .then(press).then(mark).padding(start=AlphaStyle.space2,end=AlphaStyle.space2,top=rowTop,bottom=rowBottom)) {
                val label=ToolUiCatalog.value(record,columns.getJSONObject(0).getString("field")).toString()
                // The label takes the whole row, and a second line before a cut (Alpha 54, S2): the kit keeps it to DATA_BUDGET.rowLabel.
                Text(label,Modifier.kitCut(label),style=MaterialTheme.typography.bodySmall,color=scheme.onSurfaceVariant,maxLines=2,overflow=TextOverflow.Ellipsis)
                Row(horizontalArrangement=Arrangement.spacedBy(AlphaStyle.space2)) {
                    values.forEachIndexed {thing,value ->
                        Column(Modifier.weight(1f),verticalArrangement=Arrangement.spacedBy(if(tight) 4.dp else 6.dp)) {
                            Text(value,style=valueStyle,maxLines=1,autoSize=TextAutoSize.StepBased(AlphaStyle.fitFloor,valueStyle.fontSize))
                            if(top != null) {
                                val number=checkNotNull(numbers[thing])
                                val color=when {number == top -> scheme.primary; marked -> scheme.primary.copy(alpha=0.28f); else -> scheme.outlineVariant}
                                Box(Modifier.testTag(COMPARE_BAR_TAG).fillMaxWidth((number/top).coerceIn(0.0,1.0).toFloat()).widthIn(min=COMPARE_BAR)
                                    .height(COMPARE_BAR).background(color,AlphaStyle.pill))
                            }
                        }
                    }
                }
            }
        }
    }
    }
}
/** The gap between two rows of a comparison, the side of a ready picture and of a sign in its head, and the height of a bar (target `.cmp`). */
private val COMPARE_ROW_GAP=4.dp
private val COMPARE_PICTURE=36.dp
private val COMPARE_SIGN=32.dp
private val COMPARE_BAR=6.dp
/** The top and bottom padding of a row of a comparison (target `.cmprow`: 8 px and 10 px), and on the stage of the voice mode 6 dp each. */
private val COMPARE_ROW=AlphaStyle.space1 to 10.dp
private val STAGE_COMPARE_ROW=6.dp to 6.dp
private val TIGHT_COMPARE_ROW=4.dp to 4.dp
/** A stage below this width in dp has the tight rows. */
private const val COMPARE_TIGHT_DP=400

/**
 * True inside one stage panel that holds a data part and its card, such as the preview of a chat card (C1, C6): the part draws no panel of its
 * own, so no panel stands in a panel.
 */
internal val LocalInDataPanel = staticCompositionLocalOf { false }

/**
 * The one stage panel of a data part (C6): the stage color, the block corner, and the padding of a panel. A part inside one, or on the stage of
 * the voice mode, which is its frame, has no panel: so a data form at its caps and its card fit that stage on a phone and on a fold.
 */
@Composable internal fun DataPanel(content: @Composable () -> Unit) {
    if(noDataPanel()) content()
    else Surface(Modifier.fillMaxWidth(),shape=AlphaStyle.block,color=MaterialTheme.colorScheme.surfaceVariant) {
        Box(Modifier.padding(AlphaStyle.space3)) {
            CompositionLocalProvider(LocalToolBackground provides MaterialTheme.colorScheme.surfaceVariant, content=content)
        }
    }
}
/** True when a data part draws no panel of its own: inside one stage panel, or on the stage of the voice mode (DataPanel). */
@Composable private fun noDataPanel()=LocalInDataPanel.current || LocalLiveUi.current?.stage == true
/** The height of a chart and the widest bar (target `.chart`: 190 px high, bars at most 76 px wide). */
internal val CHART_HEIGHT=190.dp
private val CHART_BAR=76.dp
/** A chart of at most this many points shows a label and a value at each point (block 2 plan, D8). */
private const val LABELED_POINTS=8

@Composable private fun NativeChart(node: JSONObject, state: JSONObject, enabled: Boolean, modifier: Modifier, heading: String?, event: (String,Any?) -> Unit) {
    val categories=ToolUiCatalog.value(state,node.getString("categories")) as JSONArray
    // A chart with a mark: the marked category, and a tap on a point or its label moves the mark.
    val action=node.optString("action")
    val marked=if(node.has("selectedKeyBind")) ToolUiCatalog.value(state,node.getString("selectedKeyBind")) as String else ""
    val markedIndex=(0 until categories.length()).firstOrNull {categories.get(it).toString() == marked} ?: -1
    val series=node.getJSONArray("series")
    val values = List(series.length()) { index -> ToolUiCatalog.seriesValues(series.getJSONObject(index), state) }
    val kind = node.getString("kind")
    // The numbers of a data form are in its language (brief-plot A2).
    val lang = node.optString("lang").ifEmpty { null }
    val all=values.flatMap {points -> (0 until points.length()).map {points.getDouble(it)}}
    // A3: a bar or line chart with each value above 0 draws on a log scale when the form states it, or when its largest value is 1000 times its
    // smallest or more, so each bar has a visible height.
    val log = kind in setOf("bar", "line") && all.isNotEmpty() && all.all { it > 0 } && (node.optString("scale") == "log" || all.max() / all.min() >= 1000)
    val pie = kind == "pie"
    val pieTotal = if (pie) (0 until categories.length()).sumOf { values.single().getDouble(it) } else 0.0
    val scheme = MaterialTheme.colorScheme
    val colors = listOf(scheme.primary, scheme.tertiary, scheme.secondary)
    val axis=scheme.outlineVariant
    val description=buildString {
        append(node.getString("text")); append(". ")
        values.forEachIndexed { index, points ->
            append(series.getJSONObject(index).getString("text")); append(": ")
            repeat(points.length()) {append(categories.get(it)); append(' '); append(points.get(it)); append("; ")}
        }
    }
    Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        if(showsToolHeading(node.getString("text"), heading)) Text(node.getString("text"),style=MaterialTheme.typography.titleMedium)
        if(log) LogScaleLine(lang)
        if (categories.length() == 0 || pie && pieTotal == 0.0) {
            val empty = miniAppString(R.string.tool_chart_empty)
            Text(empty, if (categories.length() == 0) Modifier else Modifier.semantics { contentDescription = "$empty. $description" })
        } else if (pie) {
            Canvas(Modifier.fillMaxWidth().height(180.dp).semantics { contentDescription = description }) {
                val diameter = minOf(size.width, size.height)
                val topLeft = Offset((size.width - diameter) / 2, (size.height - diameter) / 2)
                val circle = Size(diameter, diameter)
                val points = values.single()
                var cumulative = 0.0
                var start = -90f
                repeat(points.length()) { index ->
                    cumulative += points.getDouble(index)
                    val end = (360.0 * (cumulative / pieTotal) - 90.0).toFloat()
                    if (end > start) drawArc(colors[index % colors.size], start, end - start, useCenter = true, topLeft = topLeft, size = circle)
                    start = end
                }
            }
        } else DataPanel {
          // The chart sits in one stage panel (C6).
          Column(verticalArrangement=Arrangement.spacedBy(6.dp)) {
            val range=if(log) all.min() to all.max() else ToolUiCatalog.chartRange(node,state)
            val labeled=categories.length() <= LABELED_POINTS
            // The value of a point is short (dataNumber), and the range line keeps the exact digits of a whole number (addendum 1). No E on the screen.
            fun number(value: Double)=dataNumber(value,lang)
            fun exact(value: Double)=if(value % 1.0 == 0.0 && abs(value) < 1e15) dataValue(value.toLong().toString()) else number(value)
            // A labeled chart shows each value over its point, so the range line would say the same a second time.
            if(!labeled) Text("${exact(range.first)} — ${exact(range.second)}",style=MaterialTheme.typography.labelSmall)
            // A bar starts at zero. A line leaves 15 % of its range free under its lowest point and over its highest point, and it goes under
            // zero only when a value does, so a small change does not look like a fall to the base line.
            // A log scale holds the logarithms: the lowest value keeps a visible height over the base line.
            val (low,high)=if(log) {
                val (least,most)=kotlin.math.log10(all.min()) to kotlin.math.log10(all.max())
                val pad=maxOf(0.3,(most-least)*0.12)
                (least-pad) to most+(if(kind == "line" && labeled) pad else 0.0)
            } else if(kind == "line" && labeled) {
                val span=(all.max()-all.min()).takeIf {it > 0} ?: maxOf(1.0,abs(all.max())*0.1)
                (all.min()-span*0.15).let {if(all.min() >= 0) maxOf(0.0,it) else it} to all.max()+span*0.15
            } else range
            val tap=if(action.isNotEmpty() && enabled) Modifier.pointerInput(categories.toString()) {
                detectTapGestures {offset -> event(action,categories.get((offset.x/(size.width.toFloat()/categories.length())).toInt().coerceIn(0,categories.length()-1)).toString())}
            } else Modifier
            val measurer=rememberTextMeasurer()
            val valueStyle=MaterialTheme.typography.labelMedium.copy(fontFeatureSettings="tnum")
            // The ring of a point has the color under the chart: its panel, or the stage of the voice mode.
            val ring=LocalToolBackground.current.takeOrElse {scheme.surfaceVariant}
            val ink=scheme.onSurface
            // One series of bars is soft accent, and its marked bar is accent (target `.chart`). A chart with no mark keeps the accent.
            val soft=series.length() == 1 && markedIndex >= 0
            val record=rememberTextCanvas("chart")
            Canvas(Modifier.fillMaxWidth().height(CHART_HEIGHT).then(tap).textCanvas(record).semantics {contentDescription=description}) {
                record?.begin()
                // The top keeps room for the value over the highest point.
                val top=if(labeled && series.length() == 1) (valueStyle.lineHeight.toPx()+4.dp.toPx()) else 0f
                // A line keeps the same room at the bottom for the value under a low point.
                val bottom=if(kind == "bar") 0f else top
                fun y(value: Double)=(top+(1.0-((if(log) kotlin.math.log10(value) else value)-low)/(high-low))*(size.height-top-bottom)).toFloat().coerceIn(top,size.height-bottom)
                // One base line and no grid line (target `.chart`).
                val baseline=if(kind == "line" || log) size.height else y(0.0)
                drawLine(axis,Offset(0f,baseline),Offset(size.width,baseline),strokeWidth=2.dp.toPx())
                // The values take one size that fits the width of a point, down to the floor. A value that would stand on another is left out.
                val widest=if(labeled && series.length() == 1) (0 until values[0].length()).maxOfOrNull {measurer.measure(number(values[0].getDouble(it)),valueStyle).size.width} ?: 0 else 0
                val room=size.width/maxOf(1,categories.length())-2.dp.toPx()
                val fitted=if(widest <= room) valueStyle else valueStyle.copy(fontSize=maxOf(AlphaStyle.fitFloor.value,valueStyle.fontSize.value*room/widest).sp)
                val drawn=mutableListOf<Rect>()
                // A value over [edge], or under it with [below]. [side] 1 puts it right of x, -1 left of x, and 0 centers it.
                fun value(text: String,x: Float,edge: Float,marked: Boolean,below: Boolean=false,side: Int=0) {
                    val laid=measurer.measure(text,fitted.copy(color=ink))
                    val left=when(side) {0 -> x-laid.size.width/2f; 1 -> x+2.dp.toPx(); else -> x-laid.size.width-2.dp.toPx()}
                    val upper=if(below) edge else edge-laid.size.height
                    val at=Offset(left.coerceIn(0f,maxOf(0f,size.width-laid.size.width)),upper.coerceIn(0f,maxOf(0f,size.height-laid.size.height)))
                    val box=Rect(at,Size(laid.size.width.toFloat(),laid.size.height.toFloat()))
                    if(drawn.any {it.inflate(1.dp.toPx()).overlaps(box)}) return
                    drawn+=box
                    drawText(laid,topLeft=at)
                    record?.add(laid,at,ring)
                }
                values.forEachIndexed { s, points ->
                    // A labeled point sits over the middle of its label.
                    fun x(index: Int) = if(labeled) (index+0.5f)*size.width/points.length() else if(points.length() == 1) size.width/2 else index.toFloat()/(points.length()-1)*size.width
                    val shown=labeled && series.length() == 1
                    if(kind == "bar") repeat(points.length()) {i ->
                        val current=y(points.getDouble(i))
                        // With a mark, the marked bar is accent and the others are soft accent.
                        val color=if(soft) (if(i == markedIndex) colors[s] else scheme.primaryContainer) else if(markedIndex < 0 || i == markedIndex) colors[s] else colors[s].copy(alpha=.3f)
                        val group=size.width/points.length(); val gap=AlphaStyle.space3.toPx()
                        val width=minOf(CHART_BAR.toPx(),maxOf(1f,(group-gap)/series.length())); val x=i*group+(group-width*series.length())/2+s*width
                        drawPath(Path().apply {addRoundRect(AlphaStyle.bar(Rect(x,minOf(current,baseline),x+width,maxOf(current,baseline)+0.5f),this@Canvas))},color)
                        if(shown) value(number(points.getDouble(i)),x+width/2,minOf(current,baseline)-4.dp.toPx(),i == markedIndex)
                    } else {
                        val line=Path().apply {repeat(points.length()) {i -> if(i == 0) moveTo(x(0),y(points.getDouble(0))) else lineTo(x(i),y(points.getDouble(i)))}}
                        val area=Path().apply {addPath(line); lineTo(x(points.length()-1),baseline); lineTo(x(0),baseline); close()}
                        drawPath(area,colors[s],alpha=if(kind == "area") .28f else .12f)
                        drawPath(line,colors[s],style=Stroke(3.dp.toPx(),join=StrokeJoin.Round,cap=StrokeCap.Round))
                        repeat(points.length()) {i ->
                            val point=Offset(x(i),y(points.getDouble(i)))
                            // The marked dot is larger, with a ring in the color of the card.
                            if(i == markedIndex) {drawCircle(colors[s],7.dp.toPx(),point); drawCircle(ring,7.dp.toPx(),point,style=Stroke(2.dp.toPx()))}
                            else drawCircle(colors[s],4.dp.toPx(),point)
                            // The value sits where the line is not: under a low point, beside a slope, and over a high point.
                            val current=points.getDouble(i)
                            val leftUp=i > 0 && points.getDouble(i-1) > current; val rightUp=i < points.length()-1 && points.getDouble(i+1) > current
                            val below=(leftUp || rightUp) && (leftUp || i == 0) && (rightUp || i == points.length()-1)
                            val side=if(below) 0 else if(leftUp) 1 else if(rightUp) -1 else 0
                            if(shown) value(number(current),point.x,if(below) point.y+8.dp.toPx() else point.y-8.dp.toPx(),i == markedIndex,below,side)
                        }
                    }
                }
                record?.end()
            }
            if(labeled) BoxWithConstraints(Modifier.fillMaxWidth()) {
              // A4: a label wraps at a space, else its text gets smaller down to the floor: never a break inside a word.
              // All labels take one size: the largest at which each word fits its cell. When a word fits at no size, the labels stand in two
              // staggered rows, so each one has the width of two points, and a label takes one line before it takes two.
              // The room of each label comes from DataTextPlace: a label whose words fit no room is shortened after a whole word or left out,
              // and the description of the chart keeps it.
              val count=categories.length()
              val gap=with(LocalDensity.current) {4.dp.roundToPx()}
              val base=MaterialTheme.typography.bodySmall
              fun style(index: Int,size: TextUnit)=base.copy(fontSize=size,fontWeight=if(index == markedIndex) FontWeight.ExtraBold else base.fontWeight)
              val labels=List(count) {categories.get(it).toString()}
              val words=labels.map {it.split(' ')}
              fun fits(index: Int,size: TextUnit,cell: Int)=words[index].all {measurer.measure(it,style(index,size)).size.width <= cell}
              val staggered=count > 1 && words.indices.any {!fits(it,AlphaStyle.fitFloor,constraints.maxWidth/count-gap)}
              val cell=constraints.maxWidth/count*(if(staggered) 2 else 1)-gap
              val size=generateSequence(base.fontSize.value) {it-1f}.takeWhile {it >= AlphaStyle.fitFloor.value}.map {it.sp}
                  .firstOrNull {size -> words.indices.all {!fits(it,AlphaStyle.fitFloor,cell) || fits(it,size,cell)}} ?: AlphaStyle.fitFloor
              val rooms=chartLabelRooms(labels.indices.map {minOf(measurer.measure(labels[it],style(it,size),softWrap=false,maxLines=1).size.width,cell).toFloat()},
                  constraints.maxWidth.toFloat(),gap.toFloat(),staggered)
              // A room is at most a cell wide, as the cell of before: the fractions of a pixel change no label.
              val widths=rooms.map {(it.endInclusive-it.start).toInt().coerceIn(0,cell)}
              val shown=labels.indices.map {index ->
                  labelAtWords(labels[index]) {text -> text.split(' ').all {measurer.measure(it,style(index,AlphaStyle.fitFloor)).size.width <= widths[index]} &&
                      !measurer.measure(text,style(index,AlphaStyle.fitFloor),maxLines=2,constraints=Constraints(maxWidth=widths[index])).hasVisualOverflow}
              }
              Layout({
                repeat(count) {index ->
                    val label=labels[index]
                    val text=shown[index]
                    val press=if(action.isNotEmpty()) Modifier.clickable(enabled=enabled,role=Role.Button) {event(action,label)} else Modifier
                    val mark=if(node.has("selectedKeyBind")) Modifier.semantics {selected=index == markedIndex} else Modifier
                    // A label left out keeps its place in the order of the labels, with no size.
                    if(text == null) Spacer(Modifier)
                    else Text(text,press.then(mark).then(if(text != label) Modifier.designedCut(CHART_LABEL_CUT) else Modifier),style=style(index,size),
                        textAlign=TextAlign.Center,color=if(index == markedIndex) scheme.onSurface else scheme.onSurfaceVariant,maxLines=2,
                        overflow=TextOverflow.Ellipsis,autoSize=WholeWordAutoSize(AlphaStyle.fitFloor,size,oneLineFirst=staggered))
                }
              },Modifier.fillMaxWidth()) {measurables,outer ->
                // Each label stands centered under its point inside its room: in one row, or the second, fourth, and so on in a second row.
                val each=outer.maxWidth.toFloat()/count
                val placed=measurables.mapIndexed {index,it -> it.measure(Constraints(maxWidth=widths[index]))}
                val line=placed.maxOf {it.height}
                layout(outer.maxWidth,line*(if(staggered) 2 else 1)) {
                    placed.forEachIndexed {index,label -> label.place(rooms[index].place((index+.5f)*each,label.width.toFloat()).roundToInt(),if(staggered) index%2*line else 0)}
                }
              }
            } else Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {Text(categories.get(0).toString(),Modifier.weight(1f),style=MaterialTheme.typography.labelSmall); if(categories.length()>1) Text(categories.get(categories.length()-1).toString(),Modifier.weight(1f),style=MaterialTheme.typography.labelSmall,textAlign=TextAlign.End)}
            // The heading already names one series with its own text, so that caption would show the title a second time (L3 decision 1).
            val named = series.length() == 1 && series.getJSONObject(0).getString("text") == node.getString("text")
            if (!named) repeat(series.length()) {Text(series.getJSONObject(it).getString("text"),color=colors[it],style=MaterialTheme.typography.labelMedium)}
          }
        }
    }
}
/** The colors of a theme node: the style sheet, in its dark set for a dark app or a dark shell. A palette and a preset change no color. */
private fun themeColors(dark: Boolean, shellDark: Boolean): ColorScheme = alphaColorScheme(dark || shellDark)

/** The colors of an app whose root node is a theme, so the host around the app can use them. Null for other apps. */
internal fun rootThemeColors(ui: String, shellDark: Boolean): ColorScheme? =
    runCatching { JSONObject(ui) }.getOrNull()?.takeIf { it.optString("type") == "theme" && it.has("preset") }?.let {
        themeColors(it.optBoolean("dark"), shellDark)
    }

/**
 * A theme node. The format keeps its preset, palette, corner radius, and type scale, because the prompt names them, but the screen takes the
 * colors, the text styles, and the corners of the style sheet (docs/superpowers/specs/2026-11-30-style-system-design.md, R4). Only the
 * technical preset keeps its digits in columns. A dark app in a light shell keeps the dark set for its light text.
 */
@Composable private fun NativePreset(preset: String, dark: Boolean, content: @Composable () -> Unit) {
    val shell = MaterialTheme.colorScheme
    val colors = themeColors(dark && !LocalToolKeepsPage.current, shell.background.luminance() < 0.5f)
    // The app lies on the surface of its host, so a card in the chat stays one block.
    val background = if (colors == shell) LocalToolBackground.current.takeOrElse { colors.background } else colors.background
    MaterialTheme(colorScheme = colors) {
        Surface(Modifier.fillMaxWidth(), color = background, contentColor = colors.onBackground) {
            CompositionLocalProvider(LocalToolTabularDigits provides (preset == "technical"), LocalToolBackground provides background, content = content)
        }
    }
}

@Composable private fun nativeInteractions(node:JSONObject,enabled:Boolean,event:(String,Any?)->Unit,base:Modifier):Modifier {
    val interactions=ToolUiCatalog.interactionActions(node)
    val latestEvent by rememberUpdatedState(event)
    var focused by remember {mutableStateOf(false)}
    val semantics=node.optJSONObject("semantics")
    val label = node.optString("text", semantics?.optString("label") ?: stringResource(R.string.tool_control))
    val longPress = stringResource(R.string.tool_long_press, label)
    val doubleTap = stringResource(R.string.tool_double_tap, label)
    var result=base.semantics {
        semantics?.let {
            if(it.has("label"))contentDescription=it.getString("label")
            if(it.has("stateDescription"))stateDescription=it.getString("stateDescription")
            if(it.optBoolean("heading"))heading()
            if(it.has("liveRegion"))liveRegion=if(it.getString("liveRegion")=="assertive")LiveRegionMode.Assertive else LiveRegionMode.Polite
        }
        if(interactions.isNotEmpty()) {
            if(!enabled)disabled()
            customActions=listOfNotNull(interactions["longClick"]?.let {id->CustomAccessibilityAction(longPress) {if(enabled)latestEvent(id,null);enabled}},
                interactions["doubleClick"]?.let {id->CustomAccessibilityAction(doubleTap) {if(enabled)latestEvent(id,null);enabled}})
        }
    }
    if(interactions.keys.any {it in setOf("click","longClick","doubleClick")}) result=result.combinedClickable(enabled=enabled,
        onClick={interactions["click"]?.let{latestEvent(it,null)}},onLongClick=interactions["longClick"]?.let{id->{latestEvent(id,null)}},
        onDoubleClick=interactions["doubleClick"]?.let{id->{latestEvent(id,null)}})
    if(interactions.isNotEmpty()) result=result.onFocusChanged {state ->
        if(focused != state.isFocused) {focused=state.isFocused;if(enabled)interactions["focus"]?.let{latestEvent(it,focused)}}
    }.onKeyEvent {key ->
        val name=when(key.key) {Key.Enter,Key.NumPadEnter->"enter";Key.Spacebar->"space";Key.Escape,Key.Back->"escape";Key.DirectionUp->"up";Key.DirectionDown->"down";Key.DirectionLeft->"left";Key.DirectionRight->"right";else->null}
        val id=interactions["key:$name"]
        if(enabled && id != null && key.type==KeyEventType.KeyUp) {latestEvent(id,null);true} else false
    }.focusable(enabled)
    return result
}

@OptIn(ExperimentalMaterial3Api::class,ExperimentalLayoutApi::class)
@Composable private fun NativeChoices(node:JSONObject,state:JSONObject,enabled:Boolean,modifier:Modifier,namedByTitle:Boolean,event:(String,Any?)->Unit) {
    val type=node.getString("type");val options=node.getJSONArray("options");val current=ToolUiCatalog.value(state,node.getString("bind"));val action=node.getString("action")
    val values=(0 until options.length()).map {options.getJSONObject(it)}
    fun selected(value:Any)=if(current is JSONArray)(0 until current.length()).any {scalarEqual(current.get(it),value)} else scalarEqual(current,value)
    fun choose(value:Any) {
        if(type != "multiChoice")event(action,value)
        else {val array=current as JSONArray;val next=JSONArray();repeat(array.length()){if(!scalarEqual(array.get(it),value))next.put(array.get(it))};if(!selected(value))next.put(value);event(action,next)}
    }
    if (ToolUiCatalog.isSceneChoice(node)) {
        NativeSceneChoices(node.getString("text"), values, enabled, modifier, ::selected, ::choose)
        return
    }
    if (node.opt("variant") == "stepper") {
        NativeStepper(node.getString("text"), values, enabled, modifier, ::selected, ::choose)
        return
    }
    if (node.opt("variant") == "items") {
        NativeItemCards(node.getString("text"), values, node.optJSONArray("signs"), enabled, modifier, ::selected, ::choose)
        return
    }
    // An inline choice is a segmented row with no label of its own: the label of its control stands over the row (the speeds of a play control).
    val inline = node.opt("variant") == "inline"
    if (inline && LocalOverPicture.current) {
        NativeSpeedChip(node.getString("text"), values, enabled, modifier, ::selected, ::choose)
        return
    }
    // In the large picture layout an inline choice is at most 440 dp wide, in the center, as the stepper (Stage A, F3). Options that do not fit
    // one row of 440 dp take the width of one row, up to the column, before they wrap (stage B, X3: 4 long options wrapped 3 and 1).
    if (inline && LocalLargeStage.current) {
        val row = with(LocalDensity.current) { (values.size * (widestLabel(values, MaterialTheme.typography.labelLarge) +
            TRAY_ROOM.roundToPx())).toDp() }
        Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            CompositionLocalProvider(LocalLargeStage provides false) { NativeChoices(node, state, enabled, Modifier.widthIn(max = maxOf(440.dp, row)), namedByTitle, event) }
        }
        return
    }
    Column(if(namedByTitle || inline) modifier.semantics {contentDescription=node.getString("text")} else modifier,verticalArrangement=Arrangement.spacedBy(6.dp)) {
        if(!namedByTitle && !inline) Text(node.getString("text"),style=MaterialTheme.typography.labelLarge)
        when(if (inline) "segmented" else type) {
            // The options share the width. A scrolling row looked cut off at the screen edge.
            // All options take the height of the tallest one, so a two-line label does not stand out.
            "segmented" -> BoxWithConstraints(Modifier.fillMaxWidth()) {
                // Rule 8: a tray with a pill and no check, so the room of the check goes to the labels. Under the fit floor the options are cells.
                val (pad, gap) = with(LocalDensity.current) { TRAY_PAD.roundToPx() to TRAY_GAP.roundToPx() }
                val font = segmentFont(values, MaterialTheme.typography.labelLarge, if (constraints.hasBoundedWidth)
                    (constraints.maxWidth - 2 * pad - (values.size - 1) * gap) / values.size else Int.MAX_VALUE)
                if (font == null) NativeSceneChoices(null, values, enabled, Modifier, ::selected, ::choose)
                else NativeTray(values, enabled, font, ::selected, ::choose)
            }
            "navigationBar" -> NavigationBar(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                values.forEach {option -> NavigationBarItem(selected(option.get("value")),{choose(option.get("value"))},icon={AlphaIcon(Glyph.Grid, color = LocalContentColor.current)},label={Text(option.getString("text"))},enabled=enabled)}
            }
            "navigationRail" -> NavigationRail {
                values.forEach {option -> NavigationRailItem(selected(option.get("value")),{choose(option.get("value"))},icon={AlphaIcon(Glyph.Grid, color = LocalContentColor.current)},label={Text(option.getString("text"))},enabled=enabled)}
            }
            "menu" -> {
                var expanded by remember {mutableStateOf(false)}
                Box {
                    AlphaButton(onClick={expanded=true},enabled=enabled,modifier=Modifier.heightIn(min=48.dp), outlined = true) {
                        Text(values.first {selected(it.get("value"))}.getString("text"))
                    }
                    DropdownMenu(expanded && enabled,{expanded=false}) {
                        values.forEach { option ->
                            DropdownMenuItem(text={Text(option.getString("text"))},onClick={expanded=false;choose(option.get("value"))},
                                modifier=Modifier.heightIn(min=48.dp))
                        }
                    }
                }
            }
            // Five to seven short options, such as weekdays, are one row of circles.
            "multiChoice" -> if (values.size in 5..7 && values.all { it.getString("text").length <= 3 }) Row(Modifier.fillMaxWidth()) {
                values.forEach { option ->
                    val on = selected(option.get("value"))
                    Box(Modifier.weight(1f).heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox) { choose(option.get("value")) },
                        contentAlignment = Alignment.Center) {
                        Surface(Modifier.size(40.dp), shape = CircleShape,
                            color = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                            contentColor = if (on) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurface) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(option.getString("text"), maxLines = 1, style = MaterialTheme.typography.labelLarge,
                                    autoSize = WholeWordAutoSize(AlphaStyle.fitFloorCircle, MaterialTheme.typography.labelLarge.fontSize))
                            }
                        }
                    }
                }
            } else FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalArrangement=Arrangement.spacedBy(6.dp)) {
                values.forEach {option->FilterChip(selected(option.get("value")),{choose(option.get("value"))},label={Text(option.getString("text"))},
                    modifier=Modifier.sizeIn(minWidth=48.dp,minHeight=48.dp),enabled=enabled)}
            }
            else -> values.forEach {option->Row(Modifier.fillMaxWidth().heightIn(min=48.dp).clickable(enabled=enabled,role=Role.RadioButton){choose(option.get("value"))},verticalAlignment=Alignment.CenterVertically) {
                RadioButton(selected(option.get("value")),onClick=null,enabled=enabled);Text(option.getString("text"),Modifier.padding(start=8.dp))
            }}
        }
    }
}

/** The width in px of the widest option label on one line in [style]. */
@Composable
private fun widestLabel(options: List<JSONObject>, style: androidx.compose.ui.text.TextStyle): Int {
    val measurer = rememberTextMeasurer(cacheSize = options.size)
    return remember(options, style, measurer) { measurer.widest(options, style) }
}

private fun androidx.compose.ui.text.TextMeasurer.widest(options: List<JSONObject>, style: androidx.compose.ui.text.TextStyle) =
    options.maxOf { measure(it.getString("text"), style = style, softWrap = false).size.width }

/**
 * The font size of a segmented row: the largest size from the size of [style] down to 10 sp, in steps of 1 sp, at which the widest label and
 * the pill sides fit [share] px, or null when no size fits (job C2, R1). It does not depend on the selection, so a tap moves no label.
 */
@Composable
private fun segmentFont(options: List<JSONObject>, style: androidx.compose.ui.text.TextStyle, share: Int, side: Dp = PILL_SIDE * 2): TextUnit? {
    val measurer = rememberTextMeasurer(cacheSize = options.size * 5)
    val room = with(LocalDensity.current) { side.roundToPx() }
    return remember(options, style, share, room, measurer) {
        generateSequence(style.fontSize.value) { it - 1f }.takeWhile { it >= AlphaStyle.fitFloor.value }.map { it.sp }.firstOrNull { size ->
            measurer.widest(options, style.copy(fontSize = size)) + room <= share
        }
    }
}

/** The side padding of the tray of rule 8 around its pills, the gap between two pills, and the side padding of the label in a pill. */
private val TRAY_PAD = 4.dp
private val TRAY_GAP = 2.dp
private val PILL_SIDE = 8.dp
/** The room of one option of the tray beside its label: the pill sides, a gap, and a share of the tray padding. */
private val TRAY_ROOM = PILL_SIDE * 2 + TRAY_GAP + TRAY_PAD * 2

/**
 * The selector of rule 8: a fully rounded tray in the stage color, and the selected option a filled pill in the accent with no check mark.
 * Each option is a radio button 48 dp high, and its pill lies [TRAY_PAD] inside it.
 */
@Composable
private fun NativeTray(options: List<JSONObject>, enabled: Boolean, font: TextUnit, selected: (Any) -> Boolean, choose: (Any) -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val accent = scheme.primary to scheme.onPrimary
    Row(Modifier.fillMaxWidth().clip(CircleShape).background(scheme.surfaceVariant).padding(horizontal = TRAY_PAD)
        .selectableGroup().semantics { isTraversalGroup = true }, horizontalArrangement = Arrangement.spacedBy(TRAY_GAP)) {
        options.forEach { option ->
            val value = option.get("value")
            val on = selected(value)
            val ink = (if (on) accent.second else scheme.onSurfaceVariant).let { if (enabled) it else it.copy(alpha = 0.38f) }
            Box(Modifier.weight(1f).heightIn(min = 48.dp).selectable(on, enabled = enabled, role = Role.RadioButton) { choose(value) }
                .padding(vertical = TRAY_PAD).then(if (on) Modifier.shadow(1.dp, CircleShape) else Modifier).clip(CircleShape)
                .background(if (on) accent.first else Color.Transparent).padding(horizontal = PILL_SIDE), contentAlignment = Alignment.Center) {
                Text(option.getString("text"), color = ink, maxLines = 1, textAlign = TextAlign.Center, fontSize = font,
                    fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}

/**
 * Cells of a single choice that wrap in rows of near-equal counts: the chosen cell is filled with the soft accent. A segmented control whose
 * labels do not fit passes no label, because its title stands over it.
 */
@Composable
private fun NativeSceneChoices(
    label: String?,
    options: List<JSONObject>,
    enabled: Boolean,
    modifier: Modifier,
    selected: (Any) -> Boolean,
    choose: (Any) -> Unit,
) {
    val style = MaterialTheme.typography.labelLarge
    val colors = MaterialTheme.colorScheme
    // Rule 8: block corners and a soft outline.
    val shape = OPTION_SHAPE
    val cellGap = 8.dp
    val horizontalPadding = 8.dp
    val checkSize = 16.dp
    val labelGap = 4.dp
    val textWidth = widestLabel(options, style)
    val density = LocalDensity.current
    BoxWithConstraints(modifier.selectableGroup().semantics {
        if (label != null) contentDescription = label
        isTraversalGroup = true
    }) {
        val fit = with(density) {
            val minWidth = maxOf(48.dp.roundToPx(),
                textWidth + horizontalPadding.roundToPx() * 2 + checkSize.roundToPx() + labelGap.roundToPx())
            val gap = cellGap.roundToPx()
            if (constraints.hasBoundedWidth) ((constraints.maxWidth + gap) / (minWidth + gap)).coerceIn(1, options.size)
            else 1
        }
        // The rows get near-equal counts: 4 cells with room for 3 stand as 2 + 2, not 3 + 1 (job C2, fix list 1, F2).
        val rows = (options.size + fit - 1) / fit
        val columns = (options.size + rows - 1) / rows
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(cellGap)) {
            for (row in options.chunked(columns)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(cellGap)) {
                    for (option in row) {
                        val value = option.get("value")
                        val active = selected(value)
                        val foreground = if (active) colors.onPrimaryContainer else colors.onSurface
                        val textColor = if (enabled) foreground else foreground.copy(alpha = 0.38f)
                        val decoration = if (active) Modifier.background(colors.primaryContainer)
                            else Modifier.border(1.5.dp, colors.outlineVariant, shape)
                        Row(
                            Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).then(decoration)
                                .selectable(active, enabled = enabled, role = Role.RadioButton) { choose(value) }
                                .padding(horizontal = horizontalPadding, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(labelGap, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(checkSize)) {
                                if (active) AlphaIcon(Glyph.Check, Modifier.fillMaxSize(), color = textColor)
                            }
                            Text(option.getString("text"), color = textColor, style = style, textAlign = TextAlign.Center)
                        }
                    }
                    repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

/**
 * The stepper of a diagram (block 2 plan, C2): a label line, then a round button for the part before, the count of the present part, and a
 * round button for the next part. It shows no part name, because the picture names each part. Each button is a tap of the choice.
 */
@Composable
private fun NativeStepper(label: String, options: List<JSONObject>, enabled: Boolean, modifier: Modifier, selected: (Any) -> Boolean, choose: (Any) -> Unit) {
    val index = options.indexOfFirst { selected(it.get("value")) }.coerceAtLeast(0)
    // The host has the count words in Russian and English. A screen in another language shows the count with no word.
    val language = LocalMiniAppControlsLanguage.current?.substringBefore('-')
    val count = if (language == null || language == "ru" || language == "en") miniAppString(R.string.tool_part_count, index + 1, options.size)
        else "${index + 1} / ${options.size}"
    val previous = miniAppString(R.string.tool_page_previous, label)
    val next = miniAppString(R.string.tool_page_next, label)
    // Rule 8: the stepper is a tray, and its buttons are filled round buttons of the accent.
    val step: @Composable (Boolean, String, Int, Modifier) -> Unit = { open, name, to, look ->
        val icon: @Composable () -> Unit = { AlphaIcon(Glyph.Chevron, look.size(20.dp), color = LocalContentColor.current) }
        val click = { choose(options[to].get("value")) }
        val size = Modifier.size(48.dp).semantics { contentDescription = name }
        FilledIconButton(onClick = click, enabled = enabled && open, modifier = size) { icon() }
    }
    val before: @Composable () -> Unit = { step(index > 0, previous, index - 1, Modifier.graphicsLayer { scaleX = -1f }) }
    val after: @Composable () -> Unit = { step(index < options.lastIndex, next, index + 1, Modifier) }
    val tray = Modifier.clip(CircleShape).background(MaterialTheme.colorScheme.surfaceVariant)
    // On the stage: no label line and no count text, but one dot for each step between the buttons, at most 440 dp wide in the center
    // (Stage A, AH4). The label and the count stay as the accessible text.
    if (LocalLiveUi.current?.stage == true) {
        Box(modifier.fillMaxWidth().semantics { contentDescription = label; stateDescription = count }, contentAlignment = Alignment.Center) {
            Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().then(tray), verticalAlignment = Alignment.CenterVertically) {
                before()
                Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically) {
                    options.indices.forEach { step ->
                        val present = step == index
                        Box(Modifier.size(if (present) 10.dp else 6.dp).background(if (present) MaterialTheme.colorScheme.primary
                            else MaterialTheme.colorScheme.outline, CircleShape).testTag(STEP_DOT_TAG).semantics { this.selected = present; hideFromAccessibility() })
                    }
                }
                after()
            }
        }
        return
    }
    Column(modifier.semantics { contentDescription = label }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(label, style = MaterialTheme.typography.labelLarge)
        // The stepper spans the row (stage 7, F2): the button before at the start, the count in the middle, the next button at the end.
        Row(Modifier.fillMaxWidth().then(tray), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            before()
            Text(count, style = MaterialTheme.typography.titleMedium)
            after()
        }
    }
}

/** The test tag of each dot of a stepper on the stage. */
internal const val STEP_DOT_TAG = "stage_step_dot"

/**
 * The speed chip of the play row over the large stage picture (Stage A, AH5): the present speed, and a tap selects the next speed in the
 * order of the options, after the last the first (slow, normal, fast, slow). Its accessible name is the label of the speeds.
 */
@Composable
private fun NativeSpeedChip(label: String, options: List<JSONObject>, enabled: Boolean, modifier: Modifier, selected: (Any) -> Boolean, choose: (Any) -> Unit) {
    val index = options.indexOfFirst { selected(it.get("value")) }.coerceAtLeast(0)
    val present = options.getOrNull(index)?.getString("text").orEmpty()
    FilledTonalButton(onClick = { choose(options[(index + 1) % options.size].get("value")) }, enabled = enabled && options.isNotEmpty(),
        modifier = modifier.heightIn(min = 48.dp).semantics { contentDescription = label; stateDescription = present },
        // The tonal container has the tint of the picture card, so the chip takes the surface color.
        colors = ButtonDefaults.filledTonalButtonColors(MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.onSurface),
        contentPadding = PaddingValues(horizontal = 16.dp)) { Text(present, maxLines = 1) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun NativeDateRange(node:JSONObject,state:JSONObject,enabled:Boolean,modifier:Modifier,event:(String,Any?)->Unit) {
    val dates=ToolUiCatalog.value(state,node.getString("bind")) as JSONArray
    var open by remember {mutableStateOf(false)}
    val text=node.getString("text")
    AlphaButton(onClick={open=true},enabled=enabled,modifier=modifier.heightIn(min=48.dp), outlined = true) {Text("$text: ${dates.getString(0)} – ${dates.getString(1)}")}
    if(open && enabled) {
        val configuration = LocalConfiguration.current
        val shortWindow = configuration.screenHeightDp in 1..399
        val narrowWindow = configuration.screenWidthDp in 1..399
        val largeText = LocalDensity.current.fontScale >= 2f
        val initialStart = LocalDate.parse(dates.getString(0)).toEpochDay() * 86400000
        val initialEnd = LocalDate.parse(dates.getString(1)).toEpochDay() * 86400000
        val dismiss = { open = false }
        val cancel: @Composable () -> Unit = {
            TextButton(onClick = dismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) }
        }
        val apply: @Composable (Long?, Long?) -> Unit = { start, end ->
            val valid = start != null && end != null && start <= end
            TextButton(
                onClick = {
                    if (start != null && end != null && start <= end) {
                        val range = JSONArray()
                            .put(LocalDate.ofEpochDay(Math.floorDiv(start, 86400000L)).toString())
                            .put(LocalDate.ofEpochDay(Math.floorDiv(end, 86400000L)).toString())
                        event(node.getString("action"), range)
                        dismiss()
                    }
                },
                enabled = valid,
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(miniAppString(R.string.tool_generated_apply, text)) }
        }
        if (narrowWindow || shortWindow || largeText) {
            val start = rememberDatePickerState(initialSelectedDateMillis = initialStart, yearRange = 1..9999, initialDisplayMode = DisplayMode.Input)
            val end = rememberDatePickerState(initialSelectedDateMillis = initialEnd, yearRange = 1..9999, initialDisplayMode = DisplayMode.Input)
            val startDate = start.selectedDateMillis
            val endDate = end.selectedDateMillis
            val invalid = startDate != null && endDate != null && startDate > endDate
            // The date input of the picker is a text field too, so it takes the look of AlphaField.
            val fieldColors = DatePickerDefaults.colors(dateTextFieldColors = alphaFieldColors())
            val fields = remember { BringIntoViewRequester() }
            // In landscape the error line appears above the fields and pushes them down, under the keyboard. Show them again.
            LaunchedEffect(invalid) { if (invalid) { withFrameNanos {}; fields.bringIntoView() } }
            DateRangeInputDialog(text, dismiss, cancel, { apply(startDate, endDate) }) {
                val rangeError: @Composable () -> Unit = {
                    if (invalid) Text(
                        stringResource(R.string.tool_date_range_invalid), Modifier.padding(horizontal = 24.dp, vertical = 8.dp),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                val startInput: @Composable () -> Unit = {
                    Text(stringResource(R.string.tool_date_range_start), Modifier.padding(horizontal = 24.dp).semantics { heading() })
                    DatePicker(start, title = null, headline = null, showModeToggle = false, focusRequester = null, colors = fieldColors)
                }
                val endInput: @Composable () -> Unit = {
                    Text(stringResource(R.string.tool_date_range_end), Modifier.padding(horizontal = 24.dp).semantics { heading() })
                    DatePicker(end, title = null, headline = null, showModeToggle = false, focusRequester = null, colors = fieldColors)
                }
                if (narrowWindow || largeText && configuration.orientation == Configuration.ORIENTATION_PORTRAIT) {
                    startInput()
                    endInput()
                    rangeError()
                } else {
                    rangeError()
                    Row(Modifier.fillMaxWidth().bringIntoViewRequester(fields)) {
                        Column(Modifier.weight(1f)) { startInput() }
                        Column(Modifier.weight(1f)) { endInput() }
                    }
                }
            }
        } else {
            val picker = rememberDateRangePickerState(
                initialSelectedStartDateMillis = initialStart,
                initialSelectedEndDateMillis = initialEnd,
                yearRange = 1..9999,
            )
            val confirm: @Composable () -> Unit = { apply(picker.selectedStartDateMillis, picker.selectedEndDateMillis) }
            androidx.compose.material3.DatePickerDialog(onDismissRequest = dismiss, confirmButton = confirm, dismissButton = cancel) {
                DateRangePicker(picker, modifier = Modifier.heightIn(max = 500.dp), title = { Text(text, Modifier.padding(16.dp)) })
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun DateRangeInputDialog(
    title: String,
    dismiss: () -> Unit,
    cancel: @Composable () -> Unit,
    apply: @Composable () -> Unit,
    content: @Composable () -> Unit,
) {
    BasicAlertDialog(
        onDismissRequest = dismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp).widthIn(max = 560.dp).fillMaxWidth(),
    ) {
        Surface(shape = MaterialTheme.shapes.extraLarge, color = DatePickerDefaults.colors().containerColor) {
            Column {
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                    Text(title, Modifier.padding(horizontal = 24.dp, vertical = 12.dp), style = MaterialTheme.typography.titleMedium)
                    content()
                }
                FlowRow(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                ) {
                    cancel()
                    apply()
                }
            }
        }
    }
}

@Composable private fun NativeRouteStack(node: JSONObject, state: JSONObject, enabled: Boolean, modifier: Modifier,
    event: (String, Any?) -> Unit, render: @Composable (JSONObject) -> Unit) {
    val stack = ToolUiCatalog.routeStack(node, state)
    val canPop = stack.size > 1
    val inModalWindow = generateSequence(LocalView.current.parent) { it.parent }.any { it is DialogWindowProvider }
    val back = { event(node.getString("action"), JSONArray(stack)) }
    BackHandler(enabled = enabled && canPop && LocalRouteSystemBack.current && !inModalWindow, onBack = back)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (canPop) TextButton(onClick = back, enabled = enabled, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(miniAppString(R.string.tool_route_back))
        }
        key(stack) { render(ToolUiCatalog.routeChild(node, stack.last())) }
    }
}

@Composable private fun NativePager(node:JSONObject,state:JSONObject,enabled:Boolean,modifier:Modifier,event:(String,Any?)->Unit,render:@Composable (Int) -> Unit) {
    val count=node.getJSONArray("children").length();val current=(ToolUiCatalog.value(state,node.getString("bind")) as Number).toInt()
    val pages=rememberPagerState(initialPage=current,pageCount={count})
    val target by rememberUpdatedState(current);val active by rememberUpdatedState(enabled);val dispatch by rememberUpdatedState(event)
    var programmatic by remember {mutableStateOf(false)}
    LaunchedEffect(current,count) {programmatic=true;try {pages.scrollToPage(current)} finally {programmatic=false}}
    LaunchedEffect(pages) {snapshotFlow {pages.settledPage}.distinctUntilChanged().collect {if(active && !programmatic && it!=target)dispatch(node.getString("action"),it)}}
    Column(modifier,verticalArrangement=Arrangement.spacedBy(8.dp)) {
        val pageLabel = miniAppString(R.string.tool_page, current + 1, count)
        Text("${node.getString("text")}: ${current+1} / $count",Modifier.semantics {stateDescription=pageLabel})
        HorizontalPager(pages,Modifier.fillMaxWidth().height(node.optInt("viewportHeight",320).dp),userScrollEnabled=enabled,key={it}) {page->Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {render(page)}}
        Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
            TextButton(onClick={event(node.getString("action"),current-1)},enabled=enabled && current>0) {Text(miniAppString(R.string.tool_page_previous, node.getString("text")))}
            TextButton(onClick={event(node.getString("action"),current+1)},enabled=enabled && current<count-1) {Text(miniAppString(R.string.tool_page_next, node.getString("text")))}
        }
    }
}

/** The share of the window height that a stored picture of the Content Store can take: the title, the caption strip, and the input bar keep the rest. */
private const val STORED_PICTURE_SHARE = 0.56f

/** A stored picture of the Content Store, a bitmap or a vector picture: it fills the width at its own ratio, for any pixel size. */
@Composable internal fun StoredPictureFrame(modifier: Modifier, width: Int, height: Int, picture: @Composable (Modifier) -> Unit) {
    // The picture stays whole on a wide and low screen (an unfolded phone): its height is at most STORED_PICTURE_SHARE of the window.
    val highest = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp * STORED_PICTURE_SHARE).dp
    androidx.compose.foundation.layout.BoxWithConstraints(modifier.fillMaxWidth()) {
        val own = maxWidth * height / width
        picture(Modifier.fillMaxWidth().height(if (own < highest) own else highest))
    }
}
