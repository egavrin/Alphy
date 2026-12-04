package com.alpha.assistant.cloud

import org.json.JSONObject

/**
 * The walk of a listener as the kit checks it (kit/src/form-base.js WALKS, in appfile/prompt.json walks): the sentences of a step and its
 * floor, the count of questions of a how or why walk, and whether the last step says the key thought again in the same words.
 */
data class TellingWalk(val sentences: Int?, val least: Int?, val questions: Int?, val repeat: Boolean) {
    companion object {
        fun of(json: JSONObject) = TellingWalk(json.optInt("sentences").takeIf { it > 0 }, json.optInt("least").takeIf { it > 0 },
            if (json.has("questions")) json.getInt("questions") else null, json.optBoolean("repeat"))
    }
}

/**
 * The check of a spoken answer with no screen against the walk of its listener (the telling rules of 2026-12-04, round 3, G9): the same
 * faults as the kit gives a child walk of a screen (kit/src/template.js walkFaults and tellingFaults), so a child hears the same telling
 * with a screen and without one. The first paragraph is the direct answer, and each other paragraph is a step. An answer of one paragraph,
 * such as a plain fact, has no steps and gets no fault. As in the kit, the question and the repeat are required only when each step has
 * 2 or more sentences, the shape of a child telling; an answer of one-sentence steps gets the floor of its listener.
 */
object TellingCheck {
    private val PARAGRAPH = Regex("""\n\s*\n""")
    private val SENTENCE_END = Regex("""(?<=[.!?…])\s+""")
    private val QUESTION = Regex("""\?["'»”’)]*$""")
    private val WORD = Regex("""[\p{L}\p{N}]+""")

    fun faults(text: String, walk: TellingWalk): List<String> {
        val paragraphs = text.trim().split(PARAGRAPH).map { it.trim() }.filter { it.isNotEmpty() }
        if (walk.questions == null || paragraphs.size < 2) return emptyList()
        val steps = paragraphs.drop(1).mapIndexed { index, step -> "step ${index + 1}" to step }
        val said = steps.flatMap { (name, step) -> sentences(step).map { name to it } }
        val asked = said.withIndex().filter { QUESTION.containsMatchIn(it.value.second) }
        val required = steps.all { (_, step) -> sentences(step).size > 1 }
        val faults = mutableListOf<String>()
        if (required && asked.isEmpty()) faults += "step 1: the walk has no question, and this listener gets one question that the next sentence answers. " +
            "After the plain words of a link, write one sentence of a step as a question about the cause, and answer it in the next sentence"
        asked.firstOrNull()?.takeIf { it.index == 0 }?.let { faults += "${it.value.first}: the walk starts with a question. Start with the link of the reasoning, and write the question again as a plain sentence" }
        asked.drop(walk.questions).forEach { faults += "${it.value.first}: the walk has ${asked.size} questions, and this listener gets at most one, which the next sentence answers. Write this question again as a plain sentence" }
        asked.lastOrNull()?.takeIf { it.index == said.size - 1 && asked.indexOf(it) < walk.questions }?.let {
            faults += "${it.value.first}: the last sentence of the walk is a question with no answer after it. Write it again as a plain sentence that ties the end of the chain to the first picture"
        }
        if (required && walk.repeat && steps.size > 1) {
            // The direct answer often says the key thought first, so the repeat may take its words too.
            val before = paragraphs.dropLast(1).flatMap(::runs).toSet()
            if (runs(paragraphs.last()).none { it in before }) faults += "${steps.last().first}: the last step says no key thought again in the same words. " +
                "Say the key thought of the walk again in one sentence, with the same words as the sentence that said it first, not in other words"
        }
        walk.least?.let { least ->
            steps.forEach { (name, step) ->
                val count = sentences(step).size
                if (count < least) faults += "$name: the step has $count ${if (count == 1) "sentence" else "sentences"}, and a step for this listener is " +
                    "${walk.sentences} short sentences, never fewer than $least. Write it again as ${walk.sentences} short sentences: one says the link of the reasoning, " +
                    "and each other one adds a new thought or one more concrete detail of the picture"
            }
        }
        return faults
    }

    private fun sentences(text: String) = text.split(SENTENCE_END).map { it.trim() }.filter { it.isNotEmpty() }

    /** Each 4 words in a row of [text], in lower case. */
    private fun runs(text: String) = WORD.findAll(text.lowercase()).map { it.value }.toList().windowed(4) { it.joinToString(" ") }

    /** The text of the repair turn of a spoken answer with [faults]. */
    fun repairText(faults: List<String>) = "Write the whole answer again for the same listener, with the same direct answer, the same steps, and each step as its own " +
        "paragraph, and fix only these faults of the rules of telling:\n- " + faults.joinToString("\n- ")
}
