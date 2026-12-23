package com.alpha.assistant.memory

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.app.job.JobWorkItem
import android.content.Context
import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.voice.Listener
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/**
 * The taps of the owner and the planners of the background work, at the same time, on the real store with the name of the owner. Only this name
 * makes a plan. Its files have another prefix here, and the scheduler is a test object, so the profile and the jobs of the phone stay as they are.
 */
class LockOrderWorkflowTest {
    private val base = InstrumentationRegistry.getInstrumentation().targetContext
    private val tag = "locks-${UUID.randomUUID()}"
    /** Runs in each cancellation of a job, so inside a plan. */
    @Volatile private var planning: () -> Unit = {}
    private val scheduler = object : JobScheduler() {
        override fun forNamespace(namespace: String) = this
        override fun schedule(job: JobInfo) = RESULT_SUCCESS
        override fun enqueue(job: JobInfo, work: JobWorkItem) = RESULT_SUCCESS
        override fun cancel(jobId: Int) = planning()
        override fun cancelAll() = planning()
        override fun getAllPendingJobs() = emptyList<JobInfo>()
        override fun getPendingJob(jobId: Int): JobInfo? = null
    }
    private val context = object : ContextWrapper(base) {
        override fun getApplicationContext() = this
        override fun getDatabasePath(name: String) = base.getDatabasePath("$tag-$name")
        override fun getSharedPreferences(name: String, mode: Int) = base.getSharedPreferences("$tag-$name", mode)
        override fun getSystemService(name: String): Any? = if (name == Context.JOB_SCHEDULER_SERVICE) scheduler else super.getSystemService(name)
    }
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation")
    private val store = MemoryStore(context).also { it.connectedAccount = { account } }

    @After fun remove() {
        planning = {}
        // A thread that waits for ever also keeps the store lock, and then a close waits for ever.
        thread(isDaemon = true) { store.close() }.join(5_000)
        base.deleteDatabase("$tag-alpha-memory.db")
        base.deleteSharedPreferences("$tag-private-settings-alpha-memory.db")
    }

    private fun side(work: () -> Unit) = thread(isDaemon = true, block = work)

    /** A goal from the talk that waits for the agreement of its area. */
    private fun question(text: String, area: MemoryArea): SuggestionEntry {
        val item = TalkItem(ItemKind.GOAL, area, text, text, "turn", null, null, null, true, null, false, emptySet())
        val turn = TalkTurn("turn", text, false, Listener.ADULT, false)
        return (runBlocking { store.admit(item, turn, "chat", account, System.currentTimeMillis()) } as Admission.Ask).card
    }

    @Test fun theTapOnAnAgreementDoesNotWaitForAPlanThatWaitsForIt() {
        val card = question("Paint the fence", MemoryArea.LIFE)
        store.setGoalsEnabled(false)
        val planned = CountDownLatch(1)
        val answered = CountDownLatch(1)
        planning = {
            planning = {}
            planned.countDown()
            // The plan holds its lock while the tap comes.
            answered.await(2, TimeUnit.SECONDS)
        }
        val plan = side { MemoryJobs.reschedule(store) }
        assertTrue(planned.await(10, TimeUnit.SECONDS))
        val tap = side {
            runBlocking { store.answer(card, CardChoice.Allow(setOf(MemoryArea.LIFE), false), account, System.currentTimeMillis()) }
            answered.countDown()
        }
        for (thread in listOf(plan, tap)) { thread.join(15_000); assertFalse("A thread waits without end", thread.isAlive) }
        assertEquals("Paint the fence", store.agentGoals().single().fact.text)
        assertEquals(CloudMode.PROACTIVE, store.cloudRules().areas.getValue(MemoryArea.LIFE).mode)
        assertTrue(store.goalsEnabled())
    }

    @Test fun eachChangeRunsBesideEachPlan() {
        val turn = AtomicInteger()
        val failures = ConcurrentLinkedQueue<Throwable>()
        val changes = listOf<() -> Unit>(
            { store.setGoalsEnabled(turn.get() % 2 == 0) },
            { store.agree(MemoryArea.WORK, account, false, System.currentTimeMillis()) },
            { store.disableCloudRules(store.cloudRules().version) },
            { store.startGoal(store.writeTalk("Goal ${turn.incrementAndGet()}", MemoryArea.WORK), setOf(MemoryArea.WORK), null, null, System.currentTimeMillis()) },
            { store.goalViews() },
            { MemoryJobs.withGoalCommit(store) { arm -> arm() } },
            { MemoryJobs.reschedule(store) },
            { MemoryJobs.planGoals(store) },
            { AgentJobs.plan(store) },
        )
        val threads = changes.map { change ->
            side {
                repeat(40) {
                    // Another writer can win a version. Each other failure is a fault.
                    try { change() } catch (_: MemoryRequestInvalidatedException) { } catch (failure: Throwable) { failures += failure }
                }
            }
        }
        for (thread in threads) { thread.join(90_000); assertFalse("A thread waits without end", thread.isAlive) }
        assertEquals(emptyList<Throwable>(), failures.toList())
    }
}
