package com.alpha.assistant.ui

import android.Manifest
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.memory.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate

/** «Доступ ИИ к памяти» in the real shell: its sentence, its switches, the ways to it, and the pages beside it. */
class MemoryAccessPageWorkflowTest {
    private val fixture = ShellFixture("access-page")
    private val robot = ShellRobot("access-page")
    private val database = "${fixture.store.databaseName}-memory.db"
    private val model get() = checkNotNull(fixture.model)
    private val store get() = model.memoryStore
    private val account by lazy { MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity())) }
    private val access get() = robot.text(R.string.access_title)
    private val health get() = robot.text(MemoryArea.HEALTH.label)
    private val work get() = robot.text(MemoryArea.WORK.label)

    /** Without it, the first agreement opens the question of Android over the app. */
    @Before fun permit() = robot.instrumentation.uiAutomation
        .grantRuntimePermission(fixture.context.packageName, Manifest.permission.POST_NOTIFICATIONS)

    @After fun remove() = fixture.removeWithMemory()

    private fun seed(change: MemoryStore.() -> Unit) = MemoryStore(fixture.context, database).use { it.change() }
    private fun MemoryStore.open(vararg areas: MemoryArea, mode: CloudMode = CloudMode.AUTOMATIC) =
        changeAreas(cloudRules().version, areas.toSet(), CloudRule(mode, account), account)
    private fun shell(test: (ActivityScenario<CloudTestActivity>) -> Unit) = fixture.launch().use { scenario ->
        robot.waitUntil { !model.loading && !model.memoryPage.busy }
        test(scenario)
    }
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun status(id: Int, vararg args: Any) = robot.waitFor(robot.text(id, *args))
    private fun checked(id: Int) = robot.toggle(robot.text(id)).isChecked
    private fun saved() = robot.waitUntil { !model.memoryPage.busy }

    @Test fun fullAccessTakesThreeTapsRemovalTakesOneAndAPrivateRecordStaysPrivate() {
        fixture.install()
        seed {
            saveExplicitFact("Synthetic open note", details = MemoryDetails(MemoryArea.WORK, confirmed = true))
            val secret = saveExplicitFact("Synthetic private note", details = MemoryDetails(MemoryArea.WORK, confirmed = true))
            changeCloudRule(cloudRules().version, MemoryArea.WORK, secret, CloudRule.device, account)
        }
        shell {
            click(R.string.res_memory)
            status(R.string.access_none)
            // Three taps: the status line, the switch, and the button of the sheet.
            robot.tapAction(access)
            robot.waitUntil { robot.toggle(access).isEnabled }
            assertTrue(robot.toggle(access).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            status(R.string.access_confirm, "OpenAI")
            robot.back()
            robot.waitGone(robot.text(R.string.access_confirm_button))
            assertTrue("Only the button of the sheet gives the access.", store.cloudRules().areas.isEmpty())
            assertTrue(robot.toggle(access).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click(R.string.access_confirm_button)
            status(R.string.access_except, "OpenAI", robot.text(R.string.access_records))
            fun modes() = store.list().associate { it.text to store.cloudRules().mode(it, account) }
            assertEquals(personalAreas.associateWith { CloudMode.AUTOMATIC }, store.cloudRules().areas.mapValues { it.value.mode })
            assertEquals(mapOf("Synthetic open note" to CloudMode.AUTOMATIC, "Synthetic private note" to CloudMode.DEVICE), modes())
            assertTrue(checked(R.string.access_answers))
            // One tap.
            robot.switch(access, false)
            status(R.string.access_none)
            assertTrue(modes().values.all { it == CloudMode.DEVICE })
            assertNull("A closed memory needs no other choice.", robot.find(robot.text(R.string.access_answers)))
            // The mark of the person is there also after the next opening.
            assertTrue(robot.toggle(access).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click(R.string.access_confirm_button)
            status(R.string.access_except, "OpenAI", robot.text(R.string.access_records))
            assertEquals(CloudMode.DEVICE, modes()["Synthetic private note"])
            // The record with its own rule has a row, which leads to it and to the item that changes the rule.
            robot.reveal(robot.text(R.string.access_own))
            click(R.string.access_own)
            robot.click("Synthetic private note")
            status(R.string.access_record_hidden)
            click(R.string.access_record_menu)
            assertTrue(checked(R.string.access_hide))
            click(R.string.access_hide)
            robot.waitGone(robot.text(R.string.access_record_hidden))
            assertEquals(CloudMode.AUTOMATIC, modes()["Synthetic private note"])
        }
    }

    @Test fun anAreaWithAnotherModeNamesItAndTheCommonChoiceIsEmpty() {
        fixture.install()
        seed { open(*(personalAreas - MemoryArea.HEALTH).toTypedArray()); agree(MemoryArea.WORK, account, false, System.currentTimeMillis()) }
        shell {
            robot.openAccess()
            status(R.string.access_except, "OpenAI", health)
            assertFalse(checked(R.string.access_answers) || checked(R.string.access_prepare) || checked(R.string.access_ask_each))
            robot.reveal(work)
            assertEquals("Work names its mode.", 1, rowTexts(work).count { it == robot.text(R.string.access_prepare) })
            robot.captureStep("mixed")
            // One choice makes the open areas equal, and the closed area stays closed.
            robot.switch(robot.text(R.string.access_answers), true)
            saved()
            val rules = store.cloudRules()
            assertEquals(CloudMode.AUTOMATIC, rules.areas[MemoryArea.WORK]?.mode)
            assertNotEquals(CloudMode.AUTOMATIC, rules.areas[MemoryArea.HEALTH]?.mode)
            robot.reveal(work)
            assertEquals("A common mode needs no second line.", listOf(work), rowTexts(work).distinct())
            // An area joins with the common choice.
            robot.switch(health, true)
            status(R.string.access_all, "OpenAI")
        }
    }

    @Test fun preparationIsAnAgreementAndSavedRecordsNeedTheirOwnTap() {
        fixture.install()
        seed {
            setGoalsEnabled(false)
            writeTalk("Synthetic work note", MemoryArea.WORK)
            open(*personalAreas.toTypedArray())
        }
        shell {
            robot.openAccess()
            robot.reveal(robot.text(R.string.goal_assistance))
            assertFalse(robot.toggle(robot.text(R.string.goal_assistance)).isChecked)
            robot.switch(robot.text(R.string.access_prepare), true)
            saved()
            assertTrue(store.cloudRules().areas.values.all { it.mode == CloudMode.PROACTIVE && !it.includeSaved && checkNotNull(it.grantedAt) > 0 })
            assertEquals(personalAreas.toSet(), store.cloudRules().areas.keys)
            robot.waitUntil { store.goalsEnabled() }
            val include = robot.text(R.string.talk_allow_saved, 1)
            robot.reveal(include, forward = null)
            assertFalse(robot.toggle(include).isChecked)
            robot.switch(include, true)
            saved()
            assertTrue(store.cloudRules().areas.values.all(CloudRule::includeSaved))
            robot.captureStep("prepare")
        }
    }

    @Test fun anOldPageCannotChangeNewerRules() {
        fixture.install()
        seed { open(*personalAreas.toTypedArray()) }
        shell {
            robot.openAccess()
            status(R.string.access_all, "OpenAI")
            // Another window closes Health after this page read the rules.
            seed { changeAreas(cloudRules().version, setOf(MemoryArea.HEALTH), CloudRule.device, account) }
            robot.reveal(work)
            assertTrue(robot.toggle(work).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            status(R.string.access_except, "OpenAI", health)
            assertEquals("The tap on the old page changed nothing.", CloudMode.AUTOMATIC, store.cloudRules().areas[MemoryArea.WORK]?.mode)
        }
    }

    @Test fun anotherKeyClosesTheMemoryUntilANewTap() {
        fixture.install()
        seed { open(*personalAreas.toTypedArray()) }
        shell { scenario ->
            status(R.string.access_all, "OpenAI")
            check(fixture.keys.save("another-synthetic-key", AiProvider.OPENAI).isSuccess)
            scenario.recreate()
            robot.waitGone(robot.text(R.string.access_all, "OpenAI"))
            robot.openAccess()
            status(R.string.access_none_key)
            assertFalse(checked(R.string.access_title))
            robot.captureStep("another-key")
        }
    }

    @Test fun theStatusOpensThePageFromTheChatAndFromSettingsAndBackReturns() {
        fixture.install()
        seed { open(MemoryArea.WORK) }
        shell { scenario ->
            val only = robot.text(R.string.access_only, "OpenAI", work)
            robot.waitFor(only)
            robot.click(only)
            robot.toggle(access)
            robot.back()
            robot.waitFor(robot.text(R.string.cloud_pause))
            assertTrue(robot.composed(scenario, "desktop"))
            // «Данные и сервисы» has the same line.
            robot.openSettings(scenario, R.string.res_privacy)
            robot.click(only)
            robot.toggle(access)
            click(R.string.res_memory_back)
            robot.reveal(robot.text(R.string.res_device_scope))
            robot.back()
            // The row of Settings opens the one page with the settings of Memory, which keeps the name.
            robot.reveal(robot.text(R.string.memory_title), forward = null)
            robot.click(robot.text(R.string.memory_title))
            status(R.string.vault_preferences)
            robot.reveal(robot.text(R.string.settings_name_label))
            robot.back()
            robot.waitUntil { robot.composed(scenario, "settings-menu") }
            // The tab of Memory opens its first page after that.
            robot.back()
            click(R.string.res_memory)
            status(R.string.res_your_memory)
        }
    }

    @Test fun aSmallerQuestionNamesItsAreasAndOffersAll() {
        fixture.install()
        val fact = "The Harbor project uses the north dock."
        seed {
            saveExplicitFact(fact, details = MemoryDetails(MemoryArea.WORK, confirmed = true))
            saveExplicitFact("Synthetic course note", details = MemoryDetails(MemoryArea.LEARNING, confirmed = true))
        }
        shell {
            val learning = robot.text(MemoryArea.LEARNING.label)
            click(R.string.res_memory)
            robot.reveal(learning)
            robot.click(learning)
            val ask = robot.text(R.string.vault_ask_area, learning)
            robot.reveal(ask)
            robot.click(ask)
            robot.edit(robot.text(R.string.composer_label), "north dock Harbor")
            click(R.string.composer_send)
            status(R.string.vault_searched, learning)
            robot.captureStep("nothing-found")
            click(R.string.vault_search_all)
            robot.waitFor(fact)
            assertNull(robot.find(robot.text(R.string.vault_search_all)))
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun aGoalRowNamesItsDayAndASimpleHealthNoteHasNoWarning() {
        fixture.install()
        val day = LocalDate.of(LocalDate.now().year + 1, 5, 31)
        seed { GoalSeed(this, account).goal("Synthetic exam goal", MemoryArea.LEARNING, day) }
        shell { scenario ->
            val learning = robot.text(MemoryArea.LEARNING.label)
            click(R.string.res_memory)
            val due = robot.text(R.string.vault_goal_day, "")
            fun line() = robot.texts().filter { due in it }.distinct()
            // The first card of Memory is the last record.
            robot.waitUntil { line().size == 1 }
            assertTrue(line().single(), "31" in line().single())
            // A chat without memory hides the day from the service and not from the owner.
            scenario.onActivity { model.memoryPage.changeTemporary(true); model.memoryPage.refresh() }
            robot.awaitFrames(5)
            saved()
            assertEquals(day, model.memoryPage.goalDays.values.single())
            scenario.onActivity { model.memoryPage.changeTemporary(false) }
            model.memoryStore.saveExplicitFact("Synthetic walk", details = MemoryDetails(MemoryArea.HEALTH, confirmed = true))
            scenario.onActivity { model.memoryPage.refresh() }
            robot.waitUntil { line().isEmpty() }
            robot.reveal(learning)
            robot.click(learning)
            robot.waitUntil { line().size == 1 }
            assertTrue(line().single(), "31" in line().single())
            robot.click("Synthetic exam goal")
            robot.waitUntil { robot.texts().any { due in it && robot.text(R.string.vault_recorded, "") in it } }
            robot.back()
            robot.back()
            robot.reveal(health)
            robot.click(health)
            robot.click("Synthetic walk")
            status(R.string.memory_edit)
            assertNull(robot.find(robot.text(R.string.res_health_note)))
        }
    }

    @Test fun theButtonsOfMemoryKeepTheirSizeWithALargeFont() {
        fixture.install(saveKey = false)
        shell { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale = 2f)) { AlphaTheme { AlphaShell(model) } }
                }
            }
            click(R.string.res_memory)
            status(R.string.res_your_memory)
            for (button in listOf(R.string.vault_options, R.string.res_list_menu, R.string.menu)) robot.awaitTarget(robot.text(button))
            robot.captureStep("large-font")
        }
    }

    /** The texts of the switch row of [label]. */
    private fun rowTexts(label: String): List<String> {
        fun texts(node: AccessibilityNodeInfo?): List<String> = if (node == null) emptyList()
            else listOfNotNull(node.text?.toString()) + (0 until node.childCount).flatMap { texts(node.getChild(it)) }
        return texts(robot.toggle(label))
    }
}
