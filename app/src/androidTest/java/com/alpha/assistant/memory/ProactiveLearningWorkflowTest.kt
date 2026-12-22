package com.alpha.assistant.memory

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.net.TrafficStats
import android.os.Build
import android.os.Process
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.store.MyMap
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** The UI driver saves a goal, goes home, and waits for Android's actual job before running the first probe. */
@SeparateDeviceSet("disposable offline emulator, owner profile and explicit proactiveProof phase")
class ProactiveLearningWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val marker = File(app.noBackupFilesDir, "qa-lesson-identity")
    private val map = MyMap(File(app.filesDir, "alpha.db-my-map"))
    private val scheduler = app.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-memory")

    private fun hash(id: String) = MessageDigest.getInstance("SHA-256").digest(id.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

    @Test fun offlineOwner() {
        val phase = checkNotNull(InstrumentationRegistry.getArguments().getString("proactiveProof"))
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        MemoryStore(app).use { store ->
            require(store.goalsEnabled() && store.spaces().single().id == SELF)
            val afterFinish = phase == "complete" || phase == "completeAgain"
            val expected = if (afterFinish) GoalStatus.PENDING else GoalStatus.READY
            val receipts = store.storedReceipts(GoalCapability.LESSON, expected)
            val prepared = receipts.single { it.getString("event") == "ready" }
            val completions = receipts.filter { it.getString("event") == "completed" }
            assertEquals(if (afterFinish) 1 else 0, completions.size)
            assertEquals(if (afterFinish) 1 else 0, receipts.count { it.getString("event") == "review-planned" })
            val view = store.goalViews().single { it.fact.text.contains("LearnK857310") }
            assertEquals(prepared.getString("artifact"), view.artifact)
            assertEquals(prepared.getString("source"), view.fact.id)
            assertEquals(prepared.getLong("revision"), view.fact.revision)
            assertEquals(prepared.getString("hash"), checkNotNull(view.lesson).hash)
            assertTrue(view.fact.details.privateHistory)
            assertTrue(view.fact.details.confirmed)
            assertFalse(view.fact.cloudEligible)
            assertFalse(view.fact.reviewable)
            assertEquals(SELF, view.fact.details.space)
            assertEquals(RecordType.GOAL, view.fact.details.type)
            assertEquals(MemoryArea.LEARNING, view.fact.details.area)
            assertEquals(Disclosure.LOCAL_ONLY, view.fact.details.disclosure)
            val job = listOfNotNull(scheduler.getPendingJob(4), scheduler.getPendingJob(5)).also { assertTrue(it.size <= 1) }.singleOrNull()
            if (job != null) {
                assertTrue(job.isPersisted && job.extras.isEmpty)
                assertFalse(job.isPeriodic)
                assertNull(job.requiredNetwork)
            }
            when (phase) {
                "prepared", "replay", "resume" -> {
                    assertEquals(GoalStatus.READY, view.status)
                    assertNull(view.completedAt)
                    val plan = checkNotNull(view.lesson)
                    assertEquals("ai.next_token", plan.subject)
                    assertEquals(3, plan.steps.size)
                    assertFalse(map.stars().any { it.id == plan.subject })
                    val identity = hash(view.fact.id + "/" + checkNotNull(view.artifact))
                    if (phase == "prepared") {
                        check(!marker.exists())
                        marker.writeText(JSONObject().put("instance", identity).put("token", hash(view.token)).toString())
                    }
                    val prior = JSONObject(marker.readText())
                    assertEquals(prior.getString("instance"), identity)
                    if (phase == "resume") assertEquals(1, view.cursor) else {
                        assertEquals(0, view.cursor)
                        assertEquals(prior.getString("token"), hash(view.token))
                    }
                    assertTrue("A ready lesson needs no polling", job == null || job.minLatencyMillis > 60_000)
                    println("Phase=$phase instance=$identity cursor=" + view.cursor)
                }
                "complete", "completeAgain" -> {
                    val completed = checkNotNull(view.completedAt)
                    val event = completions.single()
                    assertEquals(completed, event.getLong("completedAt"))
                    assertEquals(prepared.getString("artifact"), event.getString("artifact"))
                    val next = receipts.single { it.getString("event") == "review-planned" }
                    assertEquals("COMPLETION", next.getString("trigger"))
                    assertNotEquals(event.getString("occurrence"), next.getString("occurrence"))
                    val before = JSONObject(marker.readText())
                    assertEquals(1, map.stars().count { it.id == "ai.next_token" })
                    assertTrue(view.due - completed in 2 * MemoryAgenda.DAY..4 * MemoryAgenda.DAY)
                    assertNotEquals(GoalStatus.READY, view.status)
                    assertNotNull("Review must have a persisted wake", job)
                    if (phase == "complete") {
                        marker.writeText(before.put("completed", completed).toString())
                        // A duplicate occurrence from before the completion must not prepare a premature review.
                        store.prepareGoals()
                    } else assertEquals(before.getLong("completed"), completed)
                    println("Phase=$phase completionCount=1 reviewDelayMs=" + (view.due - completed))
                }
                else -> error("Unexpected phase")
            }
            assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
            println("uidTxBytes=" + TrafficStats.getUidTxBytes(Process.myUid()))
        }
    }
}
