package com.alpha.assistant.courses

import com.alpha.assistant.sandbox.SandboxContract
import com.alpha.assistant.store.LessonTelling
import com.alpha.assistant.tools.ToolSpec
import org.json.JSONObject

/** The state field of a slide that the model tells and draws in one step: its [CourseNarration] as a JSON string, beside [EXERCISE_FIELD]. */
internal const val NARRATION_FIELD = "courseNarrationV1"

/**
 * What the voice of the phone says on a slide: [text] when the slide shows, [correct] or [wrong] after a graded answer, and [after] after the first touch of a picture. The immutable
 * definition keeps it: in its state, or for a slide of the store in the note of the host. A slide with no narration is silent.
 */
internal data class CourseNarration(val text: String, val correct: String?, val wrong: String?, val after: String? = null) {
    fun json(): JSONObject = JSONObject().put("text", text).put("correct", correct).put("wrong", wrong).put("after", after)

    /** Each text that the voice can say. */
    val texts: List<String> get() = listOfNotNull(text, after, correct, wrong)

    companion object {
        /** The field of the note of the host that has the narration of a slide of the store. */
        const val HOST = "narration"

        /** The most characters of a reply to an answer: about 10 seconds. */
        const val REPLY = 160

        /** The characters that the voice of the phone says in a second (measured on the emulator, 2026-12-25). */
        private const val VOICE = 16

        /** The characters of the text of one slide: up to 28 seconds for a child of 4 to 6 years, and up to 40 seconds for the others. */
        fun length(ages: IntRange?): IntRange = if (ages != null && ages.last <= 6) 60..450 else 60..600

        /** The narration of [spec], or null when the slide has none. A wrong form throws with a message for the model. */
        fun read(spec: ToolSpec, kind: CourseSlideKind): CourseNarration? {
            JSONObject(spec.json).optJSONObject(ToolSpec.COURSE_VISUAL_FIELD)?.optJSONObject(HOST)?.let { return CourseNarration(it.getString("text"), it.opt("correct") as? String, it.opt("wrong") as? String, it.opt("after") as? String) }
            val raw = JSONObject(spec.initialState).opt(NARRATION_FIELD) ?: return null
            val replies = if (kind.requiresAnswer) setOf("correct", "wrong") else emptySet()
            val form = "initialState.$NARRATION_FIELD must be one JSON string with exactly these text fields: ${(listOf("text") + replies).joinToString()}."
            val data = runCatching { SandboxContract.objectFrom(raw as String) }.getOrNull()
            require(data != null && spec.schema.opt(NARRATION_FIELD) == "string" && data.keys().asSequence().toSet() == replies + "text") { form }
            fun text(name: String, most: Int): String {
                val value = data.get(name) as? String
                require(!value.isNullOrBlank() && value.length <= most) { "The narration field $name must have 1 to $most characters." }
                return value
            }
            fun reply(name: String) = if (name in replies) text(name, REPLY) else null
            return CourseNarration(text("text", length(null).last), reply("correct"), reply("wrong"))
        }

        /** Throws when a new slide has a narration that is too short or too long for a listener of [ages]. */
        fun check(spec: ToolSpec, kind: CourseSlideKind, ages: IntRange?) {
            val narration = read(spec, kind)
            val length = length(ages)
            require(narration == null || narration.text.length in length) {
                "The narration text has ${narration?.text?.length} characters. It must have ${length.first} to ${length.last}."
            }
        }

        fun guide(kind: CourseSlideKind, ages: IntRange?, language: String): String {
            val length = length(ages)
            fun seconds(characters: Int) = characters / VOICE
            return """
Narration:
- A voice speaks to the learner while the slide shows. Write what it says in initialState.$NARRATION_FIELD as one JSON string, and declare "$NARRATION_FIELD":"string" in stateSchema. Show it in no node and bind no node to it.
  Format: ${if (kind.requiresAnswer) """{"text":"...","correct":"...","wrong":"..."}""" else """{"text":"..."}"""}
- text has ${if (ages != null && ages.last <= 6) "1 to 7 short sentences" else "2 to 7 sentences"} and ${length.first} to ${length.last} characters, about ${seconds(length.first)} to ${seconds(length.last)} seconds. It tells the moment of this slide, not the words on the screen again, and goes on from the slide before.
- The length follows the story, and the slides are not all equal. The slide that shows the strange thing and the slide that gives the answer take the time that they need, up to the limit. ${if (ages != null && ages.last <= 6) "The slide of the event, the slide of the guess, and each slide that tells the answer have 3 to 5 sentences and about 200 to 350 characters: what happened, what came of it, and why. " else ""}Only a slide that picks up a thing or leads to a touch is shorter. A lesson of 6 to 8 slides has 2 to 3 minutes.
- When the goal of the slide has the answer of the lesson, text says that answer in one plain sentence, also when nobody can see it.
- Facts come only from what this slide teaches.
${if (kind.requiresAnswer) """- text ends by asking for the answer: the guess or the try. It does not give the answer away.
- correct confirms the answer and says why it is so. wrong says kindly what does not fit, and then gives the answer. With 3 options, wrong fits both wrong ones. Each has 1 or 2 short sentences and at most $REPLY characters."""
else "- When the slide has a control, text can end by asking the learner to try. Say what the touch does in the story, as «press, and the car goes over the bridge again». Do not read out the words of the control, and do not name it as a word or a button. With no control, ask for no touch."}
${LessonTelling.speech(ages, language)}
${LessonTelling.level(ages)}
""".trim()
        }
    }
}
