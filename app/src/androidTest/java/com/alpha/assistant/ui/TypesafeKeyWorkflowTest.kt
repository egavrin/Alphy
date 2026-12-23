package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.R
import com.alpha.assistant.cloud.KeyCheck
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** T7 and E11: the Typesafe key in «Сервис ИИ»: its consent text, check, save, and delete, independent of the Exa key. */
class TypesafeKeyWorkflowTest {
    private val fixture = ShellFixture("typesafe-key")
    private val robot = ShellRobot("typesafe-key")
    @After fun remove() = fixture.remove()

    private fun openSettings(scenario: ActivityScenario<*>) {
        robot.openDrawer(scenario)
        robot.click(robot.text(R.string.settings))
        robot.awaitDrawerClosed(scenario)
        robot.waitUntil { robot.composed(scenario, "settings-pane") }
        robot.click(robot.text(R.string.settings_ai))
        open()
    }
    /** The row of the service shows its state, and a tap opens its field. */
    private fun open() {
        robot.reveal(robot.text(R.string.typesafe_key_title), forward = null)
        robot.waitFor(robot.text(R.string.service_key_absent))
        robot.click(robot.text(R.string.typesafe_key_title))
    }
    private fun save(value: String) {
        robot.reveal(robot.text(R.string.typesafe_key_label), forward = null)
        robot.enter(robot.text(R.string.typesafe_key_label), value)
        robot.reveal(robot.text(R.string.typesafe_key_consent), forward = null)
        robot.reveal(robot.text(R.string.typesafe_key_save), forward = null)
        robot.click(robot.text(R.string.typesafe_key_save))
    }

    /** The panel is below the Exa panel, so its message can be below the screen edge. */
    private fun shown(id: Int) = robot.waitUntil { runCatching { robot.reveal(robot.text(id), forward = null) }.isSuccess }

    @Test fun typesafeKeySavesAfterACheckAndDeletes() {
        val checks = CopyOnWriteArrayList<String>()
        var result = KeyCheck.REJECTED
        fixture.typesafeCheck = { checks += it; result }
        fixture.install()
        check(fixture.exa.saveSearchKey("exa-test-only").isSuccess)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.reveal(robot.text(R.string.typesafe_key_missing), forward = null)
            save("ts-test-one")
            shown(R.string.typesafe_key_rejected)
            assertNull(fixture.typesafe.read().getOrThrow())
            result = KeyCheck.ACCEPTED
            save("ts-test-two")
            shown(R.string.typesafe_key_ready)
            assertEquals("ts-test-two", fixture.typesafe.read().getOrThrow())
            assertEquals(listOf("ts-test-one", "ts-test-two"), checks)
            assertFalse(robot.field(robot.text(R.string.typesafe_key_label)).text?.toString().orEmpty().contains("ts-test-two"))
            robot.reveal(robot.text(R.string.typesafe_key_delete), forward = null)
            robot.click(robot.text(R.string.typesafe_key_delete))
            shown(R.string.typesafe_key_missing)
            assertNull(fixture.typesafe.read().getOrThrow())
            assertEquals("exa-test-only", fixture.exa.read().getOrThrow())
        }
        phoneRecord("typesafe-key", listOf("Rejected key: not stored", "Accepted key: stored, field empty", "Delete: Typesafe key gone, Exa key kept"))
    }
}
