package com.alpha.assistant.memory

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.YearMonth

@Composable internal fun SectionTitle(id: Int) {
    Text(stringResource(id), Modifier.padding(top = 6.dp).semantics { heading() }, style = AlphaStyle.readingSection)
}

/** The day of each goal in the library. A row reads it, because the record of a goal has only the time of its words. */
internal val LocalGoalDays = staticCompositionLocalOf<Map<String, java.time.LocalDate>> { emptyMap() }

/** The time of the event, or the time of the record with its name. */
@Composable internal fun MemoryFact.recordDate(): String =
    if (details.observedAt != null) localDate(eventTime) else stringResource(R.string.vault_recorded, localDate(eventTime))

@Composable internal fun RecordRow(fact: MemoryFact, active: Boolean, select: (MemoryFact) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val details = fact.details
    val accent = details.area.ink()
    val schedule = details.commitment
    val goalDay = LocalGoalDays.current[fact.id]
    val subtitle = when {
        details.processing != Processing.READY -> stringResource(details.processing.label)
        !details.validAt(System.currentTimeMillis()) -> stringResource(R.string.vault_expired)
        schedule?.progress == Progress.COMPLETE -> stringResource(R.string.vault_completed)
        schedule?.progress == Progress.DISMISSED -> stringResource(R.string.vault_dismissed)
        schedule?.dueAt != null -> localDate(schedule.dueAt, true)
        goalDay != null -> stringResource(R.string.vault_goal_day, talkDay(goalDay))
        schedule?.condition?.isNotEmpty() == true -> schedule.condition
        details.steps.isNotEmpty() -> stringResource(R.string.vault_step_progress, details.steps.count { it.done }, details.steps.size)
        details.subject.isNotBlank() && details.type != RecordType.OBSERVATION -> details.subject
        else -> fact.recordDate()
    }
    val shape = AlphaStyle.block
    Row(Modifier.fillMaxWidth().clip(shape).background(if (active) colors.primaryContainer else colors.surfaceContainer)
        .border(1.dp, if (active) accent else colors.outlineVariant, shape)
        .selectable(active, role = Role.Button) { select(fact) }
        .heightIn(min = 60.dp).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (details.type == RecordType.RELATIONSHIP) {
            Box(Modifier.size(36.dp).clip(AlphaStyle.pill).background(accent.copy(alpha = 0.12f)), contentAlignment = Alignment.Center) {
                Text(fact.title.take(1).uppercase(), style = AlphaStyle.heading, color = accent)
            }
        } else AlphaIcon(if (fact.attachment != null) Glyph.File else details.type.icon, Modifier.size(22.dp), color = accent)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(fact.title, style = AlphaStyle.label, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = AlphaStyle.small, color = colors.onSurfaceVariant)
            details.value?.let { Text(it.display(), style = AlphaStyle.label, color = accent) }
            if (details.inferred) Text(stringResource(R.string.vault_suggested), style = AlphaStyle.small, color = colors.onSurfaceVariant)
            if (details.steps.isNotEmpty()) LinearProgressIndicator(
                progress = { details.steps.count { it.done }.toFloat() / details.steps.size },
                modifier = Modifier.fillMaxWidth().padding(top = 5.dp), color = accent)
        }
        AlphaIcon(Glyph.Chevron, Modifier.size(15.dp))
    }
}

private data class Section(val title: Int, val types: Set<RecordType>) {
    constructor(title: Int, vararg types: RecordType) : this(title, types.toSet())
}

private fun MemoryArea.sections(): List<Section> = when (this) {
    MemoryArea.ME -> listOf(
        Section(R.string.vault_priorities, RecordType.PRIORITY),
        Section(R.string.res_preferences, RecordType.PREFERENCE),
        Section(R.string.vault_goals, RecordType.GOAL),
        Section(R.string.vault_profile, RecordType.FACT, RecordType.EVENT),
    )
    MemoryArea.HEALTH -> listOf(
        Section(R.string.vault_next_visit, RecordType.APPOINTMENT),
        Section(R.string.vault_history, RecordType.EVENT, RecordType.FACT, RecordType.OBSERVATION),
    )
    MemoryArea.PEOPLE -> listOf(
        Section(R.string.vault_contacts, RecordType.RELATIONSHIP),
        Section(R.string.vault_agreements, RecordType.COMMITMENT, RecordType.EVENT),
    )
    MemoryArea.LEARNING -> listOf(
        Section(R.string.vault_skills, RecordType.SKILL),
        Section(R.string.vault_assessments, RecordType.ASSESSMENT),
        Section(R.string.vault_goals, RecordType.GOAL),
    )
    MemoryArea.WORK -> listOf(
        Section(R.string.vault_projects, RecordType.PROJECT),
        Section(R.string.vault_decisions, RecordType.DECISION),
        Section(R.string.vault_waiting, RecordType.DEPENDENCY, RecordType.COMMITMENT),
    )
    MemoryArea.FINANCES -> listOf(
        Section(R.string.vault_subscriptions, RecordType.SUBSCRIPTION, RecordType.BILL),
        Section(R.string.vault_budgets, RecordType.BUDGET),
        Section(R.string.vault_goals, RecordType.GOAL),
        Section(R.string.vault_expenses, RecordType.EXPENSE),
    )
    MemoryArea.LIFE -> listOf(Section(R.string.vault_plans, RecordType.COMMITMENT, RecordType.EVENT))
    MemoryArea.INBOX -> emptyList()
} + Section(R.string.res_documents, RecordType.DOCUMENT)

internal fun MemoryArea.firstInLayout(records: List<MemoryFact>): MemoryFact? {
    for (group in sections()) {
        val first = records.asSequence().filter { it.details.type in group.types }.minWithOrNull(eventOrder)
        if (first != null) return first
    }
    return records.firstOrNull()
}

private val eventOrder = compareBy<MemoryFact> { it.details.commitment?.progress != Progress.OPEN }
    .thenBy { it.details.commitment?.dueAt ?: Long.MAX_VALUE }.thenByDescending { it.eventTime }

internal fun LazyListScope.areaContents(area: MemoryArea, records: List<MemoryFact>, state: MemoryPageState, selected: String?,
    now: Long, choose: (MemoryFact) -> Unit) {
    val live = records.filter { it.details.validAt(now) && it.details.processing == Processing.READY }
    if (area == MemoryArea.HEALTH || area == MemoryArea.FINANCES) charts(area, live, choose)
    val sections = area.sections()
    val covered = sections.flatMap { it.types }.toSet()
    val remainder = records.map { it.details.type }.toSet() - covered
    val groups = sections + Section(R.string.vault_other, remainder)
    for (group in groups) {
        val rows = records.filter { it.details.type in group.types }.sortedWith(eventOrder)
        if (rows.isEmpty()) continue
        item { SectionTitle(group.title) }
        if (area == MemoryArea.LEARNING && group.title == R.string.vault_skills) {
            val skills = rows.filter { it in live && !it.details.inferred }
            if (skills.isNotEmpty()) item {
                AlphaButton({ state.saveView(ViewBinding(area, MemoryComponent.Exercise)) }, outlined = true) {
                    AlphaIcon(Glyph.Play, Modifier.size(18.dp), color = area.ink())
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.vault_practise))
                }
            }
        }
        items(rows, key = { it.id }) { row -> RecordRow(row, selected == row.id, choose) }
    }
}

private data class ChartPoint(val caption: String, val amount: java.math.BigDecimal, val sources: List<MemoryFact>) {
    @Composable fun display(): String {
        val quantity = requireNotNull(sources.first().details.value)
        return displayQuantity(amount, quantity.unit, quantity.money)
    }
}

/** Bucket only like quantities. A missing month stays missing and no currency conversion takes place. */
internal fun LazyListScope.charts(area: MemoryArea, records: List<MemoryFact>, choose: (MemoryFact) -> Unit) {
    val measured = records.filter { !it.details.inferred && it.details.value != null &&
        (it.details.type == RecordType.OBSERVATION || it.details.type == RecordType.EXPENSE) }
    if (measured.isEmpty()) return
    val spending = area == MemoryArea.FINANCES
    item { SectionTitle(if (spending) R.string.vault_spending else R.string.vault_measurements) }
    val groups = measured.groupBy { (if (spending) "" else it.details.subject) to it.details.value!!.unit }
    for ((metric, samples) in groups) {
        item {
            val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
            val points = remember(samples, locale) {
                val zone = ZoneId.systemDefault()
                val byDate = samples.sortedBy { it.eventTime }
                val format = DateTimeFormatter.ofPattern(if (spending) "MMM yyyy" else "d MMM", locale)
                fun date(row: MemoryFact) = Instant.ofEpochMilli(row.eventTime).atZone(zone).toLocalDate()
                if (spending) byDate.groupBy { YearMonth.from(date(it)) }.entries.toList().takeLast(6).map { (month, rows) ->
                    val total = rows.sumOf { it.details.value!!.number }
                    ChartPoint(month.format(format), total, rows)
                } else byDate.takeLast(7).map { ChartPoint(date(it).format(format), it.details.value!!.number, listOf(it)) }
            }
            MetricChart(metric.first.ifBlank { metric.second }, area, points, choose)
        }
    }
}

@Composable private fun MetricChart(title: String, area: MemoryArea, points: List<ChartPoint>, choose: (MemoryFact) -> Unit) {
    if (points.isEmpty()) return
    val colors = MaterialTheme.colorScheme
    val ink = area.ink()
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    val chosen = points[selected]
    val min = minOf(0f, points.minOf { it.amount.toFloat() })
    val range = (maxOf(0f, points.maxOf { it.amount.toFloat() }) - min).coerceAtLeast(0.000001f)
    var sources by remember(points, selected) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(AlphaStyle.card).background(ink.copy(alpha = 0.06f))
        .border(1.dp, colors.outlineVariant, AlphaStyle.card).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = AlphaStyle.label, color = ink)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(chosen.display(), style = AlphaStyle.readingTitle)
            Text(chosen.caption, style = AlphaStyle.small, color = colors.onSurfaceVariant)
        }
        val values = points.map { it.display() }
        if (points.size > 1) Row(Modifier.fillMaxWidth().height(80.dp), horizontalArrangement = Arrangement.spacedBy(5.dp),
            verticalAlignment = Alignment.Bottom) {
            points.forEachIndexed { index, point ->
                val isSelected = index == selected
                val value = point.amount.toFloat()
                val height = (kotlin.math.abs(value) / range).coerceIn(0f, 1f)
                val baseline = (-min / range).coerceIn(0f, 1f)
                val description = point.caption + " · " + values[index]
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().selectable(isSelected, role = Role.Button) { selected = index }
                    .semantics { contentDescription = description }) {
                    val top = if (value >= 0f) 1f - baseline - height else 1f - baseline
                    Box(Modifier.offset(y = maxHeight * top.coerceAtLeast(0f)).fillMaxWidth()
                        .height(maxHeight * height).clip(AlphaStyle.block)
                        .background(if (isSelected) ink else ink.copy(alpha = 0.4f)))
                    if (isSelected) HorizontalDivider(Modifier.align(Alignment.BottomCenter), thickness = 3.dp, color = ink)
                }
            }
        }
        if (points.size > 1) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(points.first().caption, style = AlphaStyle.small, color = colors.onSurfaceVariant)
            Text(points.last().caption, style = AlphaStyle.small, color = colors.onSurfaceVariant)
        }
        TextButton(onClick = { if (chosen.sources.size == 1) choose(chosen.sources.first()) else sources = !sources }) {
            AlphaIcon(Glyph.Link, Modifier.size(17.dp), color = ink)
            Spacer(Modifier.width(8.dp))
            Text(stringResource(R.string.vault_source_count, chosen.sources.size), color = ink)
        }
        if (sources) chosen.sources.forEach { RecordRow(it, false, choose) }
    }
}
/** Compare successive measurements of the same kind. A different unit or subject starts another series. */
internal fun LazyListScope.compareValues(rows: List<MemoryFact>, choose: (MemoryFact) -> Unit) {
    val groups = rows.groupBy { Triple(it.details.type, it.details.subject, requireNotNull(it.details.value).unit) }
    for ((series, entries) in groups) {
        item {
            Text(series.second.ifBlank { stringResource(series.first.label) } + " · " + series.third,
                Modifier.semantics { heading() }, style = AlphaStyle.readingSection)
            Text(stringResource(R.string.vault_newest_change), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val ordered = entries.sortedByDescending { it.eventTime }
        for ((index, row) in ordered.withIndex()) item(key = row.id) {
            val value = requireNotNull(row.details.value)
            val previous = ordered.getOrNull(index + 1)?.details?.value
            val change = previous?.let { value.number - it.number }
            val delta = if (change == null) stringResource(R.string.vault_first_value)
            else (if (change.signum() < 0) "−" else if (change.signum() > 0) "+" else "") +
                displayQuantity(change.abs(), value.unit, value.money)
            Column(Modifier.fillMaxWidth().clip(AlphaStyle.block).background(MaterialTheme.colorScheme.surfaceContainer)
                .clickable(role = Role.Button) { choose(row) }.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(row.title, style = AlphaStyle.label)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(15.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(localDate(row.eventTime), style = AlphaStyle.small)
                    Text(value.display(), color = row.details.area.ink(), style = AlphaStyle.label)
                    Text(delta, style = AlphaStyle.small)
                    AlphaIcon(Glyph.Link, Modifier.size(18.dp), color = row.details.area.ink())
                }
            }
        }
    }
}
