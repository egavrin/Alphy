package com.alpha.assistant.agent

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.provider.AlarmClock
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.alpha.assistant.R
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.seedOpenChat
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AgentChatWorkflowTest {
    @Test fun aDamagedActionHistoryDoesNotBlockChatOrEraseTheOriginal() {
        val fixture = ShellFixture("action-recovery")
        val robot = ShellRobot("action-recovery")
        val journal = "${fixture.store.databaseName}-agent.db"
        try {
            fixture.context.openOrCreateDatabase(journal, 0, null).use { db ->
                db.execSQL("CREATE TABLE plans (id TEXT PRIMARY KEY, conversation TEXT NOT NULL, process TEXT NOT NULL, body TEXT NOT NULL)")
                db.execSQL("INSERT INTO plans VALUES('plan','reading','previous','unreadable')")
                db.version = 2
            }
            fixture.install()
            fixture.seedChat("reading", "Reading", "Reading notes", selected = true)
            fixture.launch().use {
                robot.waitFor("Reading notes")
                robot.waitFor(robot.text(R.string.res_history_failed))
                robot.click(robot.text(R.string.retry))
                robot.waitFor(robot.text(R.string.res_history_failed))
                robot.edit(robot.text(R.string.composer_label), "What is an orbit?")
                robot.click(robot.text(R.string.composer_send))
                robot.waitFor("Fixture response")
                assertEquals(1, fixture.provider.calls)
                fixture.context.openOrCreateDatabase(journal, 0, null).use { db ->
                    db.rawQuery("SELECT body FROM plans", null).use { rows ->
                        assertTrue(rows.moveToFirst())
                        assertEquals("unreadable", rows.getString(0))
                    }
                }
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase(journal)
        }
    }

    @Test fun timedReminderRemainsAnAutomationDraft() {
        val fixture = ShellFixture("agent-timed-reminder")
        val robot = ShellRobot("agent-timed-reminder")
        try {
            fixture.provider.automationDraft = """
                {"name":"Call","trigger":{"type":"schedule","repeat":"once","date":"2030-01-02","time":"08:00","zone":"device","exact":true},
                "conditions":{},"actions":[{"id":"task","capability":"agent.run","args":{"instruction":"Remind me to call the clinic."}}]}
            """.trimIndent()
            fixture.install()
            fixture.launch().use {
                robot.edit(robot.text(R.string.composer_label), "Remind me to call the clinic on January 2, 2030 at 08:00.")
                robot.click(robot.text(R.string.composer_send))
                robot.waitFor(robot.text(R.string.automation_agent_proposal))
                assertEquals(1, fixture.provider.calls)
                assertFalse(checkNotNull(fixture.provider.lastRequest).agentPlan)
            }
        } finally { fixture.remove() }
    }

    @Test fun currentPhoneRequestOpensReviewAndOnlyApprovalChangesLocalMemory() {
        val fixture = ShellFixture("agent-chat")
        val robot = ShellRobot("agent-chat")
        val memoryName = "${fixture.store.databaseName}-memory.db"
        try {
            MemoryStore(fixture.context, memoryName).use { memory ->
                memory.saveExplicitFact("Favorite color is blue")
                fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Change my memory of my favorite color to green", "Change my memory of my favorite color to green"))
                fixture.provider.agentProposal = """
                    {"steps":[{"function":"memory.write","args":{"match":"Favorite color","text":"Favorite color is green"}}]}
                """.trimIndent()
                fixture.install()
                fixture.launch().use {
                    robot.edit(robot.text(R.string.composer_label), "Change my memory of my favorite color to green")
                    robot.click(robot.text(R.string.composer_send))
                    robot.waitFor(robot.text(R.string.agent_plan_title))
                    robot.reveal(robot.text(R.string.agent_execute))
                    robot.captureStep("action-review")
                    assertEquals("Favorite color is blue", memory.list().single().text)
                    assertEquals(2, fixture.provider.calls)
                    val outbound = checkNotNull(fixture.provider.lastRequest).turns.single().text
                    assertFalse(outbound.contains(memory.list().single().id))
                    assertFalse(outbound.contains("Favorite color is blue"))
                    val journal = fixture.context.getDatabasePath("${fixture.store.databaseName}-agent.db")
                    assertFalse(journal.readBytes().toString(Charsets.ISO_8859_1).contains("Favorite color is blue"))
                    robot.click(robot.text(R.string.agent_execute))
                    robot.reveal(robot.text(R.string.agent_completed))
                    robot.captureStep("action-complete")
                    assertEquals("Favorite color is green", memory.list().single().text)
                    assertEquals(2, fixture.provider.calls)
                    val page = checkNotNull(fixture.model).memoryPage
                    val saved = memory.list().single()
                    robot.instrumentation.runOnMainSync { page.requestDelete(saved); page.confirmDelete() }
                    robot.waitUntil { !page.busy && memory.list().isEmpty() }
                    val plan = checkNotNull(fixture.model).agent.plan
                    assertFalse(plan.toString().contains("Favorite color is blue"))
                    assertFalse(plan.toString().contains("Favorite color is green"))
                    assertFalse(journal.readBytes().toString(Charsets.ISO_8859_1).contains("Favorite color is green"))
                    fixture.context.openOrCreateDatabase(journal.name, 0, null).use { db ->
                        assertEquals(1, db.rawQuery("SELECT count(*) FROM plans", null).use { c -> c.moveToFirst(); c.getInt(0) })
                    }
                }
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase(memoryName)
            fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        }
    }

    @Test fun cancellingSendsNothingAndOpeningClockDoesNotClaimATimerWasSet() {
        val fixture = ShellFixture("timer-review")
        val robot = ShellRobot("timer-review")
        val request = "Set a five-minute timer"
        val handoffs = mutableListOf<Int>()
        // Read the app locale after the activity applies it, including on a cold launch.
        val summary by lazy { robot.text(R.string.res_timer_handoff, robot.text(R.string.res_minutes, 10)) }
        val clock = object : Instrumentation.ActivityMonitor() {
            override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult? {
                if (intent.action != AlarmClock.ACTION_SET_TIMER) return null
                handoffs += intent.getIntExtra(AlarmClock.EXTRA_LENGTH, -1)
                return Instrumentation.ActivityResult(Activity.RESULT_OK, null)
            }
        }
        try {
            robot.instrumentation.addMonitor(clock)
            fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence(request, "five-minute"))
            fixture.provider.agentProposal = """{"steps":[{"function":"clock.setTimer","args":{"seconds":300}}]}"""
            fixture.install()
            fixture.launch().use { scenario ->
                fun ask() {
                    robot.edit(robot.text(R.string.composer_label), request)
                    robot.click(robot.text(R.string.composer_send))
                    robot.waitFor(robot.text(R.string.agent_execute))
                }
                ask()
                robot.captureStep("timer-review")
                robot.click(robot.text(R.string.cancel))
                robot.waitGone(robot.text(R.string.agent_execute))
                robot.waitFor(robot.text(R.string.res_action_cancelled))
                robot.captureStep("timer-cancelled")
                assertTrue(handoffs.isEmpty())
                ask()
                val correction = "Set a ten-minute timer instead"
                fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence(correction, "ten-minute"))
                fixture.provider.agentProposal = """{"steps":[{"function":"clock.setTimer","args":{"seconds":600}}]}"""
                val composer = robot.text(R.string.composer_label)
                val instruction = robot.text(R.string.agent_edit_instruction)
                val draft = "Keep this separate draft"
                robot.edit(composer, draft)
                robot.click(robot.text(R.string.agent_edit))
                robot.waitFor(instruction)
                assertNull(robot.find(composer))
                assertNull(robot.find(robot.text(R.string.agent_execute)))
                robot.edit(instruction, "Discard this change")
                robot.click(robot.text(R.string.res_cancel_edit))
                robot.waitFor(draft)
                assertEquals(draft, robot.field(composer).text?.toString())
                robot.click(robot.text(R.string.agent_edit))
                val gate = CompletableDeferred<Unit>().also { fixture.provider.gate = it }
                robot.edit(instruction, "Wait until the afternoon")
                robot.click(robot.text(R.string.agent_revise))
                robot.waitFor(robot.text(R.string.res_action_revising))
                robot.click(robot.text(R.string.composer_stop))
                gate.complete(Unit)
                fixture.provider.gate = null
                robot.waitFor(robot.text(R.string.agent_execute))
                robot.waitFor(robot.text(R.string.res_minutes, 5))
                assertEquals(draft, robot.field(composer).text?.toString())
                assertTrue(handoffs.isEmpty())
                robot.click(robot.text(R.string.agent_edit))
                robot.edit(instruction, correction)
                scenario.recreate()
                robot.waitFor(correction)
                assertEquals(correction, robot.field(instruction).text?.toString())
                robot.captureStep("timer-edit")
                robot.click(robot.text(R.string.agent_revise))
                robot.waitFor(robot.text(R.string.agent_execute))
                assertEquals(draft, robot.field(composer).text?.toString())
                robot.waitFor(fixture.context.getString(R.string.res_minutes, 10))
                assertTrue(handoffs.isEmpty())
                robot.captureStep("timer-corrected")
                robot.click(robot.text(R.string.agent_execute))
                robot.waitFor(robot.text(R.string.agent_launched))
                robot.captureStep("timer-opened")
                assertNull(robot.find(robot.text(R.string.agent_completed)))
                assertEquals(listOf(600), handoffs)
                scenario.recreate()
                robot.waitFor(robot.text(R.string.agent_launched))
                assertNull(robot.find(robot.text(R.string.agent_completed)))
                assertEquals(listOf(600), handoffs)
                robot.click(robot.text(R.string.agent_close))
                robot.waitGone(robot.text(R.string.agent_plan_title))
                robot.waitFor(summary)
                robot.waitGone(robot.text(R.string.agent_plan_ready))
                robot.captureStep("timer-history")
                robot.waitUntil {
                    fixture.store.load().conversations.single().messages.lastOrNull()?.text == summary
                }
            }
            fixture.store.seedOpenChat(fixture.store.load().conversations.single().id)
            fixture.launch().use {
                robot.waitFor(summary)
                robot.waitFor(robot.text(R.string.res_action_cancelled))
                robot.waitFor(robot.text(R.string.composer_label))
                robot.awaitFrames(20)
                assertNull(robot.find(robot.text(R.string.agent_plan_title)))
                assertEquals(listOf(600), handoffs)
            }
        } finally {
            robot.instrumentation.removeMonitor(clock)
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        }
    }

    @Test fun sharedVerbProducesTwoOrderedAlarmStepsInReview() {
        val fixture = ShellFixture("agent-shared-verb")
        val robot = ShellRobot("agent-shared-verb")
        val request = "Set alarms for 7:00 AM and 9:00 AM."
        try {
            fixture.provider.devicePlanSteps = listOf(
                PhoneActionEvidence(request, "7:00 AM"), PhoneActionEvidence(request, "9:00 AM"))
            fixture.provider.agentProposal = """
                {"steps":[{"function":"clock.setAlarm","args":{"hour":7,"minute":0}},
                {"function":"clock.setAlarm","args":{"hour":9,"minute":0}}]}
            """.trimIndent()
            fixture.install()
            fixture.launch().use { activity ->
                robot.edit(robot.text(R.string.composer_label), request)
                robot.click(robot.text(R.string.composer_send))
                robot.waitFor(robot.text(R.string.agent_plan_title))
                robot.captureStep("alarms-review")
                activity.onActivity {
                    val plan = checkNotNull(fixture.model?.agent?.plan)
                    assertEquals(AgentPhase.REVIEW, plan.phase)
                    assertEquals(listOf(7, 9), plan.steps.map { it.command.args().getInt("hour") })
                }
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        }
    }

    @Test fun aModelCannotAddAnUnrequestedClockActionToAMemoryPlan() {
        val fixture = ShellFixture("agent-unrequested-action")
        val robot = ShellRobot("agent-unrequested-action")
        try {
            fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Change my memory of my favorite color to green", "Change my memory of my favorite color to green"))
            fixture.provider.agentProposal = """
                {"steps":[{"function":"memory.write","args":{"text":"Unrequested fact"}},
                {"function":"clock.setAlarm","args":{"hour":7,"minute":0}}]}
            """.trimIndent()
            fixture.install()
            fixture.launch().use {
                robot.edit(robot.text(R.string.composer_label), "Change my memory of my favorite color to green")
                robot.click(robot.text(R.string.composer_send))
                robot.waitFor(robot.text(R.string.agent_plan_error))
                assertEquals(3, fixture.provider.calls)
                assertNull(robot.find(robot.text(R.string.agent_execute)))
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-memory.db")
            fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        }
    }

    @Test fun unrequestedDailyRecurrenceCannotEnterReview() {
        val fixture = ShellFixture("agent-unrequested-repeat")
        val robot = ShellRobot("agent-unrequested-repeat")
        try {
            fixture.provider.devicePlanSteps = listOf(PhoneActionEvidence("Create a calendar event for a single visit", "Create a calendar event for a single visit"))
            fixture.provider.agentProposal = """
                {"steps":[{"function":"calendar.createOwned","args":{"calendar":"Work","title":"Visit",
                "start":1893485700000,"end":1893487500000,"timeZone":"UTC","reminderMinutes":15,"repeatDaily":true}}]}
            """.trimIndent()
            fixture.install()
            fixture.launch().use {
                robot.edit(robot.text(R.string.composer_label), "Create a calendar event for a single visit")
                robot.click(robot.text(R.string.composer_send))
                robot.waitFor(robot.text(R.string.agent_plan_error))
                assertEquals(3, fixture.provider.calls)
                assertNull(robot.find(robot.text(R.string.agent_execute)))
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-memory.db")
            fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        }
    }
}
