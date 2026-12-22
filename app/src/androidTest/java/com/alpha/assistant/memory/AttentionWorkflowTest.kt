package com.alpha.assistant.memory

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The rules of the notices: what may go out now, when the next one may go out, and what a real store tells the host to post. */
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

    private val device = InstrumentationRegistry.getInstrumentation()
    private val context = device.targetContext
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-notice-generation")

    /** A store with agreements that are two days old at [noon]. Each goal of a test has its own area, so a new one starts no run of another. */
    private fun withStore(run: MemoryStore.() -> Unit) {
        val name = "notice-${UUID.randomUUID()}-memory.db"
        device.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        try {
            MemoryStore(context, name).use { store ->
                store.connectedAccount = { account }
                for (area in listOf(MemoryArea.HEALTH, MemoryArea.LEARNING, MemoryArea.WORK)) store.agree(area, account, false, noon - 2 * MemoryAgenda.DAY)
                store.preferences.edit().putBoolean("reminders", true).commit()
                store.run()
            }
        } finally {
            manager.cancelAll()
            context.deleteDatabase(name)
            context.deleteSharedPreferences("private-settings-$name")
        }
    }

    private fun MemoryStore.goal(text: String, day: LocalDate? = null, time: LocalTime? = null, area: MemoryArea = MemoryArea.HEALTH) =
        startGoal(writeTalk(text, area, noon - 30 * 60_000), setOf(area), day, time, noon - 30 * 60_000)

    private fun MemoryStore.ready(goal: AgentGoal, at: Long = noon, urgent: Boolean = false): AgentResult {
        val run = checkNotNull(runBlocking { reserveRun(at) })
        check(run.goal.fact.id == goal.fact.id && markSending(run))
        val result = AgentResult(UUID.randomUUID().toString(), ResultKind.SCREEN, "SENTINEL brief", "SENTINEL reason", emptyList(),
            """{"type":"text","text":"SENTINEL"}""", "{}", null, null, NextStep(NextStep.Kind.ASK, "SENTINEL next"), null, urgent, at)
        check(completeRun(run, result, at))
        return result
    }

    private fun MemoryStore.kinds(at: Long = noon) = notices(at, zone).associate { it.goal to it.due.kind }
    private fun posted() = manager.activeNotifications.filter { it.id == 7796 }.map { it.notification }

    @Test fun aResultForANearDateIsPromisedWork() = withStore {
        val visit = goal("Prepare for the SENTINEL checkup", today.plusDays(2))
        ready(visit)
        val trip = goal("Prepare for the SENTINEL exam", today.plusDays(3), area = MemoryArea.LEARNING)
        ready(trip)
        val pain = goal("Keep a SENTINEL journal", area = MemoryArea.WORK)
        ready(pain, urgent = true)
        assertEquals(mapOf(visit.fact.id to NoticeKind.NEAR_RESULT, trip.fact.id to NoticeKind.RESULT, pain.fact.id to NoticeKind.URGENT), kinds())
        // An opened result gives no notice.
        openResult(visit.fact.id, agentGoals(noon).single { it.fact.id == visit.fact.id }.result!!.id, noon)
        assertFalse(visit.fact.id in kinds())
    }

    @Test fun lessNoticesKeepTheWork() = withStore {
        val visit = goal("Prepare for the SENTINEL checkup", tomorrow, LocalTime.of(22, 30))
        ready(visit)
        val sleep = goal("Keep a SENTINEL journal", area = MemoryArea.LEARNING)
        ready(sleep)
        for (id in listOf(visit.fact.id, sleep.fact.id)) changeGoal(id, null, null, null, less = true, noon)
        val left = notices(noon, zone)
        assertEquals(setOf(visit.fact.id), left.map { it.goal }.toSet())
        assertEquals(setOf(NoticeKind.NEAR_RESULT, NoticeKind.REMINDER), left.map { it.due.kind }.toSet())
        // The named time is exact, and it passes the quiet hours.
        assertEquals(Due(left.single { it.due.exact }.due.token, NoticeKind.REMINDER, at(22, 30, tomorrow), true), left.single { it.due.exact }.due)
        writeTalk("SENTINEL sleeps badly after coffee", MemoryArea.HEALTH, noon)
        assertNotNull("The preparation goes on", runBlocking { reserveRun(noon + MemoryAgenda.HOUR) })
    }

    @Test fun severalDueItemsGiveOneNoticeWithNoPrivateText() = withStore {
        ready(goal("Prepare for the SENTINEL checkup", tomorrow))
        ready(goal("Keep a SENTINEL journal", area = MemoryArea.LEARNING))
        MemoryJobs.reconcile(this, deliver = true, noon)
        val notice = posted().single()
        assertEquals(context.getString(R.string.notice_ready), notice.extras.getString(Notification.EXTRA_TITLE))
        assertEquals(Notification.VISIBILITY_SECRET, notice.visibility)
        assertFalse(notice.extras.toString().contains("SENTINEL") || preferences.all.toString().contains("SENTINEL"))
        assertEquals("Only the result with no near date uses a place", 1, preferences.getInt("count", 0))
        // Each result gives one notice.
        manager.cancelAll()
        MemoryJobs.reconcile(this, deliver = true, noon + MemoryAgenda.HOUR)
        assertTrue(posted().isEmpty())
        // An urgent sign has its own words and passes the quiet hours.
        ready(goal("SENTINEL chest pain", area = MemoryArea.WORK), at(22, 0), urgent = true)
        MemoryJobs.reconcile(this, deliver = true, at(23, 0))
        assertEquals(context.getString(R.string.notice_urgent), posted().single().extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun aLaterNoticeKeepsTheUrgentOneInFront() = withStore {
        ready(goal("SENTINEL chest pain", area = MemoryArea.WORK), urgent = true)
        MemoryJobs.reconcile(this, deliver = true, noon)
        ready(goal("Keep a SENTINEL journal", area = MemoryArea.LEARNING), noon + MemoryAgenda.HOUR)
        MemoryJobs.reconcile(this, deliver = true, noon + MemoryAgenda.HOUR)
        assertEquals(context.getString(R.string.notice_urgent), posted().single().extras.getString(Notification.EXTRA_TITLE))
    }

    @Test fun twoOffersWithNoAnswerStopThisKindForThirtyDays() = withStore {
        // The question after a date is an offer. The owner answers none of the first two.
        val goals = (0L..2L).map { goal("Prepare for SENTINEL visit $it", today.plusDays(it)) }
        fun offers(day: LocalDate) = notices(at(12, 0, day), zone).filter { it.due.kind == NoticeKind.OFFER && it.due.at <= at(12, 0, day) }.map { it.goal }
        assertEquals(listOf(goals[0].fact.id), offers(today.plusDays(1)))
        MemoryJobs.reconcile(this, deliver = true, at(12, 0, today.plusDays(1)))
        assertEquals(1, posted().size)
        MemoryJobs.reconcile(this, deliver = true, at(12, 0, today.plusDays(2)))
        // Two were sent. The third one waits for 30 days from the second one.
        assertFalse(goals[2].fact.id in offers(today.plusDays(3)))
        assertFalse(goals[2].fact.id in offers(today.plusDays(31)))
        assertTrue(goals[2].fact.id in offers(today.plusDays(33)))
        // An answer ends the rest at once.
        answerGoal(goals[1].fact.id, "It went well", at(12, 0, today.plusDays(3)))
        assertTrue(goals[2].fact.id in offers(today.plusDays(3)))
    }

    @Test fun oneGuessInADayAndNoneAfterTwoWithNoAnswer() = withStore {
        val guesses = (1..4).map { SuggestionEntry("guess-$it", "chat", noon, MemoryProposal("SENTINEL guess $it", MemoryArea.HEALTH, null, true), kind = CardKind.GUESS) }
        val other = guesses[0].copy(id = "draft", kind = CardKind.SUGGESTION)
        assertNull(guessForTalk(noon, listOf(other)))
        assertEquals("guess-1", guessForTalk(noon, listOf(other) + guesses)?.id)
        assertNull("One question in a day", guessForTalk(at(20, 0), guesses))
        assertEquals("guess-2", guessForTalk(at(9, 0, tomorrow), guesses)?.id)
        assertNull("Two questions had no answer", guessForTalk(at(9, 0, today.plusDays(5)), guesses))
        assertEquals("guess-3", guessForTalk(at(10, 0, today.plusDays(31)), guesses)?.id)
        guessAnswered("guess-3")
        assertEquals("guess-4", guessForTalk(at(10, 0, today.plusDays(32)), guesses - guesses[2])?.id)
    }

    @Test fun aReminderFromTheTalkComesAtItsNamedTime() = withStore {
        fun commitment(text: String, due: Long, source: MemorySource) = transaction {
            val details = MemoryDetails(MemoryArea.LEARNING, RecordType.COMMITMENT, confirmed = true, commitment = Commitment(dueAt = due))
            write(MemoryFact(UUID.randomUUID().toString(), text, source, 1L, noon, details.kind, details = details), true)
        }
        val spoken = commitment("SENTINEL call", at(22, 30), MemorySource.TALK)
        val typed = commitment("SENTINEL form", at(22, 30), MemorySource.EXPLICIT_SAVE_COMMAND)
        val due = notices(noon, zone).associateBy({ it.record }, { it.due })
        assertEquals(at(22, 30) to true, due.getValue(spoken.id).let { it.at to it.exact })
        assertEquals(at(21, 30) to false, due.getValue(typed.id).let { it.at to it.exact })
        // A phone that was off at this time does not ring in the next night.
        assertFalse(notices(at(2, 0, tomorrow), zone).single { it.record == spoken.id }.due.exact)
    }
}
