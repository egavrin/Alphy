package com.alpha.assistant.ui

import android.Manifest
import android.app.Instrumentation
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.PatternMatcher
import android.provider.Settings
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.R
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

class AccessPageWorkflowTest {
    private val fixture = ShellFixture("access")
    private val robot = ShellRobot("access")
    @After fun remove() = fixture.remove()

    private fun appSettings() = IntentFilter(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
        addDataScheme("package")
        addDataSchemeSpecificPart(robot.instrumentation.targetContext.packageName, PatternMatcher.PATTERN_LITERAL)
    }
    private fun accessPage(test: (ActivityScenario<*>) -> Unit) = fixture.launch().use { scenario ->
        robot.openDrawer(scenario)
        robot.click(robot.text(R.string.settings))
        robot.awaitDrawerClosed(scenario)
        robot.click(robot.text(R.string.access))
        robot.waitUntil { robot.composed(scenario, "settings-detail") }
        test(scenario)
    }

    @Test fun accessPageShowsPlainWordsOnly() {
        fixture.install()
        val monitor = robot.instrumentation.addMonitor(appSettings(), null, true)
        try {
            accessPage {
                val titles = listOf(R.string.access_microphone, R.string.access_location, R.string.access_background_title, R.string.access_calendar,
                    R.string.access_owned_calendar, R.string.access_camera, R.string.access_notifications_title, R.string.access_exact_title,
                    R.string.access_listener_title, R.string.assistant_title).map { robot.text(it) }
                robot.waitFor(robot.text(R.string.access_microphone))
                val shown = robot.texts().toMutableList()
                val systemSettings = robot.text(R.string.access_system_settings)
                var scrolls = 0
                while (systemSettings !in shown && scrolls++ < 5) { robot.scrollForward(); shown += robot.texts().filter { it !in shown } }
                assertTrue("The page ends within 5 scrolls", systemSettings in shown)
                assertTrue(robot.text(R.string.access_note) in shown)
                assertEquals(emptyList<String>(), titles.filter { it !in shown })
                // One action for each access: no second link under a row.
                assertTrue(shown.none { it == robot.text(R.string.access_app_settings) || it == robot.text(R.string.access_request) })
                val technical = Regex("""[a-z]+\.[a-z_.]+|Android API|API \d+|android\.permission|Реализовано|Запланировано|[A-Z]+_[A-Z_]+|сценари|\b(?!(?:Alphy|Android|DeepSeek)\b)[A-Za-z]{3,}\b""")
                assertEquals(emptyList<String>(), shown.filter { technical.containsMatchIn(it) })
                robot.click(systemSettings)
                robot.waitUntil { monitor.hits == 1 }
            }
        } finally { robot.instrumentation.removeMonitor(monitor) }
    }

    /** An access that is still open comes first and asks Android with one tap. A given access is in the next group, and its tap opens the page of the app. */
    @Test fun aTapAsksOrOpensTheAndroidPage() {
        fixture.install()
        val context = robot.instrumentation.targetContext
        robot.automation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        // A revocation stops the test process, so the test takes an access that this device did not give yet.
        val open = listOf(R.string.access_camera to Manifest.permission.CAMERA, R.string.access_calendar to Manifest.permission.READ_CALENDAR,
            R.string.access_location to Manifest.permission.ACCESS_COARSE_LOCATION)
            .firstOrNull { context.checkSelfPermission(it.second) != PackageManager.PERMISSION_GRANTED }
        assumeTrue("the device gave each access", open != null)
        val label = robot.text(checkNotNull(open).first)
        val microphone = robot.text(R.string.access_microphone)
        val request = Instrumentation.ActivityMonitor(IntentFilter("android.content.pm.action.REQUEST_PERMISSIONS"), null, true)
        robot.instrumentation.addMonitor(request)
        val settings = robot.instrumentation.addMonitor(appSettings(), null, true)
        try {
            accessPage {
                robot.reveal(label)
                assertTrue(robot.bounds(robot.text(R.string.access_group_open)).top < robot.bounds(label).top)
                robot.click(label)
                robot.waitUntil { request.hits == 1 }
                assertEquals(0, settings.hits)
                robot.reveal(microphone)
                assertTrue(robot.bounds(robot.text(R.string.access_group_granted)).top < robot.bounds(microphone).top)
                robot.click(microphone)
                robot.waitUntil { settings.hits == 1 }
                assertEquals(1, request.hits)
            }
        } finally {
            robot.instrumentation.removeMonitor(request)
            robot.instrumentation.removeMonitor(settings)
        }
    }
}
