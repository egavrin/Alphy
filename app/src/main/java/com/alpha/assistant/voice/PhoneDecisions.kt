package com.alpha.assistant.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import java.util.Locale

/**
 * The state of one local question (local decision model, L3). SHADOW: both answer, the cloud answer acts, and the app compares. LOCAL: the
 * phone answers at or over its limit, the cloud under it. CLOUD: the question failed the proof and stays in the cloud.
 */
internal enum class DecisionState { SHADOW, LOCAL, CLOUD }

/**
 * The proof of the phone (L4), in the preferences file [store]: the switch of the local model, and for each question of the model [version]
 * its state and its counts. Numbers only, no phrase text. A new version has its own keys, so its proof starts in SHADOW.
 */
internal class DecisionProof(context: Context, store: String, private val version: String) {
    private val prefs = context.getSharedPreferences(store, Context.MODE_PRIVATE)

    /** The switch of «Решения на телефоне»: off sends every question to the cloud. */
    var on: Boolean
        get() = prefs.getBoolean(ON, true)
        set(value) { prefs.edit().putBoolean(ON, value).apply() }

    fun state(name: String): DecisionState = prefs.getString(key(name, "state"), null)?.let { s -> DecisionState.entries.find { it.name == s } }
        ?: DecisionState.SHADOW
    fun compared(name: String): Int = prefs.getInt(key(name, "compared"), 0)
    fun agreed(name: String): Int = prefs.getInt(key(name, "agreed"), 0)

    /**
     * One answer of the phone at or over its limit, compared with the cloud. With [promote], after [PROOF_ANSWERS] comparisons the question
     * moves to LOCAL at [PROOF_PERCENT] or more agreement, else to CLOUD.
     */
    @Synchronized fun record(name: String, agree: Boolean, promote: Boolean) {
        val compared = compared(name) + 1
        val agreed = agreed(name) + if (agree) 1 else 0
        val edit = prefs.edit().putInt(key(name, "compared"), compared).putInt(key(name, "agreed"), agreed)
        if (promote && state(name) == DecisionState.SHADOW && compared >= PROOF_ANSWERS) {
            edit.putString(key(name, "state"), if (agreed * 100 >= PROOF_PERCENT * compared) DecisionState.LOCAL.name else DecisionState.CLOUD.name)
        }
        edit.apply()
    }

    /** «Начать проверку заново»: each question of this version is in SHADOW with no counts. */
    @Synchronized fun reset() {
        val edit = prefs.edit()
        prefs.all.keys.filter { it.startsWith("$version/") }.forEach(edit::remove)
        edit.apply()
    }

    private fun key(name: String, field: String) = "$version/$name/$field"

    companion object {
        const val STORE = "alpha_local_decisions"
        /** The comparisons of a question before it leaves SHADOW, and the least agreement in percent that moves it to LOCAL. */
        const val PROOF_ANSWERS = 300
        const val PROOF_PERCENT = 97
        private const val ON = "on"
    }
}

/**
 * The decisions of the engine on the phone (L3, L6): the questions that [local] may not take (such as photos) go to [cloud]. The phone
 * answers first. A taken LOCAL answer that settles the phrase ([settles]) acts at once: no cloud call, and the other open questions get no
 * answer. When every open question that the phone may take is LOCAL, the cloud gets only the other questions and those under their
 * limits. Else the cloud answers, a LOCAL question takes the phone answer at or over its limit, and a SHADOW question is
 * compared. A go_to command of the phone counts only with a step of the phone that is not none ([goToRule]). With no cloud answer, the sure
 * LOCAL answers still act. The log tag [VOICE_LOG] gets numbers and question names only.
 */
internal class PhoneDecisions(val local: LocalModel, private val cloud: DecisionSource, val proof: DecisionProof) : DecisionSource {
    private val times = ArrayDeque<Long>()

    /** The questions of the local model, in the order of its model.json. */
    val questions: List<String> get() = local.limits.keys.toList()
    val trained: Boolean get() = local.trained
    /** The median time of the local model on a phrase in this run of the app, or null before the first. */
    val medianMs: Long? get() = synchronized(times) { times.sorted().getOrNull(times.size / 2) }

    /** The state of [name]: a trial model keeps each question in SHADOW (L7). */
    fun state(name: String): DecisionState = if (!local.trained) DecisionState.SHADOW else proof.state(name)

    override fun open() { if (proof.on) local.open() }
    override fun close() = local.close()

    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
        if (!proof.on) return cloud.decide(questions)
        val open = questions.names
        val asked = local.asks(questions)
        val states = local.limits.keys.filter { it in open }.associateWith(::state)
        // A LOCAL question whose slots this phrase does not have is asked of no one (tools/decisions/MODEL_JSON.md, "needs").
        val todo = open - states.filter { (name, state) -> state == DecisionState.LOCAL && name !in asked }.keys
        val run = asked.filter { states[it] != DecisionState.CLOUD }.toSet()
        fun sure(answers: List<ClassifierAnswer>?, state: DecisionState?) = answers.orEmpty().filter { answer ->
            answer.name in run && (state == null || states[answer.name] == state) && answer.confidence >= local.limits.getValue(answer.name)
        }
        // The phone answers first (milliseconds). A taken answer that settles the phrase acts at once, with no cloud call.
        val (answers, ms) = timed(run, questions)
        val taken = sure(answers, DecisionState.LOCAL).let { goToRule(it, it) }
        if (taken.any(::settles)) {
            log(ms, taken, false, 0, 0)
            return taken
        }
        // The questions that the phone may take decide the path; the others (photos) always go to the cloud.
        if (todo.filter { it in states }.all { states[it] == DecisionState.LOCAL }) {
            val rest = todo - taken.map { it.name }.toSet()
            val fromCloud = if (rest.isEmpty()) null else cloud.decide(questions.only(rest))
            log(ms, taken, rest.isNotEmpty(), 0, 0)
            return if (rest.isNotEmpty() && fromCloud == null && taken.isEmpty()) null else taken + fromCloud.orEmpty()
        }
        val fromCloud = cloud.decide(questions.only(todo))
        var agree = 0
        var differ = 0
        if (fromCloud != null) for (answer in goToRule(sure(answers, DecisionState.SHADOW), sure(answers, null))) {
            val other = fromCloud.find { it.name == answer.name } ?: continue
            val same = other.choice == answer.choice
            if (same) agree++ else differ++
            proof.record(answer.name, same, local.trained)
        }
        log(ms, taken, true, agree, differ)
        return if (fromCloud == null) taken.ifEmpty { null } else fromCloud.filter { answer -> taken.none { it.name == answer.name } } + taken
    }

    /** A taken answer that settles its phrase: a command other than none, or accept or refuse to the hint that waits. */
    private fun settles(answer: ClassifierAnswer) = when (answer.name) {
        LiveProtocol.USER_COMMAND -> answer.choice != "none"
        LiveProtocol.USER_OFFER -> answer.choice == LiveProtocol.ACCEPT || answer.choice == LiveProtocol.REFUSE
        else -> false
    }

    /**
     * [answers] without a go_to command when [steps] holds no step answer other than none: a go_to of the phone acts only with a step that
     * the phone also takes (final contract of the model, section 5). The command question then goes to the cloud.
     */
    private fun goToRule(answers: List<ClassifierAnswer>, steps: List<ClassifierAnswer>) =
        if (steps.any { it.name == LiveProtocol.USER_STEP && it.choice != "none" }) answers
        else answers.filterNot { it.name == LiveProtocol.USER_COMMAND && it.choice == "go_to" }

    /** The answers of the local model to [run] and its time in ms, or no answers and -1 when it did not run or is not loaded yet. */
    private suspend fun timed(run: Set<String>, questions: PhraseQuestions): Pair<List<ClassifierAnswer>?, Long> {
        if (run.isEmpty()) return null to -1L
        val startedAt = SystemClock.elapsedRealtime()
        val answers = local.decide(questions.only(run)) ?: return null to -1L
        val ms = SystemClock.elapsedRealtime() - startedAt
        synchronized(times) { times.addLast(ms); if (times.size > TIMES) times.removeFirst() }
        return answers to ms
    }

    private fun log(ms: Long, taken: List<ClassifierAnswer>, cloudCall: Boolean, agree: Int, differ: Int) =
        Log.i(VOICE_LOG, String.format(Locale.ROOT, "decisions local_ms=%d took=%s cloud=%b agree=%d differ=%d", ms,
            taken.joinToString("+") { it.name }.ifEmpty { "-" }, cloudCall, agree, differ))

    private companion object {
        /** The local times that the median of «Голос» reads. */
        const val TIMES = 101
    }
}
