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
import org.junit.Test

/** Only the UI and Android's own job can create these results. This probe reads a disposable install. */
@SeparateDeviceSet("offline emulator after the Health UI journey, with explicit proactiveHealth phase")
class ProactiveHealthResultTest {
    @Test fun inspectProtectedResult() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val phase = checkNotNull(InstrumentationRegistry.getArguments().getString("proactiveHealth"))
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        val marker = File(app.noBackupFilesDir, "qa-journal-identity")
        MemoryStore(app).use { store ->
            require(store.goalsEnabled() && store.spaces().single().id == SELF)
            val visit = phase == "brief"
            val kind = if (visit) GoalCapability.VISIT else GoalCapability.SLEEP
            val view = store.goalViews().single { it.capability == kind }
            assertEquals(GoalStatus.READY, view.status)
            assertTrue(view.fact.details.privateHistory)
            assertEquals(SELF, view.fact.details.space)
            assertEquals(MemoryArea.HEALTH, view.fact.details.area)
            assertEquals(Disclosure.LOCAL_ONLY, view.fact.details.disclosure)
            val result = checkNotNull(view.health)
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
            assertEquals("EXPLICIT_GOAL", prepared.getString("approval"))
            assertEquals(SELF, prepared.getString("owner"))
            assertEquals(kind.name, prepared.getString("capability"))
            assertTrue(prepared.getLong("at") >= prepared.getLong("due"))
            if (visit) {
                val source = checkNotNull(result.document)
                assertTrue(view.fact.text.contains("NoteQ436201"))
                assertEquals(source.id, prepared.getString("documentId"))
                assertEquals(source.revision, prepared.getLong("documentRevision"))
                assertEquals(1, result.page)
                assertTrue(checkNotNull(result.excerpt).contains("RefV724391"))
                assertTrue(checkNotNull(source.attachment).pages[1].contains("SampleZ290176"))
                assertTrue(result.questions.size == 3 && result.questions.none { it.contains("daily mail") })
            } else {
                assertTrue(view.fact.text.contains("RestL731204"))
                assertNull(result.document)
                val followUp = receipts.filter { it.getString("event") == "follow-up" }
                when (phase) {
                    "journal" -> {
                        assertTrue(!marker.exists() && result.entries.isEmpty())
                        marker.writeText(identity)
                    }
                    "entry", "checkIn", "corrected", "checkInAgain" -> {
                        assertEquals(marker.readText(), identity)
                        assertTrue(result.entries.values.single().contains("SleepNote52483"))
                    }
                    else -> error("Unknown phase")
                }
                val delivered = phase in setOf("checkIn", "corrected", "checkInAgain")
                assertEquals(delivered && phase != "corrected", result.followUp)
                if (delivered) {
                    val receipt = followUp.single()
                    assertEquals(artifact, receipt.getString("artifact"))
                    assertNotEquals(prepared.getString("occurrence"), receipt.getString("occurrence"))
                    assertEquals("FOLLOW_UP", receipt.getString("trigger"))
                } else assertTrue(followUp.isEmpty())
                if (phase == "checkInAgain") assertTrue(marker.delete())
            }
            assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
            println("Phase=$phase instance=$identity dayCount=" + result.entries.size)
        }
    }
}
