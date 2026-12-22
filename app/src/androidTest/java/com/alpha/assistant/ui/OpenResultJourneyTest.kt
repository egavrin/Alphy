package com.alpha.assistant.ui

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.MainActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.memory.*
import com.alpha.assistant.surfaces.AssistantChat
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

/**
 * The way from a notice of Android to one result. The app has no activity and no model when the notice comes. A run without the notice
 * permission of Android does [withoutNoticesTheResultWaitsInTheAssistant], and a run with it does the others: a test cannot take the
 * permission away without the end of its own process.
 */
class OpenResultJourneyTest {
    private val fixture = ShellFixture("open-result")
    private val robot = ShellRobot("open-result")
    private val database = "${fixture.store.databaseName}-memory.db"
    private val manager = fixture.context.getSystemService(NotificationManager::class.java)
    private val noon = LocalDate.now().plusDays(1).atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @After fun remove() {
        manager.cancelAll()
        robot.instrumentation.runOnMainSync {
            Stage.entries.flatMap(ActivityLifecycleMonitorRegistry.getInstance()::getActivitiesInStage).forEach { it.finish() }
            AssistantChat.viewModelStore.clear()
        }
        fixture.awaitInterests()
        fixture.remove()
        for (part in listOf("memory", "agent", "courses", "interests")) fixture.context.deleteDatabase("${fixture.store.databaseName}-$part.db")
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    /** Two goals with a ready result in a store of a background job. The notice is about the first one. */
    private fun seed(reminders: Boolean = true): AgentGoal {
        fixture.install()
        val account = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
        return MemoryStore(fixture.context, database).use { store ->
            store.preferences.edit().putBoolean("reminders", reminders).commit()
            GoalSeed(store, account).run {
                agree(MemoryArea.HEALTH, MemoryArea.WORK)
                val old = goal("Собрать отчёт", MemoryArea.WORK)
                complete(old, result(ResultKind.SCREEN, "План отчёта"))
                store.openResult(old.fact.id, checkNotNull(now(old).result).id, System.currentTimeMillis())
                val goal = goal("Следить за сном", MemoryArea.HEALTH)
                complete(goal, result(ResultKind.SCREEN, "Дневник сна"))
            }.also { MemoryJobs.reconcile(store, deliver = true, now = noon) }
        }
    }

    /** The first activity of the process gets a new model of the fixture. */
    private fun prepareModel() {
        val app = fixture.context.applicationContext as Application
        robot.instrumentation.runOnMainSync { AssistantChat.viewModelStore.clear() }
        ViewModelProvider(AssistantChat, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = checkNotNull(CloudTestActivity.factory)(app) as T
        })[ShellViewModel::class.java].run { memoryStore.connectedAccount = { memoryPage.recipient } }
    }

    private fun notice(): Notification {
        robot.waitUntil { manager.activeNotifications.isNotEmpty() }
        return manager.activeNotifications.single().notification
    }

    private fun tapNotice() {
        robot.shell("cmd statusbar expand-notifications")
        val title = robot.text(R.string.notice_ready)
        lateinit var node: AccessibilityNodeInfo
        robot.waitUntil { robot.find(title)?.also { node = it } != null }
        assertTrue(generateSequence(node) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    @Test fun aTapOnTheNoticeOpensItsResult() {
        assumeTrue(MemoryJobs.noticesAllowed(fixture.context))
        val goal = seed()
        val notice = notice()
        assertEquals(robot.text(R.string.notice_ready), notice.extras.getString(Notification.EXTRA_TITLE))
        val shown = notice.extras.keySet().map { "${notice.extras.get(it)}" }
        assertTrue("The notice has private text: $shown", shown.none { goal.fact.text in it || "Дневник" in it || goal.fact.id in it })
        prepareModel()
        tapNotice()
        robot.waitFor("Дневник сна")
        robot.waitFor("Спросить про анализы")
        assertNull(robot.find("План отчёта"))
        robot.waitUntil { checkNotNull(fixture.model).memoryStore.agentGoals().single { it.fact.id == goal.fact.id }.opened }
        robot.back()
        robot.waitFor(goal.fact.text)
    }

    @Test fun theNoticeOfADeletedGoalOpensTheAssistant() {
        assumeTrue(MemoryJobs.noticesAllowed(fixture.context))
        val goal = seed()
        notice()
        MemoryStore(fixture.context, database).use { store -> store.agentGoals().single { it.fact.id == goal.fact.id }.fact.let { store.delete(it.id, it.revision) } }
        prepareModel()
        tapNotice()
        robot.waitFor(robot.text(R.string.composer_label))
        robot.awaitFrames(30)
        assertNull(robot.find("Дневник сна"))
        assertNull(robot.find(goal.fact.text))
        assertNull(checkNotNull(fixture.model).requestError)
    }

    @Test fun withoutNoticesTheResultWaitsInTheAssistant() {
        assumeFalse(MemoryJobs.noticesAllowed(fixture.context))
        val goal = seed()
        assertTrue(manager.activeNotifications.isEmpty())
        prepareModel()
        ActivityScenario.launch(MainActivity::class.java).use {
            robot.waitFor("Дневник сна")
            assertNull(robot.find("План отчёта"))
            robot.click(robot.text(R.string.goalwork_open))
            robot.waitFor("Спросить про анализы")
            robot.back()
            robot.waitFor(goal.fact.text)
            robot.reveal(robot.text(R.string.goalwork_notices_off))
            robot.reveal(robot.text(R.string.goalwork_notices_on))
            robot.click(robot.text(R.string.goalwork_notices_on))
            // The setting of Android for the notices of this app.
            val settings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).resolveActivity(fixture.context.packageManager).packageName
            robot.waitUntil { robot.instrumentation.uiAutomation.rootInActiveWindow?.packageName == settings }
            robot.back()
        }
    }
}
