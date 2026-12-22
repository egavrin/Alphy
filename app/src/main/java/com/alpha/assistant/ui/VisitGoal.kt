package com.alpha.assistant.ui

import android.app.DatePickerDialog
import android.content.Context
import android.content.Intent
import androidx.activity.compose.LocalActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

internal class LocalGoalDocument : ActivityResultContracts.OpenDocument() {
    override fun createIntent(context: Context, input: Array<String>) =
        super.createIntent(context, input).putExtra(Intent.EXTRA_LOCAL_ONLY, true)
}

internal fun goalDate(day: LocalDate): String = day.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

internal fun goalArea(kind: GoalCapability) = when (kind) {
    GoalCapability.LESSON -> R.string.goal_area
    GoalCapability.VISIT -> R.string.visit_area
    GoalCapability.SLEEP -> R.string.sleep_area
    GoalCapability.BENCHMARK -> R.string.benchmark_area
    GoalCapability.COURSE -> R.string.cp_area
    GoalCapability.PROMISE -> R.string.dated_ui_promise
    GoalCapability.BILL -> R.string.dated_ui_bill
    GoalCapability.TRIP -> R.string.dated_ui_trip
    GoalCapability.WEEKLY -> R.string.week_area
}

internal fun goalHint(kind: GoalCapability) = when (kind) {
    GoalCapability.LESSON -> R.string.goal_placeholder
    GoalCapability.VISIT -> R.string.visit_hint
    GoalCapability.SLEEP -> R.string.sleep_hint
    GoalCapability.BENCHMARK -> R.string.benchmark_ui_hint
    GoalCapability.COURSE -> R.string.cp_hint
    GoalCapability.PROMISE -> R.string.dated_ui_promise_hint
    GoalCapability.BILL -> R.string.dated_ui_bill_hint
    GoalCapability.TRIP -> R.string.dated_ui_trip_hint
    GoalCapability.WEEKLY -> R.string.week_hint
}

internal fun healthTitle(view: GoalView) = if (view.capability == GoalCapability.VISIT) R.string.visit_title else R.string.sleep_title

internal fun healthOpen(view: GoalView) = if (view.capability == GoalCapability.VISIT) R.string.visit_open else R.string.sleep_open

internal fun healthWhy(view: GoalView): Int? = if (view.capability != GoalCapability.VISIT && view.capability != GoalCapability.SLEEP) null else when (view.status) {
    GoalStatus.READY -> when {
        view.capability == GoalCapability.VISIT -> R.string.visit_ready
        view.health?.followUp == true -> R.string.sleep_followup
        else -> R.string.sleep_ready
    }
    GoalStatus.PENDING -> R.string.health_pending
    GoalStatus.BLOCKED, GoalStatus.FAILED -> R.string.health_blocked
    GoalStatus.DONE -> R.string.health_done
    else -> null
}

@Composable internal fun HealthCapture(desk: GoalDesk, composer: ComposerState, send: (String) -> Unit) {
    val idle = !composer.busy
    if (desk.editing == null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        GoalCapability.entries.filterNot { DatedGoals.supports(it) || it == GoalCapability.WEEKLY }.forEach {
            FilterChip(desk.capability == it, { desk.select(it) }, { Text(stringResource(goalArea(it))) }, enabled = idle)
        }
        DatedKinds(desk, idle)
    }
    Text(stringResource(when (desk.capability) {
        GoalCapability.LESSON -> R.string.goal_consent
        GoalCapability.VISIT -> R.string.visit_consent
        GoalCapability.SLEEP -> R.string.sleep_consent
        GoalCapability.BENCHMARK -> R.string.benchmark_ui_consent
        GoalCapability.COURSE -> R.string.cp_consent
        GoalCapability.PROMISE -> R.string.dated_ui_promise_consent
        GoalCapability.BILL -> R.string.dated_ui_bill_consent
        GoalCapability.TRIP -> R.string.dated_ui_trip_consent
        GoalCapability.WEEKLY -> R.string.week_consent
    }), style = AlphaStyle.small)
    if (desk.capability == GoalCapability.WEEKLY) WeekPicker(desk, composer)
    val visit = desk.capability == GoalCapability.VISIT
    val dated = DatedGoals.supports(desk.capability)
    if (!visit && !dated) return
    FlowRow {
        TextButton(onClick = { desk.day = LocalDate.now() }, enabled = idle) { Text(stringResource(R.string.visit_today)) }
        TextButton(onClick = { desk.day = LocalDate.now().plusDays(1) }, enabled = idle) { Text(stringResource(R.string.visit_tomorrow)) }
        TextButton(onClick = { desk.dating = true }, enabled = idle) { Text(stringResource(R.string.visit_choose)) }
    }
    Text(desk.day?.let { stringResource(if (dated) R.string.dated_ui_day else R.string.visit_day, goalDate(it)) }
        ?: stringResource(if (dated) R.string.dated_ui_need_day else R.string.visit_need_day),
        Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
    if (desk.dating) {
        val activity = LocalActivity.current as android.app.Activity
        DisposableEffect(activity) {
            val today = LocalDate.now()
            val start = desk.day?.takeIf { it >= today } ?: today
            val dialog = DatePickerDialog(activity, { _, year, month, date -> desk.day = LocalDate.of(year, month + 1, date) },
                start.year, start.monthValue - 1, start.dayOfMonth)
            dialog.datePicker.minDate = today.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            dialog.setOnDismissListener { desk.dating = false }
            dialog.show()
            onDispose {
                dialog.setOnDismissListener(null)
                dialog.dismiss()
            }
        }
    }
    if (!visit) return
    if (desk.editing != null) {
        val linked = desk.linked
        val decision = when {
            desk.reading || desk.fileFailed -> 0
            desk.file != null -> R.string.visit_new_file
            desk.noteOnly -> R.string.visit_without_file
            linked == VisitFileStatus.CURRENT -> R.string.visit_keep
            linked == VisitFileStatus.UNAVAILABLE && desk.note != R.string.visit_unavailable -> R.string.visit_unavailable
            else -> 0
        }
        if (decision != 0) Text(stringResource(decision), Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
        if (linked != VisitFileStatus.NONE) FilterChip(desk.noteOnly, { desk.toggleNoteOnly(composer) },
            { Text(stringResource(R.string.visit_note_only)) }, enabled = idle)
    }
    if (desk.reading) Text(stringResource(R.string.visit_reading), style = AlphaStyle.small)
    if (desk.fileFailed) Text(stringResource(R.string.visit_failed), Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
    desk.file?.let { Text(it.selected.name, style = AlphaStyle.label) }
    FlowRow {
        if (desk.fileFailed) TextButton(onClick = { desk.pick() }, enabled = idle) { Text(stringResource(R.string.visit_retry)) }
        if (desk.file != null || desk.reading || desk.fileFailed) TextButton(onClick = { desk.removeFile() }, enabled = idle) {
            Text(stringResource(R.string.visit_remove))
        }
        if (desk.file != null && composer.draft.text.isBlank()) {
            val task = stringResource(R.string.visit_task)
            TextButton(onClick = { send(task) }, enabled = idle && desk.day != null) { Text(stringResource(R.string.visit_send)) }
        }
    }
}

@Composable private fun HealthSource(source: MemoryFact, check: (() -> Unit) -> Unit) {
    var shown by remember(source.id, source.revision) { mutableStateOf(false) }
    var page by remember(source.id, source.revision) { mutableIntStateOf(0) }
    TextButton(onClick = { if (shown) shown = false else check { shown = true } }) {
        Text(if (shown) stringResource(R.string.visit_hide) else stringResource(R.string.visit_source, source.title))
    }
    if (!shown) return
    val pages = source.attachment?.pages.orEmpty()
    if (pages.isNotEmpty()) {
        Text(stringResource(R.string.visit_page, page + 1, pages.size), style = AlphaStyle.label)
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            pages.indices.forEach { FilterChip(page == it, { page = it }, { Text("${it + 1}") }) }
        }
    }
    Text(pages.getOrNull(page) ?: source.attachment?.text ?: source.text, style = AlphaStyle.body)
}

@Composable internal fun HealthDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val first = view.day ?: return
    val visit = view.capability == GoalCapability.VISIT
    Text(stringResource(if (visit) R.string.visit_day else R.string.sleep_checkin, goalDate(if (visit) first else first.plusDays(14))), style = AlphaStyle.label)
    Text(stringResource(R.string.visit_note), style = AlphaStyle.label)
    Text(view.fact.text, style = AlphaStyle.body)
    val health = view.health?.takeUnless { view.visitFile == VisitFileStatus.UNAVAILABLE } ?: return
    health.excerpt?.let { text ->
        val label = health.page?.let { stringResource(R.string.visit_excerpt_page, it) }
            ?: stringResource(R.string.visit_excerpt)
        Text(label, style = AlphaStyle.label)
        Text(text, style = AlphaStyle.body)
    }
    if (health.questions.isNotEmpty()) Text(stringResource(R.string.visit_questions), style = AlphaStyle.heading)
    health.questions.forEach { Text(it, style = AlphaStyle.body) }
    health.document?.let { source -> HealthSource(source) { opened -> desk.refresh(model, done = opened) } }
    if (visit) return
    val end = first.plusDays(13)
    val today = health.today
    val current = desk.journalDay?.takeIf { it in first..end && it <= today }
        ?: if (today > end) health.entries.keys.lastOrNull() ?: end else maxOf(first, today)
    val entry = health.entries[current]
    val label = stringResource(R.string.sleep_day, (current.toEpochDay() - first.toEpochDay() + 1).toInt(), goalDate(current))
    Text(label, style = AlphaStyle.heading)
    val draft = desk.log?.takeIf { it.first == view.token && it.second == current }
    if (draft != null) {
        AlphaField(draft.third, { desk.log = draft.copy(third = it.take(500).dropLastWhile(Char::isHighSurrogate)) },
            Modifier.fillMaxWidth(), enabled = !desk.busy, label = { Text(label) })
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AlphaButton(onClick = { desk.act(model, view, GoalAction.LOG, draft.third.trim(), current) },
                enabled = draft.third.isNotBlank() && !desk.busy) { Text(stringResource(R.string.sleep_save)) }
            TextButton(onClick = { desk.log = null }, enabled = !desk.busy) { Text(stringResource(R.string.goal_cancel)) }
        }
    } else {
        if (entry != null) Text(entry, style = AlphaStyle.body)
        AlphaButton(onClick = {
            desk.journalDay = current
            desk.log = Triple(view.token, current, entry.orEmpty())
        }, enabled = !desk.busy && current <= today) {
            Text(stringResource(if (entry == null) R.string.sleep_add else R.string.sleep_edit))
        }
    }
    FlowRow(maxItemsInEachRow = 7, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        repeat(14) { index ->
            val date = first.plusDays(index.toLong())
            val day = stringResource(R.string.sleep_day, index + 1, goalDate(date))
            val saved = date in health.entries
            val status = stringResource(when {
                saved -> R.string.sleep_recorded
                date > today -> R.string.sleep_future
                else -> R.string.sleep_empty
            })
            FilterChip(selected = date == current, onClick = { desk.journalDay = date },
                enabled = date <= today && !desk.busy && draft == null,
                modifier = Modifier.widthIn(min = 48.dp).semantics {
                    contentDescription = day
                    stateDescription = status
                }, label = { Text(if (saved) "✓ ${index + 1}" else (index + 1).toString()) })
        }
    }
}
