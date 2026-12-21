package com.alpha.assistant.memory

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.text.format.DateFormat
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import java.time.Instant
import java.time.ZoneId
import java.util.Locale

@Composable internal fun <T> MemoryChoice(
    current: T, options: List<T>, label: @Composable (T) -> String, icon: Glyph? = null,
    enabled: Boolean = true, change: (T) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        AlphaButton({ expanded = true }, outlined = true, enabled = enabled && options.size > 1,
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)) {
            if (icon != null) {
                AlphaIcon(icon, Modifier.size(19.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(label(current))
            if (options.size > 1) AlphaIcon(Glyph.Down, Modifier.padding(start = 4.dp).size(17.dp))
        }
        DropdownMenu(expanded, onDismissRequest = { expanded = false }) {
            options.forEach { option ->
                DropdownMenuItem(text = { Text(label(option)) },
                    trailingIcon = { if (option == current) AlphaIcon(Glyph.Check, accent = true) },
                    onClick = { expanded = false; change(option) })
            }
        }
    }
}

@Composable internal fun OptionRow(label: Int, checked: Boolean, hint: Int? = null, enabled: Boolean = true,
    change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change).heightIn(min = 48.dp)
        .padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Checkbox(checked, onCheckedChange = null, enabled = enabled)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(stringResource(label), style = AlphaStyle.label)
            if (hint != null) Text(stringResource(hint), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable private fun DateField(label: Int, value: Long?, enabled: Boolean, change: (Long?) -> Unit) {
    val context = LocalContext.current
    val current by rememberUpdatedState(change)
    var dialog by remember { mutableStateOf<android.app.Dialog?>(null) }
    DisposableEffect(Unit) { onDispose { dialog?.dismiss() } }
    fun choose() {
        val zone = ZoneId.systemDefault()
        val at = Instant.ofEpochMilli(value ?: System.currentTimeMillis()).atZone(zone)
        dialog = DatePickerDialog(context, { _, year, month, day ->
            dialog = TimePickerDialog(context, { _, hour, minute ->
                val date = java.time.LocalDate.of(year, month + 1, day).atTime(hour, minute).atZone(zone)
                current(date.toInstant().toEpochMilli())
            }, at.hour, at.minute, DateFormat.is24HourFormat(context)).apply { show() }
        }, at.year, at.monthValue - 1, at.dayOfMonth).apply { show() }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        TextButton(onClick = ::choose, enabled = enabled) {
            AlphaIcon(Glyph.Calendar, Modifier.size(18.dp), accent = true)
            Spacer(Modifier.width(8.dp))
            Text(if (value == null) stringResource(label) else stringResource(label) + " · " + localDate(value, true))
        }
        if (value != null) TextButton(onClick = { current(null) }, enabled = enabled) { Text(stringResource(R.string.vault_clear_date)) }
    }
}

// No model or source lookup. Only the user's current draft determines which editable outline to offer.
private fun MemoryDraft.planOutline(): Int {
    val goal = text.take(600).lowercase(Locale.ROOT)
    return when {
        area == MemoryArea.HEALTH -> R.string.vault_plan_health
        area == MemoryArea.FINANCES -> R.string.vault_plan_money
        area == MemoryArea.WORK -> R.string.vault_plan_work
        area == MemoryArea.LEARNING || Regex("""\b(learn|study|practi[cs]|науч|изуч|освои|тренир)""").containsMatchIn(goal) ->
            R.string.vault_plan_learn
        Regex("""\b(trip|travel|visit|journey|поездк|поехать|путешест|съездить)""").containsMatchIn(goal) ->
            R.string.vault_plan_trip
        Regex("""\b(draw|make|sketch|creat|write|build|рисова|нарис|созда|напис|сдела)""").containsMatchIn(goal) ->
            R.string.vault_plan_create
        else -> R.string.vault_plan_start
    }
}

@Composable internal fun MemoryFields(draft: MemoryDraft, state: MemoryPageState) {
    val enabled = !state.busy
    val update = state::updateDraft
    val types = draft.area.types.filter { it != RecordType.DOCUMENT || draft.file != null }
    val measured = draft.type in MemoryDetails.monetary || draft.type == RecordType.OBSERVATION || draft.type == RecordType.ASSESSMENT
    val scheduled = draft.type in MemoryDetails.schedulable
    var extra by remember(draft.original?.id) { mutableStateOf(draft.seed.subject.isNotBlank() || draft.seed.validUntil != null) }

    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MemoryChoice(draft.area, state.space.areas.toList(), { stringResource(it.label) }, draft.area.icon, enabled) { area ->
            val type = draft.type.takeIf { it in area.types } ?: if (draft.file != null) RecordType.DOCUMENT else area.types.first()
            update(draft.asType(area, type))
        }
        if (types.size > 1) MemoryChoice(draft.type, types, { stringResource(it.label) }, draft.type.icon, enabled) {
            update(draft.asType(draft.area, it))
        }
    }
    if (draft.area == MemoryArea.INBOX && draft.original == null && state.grouping) {
        Text(stringResource(R.string.vault_group_disclosure), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (draft.seed.inferred) OptionRow(R.string.vault_confirmed, draft.acceptExtract, enabled = enabled) {
        update(draft.copy(acceptExtract = it))
    }
    if (measured || draft.type == RecordType.RELATIONSHIP || extra) {
        val subject = when (draft.type) {
            RecordType.OBSERVATION -> R.string.vault_metric
            RecordType.RELATIONSHIP -> R.string.vault_person
            else -> R.string.vault_subject
        }
        AlphaField(draft.subject, { if (it.length <= 160) update(draft.copy(subject = it)) },
            Modifier.fillMaxWidth(), enabled, label = { Text(stringResource(subject)) }, singleLine = true)
    }
    if (measured) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AlphaField(draft.amount, { update(draft.copy(amount = it.take(20))) }, Modifier.weight(1f), enabled,
                label = { Text(stringResource(R.string.vault_amount)) }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
            when (draft.type) {
                RecordType.OBSERVATION -> MemoryChoice(draft.unit, Measure.supported, { it }, enabled = enabled) {
                    update(draft.copy(unit = it))
                }
                RecordType.ASSESSMENT -> Text("%", style = AlphaStyle.heading)
                else -> AlphaField(draft.unit, { update(draft.copy(unit = it.uppercase(Locale.ROOT).take(3))) },
                    Modifier.weight(1f), enabled, label = { Text(stringResource(R.string.vault_currency)) }, singleLine = true)
            }
        }
        if (draft.type in MemoryDetails.monetary) Text(stringResource(R.string.vault_amount_hint),
            style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (measured || extra) DateField(R.string.vault_observed, draft.observed, enabled) { update(draft.copy(observed = it)) }
    if (draft.type == RecordType.GOAL) {
        AlphaField(draft.steps, { update(draft.copy(steps = it)) }, Modifier.fillMaxWidth(),
            enabled, label = { Text(stringResource(R.string.vault_steps)) }, minLines = 2, maxLines = 7)
        if (draft.steps.isBlank() && draft.text.isNotBlank()) {
            val outline = stringResource(remember(draft.area, draft.text) { draft.planOutline() })
            TextButton({ update(draft.copy(steps = outline)) }, enabled = enabled) {
                Text(stringResource(R.string.vault_draft_steps))
            }
        } else if (draft.steps.isNotBlank() && draft.seed.steps.isEmpty()) {
            Text(stringResource(R.string.vault_steps_hint), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (scheduled) {
        DateField(R.string.vault_set_due, draft.due, enabled) { update(draft.copy(due = it)) }
        if (draft.type in MemoryDetails.requiredDue || draft.condition.isNotEmpty() || extra) {
            AlphaField(draft.condition, { if (it.length <= 320) update(draft.copy(condition = it)) },
                Modifier.fillMaxWidth(), enabled, label = { Text(stringResource(R.string.vault_condition)) }, maxLines = 3)
        }
        if (draft.due != null) MemoryChoice(draft.repeat, Recurrence.entries, { stringResource(it.label) }, Glyph.Repeat, enabled) {
            update(draft.copy(repeat = it))
        }
        if (extra || draft.owner.isNotEmpty()) AlphaField(draft.owner, { if (it.length <= 160) update(draft.copy(owner = it)) },
            Modifier.fillMaxWidth(), enabled, label = { Text(stringResource(R.string.vault_owner)) },
            placeholder = { Text(stringResource(R.string.vault_owner_hint)) }, singleLine = true)
    }
    val parentType = draft.area.entityType
    if (parentType != null && draft.type != parentType) {
        val choices = state.facts.orEmpty().filter {
            it.details.area == draft.area && it.details.type == parentType && it.details.entityId != null &&
                it.details.space == draft.seed.space && it.details.validAt(System.currentTimeMillis())
        }
        if (choices.isNotEmpty() || draft.entityId != null) {
            val label = when (parentType) {
                RecordType.PROJECT -> R.string.vault_link_project
                RecordType.RELATIONSHIP -> R.string.vault_link_person
                else -> R.string.vault_link_skill
            }
            Text(stringResource(label), style = AlphaStyle.label)
            val chosen = choices.find { it.details.entityId == draft.entityId }
            MemoryChoice(chosen, listOf(null) + choices, { item ->
                if (item == null) stringResource(R.string.vault_link_none)
                else if (choices.count { it.title == item.title } == 1) item.title
                else listOf(item.title, item.details.subject, localDate(item.eventTime, true), item.id.take(4))
                    .filter(String::isNotBlank).joinToString(" · ")
            }, enabled = enabled) { update(draft.copy(entityId = it?.details?.entityId)) }
        }
    }
    CloudDraftControl(state, draft)
    if (draft.reviewable) OptionRow(R.string.cloud_local_tools, draft.review, R.string.cloud_local_tools_hint, enabled) {
        update(draft.copy(review = it))
    }
    if (extra) DateField(R.string.vault_expiry, draft.validUntil, enabled) { update(draft.copy(validUntil = it)) }
    else if (draft.area != MemoryArea.INBOX || draft.original != null)
        TextButton(onClick = { extra = true }, enabled = enabled) { Text(stringResource(R.string.vault_details)) }
}
