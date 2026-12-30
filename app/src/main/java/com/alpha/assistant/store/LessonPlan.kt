package com.alpha.assistant.store

import com.alpha.assistant.store.StorePack.Companion.list
import com.alpha.assistant.store.StorePack.Companion.string
import com.alpha.assistant.store.StorePack.Companion.text
import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/**
 * A lesson that the agent of the phone made from the material of the Content Store: [question] is the one question of its case, and each step is
 * told in the words of [Step.say]. The host checks it ([LessonCheck]) before the voice says a word of it.
 */
internal data class LessonPlan(val title: String, val question: String, val steps: List<Step>, val bet: Bet?) {
    /** One told step. [source] is `SUBJECT#STEP` of the store, or null for a sentence that only joins two steps. */
    data class Step(val say: String, val source: String?, val view: String?, val cards: List<String>) {
        val subject get() = source?.substringBeforeLast('#')
        val step get() = source?.substringAfterLast('#')
    }
    /** The one guess of the listener after the step [after] (from 1). */
    data class Bet(val after: Int, val text: String, val options: List<Option>) {
        val right get() = options.first { it.right }

        /** The question with its options, as the voice asks it. */
        fun spoken(language: String): String {
            val names = options.map { option -> option.text.trim().trimEnd('.', '?', '!').replaceFirstChar { it.lowercase() } }
            val listed = names.dropLast(1).joinToString(", ") + (if (language == "ru") " или " else " or ") + names.last()
            return "${text.trim()} ${listed.replaceFirstChar { it.titlecase() }}?"
        }

        /** The option that [answer] names: the one with the most own words in it, or null when no option or more than one leads. */
        fun chosen(answer: String): Option? {
            val heard = stems(answer)
            val scores = options.map { option -> option to stems(option.text).count { it in heard } }
            val best = scores.maxOf { it.second }
            return scores.filter { it.second == best }.singleOrNull()?.first?.takeIf { best > 0 }
        }
        private fun stems(text: String) = text.lowercase().replace('ё', 'е').split(NON_WORD).filter { it.length >= 3 }.mapTo(HashSet()) { it.take(4) }
    }
    data class Option(val text: String, val right: Boolean, val reply: String)

    /** The characters that the voice says, with the right reply of the bet. */
    val length get() = steps.sumOf { it.say.length } + (bet?.let { it.text.length + it.options.sumOf { option -> option.text.length } + (it.options.find { option -> option.right }?.reply?.length ?: 0) } ?: 0)
    val seconds get() = length / CHARS_PER_SECOND

    fun json(): JsonObject = buildJsonObject {
        put("title", title); put("question", question)
        put("steps", JsonArray(steps.map { buildJsonObject {
            put("say", it.say); put("source", it.source); put("view", it.view); put("cards", JsonArray(it.cards.map(::JsonPrimitive)))
        } }))
        put("bet", bet?.let { bet -> buildJsonObject {
            put("after", bet.after); put("text", bet.text)
            put("options", JsonArray(bet.options.map { buildJsonObject { put("text", it.text); put("right", it.right); put("reply", it.reply) } }))
        } } ?: JsonNull)
    }

    companion object {
        /** The speech rate of a calm telling, as an estimate. */
        const val CHARS_PER_SECOND = 14
        private val NON_WORD = Regex("""[^\p{L}\p{N}]+""")

        /** The lesson of [root], or null for another form. */
        fun parse(root: JsonObject): LessonPlan? = try {
            LessonPlan(root.text("title").trim(), root.text("question").trim(), root.list("steps").map { (it as JsonObject).let { step ->
                Step(step.text("say").trim(), step.textOrNull("source"), step.textOrNull("view"), (step["cards"] as? JsonArray).orEmpty().map { id -> (id as JsonPrimitive).string() })
            } }, (root["bet"] as? JsonObject)?.let { bet ->
                Bet((bet.getValue("after") as JsonPrimitive).int, bet.text("text").trim(), bet.list("options").map { (it as JsonObject).let { option ->
                    Option(option.text("text").trim(), (option.getValue("right") as JsonPrimitive).boolean, option.text("reply").trim())
                } })
            })
        } catch (_: Exception) { null }

        private fun JsonObject.textOrNull(name: String) = this[name]?.takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).string().trim() }?.ifEmpty { null }
    }
}

/** The subjects that the agent read (`POST /api/contents`): the only sources, views, and cards of a lesson. */
internal data class LessonMaterial(val subjects: List<Subject> = emptyList()) {
    data class Step(val id: String, val idea: String, val text: String, val cards: List<String>, val view: String?)
    /** [file] and [hash] name the file of a picture. Another view has none. */
    data class View(val id: String, val kind: String, val line: String, val animated: Boolean, val file: String = "", val hash: String = "")
    /** What proves a card: the words of its source and the address of that source. */
    data class Proof(val quote: String, val url: String)
    /** [teaching] has the teaching notes, with the one telling that the store chose for the age. [proofs] has the proof of each card by its id.
     * [age] is the age that the store has the subject for, [needs] are the subjects that a learner must know before it, and [related] those beside it. */
    data class Subject(val id: String, val title: String, val line: String, val steps: List<Step>, val cards: Map<String, String>, val views: List<View>,
        val teaching: StorePack.Teaching?, val proofs: Map<String, Proof>, val age: Int = 0, val needs: List<String> = emptyList(),
        val related: List<String> = emptyList()) {
        /**
         * The fields of the teaching notes that a model reads beside the steps ([LessonTelling.notes] says what they mean). A [brief] one is for a plan
         * over many subjects ([StoreCalls.told]), and it has no note for the adult.
         */
        fun notes(brief: Boolean = false): Map<String, JsonElement> = if (teaching == null) emptyMap() else mapOf(
            "notes" to JsonPrimitive((StoreCalls.told(teaching, brief) + if (brief) emptyList() else StoreCalls.adult(teaching)).joinToString("\n")),
            "mistakes" to JsonArray(teaching.mistakes.map { buildJsonObject { put("mistake", it.mistake); put("do", it.fix); it.contested?.let { text -> put("contested", text) } } }))
    }

    /** The subjects whose steps or views [plan] uses, in the order of its steps. */
    fun used(plan: LessonPlan): List<String> = plan.steps.flatMap { listOfNotNull(it.subject, owner(it.view)?.id) }.distinct()

    fun subject(id: String?) = subjects.find { it.id == id }
    /** The subject of the view [id], or null when the agent did not read it. */
    fun owner(view: String?) = subjects.find { subject -> subject.views.any { it.id == view } }

    /** The material of both reads. A subject of both has the steps, cards, and views of both. */
    operator fun plus(other: LessonMaterial) = LessonMaterial((subjects + other.subjects).groupBy { it.id }.values.map { same ->
        same.reduce { a, b -> a.copy(steps = (a.steps + b.steps).distinctBy { it.id }, cards = a.cards + b.cards, views = (a.views + b.views).distinctBy { it.id },
            proofs = a.proofs + b.proofs) }
    })

    /** The material with no 3D scene, for a phone that cannot show one. */
    fun withoutScenes() = LessonMaterial(subjects.map { subject ->
        val scenes = subject.views.filter { it.kind == "scene" }.mapTo(HashSet()) { it.id }
        subject.copy(views = subject.views.filter { it.id !in scenes }, steps = subject.steps.map { if (it.view in scenes) it.copy(view = null) else it })
    })

    /** What the model reads of the material: no file, quote, or licence. */
    fun json() = buildJsonObject {
        put("subjects", JsonArray(subjects.map { subject -> buildJsonObject {
            put("id", subject.id); put("title", subject.title); put("line", subject.line)
            put("steps", JsonArray(subject.steps.map { buildJsonObject {
                put("source", "${subject.id}#${it.id}"); put("text", it.text); put("cards", JsonArray(it.cards.map(::JsonPrimitive))); put("view", it.view)
            } }))
            put("cards", JsonObject(subject.cards.mapValues { JsonPrimitive(it.value) }))
            put("views", JsonArray(subject.views.map { buildJsonObject { put("id", it.id); put("kind", it.kind); put("line", it.line); put("animated", it.animated) } }))
            subject.notes().forEach { (name, value) -> put(name, value) }
        } }))
    }

    companion object {
        /** The material of [text]. Throws for text of another form. */
        fun parse(text: String): LessonMaterial = LessonMaterial((Json.parseToJsonElement(text) as JsonObject).list("subjects").map { (it as JsonObject).let { subject ->
            Subject(subject.text("id"), subject.text("title"), subject.text("line"), subject.list("steps").map { (it as JsonObject).let { step ->
                Step(step.text("id"), step.text("idea"), step.text("text"), step.list("cards").map { id -> (id as JsonPrimitive).string() }, (step["show"] as? JsonObject)?.text("view"))
            } }, subject.list("cards").associate { (it as JsonObject).let { card -> card.text("id") to card.text("text") } },
                subject.list("views").map { (it as JsonObject).let { view ->
                    View(view.text("id"), (view["viewKind"] as? JsonPrimitive)?.content.orEmpty(), (view["line"] as? JsonPrimitive)?.content.orEmpty(),
                        (view["animated"] as? JsonPrimitive)?.content == "true", (view["file"] as? JsonObject)?.text("name").orEmpty(), (view["file"] as? JsonObject)?.text("hash").orEmpty())
                } }, StorePack.contentsTeaching(subject),
                subject.list("cards").associate { (it as JsonObject).let { card -> card.text("id") to
                    Proof((card["quote"] as? JsonPrimitive)?.content.orEmpty(), ((card["source"] as? JsonObject)?.get("link") as? JsonPrimitive)?.content.orEmpty()) } },
                (subject["age"] as? JsonPrimitive)?.intOrNull ?: 0, (subject["needs"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).string() },
                (subject["related"] as? JsonArray).orEmpty().map { (it as JsonPrimitive).string() })
        } })
    }
}

/**
 * The checks of the host on a made lesson. Each fault names its step, the measured value, and the repair, for the one retry of the agent. The
 * checks read the form and the ids. They do not judge whether a sentence says what its card says.
 */
internal object LessonCheck {
    const val MIN_STEPS = 6
    const val MAX_STEPS = 12
    const val MIN_SECONDS = 120
    const val MAX_SECONDS = 180
    const val MAX_BRIDGE = 160
    const val MAX_BRIDGES = 3
    private const val CHILD_WORDS = 16
    private const val MAX_WORDS = 26
    private val NUMBER = Regex("""\d+(?:[\s\u00a0]\d{3})*""")
    private val SENTENCE = Regex("""(?<=[.!?…])["'»”)]*\s+""")
    private val WORD = Regex("""[\p{L}\p{N}]+(?:-[\p{L}\p{N}]+)*""")
    // shortcut: the usual forms only, in Russian and English. Add a form when a live lesson shows one that passes.
    private val ANNOUNCES = Regex("""^\W*(привет|здравствуй|добр(ое|ый|ого) |hello|hi\b)|(сегодня|сейчас|давай(те)?)\s+(мы\s+|я\s+|с тобой\s+)*(узна|поговор|расска|разбер|изуч|познаком|посмотрим, (как|почему))|""" +
        """((этот|наш|в этом|в нашем|новый) урок)|\bурок[еа]? (про|о|об)\b|\b(мы узнаем|мы поговорим|я расскажу|this lesson|today we|let's (learn|talk)|i will tell)""", RegexOption.IGNORE_CASE)
    private val TESTS = Regex("""\b(запомни|что ты (запомнил|узнал)|(мы|ты) (сегодня )?(с тобой )?узнал[аи]?|повтори за|remember (that|this)|what did you learn|we (have )?learned)""", RegexOption.IGNORE_CASE)

    fun faults(plan: LessonPlan, material: LessonMaterial, language: String, ages: IntRange?): List<String> = buildList {
        if (plan.title.isEmpty() || plan.question.isEmpty()) add("the title or the question is empty")
        if (plan.steps.size !in MIN_STEPS..MAX_STEPS) add("the lesson has ${plan.steps.size} steps, and a lesson has $MIN_STEPS to $MAX_STEPS")
        val low = MIN_SECONDS * LessonPlan.CHARS_PER_SECOND
        val high = MAX_SECONDS * LessonPlan.CHARS_PER_SECOND
        if (plan.length !in low..high) add("the spoken text has ${plan.length} characters, and it must have $low to $high: " +
            if (plan.length < low) "add about ${(low + high) / 2 - plan.length} characters of detail from the cards to the steps" else "cut about ${plan.length - (low + high) / 2} characters")
        val bridges = plan.steps.count { it.source == null }
        if (bridges > MAX_BRIDGES) add("$bridges steps have no source, and at most $MAX_BRIDGES can have none")
        if (plan.steps.none { it.view != null } && material.subjects.any { it.views.isNotEmpty() }) add("no step has a view, and the material has views")
        plan.steps.forEachIndexed { index, step ->
            fun fault(text: String) { add("step ${index + 1}: $text") }
            val subject = material.subject(step.subject)
            when {
                step.say.isEmpty() -> fault("say is empty")
                step.source == null -> {
                    if (step.say.length > MAX_BRIDGE) fault("it has no source and ${step.say.length} characters. A step with no source has at most $MAX_BRIDGE characters and joins two steps")
                    NUMBER.find(step.say)?.let { fault("it has no source and the number ${it.value}. A fact needs a source") }
                    if (step.cards.isNotEmpty()) fault("it names cards and has no source")
                }
                subject == null || subject.steps.none { it.id == step.step } -> fault("the source ${step.source} is not in the material that you read")
                else -> {
                    step.cards.filter { it !in subject.cards }.forEach { fault("the card $it is not a card of ${subject.id}") }
                    val known = digits(subject.steps.joinToString(" ") { it.text } + " " + subject.cards.values.joinToString(" "))
                    digits(step.say).filter { it !in known }.forEach { fault("the number $it is not in the material of ${subject.id}. Leave it out") }
                }
            }
            if (step.view != null && material.owner(step.view) == null) fault("the view ${step.view} is not in the material that you read")
            speech(step.say, language, ages).forEach(::fault)
            if (step.say.trimEnd('"', '»', '”', ')').endsWith('?') && index > 1) fault("it ends with a question. Only the bet asks the listener. Say the thing itself")
            TESTS.find(step.say)?.let { fault("«${it.value}» tests or recaps. End on what the listener now sees") }
        }
        plan.steps.firstOrNull()?.let { first -> ANNOUNCES.find(first.say)?.let { add("step 1: «${it.value.trim()}» greets or announces the lesson. Start with the thing itself") } }
        plan.bet?.let { bet ->
            if (bet.after !in 1 until plan.steps.size) add("bet: after is ${bet.after}, and it must be the number of a step from 1 to ${plan.steps.size - 1}")
            if (bet.options.size !in 2..3) add("bet: it has ${bet.options.size} option(s), and a bet has 2 or 3")
            else bet.options.count { it.right }.let { if (it != 1) add("bet: it has $it right options, and exactly one is right") }
            if (bet.text.isEmpty() || bet.options.any { it.text.isEmpty() || it.reply.isEmpty() }) add("bet: a text or a reply is empty")
            if (bet.options.distinctBy { it.text.lowercase() }.size < bet.options.size) add("bet: two options are the same")
            (listOf(bet.text) + bet.options.flatMap { listOf(it.text, it.reply) }).flatMap { speech(it, language, ages) }.distinct().forEach { add("bet: $it") }
        }
    }

    /** The faults of the [texts] that the voice says on one slide of a course. */
    fun narration(texts: List<String>, language: String, ages: IntRange?): List<String> = texts.flatMap { text -> speech(text, language, ages) +
        listOfNotNull(ANNOUNCES.find(text)?.let { "«${it.value.trim()}» greets or announces the lesson. Start inside the event" },
            TESTS.find(text)?.let { "«${it.value}» tests or recaps. End on what the listener now sees" }) }

    /** The most words of one sentence that the voice says. */
    fun sentenceWords(ages: IntRange?) = if (ages != null && ages.last <= 6) CHILD_WORDS else MAX_WORDS

    /** The faults of the sentences of [text] for the voice: the Russian voice leaves out a sentence with no Russian letter. */
    private fun speech(text: String, language: String, ages: IntRange?): List<String> = text.split(SENTENCE).filter { WORD.containsMatchIn(it) }.flatMap { sentence ->
        val words = WORD.findAll(sentence).count()
        val most = sentenceWords(ages)
        listOfNotNull("the sentence «${sentence.take(40)}…» has $words words, and a sentence has at most $most. Split it".takeIf { words > most },
            "the sentence «${sentence.take(40)}…» has Latin letters. Write each word in Russian letters".takeIf { language == "ru" && sentence.any { it in 'a'..'z' || it in 'A'..'Z' } })
    }

    private fun digits(text: String) = NUMBER.findAll(text).mapTo(LinkedHashSet()) { it.value.filter(Char::isDigit) }
}

/** The made lessons of the phone in one file of the folder [dir] of [MyMap], newest first. They never leave the phone and open with no model call. */
internal class SavedLessons(dir: File) {
    /** [subjects] are the subjects of its steps and views, for the pack of a replay. */
    data class Lesson(val id: String, val at: Long, val request: String, val language: String, val subjects: List<String>, val plan: LessonPlan)

    private val file = File(dir, "lessons.json")

    @Synchronized fun all(): List<Lesson> = (readJson(file) as? JsonArray).orEmpty().mapNotNull { value ->
        try {
            (value as JsonObject).let { one -> Lesson(one.text("id"), (one.getValue("at") as JsonPrimitive).long, one.text("request"), one.text("language"),
                one.list("subjects").map { id -> (id as JsonPrimitive).string() },
                checkNotNull(LessonPlan.parse(one.getValue("plan") as JsonObject))) }
        } catch (_: Exception) { null }
    }

    @Synchronized fun add(lesson: Lesson) = writeJson(file, JsonArray((listOf(lesson) + all().filter { it.id != lesson.id }).take(MAX).map {
        buildJsonObject { put("id", it.id); put("at", it.at); put("request", it.request); put("language", it.language); put("subjects", JsonArray(it.subjects.map(::JsonPrimitive))); put("plan", it.plan.json()) }
    }))

    companion object { const val MAX = 30 }
}
