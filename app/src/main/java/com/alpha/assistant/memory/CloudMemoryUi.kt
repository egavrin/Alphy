package com.alpha.assistant.memory

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable internal fun rememberAccess(state: MemoryPageState): MemoryAccessView {
    val rules = state.cloudRules
    val facts = state.facts
    val recipient = state.recipient
    return remember(rules, facts, recipient) { MemoryAccessView(rules, facts, recipient) }
}

/** One sentence from the present rules: who can use the memory of the owner, and which part of it. */
@Composable internal fun accessStatus(state: MemoryPageState, access: MemoryAccessView = rememberAccess(state)): String {
    val provider = state.recipient?.provider?.displayName
    if (provider == null || !access.shared)
        return stringResource(if (access.oldKey) R.string.access_none_key else R.string.access_none)
    if (state.temporary) return stringResource(R.string.access_paused)
    if (access.automatic.isEmpty() && access.open.isNotEmpty()) return stringResource(R.string.access_ask, provider)
    val records = stringResource(R.string.access_records)
    val names = access.modes.keys.associateWith { stringResource(it.label) }
    val closed = access.modes.keys - access.automatic
    if (closed.isEmpty() && !access.hidden) return stringResource(R.string.access_all, provider)
    // An open record in a closed area makes "everything except" untrue.
    if (closed.size <= access.automatic.size && !access.granted) return stringResource(R.string.access_except, provider,
        (closed.map(names::getValue) + listOfNotNull(records.takeIf { access.hidden })).joinToString(", "))
    val only = stringResource(R.string.access_only, provider,
        (access.automatic.map(names::getValue) + listOfNotNull(records.takeIf { access.granted })).joinToString(", "))
    return if (access.hidden) only + " " + stringResource(R.string.access_records_hidden) else only
}

@Composable internal fun accessGlyph(state: MemoryPageState, access: MemoryAccessView = rememberAccess(state)) =
    if (access.shared) Glyph.Cloud else Glyph.Lock

@Composable private fun CloudMode.title() = stringResource(when (this) {
    CloudMode.PROACTIVE -> R.string.access_prepare
    CloudMode.ASK -> R.string.access_ask_each
    CloudMode.AUTOMATIC, CloudMode.DEVICE -> R.string.access_answers
})

internal class AreaChoice<M>(val mode: M, val title: String, val hint: String)

/**
 * One choice for all open areas, and one switch for each area. When the areas differ, no choice is selected and each open area names its mode.
 * [modes] has null for a closed area.
 */
@Composable internal fun <M> AreaRules(choices: List<AreaChoice<M>>, modes: Map<MemoryArea, M?>, enabled: Boolean,
    choose: (M) -> Unit, change: (MemoryArea, Boolean) -> Unit, detail: @Composable () -> Unit = {}) {
    val open = modes.values.filterNotNull()
    val common = open.distinct().singleOrNull()
    if (open.isNotEmpty()) AlphaCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(vertical = 6.dp).selectableGroup()) {
            for (choice in choices) Row(Modifier.fillMaxWidth().selectable(choice.mode == common, enabled, Role.RadioButton) {
                if (choice.mode != common) choose(choice.mode)
            }.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
                RadioButton(choice.mode == common, onClick = null, enabled = enabled)
                Column(Modifier.weight(1f)) {
                    Text(choice.title, style = AlphaStyle.label)
                    Muted(choice.hint)
                }
            }
        }
        detail()
    }
    Text(stringResource(R.string.access_areas), Modifier.padding(top = 4.dp).semantics { heading() }, style = AlphaStyle.heading)
    AlphaCard(Modifier.fillMaxWidth()) {
        modes.entries.forEachIndexed { index, (area, mode) ->
            if (index > 0) HorizontalDivider(Modifier.padding(start = 48.dp), color = MaterialTheme.colorScheme.outlineVariant)
            SwitchRow(stringResource(area.label), mode != null, enabled, Modifier.padding(horizontal = 14.dp),
                hint = if (mode != null && common == null) choices.first { it.mode == mode }.title else null, icon = area.icon) { change(area, it) }
        }
    }
}

/** The one place where the owner sees and changes what the connected service can use. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable internal fun AccessPanel(state: MemoryPageState, goals: (@Composable () -> Unit)?) {
    if (state.space.id != SELF) return
    val recipient = state.recipient
    val access = rememberAccess(state)
    var confirm by remember(recipient) { mutableStateOf(false) }
    val prepare = rememberAgreement(state) { state.changeAccess(it.areas, CloudMode.PROACTIVE, it.includeSaved) }
    fun change(areas: Set<MemoryArea>, mode: CloudMode, includeSaved: Boolean = false) {
        if (mode == CloudMode.PROACTIVE) prepare(CardChoice.Allow(areas, includeSaved)) else state.changeAccess(areas, mode)
    }
    val on = access.open.isNotEmpty() || access.granted
    val ready = !state.busy && state.cloudRules.version.isNotEmpty()
    val editable = ready && !state.temporary && recipient != null
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AlphaIcon(accessGlyph(state, access), Modifier.size(23.dp), accent = true)
            Text(accessStatus(state, access), Modifier.weight(1f).then(PoliteLiveRegion), style = AlphaStyle.readingBody)
        }
        if (state.temporary) TextButton({ state.changeTemporary(false) }) { Text(stringResource(R.string.cloud_resume)) }
        AlphaCard(Modifier.fillMaxWidth()) {
            SwitchRow(stringResource(R.string.access_title), on, if (on) ready else editable, Modifier.padding(horizontal = 14.dp, vertical = 4.dp),
                hint = if (recipient == null) stringResource(R.string.access_no_key) else null) { if (it) confirm = true else state.closeAccess() }
        }
        if (access.open.isNotEmpty()) {
            AreaRules(listOf(CloudMode.AUTOMATIC to R.string.access_answers_hint, CloudMode.PROACTIVE to R.string.access_prepare_hint,
                CloudMode.ASK to R.string.access_ask_hint).map { (mode, hint) -> AreaChoice(mode, mode.title(), stringResource(hint)) },
                access.modes.mapValues { (_, mode) -> mode.takeIf { it != CloudMode.DEVICE } }, editable,
                choose = { mode -> change(access.open.filterTo(mutableSetOf()) { access.modes[it] != mode }, mode) },
                change = { area, open -> change(setOf(area), if (open) access.common ?: CloudMode.AUTOMATIC else CloudMode.DEVICE, open && access.includesSaved) },
            ) {
                val saved = if (access.common == CloudMode.PROACTIVE) savedCounts(state, access.open)?.values?.sum() ?: 0 else 0
                if (saved > 0) {
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SwitchRow(stringResource(R.string.talk_allow_saved, saved), access.includesSaved, editable,
                        Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { change(access.open, CloudMode.PROACTIVE, it) }
                }
            }
            Muted(stringResource(R.string.access_files))
        }
        if (goals != null) AlphaCard(Modifier.fillMaxWidth()) { Box(Modifier.padding(horizontal = 14.dp, vertical = 4.dp)) { goals() } }
        val own = state.facts.orEmpty().count { it.id in state.cloudRules.records }
        AlphaCard(Modifier.fillMaxWidth()) {
            DirectoryRow(Glyph.History, stringResource(R.string.access_runs), stringResource(R.string.access_runs_hint)) { state.showPanel(MemoryPanel.RUNS) }
            if (own > 0) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                DirectoryRow(Glyph.Lock, stringResource(R.string.access_own), stringResource(R.string.access_own_hint), count = own) {
                    state.showPanel(MemoryPanel.OWN_RULES)
                }
            }
        }
    }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    if (confirm && recipient != null) ModalBottomSheet({ confirm = false }, sheetState = sheet,
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false)) {
        SheetBackHandler(sheet, scope) { confirm = false }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, bottom = 20.dp),
            Arrangement.spacedBy(14.dp)) {
            Text(stringResource(R.string.access_confirm_title, recipient.provider.displayName), Modifier.semantics { heading() },
                style = AlphaStyle.readingSection)
            Text(stringResource(R.string.access_confirm, recipient.provider.displayName), style = AlphaStyle.body)
            AlphaButton({ confirm = false; change(access.modes.keys, CloudMode.AUTOMATIC) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), editable) {
                Text(stringResource(R.string.access_confirm_button))
            }
        }
    }
}

/** Each background request, newest first. */
@Composable internal fun RunsPanel(state: MemoryPageState) {
    val updates by goalUpdates.collectAsState()
    val runs by produceState<List<RunRecord>?>(null, state.facts, updates) {
        value = withContext(Dispatchers.IO) { runCatching { state.store.runRecords() }.getOrDefault(emptyList()) }
    }
    val list = runs ?: return
    var count by remember { mutableIntStateOf(20) }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(14.dp)) {
        if (list.isEmpty()) Muted(stringResource(R.string.cloud_runs_none))
        list.take(count).forEach { RunLine(it) }
        if (list.size > count) TextButton({ count += 20 }) { Text(stringResource(R.string.suggest_more)) }
    }
}

/** The records whose rule differs from the rule of their area. Each of them opens, and its menu changes the rule. */
@Composable internal fun OwnRulesPanel(state: MemoryPageState, select: (MemoryFact) -> Unit) {
    val rules = state.cloudRules.records
    val (hidden, granted) = state.facts.orEmpty().filter { it.id in rules }.partition { rules.getValue(it.id).rule.mode == CloudMode.DEVICE }
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        for ((title, facts) in listOf(R.string.access_record_hidden to hidden, R.string.access_record_open to granted)) if (facts.isNotEmpty()) {
            SectionTitle(title)
            facts.forEach { key(it.id) { RecordRow(it, false, select) } }
        }
        if (hidden.isEmpty() && granted.isEmpty()) Muted(stringResource(R.string.access_own_none))
    }
}

/** Shown before typing and before send, including after app restart. Pausing uses the existing no-memory mode. */
@Composable internal fun ChatMemoryStatus(state: MemoryPageState, open: () -> Unit) {
    if (state.space.id != SELF) return
    val access = rememberAccess(state)
    if (!access.shared) return
    val paused = state.temporary
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f).clickable(onClickLabel = stringResource(R.string.access_title), role = Role.Button, onClick = open)
            .heightIn(min = 48.dp).padding(start = 8.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
            AlphaIcon(if (paused) Glyph.Lock else Glyph.Cloud, Modifier.size(18.dp), color = colors.onSurfaceVariant)
            Text(accessStatus(state, access), style = AlphaStyle.small, color = colors.onSurfaceVariant)
        }
        TextButton({ state.changeTemporary(!paused) }) {
            Text(stringResource(if (paused) R.string.cloud_resume else R.string.cloud_pause), style = AlphaStyle.label)
        }
    }
}
