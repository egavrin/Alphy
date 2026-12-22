package com.alpha.assistant.memory

import android.app.NotificationManager
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import java.io.File
import java.security.MessageDigest
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only reads the output of the real UI, Android clock broadcast and private job. */
@SeparateDeviceSet("owned emulator with selected weekly review and explicit phase")
class ProactiveWeekResultTest {
    @Test fun resultOnDevice() {
        val request = InstrumentationRegistry.getArguments().getString("proactiveWeek")
        assumeTrue(request != null)
        val phase = checkNotNull(request)
        require(phase in setOf("agreed", "changed", "prepared", "replay", "withdrawn", "quiet", "revoked"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        val stamp = File(app.noBackupFilesDir, "qa-week-result")
        MemoryStore(app).use { store ->
            val rows = store.readGoalRows()
            val state = rows.single { it.getString("capability") == "WEEKLY" }
            val owner = rows.single { it.getString("capability") == "BENCHMARK" }
            val commitment = rows.single { it.getString("capability") == "PROMISE" }
            val excluded = rows.single { it.getString("capability") == "SLEEP" }
            val receipt = state.getJSONArray("receipts")
            val prepared = List(receipt.length()) { receipt.getJSONObject(it) }.filter { it.getString("event") == "ready" }
            assertEquals(SELF, state.getString("owner"))
            assertEquals("ME", state.getString("domain"))
            for (secret in listOf("PledgeQ84160", "WorkK380215", "RestL731204", "NoteW61624", excluded.getString("source"))) {
                assertFalse(state.toString().contains(secret))
            }
            if (phase == "agreed" || phase == "changed") {
                assertTrue(prepared.isEmpty())
                assertEquals("PENDING", state.getString("status"))
                assertFalse(state.has("artifact"))
                if (phase == "changed") assertEquals("DONE", commitment.getString("status"))
            }
            if (phase == "prepared" || phase == "replay") {
                val item = prepared.single()
                assertEquals("READY", state.getString("status"))
                assertEquals("IN_APP", state.getString("delivery"))
                assertEquals(item.getString("artifact"), state.getString("artifact"))
                assertEquals(item.getLong("revision"), state.getLong("revision"))
                assertEquals("DONE", commitment.getString("status"))
                assertEquals("READY", owner.getString("status"))
                assertTrue(state.toString().contains(owner.getString("source")))
                assertTrue(state.toString().contains(commitment.getString("source")))
                val digest = MessageDigest.getInstance("SHA-256").digest(state.getString("artifact").toByteArray())
                    .joinToString("") { "%02x".format(it) }
                if (phase == "prepared") {
                    assertFalse(stamp.exists())
                    stamp.writeText(digest)
                } else assertEquals(stamp.readText(), digest)
            }
            val view = store.goalViews().single { it.capability == GoalCapability.WEEKLY }
            assertEquals(MemoryArea.ME, view.fact.details.area)
            assertFalse(view.fact.cloudEligible || view.fact.reviewable)
            if (phase == "prepared" || phase == "replay") {
                val report = checkNotNull(view.week)
                assertEquals(2, report.entries.size)
                assertEquals(owner.getString("source"), report.next.id)
                val done = report.entries.single { it.link.id == commitment.getString("source") }
                assertEquals(GoalStatus.DONE, done.status)
                assertTrue(done.changed)
                assertEquals(state.getString("artifact"), view.artifact)
            } else {
                assertNull(view.artifact)
                assertNull(view.week)
                assertNotEquals(GoalStatus.READY, view.status)
                if (phase == "quiet") {
                    assertEquals(1, prepared.size)
                    assertTrue(view.due > System.currentTimeMillis())
                }
                if (phase == "revoked") assertTrue(view.status in setOf(GoalStatus.PAUSED, GoalStatus.BLOCKED, GoalStatus.STOPPED))
            }
            assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
        }
    }
}
