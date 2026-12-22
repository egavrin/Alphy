package com.alpha.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.*

private fun byKind(kind: GoalCapability, promise: Int, bill: Int, trip: Int) = when (kind) {
    GoalCapability.PROMISE -> promise
    GoalCapability.BILL -> bill
    else -> trip
}

internal fun datedTitle(kind: GoalCapability) =
    byKind(kind, R.string.dated_ui_promise_title, R.string.dated_ui_bill_title, R.string.dated_ui_trip_title)

internal fun datedOpen(kind: GoalCapability) =
    if (kind == GoalCapability.PROMISE) R.string.dated_ui_promise_open else R.string.dated_ui_list_open

internal fun datedWhy(view: GoalView): Int? = if (!DatedGoals.supports(view.capability)) null else when (view.status) {
    GoalStatus.READY -> byKind(view.capability, R.string.dated_ui_promise_ready, R.string.dated_ui_bill_ready, R.string.dated_ui_trip_ready)
    GoalStatus.PENDING -> R.string.dated_ui_pending
    GoalStatus.BLOCKED, GoalStatus.FAILED -> R.string.dated_ui_blocked
    GoalStatus.DONE -> R.string.dated_ui_done
    else -> null
}

internal fun datedKey(view: GoalView) = "${view.fact.id} ${view.fact.revision}"

@Composable internal fun DatedKinds(desk: GoalDesk, enabled: Boolean) {
    var menu by remember { mutableStateOf(false) }
    val chosen = DatedGoals.supports(desk.capability) || desk.capability == GoalCapability.WEEKLY
    Box {
        FilterChip(chosen, { menu = true }, {
            Text(stringResource(if (chosen) goalArea(desk.capability) else R.string.dated_ui_more))
        }, enabled = enabled)
        DropdownMenu(menu && enabled, { menu = false }) {
            GoalCapability.entries.filter { DatedGoals.supports(it) || it == GoalCapability.WEEKLY }.forEach {
                DropdownMenuItem({ Text(stringResource(goalArea(it))) }, {
                    menu = false
                    desk.select(it)
                })
            }
        }
    }
}

@Composable internal fun DatedDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val kind = view.capability
    view.day?.let { Text(stringResource(R.string.dated_ui_day, goalDate(it)), style = AlphaStyle.label) }
    Text(stringResource(R.string.dated_ui_words), style = AlphaStyle.label)
    Text(view.fact.text, style = AlphaStyle.body)
    Text(stringResource(R.string.dated_ui_quiet), style = AlphaStyle.small)
    val task = view.task ?: return
    val editable = view.status == GoalStatus.READY
    val idle = editable && !desk.busy
    val stamp = datedKey(view)
    val text = desk.taskNote?.takeIf { it.first == stamp && it.second == task.note }?.third ?: task.note
    fun type(value: String) {
        desk.taskNote = Triple(stamp, task.note, value.take(500).dropLastWhile(Char::isHighSurrogate))
    }
    Text(stringResource(byKind(kind, R.string.dated_ui_promise_brief, R.string.dated_ui_bill_brief, R.string.dated_ui_trip_brief)), style = AlphaStyle.body)
    task.draft?.let { suggestion ->
        Text(stringResource(R.string.dated_ui_suggestion), style = AlphaStyle.label)
        Text(suggestion, style = AlphaStyle.body)
        if (editable) TextButton(onClick = { type(suggestion) }, enabled = idle && text.isEmpty()) {
            Text(stringResource(R.string.dated_ui_use))
        }
    }
    if (task.items.isNotEmpty()) Text(stringResource(R.string.dated_ui_checklist), style = AlphaStyle.heading)
    task.items.forEach { item ->
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(item.checked, enabled = idle, role = Role.Checkbox) {
            desk.act(model, view, GoalAction.TOGGLE_ITEM, item.label)
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(item.checked, null, enabled = editable)
            Column(Modifier.weight(1f)) {
                Text(item.label, style = AlphaStyle.body)
                Text(stringResource(if (item.personal) R.string.dated_ui_personal else if (task.stated) R.string.dated_ui_stated else R.string.dated_ui_suggested), style = AlphaStyle.small)
            }
        }
        if (editable && kind == GoalCapability.TRIP && item.personal) {
            TextButton(onClick = { desk.act(model, view, GoalAction.REMOVE_ITEM, item.label) }, enabled = idle) {
                Text(stringResource(R.string.dated_ui_remove, item.label))
            }
        }
    }
    val added = desk.taskItem?.takeIf { it.first == stamp }?.second.orEmpty()
    if (editable && kind == GoalCapability.TRIP) {
        AlphaField(added, { desk.taskItem = stamp to it.take(80).dropLastWhile(Char::isHighSurrogate) },
            Modifier.fillMaxWidth(), enabled = idle, label = { Text(stringResource(R.string.dated_ui_new_item)) }, singleLine = true)
        TextButton(onClick = { desk.act(model, view, GoalAction.ADD_ITEM, added.trim()) }, enabled = idle && added.isNotBlank()) {
            Text(stringResource(R.string.dated_ui_add))
        }
    }
    val promise = kind == GoalCapability.PROMISE
    val label = stringResource(if (promise) R.string.dated_ui_draft else R.string.dated_ui_note)
    if (!editable) {
        if (task.note.isNotEmpty()) {
            Text(label, style = AlphaStyle.label)
            Text(task.note, style = AlphaStyle.body)
        }
        return
    }
    AlphaField(text, { type(it) }, Modifier.fillMaxWidth(), enabled = idle, label = { Text(label) })
    val dirty = text != task.note
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AlphaButton(onClick = { desk.act(model, view, GoalAction.TASK_NOTE, text.trim()) }, enabled = idle && dirty, outlined = true) {
            Text(stringResource(if (promise) R.string.dated_ui_save_draft else R.string.dated_ui_save_note))
        }
        TextButton(onClick = {
            desk.taskNote = null
            if (!dirty && task.note.isNotEmpty()) desk.act(model, view, GoalAction.TASK_NOTE)
        }, enabled = idle && (text.isNotEmpty() || task.note.isNotEmpty())) { Text(stringResource(if (dirty && task.note.isNotEmpty()) R.string.dated_ui_discard else R.string.dated_ui_clear)) }
    }
    if (dirty) Text(stringResource(R.string.dated_ui_unsaved), style = AlphaStyle.small)
    if (added.isNotBlank()) Text(stringResource(R.string.dated_ui_unadded), style = AlphaStyle.small)
    AlphaButton(onClick = { desk.act(model, view, GoalAction.RESOLVE) }, modifier = Modifier.fillMaxWidth(), enabled = idle && !dirty && added.isBlank()) {
        Text(stringResource(byKind(kind, R.string.dated_ui_kept, R.string.dated_ui_reviewed, R.string.dated_ui_packed)))
    }
}
