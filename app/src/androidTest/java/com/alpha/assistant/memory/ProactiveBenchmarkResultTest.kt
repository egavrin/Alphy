package com.alpha.assistant.memory

import android.app.NotificationManager
import android.app.job.JobScheduler
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

/** Reads the result created through Assistant in a disposable install. No synthetic measurements. */
@SeparateDeviceSet("owned emulator after the Work UI journey, with explicit proactiveWork phase")
class ProactiveBenchmarkResultTest {
    @Test fun inspectProtectedTracker() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val phase = checkNotNull(InstrumentationRegistry.getArguments().getString("proactiveWork"))
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        val marker = File(app.noBackupFilesDir, "qa-benchmark-identity")
        val scheduler = app.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-memory")
        MemoryStore(app).use { store ->
            require(store.goalsEnabled() && store.spaces().single().id == SELF)
            val view = store.goalViews().single()
            assertEquals(GoalCapability.BENCHMARK, view.capability)
            assertEquals(SELF, view.fact.details.space)
            assertEquals(MemoryArea.WORK, view.fact.details.area)
            assertTrue(view.fact.details.privateHistory && view.fact.text.contains("WorkK380215"))
            assertFalse(view.fact.cloudEligible || view.fact.reviewable)
            assertNull(view.completedAt)
            assertNull(view.lesson)
            assertNull(view.health)
            assertEquals(if (phase == "finished") GoalStatus.DONE else GoalStatus.READY, view.status)
            val result = checkNotNull(view.benchmark)
            val id = view.fact.id
            val artifact = checkNotNull(view.artifact)
            val identity = MessageDigest.getInstance("SHA-256").digest("$id/$artifact".toByteArray())
                .joinToString("") { "%02x".format(it) }
            val receipts = store.read {
                db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use { rows ->
                    check(rows.moveToFirst())
                    val data = JSONObject(keys.open("goal:$id", rows.getBlob(0)).decodeToString())
                    val history = data.getJSONArray("receipts")
                    List(history.length()) { history.getJSONObject(it) }
                }
            }
            val prepared = receipts.single { it.getString("event") == "ready" }
            assertEquals(artifact, prepared.getString("artifact"))
            assertEquals(id, prepared.getString("source"))
            assertEquals(view.fact.revision, prepared.getLong("revision"))
            assertEquals(SELF, prepared.getString("owner"))
            assertEquals("BENCHMARK", prepared.getString("capability"))
            assertEquals("EXPLICIT_GOAL", prepared.getString("approval"))
            assertTrue(prepared.getLong("at") >= prepared.getLong("due"))
            assertEquals(2, Regex("Not run").findAll(result.ui).count())
            assertFalse(result.ui.contains("WorkK380215") || result.ui.contains("NoteW61624"))
            val values = JSONObject(result.state)
            assertEquals(setOf("baseline", "candidate", "notes", "inputsReady", "criteriaReady"),
                values.keys().asSequence().toSet())
            when (phase) {
                "prepared" -> {
                    assertFalse(marker.exists())
                    marker.writeText(identity)
                    for (field in listOf("baseline", "candidate", "notes")) assertEquals("", values.getString(field))
                    assertFalse(values.getBoolean("inputsReady") || values.getBoolean("criteriaReady"))
                }
                "draft", "finished" -> {
                    assertEquals(marker.readText(), identity)
                    assertEquals("Local A", values.getString("baseline"))
                    assertEquals("Local B", values.getString("candidate"))
                    assertTrue(values.getString("notes").contains("NoteW61624"))
                    assertTrue(values.getBoolean("inputsReady") && values.getBoolean("criteriaReady"))
                    if (phase == "finished") assertTrue(marker.delete())
                }
                else -> error("Unknown phase")
            }
            assertNull(scheduler.getPendingJob(4))
            assertNull(scheduler.getPendingJob(5))
            assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
            println("Phase=$phase instance=$identity measurements=0")
        }
    }
}
