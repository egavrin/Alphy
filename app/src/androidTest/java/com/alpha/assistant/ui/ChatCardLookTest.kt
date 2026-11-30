package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.tools.CHAT_CARD_TAG
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The look sheets of stages 3 and 4 of the style system (docs/superpowers/specs/2026-11-30-style-system-design.md): the chat card of each
 * app of the test assets in chat/, and the same app opened, in the light and in the dark theme. Each picture goes to
 * look/stage34-<plan>-<chat or open>-<theme>-<size>-<tag>.png in the external files directory of the app. With no `-e styleTag` the test
 * is skipped.
 */
class ChatCardLookTest {
    private val robot = ShellRobot("chat-card-look")

    @Test fun eachChatCardAndItsOpenedAppInBothThemes() {
        val tag = InstrumentationRegistry.getArguments().getString("styleTag")
        assumeTrue("no -e styleTag", tag != null)
        // With `-e chatPlans true` the plans are the files of chat-plans in the external files directory, which adb puts there.
        val plans = if (InstrumentationRegistry.getArguments().getString("chatPlans") != null) robot.pushedPlans("chat-plans").map { it.name to it.readText() }
        else checkNotNull(robot.instrumentation.context.assets.list("chat")).filter { it.endsWith(".plan") }.sorted().map { it to robot.testAsset("chat/$it") }
        robot.lookPictures(tag) { _, file ->
            for ((name, text) in plans) pictures(text) { kind -> file("stage34-${name.removeSuffix(".plan")}-$kind") }
        }
    }

    private fun pictures(plan: String, target: (String) -> File) = chatWithAppCard("chat-card-look", plan, robot) { scenario ->
        robot.waitUntil { robot.composed(scenario, CHAT_CARD_TAG) }
        // The ready pictures of a list or a comparison load off the main thread.
        robot.awaitFrames(45)
        robot.saveScreen(target("chat"))
        robot.click(robot.text(R.string.tool_open))
        // A wide screen can keep the chat beside the opened app.
        runCatching { robot.waitUntil { !robot.composed(scenario, CHAT_CARD_TAG) } }
        robot.awaitFrames(45)
        robot.saveScreen(target("open"))
    }
}
