package com.alpha.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.*

internal val GoalView.weekLink get() = WeekLink(fact.id, fact.revision)

internal fun GoalDesk.weekChoices() = views.filter {
    it.capability != GoalCapability.WEEKLY && (it.status == GoalStatus.PENDING || it.status == GoalStatus.READY)
}

private fun weekStep(source: GoalView) = when {
    source.status == GoalStatus.BLOCKED || source.status == GoalStatus.FAILED || source.status == GoalStatus.PAUSED -> R.string.week_unblock
    source.status != GoalStatus.READY -> R.string.goal_details
    source.capability == GoalCapability.BENCHMARK -> if (source.benchmark?.let(BenchmarkGoals::isComplete) == true) R.string.benchmark_ui_open else R.string.week_work
    source.capability == GoalCapability.VISIT || source.capability == GoalCapability.SLEEP -> healthOpen(source)
    DatedGoals.supports(source.capability) -> datedOpen(source.capability)
    else -> source.lessonButton()
}

@Composable internal fun WeekCard(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val open = { desk.show(model, view.fact.id) }
    AlphaCard(Modifier.fillMaxWidth(), onClick = open) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.goal_device), style = AlphaStyle.label)
            Text(stringResource(R.string.week_title), style = AlphaStyle.readingSection)
            Text(stringResource(R.string.week_ready), style = AlphaStyle.body)
            AlphaButton(onClick = open, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.week_open)) }
        }
    }
}

@Composable internal fun WeekPicker(desk: GoalDesk, composer: ComposerState) {
    var all by remember(composer) { mutableStateOf(false) }
    val choices = desk.weekChoices()
    val links = choices.map { it.weekLink }.filter { it in desk.picks }.toSet()
    TextButton(onClick = { all = !all }, enabled = !composer.busy) { Text(stringResource(R.string.week_choose)) }
    Text(stringResource(R.string.week_count, links.size), style = AlphaStyle.small)
    if (all && choices.isEmpty()) Text(stringResource(R.string.week_empty), style = AlphaStyle.small)
    choices.forEach { item ->
        val link = item.weekLink
        val on = link in links
        val enabled = !composer.busy && (on || links.size < 8)
        if (all || on) Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, enabled = enabled, role = Role.Checkbox) {
            desk.picks = if (it) links + link else links - link
        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Checkbox(on, null, enabled = enabled)
            val twins = choices.filter { it.capability == item.capability && it.fact.text == item.fact.text }
            val copy = if (twins.size < 2) "" else " · ${twins.indexOf(item) + 1} · " + java.text.DateFormat
                .getDateTimeInstance().format(java.util.Date(item.fact.savedAt))
            Text("${stringResource(goalArea(item.capability))} · ${item.fact.text}$copy", Modifier.weight(1f), style = AlphaStyle.body)
        }
    }
}

@Composable private fun WeekHeading(id: Int) =
    Text(stringResource(id), Modifier.semantics { heading() }, style = AlphaStyle.heading)

@Composable internal fun WeekDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val sources = desk.views.filter { it.capability != GoalCapability.WEEKLY }.associateBy { it.weekLink }
    fun open(link: WeekLink) = desk.refresh(model) {
        val current = desk.views.firstOrNull { it.fact.id == view.fact.id }
        if (desk.open && desk.selected == view.fact.id && current?.token == view.token &&
            link in current.selection && desk.views.any { it.weekLink == link }) desk.show(model, link.id)
    }
    val week = view.week?.takeIf { report ->
        view.status == GoalStatus.READY && report.next in sources && report.entries.all { it.link in sources }
    }
    if (week == null) {
        if (view.status == GoalStatus.PENDING) {
            val day = java.text.DateFormat.getDateInstance().format(java.util.Date(view.due))
            Text(stringResource(R.string.week_due, day), style = AlphaStyle.label)
            Text(stringResource(R.string.week_none), style = AlphaStyle.body)
        }
        WeekHeading(R.string.week_linked)
        view.selection.mapNotNull { sources[it] }.forEachIndexed { index, source ->
            TextButton(onClick = { open(source.weekLink) }) {
                Text("${index + 1} · ${stringResource(goalArea(source.capability))}")
            }
        }
        return
    }
    val states = stringArrayResource(R.array.week_status)
    @Composable fun Claim(entry: WeekEntry) {
        TextButton(onClick = { open(entry.link) }) {
            val progress = when (entry.capability) {
                GoalCapability.BENCHMARK -> stringResource(R.string.gp_checked, entry.progress, 2)
                GoalCapability.BILL, GoalCapability.TRIP -> stringResource(R.string.week_items, entry.progress)
                GoalCapability.SLEEP -> stringResource(R.string.gp_notes, entry.progress)
                GoalCapability.LESSON -> if (entry.progress > 0) stringResource(R.string.gp_lessons, entry.progress) else null
                GoalCapability.COURSE -> if (entry.progress > 0) stringResource(R.string.gp_practice, entry.progress) else null
                GoalCapability.PROMISE -> if (entry.status == GoalStatus.DONE) stringResource(R.string.week_kept) else null
                else -> null
            }
            val status = states[entry.status.ordinal]
            val evidence = when {
                entry.status == GoalStatus.DONE && entry.capability == GoalCapability.PROMISE -> progress
                entry.status == GoalStatus.DONE || entry.status == GoalStatus.READY ||
                    (entry.capability == GoalCapability.LESSON && entry.progress > 0) ->
                    listOfNotNull(status, progress).joinToString(" · ")
                else -> status
            }
            Text(stringResource(R.string.week_row, week.entries.indexOf(entry) + 1,
                stringResource(goalArea(entry.capability)), evidence ?: status))
        }
    }
    WeekHeading(R.string.week_changed)
    val changed = week.entries.filter { it.changed }
    if (changed.isEmpty()) Text(stringResource(R.string.week_unchanged), style = AlphaStyle.body)
    changed.forEach { Claim(it) }
    WeekHeading(R.string.week_blockers)
    val blocked = week.entries.filter { it.status == GoalStatus.BLOCKED || it.status == GoalStatus.FAILED }
    if (blocked.isEmpty()) Text(stringResource(R.string.week_clear), style = AlphaStyle.body)
    blocked.forEach { Claim(it) }
    WeekHeading(R.string.week_next)
    AlphaButton(onClick = { open(week.next) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(weekStep(sources.getValue(week.next))))
    }
}
