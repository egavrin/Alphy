package com.alpha.assistant.ui

import android.accessibilityservice.AccessibilityService
import android.app.Application
import android.content.Intent
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.MainActivity
import com.alpha.assistant.R
import com.alpha.assistant.automations.AutomationStore
import com.alpha.assistant.surfaces.AssistantChat
import com.alpha.assistant.surfaces.AssistantActivity
import com.alpha.assistant.tools.breaksInWord
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ShellNavigationWorkflowTest {
    private val fixture = ShellFixture("shell-navigation")
    private val robot = ShellRobot("shell-navigation")
    @Before fun install() = fixture.install()
    @After fun remove() = fixture.remove()

    private fun openSettings(scenario: ActivityScenario<*>) {
        robot.openDrawer(scenario)
        robot.click(robot.text(R.string.settings))
        robot.awaitDrawerClosed(scenario)
        robot.waitUntil { robot.composed(scenario, "settings-pane") }
    }

    // The shell applies an entry in its first frames, so the check waits 10 frames after the Desktop shows.
    private fun assertNoEntryApplied(scenario: ActivityScenario<*>) {
        robot.waitFor(robot.text(R.string.desktop_prompt))
        robot.awaitFrames(10)
        assertFalse(robot.composed(scenario, "settings-pane"))
    }

    @Test fun backLeavesSettingsThenChatThenApp() {
        fixture.seedChat("nav", "Nav fixture", "Nav fixture message", selected = true)
        fixture.launch().use { scenario ->
            robot.waitFor("Nav fixture message")
            openSettings(scenario)
            scenario.recreate()
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.back()
            robot.waitFor("Nav fixture message")
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
            robot.back()
            robot.waitGone("Nav fixture message")
            robot.waitUntil { fixture.model?.snapshot?.selectedId == null }
            robot.back()
            robot.waitUntil { scenario.state == Lifecycle.State.DESTROYED }
        }
    }

    @Test fun entryReplacesDestination() {
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.instrumentation.runOnMainSync { fixture.model!!.openSurface(null) }
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
            robot.back()
            robot.waitUntil { scenario.state == Lifecycle.State.DESTROYED }
        }
    }

    // Failure case: the model outlives the activity, so a new activity applies the old «Настройки» entry again.
    @Test fun newActivityAppliesNoOldEntry() {
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            robot.instrumentation.runOnMainSync { fixture.model!!.openSurface(null, settings = true) }
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.waitFor(robot.text(R.string.settings_ai))
            robot.back()
            robot.waitUntil { robot.composed(scenario, "settings-menu") }
            robot.back()
            robot.waitFor(robot.text(R.string.desktop_prompt))
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
        }
        // MainActivity gets the process-wide model, so the second launch gets the model of the first launch.
        val shared = checkNotNull(fixture.model)
        CloudTestActivity.factory = { shared }
        fixture.launch().use(::assertNoEntryApplied)
    }

    // Failure case: a launch from Recents repeats the extras of the old «Настройки» entry.
    @Test fun recentsLaunchAppliesNoEntry() = withSharedFixtureModel { app ->
        val intent = Intent(app, MainActivity::class.java).setAction(Intent.ACTION_MAIN).putExtra("settings", true)
            .addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)
        ActivityScenario.launch<MainActivity>(intent).use(::assertNoEntryApplied)
    }

    @Test fun taskRestoreSurvivesAHistoryLoadRetry() {
        fixture.seedChat("resume", "Saved task", "Resume this task")
        fixture.store.seedOpenChat("resume")
        val db = fixture.store.writableDatabase
        db.execSQL("ALTER TABLE conversations RENAME TO fixture_unavailable")
        fixture.launch().use {
            robot.waitFor(robot.text(R.string.load_failed))
            db.execSQL("ALTER TABLE fixture_unavailable RENAME TO conversations")
            robot.click(robot.text(R.string.retry))
            robot.waitFor("Resume this task")
        }
    }

    @Test fun notificationWinsOverThePendingTaskRestore() {
        fixture.seedChat("resume", "Saved task", "Saved task message", selected = true)
        fixture.seedChat("notice", "Notification target", "Notification message")
        val createModel = checkNotNull(CloudTestActivity.factory)
        CloudTestActivity.factory = { app -> createModel(app).also {
            check(it.loading)
            it.openAutomationConversation("notice")
        } }
        fixture.launch().use {
            robot.waitFor("Notification message")
            robot.waitGone("Saved task message")
        }
    }

    @Test fun notificationRefreshesTheTargetChatWhileTheTaskIsAlive() {
        fixture.seedChat("notice", "Notification target", "Original notification chat message")
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            assertTrue(fixture.store.appendAutomationMessage("notice", "result", 2,
                org.json.JSONObject().put("text", "New automation result").put("sources", org.json.JSONArray())))
            scenario.onActivity { checkNotNull(fixture.model).openAutomationConversation("notice") }
            robot.waitFor("Original notification chat message")
            robot.waitFor("New automation result")
        }
    }

    /** Each page of Settings has one bar: a back arrow and its title. The arrow and the Back of Android lead to the list, also after a direct entry. */
    @Test fun aSettingsPageHasOneWayBackToTheList() {
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            scenario.onActivity { checkNotNull(fixture.model).openSurface(null, settings = true) }
            robot.waitFor(robot.text(R.string.key_ready))
            val back = robot.text(R.string.goal_back)
            if (!robot.composed(scenario, "settings-menu")) {
                assertNull("no menu beside the arrow", robot.find(robot.text(R.string.menu)))
                assertNull("no second title", robot.find(robot.text(R.string.app_name)))
                assertTrue(robot.waitFor(robot.text(R.string.settings_ai)).isHeading)
                robot.assertTarget(back)
                robot.click(back)
                robot.waitUntil { robot.composed(scenario, "settings-menu") }
            }
            for (section in SettingsSection.entries) {
                robot.reveal(robot.text(section.label), forward = null)
                robot.click(robot.text(section.label))
                if (section == SettingsSection.Memory) {
                    // This row opens a page of Memory, and Back returns to the list, also while the page loads.
                    robot.waitFor(robot.text(R.string.vault_preferences))
                    robot.back()
                    robot.waitUntil { robot.composed(scenario, "settings-menu") }
                    continue
                }
                robot.waitUntil { robot.composed(scenario, "settings-detail") }
                assertEquals(section.name, 1, robot.composedTextFit(scenario, "settings-detail").count { it.first.trimEnd() == robot.text(section.label) })
                robot.back()
                robot.waitUntil { robot.composed(scenario, "settings-menu") }
            }
            robot.back()
            robot.waitFor(robot.text(R.string.desktop_prompt))
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
        }
    }

    /** The narrowest phone with the largest font of Android: each page of the shell breaks its lines between words. */
    @Test fun theLargestFontKeepsEachWordWhole() {
        fixture.seedChat("wide", "Nav fixture", "Nav fixture message")
        // With no key the AI page shows its guide, and the engine on the phone has all rows of the voice page.
        check(fixture.keys.clear().isSuccess)
        VoiceSettings(fixture.context, fixture.voiceStore).engine = VoiceEngineKind.PHONE
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            scenario.onActivity { activity ->
                val model = checkNotNull(fixture.model)
                activity.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) {
                        Box(Modifier.width(360.dp).fillMaxHeight().testTag("narrow-shell")) { AlphaTheme { AlphaShell(model) } }
                    }
                }
            }
            robot.waitUntil { robot.composed(scenario, "narrow-shell") && robot.composed(scenario, "desktop") }
            val broken = mutableListOf<String>()
            fun read(page: String) {
                robot.awaitFrames(30)
                scenario.onActivity { activity ->
                    for (node in robot.nodes(activity)) {
                        val layouts = mutableListOf<TextLayoutResult>()
                        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
                        for (layout in layouts) {
                            val text = layout.layoutInput.text.text
                            if ((0 until layout.lineCount - 1).any { breaksInWord(text, layout.getLineEnd(it)) }) broken += "$page: $text"
                        }
                    }
                }
            }
            read("start")
            openSettings(scenario)
            read("settings")
            for (section in listOf(SettingsSection.Ai, SettingsSection.Voice, SettingsSection.Appearance, SettingsSection.Access)) {
                robot.reveal(robot.text(section.label), forward = null)
                robot.click(robot.text(section.label))
                robot.waitUntil { robot.composed(scenario, "settings-detail") }
                read(section.name)
                robot.back()
                robot.waitUntil { robot.composed(scenario, "settings-menu") }
            }
            assertEquals(emptyList<String>(), broken)
        }
    }

    /** Back leaves the list of Settings to the screen that the person came from. */
    @Test fun backFromSettingsOpensTheScreenBefore() {
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.automations))
            robot.awaitDrawerClosed(scenario)
            openSettings(scenario)
            robot.click(robot.text(R.string.settings_appearance))
            robot.waitFor(robot.text(R.string.settings_theme))
            robot.back()
            robot.waitUntil { robot.composed(scenario, "settings-menu") }
            robot.back()
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
            assertTrue(robot.waitFor(robot.text(R.string.automations)).isVisibleToUser)
        }
    }

    @Test fun settingsAllowScreenshotsThroughBackNavigation() {
        fixture.launch().use { scenario ->
            assertFalse(robot.secure(scenario))
            openSettings(scenario)
            assertFalse(robot.secure(scenario))
            assertTrue(robot.automation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
            robot.waitUntil {
                assertFalse("Back navigation enabled screenshot protection", robot.secure(scenario))
                !robot.composed(scenario, "settings-pane")
            }
            robot.waitFor(robot.text(R.string.desktop_prompt))
        }
    }

    @Test fun compactAssistantReviewsAnAutomationDraftWithoutEnablingIt() {
        fixture.provider.automationDraft = """
            {"name":"Полив","trigger":{"type":"schedule","repeat":"daily","time":"20:00","zone":"device","exact":true},
            "conditions":{},"actions":[{"id":"task","capability":"agent.run","args":{"instruction":"Напомни полить растения."}}]}
        """.trimIndent()
        withCompactAssistant {
            robot.edit(robot.text(R.string.composer_label), "Каждый вечер в 20:00 напоминай полить растения")
            robot.click(robot.text(R.string.composer_send))
            robot.waitFor(robot.text(R.string.automation_agent_proposal))
            assertEquals(1, fixture.provider.calls)
            AutomationStore(fixture.context, checkNotNull(fixture.model).tools.automationDatabase).use {
                assertTrue(it.rules().isEmpty())
            }
            robot.reveal(robot.text(R.string.cancel), null)
            robot.click(robot.text(R.string.cancel))
            robot.waitGone(robot.text(R.string.automation_agent_proposal))
        }
    }

    @Test fun compactAssistantReviewsAModelSelectedMemoryFact() = withCompactAssistant {
        fixture.provider.memoryFact = "я предпочитаю краткие ответы"
        robot.edit(robot.text(R.string.composer_label), "Запомни: я предпочитаю краткие ответы")
        robot.click(robot.text(R.string.composer_send))
        robot.waitFor(robot.text(R.string.memory_text))
        robot.click(robot.text(R.string.memory_cancel))
        robot.click(robot.text(R.string.memory_discard))
        robot.waitGone(robot.text(R.string.memory_text))
        assertEquals(1, fixture.provider.calls)
    }

    private fun withCompactAssistant(test: () -> Unit) = withSharedFixtureModel { app ->
        ActivityScenario.launch<AssistantActivity>(Intent(app, AssistantActivity::class.java)).use { test() }
    }

    private fun withSharedFixtureModel(test: (Application) -> Unit) {
        val app = fixture.context.applicationContext as Application
        robot.instrumentation.runOnMainSync { AssistantChat.viewModelStore.clear() }
        val shared = ViewModelProvider(AssistantChat, object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>): T = checkNotNull(CloudTestActivity.factory)(app) as T
        })[ShellViewModel::class.java]
        try {
            assertSame(fixture.model, shared)
            test(app)
        } finally { robot.instrumentation.runOnMainSync { AssistantChat.viewModelStore.clear() } }
    }
}
