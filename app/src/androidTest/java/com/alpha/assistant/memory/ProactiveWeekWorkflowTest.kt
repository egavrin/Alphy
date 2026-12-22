package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.memory.GoalAction.*
import com.alpha.assistant.memory.GoalCapability.*
import com.alpha.assistant.memory.GoalStatus.*
import java.io.File
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only the due time is shifted. The source permissions, progress, evidence and results are real. */
class ProactiveWeekWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "week-" + UUID.randomUUID()
    private val name = "$prefix-memory.db"
    private val words = "Help me review my week. WeekJ97403"
    private val project = "Compare two local AI code review options. PlanZ456093"
    private val promise = "I promised Alex the outline. FriendD52876"
    private val privateNote = "My sleep log. HealthT402166"
    private val trip = "A trip. Pack scarf, charger. TripL730245"
    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, name).use(block)
    private fun MemoryStore.view(cap: GoalCapability) = goalViews().single { it.capability == cap }
    private fun GoalView.link() = WeekLink(fact.id, fact.revision)

    @After fun close() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
        File(app.filesDir, "$prefix-my-map").deleteRecursively()
    }

    private fun VaultSession.raw(id: String): JSONObject = db.rawQuery(
        "SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use { rows ->
        check(rows.moveToFirst())
        JSONObject(keys.open("goal:$id", rows.getBlob(0)).decodeToString())
    }

    private fun MemoryStore.due(view: GoalView, late: Long = 1L) = transaction {
        val id = view.fact.id
        val state = raw(id)
        val now = System.currentTimeMillis() - late
        state.put(if (view.status == READY) "expires" else "due", now)
        db.execSQL("UPDATE memory_goals SET payload=? WHERE id=?",
            arrayOf(keys.seal("goal:$id", state.toString().toByteArray()), id))
    }

    private fun MemoryStore.prepareSources() {
        setGoalsEnabled(true)
        saveGoal(project, BENCHMARK)
        saveGoal(promise, PROMISE, LocalDate.now().plusDays(1))
        saveGoal(privateNote, SLEEP)
        saveGoal(trip, TRIP, LocalDate.now().plusDays(2))
        goalViews().forEach { due(it) }
        prepareGoals()
        assertTrue(goalViews().all { it.status == READY })
    }

    @Test fun noPassiveGrantNoEmptyReportAndNoWorkForUnselectedChanges() {
        val review = open {
            prepareSources()
            val choices = setOf(view(PROMISE).link(), view(BENCHMARK).link())
            assertTrue(runCatching { saveGoal(words, WEEKLY) }.isFailure)
            assertTrue(runCatching { saveGoal(words, WEEKLY, selection = choices + WeekLink("missing", 1)) }.isFailure)
            assertTrue(runCatching { saveGoal(project, BENCHMARK, selection = choices) }.isFailure)
            assertTrue(runCatching { saveGoal(words, WEEKLY, selection = setOf(choices.first().copy(revision = 8))) }.isFailure)
            saveGoal(words, WEEKLY, selection = choices)
            saveGoal(words, WEEKLY, selection = choices.reversed().toSet())
            val item = view(WEEKLY)
            assertEquals(choices, item.selection)
            assertEquals(MemoryArea.ME, item.fact.details.area)
            assertFalse(item.fact.cloudEligible || item.fact.reviewable)
            assertTrue(item.fact.details.privateHistory)
            assertTrue(item.due - System.currentTimeMillis() in 6 * MemoryAgenda.DAY..8 * MemoryAgenda.DAY)
            assertTrue(runCatching { saveGoal(words, WEEKLY, selection = setOf(item.link())) }.isFailure)
            assertNull(item.week)
            assertNull(item.artifact)
            changeGoal(view(SLEEP), LOG, "PrivateV906183", LocalDate.now())
            changeGoal(view(TRIP), TOGGLE_ITEM, "scarf")
            prepareGoals()
            assertEquals(item.token, view(WEEKLY).token)
            due(item)
            prepareGoals()
            view(WEEKLY)
        }
        open {
            assertEquals(PENDING, review.status)
            assertNull(review.week)
            assertNull(review.artifact)
            assertTrue(review.due - System.currentTimeMillis() > 5 * MemoryAgenda.DAY)
            prepareGoals()
            assertEquals(review.token, view(WEEKLY).token)
            changeGoal(review, PAUSE)
            assertEquals(PAUSED, view(WEEKLY).status)
            changeGoal(view(PROMISE), RESOLVE)
            prepareGoals()
            assertNull(view(WEEKLY).week)
            changeGoal(view(WEEKLY), STOP)
            assertEquals(STOPPED, view(WEEKLY).status)
        }
    }

    @Test fun simultaneousSignalsPrepareOneLinkedReviewUntilProgressOrPermissionChanges() {
        val agreement = open {
            prepareSources()
            saveGoal(words, WEEKLY, selection = setOf(view(PROMISE).link(), view(BENCHMARK).link()))
            changeGoal(view(PROMISE), RESOLVE)
            updateBenchmark(view(BENCHMARK), "inputsReady", true)
            updateBenchmark(view(BENCHMARK), "notes", "PrivateMemoD90231")
            val pending = view(WEEKLY)
            due(pending)
            pending
        }
        val pool = Executors.newFixedThreadPool(2)
        try {
            val gate = CountDownLatch(1)
            val jobs = List(2) { pool.submit { gate.await(); open { prepareGoals() } } }
            gate.countDown()
            jobs.forEach { it.get() }
        } finally { pool.shutdownNow() }
        val live = open {
            val item = view(WEEKLY)
            assertEquals(READY, item.status)
            val summary = checkNotNull(item.week)
            assertEquals(agreement.selection, summary.entries.map { it.link }.toSet())
            assertEquals(view(BENCHMARK).link(), summary.next)
            assertEquals(DONE, summary.entries.single { it.link == view(PROMISE).link() }.status)
            assertTrue(summary.entries.single { it.link == view(PROMISE).link() }.changed)
            assertEquals(1, summary.entries.single { it.link == summary.next }.progress)
            val state = read { raw(item.fact.id) }
            val receipts = state.getJSONArray("receipts")
            assertEquals(1, (0 until receipts.length()).count { receipts.getJSONObject(it).getString("event") == "ready" })
            assertEquals(item.artifact, state.getString("artifact"))
            for (marker in listOf("HealthT402166", "PlanZ456093", "FriendD52876", "TripL730245", "PrivateMemoD90231")) {
                assertFalse(state.toString().contains(marker))
            }
            repeat(2) { prepareGoals() }
            assertEquals(item.token, view(WEEKLY).token)
            item
        }
        open {
            assertEquals(live.artifact, view(WEEKLY).artifact)
            updateBenchmark(view(BENCHMARK), "criteriaReady", true)
            val withdrawn = view(WEEKLY)
            assertNull(withdrawn.week)
            assertNull(withdrawn.artifact)
            assertTrue(runCatching { changeGoal(live, SNOOZE) }.isFailure)
            assertEquals(PENDING, withdrawn.status)
            due(withdrawn)
            prepareGoals()
            val fresh = view(WEEKLY)
            assertEquals(READY, fresh.status)
            assertEquals(2, checkNotNull(fresh.week).entries.single { it.link == view(BENCHMARK).link() }.progress)
            changeGoal(view(BENCHMARK), PAUSE)
            val pausedSource = view(WEEKLY)
            assertNull(pausedSource.week)
            assertNull(pausedSource.artifact)
            assertNotEquals(READY, pausedSource.status)
            assertTrue(runCatching { rateGoal(fresh, GoalReport(GoalUse.USED, 9, false)) }.isFailure)
        }
    }

    @Test fun missedWindowsAndDeletedOrCorrectedSourcesCannotBecomeALateAlert() {
        open {
            prepareSources()
            saveGoal(words, WEEKLY, selection = setOf(view(PROMISE).link(), view(BENCHMARK).link()))
            changeGoal(view(PROMISE), RESOLVE)
            due(view(WEEKLY), 20 * MemoryAgenda.DAY)
            prepareGoals()
            assertNull(view(WEEKLY).week)
            assertNotEquals(READY, view(WEEKLY).status)
            val work = view(BENCHMARK)
            edit(work.fact.id, work.fact.revision, "Corrected outside goal")
            due(view(WEEKLY))
            prepareGoals()
            assertNull(view(WEEKLY).week)
            assertNull(view(WEEKLY).artifact)
            assertTrue(view(WEEKLY).status in setOf(BLOCKED, PAUSED))
            val source = view(TRIP)
            changeGoal(view(WEEKLY), EDIT, words, selection = setOf(source.link()))
            changeGoal(source, TOGGLE_ITEM, "charger")
            due(view(WEEKLY))
            prepareGoals()
            assertNotNull(view(WEEKLY).week)
            delete(source.fact.id, source.fact.revision)
            assertNull(view(WEEKLY).week)
            assertNull(view(WEEKLY).artifact)
            setGoalsEnabled(false)
            assertTrue(goalViews().isEmpty())
            assertNull(nextGoalDelay())
        }
    }
}
