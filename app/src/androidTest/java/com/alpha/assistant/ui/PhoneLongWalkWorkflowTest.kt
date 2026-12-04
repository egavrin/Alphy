package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_TEXT
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.localRecord
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The longer telling of 2026-12-04 on the engine on the phone: a small child hears 4 short sentences in each step of a walk. The shell, the
 * kit, the bridge, the stage, and the engine are real; the audio, the recognizer, the voice, the chat, and the decisions are scripted. The
 * sounded sentences come from the speech of the engine, which grows at the first sound of each sentence. No test reaches a paid service.
 */
class PhoneLongWalkWorkflowTest {
    private val fixture = ShellFixture("phone-long-walk")
    private val robot = ShellRobot("phone-long-walk")
    private val audio = phoneAudio()
    private val log = ArrayList<String>()
    private val talk = StreamTalk(listOf(Streamed(halves(LONG_STEPPED) + halves(LONG_LINES.joinToString("\n")), gapMs = 30)))

    @Before fun clean() { LiveVoiceBridge.classifierOffForApp = false }
    @After fun remove() { fixture.remove() }

    /** T1, T5: the walk reaches its last step, each sentence sounds once, and the caption of each step is its first sentence only. */
    @Test fun aLongWalkSaysEachSentenceOnceAndShowsItsFirstSentence() = walk("whole") { _, sounded, step ->
        STEPS.forEachIndexed { index, name ->
            robot.waitUntil(30_000) { step() == name }
            robot.waitUntil(5_000) { stageHasText(robot, LINES[index][0]) }
            val texts = stageTexts(robot)
            log += "step $name: caption «${LINES[index][0]}», other sentences on the stage ${texts.count { text -> LINES[index].drop(1).any { it in text } }}"
            assertTrue(texts.toString(), texts.none { text -> LINES[index].drop(1).any { it in text } })
        }
        robot.waitUntil(30_000) { sounded.size == WHOLE.size }
        log += "sounded ${sounded.size} sentences"
        assertEquals(WHOLE, sounded.toList())
    }

    /** T7, T8: the name alone in sentence 2 of step 2 pauses the walk, which goes on after the short pause from the cut sentence. */
    @Test fun theNameAloneInAStepResumesAfterTheShortPauseFromTheCutSentence() = walk("name-step") { model, sounded, step ->
        val cut = LINES[1][1]
        stopIn(sounded, cut, "Альфа.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        val stopAt = SystemClock.uptimeMillis()
        robot.waitUntil(FOLLOW_MS) { sounded.size > WHOLE.indexOf(cut) + 1 }
        val pause = SystemClock.uptimeMillis() - stopAt
        log += "name: STOPPED at «$cut», resumed after $pause ms (follow window $FOLLOW_MS ms)"
        assertTrue("resumed after $pause ms", pause in 2_500L until 5_000L)
        walkedToEnd(model, sounded, step)
        log += "sounded $sounded"
        assertEquals(withCutAgain(cut), sounded.toList())
    }

    /** T7: a stop word in sentence 3 of step 3 ends the walk, and «Продолжай» goes on from the cut sentence, each other sentence once. */
    @Test fun aStopWordInAStepAndContinueGoOnFromTheCutSentence() = walk("stop-word") { model, sounded, step ->
        val cut = LINES[2][2]
        stopIn(sounded, cut, "Тихо.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, CONTINUE_REQUEST)
        walkedToEnd(model, sounded, step)
        log += "stop word at «$cut», «$CONTINUE_REQUEST»: sounded $sounded"
        assertEquals(withCutAgain(cut), sounded.toList())
    }

    /** The name alone in the last step: the walk has no step left, and the rest of its last line goes on after the short pause. */
    @Test fun theNameAloneInTheLastStepResumesTheLine() = walk("name-last") { model, sounded, step ->
        val cut = LINES[3][1]
        stopIn(sounded, cut, "Альфа.")
        robot.waitUntil { model.phone.state == TalkState.STOPPED }
        walkedToEnd(model, sounded, step)
        log += "name in the last step at «$cut»: sounded $sounded"
        assertEquals(withCutAgain(cut), sounded.toList())
    }

    private val parts = ScriptedParts(sentenceMs = 1_200, pieceMs = 100)

    /** The person says [words] 0.3 s into the sound of [sentence]. */
    private fun stopIn(sounded: List<String>, sentence: String, words: String) {
        robot.waitUntil(60_000) { sentence in sounded }
        SystemClock.sleep(300)
        audio.say(parts, words)
    }

    /** [WHOLE] with [cut] again after its first sound: the cut sentence starts again from its start (E9), and each other sentence sounds once. */
    private fun withCutAgain(cut: String) = WHOLE.toMutableList().apply { add(indexOf(cut) + 1, cut) }

    private fun walkedToEnd(model: ShellViewModel, sounded: List<String>, step: () -> String?) =
        robot.waitUntil(60_000) { sounded.lastOrNull() == LINES.last().last() && step() == STEPS.last() && !model.liveWalking && model.phone.state != TalkState.SPEAK }

    /** The spoken screen request of a small child, then [act] with the sentences that sounded so far and the shown step. */
    private fun walk(name: String, act: (ShellViewModel, List<String>, () -> String?) -> Unit) {
        VoiceSettings(fixture.context, fixture.voiceStore).listener = Listener.CHILD_4_6
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        val sounded = CopyOnWriteArrayList<String>()
        try {
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, noCommand(), PhoneTiming(followMs = FOLLOW_MS, listenMs = 2_000)))
                fixture.launch().use { scenario ->
                    val model = checkNotNull(fixture.model)
                    robot.startPhone(scenario, model, audio)
                    val listen = Thread { soundedOf(model, sounded) }.apply { isDaemon = true; start() }
                    audio.say(parts, "Алфи.")
                    robot.waitUntil { model.phone.state == TalkState.LISTEN }
                    audio.say(parts, SCREEN_REQUEST)
                    val scene = shell.shown(model)
                    try { act(model, sounded) { shipSubject(shell.stored(model, scene.id)) } } finally { listen.interrupt() }
                    scenario.onActivity { model.endLiveVoice() }
                }
            }
        } finally { localRecord("long-walk-$name", log) }
    }

    /** Each sentence at its first sound: the speech of the engine starts anew with a reply and grows by each sentence that starts. */
    private fun soundedOf(model: ShellViewModel, sounded: MutableList<String>) {
        var last = ""
        try {
            while (true) {
                val speech = model.phone.speech
                if (speech != last) {
                    val added = if (last.isNotEmpty() && speech.startsWith(last)) speech.removePrefix(last) else speech
                    sounded += KNOWN.filter { it in added }.sortedBy { added.indexOf(it) }
                    last = speech
                }
                Thread.sleep(20)
            }
        } catch (_: InterruptedException) {}
    }

    private companion object {
        /** The follow window of the owner's decision of 2026-12-03: a resume after the name alone comes before it ends. */
        const val FOLLOW_MS = 8_000L
        const val AFTER_REPLY_MS = 600L
        val STEPS = listOf("Корабль", NAIL, "Лодка", "Плот")
        /** The 4 short sentences of each step, as a small child hears them, with one question and the key thought again at the end. */
        val LINES = listOf(
            listOf("Корабль сделан из железа, но внутри он пустой.", "В нём много места для воздуха.", "Воздух намного легче воды.", "Поэтому корабль лёгкий для своего размера."),
            listOf("$NAIL тоже из железа, но он сплошной.", "Внутри у него нет места для воздуха.", "Почему же вода не держит его?", "Он маленький, но тяжёлый для своего размера."),
            listOf("Лодка похожа на корабль, она тоже полая.", "Её борта не пускают воду внутрь.", "Вода снизу давит на дно лодки.", "Это давление держит лодку на воде."),
            listOf("Плот сделан из брёвен, а дерево легче воды.", "Каждое бревно плавает само.", "Вместе брёвна держат ещё больше груза.", "Так и корабль держится на воде: воздух намного легче воды."))
        val KNOWN = listOf(SCREEN_TEXT) + LINES.flatten()
        /** The opener, then each sentence of each step once. */
        val WHOLE = KNOWN
        val LONG_STEPPED: String get() = STEPPED.lines().joinToString("\n") {
            if (it.startsWith("control = ")) "control = steps(\"Предмет\", [${STEPS.joinToString(", ") { step -> "\"$step\"" }}], \"Корабль\")" else it
        }
        val LONG_LINES: List<String> get() = LINES.mapIndexed { index, line -> "say${index + 1} = \"${line.joinToString(" ")}\"" }
    }
}
