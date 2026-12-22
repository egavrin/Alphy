package com.alpha.assistant.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.RunLine
import com.alpha.assistant.ui.SwitchRow
import com.alpha.assistant.ui.rememberAgreement
import com.alpha.assistant.ui.savedCounts
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable private fun CloudRule.label(recipient: MemoryRecipient?) = when (mode) {
    CloudMode.DEVICE -> stringResource(R.string.cloud_local)
    CloudMode.ASK -> stringResource(R.string.cloud_ask)
    CloudMode.AUTOMATIC, CloudMode.PROACTIVE -> if (recipient == this.recipient && recipient != null)
        stringResource(if (mode == CloudMode.PROACTIVE) R.string.cloud_short_prepare else R.string.cloud_short_auto, recipient.provider.displayName)
    else stringResource(R.string.cloud_inactive)
}

@Composable private fun Help(text: String) {
    Text(text, style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable internal fun CloudMemoryPanel(state: MemoryPageState) {
    if (state.space.id != SELF) return
    val recipient = state.recipient
    val colors = MaterialTheme.colorScheme
    val book = state.cloudRules
    var editing by remember(book.version, recipient) { mutableStateOf<MemoryArea?>(null) }
    var showCount by remember(book.version) { mutableIntStateOf(0) }
    var confirmOff by remember(book.version) { mutableStateOf(false) }
    val manual = MemoryArea.ME !in book.areas && state.facts.orEmpty().any { it.manualChatReview && it.id !in book.records }
    val canRevoke = manual || book.areas.values.any { it.mode != CloudMode.DEVICE } ||
        book.records.values.any { it.rule.mode != CloudMode.DEVICE }
    val exceptions = remember(book, state.facts) {
        state.facts.orEmpty().filter { it.id in book.records && it.cloudEligible }
    }
    val scope = rememberCoroutineScope()
    val agree = rememberAgreement(state) { choice ->
        if (recipient != null) scope.launch {
            withContext(Dispatchers.IO) {
                // As with each change of a rule, an older request stops at once.
                state.store.revokeApprovals()
                choice.areas.forEach { state.store.agree(it, recipient, choice.includeSaved, System.currentTimeMillis()) }
            }
            state.refresh()
        }
    }
    // Each change on this page can start or stop the background work.
    var planned by remember { mutableStateOf(book.version) }
    LaunchedEffect(book.version) {
        if (planned.isNotEmpty() && planned != book.version) withContext(Dispatchers.IO) {
            AgentJobs.plan(state.store)
            MemoryJobs.reschedule(state.store)
        }
        planned = book.version
    }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(stringResource(R.string.cloud_memory_intro), style = AlphaStyle.readingBody)
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            AlphaIcon(if (recipient == null || state.temporary) Glyph.Lock else Glyph.Cloud, Modifier.size(21.dp), accent = true)
            Text(when {
                state.temporary -> stringResource(R.string.cloud_temporary)
                recipient == null -> stringResource(R.string.cloud_no_account)
                else -> stringResource(R.string.cloud_recipient, recipient.provider.displayName)
            }, style = AlphaStyle.label)
        }
        if (state.temporary) TextButton({ state.changeTemporary(false) }) { Text(stringResource(R.string.cloud_resume)) }
        Column(Modifier.fillMaxWidth().clip(AlphaStyle.card).background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, AlphaStyle.card)) {
            for (area in MemoryArea.entries.filterNot { it == MemoryArea.INBOX }) {
                if (area != MemoryArea.ME) HorizontalDivider(color = colors.outlineVariant)
                val count = exceptions.count { it.details.area == area }
                val rule = book.areas[area] ?: CloudRule.device
                val label = if (manual && area == MemoryArea.ME) stringResource(R.string.cloud_legacy) else rule.label(recipient)
                DirectoryRow(area.icon, stringResource(area.label),
                    if (count == 0) label else stringResource(R.string.cloud_overrides, label, count),
                    accent = !state.temporary && rule.effective(recipient) != CloudMode.DEVICE,
                    enabled = !state.busy && !state.temporary) {
                    editing = area
                }
            }
        }
        Help(stringResource(R.string.cloud_policies_help))
        if (!state.temporary) {
            exceptions.take(showCount).forEach { fact ->
                key(fact.id) { CloudRecordControl(state, fact, fact.title) }
            }
            if (showCount < exceptions.size) TextButton({ showCount += 8 }) {
                Text(stringResource(if (showCount == 0) R.string.cloud_show_exceptions else R.string.cloud_show_more))
            }
        }
        Help(stringResource(R.string.cloud_limit))
        if (!state.temporary) BackgroundRuns(state)
        if (canRevoke) OutlinedButton({ confirmOff = true }, modifier = Modifier.fillMaxWidth(), enabled = !state.busy) {
            Text(stringResource(R.string.cloud_turn_off))
        }
    }
    if (confirmOff) AlertDialog(
        onDismissRequest = { confirmOff = false },
        title = { Text(stringResource(R.string.cloud_turn_off_title), style = AlphaStyle.readingSection) },
        text = { Text(stringResource(R.string.cloud_turn_off_hint)) },
        confirmButton = { AlphaButton({
            confirmOff = false
            state.disableCloudMemory(book.version)
        }) { Text(stringResource(R.string.cloud_turn_off_confirm)) } },
        dismissButton = { TextButton({ confirmOff = false }) { Text(stringResource(R.string.cancel)) } },
    )
    editing?.let { area ->
        PolicyDialog(stringResource(area.label), area, recipient, book.areas[area] ?: CloudRule.device,
            inherited = null, dismiss = { editing = null }, saved = savedCounts(state, setOf(area))?.get(area)) { rule ->
            editing = null
            if (rule?.mode == CloudMode.PROACTIVE) agree(CardChoice.Allow(setOf(area), rule.includeSaved))
            else state.changeCloudPolicy(area, null, CloudChoice(book.version, rule))
        }
    }
}

@Composable internal fun CloudRecordControl(
    state: MemoryPageState, fact: MemoryFact, title: String = stringResource(R.string.cloud_record),
) {
    if (state.temporary || state.space.id != SELF) return
    val book = state.cloudRules
    val recipient = state.recipient
    val override = book.records[fact.id]?.rule
    val inherited = book.areas[fact.details.area] ?: if (fact.manualChatReview) CloudRule(CloudMode.ASK) else CloudRule.device
    val manual = fact.manualChatReview && fact.details.area !in book.areas && override == null
    RuleControl(state, title, fact.details.area, recipient, override, inherited, manual) {
        state.changeCloudPolicy(fact.details.area, fact, CloudChoice(book.version, it))
    }
}

@Composable internal fun CloudDraftControl(state: MemoryPageState, draft: MemoryDraft) {
    if (state.temporary || state.space.id != SELF || draft.area == MemoryArea.INBOX || draft.file != null ||
        draft.seed.origin != Origin.STATEMENT || draft.seed.privateHistory || draft.seed.inferred ||
        draft.seed.sourceId != null || draft.seed.processing != Processing.READY ||
        draft.original != null && (!draft.original.cloudEligible || draft.area != draft.seed.area)) return
    val book = state.cloudRules
    val legacy = draft.review && draft.original?.manualChatReview == true && draft.area !in book.areas
    val inherited = book.areas[draft.area] ?: if (legacy) CloudRule(CloudMode.ASK) else CloudRule.device
    val override = if (draft.cloudChoice != null) draft.cloudChoice.rule else book.records[draft.original?.id]?.rule
    RuleControl(state, stringResource(R.string.cloud_record), draft.area, state.recipient, override, inherited,
        legacy && override == null) { rule ->
        state.updateDraft(draft.copy(cloudChoice = CloudChoice(book.version, rule)))
    }
}

@Composable private fun RuleControl(
    state: MemoryPageState, title: String, area: MemoryArea, recipient: MemoryRecipient?,
    override: CloudRule?, inherited: CloudRule, manual: Boolean, change: (CloudRule?) -> Unit,
) {
    var open by remember(area, recipient, state.cloudRules.version) { mutableStateOf(false) }
    val rule = override ?: inherited
    val label = rule.label(recipient)
    val local = rule.effective(recipient) == CloudMode.DEVICE
    DirectoryRow(if (local) Glyph.Lock else Glyph.Cloud, title, when {
        manual -> stringResource(R.string.cloud_manual_record)
        override == null -> stringResource(R.string.cloud_record_inherit, label)
        else -> label
    }, accent = !local, enabled = !state.busy && state.cloudRules.version.isNotEmpty()) {
        open = true
    }
    if (open) PolicyDialog(stringResource(R.string.cloud_record_title), area, recipient, override, inherited,
        dismiss = { open = false }) { selected -> open = false; change(selected) }
}

@Composable private fun PolicyDialog(
    title: String, area: MemoryArea, recipient: MemoryRecipient?, initial: CloudRule?, inherited: CloudRule?,
    dismiss: () -> Unit, saved: Int? = null, confirm: (CloudRule?) -> Unit,
) {
    var choice by remember(initial, recipient) { mutableStateOf(initial) }
    // [agree] writes the time of a new agreement.
    val prepare = recipient?.let { choice?.takeIf { it.mode == CloudMode.PROACTIVE && it.recipient == recipient } ?: CloudRule(CloudMode.PROACTIVE, it, grantedAt = 0) }
    val auto = recipient?.let { CloudRule(CloudMode.AUTOMATIC, it) }
    val active = choice?.recipient == null || choice?.recipient == recipient
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title, style = AlphaStyle.readingSection) },
        text = {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Help(stringResource(if (inherited == null) R.string.cloud_area_scope else R.string.cloud_record_only))
                @Composable fun Option(value: CloudRule?, label: Int, hint: String, enabled: Boolean = true) {
                    val chosen = choice == value && enabled
                    Row(Modifier.fillMaxWidth().clip(AlphaStyle.card)
                        .background(if (chosen) MaterialTheme.colorScheme.primaryContainer else androidx.compose.ui.graphics.Color.Transparent)
                        .selectable(chosen, enabled, Role.RadioButton) { choice = value }
                        .heightIn(min = 52.dp).padding(horizontal = 10.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp)) {
                        RadioButton(chosen, onClick = null, enabled = enabled)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(stringResource(label), style = AlphaStyle.label)
                            Help(hint)
                        }
                    }
                }
                if (inherited != null) Option(null, R.string.cloud_area_default, inherited.label(recipient))
                Option(CloudRule.device, R.string.cloud_local, stringResource(R.string.cloud_local_hint))
                Option(CloudRule(CloudMode.ASK), R.string.cloud_ask, stringResource(R.string.cloud_ask_hint))
                Option(auto, R.string.cloud_auto, if (recipient == null) stringResource(R.string.cloud_no_account)
                    else stringResource(R.string.cloud_auto_hint, recipient.provider.displayName), enabled = auto != null)
                if (inherited == null) {
                    Option(prepare, R.string.cloud_prepare, if (recipient == null) stringResource(R.string.cloud_no_account)
                        else stringResource(R.string.cloud_prepare_hint, recipient.provider.displayName), enabled = prepare != null)
                    val rule = choice?.takeIf { active && it.mode == CloudMode.PROACTIVE }
                    if (rule != null && saved != null && saved > 0)
                        SwitchRow(stringResource(R.string.talk_allow_saved, saved), rule.includeSaved, true) { choice = rule.copy(includeSaved = it) }
                }
                if (active && choice?.mode?.automatic == true) {
                    if (inherited == null && area in setOf(MemoryArea.HEALTH, MemoryArea.FINANCES, MemoryArea.PEOPLE, MemoryArea.WORK))
                        Text(stringResource(R.string.cloud_sensitive), style = AlphaStyle.label)
                    Help(stringResource(R.string.cloud_private_hint))
                }
                Help(stringResource(R.string.cloud_scope_detail))
            }
        },
        confirmButton = { AlphaButton({ confirm(choice) }, enabled = active) { Text(stringResource(R.string.cloud_apply)) } },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Each background request, newest first. */
@Composable private fun BackgroundRuns(state: MemoryPageState) {
    val updates by goalUpdates.collectAsState()
    val runs by produceState(emptyList<RunRecord>(), state.facts, updates) {
        value = withContext(Dispatchers.IO) { runCatching { state.store.runRecords() }.getOrDefault(emptyList()) }
    }
    var count by remember { mutableIntStateOf(5) }
    Text(stringResource(R.string.cloud_runs), Modifier.semantics { heading() }, style = AlphaStyle.heading)
    if (runs.isEmpty()) Help(stringResource(R.string.cloud_runs_none))
    runs.take(count).forEach { RunLine(it) }
    if (runs.size > count) TextButton({ count += 20 }) { Text(stringResource(R.string.cloud_show_more)) }
}

/** Shown before typing and before send, including after app restart. Pausing uses the existing no-memory mode. */
@Composable internal fun ChatMemoryStatus(state: MemoryPageState) {
    if (state.space.id != SELF) return
    val recipient = state.recipient ?: return
    val rules = state.cloudRules
    val mode = remember(rules, recipient) { rules.accessFor(recipient) }
    if (mode == CloudMode.DEVICE) return
    val paused = state.temporary
    val colors = MaterialTheme.colorScheme
    val label = when {
        paused -> stringResource(R.string.vault_temporary)
        mode == CloudMode.AUTOMATIC -> stringResource(R.string.cloud_status_auto, recipient.provider.displayName)
        else -> stringResource(R.string.cloud_status_ask, recipient.provider.displayName)
    }
    Row(Modifier.fillMaxWidth().padding(start = 8.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AlphaIcon(if (paused) Glyph.Lock else Glyph.Cloud, Modifier.size(18.dp), color = colors.onSurfaceVariant)
        Text(label, Modifier.weight(1f), style = AlphaStyle.small, color = colors.onSurfaceVariant)
        TextButton({ state.changeTemporary(!paused) }) {
            Text(stringResource(if (paused) R.string.cloud_resume else R.string.cloud_pause), style = AlphaStyle.label)
        }
    }
}
