package com.alpha.assistant.ui

import android.view.View
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveTiming
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import com.alpha.assistant.voice.pcmBlock
import com.alpha.assistant.voice.silentAudio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Plan D, Da3: the strip shows the words that the voice speaks now under the status row. */
class DialogueStripSpeechTest {
    private val stage = StageShell("dialogue-strip-speech")
    private val robot get() = stage.robot
    private val socket get() = stage.socket
    @After fun remove() = stage.remove()

    @Test fun stripShowsTheCurrentLine() = live { scenario, _ ->
        socket.emit(outputDelta("Сердце — ", 0, 300))
        socket.emit(outputDelta("это насос.", 300, 900))
        robot.waitUntil { inStrip(scenario, "Сердце — это насос.") }
        endReply()
        socket.emit(outputDelta("Дальше.", 0, 300))
        robot.waitUntil { inStrip(scenario, "Дальше.") }
    }

    /**
     * Alpha 54, S5: the two lines show the newest words and start at the start of a sentence. A sentence longer than the two lines starts at a
     * word with «…». The node keeps the whole reply as its text («хвостом. Посмотри, как…» showed the middle of a sentence before).
     */
    @Test fun theCaptionStartsAtASentenceOrAMarkedWord() = live { scenario, _ ->
        var said = ""
        val starts = HashSet<String>()
        REPLY.split(" ").forEachIndexed { index, word ->
            val delta = if (index == 0) word else " $word"
            socket.emit(outputDelta(delta, index * 300L, index * 300L + 300))
            said += delta
            robot.waitUntil { inStrip(scenario, said) }
            robot.awaitFrames(2)
            val (shown, lines, over) = robot.composedTextFit(scenario, SPEECH).single()
            val body = shown.removePrefix("…")
            val before = said.dropLast(body.length)
            assertTrue("«$shown» is the end of «$said»", said.endsWith(body))
            assertTrue("«$shown» fits: $lines lines, overflow $over", lines <= LINES && !over)
            if (shown.startsWith("…")) {
                assertTrue("«$shown» starts at a word", before.isNotEmpty() && before.last().isWhitespace())
                starts += "word"
            } else {
                assertTrue("«$shown» starts at a sentence of «$said»", before.isEmpty() || Regex("""[.!?…]\s+$""").containsMatchIn(before))
                starts += if (before.isEmpty()) "whole" else "sentence"
            }
        }
        assertEquals(setOf("whole", "sentence", "word"), starts)
        robot.awaitFrames(10)
        robot.saveScreen(java.io.File(stage.fixture.context.getExternalFilesDir(null), "alpha-54").apply { mkdirs() }.resolve("caption.png"))
    }

    @Test fun theStripKeepsItsPlace() = live { scenario, _ ->
        val base = stripTop(scenario)
        socket.emit(outputDelta("Сердце — насос.", 0, 900))
        robot.waitUntil { inStrip(scenario, "Сердце — насос.") }
        val placed = stripTop(scenario)
        assertTrue("the line takes its place once: $placed under $base", placed < base)
        socket.emit(outputDelta(" $LONG", 900, 20_000))
        robot.waitUntil { inStrip(scenario, "Сердце — насос. $LONG") }
        assertEquals("during a long reply", placed, stripTop(scenario))
        endReply()
        assertEquals("after the reply", placed, stripTop(scenario))
        socket.emit(outputDelta("Дальше.", 0, 300))
        robot.waitUntil { inStrip(scenario, "Дальше.") }
        assertEquals("at the next reply", placed, stripTop(scenario))
    }

    /** The voice speaks the same words, so a screen reader does not hear the line a second time. */
    @Test fun theLineIsHiddenFromAScreenReader() = live { scenario, _ ->
        socket.emit(outputDelta("Сердце — насос.", 0, 900))
        robot.waitUntil { inStrip(scenario, "Сердце — насос.") }
        assertTrue(robot.composedIn(scenario, SPEECH) { SemanticsProperties.HideFromAccessibility in it })
        assertFalse(robot.composedIn(scenario, SPEECH) { SemanticsProperties.LiveRegion in it })
        robot.awaitFrames(10)
        val status = robot.find(robot.text(R.string.live_voice_listening))
        assertTrue("the strip status is visible to a screen reader", status?.isVisibleToUser == true)
        // A screen reader reads only a node that is visible to the user.
        robot.find("Сердце — насос.")?.let { node ->
            assertFalse("the line is visible to a screen reader", node.isVisibleToUser)
            assertFalse("the line is important for accessibility", node.isImportantForAccessibility)
            assertEquals("the line is a live region", View.ACCESSIBILITY_LIVE_REGION_NONE, node.liveRegion)
        }
    }

    @Test fun theEndOfTheModeClearsTheLine() = live { scenario, model ->
        val base = stripTop(scenario)
        socket.emit(outputDelta("Сердце — насос.", 0, 900))
        robot.waitUntil { inStrip(scenario, "Сердце — насос.") }
        scenario.onActivity { model.endLiveVoice() }
        robot.waitUntil { !model.liveVoice.active }
        scenario.onActivity { model.startLiveVoice() }
        robot.waitUntil { socket.types().count { it == "session.start" } == 2 }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING && robot.composedBoundsOrNull(scenario, STRIP) != null }
        assertFalse(robot.composedIn(scenario, SPEECH) { true })
        assertEquals(base, stripTop(scenario))
    }

    /**
     * A barge-in stops the voice (spec 5.4.5), and the reply ends at its silent count. The line keeps the text of the interrupted reply, also
     * the deltas after the barge-in, until the first delta of the next reply.
     */
    @Test fun anInterruptionKeepsTheLineUntilTheNextReply() = live(LiveTiming(replyGapMs = LONG_GAP_MS)) { scenario, model ->
        val audio = stage.audio
        val voice = Random(11)
        audio.playbackActive = true
        socket.emit(outputDelta("Сердце — насос, ", 0, 600))
        socket.emit(outputAudio(1))
        robot.waitUntil { model.liveVoice.phase == LivePhase.SPEAKING }
        // The detector learns the echo level in its 240 ms grace, then 200 ms of loud blocks are the person.
        repeat(15) { audio.capture(voice.pcmBlock(0.002)) }
        repeat(10) { audio.capture(voice.pcmBlock(0.15)) }
        robot.waitUntil { audio.pauses.get() == 1 }
        audio.playbackActive = false
        audio.capture(voice.pcmBlock(0.002))
        robot.waitUntil { !model.liveVoice.userSpeaking }
        socket.emit(outputDelta("которое не устаёт.", 600, 1_200))
        robot.waitUntil { inStrip(scenario, "Сердце — насос, которое не устаёт.") }
        endReply(LONG_GAP_MS)
        socket.emit(outputDelta("Слушаю.", 1_300, 1_600))
        robot.waitUntil { inStrip(scenario, "Слушаю.") }
    }

    /** A voiced chunk, then [gapMs] of silent stream audio: the session ends the reply by the sample count (ruling R27). */
    private fun endReply(gapMs: Long = LiveTiming().replyGapMs) {
        socket.emit(outputAudio(1))
        repeat((gapMs / 100).toInt()) { socket.emit(silentAudio()) }
        robot.instrumentation.runOnMainSync { }
    }

    /** The voice mode on an empty stage, with no app request. */
    private fun live(timing: LiveTiming = LiveTiming(), test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) {
        stage.fixture.install(liveVoice = stage.fixture.liveVoice(socket, stage.audio, timing))
        stage.live(test)
    }


    private fun stripTop(scenario: ActivityScenario<CloudTestActivity>): Int {
        robot.awaitFrames(3)
        return robot.composedBounds(scenario, STRIP).first.top
    }

    private fun inStrip(scenario: ActivityScenario<CloudTestActivity>, text: String) = robot.composedTextIn(scenario, STRIP, text)

    private companion object {
        const val STRIP = "dialogue_strip"
        const val SPEECH = "live_voice_speech"
        /** The place of the line at each size. */
        const val LINES = 2
        /** A reply gap that the steps of a barge-in cannot reach, so only the silent audio of the test ends the reply. */
        const val LONG_GAP_MS = 5_000L
        /** Three sentences: two short ones, then one longer than two lines at the phone size. */
        val REPLY = "Морской конёк плавает стоя и держится хвостом за водоросли. Посмотри, как морской конёк похож головой на маленькую лошадку. " +
            "А ещё у морских коньков малышей вынашивает папа в особой сумке на животе, и потом из неё выплывают сотни крошечных коньков сразу."
        /** A reply of about 600 characters: more than two lines at the tablet size. Its first and last words differ from the rest. */
        val LONG = "Начало ответа. " + "Кровь идёт по кругу: сердце толкает её в лёгкие, а потом по всему телу. ".repeat(7) + "Конец ответа."
    }
}
