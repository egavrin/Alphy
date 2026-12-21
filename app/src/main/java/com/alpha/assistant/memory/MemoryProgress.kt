package com.alpha.assistant.memory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaCard
import com.alpha.assistant.ui.AlphaField
import com.alpha.assistant.ui.AlphaStyle

/** The parent must be present in this view. A title, repeated name or missing link is never a join key. */
private data class RecordGroup(val parent: MemoryFact, val evidence: List<MemoryFact>) {
    val latest = evidence.firstOrNull { it.details.type == RecordType.ASSESSMENT && it.details.value != null &&
        !it.details.inferred }
}

private fun groups(rows: List<MemoryFact>): List<RecordGroup> {
    val (parents, evidence) = rows.partition { it.details.type == it.details.area.entityType }
    val links = evidence.filter { it.details.entityId != null }.groupBy { it.details.entityId }
    val identities = parents.groupingBy { it.details.entityId }.eachCount()
    return parents.map { parent ->
        val id = parent.details.entityId
        val related = if (id == null || identities[id] != 1) emptyList() else links[id].orEmpty()
        RecordGroup(parent, related.sortedByDescending { it.eventTime })
    }
}

@Composable private fun LastResult(latest: MemoryFact?) {
    val value = latest?.details?.value
    if (value == null) {
        Text(stringResource(R.string.vault_no_result), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text(stringResource(R.string.vault_latest_result, value.display(), localDate(latest.eventTime)),
        style = AlphaStyle.label, color = MemoryArea.LEARNING.ink())
    LinearProgressIndicator(progress = { value.number.toFloat() / 100f }, modifier = Modifier.fillMaxWidth(),
        color = MemoryArea.LEARNING.ink())
}

internal fun LazyListScope.linkedItems(rows: List<MemoryFact>, selected: String?, select: (MemoryFact) -> Unit) {
    val grouped = groups(rows)
    val contained = grouped.flatMap { it.evidence + it.parent }.mapTo(hashSetOf()) { it.id }
    val ungrouped = rows.filter { it.id !in contained }
    items(grouped, key = { it.parent.id }) { group ->
        val (parent, evidence) = group
        val learning = parent.details.type == RecordType.SKILL
        var expanded by remember(parent.id) { mutableStateOf(false) }
        AlphaCard(Modifier.fillMaxWidth()) {
            RecordRow(parent, selected == parent.id, select)
            Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (learning) LastResult(group.latest)
                else Text(stringResource(R.string.vault_project_status,
                    evidence.count { it.details.commitment?.progress == Progress.OPEN && !it.details.inferred },
                    evidence.count { it.details.type == RecordType.DECISION && !it.details.inferred }),
                    style = AlphaStyle.label, color = MemoryArea.WORK.ink())
                if (evidence.isNotEmpty()) {
                    TextButton({ expanded = !expanded }) {
                        Text(stringResource(if (expanded) R.string.vault_map_hide_links else R.string.vault_map_show_links))
                    }
                    if (expanded) {
                        if (learning) SectionTitle(R.string.vault_map_history)
                        evidence.forEach { row -> RecordRow(row, selected == row.id, select) }
                    }
                }
            }
        }
    }
    if (ungrouped.isNotEmpty()) {
        item { SectionTitle(R.string.vault_map_ungrouped) }
        items(ungrouped, key = { it.id }) { row -> RecordRow(row, selected == row.id, select) }
    }
}

/** Exercises use saved material only. Typing an answer never changes the learner's evidence. */
@Composable internal fun Exercise(state: MemoryPageState, records: List<MemoryFact>) {
    val skills = remember(records) {
        groups(records).filter { !it.parent.details.inferred }.sortedWith(
            compareBy<RecordGroup> { it.latest == null }.thenBy { it.latest?.details?.value?.number }
                .thenBy { it.latest?.eventTime ?: it.parent.eventTime })
    }
    if (skills.isEmpty()) { Text(stringResource(R.string.vault_no_skills)); return }
    var index by remember(skills) { mutableIntStateOf(0) }
    val group = skills[index]
    val record = group.parent
    var answer by remember(record) { mutableStateOf("") }
    var reveal by remember(record) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (skills.size > 1 && skills.first().latest != null) {
            Text(stringResource(R.string.vault_practice_rule), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Text(record.title, style = AlphaStyle.readingSection)
        LastResult(group.latest)
        Text(stringResource(R.string.vault_exercise_hint))
        AlphaField(answer, { answer = it.take(2000) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.vault_exercise_answer)) }, minLines = 2, maxLines = 6)
        if (reveal) {
            Text(record.body, style = AlphaStyle.readingBody)
            if (record.details.entityId != null) {
                val label = stringResource(R.string.vault_progress_note, record.title)
                AlphaButton({ state.logPractice(record, label) }, enabled = state.canOpenEditor) {
                    Text(stringResource(R.string.vault_log_practice))
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!reveal) AlphaButton({ reveal = true }, enabled = answer.isNotBlank()) {
                Text(stringResource(R.string.vault_exercise_check))
            }
            if (skills.size > 1) TextButton({ index = (index + 1) % skills.size }) {
                Text(stringResource(R.string.vault_exercise_next))
            }
        }
    }
}
