package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.Subject
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Exercise the real vault, lesson runtime and Map across restarts without changing the device clock.
 * Only the due time and failure injections are synthetic. No result or completion is seeded for a goal. */
class ProactiveRecoveryWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "lesson-" + UUID.randomUUID()
    private val name = "$prefix-memory.db"
    private val directory = File(app.filesDir, "$prefix-my-map")
    private val map = MyMap(directory)
    private val goal = "I want to understand how AI models work. LocalOnly398720"
    private fun <T> open(block: MemoryStore.() -> T): T = MemoryStore(app, name).use(block)

    @After fun remove() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
        directory.deleteRecursively()
    }

    private fun MemoryStore.due(id: String, late: Long = 1) = transaction {
        val label = "goal:$id"
        val state = db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use {
            check(it.moveToFirst())
            JSONObject(keys.open(label, it.getBlob(0)).decodeToString())
        }
        state.put("due", System.currentTimeMillis() - late)
        db.execSQL("UPDATE memory_goals SET payload=? WHERE id=?", arrayOf(keys.seal(label, state.toString().toByteArray()), id))
    }

    private fun MemoryStore.start(words: String = goal): GoalView {
        setGoalsEnabled(true)
        saveGoal(words)
        due(goalViews().single().fact.id)
        prepareGoals()
        return goalViews().single()
    }

    @Test fun onlyRelevantCurrentGoalsCanProduceOneArtifact() {
        open {
            setGoalsEnabled(true)
            saveGoal(goal)
            saveGoal(goal)
            saveGoal("Play violin for my friends")
            saveGoal("Create an AI hardware budget")
            saveGoal("Разобраться в смеси экспертов для моего проекта")
            saveGoal("Learn about language models before my exam")
            val facts = goalViews().map { it.fact }
            assertEquals(5, facts.size)
            facts.forEach { due(it.id, if (it.text.endsWith("exam")) 9 * MemoryAgenda.DAY else 1) }
        }
        val start = CountDownLatch(1)
        val workers = Executors.newFixedThreadPool(2)
        try {
            val attempts = List(2) { workers.submit { start.await(); open { prepareGoals() } } }
            start.countDown()
            attempts.forEach { it.get() }
        } finally { workers.shutdownNow() }
        open {
            val views = goalViews()
            val ready = views.filter { it.status == GoalStatus.READY }
            assertEquals(2, ready.size)
            assertEquals(setOf("ai.next_token", "ai.experts"), ready.map { it.lesson!!.subject }.toSet())
            assertEquals("ru", ready.single { it.lesson!!.subject == "ai.experts" }.lesson!!.language)
            assertTrue(views.filter { it !in ready }.all { it.lesson == null && it.artifact == null })
            val tokens = views.associate { it.fact.id to it.token }
            prepareGoals()
            assertEquals(tokens, goalViews().associate { it.fact.id to it.token })
            assertTrue(map.stars().isEmpty())
        }
    }

    @Test fun failedPreparationIsAtomicAndCompletionElsewhereWithdrawsTheLesson() {
        open {
            setGoalsEnabled(true)
            saveGoal(goal)
            val initial = goalViews().single()
            due(initial.fact.id)
            read { db.execSQL("CREATE TEMP TRIGGER fail_write BEFORE UPDATE ON memory_goals BEGIN SELECT RAISE(ABORT, 'fixture'); END") }
            assertTrue(runCatching { prepareGoals() }.isFailure)
            assertEquals(GoalStatus.PENDING, goalViews().single().status)
        }
        val ready = open {
            prepareGoals()
            goalViews().single().also { assertEquals(GoalStatus.READY, it.status) }
        }
        val subject = ready.lesson!!.subject
        map.star(Subject(subject, "ai", "Public lesson", "", null, emptyList(), true, null))
        open {
            runCatching { changeGoal(ready, GoalAction.NEXT) }
            val withdrawn = goalViews().single()
            assertNull(withdrawn.lesson)
            assertNull(withdrawn.artifact)
            assertNull(withdrawn.completedAt)
            assertNotEquals(GoalStatus.READY, withdrawn.status)
            prepareGoals()
            assertNotEquals(GoalStatus.READY, goalViews().single().status)
            assertEquals(1, map.stars().size)
        }
    }

    @Test fun pauseOptOutAndChangedEvidenceCannotRepublishOldWork() {
        val ready = open { start() }
        open {
            changeGoal(ready, GoalAction.PAUSE)
            val paused = goalViews().single()
            assertNull(paused.lesson)
            assertNull(paused.artifact)
            changeGoal(paused, GoalAction.RESUME)
            due(ready.fact.id)
            prepareGoals()
            val resumed = goalViews().single()
            assertNotEquals(ready.token, resumed.token)
            changeGoal(resumed, GoalAction.DISMISS)
            prepareGoals()
            assertNull(goalViews().single().lesson)
            changeGoal(goalViews().single(), GoalAction.RESUME)
            due(ready.fact.id)
            prepareGoals()
            // Simulate process loss after disabling persistence but before marking ledger rows paused.
            check(preferences.edit().putBoolean("goals", false).commit())
        }
        open {
            assertTrue(goalViews().isEmpty())
            setGoalsEnabled(true)
            val paused = goalViews().single()
            assertEquals(GoalStatus.PAUSED, paused.status)
            val edited = edit(paused.fact.id, paused.fact.revision, "Study a new subject")
            runCatching { changeGoal(paused, GoalAction.RESUME) }
            prepareGoals()
            assertNull(goalViews().single().lesson)
            delete(edited.id, edited.revision)
            prepareGoals()
            assertTrue(goalViews().isEmpty())
            read { db.rawQuery("SELECT COUNT(*) FROM memory_goals", null).use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            } }
        }
    }

    @Test fun aBackwardClockCorrectionWithdrawsReadyWorkUntilItIsDueAgain() {
        val early = open { start() }
        open {
            // Moving this one persisted due time forward simulates the same ordering as a clock correction.
            due(early.fact.id, -MemoryAgenda.DAY)
            assertTrue(runCatching { changeGoal(early, GoalAction.NEXT) }.isFailure)
            prepareGoals()
            val withheld = goalViews().single()
            assertEquals(GoalStatus.PENDING, withheld.status)
            assertNull(withheld.artifact)
            assertNull(withheld.lesson)
            assertTrue(checkNotNull(nextGoalDelay()) > MemoryAgenda.DAY / 2)
            assertEquals(0, withheld.cursor)
        }
        open {
            due(early.fact.id)
            prepareGoals()
            val ready = goalViews().single()
            assertEquals(GoalStatus.READY, ready.status)
            assertEquals(early.artifact, ready.artifact)
            assertNotEquals(early.token, ready.token)
            assertTrue(runCatching { changeGoal(early, GoalAction.NEXT) }.isFailure)
            assertTrue(map.stars().isEmpty())
        }
    }

    @Test fun theLaterReviewIsSeparateAndCannotAwardAnotherCompletion() {
        fun finish() = open {
            repeat(3) { index ->
                val view = goalViews().single()
                assertEquals(GoalStatus.READY, view.status)
                assertEquals(index, view.cursor)
                val step = view.lesson!!.steps[index]
                if (step.answer != null) {
                    changeGoal(view, GoalAction.ANSWER, step.choices.first { it != step.answer })
                    val hint = goalViews().single()
                    assertFalse(hint.correct)
                    assertNotNull(hint.feedback)
                    assertTrue(runCatching { changeGoal(hint, GoalAction.NEXT) }.isFailure)
                    changeGoal(hint, GoalAction.ANSWER, step.answer)
                }
                val accepted = goalViews().single()
                changeGoal(accepted, GoalAction.NEXT)
                assertTrue(runCatching { changeGoal(accepted, GoalAction.NEXT) }.isFailure)
            }
        }
        val original = open { start() }
        finish()
        val completion = open {
            val first = goalViews().single()
            assertNotNull(first.completedAt)
            assertEquals(original.artifact, first.artifact)
            assertEquals(1, map.stars().size)
            changeGoal(first, GoalAction.LESS)
            val later = goalViews().single()
            assertEquals(7 * MemoryAgenda.DAY, later.due - later.completedAt!!)
            due(first.fact.id)
            prepareGoals()
            val review = goalViews().single()
            assertTrue(review.review)
            assertNotEquals(first.artifact, review.artifact)
            changeGoal(review, GoalAction.LESS)
            val openReview = goalViews().single()
            assertEquals(GoalStatus.READY, openReview.status)
            assertEquals(review.artifact, openReview.artifact)
            assertEquals(review.due, openReview.due)
            first.completedAt
        }
        finish()
        open {
            prepareGoals()
            val result = goalViews().single()
            assertEquals(GoalStatus.DONE, result.status)
            assertEquals(completion, result.completedAt)
            assertEquals(original.artifact, result.artifact)
            assertEquals(1, map.stars().size)
            assertNull(nextGoalDelay())
        }
    }

    @Test fun failedWorkCanBeRetriedWithoutCompletingOrLosingOtherGoals() {
        val scope = "Compare two local AI code review options. RetryQ73201"
        val failed = open {
            setGoalsEnabled(true)
            saveGoal(scope, GoalCapability.BENCHMARK)
            saveGoal(goal)
            val work = goalViews().single { it.capability == GoalCapability.BENCHMARK }
            val lesson = goalViews().single { it.capability == GoalCapability.LESSON }
            val id = UUID.fromString(work.fact.id)
            due(lesson.fact.id, 100)
            due(work.fact.id)
            // Allow the small failure receipt. Abort any write of the much larger prepared protocol.
            read {
                db.execSQL("""CREATE TEMP TRIGGER fail_plan_output BEFORE UPDATE ON memory_goals
                    WHEN NEW.id = '$id' AND length(NEW.payload) > length(OLD.payload) + 1500
                    BEGIN SELECT RAISE(ABORT, 'fixture'); END""")
            }
            repeat(2) {
                assertTrue(runCatching { prepareGoals() }.isFailure)
                assertTrue(goalViews().all { it.status == GoalStatus.PENDING && it.artifact == null })
            }
            prepareGoals(finalAttempt = true)
            val after = goalViews()
            val item = after.single { it.fact.id == work.fact.id }
            assertEquals(GoalStatus.FAILED, item.status)
            assertNull(item.artifact)
            assertNull(item.benchmark)
            assertNull(item.preparedAt)
            assertEquals(GoalStatus.PENDING, after.single { it.fact.id == lesson.fact.id }.status)
            assertNotNull(nextGoalDelay())
            assertFalse(runCatching { updateBenchmark(item, "notes", "No plan") }.isSuccess)
            item
        }
        // The next service lost eligibility while waiting for the store. A stopped service
        // cannot commit a result or consume the remaining work, even on its last retry.
        open {
            val cancelled = runCatching { prepareGoals(finalAttempt = true) { false } }.exceptionOrNull()
            assertTrue(cancelled is kotlinx.coroutines.CancellationException)
        }
        val retry = open {
            val deferred = goalViews()
            assertNull(deferred.single { it.capability == GoalCapability.LESSON }.artifact)
            assertEquals(failed.token, deferred.single { it.fact.id == failed.fact.id }.token)
            prepareGoals()
            val all = goalViews()
            assertEquals(GoalStatus.READY, all.single { it.capability == GoalCapability.LESSON }.status)
            val same = all.single { it.fact.id == failed.fact.id }
            assertEquals(failed.token, same.token)
            changeGoal(same, GoalAction.RESUME)
            val pending = goalViews().single { it.fact.id == same.fact.id }
            assertEquals(GoalStatus.PENDING, pending.status)
            due(same.fact.id)
            prepareGoals()
            goalViews().single { it.fact.id == same.fact.id }
        }
        open {
            assertEquals(GoalStatus.READY, retry.status)
            assertNotNull(retry.benchmark)
            assertNotNull(retry.preparedAt)
            assertTrue(runCatching { changeGoal(failed, GoalAction.RESUME) }.isFailure)
            changeGoal(retry, GoalAction.STOP)
            prepareGoals(finalAttempt = true)
            val stopped = goalViews().single { it.fact.id == failed.fact.id }
            assertEquals(GoalStatus.STOPPED, stopped.status)
            assertNull(stopped.benchmark)
            assertTrue(map.stars().isEmpty())
        }
    }

    @Test fun feedbackNeedsARealResultAndNeverGrantsWorkOrChangesProgress() {
        val used = GoalReport(GoalUse.USED, 17, true, steps = 4)
        val skip = GoalReport(GoalUse.SKIPPED, null, false)
        val original = open {
            setGoalsEnabled(true)
            saveGoal(goal)
            val pending = goalViews().single()
            assertNull(pending.preparedAt)
            assertNull(pending.report)
            assertTrue(runCatching { rateGoal(pending, used) }.isFailure)
            due(pending.fact.id)
            prepareGoals()
            val ready = goalViews().single()
            assertEquals(GoalStatus.READY, ready.status)
            assertNotNull(ready.preparedAt)
            assertNull(ready.report)
            for (fake in listOf(ready.copy(artifact = "other"), ready.copy(token = "old"),
                ready.copy(capability = GoalCapability.BENCHMARK), ready.copy(fact = ready.fact.copy(revision = 42)))) {
                assertTrue(runCatching { rateGoal(fake, used) }.isFailure)
            }
            for (minutes in listOf(-1, 1441)) {
                assertTrue(runCatching { rateGoal(ready, used.copy(minutes = minutes)) }.isFailure)
            }
            assertTrue(runCatching { rateGoal(ready, skip.copy(minutes = 5)) }.isFailure)
            assertTrue(runCatching { rateGoal(ready, skip.copy(steps = 1)) }.isFailure)
            for (count in listOf(-1, 101)) {
                assertTrue(runCatching { rateGoal(ready, used.copy(steps = count)) }.isFailure)
            }
            assertEquals(ready.token, goalViews().single().token)
            rateGoal(ready, used)
            assertTrue(runCatching { rateGoal(ready, skip) }.isFailure)
            ready
        }
        open {
            val result = goalViews().single()
            assertEquals(used, result.report)
            assertEquals(original.due, result.due)
            assertEquals(original.artifact, result.artifact)
            assertEquals(original.preparedAt, result.preparedAt)
            assertNull(result.completedAt)
            assertTrue(map.stars().isEmpty())
            prepareGoals()
            assertEquals(result.token, goalViews().single().token)
            allowPersonalActions(false)
            try {
                assertTrue(goalViews().isEmpty())
                assertTrue(runCatching { rateGoal(result, null) }.isFailure)
            } finally { allowPersonalActions(true) }
            val live = goalViews().single()
            rateGoal(live, skip)
            val replaced = goalViews().single()
            assertEquals(skip, replaced.report)
            rateGoal(replaced, null)
            assertNull(goalViews().single().report)
            rateGoal(goalViews().single(), used)
            val assessed = goalViews().single()
            assertTrue(runCatching { rateGoal(live, null) }.isFailure)
            changeGoal(assessed, GoalAction.PAUSE)
            assertNull(goalViews().single().report)
            assertTrue(runCatching { rateGoal(assessed, used) }.isFailure)
            changeGoal(goalViews().single(), GoalAction.EDIT, "Learn how a language model predicts the next token")
            val revised = goalViews().single()
            assertNull(revised.report)
            due(revised.fact.id)
            prepareGoals()
            val fresh = goalViews().single()
            assertEquals(GoalStatus.READY, fresh.status)
            assertNotEquals(original.artifact, fresh.artifact)
            assertNull(fresh.report)
            assertTrue(map.stars().isEmpty())
            edit(fresh.fact.id, fresh.fact.revision, "Changed outside this plan")
            assertTrue(runCatching { rateGoal(fresh, used) }.isFailure)
            assertNull(goalViews().single().report)
        }
    }

    @Test fun oneDaySnoozeHidesAttentionAndKeepsTheSameWorkspaceResult() {
        val early = System.currentTimeMillis()
        val hidden = open {
            val item = start()
            assertNull(item.snoozedUntil)
            changeGoal(item, GoalAction.SNOOZE)
            assertTrue(runCatching { changeGoal(item, GoalAction.NEXT) }.isFailure)
            val later = goalViews().single()
            assertTrue(checkNotNull(later.snoozedUntil) in (early + MemoryAgenda.DAY)..(System.currentTimeMillis() + MemoryAgenda.DAY))
            assertEquals(GoalStatus.READY, later.status)
            assertEquals(item.artifact, later.artifact)
            assertEquals(item.due, later.due)
            assertEquals(item.preparedAt, later.preparedAt)
            assertNotNull(later.lesson)
            assertNull(later.report)
            // Snoozing is an attention choice. It must not create another wake to deliver a card.
            assertTrue(checkNotNull(nextGoalDelay()) > 5 * MemoryAgenda.DAY)
            later
        }
        open {
            repeat(2) { prepareGoals() }
            val unchanged = goalViews().single()
            assertEquals(hidden.token, unchanged.token)
            assertEquals(hidden.snoozedUntil, unchanged.snoozedUntil)
            assertEquals(hidden.artifact, unchanged.artifact)
            changeGoal(unchanged, GoalAction.UNSNOOZE)
            val live = goalViews().single()
            assertNull(live.snoozedUntil)
            assertEquals(hidden.artifact, live.artifact)
            changeGoal(live, GoalAction.PAUSE)
            val paused = goalViews().single()
            assertTrue(runCatching { changeGoal(paused, GoalAction.SNOOZE) }.isFailure)
            assertTrue(runCatching { changeGoal(unchanged, GoalAction.UNSNOOZE) }.isFailure)
            assertNull(nextGoalDelay())
            assertTrue(map.stars().isEmpty())
        }
    }
}
