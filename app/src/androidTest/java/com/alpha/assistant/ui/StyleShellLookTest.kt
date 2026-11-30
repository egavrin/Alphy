package com.alpha.assistant.ui

import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.appfile.AppFileCompiler
import kotlinx.coroutines.runBlocking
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
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val out = File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val size = if (context.resources.configuration.smallestScreenWidthDp < 600) "phone" else "fold"
        val night = checkNotNull(Regex("""Night mode: (\S+)""").find(robot.shell("cmd uimode night"))).groupValues[1]
        // Labels at the top and at the end of each app: the chat shows the end of a long card. The template set has a tray in its card.
        val plans = listOf("appfile/free" to listOf("Walk", "Even"), "appfile/calc" to listOf("Bill", "Total"), "style/set" to listOf("Картинка", "Колобок"))
        try {
            for ((theme, mode) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)) {
                robot.shell("cmd uimode night ${if (mode == Configuration.UI_MODE_NIGHT_YES) "yes" else "no"}")
                robot.waitUntil { (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == mode }
                for ((plan, labels) in plans) picture(plan, labels, File(out, "stage1-chat-${plan.substringAfter('/')}-$theme-$size-$tag.png"))
            }
        } finally { robot.shell("cmd uimode night $night") }
    }

    private fun picture(plan: String, labels: List<String>, target: File) {
        val fixture = ShellFixture("style-shell-look")
        try {
            val text = InstrumentationRegistry.getInstrumentation().context.assets.open("$plan.plan").bufferedReader().use { it.readText() }
            val spec = checkNotNull(runBlocking { AppFileCompiler(fixture.context, SandboxClient(fixture.context)).compile(text) }.frame) { plan }.spec
            ToolStore(fixture.context, "${fixture.name}.db-tools.db").use {
                it.commitTool(ToolRecord(TOOL, 1, 1, spec.json, spec.initialState, spec.ui.toString(), "chat", true), null, true)
            }
            fixture.store.saveConversation(Conversation("look", spec.title, 1, 1, messages = listOf(
                Message("look-u", "user", "Make me a small app", 1, "sent"),
                Message("look-a", "assistant", "Here is the app.", 2, "complete", toolId = TOOL, toolRevision = 1))))
            fixture.store.seedOpenChat("look")
            fixture.install()
            fixture.launch().use {
                robot.waitFor("Here is the app.")
                // A phone can show a card with none of these labels on the screen, so the picture is taken after the wait in each case.
                runCatching { robot.waitUntil { robot.texts().any { text -> labels.any { it in text } } } }
                robot.awaitFrames(30)
                robot.saveScreen(target)
            }
        } finally { fixture.remove() }
    }

    private companion object { const val TOOL = "look-app" }
}
