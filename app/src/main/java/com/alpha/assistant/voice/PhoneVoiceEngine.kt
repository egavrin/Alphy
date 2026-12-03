package com.alpha.assistant.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import java.util.Locale
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/** The states of the talk of the engine on the phone (split voice design, section 4). */
internal enum class TalkState { WAIT_NAME, LISTEN, THINK, SPEAK, STOPPED, FOLLOW }

/** After each answer, recognition stays open this long for a phrase with no name (the owner's decision of 2026-12-03). */
internal const val FOLLOW_MS = 8_000L

/**
 * The times of the engine on the phone. [listenMs]: the wait for the phrase after the name alone. [idleMs]: the battery guard, the end
 * after this long with no phrase and no speech of Alphy. [decisionWaitMs]: the longest hold of a hand-off for the decisions while the bridge
 * has a scene or a hint, below the phrase end of the bridge (1000 ms). [waitSoundMs]: the longest wait sound.
 */
internal data class PhoneTiming(val followMs: Long = FOLLOW_MS, val listenMs: Long = FOLLOW_MS, val idleMs: Long = 30 * 60_000L,
    val decisionWaitMs: Long = 900L, val waitSoundMs: Long = 15_000L)

/**
 * Own speech (the echo canceler of a phone leaves a part of Alphy's voice in the microphone): a stretch that started before the end of
 * Alphy's sound plus [OWN_MARGIN_MS] acts only by the name or a stop word. A later stretch of at least [OWN_MIN_WORDS] words, of which at
 * least [OWN_SHARE] are words of the last reply, is dropped within [OWN_WINDOW_MS] after the end of the sound.
 */
internal const val OWN_MARGIN_MS = 400L
internal const val OWN_SHARE = 0.6
internal const val OWN_MIN_WORDS = 3
internal const val OWN_WINDOW_MS = 3_000L

/** The gate of a touch, as in [LiveVoiceSession]: closed until this long after the end of a touch, and at most this long after its down. */
private const val TOUCH_TAIL_MS = 300L
private const val TOUCH_HOLD_MS = 1_000L
/** The step of the clock that reports each sentence at its first sound. */
private const val TICK_MS = 20L

/**
 * The voice mode on the phone (split voice design, sections 2 to 7, E1 to E16): the capture of [LiveAudio] with the echo canceler goes to
 * [Stretches] on one worker, which cuts each stretch of speech and reads it with the recognizer of [PhoneParts]. The name «Альфи», a stop
 * word, and each finished phrase act by [TalkState]. Each phrase is one hand-off to the bridge, with one call of [DecisionSource] beside it.
 * The Silero voice speaks each text of the bridge sentence by sentence on a second worker, and a clock on the main thread reports each
 * sentence to the bridge at its first sound. No microphone sound leaves the phone. All state and each host call stay on the main thread.
 */
internal class PhoneVoiceEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val audio: () -> LiveAudio,
    private val parts: () -> PhoneParts,
    private val decisions: DecisionSource,
    private val listenWay: () -> ListenWay,
    /** The Silero speaker of «Голос ассистента», read for each sentence. */
    private val speaker: () -> SileroSpeaker,
    private val timing: PhoneTiming = PhoneTiming(),
) : VoiceEngine {
    override var active by mutableStateOf(false); private set
    override var phase by mutableStateOf(LivePhase.IDLE); private set
    override var level by mutableStateOf(0f); private set
    override var status by mutableStateOf(""); private set
    override val settingsRequired = false
    override val stopsByTap = true
    override var userSpeaking by mutableStateOf(false); private set
    override var userMuted by mutableStateOf(false); private set
    override var speech by mutableStateOf(""); private set
    override var texts = 0; private set
    override var classifierOn = false; private set
    /** A stopped reply counts, as «Продолжай» can go on with it. */
    override val speaksNow: Boolean get() = active && (sounding || pending.isNotEmpty() || state == TalkState.STOPPED && cut.isNotEmpty())
    var state by mutableStateOf(TalkState.WAIT_NAME); private set

    private var generation = 0
    /** The hand-off of the newest turn: a late text of an earlier hand-off is not spoken (E8). */
    private var newest: String? = null
    private var host: LiveVoiceHost? = null
    private var live: LiveAudio? = null
    private var models: PhoneParts? = null
    private var waitPcm = ShortArray(0)
    private var blocks = Channel<ShortArray>(Channel.UNLIMITED)
    private var listenJob: Job? = null
    private var playJob: Job? = null
    private var tickJob: Job? = null
    private var stateJob: Job? = null
    private var idleJob: Job? = null
    private val listener = CoroutineScope(Dispatchers.Default.limitedParallelism(1))
    private val player = CoroutineScope(Dispatchers.IO.limitedParallelism(1))
    /** The phrase of the name that opened the mode (E16): "" for the name alone, null for a start by hand. */
    private var opening: String? = null

    /** The scene item text of the classifier, its item id, and the hint and the options of an offer that waits (E5). */
    /** A live check reads the scene and the offer that waits. */
    var scene: String? = null; private set
    private var sceneItem: String? = null
    var hint: String? = null; private set
    private var options: List<String> = emptyList()

    @Volatile private var captureMuted = false
    @Volatile private var touchDownMs: Long? = null
    @Volatile private var touchOpenMs = 0L
    @Volatile private var resetStretches = false
    private var awayMuted = false

    /** One sentence on the way to the speaker: its first frame, its end frame once made, and whether its first sound was reported. */
    private class Spoken(val text: String, val startFrame: Long) {
        @Volatile var endFrame = -1L
        @Volatile var readyAt = 0L
        var reported = false
        var startNanos = 0L
    }
    /** The sentences that wait for the voice, and the sentences that the voice made or makes, in order. */
    private val pending = ConcurrentLinkedDeque<String>()
    private val scheduled = ConcurrentLinkedDeque<Spoken>()
    /** The frames given to the speaker in this mode, and the epoch that a stop increases, so the voice drops the sentence that it makes. */
    private val written = AtomicLong()
    private val epoch = AtomicInteger()
    @Volatile private var making = false
    /** The wait sound plays while true (E7), and the frames of it that the speaker holds. */
    @Volatile private var waitOn = false
    @Volatile private var waitFrames = 0L
    private var waitJob: Job? = null
    /** A sentence sounds now, its text, and the next report starts a reply. */
    private var sounding = false
    /**
     * The word forms of the sentences that sounded in the last reply or sound in this one, in order, so a stop phrase of the reply stays
     * Alphy's own; and the last uptime of Alphy's sound.
     */
    private val ownForms = ArrayList<String>()
    private var soundAt = 0L
    private var replyOpen = false
    /** The sentences of a stopped reply from the start of the cut sentence (E9): «Продолжай» plays them. */
    private val cut = ArrayList<String>()
    private var onset: Pair<Long, () -> Unit>? = null
    private var lastStartNanos = 0L
    private var stops = 0

    /** The times of one turn from the end of its phrase (E12): the text, the decisions, the first sentence made, and its first sound. */
    private class TurnClock(val endedAt: Long, val textAt: Long) {
        var decisionAt = 0L
        var logged = false
    }
    private var clock: TurnClock? = null

    /** The next start opens with [phrase] as the first turn, or with recognition open for the phrase when it is empty (E16). */
    fun openWith(phrase: String) { opening = phrase }

    override fun start(host: LiveVoiceHost, firstSpeech: Boolean, triggers: JSONArray?) {
        if (active) return
        val token = ++generation
        this.host = host
        classifierOn = triggers != null; texts = 0; scene = null; sceneItem = null; hint = null; options = emptyList()
        userMuted = false; awayMuted = false; captureMuted = false; touchDownMs = null; touchOpenMs = 0L
        pending.clear(); scheduled.clear(); cut.clear(); written.set(0); waitOn = false; waitFrames = 0; sounding = false
        ownForms.clear(); soundAt = 0L
        replyOpen = false; onset = null; stops = 0; clock = null; speech = ""; newest = null
        blocks = Channel(Channel.UNLIMITED)
        active = true; status = ""; phase = LivePhase.CONNECTING
        // A local decision model loads beside the models of the mode and gives no answer until it is ready.
        decisions.open()
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { parts().also { it.open() } }
                if (token != generation) { withContext(Dispatchers.IO) { loaded.close() }; return@launch }
                models = loaded
                waitPcm = withContext(Dispatchers.IO) { waitSound(context) }
                val device = audio().also { live = it }
                if (captureMuted) device.setCaptureMuted(true)
                if (!device.open({ block -> captured(token, block) }, { onMain(token) { end(string(R.string.live_voice_focus_lost)) } })) {
                    end(string(R.string.live_voice_focus_lost)); return@launch
                }
                listenJob = listen(token, loaded)
                playJob = play(token, device, loaded)
                tickJob = scope.launch { while (isActive && token == generation) { tick(); delay(TICK_MS) } }
                rest()
                val opened = opening.also { opening = null }
                when {
                    !opened.isNullOrBlank() -> turn(opened, SystemClock.uptimeMillis(), SystemClock.uptimeMillis())
                    // A start by the button, by the assistant button, or by the name alone listens to a phrase at once, with no name.
                    else -> listenFor(timing.listenMs)
                }
                countSilence()
                refresh()
            } catch (error: CancellationException) { throw error }
            catch (error: Throwable) {
                Log.w(VOICE_LOG, "engine start failed: ${error.javaClass.simpleName}")
                if (token == generation) end(string(R.string.live_voice_phone_failed))
            }
        }
    }

    /** The capture thread: each block goes to the worker, except while a touch or a sound of a screen closes the gate (E3). */
    private fun captured(token: Int, block: ShortArray) {
        if (token != generation || captureMuted) return
        val now = SystemClock.uptimeMillis()
        if (touchDownMs?.let { now - it < TOUCH_HOLD_MS } == true || now < touchOpenMs) return
        blocks.trySend(block)
    }

    /** The worker of the microphone: the stretches of speech and their text. */
    private fun listen(token: Int, parts: PhoneParts): Job {
        val phraseEnd = parts.phraseEnd()
        val stretches = Stretches(phraseEnd)
        val source = blocks
        // The phrase end model of this mode goes with the worker.
        return listener.launch {
            var speaking = false
            var count = 0
            for (block in source) {
                if (token != generation) break
                if (resetStretches) { resetStretches = false; stretches.reset() }
                val stretch = stretches.accept(block)
                if (stretches.speaking != speaking || ++count % 5 == 0) {
                    speaking = stretches.speaking
                    val heard = speaking
                    onMain(token) { userSpeaking = heard; level = live?.level ?: 0f; refresh() }
                }
                if (stretch == null) continue
                val endedAt = stretches.endedAt
                val startedAt = stretches.startedAt
                val text = try { parts.recognize(stretch) } catch (error: Exception) {
                    Log.w(VOICE_LOG, "recognition failed: ${error.javaClass.simpleName}"); continue
                }
                val textAt = SystemClock.uptimeMillis()
                onMain(token) { phrase(text, startedAt, endedAt, textAt) }
            }
        }.also { job -> job.invokeOnCompletion { phraseEnd.close() } }
    }

    /** One stretch of speech read as [text], with its speech from [startedAt] to [endedAt] (design sections 4 and 6). */
    private fun phrase(text: String, startedAt: Long, endedAt: Long, textAt: Long) {
        val forms = SpokenWords.forms(text)
        if (forms.isEmpty()) return
        val busy = sounding || state == TalkState.THINK
        // While Alphy speaks and for a short time after, a name or a stop word that Alphy said in the reply does not count (E8).
        val own = if (busy || startedAt < soundAt + OWN_WINDOW_MS) ownForms else emptyList()
        val named = SpokenWords.heard(text, SpokenWords.NAMES, own) != null
        val stopWord = SpokenWords.heard(text, SpokenWords.STOPS, own) != null
        if (busy || startedAt < soundAt + OWN_MARGIN_MS) {
            // Alphy speaks, thinks, or spoke when this speech started: only the name or a stop word acts, and other words are no turn.
            if (!named && !stopWord) return
            if (busy) stopReply(if (named) "name" else "word", endedAt)
            val after = SpokenWords.afterName(text).orEmpty().takeIf { named }
            when {
                after != null && !SpokenWords.onlyStopsAndNames(after) -> turn(after, endedAt, textAt)
                named && !busy -> listenFor(timing.listenMs)
            }
            return
        }
        if (!named && startedAt < soundAt + OWN_WINDOW_MS && forms.size >= OWN_MIN_WORDS &&
            forms.count { it in ownForms } >= OWN_SHARE * forms.size) return
        val after = SpokenWords.afterName(text)?.takeIf { named }
        if (state == TalkState.WAIT_NAME && after == null) return
        if (after != null && SpokenWords.words(after).isEmpty()) { listenFor(timing.listenMs); return }
        if (cut.isNotEmpty() && SpokenWords.isContinue(text)) { resume(); return }
        // A stop word or phrase with nothing to stop is no question.
        if (SpokenWords.onlyStopsAndNames(text)) return
        turn(after ?: text, endedAt, textAt)
    }

    /** A finished phrase is a turn (E4, E5, E10): one hand-off, and one call of the decisions at the same time. */
    private fun turn(words: String, endedAt: Long, textAt: Long) {
        val host = host ?: return
        cut.clear()
        moveTo(TalkState.THINK)
        startWait()
        val turnClock = TurnClock(endedAt, textAt).also { clock = it }
        val piece = LiveProtocol.newId()
        val delegation = LiveProtocol.newId().also { newest = it }
        host.inputStarted()
        host.inputText(words, piece)
        host.turn(UserTurn(words, 0, 0, false))
        countSilence()
        val token = generation
        val asked = PhraseQuestions(scene, words, hint, options)
        val decided = if (classifierOn) scope.async { decisions.decide(asked) } else null
        // A command or an answer to an offer can answer the turn with no routing call, so the hand-off waits a little for them.
        val hold = decided != null && (scene != null || hint != null)
        scope.launch {
            var delivered = false
            fun deliver(answers: List<ClassifierAnswer>?) {
                if (delivered || answers == null || token != generation) return
                delivered = true
                turnClock.decisionAt = SystemClock.uptimeMillis()
                if (turnClock.logged) Log.i(VOICE_LOG, "turn decision_ms=${turnClock.decisionAt - turnClock.endedAt}")
                this@PhoneVoiceEngine.host?.decision(LiveEvent.Decision(piece, true, answers, 0))
            }
            if (hold) deliver(withTimeoutOrNull(timing.decisionWaitMs) { decided?.await() })
            if (token != generation) return@launch
            this@PhoneVoiceEngine.host?.delegation(delegation, words)
            if (!delivered) deliver(decided?.await())
        }
    }

    override fun commentary(delegationId: String, text: String): String {
        if (active && delegationId == newest) { texts++; say(text) }
        return LiveProtocol.newId()
    }

    override fun thinking(text: String, delegationId: String?) {
        if (!active || delegationId != null && delegationId != newest) return
        texts++
        say(text)
    }

    /** The voice says the text after the mark, or a text with no mark whole (E6). While a reply is stopped, the text waits for «Продолжай». */
    private fun say(text: String) {
        val spoken = if (LiveProtocol.MARK in text) text.substringAfter(LiveProtocol.MARK) else text
        val sentences = SileroText.sentences(spoken, words = false).filter { SpokenWords.words(it).isNotEmpty() }
        if (sentences.isEmpty()) {
            // A turn that the bridge answered with no words (a ready view, a command with no sentence) ends its wait here.
            if (pending.isEmpty() && scheduled.isEmpty() && !sounding) { stopWait(); if (state == TalkState.THINK) listenFor(timing.followMs, TalkState.FOLLOW) }
            return
        }
        if (state == TalkState.STOPPED) { cut += sentences; return }
        pending += sentences
        countSilence()
        refresh()
    }

    /** The worker of the voice: each sentence in order, and the wait sound while no sentence waits (E6, E7). */
    private fun play(token: Int, device: LiveAudio, parts: PhoneParts): Job = player.launch {
        var waitAt = 0
        while (isActive && token == generation) {
            val sentence = pending.pollFirst()
            if (sentence == null) {
                if (waitOn && waitPcm.isNotEmpty() && written.get() - device.playedFrames() < parts.voiceRate / 4) {
                    val piece = ShortArray(minOf(parts.voiceRate / 10, waitPcm.size - waitAt)) { waitPcm[waitAt + it] }
                    waitAt = (waitAt + piece.size) % waitPcm.size
                    device.play(piece); written.addAndGet(piece.size.toLong()); waitFrames += piece.size
                } else delay(10)
                continue
            }
            making = true
            if (waitFrames > 0) { waitOn = false; waitFrames = 0; device.flushPlayback() }
            val stamp = epoch.get()
            val item = Spoken(sentence, written.get())
            try {
                parts.speak(sentence, speaker()) { chunk ->
                    if (stamp != epoch.get() || token != generation) throw StopSpeech()
                    if (item.readyAt == 0L) { item.readyAt = SystemClock.uptimeMillis(); scheduled += item }
                    device.play(chunk)
                    written.addAndGet(chunk.size.toLong())
                }
                item.endFrame = written.get()
            } catch (_: StopSpeech) {
            } catch (error: Exception) {
                // A sentence that the voice cannot make is left out, and the rest goes on.
                Log.w(VOICE_LOG, "voice failed: ${error.javaClass.simpleName}")
                item.endFrame = written.get()
            } finally { making = false }
        }
    }

    private class StopSpeech : RuntimeException()

    /** The clock of the main thread: each sentence at its first sound, and the end of the reply at the end of its sound (E6). */
    private fun tick() {
        val device = live ?: return
        val played = device.playedFrames()
        for (item in scheduled) {
            if (item.reported || played <= item.startFrame) continue
            item.reported = true
            val nanos = SystemClock.elapsedRealtimeNanos()
            item.startNanos = nanos; lastStartNanos = nanos
            val start = !replyOpen
            replyOpen = true; sounding = true
            if (start) ownForms.clear()
            ownForms += SpokenWords.forms(item.text)
            speech = if (start) item.text else "$speech ${item.text}"
            if (state != TalkState.STOPPED) moveTo(TalkState.SPEAK)
            logTurn(item)
            host?.outputText(item.text, 0, 0, start, nanos)
            onset?.takeIf { it.first <= nanos }?.let { (_, fire) -> onset = null; fire() }
        }
        if (sounding || waitOn) soundAt = SystemClock.uptimeMillis()
        while (scheduled.peekFirst()?.let { it.reported && it.endFrame >= 0 && played >= it.endFrame } == true) scheduled.pollFirst()
        if (replyOpen && scheduled.isEmpty() && pending.isEmpty() && !making) endReply()
        refresh()
    }

    private fun logTurn(item: Spoken) {
        val turn = clock?.takeIf { !it.logged } ?: return
        turn.logged = true
        fun since(at: Long) = if (at == 0L) -1 else at - turn.endedAt
        Log.i(VOICE_LOG, String.format(Locale.ROOT, "turn text_ms=%d decision_ms=%d first_sentence_ms=%d first_sound_ms=%d",
            since(turn.textAt), since(turn.decisionAt), since(item.readyAt), SystemClock.uptimeMillis() - turn.endedAt))
    }

    /** The end of a reply: recognition stays open [PhoneTiming.followMs] for a phrase with no name (E14). */
    private fun endReply() {
        replyOpen = false; sounding = false
        host?.outputEnded(0)
        listenFor(timing.followMs, TalkState.FOLLOW)
        countSilence()
    }

    /** Stops the reply at once (E8): the sentence that sounds and the rest wait for «Продолжай» (E9). [cause] goes to the log of E12. */
    private fun stopReply(cause: String?, wordAt: Long) {
        epoch.incrementAndGet()
        val rest = scheduled.filter { it.endFrame < 0 || (live?.playedFrames() ?: 0L) < it.endFrame }.map { it.text } + pending
        pending.clear(); scheduled.clear(); onset = null
        stopWait()
        live?.flushPlayback()
        cut.clear(); cut += rest
        val wasOpen = replyOpen
        if (sounding) soundAt = SystemClock.uptimeMillis()
        replyOpen = false; sounding = false
        if (wasOpen) host?.outputEnded(0)
        if (cause != null) {
            stops++
            Log.i(VOICE_LOG, String.format(Locale.ROOT, "stop cause=%s silence_ms=%d stops=%d sentences=%d", cause,
                SystemClock.uptimeMillis() - wordAt, stops, cut.size))
        }
        listenFor(timing.followMs, TalkState.STOPPED)
    }

    /** «Продолжай» (E9): the cut sentence from its start, then the rest. */
    private fun resume() {
        pending += cut
        cut.clear()
        moveTo(TalkState.SPEAK)
        refresh()
    }

    override fun tapStop() { if (active && (sounding || state == TalkState.THINK)) stopReply("tap", SystemClock.uptimeMillis()) }

    /** Recognition is open for [ms] in [open], then the mode waits for the name again, or listens on in the way «Всегда». */
    private fun listenFor(ms: Long, open: TalkState = TalkState.LISTEN) {
        moveTo(open)
        val token = generation
        stateJob = scope.launch {
            delay(ms)
            if (token == generation && state == open) rest()
        }
    }

    /** The state with nothing to do: wait for the name, or listen to each phrase in the way «Всегда» (E10). */
    private fun rest() = moveTo(if (listenWay() == ListenWay.ALWAYS) TalkState.LISTEN else TalkState.WAIT_NAME)

    private fun moveTo(next: TalkState) {
        stateJob?.cancel(); stateJob = null
        state = next
        refresh()
    }

    private fun startWait() {
        if (waitPcm.isEmpty()) return
        waitOn = true
        waitJob?.cancel()
        val token = generation
        waitJob = scope.launch { delay(timing.waitSoundMs); if (token == generation) stopWait() }
    }

    private fun stopWait() {
        waitOn = false
        waitJob?.cancel(); waitJob = null
        if (waitFrames > 0) { waitFrames = 0; if (!sounding) live?.flushPlayback() }
    }

    override fun onsetAfter(armedNanos: Long, fire: () -> Unit) {
        val token = generation
        if (lastStartNanos >= armedNanos && sounding) scope.launch { if (token == generation) fire() } else onset = armedNanos to fire
    }

    override fun cancelOnset() { onset = null }

    /** Drops the sentences of [sentence] that wait, in the queue or in a stopped reply. */
    override fun skip(sentence: String) {
        for (part in SileroText.sentences(sentence, words = false)) { pending.removeFirstOccurrence(part); cut.remove(part) }
    }

    override fun createItem(text: String): String? {
        if (!active || !classifierOn) return null
        val id = LiveProtocol.newId()
        val item = "item_$id"
        scene = text; sceneItem = item
        val token = generation
        // The bridge keeps the returned id first, so the answer comes later, as the server answer of GPT-Live does.
        scope.launch { if (token == generation) host?.itemCreated(id, item) }
        return id
    }

    override fun deleteItem(itemId: String) { if (itemId == sceneItem) { scene = null; sceneItem = null } }

    override fun updateTriggers(hint: String?, options: List<String>) {
        if (!active || !classifierOn) return
        this.hint = hint; this.options = options
    }

    override fun mute(muted: Boolean) { userMuted = muted; applyMute() }

    override fun away(away: Boolean) {
        if (away && active) { stopReply(null, 0); cut.clear() }
        awayMuted = away
        applyMute()
    }

    private fun applyMute() {
        val muted = userMuted || awayMuted
        if (!active || muted == captureMuted) return
        captureMuted = muted
        try { live?.setCaptureMuted(muted) } catch (_: Exception) { end(string(R.string.live_voice_phone_failed)); return }
        if (muted) { resetStretches = true; level = 0f; userSpeaking = false }
        refresh()
    }

    override fun touch(down: Boolean) {
        val now = SystemClock.uptimeMillis()
        if (down) touchDownMs = now else { touchDownMs = null; touchOpenMs = maxOf(touchOpenMs, now + TOUCH_TAIL_MS) }
    }

    override fun sound(ms: Long) { touchOpenMs = maxOf(touchOpenMs, SystemClock.uptimeMillis() + ms + TOUCH_TAIL_MS) }

    /** The battery guard: the mode ends after [PhoneTiming.idleMs] with no phrase, no speech of Alphy, and no running hand-off. */
    override fun countSilence() {
        idleJob?.cancel()
        if (!active) return
        idleJob = after(timing.idleMs) { if (speaksNow || host?.handOffRunning() == true) countSilence() else end(string(R.string.live_voice_idle_end)) }
    }

    override fun stop(status: String) { if (active) end(status) else this.status = "" }

    private fun end(status: String) {
        if (!active) return
        generation++
        epoch.incrementAndGet()
        active = false; this.status = status; userSpeaking = false; level = 0f; speech = ""
        pending.clear(); scheduled.clear(); cut.clear(); onset = null; waitOn = false; sounding = false; replyOpen = false
        stateJob?.cancel(); idleJob?.cancel(); waitJob?.cancel(); tickJob?.cancel()
        blocks.close()
        val device = live; live = null
        val loaded = models; models = null
        val jobs = listOfNotNull(listenJob, playJob)
        listenJob = null; playJob = null
        device?.close()
        decisions.close()
        // The models go when both workers stopped, as a recognition or a sentence can still run on them.
        if (loaded != null) scope.launch(Dispatchers.IO) { jobs.forEach { it.cancelAndJoin() }; loaded.close() }
        refresh()
        val host = host
        this.host = null
        host?.ended(status, false)
    }

    private fun refresh() {
        phase = when {
            !active -> LivePhase.IDLE
            models == null || live == null -> LivePhase.CONNECTING
            captureMuted -> LivePhase.MUTED
            sounding -> LivePhase.SPEAKING
            state == TalkState.WAIT_NAME -> LivePhase.WAITING
            else -> LivePhase.LISTENING
        }
    }

    private fun onMain(token: Int, action: () -> Unit) { scope.launch { if (token == generation) action() } }

    private fun after(ms: Long, action: () -> Unit): Job {
        val token = generation
        return scope.launch { delay(ms); if (token == generation) action() }
    }

    private fun string(id: Int) = context.getString(id)
}

/** The wait sound of the assets (tools/voice/wait_sound.py): 24 kHz mono PCM16 after a 44-byte header. */
private fun waitSound(context: Context): ShortArray = runCatching {
    val bytes = context.assets.open("voice/wait.wav").use { it.readBytes() }
    val buffer = java.nio.ByteBuffer.wrap(bytes, 44, bytes.size - 44).order(java.nio.ByteOrder.LITTLE_ENDIAN)
    ShortArray(buffer.remaining() / 2) { buffer.short }
}.getOrDefault(ShortArray(0))
