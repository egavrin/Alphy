package com.alpha.assistant.memory

import androidx.core.content.edit
import java.time.Instant
import java.time.LocalTime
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

    /** The time from which the app may remind the owner of this record. */
    fun eligible(fact: MemoryFact, now: Long): Long? {
        if (!active(fact, now)) return null
        val commitment = fact.details.commitment ?: return null
        if (commitment.owner != SELF) return null
        val due = commitment.dueAt ?: return commitment.nextCheck
        if (due < now - 7 * DAY) return null
        // The owner said this time in the talk, so the reminder comes at this time.
        if (fact.source == MemorySource.TALK) return maxOf(due, commitment.nextCheck ?: 0L)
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

/** One thing to tell the owner. [goal] or [record] is what it opens. */
internal data class Notice(val due: Due, val goal: String? = null, val record: String? = null)

private const val GUESS = "guess"
private const val AFTER_DATE = "after"
private const val OFFERS = "offers"
private const val REST = 30 * MemoryAgenda.DAY
/** A reminder that is later than this waits for the morning: the phone was off at its time. */
private const val LATE = MemoryAgenda.HOUR

/** The sent offers of one kind that have no answer: the ID and the time of each. */
private fun MemoryStore.silentOffers(kind: String): Map<String, Long> = preferences.getStringSet(OFFERS, emptySet()).orEmpty()
    .map { it.split('|') }.filter { it[0] == kind }.associate { it[1] to it[2].toLong() }

/** Two offers without an answer stop this kind of offer for 30 days. */
private fun restUntil(times: Collection<Long>): Long {
    val (last, before) = times.sortedDescending().takeIf { it.size > 1 } ?: return 0
    return if (last - before < REST) last + REST else 0
}

private fun MemoryStore.changeOffers(change: (Set<String>) -> Set<String>) =
    preferences.edit(commit = true) { putStringSet(OFFERS, change(preferences.getStringSet(OFFERS, emptySet()).orEmpty())) }

internal fun MemoryStore.offersSent(due: List<Due>, now: Long) {
    val offers = due.filter { it.kind == NoticeKind.OFFER }.map { "$AFTER_DATE|${it.token}|$now" }
    if (offers.isNotEmpty()) changeOffers { it + offers }
}

/** What the owner did not see yet, for the rules in [Attention]. A token has no text and no ID of a record. */
internal fun MemoryStore.notices(now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Notice> = transaction {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val goals = agentGoals(now)
    val ids = goals.mapTo(mutableSetOf()) { it.fact.id }
    val reminders = records(MemoryAccess(purpose = LocalPurpose.REMINDER)).filter { it.id !in ids }.mapNotNull { fact ->
        val at = MemoryAgenda.eligible(fact, now) ?: return@mapNotNull null
        val agreement = requireNotNull(fact.details.commitment)
        // The occurrence survives a title correction. A new due time or snooze is a new occurrence.
        val token = keys.bucket("reminder:${fact.id}:${agreement.dueAt}:${agreement.nextCheck}")
        Notice(Due(token, NoticeKind.REMINDER, at, fact.source == MemorySource.TALK && now < at + LATE), record = fact.id)
    }
    val open = goals.filter { it.state != GoalState.FINISHED && !it.pausedByUser }
    fun AgentGoal.notice(kind: NoticeKind, occurrence: Any, at: Long, exact: Boolean = false) =
        Notice(Due(keys.goalToken(fact.id, "$occurrence"), kind, at, exact), goal = fact.id)
    val work = open.flatMap { goal ->
        val result = goal.result?.takeIf { !goal.opened && !goal.afterDate && goal.state != GoalState.PAUSED }
        val kind = when {
            result == null -> null
            result.urgent -> NoticeKind.URGENT
            goal.day != null && goal.day in today..today.plusDays(2) -> NoticeKind.NEAR_RESULT
            goal.less -> null
            else -> NoticeKind.RESULT
        }
        val named = goal.time?.let { goal.day?.atTime(it) }?.takeIf { it.toLocalDate() >= today }
        listOfNotNull(kind?.let { goal.notice(it, checkNotNull(result).id, result.madeAt) }, named?.let {
            val at = it.atZone(zone).toInstant().toEpochMilli()
            goal.notice(NoticeKind.REMINDER, it, at, exact = now < at + LATE)
        })
    }
    val offers = open.filter { it.afterDate && it.state != GoalState.PAUSED && !it.less }.map {
        it.notice(NoticeKind.OFFER, checkNotNull(it.day), it.day.plusDays(1).atTime(LocalTime.MIN).atZone(zone).toInstant().toEpochMilli())
    }
    val silent = silentOffers(AFTER_DATE).filterKeys { token -> offers.any { it.due.token == token } }
    val rest = restUntil(silent.values)
    reminders + work + offers.map { if (it.due.token in silent) it else it.copy(due = it.due.copy(at = maxOf(it.due.at, rest))) }
}

internal fun VaultKeys.goalToken(goal: String, occurrence: String) = "${bucket("notice:$goal")}.${bucket("notice:$goal:$occurrence")}"

/** What the token of a notice opens now. The result of a goal can be older than its present one, so the goal alone is sufficient. */
internal fun MemoryStore.noticeTarget(token: String, now: Long): Notice? = transaction {
    notices(now).find { it.due.token == token } ?: agentGoals(now).find { token.substringBefore('.') == keys.bucket("notice:${it.fact.id}") }
        ?.let { Notice(Due(token, NoticeKind.RESULT, now, false), goal = it.fact.id) }
}

/** At most one guess in a day, and each guess one time. The talk asks it, and no notice does. */
internal fun MemoryStore.guessForTalk(now: Long, pending: List<SuggestionEntry> = suggestionBook().pending): SuggestionEntry? = transaction {
    if (actionSession == null) return@transaction null
    val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().toEpochDay()
    val silent = silentOffers(GUESS)
    if (preferences.getLong("guessDay", -1) == today || now < restUntil(silent.values)) return@transaction null
    shown(pending).firstOrNull { it.kind == CardKind.GUESS && it.id !in silent }?.also { guess ->
        preferences.edit(commit = true) { putLong("guessDay", today) }
        changeOffers { it + "$GUESS|${guess.id}|$now" }
    }
}

internal fun MemoryStore.guessAnswered(id: String) = changeOffers { offers -> offers.filterNot { it.startsWith("$GUESS|$id|") }.toSet() }

private const val TOLD = "toldResult"

/** A result that the owner did not open, if the voice did not tell about it yet. */
internal fun MemoryStore.untoldResult(now: Long): String? =
    agentGoals(now).firstOrNull { it.state == GoalState.READY && it.result?.id != preferences.getString(TOLD, null) }?.result?.id

internal fun MemoryStore.resultTold(result: String) = preferences.edit(commit = true) { putString(TOLD, result) }
