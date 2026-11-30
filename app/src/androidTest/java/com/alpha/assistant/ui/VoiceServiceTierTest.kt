package com.alpha.assistant.ui

import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.data.Draft
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.APP_REQUEST
import com.alpha.assistant.voice.FakeLiveTransport
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The fast tier of the voice mode (docs/superpowers/specs/2026-11-30-style-system-design.md, F1). The owner: «Чат без Фаст, голос с фаст».
 * Each call that a spoken request starts (its routing call, its template call, and the plan call after the template) has a session with the
 * mark priority, which the OpenAI wire sends as the priority tier (ServiceTierWireTest). A typed request of the chat marks no call.
 */
class VoiceServiceTierTest {
    private val fixture = ShellFixture("voice-service-tier")
    private val robot = ShellRobot("voice-service-tier")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    @After fun remove() = shell.remove()

    /** Each call of [inner] as its stage and the mark of its session. */
    private class Marks(private val inner: ChatProvider) : ChatProvider {
        val calls = CopyOnWriteArrayList<Pair<CloudGenerationStage?, Boolean>>()
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            calls += request.generationStage to session.priority
            inner.respond(key, request, session, emit)
        }
    }

    @Test fun aSpokenScreenMarksEachOfItsCalls() {
        // The template call replies outside, so the plan call of the screen follows it.
        val talk = Marks(TemplateTalk(AgentScriptProvider("outside(\"learn\")"), AgentScriptProvider(appFilePlan("calc"))))
        shell.live(talk) { _, model, _ ->
            shell.screen(model)
            val calls = talk.calls.toList()
            assertEquals(calls.toString(), setOf(null, APP_FILE_TEMPLATE, APP_FILE), calls.map { it.first }.toSet())
            assertTrue(calls.toString(), calls.all { it.second })
        }
    }

    @Test fun aTypedRequestMarksNoCall() {
        val talk = Marks(TemplateTalk())
        withPlanStep(fixture.context, AiProvider.OPENAI, true) {
            fixture.install(chat = talk)
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.waitUntil { !model.loading }
                scenario.onActivity { model.editDraft(Draft(APP_REQUEST)); model.send() }
                robot.waitUntil(60_000) { shell.messages(model).any { it.toolId != null } }
                val calls = talk.calls.toList()
                assertEquals(calls.toString(), setOf(null, APP_FILE), calls.map { it.first }.toSet())
                assertTrue(calls.toString(), calls.none { it.second })
            }
        }
    }
}
