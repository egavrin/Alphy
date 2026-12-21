package com.alpha.assistant.cloud

import java.io.IOException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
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
    /**
     * F2: an answer that names a view opens it at this confidence or more. In the measure of 20 phrases (views job, part 2), the direct
     * requests came at 0.79 to 0.99, except «Покажи молекулу хлорофилла» at 0.43, and each request that must get none chose none.
     */
    const val MIN = 0.7
    private const val QUESTION = "user_view"
    private const val NONE = "none"
    private const val READ_TIMEOUT_MS = 8_000

    /** The answer of one call: the chosen value (a view id or none) and its confidence, or null for a failure. */
    @Volatile var decide: suspend (key: String, words: String, views: List<ChatToolReply.StoredView>, session: CloudSession) -> Pair<String, Double>? =
        { key, words, views, session -> call(key, words, views, session) }

    /**
     * The one question of [views]. The stage 1 search lists the scenes for almost each request, so none is the answer of each other request.
     * Each line ends with the names of its entry: the lines are English, and a request names the thing in the language of the talk.
     */
    internal fun question(views: List<ChatToolReply.StoredView>): JSONObject = JSONObject().put("type", "choice").put("name", QUESTION)
        .put("instructions", "The user speaks to a voice assistant that can open ready views. Choose the view that the user's latest finished " +
            "words ask to see: they name the thing of the view, by one of its names or in other words, with a verb such as покажи, покрути, " +
            "or хочу посмотреть, such as «Покажи X в 3D» for a 3D scene of the thing X. Choose none for each other request: a question why, " +
            "how, or how many, a request that does not name the thing of a view, a real photo, a picture to draw, a chart, a table, data, a game, " +
            "a story, a command about the screen, small talk, or unfinished words. The views:\n" +
            views.joinToString("\n") { view -> view.line + if (view.names.isEmpty()) "" else " Names: ${view.names.joinToString(", ")}." })
        .put("choices", JSONArray((views.map { it.id } + NONE).map { JSONObject().put("value", it) }))

    private suspend fun call(key: String, words: String, views: List<ChatToolReply.StoredView>, parent: CloudSession): Pair<String, Double>? =
        answer(key, words, views, parent)?.let { answer -> answer.optString("choice").takeIf { it.isNotEmpty() }?.let { it to answer.optDouble("confidence", 0.0) } }

    /** The whole answer of one call to the question of [views], or null for a failure. The paid check of the phrases records it. */
    // The early job of the shell runs on the main thread, and the HTTP call blocks (the paid walk of 2026-12-02 found no direct answer).
    internal suspend fun answer(key: String, words: String, views: List<ChatToolReply.StoredView>, parent: CloudSession): JSONObject? =
        answers(key, words, JSONArray().put(question(views)), parent)?.find { it.optString("name") == QUESTION }

    /** The answers of one text call to [questions], or null for a failure. The paid wording check of the voice classifier uses it too. */
    internal suspend fun answers(key: String, words: String, questions: JSONArray, parent: CloudSession): List<JSONObject>? =
        coroutineScope {
            val session = parent.child().also { it.beforeHttp = parent.beforeHttp }
            val disconnect = launch(Dispatchers.Unconfined, start = CoroutineStart.UNDISPATCHED) {
                try { awaitCancellation() } finally { session.cancel() }
            }
            try {
                withContext(Dispatchers.IO) { blocking(key, words, questions, session) }
            } finally {
                disconnect.cancel()
            }
        }

    private suspend fun blocking(key: String, words: String, questions: JSONArray, session: CloudSession): List<JSONObject>? {
        val body = JSONObject().put("model", MODEL)
            .put("input", JSONArray().put(JSONObject().put("type", "message").put("role", "user").put("content", words)))
            .put("questions", questions)
        val connection = try {
            CloudHttp(null, READ_TIMEOUT_MS).open(OpenAiProfile.baseUrl + "/v1/decisions", bearerAuth(key) + ("Accept" to "application/json"),
                "application/json", body.utf8(), session)
        } catch (_: IOException) { return null }
        try {
            if (connection.responseCode !in 200..299) return null
            val reply = JSONObject(connection.inputStream.use { String(it.readNBytes(64 * 1024), Charsets.UTF_8) })
            val answers = reply.optJSONArray("answers") ?: return null
            return List(answers.length(), answers::getJSONObject)
        } catch (_: Exception) {
            return null
        } finally {
            session.detach(connection)
        }
    }
}
