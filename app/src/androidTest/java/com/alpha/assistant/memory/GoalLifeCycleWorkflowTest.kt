package com.alpha.assistant.memory

import android.content.ContentValues
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.memory.MemoryArea.*
import com.alpha.assistant.memory.ResultKind.*
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.Subject
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.TimeZone
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

/**
 * The life of a goal in a real encrypted store. Each call gets its own time, so no test waits.
 * The test takes the place of the provider: it supplies each answer and counts each permitted request.
 */
class GoalLifeCycleWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "cycle-${UUID.randomUUID()}"
    private val name = "$prefix-memory.db"
    private val map = File(context.filesDir, "$prefix-my-map")
    private val zone = TimeZone.getDefault()
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation-a")
    private var current: MemoryRecipient? = account
    private val minute = 60_000L
    private val hour = MemoryAgenda.HOUR
    private val day = MemoryAgenda.DAY
    private val today = LocalDate.now()
    private var now = 0L
    private lateinit var store: MemoryStore

    @Before fun open() {
        store = MemoryStore(context, name)
        // An explicit local time. Two days ago is before each record of this test, so the agreement covers all of them.
        now = at(today, 10)
        for (area in listOf(HEALTH, LEARNING, WORK)) store.agree(area, account, includeSaved = false, now - 2 * day)
        store.connectedAccount = { current }
    }

    @After fun close() {
        store.close()
        TimeZone.setDefault(zone)
        context.deleteDatabase(name)
        context.deleteSharedPreferences("private-settings-$name")
        map.deleteRecursively()
    }

    private fun reopenStore() {
        store.close()
        store = MemoryStore(context, name)
        store.connectedAccount = { current }
    }

    private fun at(date: LocalDate, hour: Int, minute: Int = 0) =
        date.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    private fun fact(text: String, area: MemoryArea = LEARNING, time: Long = now) = store.writeTalk(text, area, time)
    private fun start(text: String, area: MemoryArea = LEARNING, date: LocalDate? = null, areas: Set<MemoryArea> = setOf(area),
        time: Long = now) = store.startGoal(fact(text, area, time), areas, date, null, time)

    private fun goal(goal: AgentGoal, time: Long = now) = store.agentGoals(time).single { it.fact.id == goal.fact.id }
    private fun reserve(time: Long) = runBlocking { store.reserveRun(time) }
    private fun revoke(area: MemoryArea) = store.changeCloudRule(store.cloudRules().version, area, null, CloudRule.device, account)

    private fun result(
        kind: ResultKind = SCREEN, title: String = "Synthetic result", question: String? = null, lesson: String? = null,
        afterDate: String? = null, time: Long = now,
    ) = AgentResult(UUID.randomUUID().toString(), kind, title, "It fits the goal.", emptyList(),
        SCREEN_TREE.takeIf { kind == SCREEN }, """{"note":"","ready":false}""".takeIf { kind == SCREEN }, lesson, question,
        NextStep(NextStep.Kind.ASK, "Did it help?"), afterDate, false, time)

    /** One complete permitted request for this goal. */
    private fun finishRun(goal: AgentGoal, time: Long, result: AgentResult = result(time = time)): AgentGoal {
        val run = checkNotNull(reserve(time)) { "No run is due." }
        assertEquals(goal.fact.id, run.goal.fact.id)
        assertEquals(GoalState.PREPARING, goal(goal, time).state)
        assertTrue(store.markSending(run))
        assertTrue(store.completeRun(run, result, time))
        return goal(goal, time)
    }

    private fun fail(time: Long, failure: RunFailure, sent: Boolean = true, step: RunStep = RunStep.DECIDE) {
        val run = checkNotNull(reserve(time))
        if (sent) assertTrue(store.markSending(run))
        store.failRun(run, failure, step, time)
    }

    private fun assertWaits(waits: Waits, goal: AgentGoal, time: Long) = goal(goal, time).let {
        assertEquals(GoalState.WAITING, it.state)
        assertEquals(waits, it.waits)
    }

    @Test fun newGoalStartsAfterTwoMinutes() {
        val goal = start("Learn Spanish")
        assertEquals(GoalState.ACTIVE, goal.state)
        assertEquals(now + 2 * minute, goal.wakeAt)
        assertNull(reserve(now + 2 * minute - 1))
        assertEquals(1L, store.nextRunDelay(now + 2 * minute - 1))
        val run = checkNotNull(reserve(now + 2 * minute))
        assertEquals(goal.occurrence, run.occurrence)
        assertEquals(account, run.recipient)
        // Another store of this process sees the live run and cannot start a second one.
        MemoryStore(context, name).use { other ->
            other.connectedAccount = { current }
            assertEquals(GoalState.PREPARING, other.agentGoals(now + 3 * minute).single().state)
            assertNull(runBlocking { other.reserveRun(now + 3 * minute) })
        }
    }

    @Test fun silenceIsNotARefusal() {
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(10))
        val first = finishRun(visit, now + hour)
        fact("Sleeps badly after coffee", HEALTH, now + day)
        // The owner can still undo this record. Its transfer waits.
        assertNull(reserve(now + day + minute))
        val second = finishRun(visit, now + day + hour)
        assertEquals(GoalState.READY, second.state)
        assertNotEquals(first.result?.id, second.result?.id)
        // No change, no request, until the morning of the day before.
        assertNull(reserve(at(today.plusDays(9), 7, 59)))
        assertEquals(at(today.plusDays(9), 8), goal(visit, now + 2 * day).wakeAt)
        finishRun(visit, at(today.plusDays(9), 8))
        assertNull(reserve(at(today.plusDays(10), 23)))
        assertEquals(GoalState.READY, goal(visit, at(today.plusDays(10), 23)).state)
        assertEquals(GoalState.NEXT, goal(visit, at(today.plusDays(11), 9)).state)
    }

    @Test fun noGoalEndsAlone() {
        val plain = start("Learn Spanish")
        val ready = finishRun(plain, now + hour)
        assertEquals(GoalState.READY, ready.state)
        assertFalse(ready.opened)
        fact("Started a course", LEARNING, now + day)
        assertEquals(GoalState.READY, goal(plain, now + 400 * day).state)
        assertNull(reserve(now + 400 * day))
        assertNull(store.nextRunDelay(now + 400 * day))
    }

    @Test fun openedResultGivesTheNextStepAndRunsOnlyAfterAChange() {
        val plain = start("Learn Spanish")
        val ready = finishRun(plain, now + hour)
        val id = checkNotNull(ready.result).id
        assertTrue(runCatching { store.openResult(plain.fact.id, "another result", now + hour) }.isFailure)
        val opened = store.openResult(plain.fact.id, id, now + 2 * hour)
        assertEquals(GoalState.NEXT, opened.state)
        assertTrue(opened.opened)
        assertNull(reserve(now + 40 * day))
        fact("Started a course", LEARNING, now + 2 * hour)
        assertNull(reserve(at(today.plusDays(1), 7, 59)))
        assertEquals(at(today.plusDays(1), 8), goal(plain, now + 3 * hour).wakeAt)
        val next = finishRun(plain, at(today.plusDays(1), 8))
        assertEquals(GoalState.READY, next.state)
        assertNotEquals(id, next.result?.id)
    }

    @Test fun usedScreenKeepsTheInputOfTheOwner() {
        val plain = start("Keep a journal", HEALTH)
        val id = checkNotNull(finishRun(plain, now + hour).result).id
        val goal = plain.fact.id
        assertTrue(runCatching { store.useResult(goal, id, "unknown", "text", now + 2 * hour) }.isFailure)
        assertTrue(runCatching { store.useResult(goal, id, "ready", "text", now + 2 * hour) }.isFailure)
        store.useResult(goal, id, "note", "Slept seven hours", now + 2 * hour)
        store.useResult(goal, id, "ready", true, now + 2 * hour)
        reopenStore()
        val used = goal(plain, now + 2 * hour)
        assertEquals(GoalState.NEXT, used.state)
        val state = JSONObject(checkNotNull(used.result?.state))
        assertEquals("Slept seven hours", state.getString("note"))
        assertTrue(state.getBoolean("ready"))
        // The entry of the owner is new input. A new result does not delete it.
        val morning = at(today.plusDays(1), 8)
        assertNull(reserve(morning - 1))
        finishRun(plain, morning)
        assertEquals(used.result, store.pastResults(goal).single())
        assertNull(reserve(morning + 30 * day))
    }

    @Test fun passedDateAsksAndWaitsForTheAnswer() {
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(1))
        finishRun(visit, now + hour, result(afterDate = "How was the visit?"))
        val after = at(today.plusDays(2), 9)
        val passed = goal(visit, after)
        assertEquals(GoalState.NEXT, passed.state)
        assertEquals("How was the visit?", passed.result?.afterDate)
        fact("A new record", HEALTH, after)
        assertNull(reserve(after + day))
        assertNull(store.nextRunDelay(after + day))
        val answered = store.answerGoal(visit.fact.id, "It went well. The next one is in spring.", after + day)
        assertEquals(after + day, answered.wakeAt)
        val run = checkNotNull(reserve(after + day))
        assertEquals("How was the visit?" to "It went well. The next one is in spring.", run.notes.single().run { about to text })
    }

    @Test fun passedDateBeforeTheFirstRunStillAsks() {
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(1))
        val after = at(today.plusDays(3), 9)
        assertEquals(GoalState.NEXT, goal(visit, after).state)
        assertNull(goal(visit, after).result)
        assertNull(reserve(after))
        // A new date is also an answer.
        val moved = store.changeGoal(visit.fact.id, null, today.plusDays(20), LocalTime.of(9, 30), null, after)
        assertEquals(GoalState.ACTIVE, moved.state)
        assertEquals(LocalTime.of(9, 30), moved.time)
        finishRun(visit, after + 2 * minute)
    }

    @Test fun questionWaitsForTheAnswerAndAppearsOneTime() {
        val plain = start("Learn Spanish")
        val asked = finishRun(plain, now + hour, result(QUESTION, question = "What is your level?"))
        assertWaits(Waits.ANSWER, plain, now + hour)
        fact("Started a course", LEARNING, now + 2 * hour)
        assertNull(reserve(now + 30 * day))
        val answered = store.answerGoal(plain.fact.id, "Beginner", now + 3 * hour)
        assertNotEquals(asked.occurrence, answered.occurrence)
        assertNull(answered.result)
        val run = checkNotNull(reserve(now + 3 * hour))
        assertEquals(listOf("What is your level?" to "Beginner"), run.notes.map { it.about to it.text })
        assertTrue(store.markSending(run))
        assertTrue(store.completeRun(run, result(QUESTION, question = "What is your level?"), now + 3 * hour))
        val again = goal(plain, now + 3 * hour)
        assertNull(again.result)
        assertNull(again.waits)
    }

    @Test fun aQuestionDoesNotRemoveTheScreenOfTheOwner() {
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(10))
        val brief = checkNotNull(finishRun(visit, now + hour).result)
        finishRun(visit, at(today.plusDays(9), 8), result(QUESTION, question = "Which medicines do you take?"))
        assertWaits(Waits.ANSWER, visit, at(today.plusDays(9), 8))
        assertEquals(brief, store.pastResults(visit.fact.id).single())
    }

    @Test fun notNeededClosesTheResultAndInformsTheNextRun() {
        val plain = start("Learn Spanish")
        val id = checkNotNull(finishRun(plain, now + hour, result(title = "A word list")).result).id
        val closed = store.closeResult(plain.fact.id, id, now + 2 * hour)
        assertEquals(GoalState.NEXT, closed.state)
        assertNull(closed.result)
        assertNull(reserve(at(today.plusDays(1), 7)))
        val run = checkNotNull(reserve(at(today.plusDays(1), 8)))
        assertEquals("A word list", run.notes.single().about)
        assertEquals(GoalNote.Kind.CLOSED, run.notes.single().kind)
    }

    @Test fun noResultMakesNoSecondRequestForTheSameInput() {
        val plain = start("Learn Spanish")
        val quiet = finishRun(plain, now + hour, result(NONE))
        assertEquals(GoalState.ACTIVE, quiet.state)
        assertNull(quiet.result)
        assertNull(reserve(now + 30 * day))
        fact("Started a course", LEARNING, now + 30 * day)
        finishRun(plain, now + 31 * day)
        // A goal with a date keeps its earlier result.
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(60), time = now + 31 * day)
        val ready = finishRun(visit, now + 32 * day)
        fact("Sleeps badly after coffee", HEALTH, now + 33 * day)
        assertEquals(ready.result, finishRun(visit, now + 34 * day, result(NONE)).result)
    }

    @Test fun lessonProgressEndsInTheNextStep() {
        val plain = start("Understand language models")
        val ready = finishRun(plain, now + hour, result(LESSON, lesson = "bundle:ai.next_token"))
        val id = checkNotNull(ready.result).id
        val lesson = checkNotNull(ready.lesson)
        assertEquals("en", lesson.plan.language)
        assertEquals(0, lesson.cursor)
        var time = now + 2 * hour
        var goal = ready
        fun step(action: GoalAction, value: String = "") { goal = store.lessonStep(plain.fact.id, id, action, value, ++time) }
        for ((index, page) in lesson.plan.steps.withIndex()) {
            assertEquals(index, goal.lesson?.cursor)
            if (page.question != null) {
                assertTrue(runCatching { step(GoalAction.NEXT) }.isFailure)
                step(GoalAction.ANSWER, page.choices.first { it != page.answer })
                assertEquals(page.hint, goal.lesson?.feedback)
                reopenStore()
                step(GoalAction.ANSWER, checkNotNull(page.answer))
                assertTrue(checkNotNull(goal.lesson).correct)
            }
            step(GoalAction.NEXT)
        }
        assertTrue(checkNotNull(goal.lesson).done)
        assertEquals(GoalState.NEXT, goal.state)
        assertTrue(runCatching { step(GoalAction.NEXT) }.isFailure)
        val run = checkNotNull(reserve(at(today.plusDays(1), 8)))
        val note = run.notes.single()
        assertEquals(GoalNote.Kind.LESSON, note.kind)
        // The end of a lesson says nothing about its knowledge, so each wrong answer goes with it.
        val missed = lesson.plan.steps.filter { it.question != null }
        assertTrue(missed.isNotEmpty())
        for (page in missed) assertTrue(note.text, checkNotNull(page.question) in note.text && page.choices.first { it != page.answer } in note.text)
    }

    @Test fun endedMapLessonGivesTheNextStep() {
        val plain = start("Understand the seasons")
        finishRun(plain, now + hour, result(LESSON, lesson = "store:earth.seasons"))
        store.lessonEnded("store:another", now + 2 * hour)
        assertEquals(GoalState.READY, goal(plain, now + 2 * hour).state)
        store.lessonEnded("store:earth.seasons", now + 2 * hour)
        store.lessonEnded("store:earth.seasons", now + 3 * hour)
        assertEquals(GoalState.NEXT, goal(plain, now + 3 * hour).state)
        assertEquals(1, checkNotNull(reserve(at(today.plusDays(1), 8))).notes.size)
    }

    /** One saved result with parts of another kind would stop the reading of each goal. */
    @Test fun aResultWithPartsOfAnotherKindIsRefused() {
        val plain = start("Learn Spanish")
        val time = now + hour
        val run = checkNotNull(reserve(time))
        assertTrue(store.markSending(run))
        val mixed = listOf(result(lesson = "bundle:ai.next_token"), result(question = "Which level?"),
            result(QUESTION, question = "Which level?", lesson = "bundle:ai.next_token"),
            result(LESSON, lesson = "bundle:ai.next_token").copy(ui = SCREEN_TREE))
        for (result in mixed) {
            assertTrue(runCatching { store.completeRun(run, result, time) }.exceptionOrNull() is IllegalArgumentException)
            assertEquals(GoalState.PREPARING, goal(plain, time).state)
        }
        store.failRun(run, RunFailure.INVALID, null, time)
        store.lessonEnded("bundle:ai.next_token", time)
        assertEquals("INVALID", store.runRecords().single().outcome)
        store.finishGoal(plain.fact.id, time)
    }

    @Test fun invalidAnswerGetsOneMoreAttempt() {
        val plain = start("Learn Spanish")
        val time = now + hour
        fail(time, RunFailure.INVALID)
        val retry = goal(plain, time)
        assertNotEquals(plain.occurrence, retry.occurrence)
        assertEquals(time + 30 * minute, retry.wakeAt)
        assertNull(reserve(time + 30 * minute - 1))
        fail(time + 30 * minute, RunFailure.INVALID)
        assertWaits(Waits.RETRY, plain, time + 30 * minute)
        assertNull(reserve(now + 30 * day))
        assertEquals(2, store.runRecords().size)
        // A tap starts a new occurrence.
        store.resumeGoal(plain.fact.id, now + 30 * day)
        finishRun(plain, now + 30 * day)
    }

    /** A new fact and the day before the date start each other goal. After a stop, only the person does. */
    @Test fun aStoppedGoalWaitsForThePerson() {
        val visit = start("Prepare for a checkup", HEALTH, today.plusDays(10))
        val time = now + hour
        val run = checkNotNull(reserve(time))
        assertTrue(store.markSending(run))
        assertTrue(store.stopRun(visit.fact.id, time))
        assertEquals(RunFailure.STOPPED, goal(visit, time).fault?.kind)
        assertWaits(Waits.RETRY, visit, time)
        fact("Sleeps badly after coffee", HEALTH, time)
        assertNull(store.nextRunDelay(time + day))
        val eve = at(today.plusDays(9), 9)
        assertNull(store.nextRunDelay(eve))
        assertNull(reserve(eve))
        // The end of a pause is not the word to repeat.
        store.pauseGoal(visit.fact.id, eve)
        store.resumeGoal(visit.fact.id, eve)
        assertNull(store.nextRunDelay(eve))
        assertWaits(Waits.RETRY, visit, eve)
        store.resumeGoal(visit.fact.id, eve)
        assertEquals(0L, store.nextRunDelay(eve))
        assertNull(goal(visit, eve).fault)
        // New words about the goal also start it.
        assertTrue(store.markSending(checkNotNull(reserve(eve))))
        assertTrue(store.stopRun(visit.fact.id, eve))
        store.changeGoal(visit.fact.id, "Prepare for the checkup in spring", null, null, null, eve)
        finishRun(visit, eve + 2 * minute)
    }

    @Test fun aFailureKeepsItsKindAndStepAfterReopen() {
        val plain = start("Learn Spanish")
        val time = now + hour
        fail(time, RunFailure.UNKNOWN, step = RunStep.BUILD)
        reopenStore()
        assertEquals(RunFault(RunFailure.UNKNOWN, RunStep.BUILD), goal(plain, time).fault)
        store.resumeGoal(plain.fact.id, time)
        assertNull(finishRun(plain, time).fault)
    }

    @Test fun aFailureOfAnOlderVersionStaysReadable() {
        val plain = start("Learn Spanish")
        val time = now + hour
        fail(time, RunFailure.UNKNOWN, step = RunStep.BUILD)
        store.transaction {
            val label = "agent-goal:${plain.fact.id}"
            val state = db.rawQuery("SELECT payload FROM memory_agent_goals WHERE id=?", arrayOf(plain.fact.id)).use {
                check(it.moveToFirst())
                JSONObject(keys.open(label, it.getBlob(0)).decodeToString())
            }
            for (key in listOf("kind", "step")) assertNotNull(state.getJSONObject("failure").remove(key))
            db.update("memory_agent_goals", ContentValues().apply { put("payload", keys.seal(label, state.toString().toByteArray())) },
                "id=?", arrayOf(plain.fact.id))
        }
        assertNull(goal(plain, time).fault)
        assertWaits(Waits.RETRY, plain, time)
        reopenStore()
        assertNull(goal(plain, time).fault)
        store.resumeGoal(plain.fact.id, time)
        finishRun(plain, time)
    }

    @Test fun lostAgreementPausesAndANewOneContinues() {
        val plain = start("Learn Spanish")
        val time = now + hour
        fun lost() = goal(plain, time).let {
            assertEquals(GoalState.PAUSED, it.state)
            assertFalse(it.pausedByUser)
            assertNull(it.wakeAt)
            assertNull(reserve(time))
            assertNull(store.nextRunDelay(time))
        }
        for (other in listOf(account.copy(generation = "synthetic-generation-b"), null)) {
            current = other
            lost()
        }
        store.agree(LEARNING, account.copy(generation = "synthetic-generation-b"), includeSaved = false, time)
        current = account.copy(generation = "synthetic-generation-b")
        assertEquals(GoalState.ACTIVE, goal(plain, time).state)
        current = account
        lost()
        store.agree(LEARNING, account, includeSaved = false, time)
        revoke(LEARNING)
        lost()
        store.agree(LEARNING, account, includeSaved = false, time)
        store.setGoalsEnabled(false)
        lost()
        store.setGoalsEnabled(true)
        // The record of the goal itself can also stay on the phone.
        store.changeCloudRule(store.cloudRules().version, LEARNING, plain.fact, CloudRule.device, account)
        lost()
        store.changeCloudRule(store.cloudRules().version, LEARNING, plain.fact, null, account)
        finishRun(plain, time)
    }

    @Test fun ownerPausesFinishesAndReopens() {
        val plain = start("Learn Spanish")
        val time = now + hour
        val run = checkNotNull(reserve(time))
        assertTrue(store.markSending(run))
        store.pauseGoal(plain.fact.id, time)
        assertTrue(goal(plain, time).run { state == GoalState.PAUSED && pausedByUser })
        assertFalse(store.completeRun(run, result(), time))
        assertNull(reserve(time + 30 * day))
        store.resumeGoal(plain.fact.id, time + day)
        val ready = finishRun(plain, time + day)
        store.pauseGoal(plain.fact.id, time + day)
        store.resumeGoal(plain.fact.id, time + day)
        // A pause does not replace a result that waits.
        assertEquals(ready.result, goal(plain, time + day).result)
        assertNull(reserve(time + 2 * day))
        store.finishGoal(plain.fact.id, time + 2 * day)
        fact("Started a course", LEARNING, time + 2 * day)
        assertEquals(GoalState.FINISHED, goal(plain, time + 9 * day).state)
        assertNull(reserve(time + 9 * day))
        for (change in listOf<() -> Unit>({ store.pauseGoal(plain.fact.id, time) }, { store.resumeGoal(plain.fact.id, time) },
            { store.answerGoal(plain.fact.id, "Words", time) })) assertTrue(runCatching(change).isFailure)
        store.reopenGoal(plain.fact.id, time + 9 * day)
        assertEquals(GoalState.READY, goal(plain, time + 9 * day).state)
    }

    @Test fun lostNetworkGetsThreeAttempts() {
        val plain = start("Learn Spanish")
        var time = now + hour
        repeat(2) {
            fail(time, RunFailure.NOT_SENT, sent = false)
            assertWaits(Waits.NETWORK, plain, time)
            time = checkNotNull(goal(plain, time).wakeAt)
        }
        fail(time, RunFailure.NOT_SENT, sent = true)
        assertWaits(Waits.RETRY, plain, time)
        assertNull(reserve(time + 30 * day))
        // A changed record is a new signal.
        fact("Started a course", LEARNING, time + 30 * day)
        finishRun(plain, time + 31 * day)
    }

    @Test fun lostConnectionNeverSendsTheSameOccurrenceAgain() {
        val plain = start("Learn Spanish")
        val time = now + hour
        val run = checkNotNull(reserve(time))
        assertTrue(store.markSending(run))
        assertFalse(store.markSending(run))
        store.failRun(run, RunFailure.UNKNOWN, null, time)
        assertWaits(Waits.RETRY, plain, time)
        assertFalse(store.markSending(run))
        assertFalse(store.completeRun(run, result(), time))
        assertNull(reserve(time + 30 * day))
        store.resumeGoal(plain.fact.id, time + 30 * day)
        assertNotEquals(run.occurrence, checkNotNull(reserve(time + 30 * day)).occurrence)
    }

    @Test fun processStopAfterAPossibleTransfer() {
        val plain = start("Learn Spanish")
        val time = now + hour
        val run = checkNotNull(reserve(time))
        assertTrue(store.markSending(run))
        reopenStore()
        assertEquals(Waits.RETRY, goal(plain, time).waits)
        assertEquals("Nobody knows the step of a lost process.", RunFault(RunFailure.UNKNOWN, null), goal(plain, time).fault)
        assertNull(reserve(time + day))
        assertFalse(store.markSending(run))
        assertFalse(store.completeRun(run, result(), time))
        assertEquals("UNKNOWN", store.runRecords().single().outcome)
        // The morning before a date is a new signal.
        store.changeGoal(plain.fact.id, null, today.plusDays(5), null, null, time + day)
        assertNotEquals(run.occurrence, checkNotNull(reserve(time + day + 2 * minute)).occurrence)
    }

    @Test fun processStopBeforeTheTransferStartsAgain() {
        val plain = start("Learn Spanish")
        val time = now + hour
        val run = checkNotNull(reserve(time))
        reopenStore()
        assertFalse(store.markSending(run))
        assertEquals(GoalState.ACTIVE, goal(plain, time).state)
        finishRun(plain, time)
        assertEquals(1, store.runRecords().size)
    }

    @Test fun changeDuringTheRequestDiscardsTheAnswer() {
        val plain = start("Learn Spanish")
        var time = now + hour
        val changes = listOf<(Long) -> Unit>(
            { fact("Started a course", LEARNING, it) },
            { store.agree(ME, account, includeSaved = false, it) },
            { store.changeGoal(plain.fact.id, "Learn Portuguese", null, null, null, it) },
            { current = account.copy(generation = "synthetic-generation-b") },
            { revoke(LEARNING) },
        )
        for ((index, change) in changes.withIndex()) {
            val run = checkNotNull(reserve(time))
            assertTrue(store.markSending(run))
            change(time)
            assertFalse("change $index", store.completeRun(run, result(), time))
            assertFalse(store.completeRun(run, result(), time))
            assertNull(goal(plain, time).result)
            // The same change also stops a run that was not sent.
            current = account
            store.agree(LEARNING, account, includeSaved = false, now - 2 * day)
            time += hour
        }
        val run = checkNotNull(reserve(time))
        fact("Reads a grammar book", LEARNING, time)
        assertFalse(store.markSending(run))
        assertEquals("Learn Portuguese", goal(plain, time).fact.text)
        finishRun(plain, time + hour)
        assertEquals(changes.size + 1, store.runRecords().size)
    }

    @Test fun limit_twentyOneGoals_twentyRuns_datedFirst() {
        val late = now + 3 * hour
        val plain = List(19) { start("Learn the subject number $it", time = now + it * minute) }
        val far = start("Prepare the later talk", WORK, today.plusDays(9), time = now + 30 * minute)
        val near = start("Prepare the first talk", WORK, today.plusDays(5), time = now + 40 * minute)
        val order = List(20) {
            val run = checkNotNull(reserve(late))
            assertTrue(store.markSending(run))
            // An unknown outcome also counts.
            if (it % 2 == 0) assertTrue(store.completeRun(run, result(), late)) else store.failRun(run, RunFailure.UNKNOWN, null, late)
            run.goal.fact.id
        }
        assertEquals(listOf(near, far).map { it.fact.id } + plain.take(18).map { it.fact.id }, order)
        assertNull(reserve(late))
        val last = goal(plain.last(), late)
        assertEquals(GoalState.WAITING to Waits.LIMIT, last.state to last.waits)
        val midnight = at(today.plusDays(1), 0)
        assertEquals(midnight, last.wakeAt)
        assertEquals(midnight - late, store.nextRunDelay(late))
        assertEquals(20, store.runRecords().size)
        finishRun(plain.last(), midnight)
    }

    @Test fun secondAreaWithoutAgreement_isNotRead() {
        store.agree(ME, account, includeSaved = false, now - 2 * day)
        revoke(ME)
        val eats = fact("Does not eat fish", ME)
        val sleeps = fact("Sleeps badly after coffee", HEALTH)
        val goal = start("Plan the meals", HEALTH, areas = setOf(HEALTH, ME))
        assertEquals(setOf(HEALTH, ME), goal.areas)
        val run = checkNotNull(reserve(now + hour))
        assertEquals(listOf(sleeps), run.facts)
        assertTrue(store.markSending(run))
        assertTrue(store.completeRun(run, result(), now + hour))
        val record = store.runRecords().single()
        assertEquals(setOf(HEALTH) to 1, record.areas to record.facts)
        assertEquals(now + hour, record.at)
        assertEquals("SCREEN", record.outcome)
        store.openResult(goal.fact.id, checkNotNull(goal(goal, now + hour).result).id, now + hour)
        store.agree(ME, account, includeSaved = false, now - 2 * day)
        assertEquals(setOf(sleeps, eats), checkNotNull(reserve(at(today.plusDays(1), 9))).facts.toSet())
    }

    @Test fun factsAreLimitedAndRanked() {
        val own = List(20) { fact("The office printer has the inventory number ${100 + it}", WORK) }
        val other = List(10) { fact("Studied the poem number ${200 + it}", LEARNING) }
        val subject = fact("The harbor project uses two reviews before each release", WORK)
        val related = fact("Completed a course about harbor project releases", LEARNING)
        List(20) { fact("The office chair has the inventory number ${300 + it}", WORK) }
        List(10) { fact("Read the story number ${400 + it}", LEARNING) }
        val goal = start("Prepare the harbor project release", WORK, areas = setOf(WORK, LEARNING))
        val facts = checkNotNull(reserve(now + hour)).facts
        assertEquals(12, facts.count { it.details.area == WORK })
        assertEquals(6, facts.count { it.details.area == LEARNING })
        assertEquals(subject, facts.first { it.details.area == WORK })
        assertEquals(related, facts.first { it.details.area == LEARNING })
        assertFalse(facts.any { it.id == goal.fact.id })
        assertTrue(own.size + other.size > facts.size)
    }

    @Test fun undoInTwoMinutes_leavesNothing() {
        val goal = start("Learn Spanish")
        store.delete(goal.fact.id, goal.fact.revision)
        assertTrue(store.agentGoals(now).isEmpty())
        assertNull(reserve(now + hour))
        assertNull(store.nextRunDelay(now))
        assertTrue(store.runRecords().isEmpty())
        // Undo during a request: the answer has no goal.
        val sent = start("Learn Portuguese")
        val run = checkNotNull(reserve(now + hour))
        assertTrue(store.markSending(run))
        store.delete(sent.fact.id, sent.fact.revision)
        assertFalse(store.completeRun(run, result(), now + hour))
        store.failRun(run, RunFailure.UNKNOWN, null, now + hour)
        assertTrue(store.agentGoals(now + hour).isEmpty())
        assertEquals(1, store.runRecords().size)
    }

    @Test fun clockAndZoneChange_keepsTheLocalDate() {
        TimeZone.setDefault(TimeZone.getTimeZone("Europe/Moscow"))
        val date = today.plusDays(5)
        val goal = start("Prepare for a checkup", HEALTH, date)
        finishRun(goal, now + hour)
        for (id in listOf("Asia/Tokyo", "America/Los_Angeles", "Europe/Moscow")) {
            TimeZone.setDefault(TimeZone.getTimeZone(id))
            reopenStore()
            val seen = goal(goal, now + 2 * hour)
            assertEquals(id, date, seen.day)
            assertEquals(id, at(date.minusDays(1), 8), seen.wakeAt)
            assertEquals(GoalState.READY, goal(goal, at(date, 23)).state)
            assertEquals(GoalState.NEXT, goal(goal, at(date.plusDays(1), 0)).state)
        }
        // A clock that goes back does not repeat the morning run.
        val morning = at(date.minusDays(1), 8)
        finishRun(goal, morning)
        assertNull(reserve(morning - day))
        assertNull(reserve(morning + hour))
    }

    @Test fun lessChangesOnlyTheNotices() {
        val goal = start("Learn Spanish")
        val less = store.changeGoal(goal.fact.id, null, null, null, true, now)
        assertTrue(less.less)
        assertEquals(goal.wakeAt to goal.occurrence, less.wakeAt to less.occurrence)
        assertTrue(runCatching { store.startGoal(goal.fact, setOf(LEARNING), null, null, now) }.isFailure)
        val file = store.capture("a.txt", "text/plain", "Synthetic file".toByteArray(), MemoryAccess(areas = setOf(WORK)))
        assertTrue(runCatching { store.startGoal(file, setOf(WORK), null, null, now) }.isFailure)
        store.allowPersonalActions(false)
        assertTrue(store.agentGoals(now).isEmpty())
        assertTrue(runCatching { store.finishGoal(goal.fact.id, now) }.isFailure)
        assertNull(reserve(now + hour))
    }

    private fun old(text: String, kind: GoalCapability, date: LocalDate? = null): GoalView {
        store.saveGoal(text, kind, date)
        store.setGoalDue(store.goalViews().single { it.fact.text == text }.fact.id)
        store.prepareGoals()
        return view(text)
    }

    private fun view(text: String) = store.goalViews().single { it.fact.text == text }

    /** Moves the saved date of an old goal into the past, because its ledger reads the clock of the phone. */
    private fun passDate(view: GoalView, days: Long) = store.transaction {
        val label = "goal:${view.fact.id}"
        val state = db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(view.fact.id)).use {
            check(it.moveToFirst())
            JSONObject(keys.open(label, it.getBlob(0)).decodeToString())
        }
        state.put("day", LocalDate.parse(state.getString("day")).minusDays(days).toString())
        for (field in listOf("due", "expires")) if (state.has(field)) state.put(field, state.getLong(field) - days * day)
        db.update("memory_goals", ContentValues().apply {
            put("payload", keys.seal(label, state.toString().toByteArray()))
        }, "id=?", arrayOf(view.fact.id))
    }

    @Test fun adoptedGoal_hasOneCardAndKeepsTheOldResult() {
        val old = old("Weekend trip. Pack scarf", GoalCapability.TRIP, today.plusDays(4))
        assertEquals(GoalStatus.READY, old.status)
        assertTrue(runCatching { store.adoptGoal(old.copy(token = "old"), now) }.isFailure)
        store.agree(LIFE, account, includeSaved = false, now)
        val goal = store.adoptGoal(old, now)
        assertEquals(old.fact, goal.fact)
        assertEquals(old.day, goal.day)
        assertEquals(setOf(LIFE), goal.areas)
        assertTrue(store.goalViews().isEmpty())
        assertTrue(runCatching { store.adoptGoal(old, now) }.isFailure)
        // The old generator and the old controls do not touch the row again.
        store.prepareGoals()
        assertNull(store.nextGoalDelay())
        assertTrue(runCatching { store.changeGoal(old, GoalAction.STOP) }.isFailure)
        // The tap permits this one record. No other saved record goes with it.
        val run = checkNotNull(reserve(now + 2 * minute))
        assertEquals(old.fact, run.goal.fact)
        assertTrue(run.facts.isEmpty())
        assertTrue(store.markSending(run))
        assertTrue(store.completeRun(run, result(), now + 2 * minute))
        store.changeGoal(goal.fact.id, "Weekend trip to the lake", null, null, null, now + hour)
        reopenStore()
        assertEquals(1, store.agentGoals(now + hour).size)
        val previous = checkNotNull(store.previousResult(goal.fact.id))
        assertEquals(old.artifact, previous.artifact)
        assertEquals(old.task?.items?.map { it.label }, previous.task?.items?.map { it.label })
        store.delete(goal.fact.id, goal(goal, now + hour).fact.revision)
        assertTrue(store.agentGoals(now + hour).isEmpty())
        assertTrue(store.goalViews().isEmpty())
        assertNull(store.previousResult(goal.fact.id))
    }

    @Test fun aWeeklyReviewDoesNotReadTheOldRowOfAnAdoptedGoal() {
        val trip = old("Weekend trip. Pack scarf", GoalCapability.TRIP, today.plusDays(4))
        store.saveGoal("Look back at the week", GoalCapability.WEEKLY, selection = setOf(WeekLink(trip.fact.id, trip.fact.revision)))
        val review = view("Look back at the week")
        store.changeGoal(trip, GoalAction.TOGGLE_ITEM, checkNotNull(trip.task).items.first().label)
        store.setGoalDue(review.fact.id)
        store.prepareGoals()
        assertEquals(1, checkNotNull(view(review.fact.text).week).entries.size)
        store.adoptGoal(view(trip.fact.text), now)
        store.prepareGoals()
        val held = view(review.fact.text)
        assertNull(held.week)
        assertEquals(GoalStatus.BLOCKED, held.status)
    }

    @Test fun lateLessonGoalIsPreparedAndAnUnfinishedResultStaysOpen() {
        store.saveGoal("Understand language models")
        store.setGoalDue(store.goalViews().single().fact.id, late = 30 * day)
        assertEquals(GoalStatus.PENDING, store.goalViews().single().status)
        store.prepareGoals()
        val ready = store.goalViews().single()
        assertEquals(GoalStatus.READY, ready.status)
        val step = checkNotNull(ready.lesson).steps.first()
        store.changeGoal(ready, if (step.question == null) GoalAction.NEXT else GoalAction.ANSWER, step.answer.orEmpty())
        store.setGoalDue(ready.fact.id, late = 30 * day, expiry = true)
        reopenStore()
        repeat(2) { store.prepareGoals() }
        val open = store.goalViews().single()
        assertEquals(GoalStatus.READY to ready.artifact, open.status to open.artifact)
        assertEquals(GoalState.READY, open.shown(System.currentTimeMillis()))
        assertNotNull(open.preparedAt)
        assertNull(store.nextGoalDelay())
        store.changeGoal(open, GoalAction.SNOOZE)
        assertNotNull(store.goalViews().single().snoozedUntil)
    }

    @Test fun oldGoalAfterItsDateShowsTheNextStep() {
        val rows = listOf("Prepare for a synthetic visit" to GoalCapability.VISIT, "Send the synthetic plan" to GoalCapability.PROMISE,
            "Check the synthetic renewal" to GoalCapability.BILL, "Weekend trip. Pack scarf" to GoalCapability.TRIP)
        for ((text, kind) in rows) {
            val ready = old(text, kind, today)
            assertEquals(GoalStatus.READY, ready.status)
            store.saveGoal("$text again", kind, today)
            for (row in listOf(ready, view("$text again"))) passDate(row, 1)
        }
        val tokens = store.goalViews().associate { it.fact.id to it.token }
        repeat(2) { store.prepareGoals() }
        assertNull(store.nextGoalDelay())
        val time = System.currentTimeMillis()
        assertEquals(8, store.goalViews().size)
        for (view in store.goalViews()) {
            assertEquals(view.fact.text, GoalState.NEXT, view.shown(time))
            assertEquals(tokens[view.fact.id], view.token)
        }
        // The prepared list and its controls stay open. Only the owner ends the goal.
        val trip = view(rows.last().first)
        val item = checkNotNull(trip.task).items.first()
        store.changeGoal(trip, GoalAction.TOGGLE_ITEM, item.label)
        assertTrue(checkNotNull(view(trip.fact.text).task).items.first().checked)
        store.changeGoal(view(trip.fact.text), GoalAction.RESOLVE)
        assertEquals(GoalState.FINISHED, view(trip.fact.text).shown(time))
    }

    @Test fun lessonFinishedElsewhereGivesTheNextStep() {
        val text = "Understand language models"
        store.saveGoal(text)
        store.saveGoal("Study language models again")
        store.goalViews().forEach { store.setGoalDue(it.fact.id) }
        store.prepareGoals()
        val time = System.currentTimeMillis()
        // The second goal asks for the same lesson. It waits and does not disappear.
        val views = store.goalViews()
        assertEquals(1, views.count { it.shown(time) == GoalState.READY })
        assertEquals(1, views.count { it.shown(time) == GoalState.WAITING })
        val ready = views.first { it.lesson != null }
        val subject = checkNotNull(ready.lesson).subject
        MyMap(map).star(Subject(subject, "ai", "Public lesson", "", null, emptyList(), true, null))
        val learned = view(ready.fact.text)
        assertEquals(GoalState.NEXT, learned.shown(time))
        assertNull(learned.artifact)
        assertFalse(learned.canResume)
        val token = learned.token
        repeat(2) { store.prepareGoals() }
        assertEquals(token, view(ready.fact.text).token)
        assertNull(store.nextGoalDelay())
    }

    private companion object {
        const val SCREEN_TREE = """{"type":"column","children":[
            {"type":"input","text":"Note","bind":"note","action":"note","maxLength":200},
            {"type":"checkbox","text":"Ready","bind":"ready","action":"ready"}]}"""
    }
}
