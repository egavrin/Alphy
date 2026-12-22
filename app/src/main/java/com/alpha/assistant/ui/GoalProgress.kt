package com.alpha.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.*

@Composable private fun ProgressLine(text: String) = Text(text, style = AlphaStyle.small)

private fun progressDate(time: Long) = java.text.DateFormat.getDateInstance().format(java.util.Date(time))

@Composable private fun progressReport(reports: List<GoalReport>, single: Boolean): String {
    val used = reports.count { it.use == GoalUse.USED }
    val minutes = reports.mapNotNull { it.minutes }
    val steps = reports.mapNotNull { it.steps }
    val interrupted = reports.count { it.interrupted }
    val parts = mutableListOf<String>()
    if (used > 0) parts += if (single) stringResource(R.string.gp_used) else stringResource(R.string.gp_used_count, used)
    if (reports.size > used) parts += if (single) stringResource(R.string.gp_skipped) else stringResource(R.string.gp_skipped_count, reports.size - used)
    if (minutes.isNotEmpty()) parts += stringResource(R.string.gp_minutes_total, minutes.sum())
    if (steps.isNotEmpty()) parts += stringResource(R.string.gp_steps_total, steps.sum())
    if (interrupted > 0) parts += if (single) stringResource(R.string.gp_interrupted) else stringResource(R.string.gp_interrupted_count, interrupted)
    return parts.joinToString(" · ")
}

@Composable internal fun GoalSummary(items: List<GoalView>) {
    val working = items.filter { it.status in setOf(GoalStatus.READY, GoalStatus.PENDING, GoalStatus.BLOCKED, GoalStatus.FAILED) }
    val done = items.filter { it.status == GoalStatus.DONE }
    val lessons = items.count { it.completedAt != null && it.capability == GoalCapability.LESSON }
    val practice = done.count { it.completedAt != null && it.capability == GoalCapability.COURSE }
    val plans = done.count { it.capability == GoalCapability.BENCHMARK }
    val notes = items.filter { it.capability == GoalCapability.SLEEP }.sumOf { it.health?.entries?.size ?: 0 }
    val reports = items.mapNotNull { it.report }
    if (working.isEmpty() && done.isEmpty() && lessons == 0 && notes == 0 && reports.isEmpty()) return
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surfaceVariant, shape = AlphaStyle.block) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.gp_summary), Modifier.semantics { heading() }, style = AlphaStyle.heading)
            if (lessons > 0) ProgressLine(stringResource(R.string.gp_lessons, lessons))
            if (practice > 0) ProgressLine(stringResource(R.string.gp_practice, practice))
            if (plans > 0) ProgressLine(stringResource(R.string.gp_plans, plans))
            done.filter { DatedGoals.supports(it.capability) }.groupBy { it.capability }.forEach { (kind, closed) ->
                ProgressLine(stringResource(R.string.gp_closed, stringResource(datedTitle(kind)), closed.size))
            }
            if (notes > 0) ProgressLine(stringResource(R.string.gp_notes, notes))
            if (reports.isNotEmpty()) ProgressLine(progressReport(reports, false))
            if (working.isNotEmpty()) ProgressLine(stringResource(R.string.gp_working, working.size))
        }
    }
}

/** Show the evidence next to the goal that opens it. Keep private notes inside the detail. */
@Composable internal fun GoalProgress(view: GoalView) {
    ProgressLine(stringResource(R.string.gp_changed, stringResource(goalArea(view.capability)), progressDate(view.lastChanged)))
    val items = view.task?.items.orEmpty()
    val lesson = view.lesson
    val plan = view.benchmark
    val day = view.day
    if (view.status == GoalStatus.PENDING && view.completedAt != null)
        ProgressLine(stringResource(R.string.goal_next_review, progressDate(view.due)))
    if (view.status != GoalStatus.READY) return
    when {
        items.isNotEmpty() -> ProgressLine(stringResource(R.string.gp_checked, items.count { it.checked }, items.size))
        lesson != null -> ProgressLine(stringResource(R.string.goal_step, minOf(view.cursor + 1, lesson.steps.size), lesson.steps.size))
        plan != null -> ProgressLine(stringResource(if (BenchmarkGoals.isComplete(plan))
            R.string.benchmark_ui_finish else R.string.benchmark_ui_next))
        view.capability == GoalCapability.SLEEP && day != null && view.health?.followUp == false ->
            ProgressLine(stringResource(R.string.sleep_checkin, goalDate(day.plusDays(14))))
    }
}

@Composable internal fun GoalFeedback(view: GoalView, busy: Boolean, save: (GoalReport?) -> Unit) {
    val saved = view.report
    var expanded by remember(view.fact.id, view.token) { mutableStateOf(false) }
    var use by remember(view.fact.id, view.token, saved) { mutableStateOf(saved?.use) }
    var minutes by remember(view.fact.id, view.token, saved) { mutableStateOf(saved?.minutes?.toString().orEmpty()) }
    var steps by remember(view.fact.id, view.token, saved) { mutableStateOf(saved?.steps?.toString().orEmpty()) }
    var interrupted by remember(view.fact.id, view.token, saved) { mutableStateOf(saved?.interrupted == true) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (saved != null) ProgressLine(progressReport(listOf(saved), true))
        TextButton(onClick = { expanded = !expanded }) { Text(stringResource(R.string.gp_feedback)) }
        if (expanded) {
            ProgressLine(stringResource(R.string.gp_feedback_note))
            listOf(GoalUse.USED to R.string.gp_used, GoalUse.SKIPPED to R.string.gp_skipped).forEach { (choice, label) ->
                Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(use == choice, enabled = !busy, role = Role.RadioButton) { use = choice },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    RadioButton(use == choice, null, enabled = !busy)
                    Text(stringResource(label), style = AlphaStyle.body)
                }
            }
            val used = use == GoalUse.USED
            val time = minutes.toIntOrNull()
            val fewer = steps.toIntOrNull()
            val badTime = (time ?: 0) > 1440
            val badSteps = (fewer ?: 0) > 100
            val numbers = KeyboardOptions(keyboardType = KeyboardType.Number)
            if (used) {
                AlphaField(minutes, { minutes = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text(stringResource(R.string.gp_minutes)) }, isError = badTime, keyboardOptions = numbers, singleLine = true)
                AlphaField(steps, { steps = it.filter(Char::isDigit).take(3) }, Modifier.fillMaxWidth(), enabled = !busy,
                    label = { Text(stringResource(R.string.gp_steps)) }, isError = badSteps, keyboardOptions = numbers, singleLine = true)
            }
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(interrupted, enabled = !busy, role = Role.Checkbox) { interrupted = it },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Checkbox(interrupted, null, enabled = !busy)
                Text(stringResource(R.string.gp_interrupted), style = AlphaStyle.body)
            }
            AlphaButton(onClick = {
                use?.let { save(GoalReport(it, time?.takeIf { used }, interrupted, fewer?.takeIf { used })) }
            }, enabled = !busy && use != null && (!used || !badTime && !badSteps), outlined = true) {
                Text(stringResource(R.string.gp_save))
            }
            if (saved != null) TextButton(onClick = { save(null) }, enabled = !busy) { Text(stringResource(R.string.gp_clear)) }
        }
    }
}
