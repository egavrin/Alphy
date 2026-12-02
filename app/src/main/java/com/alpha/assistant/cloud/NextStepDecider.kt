package com.alpha.assistant.cloud

import org.json.JSONArray
import org.json.JSONObject

/**
 * The decision of the next step (next-step design, section 6, plan D1): one direct call of the Decisions API, on the transport of
 * [ViewDecider], picks none, one, or two candidates of the short list. It writes no text. The input names each candidate by a neutral id with
 * its topic and its sentence, so the model never sees which candidate is ready. A test replaces [decide] with a scripted answer.
 */
internal object NextStepDecider {
    /** A pick under this confidence counts as none (Implementation choice: the paid check reports the confidences). */
    const val MIN = 0.5
    /** A late call gives no offer (review focus): the talk goes on. */
    const val WAIT_MS = 3_000L
    const val FIRST = "next_step"
    const val SECOND = "second_step"
    private const val NONE = "none"

    /** One line of the short list: its neutral id, its topic, and its sentence. */
    data class Line(val id: String, val topic: String, val sentence: String)

    /** The input text of the call: the last words of the person, the topic on the stage, the rhythm, and the short list. */
    fun input(words: String, topic: String?, rhythm: List<String>, lines: List<Line>): String = """
The person said: «${words.trim()}»
On the stage: ${topic?.takeIf { it.isNotBlank() } ?: "nothing"}
The last offers: ${rhythm.joinToString(", ").ifEmpty { "none yet" }}
The next steps:
${lines.joinToString("\n") { "${it.id}: ${it.topic}. «${it.sentence}»" }}
""".trim()

    /** The two questions of the call: the best next step, and a second step in another direction to offer beside it. */
    fun questions(ids: List<String>): JSONArray {
        fun choices() = JSONArray((ids + NONE).map { JSONObject().put("value", it) })
        return JSONArray()
            .put(JSONObject().put("type", "choice").put("name", FIRST).put("instructions",
                "A voice assistant explains things to a curious person with screens. After its answer it can hint at one next step from the list, " +
                    "so the person wants to go on. Choose the step that this person most likely wants to see next: it goes on from what the person " +
                    "asked and keeps the curiosity of the talk. Choose none when no step fits the talk well, when the person asked something " +
                    "practical or urgent, or when the last offers were not taken.").put("choices", choices()))
            .put(JSONObject().put("type", "choice").put("name", SECOND).put("instructions",
                "Choose a second step from the list only when it goes in a clearly different direction from the best step and the person may want " +
                    "it as much. Choose none in most cases.").put("choices", choices()))
    }

    /** The picked ids of [answers] in the list [ids]: none, one, or two. An id outside the list, or a low confidence, counts as none (D1). */
    fun picks(answers: List<JSONObject>?, ids: List<String>): List<String> {
        fun pick(name: String) = answers?.find { it.optString("name") == name }
            ?.takeIf { it.optDouble("confidence", 0.0) >= MIN }?.optString("choice")?.takeIf { it in ids }
        val first = pick(FIRST) ?: return emptyList()
        return listOfNotNull(first, pick(SECOND)?.takeIf { it != first })
    }

    /** The picks of one call, or null for a failure. */
    @Volatile var decide: suspend (key: String, input: String, ids: List<String>, session: CloudSession) -> List<String>? = { key, input, ids, session ->
        ViewDecider.answers(key, input, questions(ids), session)?.let { picks(it, ids) }
    }
}
