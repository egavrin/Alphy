package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.appfile.AppFileCompiler
import kotlinx.coroutines.runBlocking

/**
 * A chat of a new fixture [prefix] with the card of the app of the test asset [plan] (an app file or a template file), after the answer of the
 * chat shows. [block] gets the scenario of the chat. The look tests and the preview test of the chat card use it.
 */
internal fun chatWithAppCard(prefix: String, plan: String, robot: ShellRobot, block: (ActivityScenario<*>) -> Unit) {
    val fixture = ShellFixture(prefix)
    val tool = "card-app"
    try {
        val text = InstrumentationRegistry.getInstrumentation().context.assets.open(plan).bufferedReader().use { it.readText() }
        val spec = checkNotNull(runBlocking { AppFileCompiler(fixture.context, SandboxClient(fixture.context)).compile(text) }.frame) { plan }.spec
        ToolStore(fixture.context, "${fixture.name}.db-tools.db").use {
            it.commitTool(ToolRecord(tool, 1, 1, spec.json, spec.initialState, spec.ui.toString(), "chat", true), null, true)
        }
        fixture.store.saveConversation(Conversation("card", spec.title, 1, 1, messages = listOf(
            Message("card-u", "user", "Make me a small app", 1, "sent"),
            Message("card-a", "assistant", "Here is the app.", 2, "complete", toolId = tool, toolRevision = 1))))
        fixture.store.seedOpenChat("card")
        fixture.install()
        fixture.launch().use { scenario ->
            robot.waitFor("Here is the app.")
            block(scenario)
        }
    } finally { fixture.remove() }
}
