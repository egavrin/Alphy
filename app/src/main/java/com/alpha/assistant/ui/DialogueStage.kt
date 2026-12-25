package com.alpha.assistant.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.material3.TextButton
import com.alpha.assistant.agent.AgentPhase
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.clickable
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.voice.sentenceEnd
import com.alpha.assistant.cloud.validSourceUrl
import com.alpha.assistant.agent.AgentPlanCard
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.images.GeneratedImage
import com.alpha.assistant.images.LocalGeneratedImageMaxHeight
import com.alpha.assistant.tools.ArtifactSnapshot
import com.alpha.assistant.tools.CoveredToolSurface
import com.alpha.assistant.tools.DIALOGUE_WIDE_DP
import com.alpha.assistant.tools.DialogueTitle
import com.alpha.assistant.tools.LocalNodeMark
import com.alpha.assistant.tools.LocalStagePhotos
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.tools.MiniAppActions
import com.alpha.assistant.tools.LocalSoundGate
import com.alpha.assistant.tools.MiniAppContent
import com.alpha.assistant.tools.StagePreview
import com.alpha.assistant.tools.STAGE_FIT_MARK
import com.alpha.assistant.tools.StagePreviewContent
import com.alpha.assistant.tools.dialogueSplit
import com.alpha.assistant.tools.VoicePress
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.three.ThreeScenePane
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.VoiceEngine
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filter
import org.json.JSONObject

/**
 * A card of the voice mode that the stage shows: a card that waits for a tap (an error or an unsent request with its retry, or the
 * refinement choices), or a finished answer with a generated image, which the voice cannot speak. The voice speaks each other result, and
 * the stage shows the app of a hand-off, so the stage shows no other card (plan D, Da1 Step 0, Da2 ruling 3).
 */
internal fun showsOnTheStage(message: Message): Boolean = message.status !in unfinishedStatuses &&
    (message.status != "complete" || message.refinementChoices.isNotEmpty() || message.attachments.any { it.mime == GeneratedImage.ATTACHMENT })

/**
 * The fixed text of a failed request on the stage for the group of its error [code], with what the person can say next (plan "one scene",
 * decision 22). The groups of no answer and too big are those of a failed full generation (LiveVoiceBridge.fullFailed).
 */
@StringRes internal fun stageError(code: String): Int = when {
    // First, because auth is also a code of no answer. The card of a key error has the settings button.
    code in com.alpha.assistant.cloud.KEY_ERRORS -> R.string.stage_error_key
    code == "search_no_usable_results" || code == "source_attribution" -> R.string.stage_error_search
    code == "image_generation" -> R.string.stage_error_image
    code in LiveVoiceBridge.NO_ANSWER_CODES || code.startsWith("http_") -> R.string.stage_error_no_answer
    code in LiveVoiceBridge.TOO_BIG_CODES -> R.string.stage_error_too_big
    else -> R.string.stage_error_other
}

/**
 * The stage height around the drawing of an app: the padding, the kind label, the title, the first control, and the gaps (Da2 ruling 1).
 * The label and the title take about 120 dp, and a slider with its label, the tallest first control, about 105 dp.
 * Gate 3 (2026-11-21): at the fold size a template at its caps scrolled 5.8 dp, with a 266 dp drawing that its width limits on a 534 dp
 * stage, and its title, its control label, and two rows of options took about 274 dp.
 */
private val STAGE_TEXT_HEIGHT = 276.dp

/** The side padding of a stage item that is not an app column, such as a chat card or a 3D scene: the column padding «medium» of an app (F1). */
private val STAGE_ITEM_INSET = Modifier.padding(horizontal = 12.dp)
/** The height that the image of a stage card leaves for its text, its padding, and the padding of the stage. */
private val CARD_TEXT_ROOM = 140.dp

/** The room of a stored 3D scene that is not the scene: the paddings of the stage, its title, and the gap under the title. */
private val STORED_SCENE_ROOM = 72.dp

/** The canvas height of an app on a stage of [maxHeight]. The stage preview and its cost test use the same height. */
internal fun stageCanvasHeight(maxHeight: Dp, fold: Boolean): Dp = (if (fold) maxHeight - STAGE_TEXT_HEIGHT else maxHeight * 0.65f).coerceIn(120.dp, 560.dp)

/**
 * The preview that the stage draws in place of [tool] (Task 16): an uncommitted one, or a committed one until the stage holds its stored
 * revision, because the stage tool and the tool list change after the commit. While [changing], an uncommitted frame of [tool] does not
 * draw, so the old scene and the frames of its change never mix (plan "one scene", decision 22).
 */
private fun StagePreview.covers(tool: ToolRecord?, changing: Boolean): Boolean =
    if (revision == null) !changing || tool?.id != toolId else tool == null || tool.id != toolId || tool.revision < revision

/** True while an operation of [chat] changes [tool]: the draft of that tool is stored, and the message of the operation still waits for it. */
private fun changing(model: ShellViewModel, chat: Conversation?, tool: ToolRecord?): Boolean = tool != null && chat != null &&
    model.tools.drafts.any { draft -> draft.toolId == tool.id && chat.messages.any { it.toolOperationId == draft.id && it.status == "generating" } }

/** The alpha of the old scene while its change runs (plan "one scene", decision 22). */
private const val CHANGING_ALPHA = 0.45f

/** How long a new part keeps its mark. */
private const val NEW_PART_MS = 1_000L

/**
 * The JSON text of each topmost node of [ui] with no node of [old] in it: a node whose text [old] does not have, or whose children are all
 * such nodes. So a changed text is new, and a new row around an old part is not. A [ui] that is new as a whole marks nothing.
 */
private fun newNodes(old: String, ui: String): Set<String> {
    fun children(node: JSONObject) = node.optJSONArray("children")?.let { list -> List(list.length()) { list.getJSONObject(it) } }.orEmpty()
    val known = HashSet<String>()
    fun index(node: JSONObject) { known += node.toString(); children(node).forEach(::index) }
    index(JSONObject(old))
    val found = HashSet<String>()
    fun new(node: JSONObject): Boolean {
        val inner = children(node)
        val fresh = inner.map(::new)
        val whole = if (inner.isEmpty()) node.toString() !in known else fresh.all { it }
        if (!whole) inner.filterIndexed { index, _ -> fresh[index] }.forEach { found += it.toString() }
        return whole
    }
    new(JSONObject(ui))
    return found
}

/**
 * The new parts of [tool] (decision 22): the nodes of its UI that its revision before did not have, for [NEW_PART_MS] after the stage shows
 * the new revision. The first revision of an app on the stage marks nothing.
 */
@Composable private fun newParts(tool: ToolRecord?): Set<String> {
    // The record of the last composition, so a new revision compares with the newest UI of the revision before it.
    val last = remember(tool?.id) { arrayOf(tool) }
    val parts = remember(tool?.id, tool?.revision) {
        last[0]?.takeIf { tool != null && it.revision != tool.revision }?.let { newNodes(it.ui, checkNotNull(tool).ui) }.orEmpty()
    }
    SideEffect { last[0] = tool }
    var marked by remember(parts) { mutableStateOf(parts) }
    if (parts.isNotEmpty()) LaunchedEffect(parts) { delay(NEW_PART_MS); marked = emptySet() }
    return marked
}

/** The mark of a new part: an accent fill behind it with its state description, and a scroll of the stage that brings the part into view. */
@Composable private fun newPartMark(): Modifier {
    val inView = remember { BringIntoViewRequester() }
    var measured by remember { mutableStateOf(IntSize.Zero) }
    // The gap of the stage around the part comes into view too, so the part and its mark do not touch the strip.
    val gap = with(LocalDensity.current) { 12.dp.toPx() }
    // One frame first, so the part has its place and its size on the stage (the date fields of NativeToolUi.kt do the same).
    LaunchedEffect(inView) { withFrameNanos {}; inView.bringIntoView(Rect(-gap, -gap, measured.width + gap, measured.height + gap)) }
    val label = stringResource(R.string.stage_new_part)
    val tint = MaterialTheme.colorScheme.primary.copy(alpha = 0.24f)
    val shape = MaterialTheme.shapes.medium
    // Draw-only and behind the part, so the mark moves nothing and covers no text. An outline on a text line crossed its first letter.
    return Modifier.bringIntoViewRequester(inView).onSizeChanged { measured = it }.semantics { stateDescription = label }.drawBehind {
        val outset = 4.dp.toPx()
        translate(-outset, -outset) {
            drawOutline(shape.createOutline(Size(size.width + 2 * outset, size.height + 2 * outset), layoutDirection, this), tint)
        }
    }
}

/** True when the stage shows an app, a preview, or a generated picture, and not the large character. The voice then takes one row under it. */
internal fun stageShowsApp(model: ShellViewModel): Boolean =
    model.stageToolId != null || model.tools.stagePreviews.current != null || model.liveWorkCard != null ||
        model.snapshot.selected?.messages?.find { it.id == model.liveVoiceCardId }?.let { showsOnTheStage(it) && hasPicture(it) } == true

private fun hasPicture(message: Message) = message.attachments.any { it.mime == GeneratedImage.ATTACHMENT }

/** The work card of the stage while a hand-off searches or builds a screen with no frame yet (plan "one scene", decision 21). */
@Composable private fun StageWorkCard(text: String) {
    Surface(Modifier.fillMaxWidth().testTag("stage_work_card"), shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(text, style = MaterialTheme.typography.titleMedium)
            LinearProgressIndicator(Modifier.fillMaxWidth())
        }
    }
}

/** Playing a queued reply and hearing sound are separate events. Only the play head drives the speaking state. */
@Composable private fun voiceState(model: ShellViewModel): ResonanceState {
    val voice = model.liveVoice
    val sound by remember(voice) { derivedStateOf { voice.playbackAudible } }
    val plan = model.agent.plan?.takeUnless { it.id == model.liveHiddenPlan }?.phase
    return when {
        sound -> ResonanceState.Speaking
        voice.phase == LivePhase.CONNECTING -> ResonanceState.Preparing
        voice.userSpeaking && voice.microphoneActive -> ResonanceState.Listening
        plan == AgentPhase.REVIEW || plan == AgentPhase.NEEDS_PERMISSION || plan == AgentPhase.NEEDS_SELECTION ->
            ResonanceState.Waiting
        plan == AgentPhase.RUNNING || model.liveWorkCard != null -> ResonanceState.Working
        model.liveVoiceWorking -> ResonanceState.Preparing
        voice.phase == LivePhase.SPEAKING || voice.phase == LivePhase.WAITING -> ResonanceState.Waiting
        voice.microphoneActive -> ResonanceState.Listening
        else -> ResonanceState.Ready
    }
}

@Composable private fun VoiceMark(model: ShellViewModel, size: Dp) {
    val state = voiceState(model)
    val preview = model.tools.stagePreviews.current?.frame?.spec
    val record = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
    val lesson = preview?.kitScene ?: record?.let { remember(it.spec) { ToolSpec.availablePersisted(it.spec)?.kitScene } }
    val context = when {
        model.agent.plan?.let { it.id != model.liveHiddenPlan } == true -> ResonanceContext.Control
        model.liveWalking || lesson == true -> ResonanceContext.Learning
        preview != null || record != null -> ResonanceContext.Creation
        else -> ResonanceContext.Chat
    }
    val voice = model.liveVoice
    Resonance(Modifier.size(size).testTag("live_voice_character"), state, context) {
        if (state == ResonanceState.Speaking) voice.playbackLevel * 6f else voice.level
    }
}

/** The text of the state of the voice. The microphone is off when nothing runs and nobody can speak. */
@Composable private fun voiceStatus(model: ShellViewModel): Int {
    val voice = model.liveVoice
    val state = voiceState(model)
    // Keep word boundaries out of the live region. Resonance still uses the current PCM level on every frame.
    val inReply = voice.phase == LivePhase.SPEAKING && (state == ResonanceState.Speaking || state == ResonanceState.Waiting)
    var heard by remember(voice, inReply) { mutableStateOf(false) }
    var betweenWords by remember(voice, inReply) { mutableStateOf(false) }
    if (inReply) LaunchedEffect(state) {
        if (state == ResonanceState.Speaking) {
            heard = true
            betweenWords = true
        } else if (heard) {
            delay(180)
            betweenWords = false
        }
    }
    // Between two words and between two sentences of a walk, the status stays (plan "one scene", decision 17).
    val walks = model.liveWalking && !voice.userSpeaking && (voice.phase == LivePhase.LISTENING || voice.phase == LivePhase.SPEAKING)
    return if (walks) R.string.live_voice_speaking else when (state) {
        ResonanceState.Speaking -> R.string.live_voice_speaking
        ResonanceState.Listening -> R.string.live_voice_listening
        ResonanceState.Working -> R.string.live_voice_working
        ResonanceState.Preparing -> when {
            voice.phase != LivePhase.CONNECTING -> R.string.res_status_preparing
            voice.openAiOnly -> R.string.live_voice_connecting
            else -> R.string.res_status_voice_start
        }
        ResonanceState.Waiting -> when (voice.phase) {
            LivePhase.WAITING -> if (voice.userMuted) R.string.live_voice_mic_off else R.string.live_voice_waiting_name
            LivePhase.SPEAKING -> when {
                betweenWords -> R.string.live_voice_speaking
                heard -> R.string.res_voice_paused
                else -> R.string.res_playback_starting
            }
            else -> R.string.res_status_review
        }
        else -> R.string.live_voice_mic_off
    }
}

/** The state of the microphone beside [status], which can already say that the microphone is off. */
@Composable private fun MicrophoneState(model: ShellViewModel, status: Int) {
    val on = model.liveVoice.microphoneActive && !model.liveVoice.userMuted
    if (on || status != R.string.live_voice_mic_off) Text(stringResource(if (on) R.string.live_voice_mic_on else R.string.live_voice_mic_off),
        PoliteLiveRegion, color = MaterialTheme.colorScheme.onSurfaceVariant, style = AlphaStyle.small, textAlign = TextAlign.Center)
}

@Composable internal fun VoiceHeading(model: ShellViewModel, compact: Boolean = false) {
    val voice = model.liveVoice
    val status = voiceStatus(model)
    val colors = MaterialTheme.colorScheme
    val interrupt = if (voice.stopsByTap) Modifier.clickable(
        onClickLabel = stringResource(R.string.live_voice_tap_stop), onClick = voice::tapStop,
    ) else Modifier
    Column(Modifier.fillMaxWidth().then(interrupt).padding(horizontal = 16.dp, vertical = if (compact) 2.dp else 12.dp)
        .testTag("dialogue_strip_status"), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (!compact) Text(stringResource(R.string.app_name), style = AlphaStyle.title)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally), itemVerticalAlignment = Alignment.CenterVertically) {
            if (compact) VoiceMark(model, 28.dp)
            Text(stringResource(status), PoliteLiveRegion, style = if (compact) AlphaStyle.label else AlphaStyle.heading, textAlign = TextAlign.Center)
            MicrophoneState(model, status)
        }
        if (!compact && voice.microphoneActive && !voice.userMuted) {
            Text(stringResource(if (voice.openAiOnly) R.string.res_audio_openai else R.string.res_transcript_openai),
                color = colors.onSurfaceVariant, style = AlphaStyle.small, textAlign = TextAlign.Center)
        }
    }
}

/**
 * The stage of the voice mode (plan D, Da1): all the space above the strip. It shows a card that waits for a tap and the plan of the
 * chat, then the app of the latest hand-off. Before the first app, it shows only the Alphy character, and the strip shows the status.
 */
@Composable internal fun DialogueStage(model: ShellViewModel, chat: Conversation?, cardActions: MiniAppActions, openTool: (String) -> Unit,
    openAutomation: (String) -> Unit, settings: () -> Unit, modifier: Modifier) {
    var shareText by rememberSaveable { mutableStateOf<String?>(null) }
    var linkError by remember { mutableStateOf(false) }
    val tool = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
    val previews = model.tools.stagePreviews
    val changing = changing(model, chat, tool)
    val preview = previews.current?.takeIf { it.covers(tool, changing) }
    val parts = newParts(tool)
    // A committed preview seeds the drawing of its stored revision, which the stage now holds.
    val seed = previews.current?.takeIf { tool != null && it.toolId == tool.id && it.revision == tool.revision }
    // A committed preview whose app never reached the stage, such as at the end of the mode, seeds no later stage.
    DisposableEffect(previews) { onDispose { previews.current?.toolId?.let(previews::drawn) } }
    val fold = LocalConfiguration.current.smallestScreenWidthDp >= DIALOGUE_WIDE_DP
    val uriHandler = LocalUriHandler.current
    BoxWithConstraints(modifier.fillMaxWidth().testTag("dialogue_stage").pointerInput(model) { reportTouches(model::liveStageTouch) }) {
        // A drawing takes the height that the other parts of the stage leave, in one layout pass: the stage gives its column the height of the
        // stage plus STAGE_FIT_MARK, each part above the app and each padding takes its part of it, and the column of the app (DialogueColumns)
        // gives its drawing what is left. A drawing with no side part is the large picture at each width (Stage A, AH1 and AH2). On a phone a
        // square picture with a side part fits too (stage 6, F1). Other apps, 3D scenes, and two columns keep canvasHeight and an unbounded column.
        val shown = preview?.frame?.spec ?: tool?.let { remember(it.spec, it.ui, it.state) { ToolSpec.availablePersisted(it) } }
        // Only a screen of the template photos shows the photo card, in the place of its picture (photo skip, R3 and R4). With no photo, the
        // card goes, and the screen shows its title and caption.
        val photos = if (AppFilePrompt.isPhotos(shown?.appFile)) stagePhotos(model, preview, tool)?.takeUnless { it.gone } else null
        val split = shown?.let { remember(it.ui) { dialogueSplit(it.ui) } }
        val large = split?.drawing == true && split.side.isEmpty() || photos != null
        val fit = shown != null && (photos != null || split?.drawing == true && !shown.threeScene &&
            (large || !fold && shown.surfaces.values.singleOrNull()?.let { it.width == it.height } == true))
        val stageHeight = constraints.maxHeight
        // The large picture card has a side padding of 8 dp, or 16 dp on a wide stage (AH2): each stage app has that gutter, and the card reaches
        // past the padding of its app column, which stays around the other parts. So a title or a control keeps its place when a side part comes (F1).
        val gutter = if (maxWidth >= 600.dp) 16.dp else 8.dp
        // The card of the voice mode on the stage. A card with a generated image stands in place of the scene, so the character goes too.
        val card = chat?.messages?.find { it.id == model.liveVoiceCardId }?.takeIf(::showsOnTheStage)
        val picture = card?.let(::hasPicture) == true
        // In a short space, such as landscape with the keyboard, the decorative character goes.
        val character = if (picture) null else if (model.openCard() != null) 72.dp.takeIf { maxHeight >= 96.dp }
            else minOf(160.dp, maxHeight / 4).takeIf { it >= 48.dp }
        val pictureHeight = (maxHeight - CARD_TEXT_ROOM).coerceAtLeast(120.dp)
        // The canvas height of an open mini-app (FocusedToolPane), less at the fold size so the first control fits above the strip (Da2 ruling 1).
        val canvasHeight = stageCanvasHeight(maxHeight, fold)
        // A stored scene has no controls, so it takes the height that the stage leaves under its title (the owner's pictures, 2026-12-02).
        val sceneHeight = (maxHeight - STORED_SCENE_ROOM).coerceAtLeast(120.dp)
        val photoSlot: (@Composable (Dp) -> Unit)? = remember(photos, uriHandler) {
            photos?.let { card -> { height -> PhotoCardContent(card, height - PHOTO_DOTS_HEIGHT) { url ->
                if (validSourceUrl(url)) runCatching { uriHandler.openUri(url) }.onFailure { linkError = true } else linkError = true
            } } }
        }
        // Under the last part of the large picture less space stays (AH2).
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
            .layout { measurable, outer ->
                val placeable = measurable.measure(if (fit) outer.copy(maxHeight = stageHeight + STAGE_FIT_MARK) else outer)
                layout(placeable.width, placeable.height) { placeable.place(0, 0) }
            }.heightIn(min = maxHeight)
            .padding(start = gutter, end = gutter, top = 12.dp, bottom = if (large) 8.dp else 12.dp), horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(15.dp, if (stageShowsApp(model)) Alignment.Top else Alignment.CenterVertically)) {
            if (chat != null) {
                card?.let { message ->
                    // The image of the card fits the stage with the text of the card: on a wide stage a square image is taller than the stage.
                    Box(STAGE_ITEM_INSET) { CompositionLocalProvider(LocalGeneratedImageMaxHeight provides pictureHeight) {
                        ChatMessageItem(model, chat, message, cardActions, openTool, openAutomation, showLivePreviews = true,
                            pairedToolId = null, pairedDraftId = null, share = { shareText = it }, settings = settings,
                            linkError = { linkError = true }, errorText = stringResource(stageError(message.errorCode)))
                    } }
                }
                // The plan of the chat, as the chat list shows it. A later hand-off keeps it while it waits for a tap.
                // A waiting plan card of an earlier subject leaves the stage, and the chat keeps it (plan "one scene", decision 21).
                model.agent.plan?.takeIf { it.conversationId == chat.id && it.id != model.liveHiddenPlan }?.let { Box(STAGE_ITEM_INSET) { AgentPlanCard(model.agent, it) } }
            }
            val work = model.liveWorkCard
            // The frame of a searched data form shows under the work card (move A).
            if (preview != null && work != null) Box(STAGE_ITEM_INSET) { StageWorkCard(work) }
            // The photo card of a screen of photos stands in the place of its picture (photo skip, R4).
            CompositionLocalProvider(LocalStagePhotos provides photoSlot) { when {
                preview != null -> StagePreviewContent(preview.frame, canvasHeight)
                work != null -> Box(STAGE_ITEM_INSET) { StageWorkCard(work) }
                // One layer that stays while the change runs, so the app keeps its frames and timers (ToolEngine.acceptDraft).
                // A new stepped scene stays hidden until it shows step 1, so no frame shows its stored answer first (Alpha 52, K3).
                tool != null -> Column(Modifier.graphicsLayer { alpha = if (model.liveOpening == tool.id) 0f else if (changing) CHANGING_ALPHA else 1f }
                    .then(if (changing) Modifier.testTag("stage_dimmed") else Modifier),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(15.dp)) {
                    val mark: (@Composable (JSONObject) -> Modifier)? = remember(parts) {
                        if (parts.isEmpty()) null else { node -> if (node.toString() in parts) newPartMark() else Modifier }
                    }
                    CompositionLocalProvider(LocalNodeMark provides mark, LocalSoundGate provides model::liveSound) {
                        StageApp(model.tools, tool, cardActions, canvasHeight, model.livePresses, seed, changing, sceneHeight)
                    }
                }
                else -> character?.let { VoiceMark(model, it) }
            } }
        }
    }
    shareText?.let { ShareTextToNotes(it) { shareText = null } }
    if (linkError) ChatLinkErrorDialog { linkError = false }
}

/**
 * The photo card of the screen that the stage shows (photo card plan, R2 and R3): the card of the request of a preview, else the card of the
 * stored screen. A stored screen whose card the model does not hold gets its stored set from the model.
 */
@Composable private fun stagePhotos(model: ShellViewModel, preview: StagePreview?, tool: ToolRecord?): PhotoCard? {
    val own = model.requestPhotos?.takeIf { card -> preview != null && card.owns(preview.operationId) }
    // A preview of a new screen has no tool yet, so it shows no card of the screen under it.
    val id = (if (preview != null) preview.toolId else tool?.id).takeIf { own == null }
    // A new voice mode empties the card while the stage can keep the same screen, so the empty card loads the set again.
    LaunchedEffect(id, model.screenPhotos) { if (id != null) model.showPhotosOf(id) }
    return own ?: model.screenPhotos?.takeIf { id != null && it.toolId == id }
}

/**
 * Reports each touch of the stage (plan "one scene", Task 6). A touch is down while any pointer is down. A cancel ends it, and so does
 * the end of the stage. It only watches, in the first pass, and takes no event, so each control, scroll, and drawing keeps its input.
 */
private suspend fun PointerInputScope.reportTouches(report: (Boolean) -> Unit) {
    awaitPointerEventScope {
        var down = false
        try {
            while (true) {
                val pressed = awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }
                if (pressed != down) { down = pressed; report(pressed) }
            }
        } finally { if (down) report(false) }
    }
}

/**
 * The app of the stage, drawn as an open mini-app draws it (FocusedToolPane): a 3D scene, a drawing with its host, or the app. The app draws
 * its title after its kind label. A 3D scene and a closed app draw no app, so the stage gives them the title. While [changing], its controls
 * are off.
 */
@Composable private fun StageApp(controller: ToolController, tool: ToolRecord, actions: MiniAppActions, canvasHeight: Dp,
    presses: Flow<VoicePress>?, seed: StagePreview?, changing: Boolean, sceneHeight: Dp = canvasHeight) {
    val spec = remember(tool.spec, tool.ui, tool.state) { ToolSpec.availablePersisted(tool) }
    val voicePresses = remember(presses, tool.id) { presses?.filter { it.toolId == tool.id } }
    if (spec == null || spec.threeScene) DialogueTitle(spec?.title ?: ToolSpec.storedTitle(tool.spec), STAGE_ITEM_INSET)
    if (spec == null) { Text(stringResource(R.string.tool_closed_format), STAGE_ITEM_INSET); return }
    val enabled = !changing && !controller.busy && !actions.covers(tool.id)
    val host = if (!spec.threeScene && spec.surfaces.isNotEmpty()) remember(controller, tool.id, tool.revision) { controller.artifactHost(tool) }
        else null
    // An app with no drawing of its own takes no seed, so its committed preview ends at once.
    if (seed != null && host == null) LaunchedEffect(seed) { controller.stagePreviews.drawn(tool.id) }
    val drawingSeed = remember(seed) { seed?.frame?.drawing?.let { ArtifactSnapshot(tool, 0, JSONObject(it)) } }
    var snapshot by remember(host) { mutableStateOf<ArtifactSnapshot?>(null) }
    val content: @Composable () -> Unit = {
        MiniAppContent(controller, tool, tool, spec.title, enabled, graphicsHost = host, graphicsSnapshot = snapshot,
            liveAllowed = !actions.covers(tool.id), allowVideo = true, dialogueTitle = spec.title, voicePresses = voicePresses)
    }
    when {
        spec.threeScene -> Box(STAGE_ITEM_INSET) {
            ThreeScenePane(controller, tool, spec, if (spec.storedScene != null) sceneHeight else canvasHeight, null, enabled, voicePresses)
        }
        // The drawing keeps its frames and timers while a change of its app runs: the save of the change takes the newest state (ToolEngine.acceptDraft).
        host != null -> CoveredToolSurface(tool, spec, true, canvasHeight, host, actions, drawingSeed = drawingSeed, content = content,
            input = !changing) {
            snapshot = it
            // Only a live snapshot of the committed revision ends the seed: a late one of the old revision would leave an empty frame.
            if (seed != null && it.tool.revision == seed.revision) controller.stagePreviews.drawn(tool.id)
        }
        else -> content()
    }
}

/** The lines of the place of the words of the voice. */
private const val SPEECH_LINES = 2

/**
 * The end of [text] that [fits]: the whole text, else the rest from the first sentence start that fits, else «…» and the rest from the first
 * word that fits (a sentence longer than the place). So the newest words stay in view, and the line never starts inside a word or a sentence.
 */
internal fun speechTail(text: String, fits: (String) -> Boolean): String {
    if (fits(text)) return text
    sentenceEnd.findAll(text).map { text.substring(it.range.last + 1) }.firstOrNull(fits)?.let { return it }
    val words = Regex("""\s+""").findAll(text).map { "…" + text.substring(it.range.last + 1) }
    return words.firstOrNull(fits) ?: ("…" + text.substringAfterLast(' '))
}

/** The words that the voice speaks now (plan D, Da3). A screen reader skips them, because the voice speaks them. */
@Composable private fun SpeechLine(voice: VoiceEngine) {
    if (voice.speech.isEmpty()) return
    val style = MaterialTheme.typography.bodyMedium
    val text = voice.speech.trim()
    val measurer = rememberTextMeasurer()
    // A fixed place of two lines: the stage does not move with each word, and one line showed one word after each wrap.
    BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 6.dp)) {
        val width = constraints.maxWidth
        val shown = remember(text, width, style) {
            speechTail(text) { measurer.measure(it, style, constraints = Constraints(maxWidth = width)).lineCount <= SPEECH_LINES }
        }
        // The node keeps the whole text (Alpha 54, S5): the outer semantics sets the text after the one of the shown part.
        Text(shown, Modifier.fillMaxWidth().height(with(LocalDensity.current) { style.lineHeight.toDp() } * SPEECH_LINES).clipToBounds()
            .testTag("live_voice_speech").semantics { this.text = AnnotatedString(text); hideFromAccessibility() },
            color = MaterialTheme.colorScheme.onSurface, style = style)
    }
}

@Composable private fun RowScope.VoiceControl(icon: Glyph, label: Int, description: Int, primary: Boolean = false, action: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val name = stringResource(description)
    Column(Modifier.weight(if (primary) .75f else 1.125f).clip(AlphaStyle.card)
        .clickable(role = Role.Button, onClick = action).semantics { contentDescription = name }
        .padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.size(58.dp).clip(AlphaStyle.pill).background(if (primary) colors.primary else colors.primaryContainer),
            contentAlignment = Alignment.Center) {
            AlphaIcon(icon, Modifier.size(28.dp), color = if (primary) colors.onPrimary else colors.onSurface)
        }
        Text(stringResource(label), style = AlphaStyle.small, textAlign = TextAlign.Center)
    }
}

/**
 * The state of the voice and its controls in one row, so an app or a picture gets the height of the stage. A large font puts the controls
 * under the state. While the voice speaks, the state is the button that interrupts it.
 */
@Composable private fun VoiceBar(model: ShellViewModel, onEnd: () -> Unit, type: () -> Unit) {
    val voice = model.liveVoice
    val status = voiceStatus(model)
    @Composable fun State(modifier: Modifier) {
        val interrupt = if (voice.stopsByTap) Modifier.clickable(role = Role.Button, onClick = voice::tapStop) else Modifier
        Row(modifier.clip(AlphaStyle.block).then(interrupt).heightIn(min = 48.dp).testTag("dialogue_strip_status"),
            horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            VoiceMark(model, 28.dp)
            Column {
                Text(stringResource(status), PoliteLiveRegion, style = AlphaStyle.label)
                if (voice.stopsByTap) Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    AlphaIcon(Glyph.Pause, Modifier.size(14.dp), accent = true)
                    Text(stringResource(R.string.res_voice_interrupt), color = MaterialTheme.colorScheme.primary, style = AlphaStyle.small)
                } else MicrophoneState(model, status)
            }
        }
    }
    @Composable fun Controls() = Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        MicrophoneAction(voice)
        RoundAction(Glyph.Stop, stringResource(R.string.live_voice_end), onEnd, primary = true)
        RoundAction(Glyph.Keyboard, stringResource(R.string.res_type), type)
    }
    val place = Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 4.dp, bottom = 8.dp)
    if (LocalDensity.current.fontScale < 1.4f) Row(place, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        State(Modifier.weight(1f))
        Controls()
    } else Column(place) {
        State(Modifier.fillMaxWidth())
        Box(Modifier.align(Alignment.CenterHorizontally)) { Controls() }
    }
}

@Composable private fun MicrophoneAction(voice: VoiceEngine) =
    RoundAction(if (voice.userMuted) Glyph.MicOff else Glyph.Mic,
        stringResource(if (voice.userMuted) R.string.live_voice_unmute else R.string.live_voice_mute), { voice.mute(!voice.userMuted) })

@Composable internal fun DialogueStrip(model: ShellViewModel, compact: Boolean, onEnd: () -> Unit, openContext: () -> Unit,
    settings: () -> Unit, onContextAnchorChanged: (ContextMenuAnchor?) -> Unit) {
    val voice = model.liveVoice
    var typing by rememberSaveable { mutableStateOf(false) }
    // Not saved: after a rotation the field stays, and the keyboard opens only when the person wants it.
    var focus by remember { mutableStateOf(false) }
    val type = { typing = true; focus = true }
    val correction = model.agent.correction
    val full = stageShowsApp(model)
    val field = typing || compact || correction != null
    Column(Modifier.fillMaxWidth().testTag("dialogue_strip"), horizontalAlignment = Alignment.CenterHorizontally) {
        if (full && field) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        if (compact || full && field) VoiceHeading(model, compact = true)
        val step = model.liveStoreStep
        if (step == null) SpeechLine(voice)
        else Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundAction(Glyph.Back, stringResource(R.string.store_step_back), { model.moveStoreStep(-1) }, enabled = step.first > 1)
            Box(Modifier.weight(1f)) { SpeechLine(voice) }
            RoundAction(Glyph.Next, stringResource(R.string.store_step_next), { model.moveStoreStep(1) })
        }
        if (voice.note.isNotEmpty()) Text(voice.note, Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)
            .testTag("live_voice_note").then(PoliteLiveRegion), color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = MaterialTheme.typography.labelMedium)
        if (voice.stopsByTap && !compact && (!full || field)) TextButton(voice::tapStop) {
            AlphaIcon(Glyph.Pause, accent = true)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.res_voice_interrupt))
        }
        if (!field && full) VoiceBar(model, onEnd, type)
        else if (!field) {
            Row(Modifier.widthIn(max = 440.dp).fillMaxWidth().padding(horizontal = 8.dp, vertical = 18.dp),
                horizontalArrangement = Arrangement.SpaceEvenly) {
                VoiceControl(if (voice.userMuted) Glyph.MicOff else Glyph.Mic, R.string.access_microphone,
                    if (voice.userMuted) R.string.live_voice_unmute else R.string.live_voice_mute) { voice.mute(!voice.userMuted) }
                VoiceControl(Glyph.Stop, R.string.res_stop, R.string.live_voice_end, primary = true, action = onEnd)
                VoiceControl(Glyph.Keyboard, R.string.res_type, R.string.res_type, action = type)
            }
        } else {
            if (typing && !compact && correction == null) TextButton({ typing = false; focus = false }) { Text(stringResource(R.string.res_resume_voice)) }
            Composer(model, openContext, compact = compact, destination = correction, focus = focus,
                onContextAnchorChanged = onContextAnchorChanged, settings = settings) { hasInput ->
                if (correction?.busy == true) {
                    RoundAction(Glyph.Stop, stringResource(R.string.composer_stop), correction.cancel, primary = true)
                } else if (correction != null) {
                    RoundAction(Glyph.Send, stringResource(R.string.agent_revise), { model.sendComposer(correction) },
                        primary = true, enabled = hasInput && !model.attachmentBusy)
                } else if (hasInput) {
                    RoundAction(Glyph.Send, stringResource(R.string.composer_send), model::sendLiveTyped, primary = true,
                        enabled = !model.attachmentBusy)
                    Spacer(Modifier.width(5.dp))
                }
                MicrophoneAction(voice)
                Spacer(Modifier.width(5.dp))
                RoundAction(Glyph.Stop, stringResource(R.string.live_voice_end), onEnd, primary = !hasInput)
            }
        }
    }
}
