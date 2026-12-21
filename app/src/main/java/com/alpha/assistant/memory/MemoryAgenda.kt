package com.alpha.assistant.memory

import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

internal enum class AgendaResponse { SNOOZE, DISMISS, COMPLETE, REOPEN }

internal object MemoryAgenda {
    const val DAY = 86_400_000L
    const val HOUR = 3_600_000L
    const val MAX_PER_DAY = 3

    private fun active(fact: MemoryFact, now: Long): Boolean {
        val d = fact.details
        return d.validAt(now) && !d.inferred && d.processing == Processing.READY && d.commitment?.progress == Progress.OPEN
    }

    fun upcoming(facts: List<MemoryFact>, now: Long): List<MemoryFact> = facts.asSequence()
        .filter { active(it, now) && (it.details.commitment?.dueAt ?: Long.MAX_VALUE) <= now + 7 * DAY }
        .sortedBy { it.details.commitment?.dueAt }.distinctBy { it.id }.toList()

    private fun eligible(fact: MemoryFact, now: Long): Long? {
        if (!active(fact, now)) return null
        val commitment = fact.details.commitment ?: return null
        if (commitment.owner != SELF) return null
        val due = commitment.dueAt ?: return commitment.nextCheck
        if (due < now - 7 * DAY) return null
        val advance = when (fact.details.type) {
            RecordType.BILL, RecordType.SUBSCRIPTION, RecordType.APPOINTMENT -> DAY
            else -> HOUR
        }
        return maxOf(due - advance, commitment.nextCheck ?: 0L)
    }

    fun afterQuietHours(at: Long, zone: ZoneId): Long {
        val local = Instant.ofEpochMilli(at).atZone(zone)
        return when {
            local.hour < 8 -> local.toLocalDate()
            local.hour >= 21 -> local.toLocalDate().plusDays(1)
            else -> return at
        }.atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
    }

    fun due(facts: List<MemoryFact>, now: Long, zone: ZoneId): List<MemoryFact> {
        if (afterQuietHours(now, zone) != now) return emptyList()
        return facts.mapNotNull { fact -> eligible(fact, now)?.takeIf { it <= now }?.let { it to fact } }
            .sortedBy { it.first }.map { it.second }.distinctBy { it.id }.take(MAX_PER_DAY)
    }

    fun next(facts: List<MemoryFact>, now: Long, zone: ZoneId) = facts.mapNotNull { eligible(it, now) }
        .minOrNull()?.let { afterQuietHours(maxOf(now, it), zone) }
}

internal fun MemoryStore.respond(
    fact: MemoryFact, action: AgendaResponse, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault(),
): MemoryFact {
    val c = requireNotNull(fact.details.commitment)
    require(!fact.details.inferred)
    val next = when (action) {
        AgendaResponse.REOPEN -> c.copy(progress = Progress.OPEN, nextCheck = null)
        AgendaResponse.DISMISS -> c.copy(progress = Progress.DISMISSED, nextCheck = null)
        AgendaResponse.SNOOZE -> c.copy(progress = Progress.OPEN, nextCheck = now + MemoryAgenda.HOUR)
        AgendaResponse.COMPLETE -> if (c.repeat == Recurrence.ONCE || c.dueAt == null) {
            c.copy(progress = Progress.COMPLETE, nextCheck = null)
        } else {
            // Compute from the original schedule. A short February cannot move the next March renewal.
            val start = c.recurrenceStart ?: c.dueAt
            val anchor = Instant.ofEpochMilli(start).atZone(zone)
            val date = Instant.ofEpochMilli(maxOf(now, c.dueAt)).atZone(zone)
            val periods = if (c.repeat == Recurrence.MONTHLY) {
                java.time.temporal.ChronoUnit.MONTHS.between(java.time.YearMonth.from(anchor), java.time.YearMonth.from(date))
            } else (date.year - anchor.year).toLong()
            fun after(n: Long): ZonedDateTime = if (c.repeat == Recurrence.MONTHLY) anchor.plusMonths(n) else anchor.plusYears(n)
            val candidate = after(periods)
            val advance = if (candidate.isAfter(date)) candidate else after(periods + 1)
            c.copy(dueAt = advance.toInstant().toEpochMilli(), nextCheck = null, progress = Progress.OPEN, recurrenceStart = start)
        }
    }
    return edit(fact.id, fact.revision, fact.text, details = fact.details.copy(commitment = next))
}
