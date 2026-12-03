package com.alpha.assistant.next

import android.content.Context
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibrarySearch
import kotlinx.coroutines.CancellationException
import org.json.JSONObject

/**
 * One next step of the short list (next-step design, section 5): its neutral id, its topic, the sentence that the idea call wrote for the voice,
 * and the request that shows it. [entry] is the ready entry that opens it with no screen call, or null: then a yes sends [request] the way of a
 * spoken request.
 */
internal data class Candidate(val id: String, val topic: String, val sentence: String, val request: String, val entry: String?)

/**
 * The short list of the next step from the two sources ideas and interest (C1 to C3). The app writes no offer sentence: each sentence comes from
 * the idea call, also the sentence of a ready entry of the source interest.
 */
internal object NextCandidates {
    const val MAX = 5

    /**
     * The liked topics of the idea call (C3): the [interest] entries that can be candidates (C2: not the entry on the [stage], not [offered] in this
     * talk, not [seen]), each with its plain line in [language]. An entry with no line in [language] is left out.
     */
    fun liked(base: ContentBase, interest: List<String>, language: String, stage: String?, offered: Set<String>, seen: Set<String>,
        count: Int): List<Pair<String, String>> = interest.distinct()
        .filter { it != stage && it !in offered && it !in seen }
        .mapNotNull { id -> text(base.entry(id)?.opt("line"), language)?.let { id to it.trim() } }
        .take(count)

    /**
     * The short list of at most [MAX] candidates from the [ideas], each with its ready entry or null. Never a candidate (C2): the entry on the
     * [stage], a topic or an entry of [offered] in this talk, an entry of [seen]. The list goes in an order that does not depend on the source,
     * and each candidate gets the id c1, c2, and so on.
     */
    fun build(ideas: List<Pair<NextIdeas.Idea, String?>>, stage: String?, offered: Set<String>, seen: Set<String>): List<Candidate> {
        // An idea with no entry is never the view on the stage, also when the stage shows no stored view.
        fun free(entry: String?, topic: String) = (entry == null || entry != stage && entry !in offered && entry !in seen) && key(topic) !in offered
        val kept = ideas.mapNotNull { (idea, entry) -> Candidate("", idea.topic, idea.sentence, idea.request, entry).takeIf { free(entry, idea.topic) } }
            .distinctBy { it.entry ?: key(it.topic) }.distinctBy { key(it.topic) }.take(MAX)
        // The order does not tell the source: a ready entry and an idea look the same to the decision model.
        return kept.sortedBy { it.sentence.hashCode() }.mapIndexed { index, candidate -> candidate.copy(id = "c${index + 1}") }
    }

    /** The lines of the decision call: the neutral id, the topic, and the sentence, with no entry and no source. */
    fun lines(candidates: List<Candidate>): List<NextStepDecider.Line> = candidates.map { NextStepDecider.Line(it.id, it.topic, it.sentence) }

    /** The text that the voice says for an offer of [options]: the sentence of each option as the idea call wrote it, with no text of the app. */
    fun sentence(options: List<Candidate>): String = options.joinToString(" ") { it.sentence.trim() }

    /** The key of a topic in the set of the offered topics of the talk. */
    fun key(topic: String) = topic.trim().lowercase()

    /**
     * The ready entry of [idea] (Alpha 46, C): its [liked] entry when [shown] keeps it, else the nearest of the first [NEAR_VIEWS] views that the
     * search finds for its topic and request, when the cosine of the idea and the line of that view is [ENTRY_MIN] or more. Before Alpha 46 a
     * view also needed its name in the words of the idea: 5 of 35 ideas that a view shows named it in other words and got no entry.
     */
    suspend fun bind(context: Context, base: ContentBase, search: LibrarySearch, idea: NextIdeas.Idea, liked: String?, language: String): String? {
        if (liked != null) return shown(context, base, liked, idea, language)
        val views = search.found("${idea.topic}. ${idea.request}", scenes = true).views.take(NEAR_VIEWS)
            .mapNotNull { view -> text(base.entry(view.id)?.opt("line"), language)?.let { view.id to it } }
        val (index, cosine) = nearest(context, "${idea.sentence} ${idea.request}", views.map { it.second }) ?: return null
        return views[index].first.takeIf { cosine >= ENTRY_MIN }
    }

    /**
     * [id] when its entry shows what [idea] promises (fix list 4), else null: the cosine of the sentence and the request of the idea and the line
     * of the entry in [language] is [ENTRY_MIN] or more. The vectors are the embedding of the profile, so a test gives its own. With no line in
     * [language] or no model, no entry: the idea then goes the way of a request, and a wrong entry is worse than none.
     */
    suspend fun shown(context: Context, base: ContentBase, id: String?, idea: NextIdeas.Idea, language: String): String? {
        val line = id?.let { text(base.entry(it)?.opt("line"), language) } ?: return null
        return id.takeIf { (closeness(context, "${idea.sentence} ${idea.request}", line) ?: 0.0) >= ENTRY_MIN }
    }

    /** The cosine of the vectors of [text] and [line], or null with no model. */
    suspend fun closeness(context: Context, text: String, line: String): Double? = nearest(context, text, listOf(line))?.second

    /** The place in [lines] of the line nearest to [text] and its cosine, or null with no line or no model. */
    private suspend fun nearest(context: Context, text: String, lines: List<String>): Pair<Int, Double>? = if (lines.isEmpty()) null else try {
        InterestProfile.vectors(context, listOf(text.trim()) + lines.map(String::trim)).takeIf { it.size == lines.size + 1 }
            ?.let { vectors -> lines.indices.map { it to Interests.cosine(vectors[0], vectors[it + 1]) }.maxByOrNull { it.second } }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    /**
     * The least closeness of an idea and the entry that it opens (fix list 4). On 150 pairs of the ideas of the paid idea check and their nearest
     * views, each wrong pair was 0.836 or less (the orbit idea and the Moon scene 0.835, tides and the Moon scene 0.777), and 12 right pairs were
     * 0.86 or more. The limit keeps a margin above the highest wrong pair and also drops a few right pairs under it (0.827 to 0.841).
     */
    const val ENTRY_MIN = 0.85

    /**
     * The views of the search that an idea can bind (Alpha 46, C). On 35 ideas that a view of the shipped base shows, the right view was among the
     * first 3, and on 25 ideas with a near view or no view, no view of the first 3 came to [ENTRY_MIN] (the highest was 0.836).
     */
    const val NEAR_VIEWS = 3

    /** The text of a field by language ({ru, en}), or null when it has none in [language]. */
    fun text(value: Any?, language: String): String? = (value as? JSONObject)?.optString(language)?.takeIf { it.isNotBlank() }
}
