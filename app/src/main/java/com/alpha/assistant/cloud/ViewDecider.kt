package com.alpha.assistant.cloud

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * The fast open of a stored view (views job, part 5, F1 to F4): one direct call of the Decisions API with the words of a spoken request and one
 * choice question, with one value for each listed view and none. It runs beside the routing step, which stays the judge. A test replaces
 * [decide] with a scripted answer.
 */
internal object ViewDecider {
    const val MODEL = "gpt-6-luna"
    /** F2: an answer that names a view opens it at this confidence or more. */
    const val MIN = 0.85
    private const val QUESTION = "user_view"
    private const val NONE = "none"
    private const val READ_TIMEOUT_MS = 8_000

    /** The answer of one call: the chosen value (a view id or none) and its confidence, or null for a failure. */
    @Volatile var decide: suspend (key: String, words: String, views: List<ChatToolReply.StoredView>, session: CloudSession) -> Pair<String, Double>? =
        { key, words, views, session -> call(key, words, views, session) }

    /** The one question of [views]. The stage 1 search lists the scenes for almost each request, so none is the answer of each other request. */
    internal fun question(views: List<ChatToolReply.StoredView>): JSONObject = JSONObject().put("type", "choice").put("name", QUESTION)
        .put("instructions", "The user speaks to a voice assistant that can open ready views. Choose the view that the user's latest finished " +
            "words ask to see by naming its thing, such as «Покажи Землю в 3D» for a 3D scene of the Earth. Choose none for each other request: " +
            "a question why or how, a request that does not name the thing of a view, a picture to draw, a chart, data, a game, a command about " +
            "the screen, small talk, or unfinished words. The views:\n" + views.joinToString("\n") { it.line })
        .put("choices", JSONArray((views.map { it.id } + NONE).map { JSONObject().put("value", it) }))

    // The early job of the shell runs on the main thread, and the HTTP call blocks (the paid walk of 2026-12-02 found no direct answer).
    private suspend fun call(key: String, words: String, views: List<ChatToolReply.StoredView>, parent: CloudSession): Pair<String, Double>? =
        withContext(Dispatchers.IO) { blocking(key, words, views, parent) }

    private suspend fun blocking(key: String, words: String, views: List<ChatToolReply.StoredView>, parent: CloudSession): Pair<String, Double>? {
        val body = JSONObject().put("model", MODEL)
            .put("input", JSONArray().put(JSONObject().put("type", "message").put("role", "user").put("content", words)))
            .put("questions", JSONArray().put(question(views)))
        val session = parent.child()
        val connection = try {
            CloudHttp(null, READ_TIMEOUT_MS).open(OpenAiProfile.baseUrl + "/v1/decisions", bearerAuth(key) + ("Accept" to "application/json"),
                "application/json", body.utf8(), session)
        } catch (_: IOException) { return null }
        try {
            if (connection.responseCode !in 200..299) return null
            val reply = JSONObject(connection.inputStream.use { String(it.readNBytes(64 * 1024), Charsets.UTF_8) })
            val answers = reply.optJSONArray("answers") ?: return null
            val answer = List(answers.length(), answers::getJSONObject).find { it.optString("name") == QUESTION } ?: return null
            return answer.optString("choice").takeIf { it.isNotEmpty() }?.let { it to answer.optDouble("confidence", 0.0) }
        } catch (_: Exception) {
            return null
        } finally {
            session.detach(connection)
        }
    }
}
