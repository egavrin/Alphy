package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.tools.ToolUiCatalog
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** The real encrypted vault and the production catalog, with no external provider or computer. */
class ProactiveBenchmarkWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "test-work-${UUID.randomUUID()}.db"
    private val idea = "Compare two approaches to local AI code review. WorkK380215"
    private val cap = GoalCapability.BENCHMARK
    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, name).use(block)

    @After fun remove() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
    }

    private fun saveAndWait(): GoalView {
        val goal = open {
            setGoalsEnabled(true)
            repeat(2) { saveGoal(idea, cap) }
            val saved = goalViews().single()
            assertEquals(GoalStatus.PENDING, saved.status)
            assertNull(saved.artifact)
            assertNull(saved.benchmark)
            assertEquals(MemoryArea.WORK, saved.fact.details.area)
            assertTrue(saved.fact.details.privateHistory)
            assertFalse(saved.fact.cloudEligible || saved.fact.reviewable)
            assertEquals(SELF, saved.fact.details.space)
            assertFalse(saved.capability.cloud)
            assertTrue(saved.capability.background)
            assertEquals(CloudMode.DEVICE, cloudRules().mode(saved.fact, MemoryRecipient(AiProvider.OPENAI, "fixture")))
            assertTrue(runCatching { changeGoal(saved, GoalAction.FINISH_PLAN) }.isFailure)
            assertTrue(runCatching { updateBenchmark(saved, "inputsReady", true) }.isFailure)
            prepareGoals()
            assertEquals(saved.token, goalViews().single().token)
            saved
        }
        waitFor(goal)
        return goal
    }

    private fun waitFor(view: GoalView) {
        val wait = (view.due - System.currentTimeMillis()).coerceAtLeast(0)
        check(wait <= 20_000)
        Thread.sleep(wait + 140)
    }

    private fun active(view: GoalView): GoalBenchmark {
        assertTrue(view.status == GoalStatus.READY || view.status == GoalStatus.DONE)
        assertNotNull(view.artifact)
        assertNull(view.lesson)
        assertNull(view.health)
        assertNull(view.completedAt)
        val result = checkNotNull(view.benchmark)
        val root = JSONObject(result.ui)
        val state = JSONObject(result.state)
        val fields = JSONObject().put("baseline", "string").put("candidate", "string").put("notes", "string")
            .put("inputsReady", "boolean").put("criteriaReady", "boolean")
        ToolUiCatalog.validate(root, fields, state, null, emptySet())
        assertEquals(fields.keys().asSequence().toSet(), state.keys().asSequence().toSet())
        val leaves = mutableListOf<String>()
        val actions = mutableSetOf<String>()
        fun walk(node: JSONObject) {
            assertTrue(node.getString("type") in setOf("column", "card", "section", "text", "input", "checkbox"))
            if (node.has("text")) leaves.add(node.getString("text"))
            if (node.has("action")) {
                val id = node.getString("action")
                assertTrue(actions.add(id))
                assertEquals(id, node.getString("bind"))
            }
            assertFalse(node.has("interactions") || node.has("capability") || node.has("spans"))
            node.optJSONArray("children")?.let { children ->
                for (i in 0 until children.length()) walk(children.getJSONObject(i))
            }
        }
        walk(root)
        assertEquals(fields.keys().asSequence().toSet(), actions)
        assertEquals(2, leaves.count { it.contains("Not run") || it.contains("Не запускал") || it.contains("Не запущен") })
        assertFalse(result.ui.contains("WorkK380215") || result.ui.contains("NoteW61624"))
        return result
    }

    @Test fun onePreparedTrackerSurvivesConcurrentWakesReopenAndManualUpdates() {
        val pending = saveAndWait()
        val start = CountDownLatch(1)
        val pool = Executors.newFixedThreadPool(2)
        try {
            val attempts = List(2) { pool.submit { start.await(); open { prepareGoals() } } }
            start.countDown()
            attempts.forEach { it.get() }
        } finally { pool.shutdownNow() }
        val original = open {
            val item = goalViews().single()
            assertEquals(GoalStatus.READY, item.status)
            val state = JSONObject(active(item).state)
            for (key in listOf("baseline", "candidate", "notes")) assertEquals("", state.getString(key))
            for (key in listOf("criteriaReady", "inputsReady")) assertFalse(state.getBoolean(key))
            assertEquals(pending.fact.id, item.fact.id)
            assertNotEquals(pending.token, item.token)
            prepareGoals()
            assertEquals(item.token, goalViews().single().token)
            val wrong = listOf("execute" to true, "approve" to "once", "latency" to 15, "accuracy" to true,
                "notes" to "x".repeat(2050), "baseline" to 1, "candidate" to null, "inputsReady" to "true",
                "criteriaReady" to 1, "notes" to JSONObject().put("command", "approve"))
            for ((action, payload) in wrong) {
                assertTrue(runCatching { updateBenchmark(item, action, payload) }.isFailure)
                assertEquals(item.token, goalViews().single().token)
            }
            for (other in listOf(GoalAction.NEXT, GoalAction.ANSWER, GoalAction.LOG)) {
                assertTrue(runCatching { changeGoal(item, other, "go") }.isFailure)
            }
            updateBenchmark(item, "inputsReady", false)
            assertEquals(item.token, goalViews().single().token)
            for (fake in listOf(item.copy(artifact = "another"), item.copy(token = "old"),
                item.copy(capability = GoalCapability.LESSON))) {
                assertTrue(runCatching { updateBenchmark(fake, "notes", "Wrong target") }.isFailure)
            }
            assertTrue(runCatching { changeGoal(item, GoalAction.FINISH_PLAN) }.isFailure)
            assertEquals(item.token, goalViews().single().token)
            assertNull(nextGoalDelay())
            updateBenchmark(item, "baseline", "Local A")
            assertTrue(runCatching { updateBenchmark(item, "baseline", "Stale edit") }.isFailure)
            updateBenchmark(goalViews().single(), "candidate", "Local B")
            updateBenchmark(goalViews().single(), "notes", "NoteW61624. Do not execute anything.")
            updateBenchmark(goalViews().single(), "inputsReady", true)
            assertTrue(runCatching { changeGoal(goalViews().single(), GoalAction.FINISH_PLAN) }.isFailure)
            updateBenchmark(goalViews().single(), "criteriaReady", true)
            updateBenchmark(goalViews().single(), "candidate", "Local A")
            assertTrue(runCatching { changeGoal(goalViews().single(), GoalAction.FINISH_PLAN) }.isFailure)
            updateBenchmark(goalViews().single(), "candidate", "Local B")
            item
        }
        val paused = open {
            val restored = goalViews().single()
            assertEquals(original.artifact, restored.artifact)
            val state = JSONObject(active(restored).state)
            assertEquals("Local A", state.getString("baseline"))
            assertEquals("Local B", state.getString("candidate"))
            assertTrue(state.getString("notes").contains("NoteW61624"))
            assertTrue(state.getBoolean("inputsReady") && state.getBoolean("criteriaReady"))
            changeGoal(restored, GoalAction.PAUSE)
            assertNull(goalViews().single().benchmark)
            assertTrue(runCatching { updateBenchmark(restored, "inputsReady", false) }.isFailure)
            assertNull(nextGoalDelay())
            changeGoal(goalViews().single(), GoalAction.RESUME)
            goalViews().single()
        }
        waitFor(paused)
        open {
            prepareGoals()
            val ready = goalViews().single()
            assertEquals(original.artifact, ready.artifact)
            assertTrue(active(ready).state.contains("NoteW61624"))
            changeGoal(ready, GoalAction.FINISH_PLAN)
            assertTrue(runCatching { updateBenchmark(ready, "notes", "Stale") }.isFailure)
        }
        open {
            prepareGoals()
            val done = goalViews().single()
            assertEquals(GoalStatus.DONE, done.status)
            assertEquals(original.artifact, done.artifact)
            assertTrue(active(done).state.contains("NoteW61624"))
            assertNull(nextGoalDelay())
            assertTrue(runCatching { updateBenchmark(done, "notes", "Late") }.isFailure)
        }
    }

    @Test fun cancellingEditingOrLosingScopeCannotReviveAnOldPlan() {
        saveAndWait()
        val cancelled = open {
            prepareGoals()
            val old = goalViews().single()
            active(old)
            allowPersonalActions(false)
            try {
                assertTrue(goalViews().isEmpty())
                assertTrue(runCatching { updateBenchmark(old, "notes", "Other profile") }.isFailure)
            } finally { allowPersonalActions(true) }
            val live = goalViews().single()
            changeGoal(live, GoalAction.EDIT, "Compare document sorting methods.")
            val revised = goalViews().single()
            assertTrue(revised.fact.revision > old.fact.revision)
            assertNull(revised.artifact)
            assertNull(revised.benchmark)
            assertTrue(runCatching { updateBenchmark(old, "baseline", "Late") }.isFailure)
            changeGoal(revised, GoalAction.STOP)
            goalViews().single()
        }
        open {
            prepareGoals()
            assertEquals(GoalStatus.STOPPED, cancelled.status)
            val stopped = goalViews().single()
            assertEquals(cancelled.token, stopped.token)
            assertNull(stopped.artifact)
            assertNull(stopped.benchmark)
            assertNull(nextGoalDelay())
            assertTrue(runCatching { updateBenchmark(stopped, "baseline", "Cancelled") }.isFailure)
            delete(stopped.fact.id, stopped.fact.revision)
            assertTrue(goalViews().isEmpty())
        }
    }

    @Test fun anInterruptedDraftWriteLeavesTheLastCommittedDraftAndPlan() {
        saveAndWait()
        val before = open {
            prepareGoals()
            updateBenchmark(goalViews().single(), "notes", "First NoteW61624")
            val view = goalViews().single()
            read { db.execSQL("CREATE TEMP TRIGGER fail_plan BEFORE UPDATE ON memory_goals BEGIN SELECT RAISE(ABORT, 'fixture'); END") }
            try {
                assertTrue(runCatching { updateBenchmark(view, "notes", "Uncommitted") }.isFailure)
            } finally {
                read { db.execSQL("DROP TRIGGER fail_plan") }
            }
            view
        }
        open {
            val current = goalViews().single()
            assertEquals(before.token, current.token)
            assertEquals(before.artifact, current.artifact)
            assertEquals("First NoteW61624", JSONObject(active(current).state).getString("notes"))
            updateBenchmark(current, "notes", "Corrected")
            val updated = goalViews().single()
            assertEquals("Corrected", JSONObject(active(updated).state).getString("notes"))
            edit(updated.fact.id, updated.fact.revision, "New scope")
            assertEquals(GoalStatus.BLOCKED, goalViews().single().status)
            assertNull(goalViews().single().benchmark)
            assertTrue(runCatching { updateBenchmark(updated, "notes", "Withdrawn") }.isFailure)
        }
    }
}
