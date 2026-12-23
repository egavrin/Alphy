package com.alpha.assistant.ui

import android.Manifest
import android.content.res.Resources
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.memory.*
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

/**
 * The pages of the access to Memory in Russian, light and dark, with font scale 1.0, 1.5, and 2.0. In no picture a text is cut, broken, or on
 * another text. The pictures go to look/ in the external files directory.
 */
class MemoryAccessLookTest {
    private val fixture = ShellFixture("memory-access-look")
    private val robot = ShellRobot("memory-access-look")
    private val database = "${fixture.store.databaseName}-memory.db"
    private val account by lazy { MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity())) }
    private val model get() = checkNotNull(fixture.model)
    private val access get() = robot.text(R.string.access_title)
    private val faults = ArrayList<String>()

    @After fun remove() = fixture.removeWithMemory()

    private fun click(id: Int) = robot.click(robot.text(id))
    /** During a transition, the back action can go to the page below. */
    private fun back() { robot.awaitFrames(30); robot.back() }
    private fun open(name: String) { robot.reveal(name, forward = null); robot.click(name) }

    @Test fun thePagesOfTheAccess() {
        robot.automation.grantRuntimePermission(fixture.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        fixture.install()
        MemoryStore(fixture.context, database).use { store ->
            fun note(text: String, area: MemoryArea) = store.saveExplicitFact(text, details = MemoryDetails(area, confirmed = true))
            note("Аллергия на пенициллин", MemoryArea.HEALTH)
            note("Проект «Маяк»: встречаемся у северного причала", MemoryArea.WORK)
            store.writeTalk("Маме нравятся пионы", MemoryArea.PEOPLE)
            GoalSeed(store, account).goal("Подготовиться к экзамену по испанскому", MemoryArea.LEARNING, LocalDate.of(LocalDate.now().year + 1, 5, 31))
        }
        inEachVariant { scenario, file ->
            fun picture(name: String, root: String = "memory") {
                robot.awaitFrames(30)
                scenario.onActivity { activity -> TextCheck.read(robot, activity, root).faults.mapTo(faults) { "${file(name).name}: $it" } }
                robot.saveScreen(file(name))
            }
            fun toggle(label: String) = check(robot.toggle(label).performAction(AccessibilityNodeInfo.ACTION_CLICK))
            click(R.string.res_memory)
            robot.waitFor(robot.text(R.string.access_none))
            picture("01-home")
            click(R.string.vault_options)
            picture("02-menu")
            back()
            robot.tapAction(access)
            robot.waitUntil { robot.toggle(access).isEnabled }
            picture("03-access-off")
            toggle(access)
            robot.waitFor(robot.text(R.string.access_confirm_button))
            picture("04-confirm")
            click(R.string.access_confirm_button)
            robot.waitFor(robot.text(R.string.access_all, "OpenAI"))
            picture("05-access-on")
            robot.scrollForward()
            picture("06-access-end")
            robot.switch(robot.text(MemoryArea.HEALTH.label), false)
            robot.switch(robot.text(R.string.access_prepare), true)
            robot.reveal(robot.text(R.string.access_prepare), forward = null)
            picture("07-prepare")
            store { changeAreas(cloudRules().version, setOf(MemoryArea.WORK), CloudRule(CloudMode.AUTOMATIC, account), account) }
            scenario.onActivity { model.memoryPage.refresh() }
            robot.waitUntil { model.memoryPage.cloudRules.areas[MemoryArea.WORK]?.mode == CloudMode.AUTOMATIC }
            robot.reveal(robot.text(MemoryArea.LIFE.label), forward = null)
            picture("08-mixed")
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.cloud_pause))
            picture("09-chat", "desktop")
            click(R.string.cloud_pause)
            robot.waitFor(robot.text(R.string.cloud_resume))
            picture("10-chat-pause", "desktop")
            click(R.string.res_memory)
            robot.toggle(access)
            robot.reveal(robot.text(R.string.access_paused), forward = null)
            picture("20-paused-page")
            click(R.string.cloud_resume)
            robot.waitGone(robot.text(R.string.access_paused))
            back()
            robot.reveal(robot.text(R.string.res_your_memory), forward = null)
            click(R.string.vault_options)
            click(R.string.vault_preferences)
            picture("11-settings")
            if (robot.scrollForward()) picture("12-settings-end")
            open(robot.text(R.string.suggest_title))
            robot.waitFor(robot.text(R.string.suggest_switch))
            picture("13-remember")
            back()
            robot.waitFor(robot.text(R.string.vault_preferences))
            open(robot.text(R.string.memset_developer))
            picture("14-developer")
            back()
            robot.waitFor(robot.text(R.string.vault_preferences))
            back()
            robot.reveal(robot.text(R.string.res_your_memory), forward = null)
            open(robot.text(MemoryArea.WORK.label))
            open("Проект «Маяк»: встречаемся у северного причала")
            click(R.string.access_record_menu)
            click(R.string.access_hide)
            robot.waitFor(robot.text(R.string.access_record_hidden))
            click(R.string.access_record_menu)
            picture("15-record")
            back()
            robot.waitGone(robot.text(R.string.res_export))
            back()
            robot.waitGone(robot.text(R.string.access_record_hidden))
            back()
            robot.reveal(robot.text(R.string.res_your_memory), forward = null)
            open(robot.text(MemoryArea.LEARNING.label))
            robot.reveal("Подготовиться к экзамену по испанскому", forward = null)
            picture("16-goal-day")
            back()
            robot.reveal(robot.text(R.string.res_your_memory), forward = null)
            robot.openSettings(scenario, R.string.res_privacy)
            picture("17-data", "settings-pane")
            back()
            open(robot.text(R.string.settings_ai))
            robot.reveal(robot.text(R.string.key_label), forward = null)
            robot.enter(robot.text(R.string.key_label), "sk-or-v1-alpha-test-only")
            robot.hideKeyboard(scenario)
            robot.awaitFrames(30)
            robot.reveal(robot.text(R.string.consent_and_save), forward = null)
            picture("18-consent", "settings-pane")
            back()
            // Settings also has a row with the name of the Memory tab.
            robot.reveal(robot.text(R.string.res_privacy), forward = null)
            back()
            // Settings started from Memory, so Back returns there.
            robot.waitGone(robot.text(R.string.res_privacy))
            open(robot.text(MemoryArea.LEARNING.label))
            open(robot.text(R.string.vault_ask_area, robot.text(MemoryArea.LEARNING.label)))
            robot.edit(robot.text(R.string.composer_label), "Северный причал Маяк")
            robot.hideKeyboard(scenario)
            click(R.string.composer_send)
            robot.waitFor(robot.text(R.string.res_local_empty))
            robot.reveal(robot.text(R.string.vault_search_all))
            picture("19-nothing-found")
            back()
            store {
                disableCloudRules(cloudRules().version)
                for (id in cloudRules().records.keys) list().single { it.id == id }.let { changeCloudRule(cloudRules().version, it.details.area, it, null, account) }
            }
        }
        assertEquals("", faults.joinToString("\n"))
    }

    private fun store(change: MemoryStore.() -> Unit) = MemoryStore(fixture.context, database).use { it.change() }

    /** Runs [block] in a new shell for each font scale and theme, and then gives the device its settings of before. */
    private fun inEachVariant(block: (ActivityScenario<CloudTestActivity>, (String) -> File) -> Unit) {
        val scale = robot.shell("settings get system font_scale")
        val language = robot.shell("cmd locale get-app-locales ${fixture.context.packageName}").substringAfter('[').substringBefore(']')
        try {
            robot.shell("cmd locale set-app-locales ${fixture.context.packageName} --locales ru-RU")
            robot.waitUntil { robot.text(R.string.talk_no) == "Нет" }
            for (font in listOf(1f, 1.5f, 2f)) {
                robot.shell("settings put system font_scale $font")
                robot.waitUntil { Resources.getSystem().configuration.fontScale == font }
                robot.lookPictures("${(font * 10).roundToInt()}", if (font == 1f) null else listOf("light")) { _, file ->
                    fixture.launch().use { scenario ->
                        robot.waitUntil { !model.loading && model.accountProvider != null && !model.memoryPage.busy }
                        block(scenario, file)
                    }
                }
            }
        } finally {
            robot.shell("cmd locale set-app-locales ${fixture.context.packageName} --locales $language")
            robot.shell(if (scale.toFloatOrNull() == null) "settings delete system font_scale" else "settings put system font_scale $scale")
        }
    }
}
