package com.alpha.assistant.memory

import android.app.job.JobScheduler
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.responsesText
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.ui.readerAnswer
import com.alpha.assistant.ui.readerItem
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test

private const val ISOLATED = "an isolated application ID and tools/proactive/job_check.sh"

/** The real Android job of the agent run. The cases with [SeparateDeviceSet] use the real store names of the app, so they need their own application ID. */
class AgentJobDeviceTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private val app = device.targetContext
    private val endpoint = File(app.filesDir, "qa-agent-endpoint")
    private val scheduler = app.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-agent")
    private val account get() = checkNotNull(MemoryStore(app).use { it.connectedAccount() })

    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(device.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }
    private fun force(slot: Int) = shell("cmd jobscheduler run -f -n alphy.private-agent ${app.packageName} $slot")
    private fun await(label: String, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!test()) {
            check(SystemClock.elapsedRealtime() < deadline) { label }
            SystemClock.sleep(80)
        }
    }

    private fun onlyIsolated() = check(app.packageName != "com.alpha.assistant") { "Needs $ISOLATED." }

    /** A new synthetic goal that is due [wait] from now. */
    private fun MemoryStore.stage(text: String, wait: Long, area: MemoryArea = MemoryArea.LEARNING) {
        val saved = System.currentTimeMillis() - 2 * 60_000 + wait
        startGoal(writeTalk(text, area, saved), setOf(area), null, null, saved)
        AgentJobs.plan(this)
    }

    private fun fresh(url: String) {
        onlyIsolated()
        scheduler.cancelAll()
        app.deleteDatabase("alpha-memory.db")
        SecureKeyStore(app).save("synthetic-key-of-the-job-check", AiProvider.OPENAI).getOrThrow()
        endpoint.writeText(url)
        MemoryStore(app).use { store ->
            for (area in listOf(MemoryArea.LEARNING, MemoryArea.WORK)) store.agree(area, account, false, System.currentTimeMillis() - MemoryAgenda.HOUR)
        }
    }

    @Test fun endpointsAcceptOnlyALoopbackAddress() {
        check(!endpoint.exists())
        try {
            assertSame(Endpoints.PRODUCTION, AgentJobs.endpoints(app))
            endpoint.writeText("http://127.0.0.1:8765\n")
            assertEquals("http://127.0.0.1:8765", AgentJobs.endpoints(app).base(AiProvider.OPENAI))
            for (address in listOf("http://example.com", "http://192.168.0.2:80", "https://127.0.0.1", "file:///sdcard", "")) {
                endpoint.writeText(address)
                assertTrue(address, runCatching { AgentJobs.endpoints(app) }.isFailure)
            }
        } finally { endpoint.delete() }
    }

    @Test fun releaseBuildIgnoresTheFile() {
        check(!endpoint.exists())
        try {
            endpoint.writeText("http://127.0.0.1:8765")
            assertSame(Endpoints.PRODUCTION, AgentJobs.endpoints(app, debuggable = false))
        } finally { endpoint.delete() }
    }

    @SeparateDeviceSet(ISOLATED)
    @Test fun stageGoalThenExit() {
        val given = InstrumentationRegistry.getArguments()
        fresh(checkNotNull(given.getString("endpoint")))
        val wait = given.getString("wait", "20").toLong() * 1_000
        MemoryStore(app).use { store ->
            store.stage(File(app.filesDir, "qa-goal").takeIf { it.exists() }?.readText()?.trim() ?: "Learn Spanish", wait,
                MemoryArea.valueOf(given.getString("area", "LEARNING")))
            assertTrue(store.preferences.edit().putBoolean("reminders", given.getString("notices") == "true").commit())
            given.getString("next")?.let { store.stage("Prepare a synthetic talk", wait + 1_000, MemoryArea.valueOf(it)) }
            val job = checkNotNull(scheduler.getPendingJob(11))
            assertTrue(job.isPersisted && job.extras.isEmpty)
            assertNotNull("The job needs a network.", job.requiredNetwork)
            assertTrue(job.minLatencyMillis in 1_000..wait)
        }
    }

    @SeparateDeviceSet(ISOLATED)
    @Test fun resultWasSavedBeforeTheOpen() {
        onlyIsolated()
        val opened = System.currentTimeMillis() - (SystemClock.elapsedRealtime() - Process.getStartElapsedRealtime())
        MemoryStore(app).use { store ->
            val goal = store.agentGoals().single()
            assertEquals(GoalState.READY, goal.state)
            val result = checkNotNull(goal.result)
            assertEquals(ResultKind.SCREEN to "Prepared in the background", result.kind to result.title)
            assertTrue("The result is older than this process.", result.madeAt < opened)
            assertEquals("SCREEN", store.runRecords().single { it.outcome != RunFailure.NOT_SENT.name }.outcome)
        }
    }

    /** After the open and one change of the person: the result, its mini-app with the same ID, and the time order. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun appWasSavedBeforeTheOpen() {
        onlyIsolated()
        val opened = checkNotNull(InstrumentationRegistry.getArguments().getString("opened")).toLong()
        MemoryStore(app).use { store ->
            val goal = store.agentGoals().single()
            val result = checkNotNull(goal.result)
            assertEquals(ResultKind.APP, result.kind)
            assertTrue("The result is older than the open.", result.madeAt < opened)
            assertTrue(goal.opened)
            assertEquals("APP" to 2, store.runRecords().single { it.outcome != RunFailure.NOT_SENT.name }.let { it.outcome to it.requests })
            val tool = ToolStore(app).use { checkNotNull(it.tool(result.id)) }
            assertTrue("The change of the person is saved.", tool.stateVersion > 1)
            device.sendStatus(0, Bundle().apply { putString("artifact", "${result.id} madeAt=${result.madeAt} opened=$opened stateVersion=${tool.stateVersion}") })
        }
    }

    @SeparateDeviceSet(ISOLATED)
    @Test fun runWaitsForTheNetwork() {
        onlyIsolated()
        MemoryStore(app).use { store ->
            assertEquals(GoalState.WAITING to Waits.NETWORK, store.agentGoals().single().let { it.state to it.waits })
            assertEquals(0, store.runRecords().size)
            assertEquals(1, scheduler.allPendingJobs.size)
        }
    }

    /** The person stopped the goal of work from its notice. The other goal then had its run. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun theNoticeStoppedOnlyItsRun() {
        onlyIsolated()
        MemoryStore(app).use { store ->
            val goals = store.agentGoals().associateBy { it.fact.details.area }
            val stopped = goals.getValue(MemoryArea.WORK)
            assertEquals(RunFault(RunFailure.STOPPED, RunStep.BUILD) to Waits.RETRY, stopped.fault to stopped.waits)
            assertNull(stopped.result)
            assertTrue("A stopped build saves no app.", ToolStore(app).use { it.tools().isEmpty() })
            assertEquals(GoalState.READY, goals.getValue(MemoryArea.LEARNING).state)
            assertEquals(listOf("SCREEN" to 1, "STOPPED" to 2), store.runRecords().map { it.outcome to it.requests })
            assertNull(store.nextRunDelay(System.currentTimeMillis()))
        }
    }

    @SeparateDeviceSet(ISOLATED)
    @Test fun stoppedRunIsUnknown() {
        onlyIsolated()
        MemoryStore(app).use { store ->
            assertEquals(GoalState.WAITING to Waits.RETRY, store.agentGoals().single().let { it.state to it.waits })
            assertEquals("UNKNOWN", store.runRecords().single().outcome)
            assertNull(store.nextRunDelay(System.currentTimeMillis()))
        }
    }

    /** A new goal and a new turn during a request plan the other slots. They do not stop the request. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun aPlanDuringARunKeepsIt() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        LoopbackServer { _, out -> arrived.countDown(); release.await(15, TimeUnit.SECONDS); out.responsesText(ANSWER) }.use { server ->
            fresh(server.url)
            MemoryStore(app).use { store ->
                store.stage("Learn Spanish", 0)
                force(11)
                assertTrue(arrived.await(15, TimeUnit.SECONDS))
                store.stage("Prepare a talk", 90_000, MemoryArea.WORK)
                AgentJobs.readLater(app, 10 * 60_000)
                AgentJobs.readLater(app, 20 * 60_000)
                MemoryJobs.reschedule(store)
                assertEquals("One run slot and one slot of the reader wait.", 1 to 1,
                    scheduler.allPendingJobs.map { it.id }.let { ids -> ids.count { it == 12 } to ids.count { it > 12 } })
                assertTrue(checkNotNull(scheduler.allPendingJobs.single { it.id > 12 }).minLatencyMillis == 20 * 60_000L)
                release.countDown()
                await("The result was not saved") { store.agentGoals().any { it.result != null } }
                assertEquals(1, server.requests.size)
                assertEquals(listOf("SCREEN"), store.runRecords().map { it.outcome })
                await("The next goal has no wake") { scheduler.allPendingJobs.any { it.id <= 12 && it.minLatencyMillis > 30_000 } }
            }
        }
    }

    /** The job of the reader finds a goal in the chat of the owner, saves it, and plans its first run. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun theLaterReaderMakesAGoalFromAnOpenTurn() {
        val words = "I want to learn Spanish"
        LoopbackServer({ input, out -> out.responsesText(readerAnswer(input, listOf(readerItem(words, area = MemoryArea.LEARNING)))) }) { _, out ->
            out.responsesText(ANSWER)
        }.use { server ->
            fresh(server.url)
            app.deleteDatabase("alpha.db")
            val said = System.currentTimeMillis() - 60_000
            ShellStore(app).use { chats ->
                chats.saveConversation(Conversation("chat", words, said, said, messages = listOf(Message("turn", "user", words, said, "sent",
                    provenance = MessageProvenance.CLEAN, receivedBy = account.mark))))
            }
            AgentJobs.readLater(app, 60_000)
            force(13)
            MemoryStore(app).use { store ->
                await("The goal was not saved") { store.agentGoals().size == 1 }
                assertEquals(words, store.agentGoals().single().fact.text)
                await("The goal has no planned run") { scheduler.allPendingJobs.any { it.id <= 12 } }
            }
            await("The turn is open") { ShellStore(app).use { it.searchConversations().single().messages.single().talkRead } }
            assertEquals(1 to 0, server.reads.size to server.requests.size)
            scheduler.cancelAll()
        }
    }

    /** A plan from the temporary chat changes nothing: the work of the owner continues there. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun aTemporaryChatKeepsThePlan() {
        fresh("http://127.0.0.1:9")
        MemoryStore(app).use { store ->
            store.stage("Learn Spanish", 10 * 60_000)
            AgentJobs.readLater(app, 10 * 60_000)
            val planned = scheduler.allPendingJobs.map { it.id }.toSet()
            assertEquals(2, planned.size)
            store.allowPersonalActions(false)
            AgentJobs.plan(store)
            assertEquals(planned, scheduler.allPendingJobs.map { it.id }.toSet())
        }
        scheduler.cancelAll()
    }

    /** The stop switch ends the request that is in progress, and no job of the namespace stays. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun theSwitchStopsTheRunAndEachPlan() {
        val arrived = CountDownLatch(1)
        val release = CountDownLatch(1)
        LoopbackServer { _, out -> arrived.countDown(); release.await(15, TimeUnit.SECONDS); out.responsesText(ANSWER) }.use { server ->
            fresh(server.url)
            MemoryStore(app).use { store ->
                store.stage("Learn Spanish", 0)
                AgentJobs.readLater(app, 10 * 60_000)
                force(11)
                assertTrue(arrived.await(15, TimeUnit.SECONDS))
                store.setGoalsEnabled(false)
                await("The run did not stop") { store.runRecords().single().outcome == "UNKNOWN" }
                await("A job stays") { scheduler.allPendingJobs.isEmpty() }
                AgentJobs.readLater(app, 0)
                assertTrue("The switch also stops the reader.", scheduler.allPendingJobs.isEmpty())
                store.setGoalsEnabled(true)
                assertNull(store.agentGoals().single().result)
                assertEquals(1, server.requests.size)
            }
            release.countDown()
        }
    }

    /** The key cannot be read. The ledger stays as it is, and the job comes back. */
    @SeparateDeviceSet(ISOLATED)
    @Test fun anUnreadableKeyLeavesTheGoal() {
        LoopbackServer { _, out -> out.responsesText(ANSWER) }.use { server ->
            fresh(server.url)
            MemoryStore(app).use { store ->
                store.stage("Learn Spanish", 0)
                java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry("alpha.ai.v1") }
                val before = checkNotNull(store.agentGoals().single())
                force(11)
                await("The job did not come back") { shell("dumpsys jobscheduler ${app.packageName}").contains(Regex("[Ff]ailures=1|numFailures=1|Num failures: 1")) }
                assertEquals(before.occurrence to GoalState.ACTIVE, store.agentGoals().single().let { it.occurrence to it.state })
                assertEquals(0, server.requests.size)
            }
            // The next run saves a new key.
            SecureKeyStore(app).clear().getOrThrow()
        }
    }

    private companion object {
        const val ANSWER = """{"result":"screen","title":"Prepared in the background","why":"It fits the goal.","sources":[],
            "ui":{"type":"column","children":[{"type":"checkbox","text":"Ten new words","bind":"words","action":"words"}]},
            "fields":{"words":"boolean"},"state":{"words":false},"app":null,"lesson":null,"question":null,
            "next":{"kind":"ask","text":"Did it help?"},"afterDate":null,"urgent":false}"""
    }
}
