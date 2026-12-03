package com.alpha.assistant.voice

import android.os.SystemClock
import android.util.Log
import java.util.Locale

/**
 * «Модель решений» of «Голос» (Alpha 53): the source that answers every decision question of a phrase of the engine on the phone. PHONE is
 * the local model ([PhoneDecisions]), JEV is Jev with the Typesafe key, and OPENAI is the OpenAI Decisions model with the OpenAI account.
 */
internal enum class DecisionModel { PHONE, JEV, OPENAI }

/**
 * The source of «Модель решений» for one run of the voice mode: [open] takes [chosen] (the stored choice, or PHONE when its key or account is
 * missing), and that one source answers every question of each phrase until [close]. No answer comes from another source, also when the
 * chosen one fails. The log tag [VOICE_LOG] gets the source, the time, and the count of answers of each phrase: no phrase text.
 */
internal class ChosenDecisions(private val sources: Map<DecisionModel, DecisionSource>, private val chosen: () -> DecisionModel) : DecisionSource {
    private val times = ArrayDeque<Long>()
    /** The source of the voice mode that runs, or null between runs. */
    @Volatile var inUse: DecisionModel? = null; private set
    private var last: DecisionModel? = null

    /** The median time of a phrase of the last source in this run of the app, or null before the first answer. */
    val medianMs: Long? get() = synchronized(times) { times.sorted().getOrNull(times.size / 2) }

    override fun open() {
        val source = chosen()
        if (source != last) synchronized(times) { times.clear() }
        last = source
        inUse = source
        sources[source]?.open()
    }

    override fun close() {
        inUse?.let { sources[it]?.close() }
        inUse = null
    }

    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
        val source = inUse ?: return null
        val startedAt = SystemClock.elapsedRealtime()
        val answers = sources[source]?.decide(questions)
        val ms = SystemClock.elapsedRealtime() - startedAt
        if (answers != null) synchronized(times) { times.addLast(ms); if (times.size > TIMES) times.removeFirst() }
        Log.i(VOICE_LOG, String.format(Locale.ROOT, "decisions source=%s ms=%d answers=%s", source, ms, answers?.size?.toString() ?: "-"))
        return answers
    }

    private companion object {
        /** The times that the median of «Проверка» reads. */
        const val TIMES = 101
    }
}

/**
 * «На телефоне» (Alpha 53): the local model answers each question of the phrase alone, with no cloud call. An answer at or over its limit
 * acts. An answer under its limit is the none choice of its question, so no command acts and the phrase goes on as a normal turn to the
 * chat model, whose routing call can still press a step. A go_to command acts only with a step answer that acts and is not none
 * ([goToRule]). A model that is not loaded yet gives no decision.
 */
internal class PhoneDecisions(val local: LocalModel) : DecisionSource {
    override fun open() = local.open()
    override fun close() = local.close()

    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
        val asked = questions.names
        val answers = local.decide(questions)?.filter { it.name in asked } ?: return null
        return goToRule(answers.map { if (it.confidence >= local.limits.getValue(it.name)) it else it.copy(choice = NONE) })
    }

    /** [answers] with a go_to command as none when no step answer acts (final contract of the model, section 5). */
    private fun goToRule(answers: List<ClassifierAnswer>) =
        if (answers.any { it.name == LiveProtocol.USER_STEP && it.choice != NONE }) answers
        else answers.map { if (it.name == LiveProtocol.USER_COMMAND && it.choice == "go_to") it.copy(choice = NONE) else it }

    private companion object {
        const val NONE = "none"
    }
}
