package com.alpha.assistant.memory

import java.util.UUID

/** Keep partially typed numbers and dates out of the committed record until validation succeeds. */
internal data class MemoryDraft(
    val original: MemoryFact? = null,
    val text: String = original?.text.orEmpty(),
    val file: MemoryAttachment? = original?.attachment,
    val sourceBytes: ByteArray? = null,
    val seed: MemoryDetails = original?.details ?: MemoryDetails(MemoryArea.INBOX),
    val area: MemoryArea = seed.area,
    val type: RecordType = seed.type,
    val subject: String = seed.subject,
    val entityId: String? = seed.entityId,
    val amount: String = seed.value?.amount.orEmpty(),
    val unit: String = seed.value?.unit ?: if (type in MemoryDetails.monetary) "USD" else "h",
    val observed: Long? = seed.observedAt,
    val validUntil: Long? = seed.validUntil,
    val owner: String = seed.commitment?.owner?.takeUnless { it == SELF }.orEmpty(),
    val due: Long? = seed.commitment?.dueAt,
    val repeat: Recurrence = seed.commitment?.repeat ?: Recurrence.ONCE,
    val condition: String = seed.commitment?.condition.orEmpty(),
    val steps: String = seed.steps.joinToString("\n") { it.label },
    val review: Boolean = seed.disclosure != Disclosure.LOCAL_ONLY,
    val cloudChoice: CloudChoice? = null,
    val acceptExtract: Boolean = false,
) {
    val hasChanges get() = cloudChoice != null || text != original?.text.orEmpty() || file != original?.attachment ||
        area != seed.area || type != seed.type || entityId != seed.entityId || subject != seed.subject || amount != seed.value?.amount.orEmpty() ||
        seed.value != null && unit != seed.value.unit || observed != seed.observedAt || due != seed.commitment?.dueAt ||
        validUntil != seed.validUntil || owner != seed.commitment?.owner?.takeUnless { it == SELF }.orEmpty() ||
        condition != seed.commitment?.condition.orEmpty() || repeat != (seed.commitment?.repeat ?: Recurrence.ONCE) ||
        steps != seed.steps.joinToString("\n") { it.label } || review != (seed.disclosure != Disclosure.LOCAL_ONLY) || acceptExtract

    val reviewable get() = area == MemoryArea.ME && type in setOf(RecordType.FACT, RecordType.PREFERENCE) &&
        file == null && !seed.restrictedOrigin

    fun asType(area: MemoryArea, type: RecordType): MemoryDraft {
        val usesValue = type == RecordType.OBSERVATION || type in MemoryDetails.monetary || type == RecordType.ASSESSMENT
        return copy(area = area, type = type, review = false, cloudChoice = cloudChoice.takeIf { this.area == area },
            entityId = entityId.takeIf { this.area == area && (this.type == type ||
                this.type != area.entityType && type != area.entityType) }, amount = if (usesValue && this.type == type) amount else "",
            unit = when {
                type == RecordType.ASSESSMENT -> "%"
                type in MemoryDetails.monetary -> unit.takeIf { this.type in MemoryDetails.monetary } ?: "USD"
                else -> unit.takeIf { it in Measure.supported } ?: "h"
            }, due = due.takeIf { type in MemoryDetails.schedulable }, condition = condition.takeIf { type in MemoryDetails.schedulable }.orEmpty(),
            repeat = repeat.takeIf { type in MemoryDetails.schedulable } ?: Recurrence.ONCE)
    }

    fun details(classify: Boolean, now: Long = System.currentTimeMillis()): MemoryDetails {
        val suggest = classify && area == MemoryArea.INBOX && original == null && file == null
        val grouping = if (suggest) suggestGrouping(seed, MemoryDocument("", "text/plain", text, text)) else null
        val target = grouping?.area ?: area
        val recordType = grouping?.type?.takeUnless { it == RecordType.DOCUMENT } ?: type
        val measured = when {
            recordType in MemoryDetails.monetary || recordType == RecordType.OBSERVATION ||
                recordType == RecordType.ASSESSMENT -> Measure(amount.trim().replace(',', '.'), if (recordType == RecordType.ASSESSMENT) "%" else unit)
            else -> null
        }
        val schedule = if (recordType in MemoryDetails.schedulable && (due != null || condition.isNotBlank())) {
            if (seed.commitment != null && due == seed.commitment.dueAt && condition == seed.commitment.condition &&
                repeat == seed.commitment.repeat && owner.ifBlank { SELF } == seed.commitment.owner) seed.commitment
            else Commitment(due, condition.trim(), owner.trim().ifBlank { SELF }, repeat = repeat)
        } else null
        val goal = if (recordType == RecordType.GOAL && steps.isBlank() && grouping != null) grouping.steps
        else if (recordType == RecordType.GOAL) {
            // A moved step retains completion. A changed label or a new duplicate starts unchecked.
            val remaining = seed.steps.toMutableList()
            steps.lines().map(String::trim).filter(String::isNotEmpty).map { label ->
                val previous = remaining.indexOfFirst { it.label == label }
                if (previous < 0) GoalStep(label) else remaining.removeAt(previous)
            }
        } else emptyList()
        return seed.copy(area = target, type = recordType, subject = subject.trim(), validUntil = validUntil,
            observedAt = observed ?: now.takeIf { measured != null || recordType == RecordType.EVENT },
            disclosure = when {
                !review || !reviewable -> Disclosure.LOCAL_ONLY
                seed.disclosure == Disclosure.REVIEW_EACH_TIME -> Disclosure.REVIEW_EACH_TIME
                else -> Disclosure.TOOLS_ONLY
            },
            inferred = (seed.inferred && !acceptExtract) || (suggest && target != MemoryArea.INBOX),
            confirmed = seed.confirmed || acceptExtract || original == null && (grouping == null || target == MemoryArea.INBOX), value = measured, commitment = schedule, steps = goal,
            entityId = entityId ?: if (recordType == target.entityType) UUID.randomUUID().toString() else null,
        ).also { it.validate() }
    }
}
