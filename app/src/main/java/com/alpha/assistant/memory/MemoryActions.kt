package com.alpha.assistant.memory

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.capture.MemoryAudioPlayback
import com.alpha.assistant.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val MemoryArea.suggestion get() = when (this) {
    MemoryArea.ME -> R.string.vault_goal_check
    MemoryArea.HEALTH -> R.string.vault_prepare
    MemoryArea.PEOPLE -> R.string.vault_promise
    MemoryArea.LEARNING -> R.string.vault_practise
    MemoryArea.WORK -> R.string.vault_project_check
    MemoryArea.FINANCES -> R.string.vault_payment
    else -> R.string.vault_plan
}

internal fun LazyListScope.agendaItems(state: MemoryPageState, records: List<MemoryFact>, now: Long, select: (MemoryFact) -> Unit) {
    val upcoming = MemoryAgenda.upcoming(records, now)
    val later = records.filter { it.details.commitment != null && !it.details.inferred && it !in upcoming }
    if (upcoming.isEmpty()) item { Text(stringResource(R.string.vault_none_due)) }
    items(upcoming, key = { it.id }) { row ->
        val area = row.details.area
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (area == MemoryArea.HEALTH && row.details.type != RecordType.APPOINTMENT)
                R.string.vault_plan else area.suggestion), style = AlphaStyle.label, color = area.ink())
            RecordRow(row, false, select)
            CommitmentActions(state, row)
        }
    }
    if (state.followUpsEnabled && !state.temporary) item("follow-ups") {
        FollowUpCards(state, records, now, select)
    }
    if (later.isNotEmpty()) {
        item { SectionTitle(R.string.vault_other) }
        items(later, key = { it.id }) { RecordRow(it, false, select) }
    }
    val week = records.filter { (it.details.editedAt ?: it.savedAt) in (now - 7 * MemoryAgenda.DAY)..now }
    if (week.isNotEmpty()) item {
        SectionTitle(R.string.vault_this_week)
        Text(stringResource(R.string.vault_week_count, week.size), color = MaterialTheme.colorScheme.onSurfaceVariant)
        week.groupingBy { it.details.area }.eachCount().forEach { (area, count) ->
            Text(stringResource(area.label) + " · " + count, style = AlphaStyle.label)
        }
        var expanded by remember(state.space.id) { mutableStateOf(false) }
        TextButton({ expanded = !expanded }) {
            Text(stringResource(if (expanded) R.string.vault_week_collapse else R.string.vault_week_sources))
        }
        if (expanded) week.sortedByDescending { it.details.editedAt ?: it.savedAt }.take(7).forEach { row ->
            Text(stringResource(row.details.area.label) + " · " + localDate(row.details.editedAt ?: row.savedAt, false),
                style = AlphaStyle.small, color = row.details.area.ink())
            RecordRow(row, false, select)
        }
    }
}

@Composable internal fun CommitmentActions(state: MemoryPageState, row: MemoryFact) {
    val commitment = row.details.commitment ?: return
    if (row.details.inferred || !row.details.validAt(System.currentTimeMillis())) return
    val open = commitment.progress == Progress.OPEN
    if (open && commitment.nextCheck != null && commitment.nextCheck > System.currentTimeMillis())
        Text(stringResource(R.string.vault_snoozed, localDate(commitment.nextCheck, true)), style = AlphaStyle.small)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        if (open) {
            TextButton({ state.feedback(row, AgendaResponse.COMPLETE) }, enabled = !state.busy) {
                AlphaIcon(Glyph.Check, Modifier.size(18.dp), accent = true)
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.vault_done))
            }
            if (commitment.owner == SELF) TextButton({ state.feedback(row, AgendaResponse.SNOOZE) }, enabled = !state.busy) {
                Text(stringResource(R.string.vault_snooze))
            }
            TextButton({ state.feedback(row, AgendaResponse.DISMISS) }, enabled = !state.busy) { Text(stringResource(R.string.vault_dismiss)) }
        } else {
            Text(stringResource(if (commitment.progress == Progress.COMPLETE) R.string.vault_completed else R.string.vault_dismissed),
                Modifier.align(Alignment.CenterVertically))
            TextButton({ state.feedback(row, AgendaResponse.REOPEN) }, enabled = !state.busy) { Text(stringResource(R.string.vault_reopen)) }
        }
    }
}

@Composable internal fun GoalSteps(state: MemoryPageState, fact: MemoryFact) {
    val steps = fact.details.steps
    if (steps.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.vault_step_progress, steps.count { it.done }, steps.size), style = AlphaStyle.label)
        steps.forEachIndexed { index, step ->
            Row(Modifier.fillMaxWidth().toggleable(step.done, enabled = !fact.details.inferred && !state.busy,
                role = Role.Checkbox, onValueChange = { state.toggleStep(fact, index) }).heightIn(min = 48.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Checkbox(step.done, null, enabled = !fact.details.inferred && !state.busy)
                Text(step.label, style = AlphaStyle.body)
            }
        }
    }
}

@Composable internal fun RecordProperties(state: MemoryPageState, fact: MemoryFact) {
    val d = fact.details
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (!d.validAt(System.currentTimeMillis())) MemoryNotice(R.string.vault_expired)
        if (d.inferred) Text(stringResource(R.string.vault_suggested), color = d.area.ink(), style = AlphaStyle.label)
        if (d.subject.isNotBlank()) Text(d.subject, style = AlphaStyle.heading)
        d.value?.let { Text(it.display(), style = AlphaStyle.readingTitle, color = d.area.ink()) }
        d.observedAt?.let { Text(stringResource(R.string.vault_observed) + " · " + localDate(it, true), style = AlphaStyle.small) }
        d.validUntil?.let { Text(stringResource(R.string.vault_expiry) + " · " + localDate(it, true), style = AlphaStyle.small) }
        if (d.processing != Processing.READY) {
            val pending = d.processing == Processing.PENDING
            Text(stringResource(d.processing.label), PoliteLiveRegion, style = AlphaStyle.body)
            if (pending) LinearProgressIndicator(Modifier.fillMaxWidth())
            TextButton({ state.processing(fact, !pending) }, enabled = !state.busy) {
                Text(stringResource(if (pending) R.string.res_stop else R.string.memory_retry))
            }
        }
        GoalSteps(state, fact)
        if (d.entityId != null) {
            val linked = state.facts.orEmpty().filter {
                it.id != fact.id && it.details.space == d.space && it.details.area == d.area && it.details.entityId == d.entityId &&
                    it.details.processing == Processing.READY && it.details.validAt(System.currentTimeMillis()) &&
                    (d.type == d.area.entityType || it.details.type == d.area.entityType)
            }
            if (linked.isNotEmpty()) {
                SectionTitle(R.string.vault_linked)
                linked.forEach { related -> RecordRow(related, false) { state.selectedId = it.id } }
            }
        }
        d.commitment?.let { commitment ->
            commitment.dueAt?.let { Text(stringResource(R.string.vault_due, localDate(it, true)), style = AlphaStyle.label) }
            if (commitment.repeat != Recurrence.ONCE) Text(stringResource(commitment.repeat.label), style = AlphaStyle.small)
            if (commitment.owner != SELF) Text(stringResource(R.string.vault_owner) + " · " + commitment.owner)
            if (commitment.condition.isNotBlank()) Text(commitment.condition)
            CommitmentActions(state, fact)
        }
        if (d.type == RecordType.APPOINTMENT && d.commitment?.progress == Progress.OPEN && !d.inferred) {
            var show by remember(fact.id) { mutableStateOf(false) }
            AlphaButton({ show = !show }, outlined = true) { Text(stringResource(R.string.vault_prepare)) }
            if (show) {
                Text(stringResource(R.string.vault_prepare_hint), style = AlphaStyle.body)
                state.facts.orEmpty().filter {
                    it.id != fact.id && it.details.area == MemoryArea.HEALTH && it.details.space == d.space &&
                        it.details.processing == Processing.READY && it.details.validAt(System.currentTimeMillis())
                }.sortedByDescending { it.eventTime }.take(5).forEach { source ->
                    RecordRow(source, false) { state.selectedId = it.id }
                }
            }
        }
    }
}

@Composable internal fun OriginalMedia(state: MemoryPageState, fact: MemoryFact) {
    val file = fact.attachment ?: return
    if (!fact.hasOriginal || file.mime !in setOf("audio/wav", "image/jpeg")) return
    val original by produceState<Result<ByteArray>?>(null, fact) {
        value = withContext(Dispatchers.IO) { runCatching { state.store.original(fact) } }
    }
    val bytes = original?.getOrNull()
    if (bytes == null) {
        if (original?.isFailure == true) MemoryNotice(R.string.res_open_failed)
        else LinearProgressIndicator(Modifier.fillMaxWidth())
    } else if (file.mime == "audio/wav") {
        MemoryAudioPlayback(bytes, Modifier.fillMaxWidth())
    } else {
        val bitmap by produceState<android.graphics.Bitmap?>(null, bytes) {
            value = withContext(Dispatchers.IO) {
                decodeMemoryPhoto(bytes, 1440)
            }
        }
        bitmap?.let { Image(it.asImageBitmap(), file.name, Modifier.fillMaxWidth().heightIn(max = 340.dp)) }
    }
}

@Composable internal fun SourcePages(file: MemoryAttachment, initial: Int?) {
    val pages = file.pages.ifEmpty { listOf(file.text) }
    var page by remember(file, initial) { mutableIntStateOf(((initial ?: 1) - 1).coerceIn(pages.indices)) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (file.pages.isNotEmpty()) {
            Text(stringResource(R.string.vault_page, page + 1), style = AlphaStyle.heading)
            if (pages.size > 1) FlowRow {
                TextButton({ page-- }, enabled = page > 0) { Text(stringResource(R.string.vault_previous)) }
                TextButton({ page++ }, enabled = page < pages.lastIndex) { Text(stringResource(R.string.vault_next)) }
            }
        }
        Text(pages[page].ifBlank { stringResource(R.string.res_import_empty) }, style = AlphaStyle.readingBody)
    }
}
@Composable private fun FollowUpCards(
    state: MemoryPageState, records: List<MemoryFact>, now: Long, select: (MemoryFact) -> Unit,
) {
    val access = state.currentAccess
    val prompts by key(access, records, state.followUpVersion, now) {
        produceState(emptyList<MemoryFollowUp>()) {
            value = withContext(Dispatchers.IO) {
                try { state.store.followUps(access, now) } catch (_: RuntimeException) { emptyList() }
            }
        }
    }
    if (prompts.isEmpty()) return
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SectionTitle(R.string.vault_review_now)
        prompts.forEach { prompt -> key(prompt.source.id, prompt.source.revision) {
            val row = prompt.source
            val last = prompt.evidence
            val reason = when (row.details.type) {
                RecordType.PROJECT -> R.string.vault_stalled_project
                RecordType.SKILL -> R.string.vault_resume_skill
                else -> R.string.vault_resume_goal
            }
            AlphaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(reason), style = AlphaStyle.heading, color = row.details.area.ink())
                    Text(stringResource(R.string.vault_last_activity, localDate(last.details.editedAt ?: last.eventTime)),
                        style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    RecordRow(row, false, select)
                    if (last.id != row.id) RecordRow(last, false, select)
                    row.details.steps.firstOrNull { !it.done }?.let {
                        Text(stringResource(R.string.vault_unfinished_step, it.label), style = AlphaStyle.body)
                    }
                    if (row.details.type == RecordType.SKILL) {
                        var practising by remember { mutableStateOf(false) }
                        if (practising) Exercise(state, listOf(row, last).distinctBy { it.id })
                        else TextButton({ practising = true }) { Text(stringResource(R.string.vault_practise)) }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton({ state.hideFollowUp(prompt, once = true) }, enabled = !state.busy) {
                            Text(stringResource(R.string.vault_next_week))
                        }
                        TextButton({ state.hideFollowUp(prompt, once = false) }, enabled = !state.busy) {
                            Text(stringResource(R.string.vault_dismiss))
                        }
                    }
                }
            }
        } }
    }
}
