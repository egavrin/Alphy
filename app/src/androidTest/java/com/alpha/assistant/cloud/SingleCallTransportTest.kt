package com.alpha.assistant.cloud

import java.io.OutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The single request entry of the talk reader and of the agent run, on the real wires. Failure cases: a second request for the same work, a tool
 * or another message in the body, a request that the host refused, and a request with the key of another account.
 */
class SingleCallTransportTest {
    private val key = "alpha-test-only"
    private val reply = """{"items":[]}"""
    private fun call(maxTokens: Int = 2048, beforeSend: () -> Boolean = { true }) = SingleCall("INSTRUCTIONS as JSON", "INPUT", maxTokens, beforeSend)

    private fun OutputStream.finish(provider: AiProvider) = when (provider) {
        AiProvider.OPENAI -> responsesText(reply)
        AiProvider.ANTHROPIC -> anthropicText(reply)
        else -> {
            fun chunk(delta: JSONObject, finish: Any) = JSONObject().put("choices",
                JSONArray().put(JSONObject().put("delta", delta).put("finish_reason", finish)))
            responsesHeaders()
            write("data: ${chunk(JSONObject().put("content", reply), JSONObject.NULL)}\n\ndata: ${chunk(JSONObject(), "stop")}\n\ndata: [DONE]\n\n".toByteArray())
            flush()
        }
    }

    private fun CloudChatProvider.ask(call: SingleCall, session: CloudSession = CloudSession()) =
        runCatching { runBlocking { single(key, call, session) } }

    /** Each text of the request as `role: text`, with the system text first. */
    private fun texts(provider: AiProvider, body: JSONObject): List<String> {
        fun rows(list: JSONArray) = List(list.length()) { list.getJSONObject(it) }.map { row ->
            val content = row.get("content")
            row.getString("role") + ": " + if (content is JSONArray) content.getJSONObject(0).getString("text") else content
        }
        return when (provider) {
            AiProvider.OPENAI -> listOf("system: " + body.getString("instructions")) + rows(body.getJSONArray("input"))
            AiProvider.ANTHROPIC -> listOf("system: " + body.getString("system")) + rows(body.getJSONArray("messages"))
            else -> rows(body.getJSONArray("messages"))
        }
    }

    @Test fun oneRequestHoldsOnlyTheCall() {
        for (provider in AiProvider.entries) for (maxTokens in listOf(2048, 16384)) LoopbackServer { _, out -> out.finish(provider) }.use { server ->
            val sent = AtomicInteger()
            val model = provider.profile.chatModels.last()
            val chat = CloudChatProvider({ AiAccount(provider, key) }, Endpoints { server.url }, chatModel = { model })
            assertEquals(provider.id, reply, chat.ask(call(maxTokens) { assertEquals(0, server.requests.size); sent.incrementAndGet(); true }).getOrThrow())
            assertEquals(provider.id, 1, sent.get())
            val body = JSONObject(server.requests.single().body)
            // The JSON line of the two wires is the only text that the call did not give.
            assertEquals(provider.id, when (provider) {
                AiProvider.OPENAI -> listOf("system: INSTRUCTIONS as JSON", "developer: Return one JSON object.", "user: INPUT")
                AiProvider.ANTHROPIC -> listOf("system: INSTRUCTIONS as JSON\n\nReturn one JSON object.", "user: INPUT")
                else -> listOf("system: INSTRUCTIONS as JSON", "user: INPUT")
            }, texts(provider, body))
            for (field in listOf("tools", "tool_choice", "plugins", "web_search_options")) assertFalse("${provider.id} $field", body.has(field))
            assertEquals(provider.id, model, body.getString("model"))
            assertEquals(provider.id, maxTokens, body.getInt(if (provider == AiProvider.OPENAI) "max_output_tokens" else "max_tokens"))
            if (provider == AiProvider.OPENAI) assertEquals("json_object", body.getJSONObject("text").getJSONObject("format").getString("type"))
            else if (provider != AiProvider.ANTHROPIC) assertEquals("json_object", body.getJSONObject("response_format").getString("type"))
            val low = provider.profile.reasoningOff
            for (name in low.keys()) if (provider != AiProvider.ANTHROPIC || name != "thinking")
                assertEquals(provider.id, low.get(name).toString(), body.get(name).toString())
        }
    }

    /** The few calls that need the best judgement take the last model of the list of the provider, and think. Each other call keeps the chosen one. */
    @Test fun aCarefulCallTakesTheStrongestModel() = kotlinx.coroutines.runBlocking {
        for (provider in listOf(AiProvider.OPENAI, AiProvider.ANTHROPIC)) for (careful in listOf(false, true)) LoopbackServer { _, out -> out.finish(provider) }.use { server ->
            val chat = CloudChatProvider({ AiAccount(provider, key) }, Endpoints { server.url }, chatModel = { it.profile.chatModels.first() })
            chat.respond(key, CloudRequest(listOf(CloudTurn("user", "INPUT")), search = false, jsonObject = true, careful = careful), CloudSession()) {}
            val body = JSONObject(server.requests.single().body)
            assertEquals(provider.id, provider.profile.chatModels.let { if (careful) it.last() else it.first() }, body.getString("model"))
            val level = if (careful) provider.profile.reasoningOn else provider.profile.reasoningOff
            for (name in level.keys()) assertEquals("${provider.id} $name", level.get(name).toString(), body.get(name).toString())
        }
    }

    @Test fun aRefusedSendMakesNoRequest() = LoopbackServer { _, out -> out.finish(AiProvider.OPENAI) }.use { server ->
        for (provider in AiProvider.entries) {
            val chat = CloudChatProvider({ AiAccount(provider, key) }, Endpoints { server.url })
            assertEquals("cancelled", (chat.ask(call { false }).exceptionOrNull() as CloudFailure).code)
        }
        // A changed account stops the call before the host marks it as sent.
        val asked = AtomicInteger()
        val stale = CloudChatProvider({ AiAccount(AiProvider.OPENAI, "another") }, Endpoints { server.url })
        assertEquals("stale_account", (stale.ask(call { asked.incrementAndGet(); true }).exceptionOrNull() as CloudFailure).code)
        assertEquals(0, asked.get())
        assertEquals(0, server.requests.size)
    }

    @Test fun aFailureGetsNoSecondRequest() {
        val failures = mapOf<String, (LoopbackServer, OutputStream) -> Unit>(
            "redirect" to { server, out -> out.write("HTTP/1.1 307 Test\r\nLocation: ${server.url}/other\r\nContent-Length: 0\r\nConnection: close\r\n\r\n".toByteArray()) },
            "status" to { _, out -> out.jsonResponse(JSONObject(), 500) },
            "no answer" to { _, _ -> },
            "cut answer" to { _, out -> out.responsesStart("""{"items":""") })
        for (provider in AiProvider.entries) for ((name, fail) in failures) {
            lateinit var server: LoopbackServer
            server = LoopbackServer { _, out -> fail(server, out) }
            server.use {
                val result = CloudChatProvider({ AiAccount(provider, key) }, Endpoints { server.url }).ask(call())
                assertTrue("${provider.id} $name", result.isFailure)
                assertEquals("${provider.id} $name", 1, server.requests.size)
            }
        }
    }

    @Test fun theHookOfTheSessionStays() = LoopbackServer { _, out -> out.finish(AiProvider.OPENAI) }.use { server ->
        val calls = AtomicInteger()
        val hook = { calls.incrementAndGet(); Unit }
        val session = CloudSession().apply { beforeHttp = hook }
        CloudChatProvider({ AiAccount(AiProvider.OPENAI, key) }, Endpoints { server.url }).ask(call(), session).getOrThrow()
        assertEquals(1, calls.get())
        assertTrue(session.beforeHttp === hook)
    }

    @Test fun aProviderWithNoSingleEntryIsSilent() {
        val silent = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) = error("unused")
        }
        assertNull(runBlocking { silent.single(key, call { error("unused") }, CloudSession()) })
    }
}
