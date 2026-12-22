package com.alpha.assistant.memory

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.job.JobScheduler
import android.content.pm.PackageManager
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.automations.AutomationRuntime
import java.io.File
import java.time.ZoneId
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test

/** Two app processes and Android JobScheduler. Run only on a fresh, disposable, offline device. */
@SeparateDeviceSet("isolated empty API 36 emulator, notification permission, daytime and two instrumentation runs")
class MemoryScheduleDeviceTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private val app = device.targetContext
    private val marker = File(app.filesDir, "qa-private-job-marker")
    private val manager = app.getSystemService(NotificationManager::class.java)
    private val scheduler = app.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-memory")
    private fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(device.uiAutomation.executeShellCommand(command))
        .bufferedReader().use { it.readText().trim() }

    private fun await(label: String, test: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (!test()) {
            check(SystemClock.elapsedRealtime() < deadline) { label }
            SystemClock.sleep(80)
        }
    }

    private fun onlyEmulator() {
        check(InstrumentationRegistry.getArguments().getString("syntheticJobs") == "true")
        check(shell("getprop ro.kernel.qemu") == "1" && shell("settings get global airplane_mode_on") == "1")
        check(app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
        val now = System.currentTimeMillis()
        check(MemoryAgenda.afterQuietHours(now, ZoneId.systemDefault()) == now)
    }

    @Test fun stageSourceThenExit() {
        onlyEmulator()
        MemoryStore(app).use { store ->
            check(!marker.exists() && store.list().isEmpty() && store.spaces().size == 1)
            check(store.preferences.all.isEmpty() && scheduler.allPendingJobs.isEmpty())
            val text = "Project decision: print on recycled paper.\nSynthetic run ${UUID.randomUUID()}"
            val source = store.capture("meeting.txt", "text/plain", text.toByteArray(), MemoryAccess())
            assertEquals(Processing.PENDING, source.details.processing)
            marker.writeText(source.id)
            assertTrue(store.preferences.edit().putBoolean("grouping", true).commit())
            MemoryJobs.recoverPending(store)
            val actual = checkNotNull(scheduler.getPendingJob(1))
            assertTrue(actual.isPersisted)
            assertTrue(actual.extras.isEmpty)
            assertNull(actual.requiredNetwork)
        }
    }

    @Test fun checkExtractionAndDeliverAPrivateReminder() {
        onlyEmulator()
        check(marker.isFile)
        val source = marker.readText()
        MemoryStore(app).use { store ->
            check(store.list().single().id == source)
            val owned = mutableSetOf(source)
            fun posted() = manager.activeNotifications.singleOrNull { it.id == 7796 }
            try {
                val processed = store.list().single()
                assertEquals(Processing.READY, processed.details.processing)
                assertEquals(RecordType.DECISION, processed.details.type)
                assertEquals(MemoryArea.WORK, processed.details.area)
                assertTrue(processed.text.contains("recycled paper"))
                assertTrue(store.original(processed).decodeToString().startsWith("Project decision:"))
                assertTrue(scheduler.allPendingJobs.isEmpty())
                val now = System.currentTimeMillis()
                val agreement = MemoryDetails(MemoryArea.PEOPLE, RecordType.COMMITMENT, subject = "Synthetic friend",
                    commitment = Commitment(dueAt = now + 30 * 60_000))
                val first = store.saveExplicitFact("QA_FOLLOW_UP_SENTINEL", details = agreement).also { owned.add(it.id) }
                MemoryJobs.reschedule(store)
                assertNull(scheduler.getPendingJob(2))
                assertNull(posted())
                assertTrue(store.preferences.edit().putBoolean("reminders", true).commit())
                MemoryJobs.reschedule(store)
                val job = checkNotNull(scheduler.getPendingJob(2))
                assertTrue(job.isPersisted && job.extras.isEmpty)
                assertNull(job.requiredNetwork)
                shell("cmd jobscheduler run -f -n alphy.private-memory ${app.packageName} 2")
                await("Android did not deliver the scheduled notification") { posted() != null }
                val notice = checkNotNull(posted()).notification
                assertEquals(Notification.VISIBILITY_SECRET, notice.visibility)
                assertTrue(notice.flags and Notification.FLAG_LOCAL_ONLY != 0)
                assertEquals(app.getString(R.string.vault_notice), notice.extras.getString(Notification.EXTRA_TEXT))
                assertEquals(app.getString(R.string.app_name), notice.extras.getString(Notification.EXTRA_TITLE))
                assertFalse(notice.extras.toString().contains("SENTINEL"))
                assertNotNull(notice.contentIntent)
                await("One-shot job did not finish") { scheduler.getPendingJob(2) == null }
                assertEquals(0, store.preferences.getInt("count", 0))
                MemoryJobs.reschedule(store)
                assertNull(scheduler.getPendingJob(2))
                val amended = store.edit(first.id, first.revision, "QA_FOLLOW_UP_SENTINEL corrected")
                MemoryJobs.reschedule(store)
                assertNull("Editing a label must not repeat the reminder", scheduler.getPendingJob(2))
                val later = store.respond(amended, AgendaResponse.SNOOZE)
                MemoryJobs.reschedule(store)
                await("Snooze did not remove the notice") { posted() == null }
                assertTrue(checkNotNull(scheduler.getPendingJob(2)).minLatencyMillis > 50 * 60_000L)
                val complete = store.respond(later, AgendaResponse.COMPLETE)
                MemoryJobs.reschedule(store)
                assertNull(scheduler.getPendingJob(2))
                assertNull(posted())
                val reopened = store.respond(complete, AgendaResponse.REOPEN)
                MemoryJobs.reschedule(store)
                assertNotNull(scheduler.getPendingJob(2))
                val dismissed = store.respond(reopened, AgendaResponse.DISMISS)
                MemoryJobs.reschedule(store)
                assertNull(scheduler.getPendingJob(2))
                store.respond(dismissed, AgendaResponse.REOPEN)
                MemoryJobs.reschedule(store)
                assertNotNull(scheduler.getPendingJob(2))
                assertTrue(store.preferences.edit().putBoolean("reminders", false).commit())
                MemoryJobs.reschedule(store)
                assertNull(scheduler.getPendingJob(2))
                assertEquals(0, store.preferences.getInt("count", 0))
                assertFalse(store.preferences.all.toString().contains("SENTINEL"))
            } finally {
                scheduler.cancelAll()
                manager.cancel(7796)
                store.list().filter { it.id in owned }.forEach { store.delete(it.id, it.revision) }
                check(store.preferences.edit().clear().commit())
                check(marker.delete())
            }
        }
    }

    /** The job of the same time is removed, so only the alarm of Android can deliver this reminder. It needs the exact alarm permission. */
    @Test fun anExactAlarmTellsAtTheNamedTime() {
        onlyEmulator()
        shell("appops set ${app.packageName} SCHEDULE_EXACT_ALARM allow")
        await("No exact alarm permission") { AutomationRuntime.exactAllowed(app) }
        MemoryStore(app).use { store ->
            check(!marker.exists() && store.list().isEmpty() && store.preferences.all.isEmpty())
            val due = System.currentTimeMillis() + 45_000
            val details = MemoryDetails(MemoryArea.PEOPLE, RecordType.COMMITMENT, origin = Origin.MESSAGE, confirmed = true, commitment = Commitment(dueAt = due))
            val promise = store.transaction { write(MemoryFact(UUID.randomUUID().toString(), "QA_EXACT_SENTINEL", MemorySource.TALK, 1L, due - 60_000,
                details.kind, details = details), true) }
            fun posted() = manager.activeNotifications.singleOrNull { it.id == 7796 }
            try {
                assertTrue(store.preferences.edit().putBoolean("reminders", true).commit())
                MemoryJobs.reschedule(store)
                scheduler.cancel(MemoryJobs.REMIND)
                while (System.currentTimeMillis() < due - 1_000) { assertNull(posted()); SystemClock.sleep(250) }
                await("The alarm did not deliver the reminder") { posted() != null }
                val late = checkNotNull(posted()).postTime - due
                println("exact alarm: $late ms after the named time")
                assertTrue("$late ms", late in 0..5_000)
            } finally {
                scheduler.cancelAll()
                manager.cancel(7796)
                store.delete(promise.id, promise.revision)
                check(store.preferences.edit().clear().commit())
            }
        }
    }
}
