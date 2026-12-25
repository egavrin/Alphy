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
 * has a scene or a hint, below the phrase end of the bridge (1000 ms). [waitFirstMs]: the first wait phrase comes this long after the phrase
 * end when no sentence of the reply sounds, and [waitSecondMs]: the second one this long after the first (Alpha 51, R4). [pauseMs]: the silence
 * after the name alone stopped a walk, after which the walk goes on (the longer telling of 2026-12-04, T8); a phrase in it is still a turn.
 */
internal data class PhoneTiming(val followMs: Long = FOLLOW_MS, val listenMs: Long = FOLLOW_MS, val idleMs: Long = 30 * 60_000L,
    val decisionWaitMs: Long = 900L, val waitFirstMs: Long = 1_500L, val waitSecondMs: Long = 6_000L, val pauseMs: Long = 3_000L)

/**
 * Own speech (the echo canceler of a phone leaves a part of Alphy's voice in the microphone): a stretch that started before the end of
 * Alphy's sound plus [OWN_MARGIN_MS] acts only by the name or a stop word. A later stretch of at least [OWN_MIN_WORDS] words, of which at
 * least [OWN_SHARE] are words of the last reply, is dropped within [OWN_WINDOW_MS] after the end of the sound.
 */
internal const val OWN_MARGIN_MS = 400L
internal const val OWN_SHARE = 0.6
internal const val OWN_MIN_WORDS = 3
internal const val OWN_WINDOW_MS = 3_000L
/** A search that starts while the first wait phrase sounds, or within 1500 ms after it, gets its phrase after it ran this long (Alpha 52, K4). */
internal const val SEARCH_PHRASE_HOLD_MS = 2_000L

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
    override val playbackLevel get() = if (active) live?.playbackLevel ?: 0f else 0f
    override val microphoneActive get() = active && phase != LivePhase.CONNECTING && live?.captureActive == true
    override var status by mutableStateOf(""); private set
    override val settingsRequired = false
    override val stopsByTap get() = active && (sounding || state == TalkState.THINK)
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
    private var live by mutableStateOf<LiveAudio?>(null)
    private var models: PhoneParts? = null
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
    /** A sentence gave no sound (the voice failed on it), so the clock ends a turn that has nothing else to say. */
    @Volatile private var silent = false
    /**
     * The wait phrases (Alpha 51, R4): the first set, the second set, and the phrase of a web search, from the resources; the next phrase of
     * each set; the sound of each phrase by speaker, made ahead on the worker of the voice; the phrase that waits for the worker; and the
     * written frame where the sound of the last phrase ends. The forms of the phrases of this turn stay own words.
     */
    private var waitFirst = emptyList<String>()
    private var waitSecond = emptyList<String>()
    private var waitSearch = ""
    private var firstAt = 0
    private var secondAt = 0
    private var searchSaid = false
    /** The wait phrases of this turn (at most two), the last uptime when a wait phrase sounded, and a turn of a command that gets none. */
    private var waitSaid = 0
    /**
     * The wait phrases of the earlier turns of the same request: a turn that answers a question of Alphy continues its request, and the limit
     * of two phrases is for the whole request (Alpha 52, L2). [asks] marks that the reply of this turn asked back.
     */
    private var waitCarried = 0
    @Volatile private var asks = false
    @Volatile private var waitSoundAt = 0L
    private var noWait = false
    /** The caption of each sentence of the reply: the sentence with the sentences next to it that the voice skips (Alpha 51, F7). */
    private val captions = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val waitSounds = java.util.concurrent.ConcurrentHashMap<Triple<String, SileroSpeaker, String>, ShortArray>()
    private val waitQueue = ConcurrentLinkedDeque<String>()
    @Volatile private var waitEnd = -1L
    private val waitForms = ArrayList<String>()
    private var waitJob: Job? = null
    /** The phrase of a search that started while the first phrase sounded or just after it (Alpha 52, K4). */
    private var searchJob: Job? = null
    /** The note of a reply that the voice cannot say (Alpha 51, R2), until the next turn. */
    override var note by mutableStateOf(""); private set
    /** A sentence sounds now, its text, and the next report starts a reply. */
    private var sounding by mutableStateOf(false)
    /**
     * The word forms of the sentences that sounded in the last reply or sound in this one, in order, so a stop phrase of the reply stays
     * Alphy's own; and the last uptime of Alphy's sound.
     */
    private val ownForms = ArrayList<String>()
    private var soundAt = 0L
    private var replyOpen = false
    /** The sentences of a stopped reply from the start of the cut sentence (E9): «Продолжай» plays them. */
    private val cut = ArrayList<String>()
    /** C2: the sentences of an answer that came after a stop of the thinking: they sound when the listen window ends with no new phrase. */
    private val late = ArrayList<String>()
    /** The reply was stopped before it sounded (a tap while Alphy thinks), so the sentences that come next are a late answer (C2). */
    private var thinkStopped = false
    /** C3: the sentence that the voice makes now and that has no sound yet, so a stop keeps it for the resume. */
    @Volatile private var inMaking: String? = null
    /**
     * The name alone stopped a walk (Alpha 55, R2): the loudspeaker in the microphone can sound as the name. With no phrase before the
     * listen window ends, the reply goes on as after «Продолжай». A stop word or a turn clears it.
     */
    private var namePause = false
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
        pending.clear(); scheduled.clear(); cut.clear(); late.clear(); thinkStopped = false; written.set(0); waitQueue.clear(); waitEnd = -1L; silent = false; sounding = false
        ownForms.clear(); waitForms.clear(); soundAt = 0L; note = ""
        // A phrase with a stop word or the name would stop the reply or start a turn, so such a phrase of a translation is left out.
        fun phrases(id: Int) = context.resources.getStringArray(id).filter { SpokenWords.heard(it, SpokenWords.STOPS + SpokenWords.NAMES) == null }
        waitFirst = phrases(R.array.voice_wait_first); waitSecond = phrases(R.array.voice_wait_second)
        waitSearch = string(R.string.voice_wait_search).takeIf { SpokenWords.heard(it, SpokenWords.STOPS + SpokenWords.NAMES) == null }.orEmpty()
        replyOpen = false; onset = null; stops = 0; clock = null; speech = ""; newest = null; namePause = false
        blocks = Channel(Channel.UNLIMITED)
        active = true; status = ""; phase = LivePhase.CONNECTING
        // A local decision model loads beside the models of the mode and gives no answer until it is ready.
        decisions.open()
        scope.launch {
            try {
                val loaded = withContext(Dispatchers.IO) { parts().also { it.open() } }
                if (token != generation) { withContext(Dispatchers.IO) { loaded.close() }; return@launch }
                models = loaded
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
        val own = if (busy || startedAt < soundAt + OWN_WINDOW_MS) ownForms + waitForms else emptyList()
        val named = SpokenWords.called(text, own)
        val stopWord = SpokenWords.stopped(text, own)
        if (stopWord) namePause = false
        if (busy || startedAt < soundAt + OWN_MARGIN_MS) {
            // Alphy speaks, thinks, or spoke when this speech started: only the name or a stop word acts, and other words are no turn.
            if (!named && !stopWord) return
            val after = SpokenWords.afterName(text).orEmpty().takeIf { named }
            val asks = after != null && !SpokenWords.onlyStopsAndNames(after)
            if (busy) stopReply(if (named) "name" else "word", endedAt, pauses = named && !stopWord && !asks)
            when {
                asks -> turn(checkNotNull(after), endedAt, textAt)
                named && !busy -> listenFor(timing.listenMs)
            }
            return
        }
        if (!named && startedAt < soundAt + OWN_WINDOW_MS && forms.size >= OWN_MIN_WORDS &&
            forms.count { it in ownForms || it in waitForms } >= OWN_SHARE * forms.size) return
        val after = SpokenWords.afterName(text)?.takeIf { named }
        if (state == TalkState.WAIT_NAME && after == null) return
        if (after != null && SpokenWords.words(after).isEmpty()) { listenFor(timing.listenMs); return }
        if (cut.isNotEmpty() && SpokenWords.isContinue(text)) { resume(); return }
        // A stop word or phrase with nothing to stop is no question.
        if (SpokenWords.onlyStopsAndNames(text)) return
        // C4: with a cut reply, a phrase that the decision model hears as continue goes on with it, in any words and language.
        if (cut.isNotEmpty() && classifierOn) {
            val token = generation
            val asked = PhraseQuestions(null, after ?: text, null, emptyList()).only(setOf(LiveProtocol.USER_COMMAND))
            scope.launch {
                val answers = withTimeoutOrNull(timing.decisionWaitMs) {
                    try { decisions.decide(asked) } catch (error: CancellationException) { throw error }
                    catch (error: Exception) { Log.w(VOICE_LOG, "decision error ${error.javaClass.simpleName}"); null }
                }
                if (token != generation) return@launch
                val goesOn = answers.orEmpty().any { it.name == LiveProtocol.USER_COMMAND && it.choice == "continue" && it.confidence >= LiveProtocol.COMMAND_MIN }
                if (goesOn && cut.isNotEmpty()) resume() else turn(after ?: text, endedAt, textAt)
            }
            return
        }
        turn(after ?: text, endedAt, textAt)
    }

    /** A finished phrase is a turn (E4, E5, E10): one hand-off, and one call of the decisions at the same time. */
    private fun turn(words: String, endedAt: Long, textAt: Long) {
        val host = host ?: return
        cut.clear(); namePause = false
        if (late.isNotEmpty()) Log.i(VOICE_LOG, "late answer dropped sentences=${late.size}")
        late.clear(); thinkStopped = false
        note = ""
        captions.clear()
        moveTo(TalkState.THINK)
        startWait(endedAt)
        val turnClock = TurnClock(endedAt, textAt).also { clock = it }
        val piece = LiveProtocol.newId()
        val delegation = LiveProtocol.newId().also { newest = it }
        host.inputStarted()
        host.inputText(words, piece)
        host.turn(UserTurn(words, 0, 0, false))
        countSilence()
        val token = generation
        val asked = PhraseQuestions(scene, words, hint, options)
        // C5: an error of the decision model is no answer, so the turn goes on to the routing step.
        val decided = if (classifierOn) scope.async {
            try { decisions.decide(asked) } catch (error: CancellationException) { throw error }
            catch (error: Exception) { Log.w(VOICE_LOG, "decision error ${error.javaClass.simpleName}"); null }
        } else null
        // A command or an answer to an offer can answer the turn with no routing call, so the hand-off waits a little for them.
        val hold = decided != null && (scene != null || hint != null)
        scope.launch {
            var delivered = false
            fun deliver(answers: List<ClassifierAnswer>?) {
                if (delivered || answers == null || token != generation) return
                delivered = true
                turnClock.decisionAt = SystemClock.uptimeMillis()
                // A command of the shown scene gets its answer from the host or a short routing call, and never a wait phrase (Alpha 51, F5).
                if (asked.scene != null && answers.any { it.name == LiveProtocol.USER_COMMAND && it.choice != "none" &&
                        it.confidence >= LiveProtocol.COMMAND_MIN }) { noWait = true; stopWait() }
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
        val worded = SileroText.sentences(spoken, words = false).filter { SpokenWords.words(it).isNotEmpty() }
        // The Silero voice reads only Russian letters: a sentence with none, such as an English one, is left out (Alpha 51, R2).
        val sentences = worded.filter { SileroText.prepare(SileroText.numbers(it)) != null }
        // The caption keeps each skipped sentence beside the sentence before it, or the first one (Alpha 51, F7).
        if (sentences.size < worded.size) {
            var said: String? = null
            var lead = ""
            for (sentence in worded) when {
                sentence in sentences -> { captions[sentence] = (lead + " " + sentence).trim(); lead = ""; said = sentence }
                said != null -> captions[checkNotNull(said)] = captions.getValue(checkNotNull(said)) + " " + sentence
                else -> lead = (lead + " " + sentence).trim()
            }
        }
        if (sentences.isEmpty()) {
            val idle = pending.isEmpty() && scheduled.isEmpty() && !sounding
            // A text with words and no sentence to say counts as said, so the chat pair and the follow call go on, and a note says why.
            if (worded.isNotEmpty() && idle && state != TalkState.STOPPED) {
                note = string(R.string.live_voice_phone_only_russian)
                speech = spoken.trim()
                host?.outputText(spoken.trim(), 0, 0, true, SystemClock.elapsedRealtimeNanos())
                host?.outputEnded(0)
            }
            // A turn that the bridge answered with no words (a ready view, a command with no sentence) ends its wait here.
            if (idle) { stopWait(); if (state == TalkState.THINK) listenFor(timing.followMs, TalkState.FOLLOW) }
            return
        }
        if (state == TalkState.STOPPED) { if (thinkStopped) late += sentences else cut += sentences; return }
        // A wait phrase that has not started yet stays unsaid after the reply. A phrase that sounds ends first (Alpha 51, R4).
        stopWait()
        pending += sentences
        countSilence()
        refresh()
    }

    /**
     * The worker of the voice: each sentence in order, a wait phrase while no sentence waits, and the sound of each wait phrase ahead while
     * it has nothing else to do (E6, Alpha 51, R4). A wait phrase goes to the speaker whole, so a sentence after it starts at its end.
     */
    private fun play(token: Int, device: LiveAudio, parts: PhoneParts): Job = player.launch {
        while (isActive && token == generation) {
            making = true
            val sentence = pending.pollFirst()
            inMaking = sentence
            if (sentence == null) {
                making = false
                val phrase = waitQueue.pollFirst()
                if (phrase != null) {
                    val stamp = epoch.get()
                    val sound = waitSound(phrase, parts)
                    if (sound.isNotEmpty() && pending.isEmpty() && stamp == epoch.get()) {
                        waitEnd = written.get() + sound.size
                        device.play(sound); written.addAndGet(sound.size.toLong())
                    }
                } else if ((waitFirst + waitSecond + waitSearch).firstOrNull { it.isNotEmpty() && !waitSounds.containsKey(Triple(parts.voiceKey, speaker(), it)) }
                        ?.let { waitSound(it, parts) } == null) delay(10)
                continue
            }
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
            } finally {
                if (item.readyAt == 0L && stamp == epoch.get()) silent = true
                inMaking = null
                making = false
            }
        }
    }

    /** The sound of the wait phrase [phrase] in the voice of now: made once on this worker, or empty when the voice cannot make it. */
    private fun waitSound(phrase: String, parts: PhoneParts): ShortArray = waitSounds.getOrPut(Triple(parts.voiceKey, speaker(), phrase)) {
        val pieces = ArrayList<ShortArray>()
        try { parts.speak(phrase, speaker()) { pieces += it } } catch (error: Exception) {
            Log.w(VOICE_LOG, "wait phrase failed: ${error.javaClass.simpleName}")
        }
        ShortArray(pieces.sumOf { it.size }).also { sound -> var at = 0; for (piece in pieces) { piece.copyInto(sound, at); at += piece.size } }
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
            val caption = captions[item.text] ?: item.text
            speech = if (start) caption else "$speech $caption"
            if (state != TalkState.STOPPED) moveTo(TalkState.SPEAK)
            logTurn(item)
            host?.outputText(item.text, 0, 0, start, nanos)
            onset?.takeIf { it.first <= nanos }?.let { (_, fire) -> onset = null; fire() }
        }
        // A wait phrase is own speech too (Alpha 51, R4).
        if (sounding || played < waitEnd) soundAt = SystemClock.uptimeMillis()
        if (played < waitEnd) waitSoundAt = SystemClock.uptimeMillis()
        while (scheduled.peekFirst()?.let { it.reported && it.endFrame >= 0 && played >= it.endFrame } == true) scheduled.pollFirst()
        if (replyOpen && scheduled.isEmpty() && pending.isEmpty() && !making) endReply()
        // A turn whose sentences gave no sound ends here, so the engine never stays in THINK (Alpha 51, R2).
        else if (silent && !replyOpen && scheduled.isEmpty() && pending.isEmpty() && !making) {
            silent = false
            if (state == TalkState.THINK) { stopWait(); listenFor(timing.followMs, TalkState.FOLLOW) }
        }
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
    private fun stopReply(cause: String?, wordAt: Long, pauses: Boolean = false) {
        epoch.incrementAndGet()
        thinkStopped = state == TalkState.THINK
        // The sentence in synthesis has no sound yet, so it stands between the sounding ones and the waiting ones (C3).
        val making = inMaking?.takeIf { text -> scheduled.none { it.text == text } }
        val rest = scheduled.filter { it.endFrame < 0 || (live?.playedFrames() ?: 0L) < it.endFrame }.map { it.text } + listOfNotNull(making) + pending
        pending.clear(); scheduled.clear(); onset = null
        stopWait()
        val phrase = (live?.playedFrames() ?: 0L) < waitEnd
        live?.flushPlayback()
        waitEnd = -1L
        cut.clear(); cut += rest
        // The host ends a walk here and drops its next sentence from the cut, before the reply end, which is no gap of the walk.
        namePause = host?.replyStopped(cause) == true && pauses
        val wasOpen = replyOpen
        if (sounding || phrase) soundAt = SystemClock.uptimeMillis()
        replyOpen = false; sounding = false
        if (wasOpen) host?.outputEnded(0)
        if (cause != null) {
            stops++
            Log.i(VOICE_LOG, String.format(Locale.ROOT, "stop cause=%s silence_ms=%d stops=%d sentences=%d", cause,
                SystemClock.uptimeMillis() - wordAt, stops, cut.size))
        }
        listenFor(if (namePause) timing.pauseMs else timing.followMs, TalkState.STOPPED)
    }

    /** «Продолжай» (E9): the cut sentence from its start, then the rest. */
    private fun resume() {
        namePause = false
        val resumed = cut.toList()
        pending += cut
        cut.clear()
        moveTo(TalkState.SPEAK)
        // After the move, so a sentence of the host goes to the queue behind the cut ones.
        host?.replyResumed(resumed)
        refresh()
    }

    override fun dropReply() {
        if (!speaksNow) return
        stopReply("drop", SystemClock.uptimeMillis())
        cut.clear(); late.clear(); namePause = false; thinkStopped = false
        rest()
    }

    override fun tapStop() { if (stopsByTap) stopReply("tap", SystemClock.uptimeMillis()) }

    /**
     * Recognition is open for [ms] in [open], then the mode waits for the name again, or listens on in the way «Всегда». After a false stop by
     * the name ([namePause]), the stopped reply goes on instead.
     */
    private fun listenFor(ms: Long, open: TalkState = TalkState.LISTEN) {
        moveTo(open)
        val token = generation
        stateJob = scope.launch {
            delay(ms)
            if (token != generation || state != open) return@launch
            when {
                // A false stop by the name goes on; with an empty cut the host goes on with the walk, so it never ends with no line (C3).
                namePause -> { if (cut.isEmpty()) Log.i(VOICE_LOG, "pause end cut=0"); resume() }
                late.isNotEmpty() -> { Log.i(VOICE_LOG, "late answer spoken sentences=${late.size}"); cut.clear(); cut += late; late.clear(); thinkStopped = false; resume() }
                else -> rest()
            }
        }
    }

    /** The state with nothing to do: wait for the name, or listen to each phrase in the way «Всегда» (E10). */
    private fun rest() = moveTo(if (listenWay() == ListenWay.ALWAYS) TalkState.LISTEN else TalkState.WAIT_NAME)

    private fun moveTo(next: TalkState) {
        stateJob?.cancel(); stateJob = null
        state = next
        refresh()
    }

    /**
     * The wait of a turn whose phrase ended at [endedAt] (Alpha 51, R4): with no sentence of the reply on its way [PhoneTiming.waitFirstMs]
     * after the phrase end, the voice says one phrase of the first set, and [PhoneTiming.waitSecondMs] later one of the second set. While a
     * hand-off searches the web, the phrase names the search, once in a turn. A fast reply gets none.
     */
    private fun startWait(endedAt: Long) {
        stopWait()
        waitCarried = if (asks) waitCarried + waitSaid else 0
        asks = false
        waitForms.clear(); searchSaid = false; waitSaid = 0; noWait = false; waitEndedAt = endedAt
        val token = generation
        waitJob = scope.launch {
            delay(maxOf(0L, endedAt + timing.waitFirstMs - SystemClock.uptimeMillis()))
            // A phrase of the search before this time counts as the first phrase.
            if (!waiting(token) || waitSaid > 0 || waitCarried >= 2) return@launch
            sayWait(1)
            delay(timing.waitSecondMs)
            if (waiting(token) && waitCarried + waitSaid < 2) sayWait(2)
        }
    }

    override fun replyAsks() { asks = true }

    override fun sayable(text: String) = SileroText.sentences(text, words = false)
        .any { SpokenWords.words(it).isNotEmpty() && SileroText.prepare(SileroText.numbers(it)) != null }

    /** The end of the phrase of the person in this turn, for the log of each wait phrase. */
    private var waitEndedAt = 0L

    /** The turn still waits for its reply: no sentence is on its way, and no command answered it (Alpha 51, F5). */
    private fun waiting(token: Int = generation) = token == generation && state == TalkState.THINK && !noWait && !replyOpen &&
        pending.isEmpty() && scheduled.isEmpty() && !making

    private fun sayWait(number: Int) {
        val search = !searchSaid && waitSearch.isNotEmpty() && host?.searching() == true
        val phrase = when {
            search -> waitSearch.also { searchSaid = true }
            number == 1 -> waitFirst.getOrNull(firstAt++ % maxOf(1, waitFirst.size))
            else -> waitSecond.getOrNull(secondAt++ % maxOf(1, waitSecond.size))
        } ?: return
        waitSaid++
        waitForms += SpokenWords.forms(phrase)
        waitQueue += phrase
        Log.i(VOICE_LOG, "wait phrase=$number ms=${SystemClock.uptimeMillis() - waitEndedAt}")
    }

    /**
     * A hand-off started its web search (Alpha 51, F4, and Alpha 52, K4). Before the first check time, the first phrase is the phrase of the
     * search (startWait). After the first phrase, the phrase of the search is phrase 2: now when the first phrase ended at least
     * [PhoneTiming.waitFirstMs] ago, else when the search ran [SEARCH_PHRASE_HOLD_MS] more and the turn still waits, so a short search gets no
     * second phrase. The limit of two phrases stays.
     */
    override fun searchStarted() {
        if (!active || searchSaid || waitSearch.isEmpty() || waitSaid != 1 || waitCarried > 0 || !waiting()) return
        val sounds = waitQueue.isNotEmpty() || (live?.playedFrames() ?: 0L) < waitEnd
        if (!sounds && SystemClock.uptimeMillis() - waitSoundAt >= timing.waitFirstMs) { sayWait(2); return }
        val token = generation
        searchJob?.cancel()
        searchJob = scope.launch {
            delay(SEARCH_PHRASE_HOLD_MS)
            if (waiting(token) && waitCarried + waitSaid < 2 && !searchSaid && host?.searching() == true) sayWait(2)
        }
    }

    /** No more wait phrase in this turn. A phrase that sounds ends by itself, and only a stop cuts it, with the flush of the reply. */
    private fun stopWait() {
        waitJob?.cancel(); waitJob = null
        searchJob?.cancel(); searchJob = null
        waitQueue.clear()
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
        pending.clear(); scheduled.clear(); cut.clear(); late.clear(); thinkStopped = false; onset = null; waitQueue.clear(); sounding = false; replyOpen = false; namePause = false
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
