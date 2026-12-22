package com.alpha.assistant.memory

import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.memory.connectors.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** An approved import is evidence of one reading. It grants no background connector or journal access. */
@SeparateDeviceSet("owned emulator with Health Connect read access denied")
class ProactiveHealthBoundaryTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "health-boundary-${UUID.randomUUID()}-memory.db"
    private val reader = ConnectorReader(app)
    private val day = LocalDate.now()
    private val zone = ZoneId.systemDefault()
    private val stamp = day.atStartOfDay(zone).toInstant()
    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, name).use(block)

    @After fun close() {
        app.deleteDatabase(name)
        app.deleteSharedPreferences("private-settings-$name")
    }

    @Test fun anImportedReadingAndADeniedRefreshCannotStartOrFillALog() {
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        val readings = listOf(
            ConnectorSnapshot(ConnectorSource(ConnectorKind.SLEEP, "android.health:sleep:$day/$zone"),
                "Sleep", "PrivateSensorL685171", Instant.now(), 27_000_000L, ConnectorUnit.MILLISECONDS, stamp),
            ConnectorSnapshot(ConnectorSource(ConnectorKind.STEPS, "android.health:steps:$day/$zone"),
                "Steps", "PrivateStepsF278931", Instant.now(), 1320L, ConnectorUnit.STEPS, stamp),
        )
        val originals = open {
            setGoalsEnabled(true)
            readings.map { reading ->
                val saved = acceptSnapshot(reading, null)
                assertFalse(saved.cloudEligible)
                assertEquals(MemoryArea.HEALTH, saved.details.area)
                assertEquals(RecordType.OBSERVATION, saved.details.type)
                assertEquals(Origin.CONNECTOR, saved.details.origin)
                saved
            }
        }
        val pending = open {
            prepareGoals()
            assertTrue(goalViews().isEmpty())
            assertNull(nextGoalDelay())
            for (reading in readings) {
                val kind = reading.source.kind
                assertFalse(reader.hasAccess(kind))
                assertEquals(ConnectorReadResult.Denied, runBlocking { reader.readHealth(kind, day, zone) })
                assertEquals(ConnectorReadResult.Denied, runBlocking { reader.refresh(reading.source) })
            }
            saveGoal("My clinician asked me to track my sleep for two weeks.", GoalCapability.SLEEP)
            goalViews().single()
        }
        val wait = (pending.due - System.currentTimeMillis()).coerceAtLeast(0)
        require(wait <= 20_000)
        Thread.sleep(wait + 100)
        val artifact = open {
            prepareGoals()
            val live = goalViews().single()
            assertEquals(GoalStatus.READY, live.status)
            assertTrue(checkNotNull(live.health).entries.isEmpty())
            val state = readGoalRows().single().toString()
            for (source in originals) {
                assertFalse(source.id in state)
                assertFalse(source.text in state)
                assertFalse(checkNotNull(source.details.sourceId) in state)
                delete(source.id, source.revision)
            }
            checkNotNull(live.artifact)
        }
        open {
            prepareGoals()
            val current = goalViews().single()
            assertEquals(artifact, current.artifact)
            assertTrue(checkNotNull(current.health).entries.isEmpty())
        }
    }
}
