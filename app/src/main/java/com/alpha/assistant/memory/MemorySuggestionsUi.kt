package com.alpha.assistant.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.platform.LocalContext
import android.text.format.DateUtils
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaField
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.fromTalk

internal val personalAreas = MemoryArea.entries.filterNot { it == MemoryArea.INBOX }
private val RememberMode.label get() = when (this) {
    RememberMode.MANUAL -> R.string.suggest_manual
    RememberMode.SUGGEST -> R.string.suggest_review_mode
    RememberMode.AUTOMATIC -> R.string.suggest_auto
}
private val RememberMode.description get() = when (this) {
    RememberMode.MANUAL -> R.string.suggest_manual_hint
    RememberMode.SUGGEST -> R.string.suggest_review_hint
    RememberMode.AUTOMATIC -> R.string.suggest_auto_hint
}

@Composable private fun Note(text: String) {
    Text(text, style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable private fun SuggestionEntry.sender(): String {
    val provider = proposal.provider?.displayName
    return when {
        provider == null -> stringResource(R.string.suggest_from_local)
        proposal.device -> stringResource(R.string.suggest_from_both,provider)
        else -> provider
    }
}

@Composable internal fun ChatSuggestion(state: SuggestionState, chat: String?) {
    // The chat itself shows a card or a receipt from the talk.
    val item = state.inChat(chat)?.takeUnless { it.fromTalk } ?: return
    EntryCard(state,item,inline = true)
}

@Composable private fun EntryCard(state: SuggestionState, item: SuggestionEntry, inline: Boolean = false) {
    val colors = MaterialTheme.colorScheme
    val saved = item.record != null
    val title = if (saved) R.string.suggest_saved else R.string.suggest_ask
    Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(AlphaStyle.card)
        .background(if (inline) colors.primaryContainer.copy(alpha = .55f) else colors.surfaceContainer)
        .border(1.dp,colors.outlineVariant,AlphaStyle.card).padding(start = 14.dp,end = 12.dp,top = 10.dp,bottom = 4.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AlphaIcon(if (saved) Glyph.Check else item.area.icon, Modifier.size(20.dp),accent = true)
            Text(stringResource(title),style = AlphaStyle.heading)
        }
        Text(item.text,style = AlphaStyle.body,maxLines = if (inline) 2 else 5,overflow = TextOverflow.Ellipsis)
        val source = stringResource(R.string.suggest_source,stringResource(item.area.label),item.sender())
        val displayed = if (inline) source else {
            val date = DateUtils.formatDateTime(LocalContext.current,item.created,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
            stringResource(R.string.suggest_source,source,date)
        }
        Note(displayed)
        Row(Modifier.fillMaxWidth(),horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            if (saved) {
                if (inline) TextButton({ state.hide(item) },enabled = !state.busy) { Text(stringResource(R.string.suggest_hide)) }
                TextButton({ state.undo(item) },enabled = !state.busy) { Text(stringResource(R.string.suggest_undo)) }
            } else {
                TextButton({ state.dismiss(item) },enabled = !state.busy) { Text(stringResource(R.string.suggest_dismiss)) }
                Spacer(Modifier.width(6.dp))
                AlphaButton({ state.review(item) },enabled = !state.busy,contentPadding = PaddingValues(horizontal = 16.dp,vertical = 8.dp)) {
                    Text(stringResource(R.string.suggest_review))
                }
            }
        }
        if (inline) state.notice?.let { Note(stringResource(it)) }
    }
}

@Composable private fun ModelSwitch(title: Int, hint: Int, selected: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).toggleable(value = selected, enabled = enabled, role = Role.Switch, onValueChange = change)
        .padding(vertical = 4.dp),verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(title),style = AlphaStyle.heading)
            Note(stringResource(hint))
        }
        Switch(checked = selected,onCheckedChange = null,enabled = enabled)
    }
}

@Composable private fun Entries(state: SuggestionState, entries: List<SuggestionEntry>, title: Int, hint: Int) {
    if (entries.isEmpty()) return
    var limit by remember { mutableIntStateOf(3) }
    Text(stringResource(title),style = AlphaStyle.readingSection)
    entries.take(limit).forEach { item -> key(item.id) { EntryCard(state,item) } }
    if (entries.size > limit) TextButton({ limit += 6 }) { Text(stringResource(R.string.suggest_more)) }
    Note(stringResource(hint))
}

@Composable internal fun RememberPanel(page: MemoryPageState) {
    val state = page.suggestions
    if (page.space.id != SELF) return
    if (page.temporary) {
        Column {
            Text(stringResource(R.string.cloud_temporary),style = AlphaStyle.body)
            TextButton({ page.changeTemporary(false) }) { Text(stringResource(R.string.cloud_resume)) }
        }
        return
    }
    if (!state.ready) {
        TextButton(page::refresh) { Text(stringResource(R.string.suggest_unavailable)) }
        return
    }
    val colors = MaterialTheme.colorScheme
    val rules = state.book.rules
    var editing by remember(rules.version) { mutableStateOf<MemoryArea?>(null) }
    val enabled = state.available && !state.busy && !page.busy
    Column(Modifier.fillMaxWidth(),verticalArrangement = Arrangement.spacedBy(13.dp)) {
        if (!state.testing && state.editing == null) state.notice?.let { Note(stringResource(it)) }
        Entries(state,state.book.pending,R.string.suggest_pending,R.string.suggest_queue_hint)
        Text(stringResource(R.string.suggest_intro),style = AlphaStyle.readingBody)
        Column(Modifier.fillMaxWidth().clip(AlphaStyle.card).background(colors.surfaceContainer)
            .border(1.dp,colors.outlineVariant,AlphaStyle.card)) {
            personalAreas.forEachIndexed { index, area ->
                if (index > 0) HorizontalDivider(color = colors.outlineVariant)
                val mode = rules.mode(area)
                DirectoryRow(area.icon,stringResource(area.label),stringResource(mode.label),
                    accent = mode == RememberMode.AUTOMATIC,enabled = enabled) { editing = area }
            }
        }
        Text(stringResource(R.string.suggest_sources),style = AlphaStyle.readingSection)
        ModelSwitch(R.string.suggest_on_device,R.string.suggest_on_device_hint,rules.local,enabled) {
            state.configure(rules.copy(local = it))
        }
        ModelSwitch(R.string.suggest_cloud,R.string.suggest_cloud_hint,rules.cloud,enabled) {
            state.configure(rules.copy(cloud = it))
        }
        Note(stringResource(R.string.suggest_policy_help))
        if (rules.local) AlphaButton(state::tryLocal,Modifier.fillMaxWidth(),enabled,outlined = true) {
            AlphaIcon(Glyph.Lock,Modifier.size(18.dp),accent = true)
            Spacer(Modifier.width(7.dp))
            Text(stringResource(R.string.suggest_trial))
        }
        Entries(state,state.book.recent,R.string.suggest_history,R.string.suggest_history_hint)
    }
    editing?.let { area ->
        ModeDialog(area,rules.mode(area),dismiss = { editing = null }) { mode ->
            editing = null
            state.configure(rules.copy(modes = rules.modes + (area to mode)))
        }
    }
}

@Composable private fun ModeDialog(area: MemoryArea, initial: RememberMode, dismiss: () -> Unit, apply: (RememberMode) -> Unit) {
    var choice by remember(area,initial) { mutableStateOf(initial) }
    val colors = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(area.label),style = AlphaStyle.readingSection) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Note(stringResource(R.string.suggest_area_help))
                for (mode in RememberMode.entries) {
                    val selected = mode == choice
                    Row(Modifier.fillMaxWidth().clip(AlphaStyle.card)
                        .background(if (selected) colors.primaryContainer else Color.Transparent)
                        .selectable(selected,role = Role.RadioButton) { choice = mode }.padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        RadioButton(selected,onClick = null)
                        Column(Modifier.weight(1f),verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stringResource(mode.label),style = AlphaStyle.heading)
                            Note(stringResource(mode.description))
                        }
                    }
                }
                Note(stringResource(R.string.suggest_auto_limit))
            }
        },
        confirmButton = { AlphaButton({ apply(choice) },enabled = choice != initial) { Text(stringResource(R.string.cloud_apply)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
@Composable internal fun SuggestionDialogs(state: SuggestionState) {
    if (!state.available) return
    val item = state.editing
    if (item == null && !state.testing) return
    val title = when {
        item == null -> R.string.suggest_trial
        item.previous != null -> R.string.suggest_correction
        else -> R.string.suggest_review_title
    }
    val max = if (item == null) 2000 else 512
    AlertDialog(
        onDismissRequest = state::close,
        title = { Text(stringResource(title),style = AlphaStyle.readingSection) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (item == null) Note(stringResource(R.string.suggest_trial_hint))
                else {
                    Note(stringResource(R.string.suggest_source,stringResource(item.area.label),item.sender()))
                    item.previous?.let { previous ->
                        Text(stringResource(R.string.suggest_previous),style = AlphaStyle.label)
                        Text(previous.text,style = AlphaStyle.body)
                    }
                }
                AlphaField(state.text,{ if (it.length <= max) state.text = it },
                    modifier = Modifier.fillMaxWidth(),enabled = !state.busy,minLines = 2,maxLines = 5,
                    label = { Text(stringResource(if (item == null) R.string.suggest_text else R.string.suggest_reviewed_note)) })
                if (item != null) {
                    if (item.previous == null) Box {
                        var open by remember(item.id) { mutableStateOf(false) }
                        OutlinedButton({ open = true },enabled = !state.busy) {
                            AlphaIcon(state.area.icon, Modifier.size(19.dp),accent = true)
                            Spacer(Modifier.width(8.dp))
                            Text(stringResource(state.area.label))
                            Spacer(Modifier.width(8.dp))
                            AlphaIcon(Glyph.Down, Modifier.size(16.dp),accent = true)
                        }
                        DropdownMenu(open,{ open = false }) {
                            personalAreas.forEach { area ->
                                DropdownMenuItem(text = { Text(stringResource(area.label)) },
                                    leadingIcon = { AlphaIcon(area.icon) },
                                    onClick = { state.area = area; open = false })
                            }
                        }
                    }
                    Note(stringResource(R.string.suggest_before_save))
                } else if (state.busy) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Note(stringResource(R.string.suggest_finding))
                }
                state.notice?.let { Text(stringResource(it),color = MaterialTheme.colorScheme.error,style = AlphaStyle.small) }
            }
        },
        confirmButton = {
            AlphaButton({
                if (item == null) state.analyze(state.text)
                else state.accept(item,state.text,state.area)
            },enabled = !state.busy && state.text.isNotBlank()) {
                Text(stringResource(if (item == null) R.string.suggest_find else R.string.memory_save))
            }
        },
        dismissButton = { TextButton(state::close) { Text(stringResource(R.string.cancel)) } },
    )
}
