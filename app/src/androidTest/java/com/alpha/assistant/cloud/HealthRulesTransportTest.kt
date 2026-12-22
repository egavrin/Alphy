package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.memory.*
import com.alpha.assistant.voice.LiveProtocol
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The health rules of a direct answer are one time in each body that makes one. The body of a background run is a test of the agent run. */
class HealthRulesTransportTest {
    private fun JSONObject.requireDirect(name: String) {
        val text = getString("instructions")
        assertEquals(name, 1, text.split(HealthRules.DIRECT).size - 1)
        assertFalse(name, HealthRules.BACKGROUND in text)
    }

    @Test fun theRoutingAndTheAnswerHoldTheDirectRulesOneTime() {
        // A typed request, and a spoken one with the rules of telling.
        for (spoken in listOf(false, true)) {
            val calls = AtomicInteger()
            LoopbackServer { _, out ->
                if (calls.incrementAndGet() == 1) out.responsesCall("call_1", "submit_chat_decision",
                    """{"kind":"answer","text":"Answer","brief":"","search":"none"}""")
                else out.responsesText("Answer")
            }.use { server ->
                val chat = CloudChatProvider({ AiAccount(AiProvider.OPENAI, "alpha-test-only") }, Endpoints { server.url })
                val request = CloudRequest(listOf(CloudTurn("user", "Why do I yawn?")), false, ChatToolReply.instructions(), chatDecision = true,
                    spokenContext = if (spoken) emptyList() else null, telling = if (spoken) "TELLING" else "")
                runBlocking { chat.respond("alpha-test-only", request, CloudSession()) {} }
                assertEquals(2, server.requests.size)
                JSONObject(server.requests[0].body).requireDirect("routing, spoken=$spoken")
                JSONObject(server.requests[1].body).requireDirect("answer, spoken=$spoken")
            }
        }
    }

    /** The answer from saved Memory records has its own system text. The routing text of this request is empty, so only the answer is checked. */
    @Test fun theAnswerFromMemoryHoldsTheDirectRulesOneTime() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val database = "health-rules-${UUID.randomUUID()}.db"
        val recipient = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation")
        val turn = CloudTurn("user", "Which location did we choose for the Harbor project?")
        val calls = AtomicInteger()
        try {
            MemoryStore(context, database).use { store ->
                store.saveExplicitFact("Harbor project decision: north dock.",
                    details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, confirmed = true))
                store.changeCloudRule(store.cloudRules().version, MemoryArea.WORK, null, CloudRule(CloudMode.AUTOMATIC, recipient), recipient)
                val offer = checkNotNull(store.cloudOffer(turn.text, recipient, store.approvalGeneration))
                val search = CloudMemorySearch(store, offer, { recipient.generation }, review = { _, _ -> error("Unexpected review") }, bind = {})
                LoopbackServer { _, out ->
                    if (calls.incrementAndGet() == 1) out.responsesCall("call_1", "search_memory", """{"query":"Harbor project"}""")
                    else out.responsesText("Answer")
                }.use { server ->
                    val chat = CloudChatProvider({ AiAccount(AiProvider.OPENAI, "alpha-test-only") }, Endpoints { server.url })
                    val request = CloudRequest(listOf(turn), search = true, chatDecision = true,
                        decisionContext = ChatDecisionContext(turn, emptyList(), "", MessageProvenance.CLEAN, null, memorySearch = search))
                    runBlocking { chat.respond("alpha-test-only", request, CloudSession()) {} }
                    assertEquals(2, server.requests.size)
                    assertTrue("north dock" in server.requests[1].body)
                    JSONObject(server.requests[1].body).requireDirect("answer from Memory")
                }
            }
        } finally { context.deleteDatabase(database) }
    }

    @Test fun theVoiceStartHoldsTheDirectRulesOneTime() {
        val session = JSONObject(LiveProtocol.start(emptyList(), telling = "TELLING")).getJSONObject("session")
        session.requireDirect("GPT-Live")
        val end = session.getString("instructions").substringAfter("\nTELLING\n", "").lines()
        assertEquals("Only the urgent sign and the language come after the rules of telling.", 2, end.size)
        assertTrue(end[0], "hand nothing over" in end[0])
        assertTrue(end[1], end[1].startsWith("The language of each answer is the language of the person's last words"))
    }
}
