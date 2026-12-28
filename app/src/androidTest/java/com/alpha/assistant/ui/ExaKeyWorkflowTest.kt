package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.KeyCheck
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Exa key setting (spec 7.7): check, consent, save, delete, and its independence from the AI key. */
class ExaKeyWorkflowTest {
    private val fixture = ShellFixture("exa-key")
    private val robot = ShellRobot("exa-key")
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
        robot.reveal(robot.text(R.string.exa_key_title), forward = null)
        robot.waitFor(robot.text(R.string.service_key_absent))
        robot.click(robot.text(R.string.exa_key_title))
    }
    private fun save(value: String) {
        robot.reveal(robot.text(R.string.exa_key_label), forward = null)
        robot.enter(robot.text(R.string.exa_key_label), value)
        robot.reveal(robot.text(R.string.exa_key_save), forward = null)
        robot.click(robot.text(R.string.exa_key_save))
    }

    /** Other service rows are below the panel, so its message can be below the screen edge. */
    private fun shown(id: Int) = robot.waitUntil { runCatching { robot.reveal(robot.text(id), forward = null) }.isSuccess }

    @Test fun exaKeySavesAfterACheckAndStaysIndependent() {
        val checks = CopyOnWriteArrayList<String>()
        var result = KeyCheck.REJECTED
        fixture.exaCheck = { checks += it; result }
        fixture.install()
        fixture.launch().use { scenario ->
            openSettings(scenario)
            save("exa-key-one")
            shown(R.string.exa_key_rejected)
            assertNull(fixture.exa.read().getOrThrow())
            result = KeyCheck.NO_CREDIT
            save("exa-key-two")
            shown(R.string.exa_key_no_credit)
            assertEquals("exa-key-two", fixture.exa.read().getOrThrow())
            assertEquals(listOf("exa-key-one", "exa-key-two"), checks)
            // The field is empty after a save: it never shows the stored key.
            shown(R.string.exa_key_ready)
            assertFalse(robot.field(robot.text(R.string.exa_key_label)).text?.toString().orEmpty().contains("exa-key-two"))
            // A clear of the Exa key keeps the AI key, and a clear of the AI key keeps the Exa key.
            robot.reveal(robot.text(R.string.exa_key_delete), forward = null)
            robot.click(robot.text(R.string.exa_key_delete))
            shown(R.string.exa_key_missing)
            assertNull(fixture.exa.read().getOrThrow())
            assertEquals(AiProvider.OPENAI, fixture.keys.account().getOrThrow()?.provider)
            check(fixture.exa.saveSearchKey("exa-key-three").isSuccess)
            robot.instrumentation.runOnMainSync { checkNotNull(fixture.model).clearKey() }
            robot.waitUntil { fixture.keys.read().getOrNull() == null }
            assertEquals("exa-key-three", fixture.exa.read().getOrThrow())
        }
    }

    @Test fun firstStartShowsTheExaField() {
        fixture.install(saveKey = false, onboarding = true)
        fixture.launch().use {
            // The introduction opens from the privacy panel, and its step 2 is the key step.
            robot.waitFor(robot.text(R.string.composer_label))
            robot.click(robot.text(R.string.res_privacy))
            robot.reveal(robot.text(R.string.res_guide))
            robot.click(robot.text(R.string.res_guide))
            robot.reveal(robot.text(R.string.onboarding_next))
            robot.click(robot.text(R.string.onboarding_next))
            open()
            assertTrue(robot.reveal(robot.text(R.string.exa_key_label), forward = null) != null)
            robot.reveal(robot.text(R.string.exa_key_consent), forward = null)
        }
    }
}
