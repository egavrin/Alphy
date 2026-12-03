package com.alpha.assistant.voice

import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.cloud.checked
import com.alpha.assistant.cloud.checkedTypesafe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * The open questions of one finished phrase (E5): the scene item text of the bridge, the words, and the hint and the two options of an
 * offer that waits. They are the questions of the input trigger of [LiveProtocol.triggers]. With [only], a source asks only those questions.
 */
internal class PhraseQuestions(val scene: String?, val words: String, val hint: String?, val options: List<String>,
    val only: Set<String>? = null) {
    fun only(names: Set<String>) = PhraseQuestions(scene, words, hint, options, names)
    /** The names of the questions of this phrase: those of the input trigger, or [only]. */
    val names: Set<String> get() = inputQuestions(hint, options).let { asked -> (0 until asked.length()).map { asked.getJSONObject(it).getString("name") } }
        .filter { only == null || it in only }.toSet()
}

/** The questions of the input trigger of [LiveProtocol.triggers]: the words of the person. */
internal fun inputQuestions(hint: String?, options: List<String>): JSONArray =
    LiveProtocol.triggers(hint, options).getJSONObject(0).getJSONObject("decisions").getJSONArray("questions")

/**
 * The decisions on one finished phrase (split voice design, section 9). Null for a failure or with no service. The engine on the phone
 * calls [open] when it starts and [close] when it ends, so a source with a model on the phone holds it only while the mode runs.
 */
internal fun interface DecisionSource {
    suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>?
    fun open() {}
    fun close() {}
}

/**
 * Jev with the Typesafe key, else the OpenAI Decisions model with the OpenAI key of the account (E5). Each key goes only to its own host,
 * and a test endpoint sends both to its loopback server.
 */
internal class CloudDecisions(private val typesafeKey: suspend () -> String?, private val openAiKey: suspend () -> String?,
    private val endpoints: Endpoints) : DecisionSource {
    private companion object {
        val client: OkHttpClient = OkHttpClient.Builder().callTimeout(8, TimeUnit.SECONDS).retryOnConnectionFailure(false)
            .followRedirects(false).followSslRedirects(false).build()
        const val JEV_MODEL = com.alpha.assistant.cloud.JEV_MODEL
        const val MAX_REPLY = 64 * 1024L
        /** The hint text of the offer question, as [LiveProtocol.triggers] cuts it. */
        const val HINT_MAX = 200
    }

    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? = withContext(Dispatchers.IO) {
        val state = JSONArray().apply {
            questions.scene?.let { put(message(it)) }
            put(message(questions.words))
        }
        val asked = inputQuestions(questions.hint, questions.options).let { all ->
            JSONArray((0 until all.length()).map { all.getJSONObject(it) }.filter { questions.only == null || it.getString("name") in questions.only })
        }
        runCatching {
            typesafeKey()?.let { key -> return@runCatching jev(key, state, asked, questions.hint) }
            openAiKey()?.let { key -> openAi(key, state, asked) }
        }.getOrNull()
    }

    private fun message(text: String) = JSONObject().put("type", "message").put("role", "user").put("content", text)

    /**
     * The Jev form of [asked]: each value is a criterion. The offer question and the value continue take the tuned wording v3 of stage 0
     * (evidence of 2026-12-03, jev-tune), and each other value has no description.
     */
    private fun jevQuestions(asked: JSONArray, hint: String?): JSONObject = JSONObject().apply {
        for (i in 0 until asked.length()) {
            val question = asked.getJSONObject(i)
            val name = question.getString("name")
            val choices = question.getJSONArray("choices")
            val criteria = JSONObject()
            for (c in 0 until choices.length()) criteria.put(choices.getJSONObject(c).getString("value"), JSONObject.NULL)
            var instructions = question.getString("instructions")
            if (name == LiveProtocol.USER_OFFER && hint != null) {
                instructions = "The assistant just offered the user a next thing to see: «${LiveProtocol.spoken(hint, HINT_MAX)}» Choose how the " +
                    "user's latest words answer this offer. The offered thing is what the offer names, not the whole topic of the talk."
                criteria.put(LiveProtocol.ACCEPT, JEV_ACCEPT).put(LiveProtocol.REFUSE, JEV_REFUSE).put("none", JEV_NONE)
            }
            if (name == LiveProtocol.USER_COMMAND) criteria.put("continue", JEV_CONTINUE)
            put(name, JSONObject().put("type", "choice").put("instructions", instructions).put("criteria", criteria))
        }
    }

    private fun jev(key: String, state: JSONArray, asked: JSONArray, hint: String?): List<ClassifierAnswer>? {
        val body = JSONObject().put("model", JEV_MODEL).put("state", state).put("questions", jevQuestions(asked, hint))
        val reply = post(endpoints.checkedTypesafe() + "/v1/systemone", key, body) ?: return null
        val answers = reply.optJSONObject("answers") ?: return null
        return answers.keys().asSequence().mapNotNull { name ->
            val answer = answers.getJSONObject(name)
            val choice = answer.opt("choice")?.takeIf { it != JSONObject.NULL }?.toString() ?: return@mapNotNull null
            val confidence = answer.optJSONObject("probabilities")?.optDouble(choice)?.takeIf { !it.isNaN() } ?: answer.optDouble("confidence", 0.0)
            ClassifierAnswer(name, choice, confidence)
        }.toList()
    }

    private fun openAi(key: String, state: JSONArray, asked: JSONArray): List<ClassifierAnswer>? {
        val body = JSONObject().put("model", ViewDecider.MODEL).put("input", state).put("questions", asked)
        val reply = post(endpoints.checked(AiProvider.OPENAI) + "/v1/decisions", key, body) ?: return null
        val answers = reply.optJSONArray("answers") ?: return null
        return decisionAnswers(answers)
    }

    private fun post(url: String, key: String, body: JSONObject): JSONObject? {
        val request = Request.Builder().url(url).header("Authorization", "Bearer $key").header("Accept", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType())).build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) return null
            val source = response.body.source()
            if (source.request(MAX_REPLY + 1)) return null
            return JSONObject(source.readUtf8())
        }
    }
}

/** The criteria of the offer question and of the value continue, the wording v3 of the Jev tuning of 2026-12-03 (stage 0). */
private const val JEV_ACCEPT = "The user takes the offer: agrees or says yes in any form, shows interest or joy, or asks to see or to show it (also " +
    "with no object). Also accept: a short question about the specific detail that the offer proposes to show, or about an object, a part, or a " +
    "fact that the offer sentence mentions, also when the question refers to it with a pronoun or another pointing word in place of its name. " +
    "Such a question takes the offer."
private const val JEV_REFUSE = "The user declines the offer: says no in any form, shows no interest, says it is boring or already known, puts it " +
    "off to a later time, or asks to stop or to end."
private const val JEV_NONE = "The words do not answer the offer: a general question about the subject of the talk as a whole, not about the " +
    "detail that the offer proposes; a question or a request about a thing that the offer sentence does not mention; a command about the steps " +
    "of the screen; small talk; or unfinished words."
private const val JEV_CONTINUE = "The user asks to go on through the remaining steps to the end, with a word that means continue or go on. " +
    "A bare yes or a word of consent alone is not continue."
