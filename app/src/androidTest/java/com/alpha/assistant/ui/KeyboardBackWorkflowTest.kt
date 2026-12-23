package com.alpha.assistant.ui

import android.view.accessibility.AccessibilityNodeInfo
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.automations.AutomationStore
import com.alpha.assistant.courses.CourseLessonPlan
import com.alpha.assistant.courses.CourseOutline
import com.alpha.assistant.courses.CourseSetup
import com.alpha.assistant.courses.CourseSlideContent
import com.alpha.assistant.courses.CourseSlideKind
import com.alpha.assistant.courses.CourseSlidePlan
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.json.JSONObject

/**
 * The first Back closes the keyboard and nothing else, on each screen that has a text field and its own Back. Each case runs with the key and
 * with a swipe from the edge, because Android asks the keyboard and the app in a different way for each of them.
 */
class KeyboardBackWorkflowTest {
    private val fixture = ShellFixture("keyboard-back")
    private val robot = ShellRobot("keyboard-back")
    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase("${fixture.store.databaseName}-memory.db")
        fixture.context.deleteDatabase("${fixture.store.databaseName}-agent.db")
        fixture.context.deleteDatabase("${fixture.store.databaseName}-courses.db")
    }

    private fun swipeBack() { robot.shell("input swipe 2 700 600 700 150"); robot.awaitFrames(30) }
    private val ways: List<Pair<String, () -> Unit>> = listOf("key" to { robot.back() }, "swipe" to ::swipeBack)

    /** A tap, not only a focus: the person opens the keyboard so. */
    private fun openKeyboard(scenario: ActivityScenario<CloudTestActivity>, field: Int) {
        assertTrue(robot.field(robot.text(field)).performAction(AccessibilityNodeInfo.ACTION_CLICK))
        robot.waitUntil { robot.keyboardTop(scenario) != null }
        robot.awaitFrames(24)
    }
    // The course chat is in a window of its own, so the check asks Android and not the activity.
    private fun keyboardOpen() = "mInputShown=true" in robot.shell("dumpsys input_method")
    private fun closesOnlyTheKeyboard(way: String, back: () -> Unit, stays: () -> Boolean) {
        back()
        robot.awaitFrames(24)
        assertTrue("$way: the screen stays", stays())
        robot.waitUntil { !keyboardOpen() }
        assertTrue("$way: the screen stays after the keyboard", stays())
    }

    @Test fun anOpenChatStaysOpen() {
        fixture.install()
        fixture.seedChat("chat", "Open chat", "Open chat message", selected = true)
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            for ((way, back) in ways) {
                scenario.onActivity { model.select("chat") }
                robot.waitFor("Open chat message")
                openKeyboard(scenario, R.string.composer_label)
                closesOnlyTheKeyboard(way, back) { model.snapshot.selectedId == "chat" }
                back()
                robot.waitUntil { model.snapshot.selectedId == null }
                assertEquals("$way: the second Back opens the start page", Lifecycle.State.RESUMED, scenario.state)
            }
        }
    }

    /** The Back of the chat starts after the keyboard here, so the order of the two is the other one. */
    @Test fun aChatThatOpensUnderTheKeyboardStaysOpen() {
        fixture.install()
        fixture.seedChat("chat", "Open chat", "Open chat message")
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            for ((way, back) in ways) {
                robot.waitUntil { model.snapshot.selectedId == null && !model.loading }
                openKeyboard(scenario, R.string.composer_label)
                scenario.onActivity { model.select("chat") }
                robot.waitFor("Open chat message")
                robot.waitUntil { robot.keyboardTop(scenario) != null }
                closesOnlyTheKeyboard(way, back) { model.snapshot.selectedId == "chat" }
                back()
                robot.waitUntil { model.snapshot.selectedId == null }
            }
        }
    }

    @Test fun theVoiceModeStaysOn() {
        fixture.install(liveVoice = fixture.liveVoice(FakeLiveTransport(), FakeLiveAudio()))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading && model.keyStatus == KeyStatus.Ready }
            for ((way, back) in ways) {
                scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
                robot.waitUntil { robot.composed(scenario, "live_voice_layer") }
                robot.click(robot.text(R.string.res_type))
                openKeyboard(scenario, R.string.composer_label)
                closesOnlyTheKeyboard(way, back) { model.liveVoice.active }
                back()
                robot.waitUntil { !model.liveVoice.active }
            }
        }
    }

    @Test fun theChatSearchAndTheSettingsStayOpen() {
        fixture.install()
        fixture.seedChat("chat", "Open chat", "Open chat message")
        fixture.launch().use { scenario ->
            for ((way, back) in ways) {
                robot.openDrawer(scenario)
                robot.click(robot.text(R.string.search))
                robot.awaitDrawerClosed(scenario)
                // The search opens with its keyboard.
                robot.waitUntil { robot.keyboardTop(scenario) != null }
                robot.awaitFrames(24)
                closesOnlyTheKeyboard(way, back) { robot.find(robot.text(R.string.search_field)) != null }
                back()
                robot.waitGone(robot.text(R.string.search_field))
                robot.openDrawer(scenario)
                robot.click(robot.text(R.string.settings))
                robot.awaitDrawerClosed(scenario)
                openKeyboard(scenario, R.string.settings_name_label)
                closesOnlyTheKeyboard(way, back) { robot.composed(scenario, "settings-pane") }
                back()
                robot.waitUntil { !robot.composed(scenario, "settings-pane") }
            }
        }
    }

    @Test fun theAutomationEditorKeepsItsDraft() {
        AutomationStore(fixture.context, "${fixture.name}.db-tools.db-automations.db").use {
            it.save(null, JSONObject("""{"name":"Fixture rule","trigger":{"type":"manual"},"conditions":{},"actions":[
                {"id":"notice","capability":"notification.post","args":{"title":"Fixture","text":"Fixture"}}]}"""))
        }
        fixture.install()
        fixture.launch().use { scenario ->
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.automations))
            robot.awaitDrawerClosed(scenario)
            robot.click(robot.text(R.string.tool_open_automation, "Fixture rule"))
            for ((way, back) in ways) {
                robot.click(robot.text(R.string.automation_edit))
                openKeyboard(scenario, R.string.automation_editor_name)
                closesOnlyTheKeyboard(way, back) { robot.find(robot.text(R.string.automation_editor_name)) != null }
                back()
                robot.waitGone(robot.text(R.string.automation_editor_name))
            }
        }
    }

    @Test fun theCourseChatStaysOpen() {
        fixture.install()
        CourseStore(fixture.context, "${fixture.store.databaseName}-courses.db").use { store ->
            val outline = CourseOutline(listOf(CourseLessonPlan("lesson", "Lesson", listOf(CourseSlidePlan("current", CourseSlideKind.EXPLANATION, "Explain")))))
            val saved = store.create(CourseSetup("Fixture course", "Beginner", "Learn"), outline)
            val spec = ToolSpec.parse("""{"formatVersion":3,"title":"Slide","description":"","capabilities":[],"stateSchema":{"fixture":"boolean"},
                "initialState":{"fixture":false},"ui":{"type":"text","text":"Fixture slide"},"source":"return {state:input.state};"}""")
            store.commitGeneration(store.beginGeneration(saved.id, saved.revision, "current"), CourseSlideContent(spec.json, spec.ui.toString(), spec.initialState))
        }
        fixture.launch().use { scenario ->
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.course_learning))
            robot.awaitDrawerClosed(scenario)
            robot.click("Fixture course")
            robot.click(robot.text(R.string.course_open))
            robot.waitFor("Fixture slide")
            for ((way, back) in ways) {
                robot.click(robot.text(R.string.course_tutor_open))
                val question = robot.text(R.string.course_tutor_question)
                assertTrue(robot.field(question).performAction(AccessibilityNodeInfo.ACTION_CLICK))
                robot.waitUntil { keyboardOpen() }
                robot.awaitFrames(24)
                closesOnlyTheKeyboard(way, back) { robot.find(question) != null }
                robot.click(robot.text(R.string.course_tutor_close))
                robot.waitGone(question)
            }
        }
    }
}
