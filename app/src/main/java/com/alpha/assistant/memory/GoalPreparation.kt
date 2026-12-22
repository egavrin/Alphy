package com.alpha.assistant.memory

import android.content.Context
import com.alpha.assistant.store.PackCheck
import com.alpha.assistant.store.RouteCheck
import com.alpha.assistant.store.StorePack
import com.alpha.assistant.ui.StoreWalk
import java.security.MessageDigest
import org.json.JSONArray
import org.json.JSONObject

internal data class GoalLessonPlan(val subject: String, val language: String, val hash: String, val title: String, val steps: List<GoalLessonStep>) {
    override fun toString() = "GoalLessonPlan"
}

internal data class GoalLessonStep(val text: String, val question: String?, val choices: List<String>, val answer: String?, val hint: String, val explanation: String, val source: String) {
    override fun toString() = "GoalLessonStep"
}

private const val NEXT_TOKEN = "ai.next_token"
private const val EXPERTS = "ai.experts"
internal val bundledLessons = listOf(NEXT_TOKEN, EXPERTS)
private val packHashes = mapOf(
    "en" to "1837aa5cd964450ed69518034bd5dabfc85581f44097324f72297074344e8a24",
    "ru" to "176734e25b2c7ed960f35ed02e717e76a829d7f4d42396f12b4a636609095c3e",
)

private const val AI = "ai|ии|llms?|нейросет[а-я]*"
private const val MODEL = "models?|модел[а-я]*"
private const val LANGUAGE = "language|языков[а-я]*"
private const val TOKEN = "tokens?|токен[а-я]*"
private const val MIXTURE = "mixture|смесь|смеси|смесью"
private const val EXPERT = "experts?|эксперт[а-я]*"
private const val ARTIFICIAL = "artificial|искусственн[а-я]*"
private const val INTELLIGENCE = "intelligence|интеллект[а-я]*"
private const val NEURAL = "neural|нейронн[а-я]*"
private const val NETWORK = "networks?|сет[а-я]*"
/** A strong topic match tolerates personal qualifiers. An isolated "AI" or "token" is ambiguous. */
internal fun chooseGoalLesson(context: Context, intent: String, done: Set<String>): GoalLessonPlan? {
    val words = intent.lowercase().replace('ё', 'е').split(Regex("[^\\p{L}\\p{N}]+")).filter(String::isNotEmpty)
    fun has(pattern: String) = Regex(pattern).let { regex -> words.any(regex::matches) }
    val experts = has("moe") || has(MIXTURE) && has(EXPERT)
    val general = has("llms?|нейросет[а-я]*") || has(MODEL) && (has(AI) || has(LANGUAGE)) ||
        has(ARTIFICIAL) && has(INTELLIGENCE) || has(NEURAL) && has(NETWORK) ||
        has(AI) && has("fundamentals|basics|основ[а-я]*")
    val tokens = has(TOKEN) && (general || has("predict[а-яa-z]*|next|следующ[а-я]*|предсказыв[а-я]*"))
    val choices = when {
        experts && !tokens -> listOf(EXPERTS)
        tokens && !experts -> listOf(NEXT_TOKEN)
        tokens || general -> listOf(NEXT_TOKEN, EXPERTS)
        else -> return null
    }
    val subject = choices.firstOrNull { it !in done } ?: return null
    return bundledLesson(context, subject, lessonLanguage(intent))
}

internal fun lessonLanguage(words: String) = if (words.any { it.lowercaseChar() in 'а'..'я' }) "ru" else "en"

internal fun bundledLesson(context: Context, subject: String, language: String): GoalLessonPlan? =
    loadGoalLesson(context, subject, language, packHashes.getValue(language))

internal fun loadGoalLesson(context: Context, subject: String, language: String, hash: String): GoalLessonPlan? {
    if (subject !in bundledLessons || packHashes[language] != hash) return null
    return runCatching {
        val bytes = context.assets.open("lessons/ai-$language.json").use { it.readBytes() }
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        check(digest.joinToString("") { "%02x".format(it) } == hash)
        val json = bytes.decodeToString()
        val (pack, dropped) = PackCheck.check(StorePack.parse(json))
        check(dropped.total == 0)
        val lesson = requireNotNull(pack.subject(subject))
        val steps = StoreWalk.items(pack, listOf(RouteCheck.Item(subject, null))).mapNotNull { it.step }
        val ids = steps.map { it.id }
        check(ids.isNotEmpty() && ids == lesson.steps.map { it.id } && ids.toSet().size == ids.size)
        val raw = requireNotNull(findSubject(JSONObject(json), subject)).getJSONArray("steps")
        val extras = (0 until raw.length()).map { raw.getJSONObject(it) }.associateBy { it.getString("id") }
        val plan = steps.map { step ->
            check(step.text.isNotBlank())
            val ask = step.ask ?: return@map GoalLessonStep(step.text, null, emptyList(), null, "", "", "")
            val extra = requireNotNull(extras[step.id])
            val array = extra.getJSONArray("choices")
            val choices = (0 until array.length()).map { array.getString(it) }
            val hint = extra.getString("hint")
            val card = requireNotNull(pack.card(subject, ask.card))
            check(listOf(ask.text, hint, card.text, card.source.title).all { it.isNotBlank() })
            check(choices.size > 1 && choices.all { it.isNotBlank() } && choices.toSet().size == choices.size && ask.answer in choices)
            val source = listOf(card.source.title, card.source.link).filter { it.isNotBlank() }.joinToString("\n")
            GoalLessonStep(step.text, ask.text, choices, ask.answer, hint, card.text, source)
        }
        check(plan.any { it.question != null })
        GoalLessonPlan(subject, language, hash, lesson.title, plan)
    }.getOrNull()
}

private fun findSubject(node: Any?, id: String): JSONObject? = when (node) {
    is JSONObject -> if (node.optString("id") == id && node.has("steps")) node
        else node.keys().asSequence().firstNotNullOfOrNull { findSubject(node.get(it), id) }
    is JSONArray -> (0 until node.length()).firstNotNullOfOrNull { findSubject(node.get(it), id) }
    else -> null
}
