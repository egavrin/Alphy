package com.alpha.assistant.memory

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.CalendarContract.Events
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.capabilities.SyntheticOwnedCalendar
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.UUID
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

internal fun Context.busyFixture(calendar: Long, date: LocalDate, start: Long, end: Long,
    allDay: Boolean = false): Long {
    val zone = ZoneId.systemDefault()
    val base = date.atTime(18, 0).atZone(zone).toInstant().toEpochMilli()
    val midnight = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    val result = contentResolver.insert(Events.CONTENT_URI, ContentValues().apply {
        put(Events.CALENDAR_ID, calendar)
        put(Events.TITLE, "Private visit. SlotT957661")
        put(Events.DESCRIPTION, "Private entry. BodyL148635")
        put(Events.EVENT_LOCATION, "LocationE485142")
        put(Events.DTSTART, if (allDay) midnight else base + start * 60_000L)
        put(Events.DTEND, if (allDay) midnight + MemoryAgenda.DAY else base + end * 60_000L)
        put(Events.ALL_DAY, if (allDay) 1 else 0)
        put(Events.EVENT_TIMEZONE, if (allDay) "UTC" else zone.id)
    })
    return ContentUris.parseId(checkNotNull(result))
}

/** The real Calendar provider supplies the conflicts. Only the due time is moved. */
@SeparateDeviceSet("owned emulator with temporary read and write calendar permission for isolated test setup")
class ProactiveCalendarWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "calendar-goal-" + UUID.randomUUID() + "-memory.db"
    private val day = LocalDate.now().plusDays(1)
    private val zone = ZoneId.systemDefault()
    private val intent = "I want to understand how AI models work. WindowB54012"
    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, name).use(block)
    private fun guard() {
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
    }
    private fun MemoryStore.wake() {
        setGoalDue(goalViews().single().fact.id)
        prepareGoals()
    }

    @After fun close() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
    }

    @Test fun onlyTheAgreedCalendarCanSupplyTimeAndAChangedIntervalWithdrawsTheOffer() {
        guard()
        SyntheticOwnedCalendar(app).use { chosen ->
            SyntheticOwnedCalendar(app).use { other ->
                app.busyFixture(chosen.id, day, -20, 20)
                app.busyFixture(chosen.id, day, 10, 40)
                app.busyFixture(other.id, day, -30, 240)
                val grant = LessonWindow(chosen.id, day, zone.id)
                val ready = open {
                    setGoalsEnabled(true)
                    assertTrue(runCatching { saveGoal(intent, GoalCapability.BENCHMARK, window = grant) }.isFailure)
                    assertTrue(runCatching { saveGoal(intent, window = grant.copy(day = day.plusMonths(1))) }.isFailure)
                    saveGoal(intent, window = grant)
                    assertNull(goalViews().single().slot)
                    wake()
                    val item = goalViews().single()
                    val slot = checkNotNull(item.slot)
                    val at = day.atTime(18, 40).atZone(zone).toInstant().toEpochMilli()
                    assertEquals(at, slot.start)
                    assertEquals(at + 20 * 60_000L, slot.end)
                    assertEquals(zone.id, slot.zone)
                    assertEquals(GoalStatus.READY, item.status)
                    assertNotNull(item.lesson)
                    val withOffer = item.token
                    prepareGoals()
                    assertEquals(withOffer, goalViews().single().token)
                    item
                }
                app.busyFixture(chosen.id, day, 40, 90)
                open {
                    val updated = goalViews().single()
                    assertNull(updated.slot)
                    assertEquals(ready.artifact, updated.artifact)
                    assertNotNull(updated.lesson)
                    assertEquals(GoalStatus.READY, updated.status)
                    prepareGoals()
                    assertNull(goalViews().single().slot)
                    changeGoal(updated, GoalAction.NEXT)
                    assertEquals(1, goalViews().single().cursor)
                }
            }
        }
    }

    @Test fun anAllDayEventKeepsTheOriginalLessonAvailableWithoutATime() {
        guard()
        SyntheticOwnedCalendar(app).use { chosen ->
            app.busyFixture(chosen.id, day, 0, 0, allDay = true)
            open {
                setGoalsEnabled(true)
                saveGoal(intent, window = LessonWindow(chosen.id, day, zone.id))
                wake()
                val item = goalViews().single()
                assertEquals(GoalStatus.READY, item.status)
                assertNull(item.slot)
                assertNotNull(item.lesson)
            }
        }
    }

    @Test fun editingTheGoalDoesNotRenewItsCalendarGrant() {
        guard()
        SyntheticOwnedCalendar(app).use { chosen ->
            open {
                setGoalsEnabled(true)
                saveGoal(intent, window = LessonWindow(chosen.id, day, zone.id))
                wake()
                val before = goalViews().single()
                assertNotNull(before.slot)
                changeGoal(before, GoalAction.EDIT, "Learn how a language model predicts the next token")
                val edit = goalViews().single()
                assertNull(edit.slot)
                wake()
                assertNull(goalViews().single().slot)
                assertNotNull(goalViews().single().lesson)
                changeGoal(goalViews().single(), GoalAction.PAUSE)
                assertNull(goalViews().single().slot)
                assertNull(nextGoalDelay())
            }
        }
    }

    @Test fun removedCalendarBeforeDispatchCannotStopOrAuthorizeABundledLesson() {
        guard()
        SyntheticOwnedCalendar(app).use { chosen ->
            open {
                setGoalsEnabled(true)
                saveGoal(intent, window = LessonWindow(chosen.id, day, zone.id))
            }
        }
        open {
            wake()
            val item = goalViews().single()
            assertNull(item.slot)
            assertNotNull(item.lesson)
            assertEquals(GoalStatus.READY, item.status)
        }
    }
}
