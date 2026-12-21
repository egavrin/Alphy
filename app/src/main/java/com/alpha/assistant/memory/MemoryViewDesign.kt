package com.alpha.assistant.memory

import com.alpha.assistant.R
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SemanticUnavailable
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Bindings may narrow a host-owned query. They can never choose a table, field, profile or destination. */
internal enum class ViewFocus(val label: Int) {
    SLEEP(R.string.vault_focus_sleep), ACTIVITY(R.string.vault_focus_activity),
    SLEEP_ACTIVITY(R.string.vault_focus_routine), EXPENSES(R.string.vault_expenses),
    PAYMENTS(R.string.vault_focus_payments), DECISIONS(R.string.vault_decisions);

    fun supports(area: MemoryArea, component: MemoryComponent) = when (this) {
        SLEEP, ACTIVITY, SLEEP_ACTIVITY -> area == MemoryArea.HEALTH && component in metrics
        EXPENSES -> area == MemoryArea.FINANCES && component in metrics
        PAYMENTS -> area == MemoryArea.FINANCES && component in setOf(MemoryComponent.Timeline, MemoryComponent.Checklist)
        DECISIONS -> area == MemoryArea.WORK && component in setOf(MemoryComponent.Timeline, MemoryComponent.ProjectCard)
    }

    fun accepts(row: MemoryFact): Boolean {
        val data = row.details
        return when (this) {
            SLEEP -> data.sourceKind == "SLEEP" || sleep.containsMatchIn(data.subject)
            ACTIVITY -> data.sourceKind == "STEPS" || data.value?.unit == "steps" || activity.containsMatchIn(data.subject)
            SLEEP_ACTIVITY -> SLEEP.accepts(row) || ACTIVITY.accepts(row)
            EXPENSES -> data.type == RecordType.EXPENSE
            PAYMENTS -> data.type == RecordType.BILL || data.type == RecordType.SUBSCRIPTION
            DECISIONS -> data.type == RecordType.DECISION
        }
    }

    companion object {
        private val metrics = setOf(MemoryComponent.MetricChart, MemoryComponent.ComparisonTable)
        val sleep = Regex("""\b(sleep\p{L}*|asleep|сон|сна|сном|сне)\b""", RegexOption.IGNORE_CASE)
        val activity = Regex("""\b(activit|steps?|walking|exercise|активност|шаг|ходьб|нагрузк|тренировк)\p{L}*\b""", RegexOption.IGNORE_CASE)
    }
}

private val MemoryComponent.description get() = when (this) {
    MemoryComponent.MetricChart -> "A chart of measurements or spending over time. График показателей или расходов."
    MemoryComponent.ComparisonTable -> "Compare amounts by date and unit. Сравнить значения по датам."
    MemoryComponent.Timeline -> "Events, appointments or decisions in order. Календарь событий, встреч и решений."
    MemoryComponent.DocumentCard -> "My documents, receipts and attachments. Мои документы, чеки и файлы."
    MemoryComponent.SourceLink -> "A list of references to original sources. Список первоисточников."
    MemoryComponent.KnowledgeMap -> "My learning progress, skills and assessments. Мой прогресс в учёбе, навыки и оценки."
    MemoryComponent.GoalProgress -> "Progress towards personal goals. Продвижение к цели."
    MemoryComponent.ProjectCard -> "Project overview, decisions and dependencies. Обзор рабочих проектов и решений."
    MemoryComponent.Checklist -> "To-do list, commitments and steps to finish. Список задач и обещаний."
    MemoryComponent.Exercise -> "Practice a subject with a recall exercise. Упражнение для повторения темы."
}

/** The local model only sees the question and the closed component catalog. No record text goes into layout selection. */
internal suspend fun MemoryStore.designView(request: String, access: MemoryAccess): ViewBinding? = withContext(Dispatchers.IO) {
    val area = requireNotNull(access.areas.singleOrNull())
    require(area != MemoryArea.INBOX && read { area in space(access.space).areas })
    val text = request.trim().lowercase(Locale.ROOT).replace('ё', 'е')
    if (text.isEmpty() || text.length > 240 || text.any { it in "{};<>\\=" } ||
        Regex("""\b(sql|select|insert|delete|update|drop|javascript|script|http|https)\b""").containsMatchIn(text)) {
        return@withContext null
    }
    fun has(pattern: String) = Regex("""\b(?:$pattern)\p{L}*\b""").containsMatchIn(text)
    val period = Regex("""\b(\d+)\s*(days?|дн\p{L}*|сут\p{L}*)\b""").find(text)?.groupValues?.get(1)
    val days = when {
        period != null -> period.toIntOrNull()?.takeIf { it in 1..366 } ?: return@withContext null
        has("week|недел") -> 7
        has("month|месяц") -> 30
        has("quarter|квартал") -> 90
        has("year|год") -> 365
        else -> null
    }
    val sleep = ViewFocus.sleep.containsMatchIn(text)
    val activity = ViewFocus.activity.containsMatchIn(text) && area == MemoryArea.HEALTH
    val focus = when {
        sleep && activity -> ViewFocus.SLEEP_ACTIVITY
        sleep -> ViewFocus.SLEEP
        activity -> ViewFocus.ACTIVITY
        has("expense|spending|spent|трат|расход") -> ViewFocus.EXPENSES
        has("subscription|bill|payment|подписк|платеж|счет") -> ViewFocus.PAYMENTS
        has("decision|решени") -> ViewFocus.DECISIONS
        else -> null
    }
    val chosen = when {
        has("compar|difference|table|сравн|таблиц|разниц") -> MemoryComponent.ComparisonTable
        focus == ViewFocus.PAYMENTS || focus == ViewFocus.DECISIONS -> MemoryComponent.Timeline
        focus != null || has("chart|trend|metric|график|диаграмм|измерен") -> MemoryComponent.MetricChart
        has("document|receipt|file|документ|файл|чек") -> MemoryComponent.DocumentCard
        has("practice|exercise|quiz|повтор|упражнен|практик") -> MemoryComponent.Exercise
        has("skill|learning|assessment|lesson|навык|обучен|учеб|урок|знани|успеваемост") -> MemoryComponent.KnowledgeMap
        has("project|проект") -> MemoryComponent.ProjectCard
        has("goal|цель|цели|целям") -> MemoryComponent.GoalProgress
        has("source|источник") -> MemoryComponent.SourceLink
        has("checklist|tasks?|todo|promis|to-do|задач|обещан|дела|список дел") -> MemoryComponent.Checklist
        has("timeline|appointment|event|calendar|хронологи|событи|встреч|календар") -> MemoryComponent.Timeline
        else -> {
            val options = MemoryComponent.entries.filter { it.supports(area) }
            val ranked = try {
                SemanticRuntime.get(app).rank(text, options, { it.description })
            } catch (_: SemanticUnavailable) { return@withContext null }
            val match = ranked.firstOrNull() ?: return@withContext null
            if (match.score < 0.80f || match.score - (ranked.getOrNull(1)?.score ?: 0f) < 0.025f) return@withContext null
            match.item
        }
    }
    if (!chosen.supports(area) || focus?.supports(area, chosen) == false) return@withContext null
    ViewBinding.parse(ViewBinding(area, chosen, days, focus).json())
}
