package com.alpha.assistant.memory

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.capabilities.SyntheticOwnedCalendar
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only seed and cleanup write an isolated Calendar. Every other phase reads the private goal. */
@SeparateDeviceSet("owned emulator, one synthetic calendar and explicit proactiveSlot phase")
class ProactiveCalendarResultTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val resolver = app.contentResolver
    private val ids = File(app.noBackupFilesDir, "qa-synthetic-calendar")

    @Test fun resultOnDevice() {
        val request = InstrumentationRegistry.getArguments().getString("proactiveSlot")
        assumeTrue(request != null)
        val phase = checkNotNull(request)
        require(phase in setOf("seed", "prepared", "revoked", "restored", "cleanup"))
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        if (phase == "seed") {
            require(!ids.exists())
            val before = resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars._ID), null, null, null)
            check(checkNotNull(before).use { it.count == 0 })
            val calendar = SyntheticOwnedCalendar(app)
            val account = resolver.query(Calendars.CONTENT_URI, arrayOf(Calendars.ACCOUNT_NAME),
                Calendars._ID + "=?", arrayOf(calendar.id.toString()), null)?.use {
                check(it.moveToFirst())
                it.getString(0)
            }
            require(checkNotNull(account).startsWith("alphy-test-"))
            ids.writeText(listOf(calendar.id, account).joinToString("\n"))
            app.busyFixture(calendar.id, LocalDate.now().plusDays(1), -5, 40)
            return
        }
        if (phase == "cleanup") {
            val (key, name) = ids.readLines()
            require(key.toLong() > 0 && name.matches(Regex("alphy-test-[a-z0-9-]{36}")))
            val uri = Calendars.CONTENT_URI.buildUpon()
                .appendQueryParameter(CalendarContract.CALLER_IS_SYNCADAPTER, "true")
                .appendQueryParameter(Calendars.ACCOUNT_NAME, name)
                .appendQueryParameter(Calendars.ACCOUNT_TYPE, CalendarContract.ACCOUNT_TYPE_LOCAL).build()
            val condition = Calendars._ID + "=? AND " + Calendars.ACCOUNT_NAME + "=?"
            assertEquals(1, resolver.delete(uri, condition, arrayOf(key, name)))
            check(ids.delete())
            return
        }
        val allowed = app.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
        assertEquals(phase != "revoked", allowed)
        assertEquals(PackageManager.PERMISSION_DENIED, app.checkSelfPermission(Manifest.permission.WRITE_CALENDAR))
        MemoryStore(app).use { store ->
            val state = store.readGoalRows().single()
            assertEquals("READY", state.getString("status"))
            assertEquals("LESSON", state.getString("capability"))
            assertEquals(SELF, state.getString("owner"))
            assertEquals(1, state.getJSONArray("receipts").let { r ->
                (0 until r.length()).count { r.getJSONObject(it).getString("event") == "ready" }
            })
            for (marker in listOf("SlotT957661", "BodyL148635", "LocationE485142", "alphy-test-", "Alphy synthetic calendar")) {
                assertFalse(state.toString().contains(marker))
            }
            val at = LocalDate.now().plusDays(1).atTime(18, 40).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (phase == "prepared") {
                val slot = state.getJSONObject("slot")
                assertEquals(at, slot.getLong("start"))
                assertEquals(at + 20 * 60_000L, slot.getLong("end"))
            }
            val view = store.goalViews().single()
            assertNotNull(view.lesson)
            assertEquals(state.getString("artifact"), view.artifact)
            if (phase == "prepared") assertEquals(at, view.slot?.start)
            else assertNull(view.slot)
        }
    }
}
