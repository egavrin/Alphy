package com.alpha.assistant.memory

import android.content.SharedPreferences

/** A prompt inside Coming up. No calendar entry, notification, model call or new memory is created. */
internal data class MemoryFollowUp(val source: MemoryFact, val evidence: MemoryFact)

private fun optedIn(space: String) = "follow-ups:$space"
internal fun MemoryStore.followUpsEnabled(space: String) = preferences.getBoolean(optedIn(space), false)

internal fun MemoryStore.enableFollowUps(space: String, enabled: Boolean) = read {
    space(space)
    check(preferences.edit().putBoolean(optedIn(space), enabled).commit())
}

private fun VaultSession.receipt(source: MemoryFact) =
    "skip-" + keys.bucket("follow-up:${source.details.space}:${source.id}")

private val MemoryFact.activityTime get() = details.editedAt ?: eventTime

private fun VaultSession.suggestions(
    access: MemoryAccess, preferences: SharedPreferences, now: Long,
): List<MemoryFollowUp> {
    if (!preferences.getBoolean(optedIn(access.space), false)) return emptyList()
    val eligible = records(access.copy(purpose = LocalPurpose.FOLLOW_UP))
        .filter { it.details.validAt(now) && it.activityTime <= now }
    val groups = eligible.filter { it.details.entityId != null }.groupBy { it.details.area to it.details.entityId }
    return eligible.mapNotNull { source ->
        val d = source.details
        if (d.commitment != null) return@mapNotNull null
        val days = when {
            d.type == RecordType.GOAL && d.area == MemoryArea.ME && d.steps.any { !it.done } -> 7
            d.type == RecordType.SKILL && d.area == MemoryArea.LEARNING -> 7
            d.type == RecordType.PROJECT && d.area == MemoryArea.WORK -> 14
            else -> return@mapNotNull null
        }
        val linked = groups[d.area to d.entityId].orEmpty()
        if (linked.any { it.details.commitment?.progress == Progress.OPEN }) return@mapNotNull null
        val last = linked.maxByOrNull { it.activityTime } ?: source
        if (last.activityTime > now - days * MemoryAgenda.DAY || preferences.getLong(receipt(source), 0L) > now)
            return@mapNotNull null
        MemoryFollowUp(source, last)
    }.sortedBy { it.evidence.activityTime }.distinctBy { it.source.details.area }.take(3)
}

internal fun MemoryStore.followUps(access: MemoryAccess, now: Long = System.currentTimeMillis()) =
    read { suggestions(access, preferences, now) }

/** Bind feedback to the exact source and latest linked activity. A stale card cannot dismiss a new prompt. */
internal fun MemoryStore.hideFollowUp(
    access: MemoryAccess, prompt: MemoryFollowUp, once: Boolean, now: Long = System.currentTimeMillis(),
) = transaction {
    require(prompt in suggestions(access, preferences, now))
    val until = if (once) now + 7 * MemoryAgenda.DAY else Long.MAX_VALUE
    check(preferences.edit().putLong(receipt(prompt.source), until).commit())
}
