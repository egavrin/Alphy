package com.alpha.assistant.memory

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import com.alpha.assistant.R
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.ResonanceContext
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date

internal val MemoryArea.label get() = when (this) {
    MemoryArea.ME -> R.string.vault_me
    MemoryArea.HEALTH -> R.string.vault_health
    MemoryArea.PEOPLE -> R.string.vault_people
    MemoryArea.LEARNING -> R.string.vault_learning
    MemoryArea.WORK -> R.string.vault_work
    MemoryArea.FINANCES -> R.string.vault_finances
    MemoryArea.LIFE -> R.string.vault_life
    MemoryArea.INBOX -> R.string.vault_inbox
}
internal val MemoryArea.hint get() = when (this) {
    MemoryArea.ME -> R.string.vault_me_hint
    MemoryArea.HEALTH -> R.string.vault_health_hint
    MemoryArea.PEOPLE -> R.string.vault_people_hint
    MemoryArea.LEARNING -> R.string.vault_learning_hint
    MemoryArea.WORK -> R.string.vault_work_hint
    MemoryArea.FINANCES -> R.string.vault_finances_hint
    MemoryArea.LIFE -> R.string.vault_life_hint
    MemoryArea.INBOX -> R.string.vault_inbox_hint
}
internal val MemoryArea.icon get() = when (this) {
    MemoryArea.ME -> Glyph.Profile
    MemoryArea.HEALTH -> Glyph.Heart
    MemoryArea.PEOPLE -> Glyph.People
    MemoryArea.LEARNING -> Glyph.Learn
    MemoryArea.WORK -> Glyph.Suitcase
    MemoryArea.FINANCES -> Glyph.Coins
    MemoryArea.LIFE -> Glyph.Leaf
    MemoryArea.INBOX -> Glyph.Archive
}
internal val MemoryArea.tone get() = when (this) {
    MemoryArea.HEALTH, MemoryArea.FINANCES -> ResonanceContext.Health
    MemoryArea.WORK -> ResonanceContext.Control
    MemoryArea.LEARNING -> ResonanceContext.Learning
    MemoryArea.PEOPLE -> ResonanceContext.Creation
    else -> ResonanceContext.Chat
}
@Composable internal fun MemoryArea.ink() = tone.foreground(isSystemInDarkTheme())

internal val RecordType.label get() = when (this) {
    RecordType.FACT -> R.string.vault_fact
    RecordType.PRIORITY -> R.string.vault_priority
    RecordType.PREFERENCE -> R.string.vault_preference
    RecordType.GOAL -> R.string.vault_goal
    RecordType.EVENT -> R.string.vault_event
    RecordType.DECISION -> R.string.vault_decision
    RecordType.COMMITMENT -> R.string.vault_commitment
    RecordType.OBSERVATION -> R.string.vault_observation
    RecordType.RELATIONSHIP -> R.string.vault_relationship
    RecordType.APPOINTMENT -> R.string.vault_appointment
    RecordType.SKILL -> R.string.vault_skill
    RecordType.ASSESSMENT -> R.string.vault_assessment
    RecordType.PROJECT -> R.string.vault_project
    RecordType.DEPENDENCY -> R.string.vault_dependency
    RecordType.EXPENSE -> R.string.vault_expense
    RecordType.SUBSCRIPTION -> R.string.vault_subscription
    RecordType.BUDGET -> R.string.vault_budget
    RecordType.BILL -> R.string.vault_bill
    RecordType.DOCUMENT -> R.string.vault_document
}
internal val RecordType.icon get() = when (this) {
    RecordType.FACT, RecordType.DECISION -> Glyph.Notebook
    RecordType.PREFERENCE -> Glyph.Settings
    RecordType.PRIORITY -> Glyph.Check
    RecordType.GOAL -> Glyph.Target
    RecordType.EVENT, RecordType.APPOINTMENT -> Glyph.Calendar
    RecordType.COMMITMENT -> Glyph.Bell
    RecordType.OBSERVATION -> Glyph.Heart
    RecordType.RELATIONSHIP -> Glyph.Profile
    RecordType.SKILL -> Glyph.Learn
    RecordType.ASSESSMENT -> Glyph.Check
    RecordType.PROJECT -> Glyph.Layers
    RecordType.DEPENDENCY -> Glyph.Clock
    RecordType.EXPENSE -> Glyph.Cart
    RecordType.SUBSCRIPTION -> Glyph.Repeat
    RecordType.BUDGET, RecordType.BILL -> Glyph.Coins
    RecordType.DOCUMENT -> Glyph.File
}
internal val MemoryComponent.label get() = when (this) {
    MemoryComponent.MetricChart -> R.string.vault_component_chart
    MemoryComponent.Timeline -> R.string.vault_component_timeline
    MemoryComponent.DocumentCard -> R.string.vault_component_docs
    MemoryComponent.SourceLink -> R.string.vault_component_sources
    MemoryComponent.ComparisonTable -> R.string.vault_component_compare
    MemoryComponent.KnowledgeMap -> R.string.vault_component_skills
    MemoryComponent.GoalProgress -> R.string.vault_component_goals
    MemoryComponent.ProjectCard -> R.string.vault_component_projects
    MemoryComponent.Checklist -> R.string.vault_component_checklist
    MemoryComponent.Exercise -> R.string.vault_component_exercise
}
internal val Origin.label get() = when (this) {
    Origin.STATEMENT -> R.string.res_record_note
    Origin.MESSAGE -> R.string.vault_source_chat
    Origin.DOCUMENT, Origin.EXTRACT -> R.string.vault_source_document
    Origin.RECORDING -> R.string.vault_source_audio
    Origin.CAMERA -> R.string.vault_source_photo
    Origin.CONNECTOR -> R.string.vault_source_device
    Origin.LEGACY -> R.string.vault_source_old
}
internal val Recurrence.label get() = when (this) {
    Recurrence.ONCE -> R.string.vault_once
    Recurrence.MONTHLY -> R.string.vault_monthly
    Recurrence.YEARLY -> R.string.vault_yearly
}
internal val Processing.label get() = when (this) {
    Processing.READY -> R.string.vault_saved_file
    Processing.PENDING -> R.string.vault_pending
    Processing.STOPPED -> R.string.vault_stopped
    Processing.UNAVAILABLE -> R.string.vault_failed
}
@Composable internal fun localDate(time: Long, includeTime: Boolean = false): String {
    if (time == 0L) return stringResource(R.string.res_unknown_date)
    val locale = LocalConfiguration.current.locales[0]
    return remember(time, locale, includeTime) {
        val format = if (includeTime) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, locale)
            else DateFormat.getDateInstance(DateFormat.MEDIUM, locale)
        format.format(Date(time))
    }
}
@Composable internal fun Measure.display() = displayQuantity(number, unit, money)

@Composable internal fun displayQuantity(number: java.math.BigDecimal, unit: String, money: Boolean): String {
    val locale = LocalConfiguration.current.locales[0]
    if (unit == "ms") {
        val minutes = number.toLong() / 60_000
        return "${minutes / 60} ${stringResource(R.string.vault_unit_hours)} ${minutes % 60} ${stringResource(R.string.vault_unit_minutes)}"
    }
    val text = remember(number, unit, money, locale) {
        NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = 6
            if (money) minimumFractionDigits = java.util.Currency.getInstance(unit).defaultFractionDigits
        }.format(number)
    }
    val suffix = when (unit) {
        "steps" -> stringResource(R.string.vault_unit_steps)
        "min" -> stringResource(R.string.vault_unit_minutes)
        "h" -> stringResource(R.string.vault_unit_hours)
        else -> unit
    }
    return "$text $suffix"
}
