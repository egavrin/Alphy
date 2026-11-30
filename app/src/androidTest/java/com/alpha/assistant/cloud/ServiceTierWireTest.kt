package com.alpha.assistant.cloud

import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The fast tier of the voice mode (docs/superpowers/specs/2026-11-30-style-system-design.md, F1): a call of a session with the mark priority
 * sends `service_tier: "priority"` on the OpenAI Responses wire. A call with no mark sends no tier, and no other wire ever sends one.
 */
@RunWith(AndroidJUnit4::class)
class ServiceTierWireTest {
    private val key = "alpha-test-only"

    /** The body of the first HTTP call of [request] on [provider] in [session]. The server refuses it, so no stream is parsed. */
    private fun body(provider: AiProvider, request: CloudRequest, session: CloudSession): JSONObject =
        LoopbackServer { _, output -> output.jsonResponse(JSONObject().put("error", JSONObject().put("message", "refused")), 400) }.use { server ->
            val chat = CloudChatProvider({ AiAccount(provider, key) }, Endpoints { server.url }, recordEmptyCompletion = {})
            runCatching { runBlocking { chat.respond(key, request, session) {} } }
            assertTrue(server.failures.toString(), server.failures.isEmpty())
            JSONObject(server.requests.first().body)
        }

    private fun requests() = listOf(CloudRequest(listOf(CloudTurn("user", "Hi")), false, "Reply in one line."), decisionRequest(),
        appFileRequest(CloudGenerationStage.APP_FILE_TEMPLATE))

    @Test fun theMarkOfASessionGivesThePriorityTierOnTheOpenAiWire() {
        for (request in requests()) {
            assertEquals("priority", body(AiProvider.OPENAI, request, CloudSession(priority = true)).optString("service_tier"))
            assertFalse(body(AiProvider.OPENAI, request, CloudSession()).has("service_tier"))
        }
    }

    @Test fun noOtherWireSendsATier() {
        for (provider in listOf(AiProvider.OPENROUTER, AiProvider.DEEPSEEK, AiProvider.ANTHROPIC)) for (request in requests()) {
            val body = body(provider, request, CloudSession(priority = true))
            assertFalse("$provider ${body.keys().asSequence().toList()}", body.has("service_tier"))
        }
    }
}
