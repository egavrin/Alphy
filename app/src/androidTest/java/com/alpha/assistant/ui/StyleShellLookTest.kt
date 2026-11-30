package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The look sheets of stage 1 of the style system (docs/superpowers/specs/2026-11-30-style-system-design.md, R4): a chat with the card of a
 * free app, for two free apps of the test assets, in the light and in the dark theme. Each picture goes to
 * look/stage1-chat-<plan>-<theme>-<size>-<tag>.png in the external files directory of the app. With no `-e styleTag` the test is skipped.
 */
class StyleShellLookTest {
    private val robot = ShellRobot("style-shell-look")

    @Test fun eachFreeAppCardInAChatInBothThemes() {
        val tag = InstrumentationRegistry.getArguments().getString("styleTag")
        assumeTrue("no -e styleTag", tag != null)
        // Labels at the top and at the end of each app: the chat shows the end of a long card. The template set has a tray in its card.
        val plans = listOf("appfile/free" to listOf("Walk", "Even"), "appfile/calc" to listOf("Bill", "Total"), "style/set" to listOf("Картинка", "Колобок"))
        robot.lookPictures(tag) { _, file -> for ((plan, labels) in plans) picture(plan, labels, file("stage1-chat-${plan.substringAfter('/')}")) }
    }

    private fun picture(plan: String, labels: List<String>, target: File) = chatWithAppCard("style-shell-look", robot.testAsset("$plan.plan"), robot) {
        // A phone can show a card with none of these labels on the screen, so the picture is taken after the wait in each case.
        runCatching { robot.waitUntil { robot.texts().any { text -> labels.any { it in text } } } }
        robot.awaitFrames(30)
        robot.saveScreen(target)
    }
}
