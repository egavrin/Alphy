package com.alpha.assistant.voice

import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.KeyCheck
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.checkTypesafeKey
import com.alpha.assistant.cloud.jsonResponse
import com.alpha.assistant.ui.phoneRecord
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** T5 and E5, E11: the decisions of one phrase go to Jev with the Typesafe key, else to the OpenAI Decisions model; and the key check. */
class PhraseDecisionsTest {
    private val offer = PhraseQuestions("Сцена: шаги сердца", "Да, покажи", "Хочешь посмотреть на клапаны?", listOf("клапаны", "сосуды"))

    @Test fun jevWithTheTypesafeKey() {
        val reply = JSONObject().put("answers", JSONObject()
            .put(LiveProtocol.USER_OFFER, JSONObject().put("choice", LiveProtocol.ACCEPT).put("probabilities", JSONObject().put(LiveProtocol.ACCEPT, 0.93)))
            .put(LiveProtocol.USER_COMMAND, JSONObject().put("choice", JSONObject.NULL)))
        LoopbackServer { _, output -> output.jsonResponse(reply) }.use { server ->
            val answers = runBlocking { CloudDecisions({ "ts-test-only" }, { "sk-test-only" }, Endpoints { server.url }).decide(offer) }
            val request = server.requests.single()
            assertEquals("/v1/systemone", request.path)
            assertEquals("Bearer ts-test-only", request.headers["authorization"])
            val body = JSONObject(request.body)
            assertEquals("jev-latest", body.getString("model"))
            assertEquals(listOf("Сцена: шаги сердца", "Да, покажи"), body.getJSONArray("state").let { s -> (0 until s.length()).map { s.getJSONObject(it).getString("content") } })
            val questions = body.getJSONObject("questions")
            val offerCriteria = questions.getJSONObject(LiveProtocol.USER_OFFER).getJSONObject("criteria")
            assertTrue(offerCriteria.getString(LiveProtocol.ACCEPT).startsWith("The user takes the offer"))
            assertTrue(questions.getJSONObject(LiveProtocol.USER_COMMAND).getJSONObject("criteria").getString("continue").startsWith("The user asks to go on"))
            assertEquals(listOf(ClassifierAnswer(LiveProtocol.USER_OFFER, LiveProtocol.ACCEPT, 0.93)), answers)
            phoneRecord("decisions-jev", listOf("Path: ${request.path}", "Questions: ${questions.keys().asSequence().toList()}", "Answers: $answers"))
        }
    }

    @Test fun openAiWithNoTypesafeKey() {
        val reply = JSONObject().put("answers", JSONArray().put(JSONObject().put("name", LiveProtocol.USER_OFFER).put("choice", LiveProtocol.ACCEPT)
            .put("probabilities", JSONArray().put(JSONObject().put("value", LiveProtocol.ACCEPT).put("probability", 0.8))
                .put(JSONObject().put("value", "none").put("probability", 0.2)))))
        LoopbackServer { _, output -> output.jsonResponse(reply) }.use { server ->
            val answers = runBlocking { CloudDecisions({ null }, { "sk-test-only" }, Endpoints { server.url }).decide(offer) }
            val request = server.requests.single()
            assertEquals("/v1/decisions", request.path)
            assertEquals("Bearer sk-test-only", request.headers["authorization"])
            assertEquals(listOf(ClassifierAnswer(LiveProtocol.USER_OFFER, LiveProtocol.ACCEPT, 0.8)), answers)
            phoneRecord("decisions-openai", listOf("Path: ${request.path}", "Answers: $answers"))
        }
    }

    /** L3: a phrase with [PhraseQuestions.only] sends only those questions, to Jev and to the OpenAI Decisions model. */
    @Test fun onlyTheNamedQuestionsGoToTheCloud() {
        val only = offer.only(setOf(LiveProtocol.USER_OFFER, LiveProtocol.USER_PICK))
        LoopbackServer { _, output -> output.jsonResponse(JSONObject().put("answers", JSONObject())) }.use { server ->
            runBlocking { CloudDecisions({ "ts-test-only" }, { null }, Endpoints { server.url }).decide(only) }
            assertEquals(setOf(LiveProtocol.USER_OFFER, LiveProtocol.USER_PICK), JSONObject(server.requests.single().body).getJSONObject("questions").keys().asSequence().toSet())
        }
        LoopbackServer { _, output -> output.jsonResponse(JSONObject().put("answers", JSONArray())) }.use { server ->
            runBlocking { CloudDecisions({ null }, { "sk-test-only" }, Endpoints { server.url }).decide(only) }
            val asked = JSONObject(server.requests.single().body).getJSONArray("questions")
            assertEquals(setOf(LiveProtocol.USER_OFFER, LiveProtocol.USER_PICK), (0 until asked.length()).map { asked.getJSONObject(it).getString("name") }.toSet())
        }
        assertEquals(setOf(LiveProtocol.USER_COMMAND, LiveProtocol.USER_STEP, LiveProtocol.USER_VIEW, LiveProtocol.USER_OFFER, LiveProtocol.USER_PICK), offer.names)
    }

    /** A failed Jev call gives no decisions: the turn goes on with the routing call alone. With no key, no call goes out. */
    @Test fun failureAndNoKeyGiveNoDecisions() {
        LoopbackServer { _, output -> output.jsonResponse(JSONObject(), 500) }.use { server ->
            assertNull(runBlocking { CloudDecisions({ "ts-test-only" }, { "sk-test-only" }, Endpoints { server.url }).decide(offer) })
            assertEquals(1, server.requests.size)
        }
        LoopbackServer { _, output -> output.jsonResponse(JSONObject()) }.use { server ->
            assertNull(runBlocking { CloudDecisions({ null }, { null }, Endpoints { server.url }).decide(offer) })
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test fun typesafeKeyCheck() {
        for ((status, expected) in listOf(200 to KeyCheck.ACCEPTED, 401 to KeyCheck.REJECTED, 403 to KeyCheck.REJECTED, 402 to KeyCheck.NO_CREDIT,
            500 to KeyCheck.UNREACHABLE)) {
            LoopbackServer { _, output -> output.jsonResponse(JSONObject().put("answers", JSONObject()), status) }.use { server ->
                assertEquals(expected, runBlocking { checkTypesafeKey("ts-test-only", Endpoints { server.url }) })
                assertEquals("/v1/systemone", server.requests.single().path)
            }
        }
    }
}
