package com.alpha.assistant.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.focus.focusRequester
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.InputChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.roundToIntRect
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.surfaces.AssistCapture
import com.alpha.assistant.data.Draft

internal class ComposerState(
    val maxText: Int,
    val send: () -> Unit,
    val cancel: () -> Unit,
) {
    var draft by mutableStateOf(Draft())
    var busy by mutableStateOf(false)
    var active by mutableStateOf(true)
    var cancellable by mutableStateOf(true)
    var contextError by mutableStateOf<String?>(null)

    fun deactivate() {
        active = false
        draft = draft.copy(id = Draft().id)
        contextError = null
    }
}

@Composable internal fun CourseComposer(
    model: ShellViewModel,
    destination: ComposerState,
    @StringRes placeholder: Int,
) {
    var contextOpen by remember(destination) { mutableStateOf(false) }
    var anchor by remember { mutableStateOf<ContextMenuAnchor?>(null) }
    Composer(model, { contextOpen = true }, destination = destination, placeholder = placeholder,
        label = placeholder, onContextAnchorChanged = { anchor = it }, settings = model::openAiSettings)
    if (contextOpen) ReviewedContextDialog(model, anchor, destination = destination) { contextOpen = false }
}

/** The message composer of the shell, the mini-app split, and the assistant half sheet.
 * [compact] puts the field and the round actions in one row and hides the other lines, while the keyboard takes most of a landscape window.
 * [settings] opens «Сервис ИИ». [memoryAccess] opens «Доступ ИИ к памяти». [liveVoice]: the full chat and the assistant sheet offer the voice mode and show its end status
 * (spec 5.1.2, 5.8, 5.11).
 * [focus] puts the cursor in the field and opens the keyboard, for a button that asks for the field.
 * [actions] replace the microphone and send buttons and get whether the draft can be sent. The voice mode screen passes its own. */
@Composable internal fun Composer(
    model: ShellViewModel,
    context: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    @StringRes placeholder: Int = R.string.composer_placeholder,
    onContextAnchorChanged: ((ContextMenuAnchor) -> Unit)? = null,
    destination: ComposerState? = null,
    @StringRes label: Int = R.string.composer_label,
    assistantInvocation: String? = null,
    requiresQuestion: Boolean = false,
    displayedCapture: AssistCapture? = null,
    settings: () -> Unit,
    memoryAccess: () -> Unit = {},
    liveVoice: Boolean = false,
    attach: Boolean = true,
    focus: Boolean = false,
    margin: PaddingValues = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
    actions: (@Composable (hasInput: Boolean) -> Unit)? = null,
) {
    val draft = model.composerDraft(destination)
    val privateTurn = destination != null && destination === model.memoryPage.question?.composer
    val correcting = destination != null && destination === model.agent.correction
    val searchFocus = androidx.compose.runtime.remember { androidx.compose.ui.focus.FocusRequester() }
    val keyboard = LocalSoftwareKeyboardController.current
    LaunchedEffect(focus) { if (focus) { searchFocus.requestFocus(); keyboard?.show() } }
    val historyTarget = model.historyTarget
    LaunchedEffect(historyTarget, destination) {
        if (destination == null && historyTarget?.draft == true && historyTarget.conversationId == model.snapshot.selectedId) {
            searchFocus.requestFocus()
            model.consumeHistoryTarget(historyTarget)
        }
    }
    fun updateDraft(update: (Draft) -> Draft) {
        val current = model.composerDraft(destination)
        if (current.id == draft.id) model.editComposerDraft(destination, update(current))
    }
    val busy = destination?.busy ?: (model.activeConversationId != null)
    val request = model.activeRequestMessageId.takeIf { model.activeConversationId == model.snapshot.selectedId }
    val cancel = if (destination != null) destination.cancel.takeIf { destination.busy && destination.cancellable }
        else request?.let { { model.cancelRequest(it) } }
    val send = { model.sendComposer(destination, assistantInvocation, displayedCapture) }
    val hasInput = draft.text.isNotBlank() || !requiresQuestion && draft.attachments.isNotEmpty()
    val startVoice = rememberVoiceStart(model, destination = destination, assistantInvocation = assistantInvocation,
        displayedCapture = displayedCapture)
    // In the assistant sheet, the first hand-off of a start carries the screen of the press (spec 5.11.4).
    val startLiveVoice = if (liveVoice) rememberLiveVoiceStart(model, assistantInvocation, displayedCapture) else null
    val ownsVoice = model.voiceBelongsTo(destination)
    val editable = destination == null || destination.active && !destination.busy
    Column(modifier.fillMaxWidth().padding(margin)) {
        if (destination == null && assistantInvocation == null && !model.liveVoice.active &&
            !model.voice.active && draft.attachments.isEmpty() && model.snapshot.selected?.refinementTargetId == null) {
            com.alpha.assistant.memory.ChatMemoryStatus(model.memoryPage, memoryAccess)
            if (!compact && draft.text.isBlank() && request == null)
                com.alpha.assistant.memory.ChatSuggestion(model.memoryPage.suggestions,model.snapshot.selectedId)
        }
        if (!compact) {
            Column(Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState())) {
                draft.attachments.forEach { attachment ->
                    ImagePreview(attachment)
                    val remove = stringResource(R.string.composer_remove_file, attachment.name)
                    InputChip(selected = true, enabled = editable, onClick = { updateDraft { it.copy(attachments = it.attachments - attachment) } },
                        label = { Text(attachment.name, maxLines = 1) }, leadingIcon = { AlphaIcon(Glyph.File) },
                        trailingIcon = { AlphaIcon(Glyph.Close) }, modifier = Modifier.semantics { contentDescription = remove })
                }
            }
            if (draft.attachments.isNotEmpty()) model.accountProvider?.let { provider ->
                Text(stringResource(R.string.res_send_attached, provider.displayName),
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp).then(PoliteLiveRegion),
                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = AlphaStyle.small)
            }
            // The permission guidance retries the start that asked for the microphone, also the voice mode start of a press.
            if (ownsVoice && model.voice.permissionRequired) MicrophonePermissionGuidance(model.voice,
                startLiveVoice?.takeIf { model.voiceModeDenied } ?: startVoice)
            else if (ownsVoice && !model.voice.active && model.voice.hasAttempted) ProvideTextStyle(MaterialTheme.typography.bodySmall) { VoiceStatus(model.voice) }
            if (liveVoice && !model.liveVoice.active && model.liveVoice.status.isNotBlank()) ProvideTextStyle(MaterialTheme.typography.bodySmall) {
                StatusLine(Glyph.Mic, MaterialTheme.colorScheme.onSurfaceVariant, model.liveVoice.status, PoliteLiveRegion)
                if (model.liveVoice.settingsRequired) TextButton(onClick = settings, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open_settings)) }
            }
            if (model.attachmentBusy) ProvideTextStyle(MaterialTheme.typography.labelSmall) { StatusLine(Glyph.File, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.composer_image_check)) }
        }
        val colors = MaterialTheme.colorScheme
        val fieldInteractions = remember { MutableInteractionSource() }
        val focused by fieldInteractions.collectIsFocusedAsState()
        Surface(shape = AlphaStyle.composer, color = colors.surfaceContainer,
            border = if (focused) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outline)) {
            BoxWithConstraints(Modifier.fillMaxWidth().padding(4.dp)) {
                val singleRow = compact || maxWidth >= 270.dp && LocalDensity.current.fontScale < 1.4f
                Column {
                    if (ownsVoice && model.voice.active) InlineVoiceRecorder(model)
                    else {
                        @Composable fun AddContext() {
                            if (correcting) {
                                RoundAction(Glyph.Close, stringResource(R.string.res_cancel_edit), model.agent::cancelRevision,
                                    enabled = !busy)
                                return
                            }
                            if (privateTurn) {
                                RoundAction(Glyph.Lock, stringResource(R.string.res_local_cancel), model.memoryPage::endQuestion)
                                return
                            }
                            if (!attach) return
                            val anchorModifier = if (onContextAnchorChanged == null) Modifier else Modifier.onGloballyPositioned { button ->
                                val row = checkNotNull(button.parentLayoutCoordinates)
                                onContextAnchorChanged(ContextMenuAnchor(
                                    button.boundsInWindow().roundToIntRect(),
                                    row.boundsInWindow().roundToIntRect(),
                                ))
                            }
                            Box(anchorModifier) {
                                RoundAction(Glyph.Clip, stringResource(R.string.composer_add_context), context, enabled = editable)
                            }
                        }
                        @Composable fun VoiceAndSend() {
                            if (actions != null) { actions(hasInput); return }
                            if (cancel != null) {
                                RoundAction(Glyph.Stop, stringResource(R.string.composer_stop), cancel, primary = destination != null || !hasInput)
                            } else {
                                RoundAction(Glyph.Mic, stringResource(R.string.composer_voice), startVoice,
                                    enabled = editable && !busy && !model.attachmentBusy && !model.voice.active)
                            }
                            if (cancel == null || destination == null && hasInput) {
                                Spacer(Modifier.width(5.dp))
                                // The disabled send button becomes the voice mode button (spec 5.1.2). A course composer has a destination.
                                if (startLiveVoice != null && destination == null && !hasInput && model.accountProvider == AiProvider.OPENAI) {
                                    RoundAction(Glyph.Voice, stringResource(R.string.live_voice), startLiveVoice, primary = true,
                                        enabled = editable && !model.attachmentBusy)
                                } else RoundAction(Glyph.Send, stringResource(if (correcting) R.string.agent_revise else R.string.composer_send), send, primary = true,
                                    enabled = editable && !model.attachmentBusy && hasInput)
                            }
                        }
                        // The field keeps one call place in both layouts, so a change of compact keeps its focus and the keyboard.
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            if (singleRow) AddContext()
                            val composerLabel = stringResource(if (correcting) R.string.agent_edit_instruction else label)
                            // The vertical space is inside the decoration, so the field node keeps the 48 dp minimum height.
                            // In compact, the shell column above the keyboard limits the height, and the field scrolls inside it.
                            BasicTextField(value = draft.text, enabled = editable, interactionSource = fieldInteractions, onValueChange = { text -> updateDraft { it.copy(text = text) } }, modifier = Modifier.weight(1f).focusRequester(searchFocus).heightIn(max = 120.dp).padding(horizontal = 6.dp).semantics { contentDescription = composerLabel }, textStyle = MaterialTheme.typography.bodyLarge.copy(color = MaterialTheme.colorScheme.onSurface), cursorBrush = SolidColor(MaterialTheme.colorScheme.primary), decorationBox = { inner ->
                                Box(Modifier.heightIn(min = 48.dp).padding(vertical = 4.dp), contentAlignment = Alignment.CenterStart) {
                                    if (draft.text.isEmpty()) Text(stringResource(if (correcting) R.string.agent_edit_instruction else placeholder), color = colors.onSurfaceVariant,
                                        style = MaterialTheme.typography.bodyLarge, maxLines = if (singleRow) 1 else Int.MAX_VALUE, overflow = TextOverflow.Ellipsis)
                                    inner()
                                }
                            })
                            if (singleRow) VoiceAndSend()
                        }
                        if (!singleRow) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            AddContext()
                            Spacer(Modifier.weight(1f))
                            VoiceAndSend()
                        }
                    }
                }
            }
        }
    }
}

@Composable internal fun RoundAction(glyph: Glyph, label: String, action: () -> Unit, primary: Boolean = false, enabled: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    // A circle of 40 dp in a touch target of 48 dp (target `.round`): the node of the label keeps the 48 dp.
    FilledIconButton(onClick = action, enabled = enabled, modifier = Modifier.size(48.dp).semantics { contentDescription = label }.padding(4.dp),
        colors = IconButtonDefaults.filledIconButtonColors(containerColor = if (primary) colors.primary else colors.surfaceVariant,
            contentColor = if (primary) colors.onPrimary else colors.onSurface,
            disabledContainerColor = colors.surfaceVariant, disabledContentColor = colors.onSurfaceVariant)) {
        AlphaIcon(glyph, color = LocalContentColor.current)
    }
}
