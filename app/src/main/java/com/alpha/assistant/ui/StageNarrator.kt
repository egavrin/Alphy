package com.alpha.assistant.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import android.os.SystemClock
import android.util.Log
import com.alpha.assistant.tools.SceneNarration
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.VOICE_LOG
import com.alpha.assistant.voice.afterSentenceEnd
import com.alpha.assistant.voice.coversSentence
import com.alpha.assistant.voice.startsSentence
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The cause that ends a walk (plan "one scene", decision 14), with the short [word] of its log line `walk end`. A [speech] cause is a stop by
 * the person's voice: the speech of a new turn, a stop word, the name, a tap on the strip, or the app that left the screen.
 */
internal enum class WalkStop(val word: String, val speech: Boolean = false) {
    LAST("last"), SPEECH("speech", true), STOP_WORD("stop-word", true), NAME("name", true), STRIP("strip", true), AWAY("away", true),
    TAP("tap"), COMMAND("command"), ANSWER("answer"), STAGE("stage"), PRESS("press"), NO_TEXT("no-text"), UNSAYABLE("unsayable"),
    ERROR("error"), END("end")
}

/**
 * One walk for «Проверка» (W6): its start in wall time, its count of steps, the last step that it showed, and its [end], null while it runs.
 * A [failed] press names its step and the milliseconds it waited.
 */
internal data class WalkRun(val startedAt: Long, val steps: Int, val step: Int = 0, val end: WalkStop? = null, val failed: Int = 0, val waitedMs: Long = 0,
    /** What ended it in plain words, such as «касание: шаги → 3», for a tap or a stage change, else null: the end of a failed press names its step (P0.3 of Alpha 58). */
    val cause: String? = null,
    /** The count of changes of the scene during the walk that no press and no gesture of a person made (P0.3). */
    val unmarked: Int = 0,
    /** The last step whose sentence started to sound, from 1, or 0 (P0.4): [step] is the last step that the walk showed. */
    val sounded: Int = 0)

/** The last walk of this run of the app (W6). */
internal object WalkLog {
    var last by mutableStateOf<WalkRun?>(null)
}

/**
 * The walk of a stepped scene with the voice (plan "one scene", decisions 14 to 16). The bridge owns it and calls it on the main thread.
 * The narrator sends the sentence of step K, arms at the first transcript piece that starts that sentence, and at the sync fire presses step
 * K and sends the sentence of step K+1, so at most one sentence waits. A piece that does not go on with the armed sentence before its end
 * disarms it, so the opener, a wait line, or the own words of the voice move no step, and a repeated sentence moves no second step
 * (ruling 2 of stage 2). A stop calls [skip] for the waiting sentence. [skipAfterSpeech] is true for branch (b) of Task 24: a stop by speech
 * skips too (ruling 1 of stage 2). [scope] runs the presses on the main thread.
 */
internal class StageNarrator(
    private val send: (String) -> Unit,
    /** Presses a step. The cause names a sync fire only: "exact" (the transcript comparison) or "classifier" (K5, K9), else null. */
    private val press: suspend (step: String, cause: String?) -> Boolean,
    private val stepText: () -> String?,
    private val onsetAfter: (Long, () -> Unit) -> Unit,
    private val cancelOnset: () -> Unit,
    private val skip: (String) -> Unit,
    private val skipAfterSpeech: Boolean,
    private val scope: CoroutineScope,
    /** The count of output transcript pieces so far, so a classifier answer can tell a piece after the send of a sentence (K5). */
    private val pieces: () -> Long = { 0L },
    /** The voice can say a text. A sentence that it cannot say ends the walk at the present step, so no step moves with no sound (Alpha 52, L4). */
    private val sayable: (String) -> Boolean = { true },
) {
    var walking by mutableStateOf(false); private set
    /** The line of the last step sounds: the walk has ended, but a stop in that line can still go on with it (the longer telling of 2026-12-04). */
    var saysLast = false; private set
    /** The scene of the last walk. */
    var scene: String? = null; private set
    /** The step of the last press of the walk, from 1, or 0 before the first press. */
    var step = 0; private set
    private var steps: List<String> = emptyList()
    private var narration = SceneNarration(false, emptyMap(), null)
    /** The step whose sentence went to the voice and waits to be heard, its text, and whether its step is already pressed. */
    private var waiting: Int? = null
    private var waitingText: String? = null
    private var waitingPressed = false
    /** The transcript started the waiting sentence, so its sync fire is pending, and [confirmed] once the whole sentence came. */
    private var armed = false
    private var confirmed = false
    /** The transcript of the voice since the end of its last sentence, or since the last reply boundary when no sentence is armed. */
    private var heard = ""
    /** A reply boundary came inside the armed sentence since the last piece ([boundary]). */
    private var crossed = false
    /** The step with no sentence that the narrator presses at the next reply end, and then says its step text (decision 14). */
    private var cardStep: Int? = null
    /** The press of the walk that runs now. A stop cancels it, so a press that the stage has not run yet never runs (fix list item 1). */
    private var pressJob: Job? = null
    /** The piece count when the waiting sentence went out (K5). */
    private var sentAt = 0L
    /** Starts the walk of [toolId] from its first step: the sentence of step 1 goes to the voice at once and waits behind the opener. */
    fun start(toolId: String, steps: List<String>, narration: SceneNarration) {
        walk(toolId, steps, narration, 1)
        sendStep(1, send = true)
    }

    /**
     * The walk of the rest of the steps of [toolId] after [present] («Продолжай», decision 16). Gives the sentence of the next step for the
     * caller to say, and the narrator arms on it as on its own. Null when no step is left, or when that step has no sentence: then the
     * narrator presses it and says its step text.
     */
    fun rest(toolId: String, steps: List<String>, narration: SceneNarration, present: Int): String? {
        if (present >= steps.size) return null
        walk(toolId, steps, narration, present + 1)
        sendStep(present + 1, send = false)
        return waitingText.takeIf { walking }
    }

    private fun walk(toolId: String, steps: List<String>, narration: SceneNarration, from: Int) {
        stop(WalkStop.ANSWER)
        scene = toolId; this.steps = steps; this.narration = narration
        walking = true; heard = ""; crossed = false; cardStep = null; step = from - 1
        WalkLog.last = WalkRun(System.currentTimeMillis(), steps.size, step)
        val texts = steps.indices.joinToString("") { if (narration.sentence(it + 1) != null) "y" else "n" }
        Log.i(VOICE_LOG, "walk start scene=$toolId steps=${steps.size} from=$from texts=$texts")
    }

    /** The end of the walk (W1): one log line with its [reason] and the last shown step, and the run for «Проверка». */
    private fun end(reason: WalkStop, failed: Int = 0, waitedMs: Long = 0, detail: String = "", cause: String? = null) {
        walking = false
        cardStep = null
        val run = WalkLog.last ?: WalkRun(System.currentTimeMillis(), steps.size)
        Log.i(VOICE_LOG, "walk end reason=${reason.word} step=$step/${steps.size} sounded=${run.sounded} unmarked=${run.unmarked} scene=$scene$detail")
        WalkLog.last = run.copy(step = step, end = reason, failed = failed, waitedMs = waitedMs, cause = cause)
    }

    /** A change of the scene that no press and no gesture made came during the walk: the block counts it (P0.3). */
    fun unmarked() { WalkLog.last = WalkLog.last?.copy(unmarked = (WalkLog.last?.unmarked ?: 0) + 1) }

    /** The sentence of step [k] started to sound (P0.4). */
    private fun sounds(k: Int) { WalkLog.last = WalkLog.last?.takeIf { it.end == null }?.copy(sounded = k) ?: WalkLog.last }

    /** Sends the sentence of [k]. A step with no sentence is pressed at once when nothing is said before it, else at the next reply end. */
    private fun sendStep(k: Int, send: Boolean) {
        val sentence = narration.sentence(k)
        when {
            sentence != null && !sayable(sentence) -> end(WalkStop.UNSAYABLE)
            sentence != null -> { wait(k, sentence, pressed = false); if (send) send(LiveProtocol.MARK + sentence) }
            k == 1 || !send -> pressCard(k)
            else -> cardStep = k
        }
    }

    private fun wait(k: Int, sentence: String, pressed: Boolean) {
        waiting = k; waitingText = sentence; waitingPressed = pressed; armed = false; confirmed = false; sentAt = pieces()
    }

    /** Runs a press of the walk of [walkOf]: an exception ends the walk with the reason error, so no walk hangs on it (W2). */
    private fun launchPress(walkOf: String?, block: suspend () -> Unit) {
        pressJob = scope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (failure: Exception) { if (walking && scene == walkOf) end(WalkStop.ERROR, detail = " error=${failure.javaClass.simpleName}") }
        }
    }

    /**
     * Presses step [k] (W4): when the step does not show in the wait of [press], the walk presses it one more time and waits again, then ends
     * with the reason press, its step, and the whole wait. False when the step did not show or the walk of [walkOf] ended.
     */
    private suspend fun pressed(k: Int, cause: String?, walkOf: String?): Boolean {
        val at = SystemClock.uptimeMillis()
        for (attempt in 1..2) {
            if (!walking || scene != walkOf) return false
            if (press(steps[k - 1], cause)) return true
            if (attempt == 1) Log.w(VOICE_LOG, "walk press retry step=$k after_ms=${SystemClock.uptimeMillis() - at}")
        }
        val waited = SystemClock.uptimeMillis() - at
        if (walking && scene == walkOf) end(WalkStop.PRESS, failed = k, waitedMs = waited, detail = " failed=$k waited_ms=$waited")
        return false
    }

    /** Presses step [k] with no sentence, then sends its step text (the card or the caption), which exists only after the press. */
    private fun pressCard(k: Int) {
        val walkOf = scene
        launchPress(walkOf) {
            if (!pressed(k, null, walkOf)) return@launchPress
            step = k
            val card = stepText()?.takeIf { it.isNotBlank() }
            if (!walking || scene != walkOf) return@launchPress
            when {
                card == null && k == steps.size -> end(WalkStop.LAST)
                // Two steps in a row with nothing to say: no reply comes whose end would press the next one (W2).
                card == null && narration.sentence(k + 1) == null -> end(WalkStop.NO_TEXT)
                card == null -> sendStep(k + 1, send = true)
                !sayable(card) -> end(WalkStop.UNSAYABLE)
                else -> { wait(k, card, pressed = true); send(LiveProtocol.MARK + card) }
            }
        }
    }

    /** Each output transcript piece of the voice (decision 14). A reply start is not necessary: a sentence can come inside the reply before it. */
    fun output(text: String, replyStart: Boolean, arrivedNanos: Long) {
        if (!walking) return
        if (replyStart) boundary()
        val across = crossed
        crossed = false
        var said = heard + text
        heard = afterSentenceEnd(said)
        val sentence = waitingText ?: return
        val k = checkNotNull(waiting)
        if (armed) {
            if (confirmed) return
            if (startsSentence(said, sentence)) { confirmed = coversSentence(said, sentence); return }
            // The voice said other words before the end of the sentence: no step moves on them.
            armed = false
            cancelOnset()
            // After a reply boundary, this piece starts anew, so the words before the boundary block no later arm.
            if (across) { said = text; heard = afterSentenceEnd(text) }
        }
        // The start of a sentence after an end inside this piece, or the whole sentence when this piece ends it.
        val start = heard.ifBlank { said }
        if (startsSentence(start, sentence)) {
            armed = true
            sounds(k)
            confirmed = coversSentence(start, sentence)
            onsetAfter(arrivedNanos) { fire(k, "exact") }
        }
    }

    /**
     * The second signal of a walk (plan "one scene", K5): a classifier answer that names [k], the step of the waiting sentence, for the piece
     * number [piece] after the send of that sentence, counts as its start while no exact match armed it. The step moves at once, and the next
     * sentence goes out. The first of the two signals acts, and the second does nothing.
     */
    fun classified(k: Int, piece: Long) {
        if (!walking || waiting != k || armed || piece <= sentAt) return
        armed = true
        sounds(k)
        fire(k, "classifier")
    }

    /** The sync fire of step [k] by [cause]: presses it and sends the sentence of the next step. */
    private fun fire(k: Int, cause: String) {
        if (!walking || waiting != k || !armed) return
        val done = waitingPressed
        waiting = null; waitingText = null; armed = false
        val walkOf = scene
        launchPress(walkOf) {
            if (!done && !pressed(k, cause, walkOf)) return@launchPress
            step = k
            if (!walking || scene != walkOf) return@launchPress
            if (k < steps.size) sendStep(k + 1, send = true) else { end(WalkStop.LAST); saysLast = true }
        }
    }

    /** The end of a reply: a step with no sentence is pressed now, and its step text goes to the voice (decision 14). */
    fun replyEnded() {
        boundary()
        saysLast = false
        if (!walking) return
        val k = cardStep ?: return
        cardStep = null
        pressCard(k)
    }

    /**
     * A reply end or a reply start. The transcript runs ahead of the audio, and a reply ends by its audio, so a boundary can fall inside a
     * sentence (live record live-2-uxHeart): an armed sentence keeps its words, and other words before the boundary go.
     */
    private fun boundary() { if (armed && !confirmed) crossed = true else heard = "" }

    /**
     * Stops the walk (decision 15). The sentence that plays ends. The waiting sentence gets [skip], for speech only with [skipAfterSpeech].
     * It never starts again by itself.
     */
    fun stop(reason: WalkStop, cause: String? = null, detail: String = "") {
        saysLast = false
        if (!walking) return
        end(reason, detail = detail, cause = cause)
        cancelOnset()
        pressJob?.cancel(); pressJob = null
        val sentence = waitingText.takeIf { !armed }
        waiting = null; waitingText = null; armed = false; confirmed = false; cardStep = null
        if (sentence != null && (!reason.speech || skipAfterSpeech)) skip(sentence)
    }
}
