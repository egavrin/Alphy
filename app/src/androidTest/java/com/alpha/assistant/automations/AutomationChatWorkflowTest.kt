package com.alpha.assistant.automations

import android.content.Intent
import com.alpha.assistant.R
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The automation of a chat: the card of a draft follows the stored automation, and «Создать в чате» opens a chat that is ready for the text. */
class AutomationChatWorkflowTest {
    private val fixture = ShellFixture("automation-chat")
    private val robot = ShellRobot("automation-chat")

    @After fun remove() = fixture.remove()

    private fun changed(change: (AutomationStore) -> Unit) {
        AutomationStore(fixture.context, "${fixture.name}.db-tools.db-automations.db").use(change)
        fixture.context.sendBroadcast(Intent(AutomationRuntime.CHANGED).setPackage(fixture.context.packageName))
    }

    @Test fun theCardFollowsTheAutomationFromTheDraftToOnAndOff() {
        fixture.provider.automationDraft = """{"name":"Полив","trigger":{"type":"interval","minutes":60},"conditions":{},
            "actions":[{"id":"notice","capability":"notification.post","args":{"title":"Полив","text":"Полейте растения."}}]}"""
        fixture.install()
        fixture.launch().use { scenario ->
            robot.edit(robot.text(R.string.composer_label), "Каждый час напоминай полить растения")
            robot.click(robot.text(R.string.composer_send))
            val proposal = robot.text(R.string.automation_agent_proposal)
            robot.waitFor(proposal)
            // Back closes the unchanged draft, and the chat keeps the way to it.
            robot.back()
            robot.waitGone(proposal)
            robot.waitFor("Полив")
            robot.waitFor(robot.text(R.string.automation_interval_summary, 60))
            robot.waitFor(robot.text(R.string.automation_draft))
            changed { assertTrue(it.rules().isEmpty()) }
            // The stored message holds the draft, so the card is there after a restart too.
            robot.waitUntil { fixture.store.load().conversations.single().messages.last().automationDraft != null }

            scenario.recreate()
            robot.click(robot.text(R.string.automation_open_draft))
            robot.waitFor(proposal)
            // Back in the dialog of a changed draft asks first.
            robot.edit(robot.text(R.string.automation_editor_name), "Полив цветов")
            robot.hideKeyboard(scenario)
            robot.back()
            robot.click(robot.text(R.string.automation_keep_editing))
            robot.waitFor(proposal)
            robot.click(robot.text(R.string.automation_editor_save))
            robot.waitFor(robot.text(R.string.automation_enable))
            robot.back()
            robot.waitGone(robot.text(R.string.automation_enable))
            robot.back()
            robot.waitFor(robot.text(R.string.automation_open))
            robot.waitFor("Полив цветов")
            robot.waitFor(robot.text(R.string.automation_draft))
            assertNull(robot.find(robot.text(R.string.automation_open_draft)))

            changed { store -> store.rules().single().let { store.approve(it.id, it.revision) } }
            robot.waitFor(robot.text(R.string.automation_enabled))
            assertNull(robot.find(robot.text(R.string.automation_draft)))
            changed { store -> assertTrue(store.pause(store.rules().single().id)) }
            robot.waitFor(robot.text(R.string.automation_paused))

            robot.click(robot.text(R.string.automation_open))
            robot.waitFor(robot.text(R.string.automation_rule_options))
            robot.back()
            robot.waitFor(robot.text(R.string.automation_open))
            changed { store -> store.rules().single().let { store.stopForDeletion(it.id, it.revision); store.removeStoppedRule(it.id, it.revision) } }
            // The draft of the chat stays after a deletion.
            robot.waitFor(robot.text(R.string.automation_open_draft))
        }
        assertEquals(1, fixture.provider.calls)
    }

    @Test fun createInChatOpensAnEmptyChatThatIsReadyForTheText() {
        fixture.seedChat("old", "Old chat", "Old message", selected = true)
        fixture.install()
        fixture.launch().use { scenario ->
            robot.waitFor("Old message")
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.automations))
            robot.awaitDrawerClosed(scenario)
            robot.click(robot.text(R.string.automation_create_chat))
            robot.waitUntil { robot.composedText(scenario, robot.text(R.string.automation_chat_prompt)) }
            robot.waitUntil { robot.keyboardTop(scenario) != null }
            assertTrue(robot.field(robot.text(R.string.composer_label)).isFocused)
            assertNull(robot.find("Old message"))
            assertNull("The chat has no start page", robot.find(robot.text(R.string.desktop_prompt)))
            assertEquals(0, fixture.provider.calls)
            robot.hideKeyboard(scenario)
            robot.back()
            robot.waitFor(robot.text(R.string.automation_create_chat))
        }
    }
}
