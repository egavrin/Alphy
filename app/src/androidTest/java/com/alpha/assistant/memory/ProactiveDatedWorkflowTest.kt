package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.memory.GoalAction.*
import com.alpha.assistant.memory.GoalCapability.*
import com.alpha.assistant.memory.GoalStatus.*
import java.time.LocalDate
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Dates, approval, card publication and owner edits all use the real encrypted store. */
class ProactiveDatedWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "dated-" + UUID.randomUUID() + "-memory.db"
    private val day = LocalDate.now().plusDays(1)
    private val promise = "I promised Alex a revised outline. PledgeQ84160"
    private val bill = "Studio renewal. BillH39015"
    private val trip = "Weekend trip. TripM78510. Pack scarf, charger, notebook."
    private val grants = mapOf(PROMISE to promise, BILL to bill, TRIP to trip)

    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, name).use(block)
    private fun MemoryStore.view(kind: GoalCapability) = goalViews().single { it.capability == kind }

    @After fun clear() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
    }

    private fun awaitDue() {
        val delay = open { checkNotNull(nextGoalDelay()) }
        require(delay <= 20_000)
        Thread.sleep(delay + 110)
    }

    private fun MemoryStore.grant(kind: GoalCapability) {
        repeat(2) { saveGoal(grants.getValue(kind), kind, day) }
        val view = view(kind)
        assertEquals(PENDING, view.status)
        assertEquals(day, view.day)
        assertNull(view.artifact)
        assertNull(view.task)
        assertTrue(view.fact.details.privateHistory)
        assertFalse(view.fact.reviewable || view.fact.cloudEligible || view.capability.cloud)
    }

    @Test fun threeScopedDeadlinesHaveOneResultEachAndOnlyTheOwnerCanCloseThem() {
        open {
            setGoalsEnabled(true)
            grants.keys.forEach {
                val words = grants.getValue(it)
                assertTrue(runCatching { saveGoal(words, it) }.isFailure)
                assertTrue(runCatching { saveGoal(words, it, LocalDate.now().minusDays(1)) }.isFailure)
                grant(it)
            }
            assertEquals(3, goalViews().size)
            assertEquals(setOf(MemoryArea.PEOPLE, MemoryArea.FINANCES, MemoryArea.LIFE),
                goalViews().map { it.fact.details.area }.toSet())
            prepareGoals()
            assertTrue(goalViews().all { it.status == PENDING })
        }
        awaitDue()
        val pool = Executors.newFixedThreadPool(2)
        try {
            val gate = CountDownLatch(1)
            val jobs = List(2) { pool.submit { gate.await(); open { prepareGoals() } } }
            gate.countDown()
            jobs.forEach { it.get() }
        } finally { pool.shutdownNow() }
        val published = open {
            val all = goalViews()
            assertTrue(all.all { it.status == READY && it.task != null && it.lesson == null && it.health == null && it.benchmark == null })
            assertEquals(3, all.map { checkNotNull(it.artifact) }.toSet().size)
            val letter = checkNotNull(view(PROMISE).task)
            assertTrue(letter.draft.orEmpty().contains("Alex"))
            assertTrue(letter.note.isEmpty())
            assertFalse(letter.draft.orEmpty().contains("BillH39015"))
            val checks = checkNotNull(view(BILL).task)
            assertTrue(checks.items.size >= 2 && checks.items.none { it.checked })
            assertTrue(checks.note.isEmpty())
            assertNull(checks.draft)
            assertFalse(checks.items.any { it.label.contains("Alex") || it.label.contains("scarf") })
            assertTrue(checkNotNull(view(TRIP).task).items.map { it.label }.containsAll(listOf("scarf", "charger", "notebook")))
            prepareGoals()
            assertEquals(all.map { it.token }, goalViews().map { it.token })
            all
        }
        open {
            val old = published.single { it.capability == PROMISE }
            allowPersonalActions(false)
            assertTrue(goalViews().isEmpty())
            assertTrue(runCatching { changeGoal(old, TASK_NOTE, "Wrong person") }.isFailure)
            allowPersonalActions(true)
            val current = view(PROMISE)
            for (fake in listOf(current.copy(artifact = "stale"), current.copy(capability = TRIP),
                    current.copy(fact = current.fact.copy(revision = 60)))) {
                assertTrue(runCatching { changeGoal(fake, TASK_NOTE, "Stale edit") }.isFailure)
            }
            changeGoal(current, TASK_NOTE, "I have the draft. DraftT72193")
            assertTrue(runCatching { changeGoal(current, RESOLVE) }.isFailure)
            val finance = view(BILL)
            assertTrue(runCatching { changeGoal(finance, TOGGLE_ITEM, "unknown") }.isFailure)
            val item = checkNotNull(finance.task).items.first()
            changeGoal(finance, TOGGLE_ITEM, item.label)
            assertTrue(checkNotNull(view(BILL).task).items.first().checked)
        }
        open {
            val saved = view(PROMISE)
            assertEquals("I have the draft. DraftT72193", checkNotNull(saved.task).note)
            changeGoal(saved, RESOLVE)
            assertTrue(runCatching { changeGoal(saved, RESOLVE) }.isFailure)
            val done = view(PROMISE)
            assertEquals(DONE, done.status)
            assertTrue(runCatching { changeGoal(done, TASK_NOTE, "Modified") }.isFailure)
            assertNull(done.completedAt)
            val ledger = view(BILL)
            edit(ledger.fact.id, ledger.fact.revision, "Changed renewal")
            assertTrue(runCatching { changeGoal(ledger, RESOLVE) }.isFailure)
            assertNull(view(BILL).task)
            assertNull(view(BILL).artifact)
            val plan = view(TRIP)
            changeGoal(plan, DISMISS)
            prepareGoals()
            assertNull(view(TRIP).task)
            assertEquals(DISMISSED, view(TRIP).status)
            assertNull(nextGoalDelay())
        }
    }

    @Test fun movingATripPreservesManualInputAndOnlyMatchingChecksOnTheSameArtifact() {
        open { setGoalsEnabled(true); grant(TRIP) }
        awaitDue()
        val start = open {
            prepareGoals()
            val old = view(TRIP)
            changeGoal(old, TOGGLE_ITEM, "charger")
            changeGoal(view(TRIP), ADD_ITEM, "water bottle")
            changeGoal(view(TRIP), TOGGLE_ITEM, "water bottle")
            assertTrue(runCatching { changeGoal(view(TRIP), REMOVE_ITEM, "scarf") }.isFailure)
            changeGoal(view(TRIP), TASK_NOTE, "Personal packing note. CarryL72361")
            val revised = "Weekend trip. Pack charger, jacket."
            changeGoal(view(TRIP), EDIT, revised, day.plusDays(1))
            val pending = view(TRIP)
            assertTrue(pending.fact.revision > old.fact.revision)
            assertEquals(PENDING, pending.status)
            assertNull(pending.task)
            assertNull(pending.artifact)
            assertTrue(runCatching { changeGoal(old, TOGGLE_ITEM, "charger") }.isFailure)
            old
        }
        awaitDue()
        val again = open {
            prepareGoals()
            val current = view(TRIP)
            assertEquals(start.artifact, current.artifact)
            assertEquals(day.plusDays(1), current.day)
            val task = checkNotNull(current.task)
            assertEquals("Personal packing note. CarryL72361", task.note)
            assertFalse(task.items.any { it.label == "scarf" || it.label == "notebook" })
            assertTrue(task.items.single { it.label == "charger" }.checked)
            assertFalse(task.items.single { it.label == "jacket" }.checked)
            assertTrue(task.items.single { it.label == "water bottle" }.let { it.checked && it.personal })
            changeGoal(current, REMOVE_ITEM, "water bottle")
            val fresh = view(TRIP)
            assertFalse(checkNotNull(fresh.task).items.any { it.personal })
            changeGoal(fresh, PAUSE)
            assertNull(view(TRIP).task)
            assertNull(nextGoalDelay())
            changeGoal(view(TRIP), RESUME)
            fresh
        }
        awaitDue()
        open {
            prepareGoals()
            val current = view(TRIP)
            assertEquals(again.artifact, current.artifact)
            assertEquals(checkNotNull(again.task).note, checkNotNull(current.task).note)
            assertTrue(checkNotNull(current.task).items.single { it.label == "charger" }.checked)
            changeGoal(current, STOP)
            val stopped = view(TRIP)
            assertEquals(STOPPED, stopped.status)
            assertNull(stopped.artifact)
            assertNull(stopped.task)
            delete(stopped.fact.id, stopped.fact.revision)
            assertTrue(goalViews().isEmpty())
            assertNull(nextGoalDelay())
        }
    }

    @Test fun distantAndRevokedNotesCauseNoPreparation() {
        open {
            setGoalsEnabled(true)
            val far = LocalDate.now().plusDays(35)
            grants.forEach { (kind, words) -> saveGoal(words, kind, far) }
            val tickets = goalViews().map { it.token }
            assertTrue(checkNotNull(nextGoalDelay()) > 20 * MemoryAgenda.DAY)
            repeat(3) { prepareGoals() }
            assertEquals(tickets, goalViews().map { it.token })
            assertTrue(goalViews().all { it.task == null && it.artifact == null })
            setGoalsEnabled(false)
            assertTrue(goalViews().isEmpty())
            assertNull(nextGoalDelay())
            setGoalsEnabled(true)
            prepareGoals()
            assertTrue(goalViews().all { it.status == PAUSED })
            assertNull(nextGoalDelay())
        }
    }
}
