package com.alpha.assistant.memory

import java.time.Instant
import java.time.ZoneId

/** The kinds of a notice, with the most important first. */
internal enum class NoticeKind { URGENT, REMINDER, NEAR_RESULT, RESULT, OFFER }

/** One thing to tell the person from [at] on. [exact]: the person named this time. [token] is opaque, and each token gives one notice. */
internal data class Due(val token: String, val kind: NoticeKind, val at: Long, val exact: Boolean)

/**
 * The rules of the notices with no Android part (docs/superpowers/specs/2026-12-22-proactive-initiative-design.md, section 4.6). The caller
 * joins the items of [due] in one notice, keeps the sent tokens, and counts the sent [NoticeKind.RESULT] and [NoticeKind.OFFER] items of the day.
 */
internal object Attention {
    /** Promised work and an urgent sign use no place of the daily limit. */
    private val Due.counted get() = kind == NoticeKind.RESULT || kind == NoticeKind.OFFER

    /** The first time from [now] on at which the rules let [item] pass. */
    private fun opens(item: Due, countedToday: Int, now: Long, zone: ZoneId): Long {
        val at = maxOf(item.at, now)
        if (item.kind == NoticeKind.URGENT || item.kind == NoticeKind.REMINDER && item.exact) return at
        val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val full = item.counted && countedToday >= MemoryAgenda.MAX_PER_DAY
        return MemoryAgenda.afterQuietHours(if (full) maxOf(at, tomorrow) else at, zone)
    }

    /** The items that may go out now, in the order of their kinds. The counted ones fill only the places that the day has left. */
    fun due(all: List<Due>, sent: Set<String>, countedToday: Int, now: Long, zone: ZoneId): List<Due> {
        var places = MemoryAgenda.MAX_PER_DAY - countedToday
        return all.filter { it.token !in sent && opens(it, countedToday, now, zone) <= now }
            .sortedWith(compareBy(Due::kind, Due::at)).filter { !it.counted || places-- > 0 }
    }

    /** The unsent item that may go out first, with that time in [Due.at]. Call it after [due] with the new tokens and the new count. */
    fun next(all: List<Due>, sent: Set<String>, countedToday: Int, now: Long, zone: ZoneId): Due? =
        all.filter { it.token !in sent }.map { it.copy(at = opens(it, countedToday, now, zone)) }.minWithOrNull(compareBy(Due::at, Due::kind))
}
