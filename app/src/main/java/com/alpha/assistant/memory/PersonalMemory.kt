package com.alpha.assistant.memory

import org.json.JSONArray
import org.json.JSONObject
import java.util.Currency
import java.util.Locale
import java.util.UUID

enum class MemoryArea { ME, HEALTH, PEOPLE, LEARNING, WORK, FINANCES, LIFE, INBOX }
enum class SpaceKind { PERSONAL, LEARNER, WORKSPACE }
enum class RecordType {
    FACT, PREFERENCE, PRIORITY, GOAL, EVENT, DECISION, COMMITMENT, OBSERVATION, RELATIONSHIP,
    APPOINTMENT, SKILL, ASSESSMENT, PROJECT, DEPENDENCY, EXPENSE, SUBSCRIPTION, BUDGET, BILL, DOCUMENT
}
enum class Origin { STATEMENT, MESSAGE, DOCUMENT, RECORDING, CAMERA, CONNECTOR, EXTRACT, LEGACY }
enum class Processing { READY, PENDING, STOPPED, UNAVAILABLE }
enum class Progress { OPEN, COMPLETE, DISMISSED }
// Existing REVIEW_EACH_TIME records retain one-time chat review. A new tools grant cannot enable chat.
enum class Disclosure { LOCAL_ONLY, REVIEW_EACH_TIME, TOOLS_ONLY }
enum class Recurrence { ONCE, MONTHLY, YEARLY }
internal enum class LocalPurpose { BROWSE, RECALL, VIEW, REMINDER, REVIEW, CLOUD, FOLLOW_UP }

const val SELF = "self"

internal data class MemorySpace(val id: String, val kind: SpaceKind, val label: String) {
    val areas get() = when (kind) {
        SpaceKind.PERSONAL -> MemoryArea.entries.toSet()
        SpaceKind.LEARNER -> setOf(MemoryArea.LEARNING)
        SpaceKind.WORKSPACE -> setOf(MemoryArea.WORK)
    }
    companion object { val owner = MemorySpace(SELF, SpaceKind.PERSONAL, "") }
}

/** Only the trusted host constructs this context. No user text or generated view can supply a space ID. */
internal data class MemoryAccess(
    val space: String = SELF,
    val areas: Set<MemoryArea> = MemoryArea.entries.toSet(),
    val purpose: LocalPurpose = LocalPurpose.BROWSE,
    val entityId: String? = null,
) {
    fun permits(fact: MemoryFact): Boolean {
        val d = fact.details
        if (d.space != space || d.area !in areas || entityId != null && entityId != d.entityId) return false
        return when (purpose) {
            LocalPurpose.BROWSE -> true
            LocalPurpose.REVIEW -> fact.reviewable
            LocalPurpose.CLOUD -> fact.cloudEligible
            LocalPurpose.FOLLOW_UP -> d.confirmed && !d.inferred && d.processing == Processing.READY &&
                d.area in setOf(MemoryArea.ME, MemoryArea.LEARNING, MemoryArea.WORK)
            LocalPurpose.REMINDER -> d.commitment != null && !d.inferred
            LocalPurpose.RECALL, LocalPurpose.VIEW -> d.processing == Processing.READY
        }
    }
}

data class Measure(val amount: String, val unit: String) {
    val number = amount.toBigDecimal()
    val money get() = unit.matches(Regex("[A-Z]{3}"))
    init {
        require(amount.matches(Regex("""-?\d{1,12}(\.\d{1,6})?""")))
        if (money) {
            val digits = Currency.getInstance(unit).defaultFractionDigits
            require(digits >= 0 && number.scale() <= digits && number.signum() >= 0)
        } else {
            require(unit in supported)
            require(number.signum() >= 0 || unit == "°C" || unit == "°F")
            if (unit in setOf("steps", "bpm", "ms")) require(number.scale() == 0)
            if (unit == "%") require(number <= 100.toBigDecimal())
        }
    }
    companion object {
        val supported = listOf("h", "min", "steps", "kg", "bpm", "mmHg", "°C", "°F", "km", "m", "mg/dL", "mmol/L", "%", "ms")
    }
}

/** The only automated effect is a private suggestion. An external action requires a separate host review. */
data class Commitment(
    val dueAt: Long? = null,
    val condition: String = "",
    val owner: String = SELF,
    val nextCheck: Long? = null,
    val progress: Progress = Progress.OPEN,
    val repeat: Recurrence = Recurrence.ONCE,
    val recurrenceStart: Long? = null,
) {
    init {
        require(dueAt != null || condition.isNotBlank())
        require(owner.isNotBlank() && owner.length <= 160 && condition.length <= 320)
        require(dueAt == null || dueAt > 0)
        require(nextCheck == null || nextCheck > 0)
        require(recurrenceStart == null || repeat != Recurrence.ONCE && dueAt != null && recurrenceStart in 1..dueAt)
    }
}

data class GoalStep(val label: String, val done: Boolean = false) {
    init { require(label.isNotBlank() && label.length <= 320) }
}

data class MemoryDetails(
    val area: MemoryArea,
    val type: RecordType = RecordType.FACT,
    val space: String = SELF,
    val subject: String = "",
    val observedAt: Long? = null,
    val validUntil: Long? = null,
    val origin: Origin = Origin.STATEMENT,
    val inferred: Boolean = false,
    val disclosure: Disclosure = Disclosure.LOCAL_ONLY,
    val value: Measure? = null,
    val commitment: Commitment? = null,
    val steps: List<GoalStep> = emptyList(),
    val sourceId: String? = null,
    val sourceKind: String? = null,
    val processing: Processing = Processing.READY,
    val editedAt: Long? = null,
    val confirmed: Boolean = false,
    val entityId: String? = null,
    val sourcePage: Int? = null,
    val privateHistory: Boolean = false,
) {
    internal val restrictedOrigin get() = privateHistory || space != SELF || origin != Origin.STATEMENT ||
        area !in setOf(MemoryArea.ME, MemoryArea.INBOX)
    fun validAt(time: Long) = validUntil == null || time < validUntil

    internal fun validate() {
        require(space == SELF || UUID.fromString(space).toString() == space)
        require(subject.length <= 160 && steps.size <= 32)
        require(type in area.types)
        require(steps.isEmpty() || type == RecordType.GOAL)
        require(value == null || when {
            type in monetary -> value.money
            type == RecordType.OBSERVATION -> !value.money
            type == RecordType.ASSESSMENT -> value.unit == "%"
            else -> false
        })
        require(type !in monetary || value != null)
        require(type != RecordType.OBSERVATION || value != null && subject.isNotBlank())
        require(type !in requiredDue || commitment != null)
        require(commitment == null || type in schedulable)
        require(sourcePage == null || sourcePage in 1..32)
        require(sourceId == null || sourceId.length in 1..2048)
        require(sourceKind == null || sourceKind.length in 1..64)
        require(entityId == null || UUID.fromString(entityId).toString() == entityId)
        require(observedAt == null || observedAt > 0)
        require(validUntil == null || validUntil > 0 && (observedAt == null || validUntil > observedAt))
        require(!inferred || !confirmed)
    }

    companion object {
        val monetary = setOf(RecordType.EXPENSE, RecordType.BUDGET, RecordType.BILL, RecordType.SUBSCRIPTION)
        val requiredDue = setOf(RecordType.COMMITMENT, RecordType.APPOINTMENT, RecordType.BILL, RecordType.SUBSCRIPTION)
        val schedulable = requiredDue + setOf(RecordType.EVENT, RecordType.GOAL, RecordType.DEPENDENCY, RecordType.SKILL, RecordType.PROJECT)
        fun explicit(kind: MemoryKind, file: MemoryAttachment? = null): MemoryDetails = when {
            file != null || kind == MemoryKind.DOCUMENT -> MemoryDetails(MemoryArea.INBOX, RecordType.DOCUMENT, origin = Origin.DOCUMENT)
            kind == MemoryKind.HEALTH -> MemoryDetails(MemoryArea.HEALTH)
            else -> MemoryDetails(MemoryArea.ME, if (kind == MemoryKind.PREFERENCE) RecordType.PREFERENCE else RecordType.FACT,
                disclosure = Disclosure.REVIEW_EACH_TIME)
        }
    }
}

internal val MemoryArea.entityType: RecordType? get() = when (this) {
    MemoryArea.PEOPLE -> RecordType.RELATIONSHIP
    MemoryArea.WORK -> RecordType.PROJECT
    MemoryArea.LEARNING -> RecordType.SKILL
    else -> null
}

internal val MemoryArea.types: List<RecordType> get() = when (this) {
    MemoryArea.ME -> listOf(RecordType.FACT, RecordType.PRIORITY, RecordType.PREFERENCE, RecordType.GOAL, RecordType.EVENT)
    MemoryArea.HEALTH -> listOf(RecordType.FACT, RecordType.OBSERVATION, RecordType.APPOINTMENT, RecordType.EVENT, RecordType.GOAL)
    MemoryArea.PEOPLE -> listOf(RecordType.RELATIONSHIP, RecordType.EVENT, RecordType.FACT, RecordType.GOAL)
    MemoryArea.LEARNING -> listOf(RecordType.SKILL, RecordType.ASSESSMENT, RecordType.GOAL, RecordType.FACT)
    MemoryArea.WORK -> listOf(RecordType.PROJECT, RecordType.DECISION, RecordType.DEPENDENCY, RecordType.FACT, RecordType.GOAL)
    MemoryArea.FINANCES -> listOf(RecordType.FACT, RecordType.EXPENSE, RecordType.SUBSCRIPTION, RecordType.BILL, RecordType.BUDGET, RecordType.GOAL)
    MemoryArea.LIFE -> listOf(RecordType.EVENT, RecordType.GOAL, RecordType.FACT)
    MemoryArea.INBOX -> listOf(RecordType.FACT)
} + if (this == MemoryArea.INBOX) listOf(RecordType.DOCUMENT) else listOf(RecordType.COMMITMENT, RecordType.DOCUMENT)

internal val MemoryFact.reviewable: Boolean get() = details.run {
    !restrictedOrigin && area == MemoryArea.ME && type in setOf(RecordType.PREFERENCE, RecordType.FACT) &&
        disclosure in setOf(Disclosure.REVIEW_EACH_TIME, Disclosure.TOOLS_ONLY) && !inferred &&
        sourceId == null && attachment == null && processing == Processing.READY && validAt(System.currentTimeMillis())
}

internal val MemoryFact.manualChatReview get() = reviewable && details.disclosure == Disclosure.REVIEW_EACH_TIME

internal val MemoryDetails.kind: MemoryKind get() = when {
    type == RecordType.DOCUMENT -> MemoryKind.DOCUMENT
    area == MemoryArea.HEALTH -> MemoryKind.HEALTH
    type == RecordType.PREFERENCE -> MemoryKind.PREFERENCE
    else -> MemoryKind.PERSONAL
}

/** Suggestions affect grouping only. Never infer a diagnosis, payment value, mastery, relationship or due time. */
internal fun classifyMemory(text: String): MemoryArea {
    val tokens = Regex("""[\p{L}\p{N}]+""").findAll(text.lowercase(Locale.ROOT)).map { it.value }.toList()
    val matches = areaClues.filterValues { clues -> tokens.any { token -> clues.any { token.startsWith(it) } } }.keys
    return matches.singleOrNull() ?: MemoryArea.INBOX
}

private val areaClues = mapOf(
    MemoryArea.HEALTH to listOf("doctor", "clinic", "sleep", "medical", "health", "врач", "сон", "сна", "здоров", "клиник"),
    MemoryArea.PEOPLE to listOf("birthday", "friend", "family", "семь", "семьё", "друг", "подруг", "родител"),
    MemoryArea.LEARNING to listOf("learn", "lesson", "study", "course", "урок", "изуч", "учеб", "учёб", "курс"),
    MemoryArea.WORK to listOf("project", "work", "deadline", "client", "проект", "работ", "дедлайн", "клиент"),
    MemoryArea.FINANCES to listOf("invoice", "budget", "subscription", "payment", "bank", "оплат", "счёт", "подписк", "банк", "бюджет"),
    MemoryArea.LIFE to listOf("travel", "trip", "flight", "passport", "household", "поездк", "путешеств", "рейс", "паспорт"),
    MemoryArea.ME to listOf("prefer", "priority", "goal", "предпочита", "приоритет", "цель"),
)

internal fun MemoryDetails.json() = JSONObject().put("area", area.name).put("type", type.name)
    .put("space", space).put("subject", subject).put("observed", observedAt).put("until", validUntil)
    .put("origin", origin.name).put("inferred", inferred).put("disclosure", disclosure.name)
    .put("value", value?.let { JSONObject().put("amount", it.amount).put("unit", it.unit) })
    .put("commitment", commitment?.let { c -> JSONObject().put("due", c.dueAt).put("condition", c.condition)
        .put("owner", c.owner).put("check", c.nextCheck).put("progress", c.progress.name).put("repeat", c.repeat.name).put("anchor", c.recurrenceStart) })
    .put("steps", JSONArray(steps.map { JSONObject().put("label", it.label).put("done", it.done) }))
    .put("source", sourceId).put("sourceKind", sourceKind).put("processing", processing.name)
    .put("edited", editedAt).put("confirmed", confirmed).put("entity", entityId).put("page", sourcePage).put("privateHistory", privateHistory)

internal fun JSONObject.optionalLong(key: String) = if (isNull(key)) null else getLong(key)
internal fun JSONObject.details(): MemoryDetails = MemoryDetails(
    MemoryArea.valueOf(getString("area")), RecordType.valueOf(getString("type")), getString("space"), getString("subject"),
    optionalLong("observed"), optionalLong("until"), Origin.valueOf(getString("origin")), getBoolean("inferred"),
    Disclosure.valueOf(getString("disclosure")), optJSONObject("value")?.let { Measure(it.getString("amount"), it.getString("unit")) },
    optJSONObject("commitment")?.let { c -> Commitment(c.optionalLong("due"), c.getString("condition"), c.getString("owner"),
        c.optionalLong("check"), Progress.valueOf(c.getString("progress")), Recurrence.valueOf(c.getString("repeat")), c.optionalLong("anchor")) },
    getJSONArray("steps").let { a -> List(a.length()) { a.getJSONObject(it).run { GoalStep(getString("label"), getBoolean("done")) } } },
    opt("source") as? String, opt("sourceKind") as? String, Processing.valueOf(getString("processing")),
    optionalLong("edited"), getBoolean("confirmed"), opt("entity") as? String, optionalLong("page")?.let(Math::toIntExact), optBoolean("privateHistory", false),
).also { it.validate() }
