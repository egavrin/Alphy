package com.alpha.assistant.ui

import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.voice.ClassifierAnswer
import com.alpha.assistant.voice.DecisionSource
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.LIVE_BLOCK
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.PhoneParts
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.PhoneVoiceEngine
import com.alpha.assistant.voice.PhraseEnd
import com.alpha.assistant.voice.PhraseQuestions
import com.alpha.assistant.voice.VoiceEngineKind
import kotlinx.coroutines.awaitCancellation
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/** A scripted phrase end: a block with a sample above [LOUD] is speech, and [QUIET_BLOCKS] blocks with no such sample end the phrase. */
internal class ScriptedPhraseEnd : PhraseEnd {
    private companion object {
        const val LOUD = 3_000
        const val QUIET_BLOCKS = 10
    }
    private var at = 0L
    private var quiet = 0
    override var speechStart = -1L; private set
    override var speechEnd = -1L; private set
    override var ended = false; private set
    override fun accept(block: ShortArray, count: Int) {
        val loud = (0 until count).any { abs(block[it].toInt()) > LOUD }
        if (loud) { if (speechStart < 0) speechStart = at; speechEnd = at + count; quiet = 0 }
        else if (speechStart >= 0 && ++quiet >= QUIET_BLOCKS) ended = true
        at += count
    }
    override fun reset() { at = 0; quiet = 0; speechStart = -1; speechEnd = -1; ended = false }
    override fun close() {}
}

/**
 * Scripted parts of the engine on the phone: the recognizer gives the next text of [heard] for each stretch, and the voice makes
 * [sentenceMs] of 24 kHz sound for each sentence, or [charMs] for each character when that is longer, in 100 ms pieces, one piece each
 * [pieceMs]. [spoken] keeps each sentence that the voice started, in order, and [speakers] the Silero speaker of each.
 */
internal class ScriptedParts(private val sentenceMs: Int = 600, private val pieceMs: Long = 10, private val charMs: Int = 0) : PhoneParts {
    val heard = LinkedBlockingQueue<String>()
    val spoken = CopyOnWriteArrayList<String>()
    /** Each wait phrase of [WAIT_PHRASES] that the voice made, in order. Its sound is [WAIT_PHRASE_MS] of [waitMark] samples. */
    val made = CopyOnWriteArrayList<String>()
    /** With [modelText], a sentence that the Silero model cannot read ([SileroText.prepare]) gives no sound, as [ModelParts] does. */
    @Volatile var modelText = false
    val speakers = CopyOnWriteArrayList<com.alpha.assistant.voice.SileroSpeaker>()
    val opens = AtomicInteger()
    val closes = AtomicInteger()
    override val voiceRate = 24_000
    override fun open() { opens.incrementAndGet() }
    override fun phraseEnd(): PhraseEnd = ScriptedPhraseEnd()
    override fun recognize(samples: ShortArray): String = heard.poll(5, TimeUnit.SECONDS) ?: ""
    override fun speak(sentence: String, speaker: com.alpha.assistant.voice.SileroSpeaker, chunk: (ShortArray) -> Unit) {
        if (sentence in WAIT_PHRASES) {
            made += sentence
            repeat(WAIT_PHRASE_MS / 100) { chunk(ShortArray(voiceRate / 10) { waitMark(sentence) }) }
            return
        }
        if (modelText && com.alpha.assistant.voice.SileroText.prepare(com.alpha.assistant.voice.SileroText.numbers(sentence)) == null) return
        spoken += sentence
        speakers += speaker
        repeat(maxOf(sentenceMs, charMs * sentence.length) / 100) { Thread.sleep(pieceMs); chunk(ShortArray(voiceRate / 10) { 1_000 }) }
    }
    override fun close() { closes.incrementAndGet() }
}

/** The wait phrases of the engine on the phone (Alpha 51, R4): the first set, the second set, and the phrase of a web search. */
internal val WAIT_FIRST = listOf("Секунду.", "Сейчас посмотрю.", "Дай подумать.")
internal val WAIT_SECOND = listOf("Запрос ещё выполняется.", "Пока жду ответ.")
internal const val WAIT_SEARCH = "Ищу в интернете."
internal val WAIT_PHRASES = WAIT_FIRST + WAIT_SECOND + WAIT_SEARCH
/** The scripted sound of a wait phrase is long, so a stop and an echo can come while it sounds. */
internal const val WAIT_PHRASE_MS = 2_000
/** The sample value of the scripted sound of [phrase]: each wait phrase has its own, and a sentence of a reply has 1000. */
internal fun waitMark(phrase: String): Short = (2_000 + WAIT_PHRASES.indexOf(phrase)).toShort()
/** The wait phrases that the speaker got, in order: the engine writes each one whole. */
internal fun FakeLiveAudio.waitPhrases(): List<String> =
    played.mapNotNull { pcm -> pcm.firstOrNull()?.let { first -> WAIT_PHRASES.firstOrNull { waitMark(it) == first } } }

/** Scripted decisions: each call goes to [asked], and the answer is [answers] of the questions, after [delayMs]. */
internal class ScriptedDecisions(@Volatile var delayMs: Long = 0,
    @Volatile var answers: (PhraseQuestions) -> List<ClassifierAnswer>? = { emptyList() }) : DecisionSource {
    val asked = CopyOnWriteArrayList<PhraseQuestions>()
    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
        asked += questions
        kotlinx.coroutines.delay(delayMs)
        return answers(questions)
    }
}

/** The decisions of a phone test in which no phrase is a command, so each turn goes to the routing call. */
internal fun noCommand() = ScriptedDecisions(answers = { listOf(com.alpha.assistant.voice.answer(com.alpha.assistant.voice.LiveProtocol.USER_COMMAND, "none", 0.9),
    com.alpha.assistant.voice.answer(com.alpha.assistant.voice.LiveProtocol.USER_STEP, "none", 0.9),
    com.alpha.assistant.voice.answer(com.alpha.assistant.voice.LiveProtocol.USER_VIEW, "none", 0.9)) })

/**
 * The chat provider of the voice tests on the phone: each routing call answers [reply] of the user text, and [asked] keeps the user text.
 * The early plan call of a turn with no screen waits for its cancel, as in the GPT-Live tests.
 */
internal class ReplyProvider(@Volatile var reply: (String) -> String = { "Fixture response" }) : ChatProvider {
    /** The routing call of a user text waits for its gate here, when one is set. */
    @Volatile var hold: (String) -> kotlinx.coroutines.CompletableDeferred<Unit>? = { null }
    /** A user text for which this is true searches the web while it waits for its gate: the chat shows the search as running. */
    @Volatile var searching: (String) -> Boolean = { false }
    /** The search of [searching] starts this long after the routing call starts (Alpha 51, F4). */
    @Volatile var searchAfterMs = 0L
    /** The kind of the routing decision of a user text: answer, or clarify for a question back to the person (Alpha 52, L2). */
    @Volatile var kind: (String) -> String = { "answer" }
    val asked = CopyOnWriteArrayList<String>()
    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        if (answerNoTemplate(request, emit)) return
        if (request.generationStage != null && "\nWidget brief: \n" in request.turns.last().text) awaitCancellation()
        val text = request.decisionContext?.originalUserTurn?.text ?: request.turns.last().text
        if (request.chatDecision) asked += text
        if (request.chatDecision && searching(text)) { kotlinx.coroutines.delay(searchAfterMs); emit(CloudEvent.Search("searching")) }
        hold(text)?.await()
        emit(CloudEvent.RoundComplete(chatDecision(kind(text), reply(text)), false))
    }
}

/** The audio of the phone tests: 24 kHz playback in real time, so the sentences of the voice take their time. */
internal fun phoneAudio() = FakeLiveAudio(realTime = true, rate = 24_000)

/**
 * The person says [text]: the recognizer gets the text, and the capture gets [speechMs] of speech and then 280 ms of silence, one 20 ms
 * block each 20 ms, as a microphone gives them, so the engine sees when the speech started.
 */
internal fun FakeLiveAudio.say(parts: ScriptedParts, text: String, speechMs: Int = 200) {
    parts.heard += text
    repeat(speechMs / 20) { capture(ShortArray(LIVE_BLOCK) { if (it % 2 == 0) 8_000 else -8_000 }); SystemClock.sleep(20) }
    repeat(14) { capture(ShortArray(LIVE_BLOCK)); SystemClock.sleep(20) }
}

/**
 * Real ears for the echo tests: the Silero VAD phrase end and GigaAM of [ModelParts], with the scripted voice of [voice]. While [fixed] is
 * set, each stretch reads as that text. [recognized] keeps each text in order.
 */
internal class EarsParts(context: android.content.Context, val voice: ScriptedParts) : PhoneParts by voice {
    private val real = com.alpha.assistant.voice.ModelParts(context, false)
    @Volatile var fixed: String? = null
    val recognized = CopyOnWriteArrayList<String>()
    override fun open() { real.open(); voice.open() }
    override fun phraseEnd(): PhraseEnd = real.phraseEnd()
    override fun recognize(samples: ShortArray): String = (fixed ?: real.recognize(samples)).also { recognized += it }
    override fun close() { real.close(); voice.close() }
}

/** The engine of the voice mode of [model] as the engine on the phone. */
internal val ShellViewModel.phone: PhoneVoiceEngine get() = liveVoice as PhoneVoiceEngine

/** Chooses the engine on the phone and starts the voice mode, then waits until it listens or waits for the name. */
internal fun ShellRobot.startPhone(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel, audio: FakeLiveAudio) {
    waitUntil { !model.loading }
    scenario.onActivity { model.chooseVoiceEngine(VoiceEngineKind.PHONE); model.startLiveVoice(voiceApproval = false) }
    waitUntil { audio.opened && model.liveVoice.phase != LivePhase.CONNECTING }
}

/** A tap on the status line of the strip, as the person taps it to stop a reply (E8). */
internal fun ShellRobot.tapStatus(scenario: ActivityScenario<CloudTestActivity>) {
    var done = false
    // No wait for an idle main thread: the animation of the thinking strip can keep it busy for minutes.
    androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
        val activity = androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry.getInstance()
            .getActivitiesInStage(androidx.test.runner.lifecycle.Stage.RESUMED).filterIsInstance<CloudTestActivity>().firstOrNull() ?: return@runOnMainSync
        val node = nodes(activity).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == "dialogue_strip_status" }
        done = node?.config?.getOrNull(SemanticsActions.OnClick)?.action?.invoke() == true
    }
    check(done) { "The status line has no tap action" }
}

/** The record of one run of a phone voice test, in the files of the app: the run script pulls it to evidence/split-voice/engine. */
internal fun phoneRecord(name: String, lines: List<String>) {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val folder = File(context.getExternalFilesDir(null), "split-voice-engine").apply { mkdirs() }
    File(folder, "$name.txt").writeText((listOf("Test: $name", "Uptime: ${SystemClock.uptimeMillis()}") + lines).joinToString("\n", postfix = "\n"))
}

/**
 * The setup of the engine on the phone with [parts], [decisions] for «На телефоне», and [timing] for each start. [endpoints] is the host of
 * the Jev and OpenAI decision calls: a test that chooses them passes its loopback server.
 */
internal fun phoneSetup(audio: FakeLiveAudio, parts: ScriptedParts, decisions: DecisionSource = ScriptedDecisions(),
    timing: PhoneTiming = PhoneTiming(followMs = 2_000, listenMs = 2_000), endpoints: com.alpha.assistant.cloud.Endpoints =
        com.alpha.assistant.cloud.Endpoints.PRODUCTION) =
    PhoneVoiceSetup({ audio }, { parts }, decisions, timing, endpoints)

/** Each of [known] at its first sound, until the thread is interrupted: the speech of the engine grows by each sentence that starts. */
internal fun soundedOf(model: ShellViewModel, sounded: MutableList<String>, known: List<String>) {
    var last = ""
    try {
        while (true) {
            val speech = model.phone.speech
            if (speech != last) {
                val added = if (last.isNotEmpty() && speech.startsWith(last)) speech.removePrefix(last) else speech
                sounded += known.filter { it in added }.sortedBy { added.indexOf(it) }
                last = speech
            }
            Thread.sleep(20)
        }
    } catch (_: InterruptedException) {}
}
