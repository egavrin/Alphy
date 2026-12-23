package com.alpha.assistant.ui

import android.Manifest
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.tools.ToolStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The controls of a goal page and of the settings of the background work, over the real store. */
class GoalPageWorkflowTest {
    private val fixture = ShellFixture("goal-page")
    private val robot = ShellRobot("goal-page")
    private val map = File(fixture.context.filesDir, "${fixture.store.databaseName}-my-map")
    private val model get() = checkNotNull(fixture.model)
    private val store get() = model.memoryStore
    private val seed by lazy { GoalSeed(store, checkNotNull(model.memoryPage.recipient)) }

    /** Without it, the first agreement opens the question of Android over the app. */
    @Before fun permit() = robot.instrumentation.uiAutomation
        .grantRuntimePermission(fixture.context.packageName, Manifest.permission.POST_NOTIFICATIONS)

    @After fun remove() {
        fixture.removeWithMemory()
        map.deleteRecursively()
    }

    private fun shell(test: (ActivityScenario<CloudTestActivity>, GoalDesk) -> Unit) {
        fixture.install()
        fixture.launch().use { scenario ->
            robot.waitUntil { !model.loading && model.accountProvider != null && model.memoryPage.suggestions.ready }
            store.connectedAccount = { model.memoryPage.recipient }
            lateinit var desk: GoalDesk
            scenario.onActivity { desk = ViewModelProvider(it)[GoalDesk::class.java] }
            test(scenario, desk)
        }
    }
    private fun click(label: Int, vararg args: Any) = robot.text(label, *args).let { robot.reveal(it, forward = null); robot.click(it) }
    private fun state(goal: AgentGoal) = seed.now(goal).state
    private fun healthGoal() = seed.run { agree(MemoryArea.HEALTH); goal("Synthetic sleep goal", MemoryArea.HEALTH) }

    @Test fun pauseFinishAndDeleteAreThreeActions() = shell { scenario, desk ->
        val goal = healthGoal()
        scenario.onActivity { desk.showAgent(model, goal.fact.id) }
        robot.waitFor(robot.text(R.string.goalwork_active))
        click(R.string.goalwork_pause)
        robot.waitFor(robot.text(R.string.goalwork_paused))
        assertEquals(GoalState.PAUSED, state(goal))
        click(R.string.goal_resume)
        robot.waitFor(robot.text(R.string.goalwork_active))
        click(R.string.goalwork_finish)
        robot.waitFor(robot.text(R.string.goalwork_finished))
        assertEquals(GoalState.FINISHED, state(goal))
        assertNull("A finished goal has no pause.", robot.find(robot.text(R.string.goalwork_pause)))
        click(R.string.goalwork_reopen)
        robot.waitUntil { state(goal) == GoalState.ACTIVE }
        click(R.string.goalwork_delete)
        robot.waitFor(robot.text(R.string.memory_delete_title))
        assertEquals("The deletion waits for its own answer.", 1, store.agentGoals().size)
        robot.click(robot.text(R.string.memory_delete))
        robot.waitUntil { store.agentGoals().isEmpty() && store.list().isEmpty() }
        robot.waitFor(robot.text(R.string.composer_label))
        assertFalse(desk.open)
    }

    @Test fun theStepsOfARunAreOnThePage() = shell { scenario, desk ->
        val goal = healthGoal()
        repeat(2) { seed.record("Synthetic night $it", MemoryArea.HEALTH) }
        fun steps(): List<String> {
            lateinit var found: List<String>
            scenario.onActivity { found = robot.nodes(it, merged = true).mapNotNull { node -> node.config.getOrNull(SemanticsProperties.StateDescription) } }
            return found
        }
        val done = robot.text(R.string.goalwork_step_done)
        val present = robot.text(R.string.goalwork_step_now)
        fun sent(count: Int) = robot.text(R.string.goalwork_can_close) + " " +
            fixture.context.resources.getQuantityString(R.plurals.goalwork_requests, count, count, "OpenAI")
        seed.running(goal, RunStep.BUILD, 3) { run ->
            scenario.onActivity { desk.showAgent(model, goal.fact.id) }
            robot.waitFor(robot.text(R.string.goalwork_build_now))
            assertEquals(listOf(done, done, present, robot.text(R.string.goalwork_step_next)), steps())
            for (label in listOf(R.string.goalwork_records_done, R.string.goalwork_decide_done, R.string.run_app, R.string.goalwork_save_next)) robot.waitFor(robot.text(label))
            robot.waitFor(fixture.context.resources.getQuantityString(R.plurals.goalwork_records, 2, 2, robot.text(R.string.talk_of_health)))
            robot.reveal(sent(3))
            assertTrue(store.countRequest(run))
            AgentRuns.report(run.occurrence, RunStep.SAVE, 4)
            robot.waitFor(robot.text(R.string.goalwork_save_now))
            robot.waitFor(sent(4))
            assertEquals(listOf(done, done, done, present), steps())
            // The row of the ledger follows each request of the open run.
            robot.reveal(fixture.context.resources.getQuantityString(R.plurals.goalwork_sent_times, 2, 2, "OpenAI"))
            // A result with no mini-app comes with the first answer.
            AgentRuns.report(run.occurrence, RunStep.SAVE, 1)
            robot.waitFor(sent(1))
            assertEquals(listOf(done, done, present), steps())
        }
        robot.waitGone(robot.text(R.string.goalwork_save_now))
        robot.waitFor(robot.text(R.string.goalwork_state_preparing))
        assertNull("No step without a run.", robot.find(robot.text(R.string.agent_stop)))
    }

    @Test fun stopAndRetry() = shell { scenario, desk ->
        val goal = healthGoal()
        seed.running(goal, RunStep.DECIDE, 1) {
            scenario.onActivity { desk.showAgent(model, goal.fact.id) }
            robot.waitFor(robot.text(R.string.goalwork_decide_now))
            click(R.string.agent_stop)
            robot.waitFor(robot.text(R.string.goalwork_state_stopped))
            robot.waitFor(robot.text(R.string.goalwork_stopped_note))
            assertNull("The run ended.", AgentRuns.current.value)
        }
        assertEquals(RunFault(RunFailure.STOPPED, RunStep.DECIDE), seed.now(goal).fault)
        assertNull(store.nextRunDelay(System.currentTimeMillis() + MemoryAgenda.DAY))
        robot.reveal(robot.text(R.string.goalwork_retry_paid))
        click(R.string.goalwork_retry)
        robot.waitUntil { store.nextRunDelay(System.currentTimeMillis()) == 0L }
        robot.waitGone(robot.text(R.string.goalwork_state_stopped))
        assertNull(robot.find(robot.text(R.string.goalwork_retry_paid)))
    }

    /** The save has the store, so the tap on the old page comes after it. */
    @Test fun aStopDuringTheSaveShowsTheResult() = shell { scenario, desk ->
        val goal = healthGoal()
        seed.running(goal, RunStep.SAVE, 1) { run ->
            scenario.onActivity { desk.showAgent(model, goal.fact.id) }
            robot.waitFor(robot.text(R.string.agent_stop))
            robot.reveal(robot.text(R.string.agent_stop), forward = null)
            val saves = CountDownLatch(1)
            val tapped = CountDownLatch(1)
            val save = Thread {
                store.completeRun(run, seed.result(ResultKind.SCREEN, "Synthetic diary"), run.at) {
                    saves.countDown()
                    tapped.await(10, TimeUnit.SECONDS)
                }
            }
            save.start()
            assertTrue(saves.await(5, TimeUnit.SECONDS))
            robot.click(robot.text(R.string.agent_stop))
            robot.waitUntil { desk.busy }
            tapped.countDown()
            save.join(5_000)
            robot.waitFor("Synthetic diary")
            robot.waitFor(robot.text(R.string.goalwork_state_ready))
            assertNull(robot.find(robot.text(R.string.goalwork_state_stopped)))
        }
        assertEquals(GoalState.READY to null, seed.now(goal).run { state to fault })
    }

    @Test fun aLostConnectionNamesItself() = shell { scenario, desk ->
        seed.agree(MemoryArea.WORK, MemoryArea.LEARNING)
        fun open(goal: AgentGoal) {
            scenario.onActivity { desk.showAgent(model, goal.fact.id) }
            robot.waitFor(goal.fact.text)
            robot.waitFor(robot.text(R.string.goalwork_state_failed))
        }
        val lost = healthGoal()
        seed.fail(lost, RunFailure.UNKNOWN, RunStep.BUILD)
        open(lost)
        robot.waitFor(robot.text(R.string.goalwork_fault_unknown))
        robot.waitFor(robot.text(R.string.goalwork_decide_done))
        assertNull("The build did not end.", robot.find(robot.text(R.string.goalwork_build_done)))
        robot.reveal(robot.text(R.string.goalwork_retry))
        // The first answer of no use gets one more attempt with no tap.
        val refused = seed.goal("Synthetic work goal", MemoryArea.WORK)
        seed.fail(refused, RunFailure.INVALID, RunStep.DECIDE)
        open(refused)
        robot.waitFor(robot.text(R.string.run_invalid))
        robot.waitFor(robot.text(R.string.goalwork_records_done))
        assertNull(robot.find(robot.text(R.string.goalwork_decide_done)))
        assertNull(robot.find(robot.text(R.string.goalwork_retry)))
        val at = checkNotNull(seed.now(refused).wakeAt)
        seed.fail(refused, RunFailure.INVALID, RunStep.DECIDE, at)
        robot.waitFor(robot.text(R.string.goalwork_no_repeat))
        robot.reveal(robot.text(R.string.goalwork_retry))
        // A failure with no known step has the general text.
        val old = seed.goal("Synthetic exam goal", MemoryArea.LEARNING)
        seed.fail(old, RunFailure.UNKNOWN)
        open(old)
        robot.waitFor(robot.text(R.string.goalwork_wait_retry))
        assertNull(robot.find(robot.text(R.string.goalwork_records_done)))
    }

    /** Android starts no job without a network, so the ledger still has the goal as active. */
    @Test fun aDueGoalWithoutANetworkSaysThatItWaits() = shell { scenario, desk ->
        val goal = healthGoal()
        assertEquals(GoalState.ACTIVE to null, seed.now(goal).run { state to waits })
        scenario.onActivity { desk.showAgent(model, goal.fact.id) }
        robot.waitUntil(30_000) { robot.find(robot.text(R.string.goalwork_active)) != null }
        val before = robot.shell("settings get global airplane_mode_on")
        try {
            robot.shell("cmd connectivity airplane-mode enable")
            robot.waitUntil(20_000) { robot.find(robot.text(R.string.goalwork_state_network)) != null }
            robot.waitFor(robot.text(R.string.goalwork_wait_network))
            assertNull(robot.find(robot.text(R.string.goalwork_active)))
        } finally { if (before == "0") robot.shell("cmd connectivity airplane-mode disable") }
        robot.waitUntil(60_000) { robot.find(robot.text(R.string.goalwork_active)) != null }
        assertNull(robot.find(robot.text(R.string.goalwork_state_network)))
    }

    @Test fun theOpenPageSaysItWaitsAsTheWorkBecomesDue() = shell { scenario, desk ->
        seed.agree(MemoryArea.HEALTH)
        val before = robot.shell("settings get global airplane_mode_on")
        try {
            robot.shell("cmd connectivity airplane-mode enable")
            // A run starts two minutes after a new goal, so this one is due in twenty seconds.
            val saved = System.currentTimeMillis() - 100_000
            val goal = store.startGoal(store.writeTalk("Synthetic sleep goal", MemoryArea.HEALTH, saved, RecordType.GOAL),
                setOf(MemoryArea.HEALTH), null, null, saved)
            assertTrue(checkNotNull(goal.wakeAt) > System.currentTimeMillis())
            scenario.onActivity { desk.showAgent(model, goal.fact.id) }
            robot.waitFor(robot.text(R.string.goalwork_active))
            robot.waitUntil(40_000) { robot.find(robot.text(R.string.goalwork_state_network)) != null }
            robot.waitFor(robot.text(R.string.goalwork_wait_network))
        } finally { if (before == "0") robot.shell("cmd connectivity airplane-mode disable") }
    }

    @Test fun anAnswerGoesToTheGoalAndAnEditChangesItsWords() = shell { scenario, desk ->
        val goal = healthGoal()
        seed.complete(goal, seed.result(ResultKind.QUESTION, "Synthetic question", question = "Which nights were bad?"))
        assertEquals(Waits.ANSWER, seed.now(goal).waits)
        scenario.onActivity { desk.showAgent(model, goal.fact.id) }
        robot.waitFor("Which nights were bad?")
        robot.edit(robot.text(R.string.goalwork_answer_label), "Monday and Tuesday")
        robot.click(robot.text(R.string.composer_send))
        robot.waitUntil { seed.now(goal).waits != Waits.ANSWER }
        robot.waitGone("Which nights were bad?")
        assertTrue("The words stay out of the chat.", model.snapshot.conversations.isEmpty())
        robot.click(robot.text(R.string.goalwork_edit))
        robot.edit(robot.text(R.string.goalwork_edit), "Corrected sleep goal")
        robot.click(robot.text(R.string.goalwork_save))
        robot.waitUntil { seed.now(goal).fact.text == "Corrected sleep goal" }
        robot.waitFor("Corrected sleep goal")
    }

    @Test fun lessKeepsTheResultAndNotNeededClosesItButKeepsAUsedScreen() = shell { scenario, desk ->
        val goal = healthGoal()
        val diary = checkNotNull(seed.complete(goal, seed.result(ResultKind.SCREEN, "Synthetic diary")).result)
        store.useResult(goal.fact.id, diary.id, "note", "Slept seven hours", System.currentTimeMillis())
        scenario.onActivity { desk.showAgent(model, goal.fact.id, result = true) }
        robot.waitFor("Synthetic diary")
        click(R.string.goalwork_less)
        robot.waitUntil { seed.now(goal).less }
        assertNotNull(seed.now(goal).result)
        click(R.string.goalwork_unneeded)
        robot.waitUntil { seed.now(goal).result == null }
        robot.waitFor("Synthetic sleep goal")
        // A screen with words of the owner stays on the page of the goal.
        robot.reveal(robot.text(R.string.goalwork_past))
        robot.reveal("Synthetic diary")
    }

    /** The window gets its focus back and reads the goals again, while the first read of the page still runs. */
    @Test fun aReloadLosesNeitherTheResultToOpenNorTheDeletion() = shell { scenario, desk ->
        val goal = healthGoal()
        seed.complete(goal, seed.result(ResultKind.SCREEN, "Synthetic diary"))
        scenario.onActivity {
            desk.showAgent(model, goal.fact.id, result = true)
            desk.refresh(model, invalidate = true)
        }
        robot.waitFor(robot.text(R.string.goalwork_less))
        val fact = store.list().single { it.id == goal.fact.id }
        store.delete(fact.id, fact.revision)
        scenario.onActivity {
            desk.refresh(model, invalidate = true)
            desk.refresh(model, invalidate = true)
        }
        robot.waitUntil { !desk.open }
    }

    @Test fun anOldGoalSaysWhyItsLessonStops() = shell { scenario, desk ->
        store.setGoalsEnabled(true)
        for (text in listOf("Learn AI models at home", "Learn language models at work")) store.saveGoal(text)
        store.goalViews().forEach { store.setGoalDue(it.fact.id) }
        store.prepareGoals()
        val ready = store.goalViews().single { it.status == GoalStatus.READY }
        val twin = store.goalViews().single { it.fact.id != ready.fact.id }
        assertTrue(twin.duplicateLesson)
        scenario.onActivity { desk.show(model, twin.fact.id) }
        robot.waitFor(robot.text(R.string.goalwork_duplicate))
        // The owner finishes the same lesson on the map.
        MyMap(map).star(checkNotNull(ready.lesson).subject, "ai")
        assertTrue(store.goalViews().single { it.fact.id == ready.fact.id }.learned)
        scenario.onActivity { desk.show(model, ready.fact.id) }
        robot.waitFor(robot.text(R.string.goalwork_learned))
    }

    @Test fun anAgreementContinuesAnOldGoalWithItsEarlierResult() = shell { scenario, desk ->
        store.setGoalsEnabled(true)
        store.saveGoal("Learn AI models")
        store.setGoalDue(store.goalViews().single().fact.id)
        store.prepareGoals()
        val old = store.goalViews().single()
        scenario.onActivity { desk.show(model, old.fact.id) }
        robot.waitFor(robot.text(R.string.goal_device))
        robot.reveal(robot.text(R.string.talk_allow_ask))
        val label = robot.text(R.string.talk_allow, "|").substringBefore("|")
        fun allow() = robot.texts().find { it.startsWith(label) }
        while (allow() == null) check(robot.scrollForward())
        checkNotNull(allow()).let { robot.reveal(it, forward = null); robot.click(it) }
        robot.waitUntil { store.agentGoals().singleOrNull()?.fact?.id == old.fact.id }
        robot.waitUntil { desk.agent != null }
        robot.reveal(robot.text(R.string.goalwork_previous))
        robot.click(robot.text(R.string.goalwork_previous))
        robot.waitFor(checkNotNull(old.lesson).title)
    }

    @Test fun cloudMemoryGivesTheAgreementAndListsTheRuns() = shell { scenario, _ ->
        repeat(2) { store.writeTalk("Synthetic work note $it", MemoryArea.WORK) }
        val before = System.currentTimeMillis()
        val access = robot.text(R.string.access_title)
        store.setGoalsEnabled(false)
        robot.openAccess()
        robot.waitUntil { robot.toggle(access).isEnabled }
        assertTrue(robot.toggle(access).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        robot.click(robot.text(R.string.access_confirm_button))
        robot.switch(robot.text(R.string.access_prepare), true)
        robot.waitUntil { store.cloudRules().areas[MemoryArea.WORK]?.mode == CloudMode.PROACTIVE }
        assertFalse("Saved records need their own tap.", checkNotNull(store.cloudRules().areas[MemoryArea.WORK]).includeSaved)
        robot.switch(robot.text(R.string.talk_allow_saved, 2), true)
        robot.waitUntil { store.cloudRules().areas[MemoryArea.WORK]?.includeSaved == true }
        robot.waitUntil { store.goalsEnabled() }
        assertTrue("The agreement has the time of the tap.", checkNotNull(store.cloudRules().areas[MemoryArea.WORK]?.grantedAt) in before..System.currentTimeMillis())
        // The run uses the time of now, because the agreement is new.
        val now = System.currentTimeMillis()
        val goal = store.startGoal(store.writeTalk("Synthetic work goal", MemoryArea.WORK, now, RecordType.GOAL), setOf(MemoryArea.WORK), null, null, now)
        seed.complete(goal, seed.result(ResultKind.SCREEN, "Synthetic plan"), now + 3 * 60_000)
        assertEquals(goal.fact.id, store.runRecords().single().goal)
        click(R.string.access_runs)
        robot.waitUntil { robot.texts().any { robot.text(R.string.run_screen) in it } }
        assertFalse("The list has no private text.", robot.texts().any { "Synthetic" in it })
    }

    /** One mini-app in both places: the change on the goal page is there again after a new opening from Workspace. */
    @Test fun aPreparedMiniAppIsTheSameInTheAssistantAndInWorkspace() = shell { scenario, _ ->
        val tools = "${fixture.name}.db-tools.db"
        store.openTools = { ToolStore(fixture.context, tools) }
        val goal = seed.run { agree(MemoryArea.WORK); goal("Synthetic defect goal", MemoryArea.WORK) }
        val result = seed.app(goal, "Synthetic investigation", "agent-missed-defects")
        fun version() = ToolStore(fixture.context, tools).use { checkNotNull(it.tool(result.id)).stateVersion }
        scenario.onActivity { ViewModelProvider(it)[GoalDesk::class.java].refresh(model) }
        robot.waitFor("Synthetic investigation")
        click(R.string.goalwork_open)
        robot.reveal("Дальше")
        robot.click("Дальше")
        robot.waitUntil { version() == 2 }
        robot.reveal("Причины по порядку")
        assertTrue(seed.now(goal).opened)
        robot.back()
        robot.back()
        robot.click(robot.text(R.string.res_workspace))
        robot.reveal("Synthetic investigation")
        robot.click("Synthetic investigation")
        robot.reveal("Причины по порядку")
        assertEquals("The opening changes nothing.", 2, version())
        robot.reveal(robot.text(R.string.tool_open), forward = null)
        robot.click(robot.text(R.string.tool_open))
        robot.waitUntil { robot.find(goal.fact.text) == null && robot.find("Причины по порядку") != null }
    }

    /** The library is one for the phone, so only the profile of the owner lists an app that has facts of the owner. */
    @Test fun anotherProfileDoesNotSeeAPreparedMiniApp() = shell { scenario, _ ->
        val tools = "${fixture.name}.db-tools.db"
        store.openTools = { ToolStore(fixture.context, tools) }
        val goal = seed.run { agree(MemoryArea.WORK); goal("Synthetic defect goal", MemoryArea.WORK) }
        seed.app(goal, "Synthetic investigation", "agent-missed-defects")
        val app = "Почему дефекты пропущены"
        val own = model.memoryPage.space
        val pupil = store.createSpace(SpaceKind.LEARNER, "Other test profile")
        fun open(space: MemorySpace) {
            scenario.onActivity { model.memoryPage.selectSpace(space) }
            robot.waitUntil { model.memoryPage.space.id == space.id && !model.memoryPage.busy }
        }
        fun library(query: String) = runBlocking { model.tools.searchLibrary(query, false) }.map { it.id }
        scenario.onActivity { model.tools.reload() }
        robot.click(robot.text(R.string.res_workspace))
        robot.reveal(app)
        open(pupil)
        robot.waitGone(app)
        assertNull(robot.find("Synthetic investigation"))
        robot.click(robot.text(R.string.mini_apps))
        robot.awaitFrames(30)
        assertNull(robot.find(app))
        assertTrue("The search of the library", library(app).isEmpty())
        // The app stays after its goal, and it stays with the owner.
        open(own)
        robot.waitFor(app)
        assertEquals(1, library(app).size)
        store.delete(goal.fact.id, goal.fact.revision)
        scenario.onActivity { model.tools.reload() }
        open(pupil)
        robot.waitGone(app)
        open(own)
        robot.waitFor(app)
    }

    @Test fun theStopSwitchHidesTheGoalsAndStopsTheRuns() = shell { scenario, desk ->
        val goal = healthGoal()
        robot.openAccess()
        robot.switch(robot.text(R.string.goal_assistance), false)
        robot.waitUntil { !store.goalsEnabled() && !desk.busy }
        robot.click(robot.text(R.string.res_assistant))
        assertNull(runBlocking { store.reserveRun(System.currentTimeMillis() + MemoryAgenda.HOUR) })
        scenario.onActivity { desk.showAgent(model, goal.fact.id) }
        robot.awaitFrames(30)
        assertNull(robot.find(goal.fact.text))
        scenario.onActivity { desk.enable(model, true) }
        robot.waitUntil { store.goalsEnabled() && store.agentGoals().size == 1 }
    }
}
