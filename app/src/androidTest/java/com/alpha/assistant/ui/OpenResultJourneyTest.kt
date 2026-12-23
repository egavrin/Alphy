package com.alpha.assistant.ui

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import android.provider.Settings
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
        fixture.removeWithMemory()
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
                open(old)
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
        })[ShellViewModel::class.java]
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

    /** The list of Workspace over the goals that [seed] makes. The store stays open, because a run lives as long as its store. */
    private fun workspace(seed: GoalSeed.() -> Unit, test: GoalSeed.(ActivityScenario<MainActivity>) -> Unit) {
        fixture.install()
        val account = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
        MemoryStore(fixture.context, database).use { store ->
            val goals = GoalSeed(store, account).apply { agree(*personalAreas.toTypedArray()); seed() }
            prepareModel()
            ActivityScenario.launch(MainActivity::class.java).use {
                robot.waitFor(robot.text(R.string.res_workspace))
                robot.click(robot.text(R.string.res_workspace))
                robot.waitFor(robot.text(R.string.goalwork_list))
                goals.test(it)
            }
        }
    }

    /** The texts of the list from its top to its end, also those below the window. */
    private fun listed(scenario: ActivityScenario<MainActivity>): List<String> {
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        var texts = emptyList<String>()
        scenario.onActivity { activity ->
            val list = robot.nodes(activity).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "work_list" }
            texts = list?.let(::all).orEmpty().flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }
        }
        return texts
    }

    private fun backToTheList() {
        val list = robot.text(R.string.goalwork_list)
        repeat(2) { if (robot.find(list) == null) { robot.back(); robot.awaitFrames(30) } }
        robot.waitFor(list)
    }

    @Test fun theListShowsEachKindOfWork() {
        lateinit var running: AgentGoal
        workspace({
            // The newest goal is the last one of the list, so the order of the ledger is not the order of the list.
            goal("Learn synthetic words", MemoryArea.LEARNING).also { complete(it, result(ResultKind.SCREEN, "Opened words")); open(it) }
            fail(goal("Compare two synthetic jobs", MemoryArea.WORK), RunFailure.UNKNOWN, RunStep.BUILD)
            complete(goal("Plan a synthetic budget", MemoryArea.FINANCES), result(ResultKind.SCREEN, "New budget"))
            complete(goal("Prepare a synthetic checkup", MemoryArea.PEOPLE), result(ResultKind.QUESTION, "A question", question = "Which synthetic medicines?"))
            running = goal("Follow the synthetic sleep", MemoryArea.HEALTH)
        }) { scenario ->
            val titles = listOf("Follow the synthetic sleep", "Which synthetic medicines?", "New budget", "Compare two synthetic jobs", "Opened words")
            running(running, RunStep.BUILD, 2) {
                robot.waitUntil { listed(scenario).filter { it in titles } == titles }
                val step = robot.text(R.string.goal_step, 3, 4) + " · " + robot.text(R.string.goalwork_build_now)
                assertTrue(listed(scenario).containsAll(listOf(step, robot.text(R.string.agent_stop), robot.text(R.string.goalwork_state_failed))))
                val pages = listOf(robot.text(R.string.goalwork_build_now), robot.text(R.string.goalwork_answer_label), "Спросить про анализы",
                    robot.text(R.string.goalwork_fault_unknown), "Спросить про анализы")
                for ((title, page) in titles.zip(pages)) {
                    robot.reveal(title)
                    robot.click(title)
                    robot.waitFor(page)
                    backToTheList()
                }
                val stop = robot.text(R.string.agent_stop)
                robot.reveal(stop, forward = false)
                robot.click(stop)
                robot.waitUntil { robot.text(R.string.goalwork_state_stopped) in listed(scenario) }
                assertFalse(stop in listed(scenario))
                assertNull(AgentRuns.current.value)
            }
            assertEquals(RunFault(RunFailure.STOPPED, RunStep.BUILD), now(running).fault)
        }
    }

    @Test fun fourOpenedResultsFoldAndNewWorkDoesNot() {
        val opened = List(4) { "Opened result $it" }
        val fresh = List(4) { "New result $it" }
        workspace({
            // Seven areas have eight goals. An opened result waits until the next morning, so it is not due again.
            for ((index, title) in (opened + fresh).withIndex()) {
                val goal = goal("Synthetic goal $index", personalAreas.toList()[index % personalAreas.size])
                complete(goal, result(ResultKind.SCREEN, title))
                if (title in opened) open(goal)
            }
        }) { scenario ->
            robot.waitUntil { listed(scenario).containsAll(fresh) }
            assertEquals("Three opened results are visible.", 3, listed(scenario).count { it in opened })
            robot.reveal(robot.text(R.string.suggest_more))
            robot.click(robot.text(R.string.suggest_more))
            robot.waitUntil { listed(scenario).containsAll(opened + fresh) }
            assertFalse(robot.text(R.string.suggest_more) in listed(scenario))
        }
    }

    /** The process of the run ended, so its store is closed. The first look at the ledger repairs the goal. */
    @Test fun aLostProcessLeavesNoWorkInTheList() {
        workspace({
            val goal = goal("Follow the synthetic sleep", MemoryArea.HEALTH)
            MemoryStore(fixture.context, database).use { GoalSeed(it, account).reserve(goal) }
        }) { scenario ->
            robot.waitUntil { robot.text(R.string.goalwork_state_failed) in listed(scenario) }
            assertFalse(robot.text(R.string.goalwork_state_preparing) in listed(scenario))
            assertFalse(robot.text(R.string.agent_stop) in listed(scenario))
            robot.click("Follow the synthetic sleep")
            robot.waitFor(robot.text(R.string.goalwork_wait_retry))
            assertNull(robot.find(robot.text(R.string.goalwork_state_preparing)))
        }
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
