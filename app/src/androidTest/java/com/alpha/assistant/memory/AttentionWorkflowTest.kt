package com.alpha.assistant.memory

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The pure rules of the notices: what may go out now, and when the next one may go out. The host posts, counts, and keeps the sent tokens. */
class AttentionWorkflowTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val today = LocalDate.of(2031, 4, 29)
    private val tomorrow = today.plusDays(1)
    private val none = emptySet<String>()
    private fun at(hour: Int, minute: Int, day: LocalDate = today) = day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()
    private val noon = at(12, 0)
    private fun item(token: String, kind: NoticeKind, at: Long = at(9, 0), exact: Boolean = false) = Due(token, kind, at, exact)

    private val offer1 = item("offer1", NoticeKind.OFFER)
    private val offer4 = item("offer4", NoticeKind.OFFER)
    private val result = item("result", NoticeKind.RESULT)
    private val near = item("near", NoticeKind.NEAR_RESULT)
    private val reminder = item("reminder", NoticeKind.REMINDER)
    private val exact = item("exact", NoticeKind.REMINDER, at(23, 0), exact = true)
    private val urgent = item("urgent", NoticeKind.URGENT, at(22, 59))

    @Test fun promisedWorkPassesTheDailyLimit() {
        val sent = setOf("offer1", "offer2", "offer3")
        // Three counted notices, then a promised reminder and a result for tomorrow still pass.
        assertEquals(listOf(reminder, near), Attention.due(listOf(offer4, reminder, near), sent, countedToday = 3, noon, zone))
        assertEquals(emptyList<Due>(), Attention.due(listOf(offer4, result), sent, 3, noon, zone))
        assertEquals(offer4.copy(at = at(8, 0, tomorrow)), Attention.next(listOf(offer4), sent, 3, noon, zone))
        // The limit of today does not move an offer of a later day.
        assertEquals(at(15, 0, tomorrow), Attention.next(listOf(offer4.copy(at = at(15, 0, tomorrow))), sent, 3, noon, zone)!!.at)
    }

    @Test fun quietHoursLetOnlyAnExactReminderAndAnUrgentSignPass() {
        assertEquals(listOf(urgent, exact), Attention.due(listOf(offer1, near, exact, urgent), none, 0, at(23, 0), zone))
        assertEquals(at(8, 0, tomorrow), Attention.next(listOf(near), none, 0, at(23, 0), zone)!!.at)
        // A reminder with no named time waits. An exact flag of another kind changes nothing.
        assertEquals(emptyList<Due>(), Attention.due(listOf(reminder, near.copy(exact = true), result), none, 0, at(23, 0), zone))
        assertEquals(exact, Attention.next(listOf(near.copy(at = at(21, 30)), exact), none, 0, noon, zone))
        // The edges: 20:59 and 08:00 are open, 21:00 and 07:59 are quiet.
        for ((time, open) in listOf(at(20, 59) to true, at(21, 0) to false, at(7, 59, tomorrow) to false, at(8, 0, tomorrow) to true))
            assertEquals(if (open) listOf(near) else emptyList(), Attention.due(listOf(near), none, 0, time, zone))
        // After midnight, the open time is on the same day.
        assertEquals(at(8, 0, tomorrow), Attention.next(listOf(near), none, 0, at(2, 0, tomorrow), zone)!!.at)
    }

    @Test fun severalDueItemsGoOutTogetherInTheirOrder() {
        val late = item("late", NoticeKind.REMINDER, at(11, 0))
        assertEquals(listOf(reminder, late, near, result, offer1), Attention.due(listOf(offer1, result, near, late, reminder), none, 0, noon, zone))
        // Two places are left: the entrusted result goes before the offers, and the older offer before the newer one.
        val older = item("older", NoticeKind.OFFER, at(8, 30))
        assertEquals(listOf(result, older), Attention.due(listOf(offer1, older, result), none, 1, noon, zone))
    }

    @Test fun eachItemGivesOneNotice() {
        assertEquals(listOf(near), Attention.due(listOf(result, near), setOf("result"), 1, noon, zone))
        assertNull(Attention.next(listOf(result), setOf("result"), 1, noon, zone))
        assertNull(Attention.next(emptyList(), none, 0, noon, zone))
    }

    @Test fun theNextNoticeIsTheEarliestThatMayGoOut() {
        val future = near.copy(at = at(16, 0))
        assertEquals(emptyList<Due>(), Attention.due(listOf(future), none, 0, noon, zone))
        assertEquals(future, Attention.next(listOf(future, exact), none, 0, noon, zone))
        // The older offer waits for tomorrow, so the later reminder comes first.
        assertEquals(exact, Attention.next(listOf(offer1, exact), none, 3, noon, zone))
        assertEquals(near.copy(at = noon), Attention.next(listOf(near), none, 0, noon, zone))
        // The clock goes forward in this night. The open time stays 08:00 of the local clock.
        val spring = LocalDateTime.of(2031, 3, 29, 23, 0).atZone(zone).toInstant().toEpochMilli()
        assertEquals(at(8, 0, LocalDate.of(2031, 3, 30)), Attention.next(listOf(near.copy(at = spring)), none, 0, spring, zone)!!.at)
    }
}
