package com.alpha.assistant.memory

import android.app.NotificationManager
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Reads the result of the UI journey. Only the identity digest is retained between emulator runs. */
@SeparateDeviceSet("owned emulator, no network and an explicit proactiveTask phase")
class ProactiveDatedResultTest {
    @Test fun resultOnDevice() {
        val request = InstrumentationRegistry.getArguments().getString("proactiveTask")
        assumeTrue(request != null)
        val (name, phase) = checkNotNull(request).split('/')
        val kind = GoalCapability.valueOf(name)
        require(name in setOf("PROMISE", "BILL", "TRIP"))
        require(phase in setOf("prepared", "edited", "revised", "done"))
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        val stamp = File(app.noBackupFilesDir, "qa-result-$name")
        MemoryStore(app).use { store ->
            require(store.goalsEnabled() && store.spaces().single().id == SELF)
            val state = store.read {
                db.rawQuery("SELECT id,payload FROM memory_goals", null).use { rows ->
                    buildList {
                        while (rows.moveToNext()) {
                            val id = rows.getString(0)
                            val entry = JSONObject(keys.open("goal:$id", rows.getBlob(1)).decodeToString())
                            if (entry.getString("capability") == name) add(entry)
                        }
                    }.single()
                }
            }
            val receipt = state.getJSONArray("receipts")
            val revision = state.getLong("revision")
            val events = List(receipt.length()) { receipt.getJSONObject(it) }
            val published = events.single { it.getString("event") == "ready" && it.getLong("revision") == revision }
            val view = store.goalViews().single { it.capability == kind }
            val result = checkNotNull(view.task)
            assertTrue(view.fact.details.privateHistory && !view.fact.reviewable && !view.fact.cloudEligible)
            assertEquals(kind.area, view.fact.details.area)
            assertEquals(view.fact.revision, revision)
            assertEquals(view.fact.id, published.getString("source"))
            assertEquals(view.day.toString(), published.getString("day"))
            assertEquals(view.artifact, published.getString("artifact"))
            assertEquals(SELF, published.getString("owner"))
            assertEquals("IN_APP", state.getString("delivery"))
            assertEquals("EXPLICIT_GOAL", published.getString("approval"))
            val at = published.getLong("at")
            assertTrue(at >= published.getLong("due"))
            assertEquals(if (phase == "done") GoalStatus.DONE else GoalStatus.READY, view.status)
            val instance = MessageDigest.getInstance("SHA-256").digest(checkNotNull(view.artifact).toByteArray())
                .joinToString("") { "%02x".format(it) }
            if (phase == "prepared") {
                assertFalse(stamp.exists())
                stamp.writeText(instance)
                assertTrue(result.note.isEmpty())
                if (kind == GoalCapability.PROMISE) assertTrue(result.draft.orEmpty().contains("Alex"))
                else assertTrue(result.items.isNotEmpty() && result.items.none { it.checked })
            } else {
                assertEquals(stamp.readText(), instance)
                when (kind) {
                    GoalCapability.PROMISE -> assertTrue(result.note.contains("DraftT72193"))
                    GoalCapability.BILL -> assertTrue(result.items.any { it.checked })
                    GoalCapability.TRIP -> {
                        assertTrue(result.items.single { it.label == "charger" }.checked)
                        assertTrue(result.items.single { it.label == "water bottle" }.personal)
                        assertTrue(result.note.contains("CarryL72361"))
                        if (phase == "revised") {
                            assertTrue(revision > 1)
                            assertFalse(result.items.any { it.label == "notebook" || it.label == "scarf" })
                            assertFalse(result.items.single { it.label == "jacket" }.checked)
                        }
                    }
                    else -> error("Unreachable capability")
                }
                if (phase == "done") check(stamp.delete())
            }
            assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
            println("Task=$name phase=$phase instance=$instance revision=$revision ready=1 dueToReadyMs=" +
                (at - published.getLong("due")))
        }
    }
}
