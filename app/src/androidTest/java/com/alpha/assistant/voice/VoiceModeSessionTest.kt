package com.alpha.assistant.voice

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.providerFailure
import com.alpha.assistant.cloud.text
import com.alpha.assistant.data.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.random.Random

/** The live voice session of spec 5.3.2, 5.4.5, 5.4.6, 5.8 and 5.8.1, with a scripted socket and scripted audio. */
class VoiceModeSessionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val random = Random(7)

    @After fun cancel() = scope.cancel()

    /** Records each host call as one line, in order. */
    private class Host(private val messages: List<Message>) : LiveVoiceHost {
        val calls = CopyOnWriteArrayList<String>()
        @Volatile var running = false
        /** True makes the history read throw, as a chat that cannot be read does. */
        @Volatile var historyFails = false
        override fun history() = messages.also { check(!historyFails) { "The history read failed." } }
        override fun delegation(id: String, request: String) { calls += "delegation:$id:$request" }
        override fun turn(turn: UserTurn) { calls += "turn:${turn.text}:${turn.startMs}:${turn.endMs}:${turn.overlappedPlayback}" }
        override fun handOffRunning() = running
        override fun appended(eventId: String) { calls += "appended:$eventId" }
        override fun outputEnded(endMs: Long) { calls += "outputEnded:$endMs" }
        override fun ended(status: String, settingsRequired: Boolean) { calls += "ended:$status:$settingsRequired" }
        /** Each output transcript piece as text:startMs:endMs:replyStart, and the count of input starts (plan "one scene", Task 30). */
        val pieces = CopyOnWriteArrayList<String>()
        val inputStarts = AtomicInteger()
        override fun outputText(text: String, startMs: Long, endMs: Long, replyStart: Boolean, arrivedNanos: Long) { pieces += "$text:$startMs:$endMs:$replyStart" }
        override fun inputStarted() { inputStarts.incrementAndGet() }
        /** Each classifier answer and each classifier off, with its app-run flag (plan "one scene", K1 and K8). */
        val decisions = CopyOnWriteArrayList<LiveEvent.Decision>()
        val offs = CopyOnWriteArrayList<Boolean>()
        override fun decision(decision: LiveEvent.Decision) { decisions += decision }
        override fun classifierOff(appRun: Boolean) { offs += appRun }
        /** The turns that nothing answered (voice fix 3 of the next-step job). */
        val unanswered = AtomicInteger()
        override fun unanswered() { unanswered.incrementAndGet() }
    }

    private inner class Rig(timing: LiveTiming = TIMING, account: suspend () -> AiAccount? = { OPENAI }, transport: LiveTransport? = null,
        endpoints: Endpoints = LOOPBACK, history: List<Message> = emptyList(), realTime: Boolean = false, lagMs: Long = 0) {
        val socket = FakeLiveTransport()
        val audio = FakeLiveAudio(realTime, lagMs)
        val host = Host(history)
        val session = LiveVoiceSession(context, scope, transport ?: socket, { audio }, account, endpoints, timing)

        fun start(firstSpeech: Boolean = false) = main { session.start(host, firstSpeech) }
        /** Starts the session and answers `session.started`. */
        fun started(firstSpeech: Boolean = false): Rig {
            start(firstSpeech)
            waitUntil("connect") { socket.connected }
            socket.emit(LIVE_STARTED)
            waitUntil("session.started") { session.phase == LivePhase.LISTENING }
            return this
        }
        fun appends() = socket.types().count { it == "session.input_audio.append" }
        fun ends() = host.calls.filter { it.startsWith("ended:") }
        fun turns() = host.calls.filter { it.startsWith("turn:") }
        fun outputEnds() = host.calls.count { it.startsWith("outputEnded:") }
        /** The first sample of each written chunk: the marker × 1,000 of a voiced chunk, or [SILENT_SAMPLE]. */
        fun markers() = audio.played.map { it[0].toInt() }
    }

    /**
     * GPT-Live's output stream (ruling R24): one chunk every 100 ms from `session.started`, silent unless the test has queued chunks.
     * It also delivers a capture block every 20 ms, as the microphone does: quiet, [echo] while the device plays, or the user's voice
     * while [loud].
     */
    private inner class Stream(private val rig: Rig) : AutoCloseable {
        private val queue = LinkedBlockingQueue<String>()
        private val queued = AtomicInteger()
        private val sent = AtomicInteger()
        private val voice = Random(11)
        @Volatile var loud = false
        /** The level of Alphy's voice in the microphone while the device plays. */
        @Volatile var echo = 0.002
        @Volatile private var running = true
        private val worker = thread(name = "live-output-stream") {
            val start = SystemClock.uptimeMillis()
            var tick = 0L
            while (running) {
                if (tick % 5 == 0L) {
                    val chunk = queue.poll()
                    if (chunk == null) rig.socket.emit(silentAudio())
                    else { if (chunk.isNotEmpty()) rig.socket.emit(chunk); sent.incrementAndGet() }
                }
                rig.audio.capture(voice.pcmBlock(if (loud) 0.15 else if (rig.audio.playbackActive) echo else 0.002))
                tick++
                SystemClock.sleep(maxOf(0, start + tick * 20 - SystemClock.uptimeMillis()))
            }
        }

        /** Queues [count] voiced chunks of [marker]. 200 ms chunks every 100 ms give the real-time playback no gap inside a reply. */
        fun voiced(marker: Int, count: Int, samples: Int = REPLY_SAMPLES) =
            repeat(count) { queued.incrementAndGet(); queue += outputAudio(marker, samples) }
        fun silent(count: Int) = repeat(count) { queued.incrementAndGet(); queue += silentAudio() }
        /** Queues [count] 100 ms slots without a chunk, so the next chunk comes late. */
        fun skip(count: Int) = repeat(count) { queued.incrementAndGet(); queue += "" }
        /**
         * The user speaks over the playback until it stops, then stops. The detector first learns the echo level in its 240 ms grace. GPT-Live
         * then confirms the speech with an input transcript piece, so the session drops the rest of the reply (Alpha 46, V1).
         */
        fun bargeIn() {
            val flushes = rig.audio.flushes.get()
            val pauses = rig.audio.pauses.get()
            SystemClock.sleep(300)
            loud = true
            waitUntil("barge-in") { rig.audio.pauses.get() == pauses + 1 }
            loud = false
            waitUntil("user stopped") { !rig.session.userSpeaking }
            rig.socket.emit(inputDelta("Стоп", 0, 300))
            waitUntil("confirmed barge-in") { rig.audio.flushes.get() == flushes + 1 }
        }
        /** Waits until every queued chunk has gone out and the main thread has taken it. */
        fun drain() = waitUntil("queued output") { sent.get() == queued.get() }
        /** Queued chunks have not gone out yet. */
        fun streaming() = sent.get() < queued.get()
        override fun close() { running = false; worker.join() }
    }

    private fun <T> main(block: () -> T): T {
        var result: Result<T>? = null
        instrumentation.runOnMainSync { result = runCatching(block) }
        return checkNotNull(result).getOrThrow()
    }

    /** Polls [condition] on the main thread. Events from the test thread reach the main thread in order, so this also waits for them. */
    private fun waitUntil(what: String, timeoutMs: Long = 5_000, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (!main(condition)) {
            if (SystemClock.uptimeMillis() > deadline) fail("Timed out waiting for $what")
            SystemClock.sleep(10)
        }
    }

    private fun quiet() = random.pcmBlock(0.002)
    private fun loud() = random.pcmBlock(0.15)
    private fun text(id: Int) = context.getString(id)

    /** Plan "one scene", K8: an error before `session.started` after a start with triggers starts once more with no triggers. */
    @Test fun aFailureBeforeStartedRetriesWithoutTriggers() {
        val rig = Rig()
        main { rig.session.start(rig.host, false, LiveProtocol.triggers()) }
        waitUntil("first start") { rig.socket.sentOf("session.start").size == 1 }
        assertTrue(rig.socket.triggers() != null)
        rig.socket.emit("""{"type":"error","error":{"message":"unknown parameter","param":"session.triggers"}}""")
        waitUntil("second start") { rig.socket.sentOf("session.start").size == 2 }
        assertEquals(null, rig.socket.triggers())
        // The classifier stays off for the app run only when the start with no triggers works.
        assertTrue(rig.host.offs.isEmpty())
        rig.socket.emit(LIVE_STARTED)
        waitUntil("session.started") { rig.session.phase == LivePhase.LISTENING }
        assertTrue(rig.ends().isEmpty())
        assertFalse(main { rig.session.classifierOn })
        assertEquals(listOf(true), rig.host.offs)
    }

    /** K8: when the start with no triggers fails too, the mode ends as in Alpha 19, and the next start sends the triggers again. */
    @Test fun aFailedRetryKeepsTheTriggers() {
        val rig = Rig()
        main { rig.session.start(rig.host, false, LiveProtocol.triggers()) }
        waitUntil("first start") { rig.socket.sentOf("session.start").size == 1 }
        rig.socket.fail(null)
        waitUntil("second start") { rig.socket.sentOf("session.start").size == 2 }
        assertEquals(null, rig.socket.triggers())
        rig.socket.fail(null)
        waitUntil("end") { rig.ends().isNotEmpty() }
        assertEquals(listOf("ended:${text(R.string.live_voice_connection)}:false"), rig.ends())
        assertTrue(rig.host.offs.isEmpty())
        main { rig.session.start(rig.host, false, LiveProtocol.triggers()) }
        waitUntil("third start") { rig.socket.sentOf("session.start").size == 3 }
        assertTrue(rig.socket.triggers() != null)
    }

    /** K8: an error of a scene item keeps the mode on and turns the classifier off for the session. Every other error still ends the mode. */
    @Test fun aClassifierErrorKeepsTheMode() {
        val rig = Rig()
        main { rig.session.start(rig.host, false, LiveProtocol.triggers()) }
        waitUntil("connect") { rig.socket.connected }
        rig.socket.emit(LIVE_STARTED)
        waitUntil("session.started") { rig.session.phase == LivePhase.LISTENING }
        val item = checkNotNull(main { rig.session.createItem("Сцена") })
        rig.socket.emit(liveDecision("p1", true, classified("user_command", "next", 0.9)))
        waitUntil("decision") { rig.host.decisions.size == 1 }
        rig.socket.emit("""{"type":"error","error":{"message":"bad item","client_event_id":"$item"}}""")
        waitUntil("classifier off") { !rig.session.classifierOn }
        assertEquals(listOf(false), rig.host.offs)
        // A second classifier error and a decision after the first error change nothing.
        rig.socket.emit("""{"type":"error","error":{"message":"bad decision","code":"decision_failed"}}""")
        rig.socket.emit(liveDecision("p2", true, classified("user_command", "next", 0.9)))
        SystemClock.sleep(300)
        main { }
        assertTrue(rig.ends().isEmpty())
        assertEquals(1, rig.host.decisions.size)
        assertEquals(null, main { rig.session.createItem("Сцена") })
        rig.socket.emit("""{"type":"error","error":{"message":"bad"}}""")
        waitUntil("end") { rig.ends().size == 1 }
    }

    // Plan "one scene", Task 30: the session members of decision 12 and the sync rule of decision 13.
    @Test fun eachOutputPieceReachesTheHost() {
        val rig = Rig().started()
        rig.socket.emit(outputDelta("Первое ", 0, 300))
        rig.socket.emit(outputDelta("второе ", 300, 600))
        rig.socket.emit(outputDelta("третье.", 600, 900))
        waitUntil("three pieces") { rig.host.pieces.size == 3 }
        assertEquals(listOf("Первое :0:300:true", "второе :300:600:false", "третье.:600:900:false"), rig.host.pieces.toList())
    }

    @Test fun theFirstInputPieceOfATurnReachesTheHost() {
        val rig = Rig(TIMING.copy(turnGapMs = 300)).started()
        rig.socket.emit(inputDelta("Покажи ", 0, 300))
        rig.socket.emit(inputDelta("шаги", 300, 600))
        waitUntil("the turn") { rig.turns().size == 1 }
        assertEquals(1, rig.host.inputStarts.get())
        rig.socket.emit(inputDelta("Дальше", 2_000, 2_400))
        waitUntil("the second turn") { rig.turns().size == 2 }
        assertEquals(2, rig.host.inputStarts.get())
    }

    /**
     * A caption piece of the person can come after the voice began its reply (live check of Alpha 20). A piece that starts where the
     * phrase ended goes on with the same turn. A phrase that starts later is a new turn.
     */
    @Test fun aLateInputPieceAfterTheReplyStartIsNoNewTurn() {
        val rig = Rig().started()
        rig.socket.emit(inputDelta("Что такое чёрная", 1_000, 1_800))
        rig.socket.emit(outputDelta("Это область", 2_000, 2_300))
        rig.socket.emit(inputDelta(" дыра", 1_800, 2_100))
        rig.socket.emit(outputDelta(" в космосе.", 2_300, 2_700))
        waitUntil("two pieces") { rig.host.pieces.size == 2 }
        assertEquals(1, rig.host.inputStarts.get())
        rig.socket.emit(inputDelta("Подожди", 4_000, 4_400))
        waitUntil("the second turn") { rig.host.inputStarts.get() == 2 }
    }

    /** The speaker plays 1 s behind the writes. The onset after the arm is the second voiced run, after 300 ms of silent audio. */
    @Test fun theChangeFiresWhenTheSpeakerPlaysTheOnset() {
        val rig = Rig(lagMs = 1_000).started()
        rig.socket.emit(outputAudio(1, VOICED_600))
        repeat(3) { rig.socket.emit(silentAudio()) }
        val fired = fire(rig) { rig.socket.emit(outputAudio(2, VOICED_600)) }
        // The silent audio of a reply plays only before a voiced chunk while the device plays, so the second run starts at frame 9600.
        assertOnset(fired, VOICED_600.toLong())
        assertTrue("it fired at the arrival: ${fired.ms} ms after it", fired.ms >= 500)
    }

    @Test fun aGapOf150MsIsNoOnset() {
        val rig = Rig().started()
        rig.socket.emit(outputAudio(1, VOICED_600))
        // A wait of 750 ms after a chunk of 600 ms is an arrival gap of 150 ms.
        SystemClock.sleep(750)
        val fired = fire(rig) { rig.socket.emit(outputAudio(2, VOICED_600)) }
        // With no onset, the target is the frame received 0.45 s after the arm: the end of the second run.
        assertTrue("fired at ${fired.ms} ms", fired.ms >= ONSET_WAIT_MS - 20)
        assertTrue("played ${fired.played} at the fire", fired.played >= 2L * VOICED_600)
    }

    @Test fun anArrivalGapCountsAsSilence() {
        val rig = Rig(lagMs = 1_000).started()
        rig.socket.emit(outputAudio(1, VOICED_600))
        // No chunk for 600 ms after the end of the first chunk.
        SystemClock.sleep(1_200)
        val fired = fire(rig) { rig.socket.emit(outputAudio(2, VOICED_600)) }
        assertOnset(fired, VOICED_600.toLong())
    }

    /** A steady voiced stream with no quiet run: the target is the frame received 0.45 s after the arm, which the speaker already played. */
    @Test fun withNoOnsetTheChangeFiresAtTheFallbackFrame() {
        val rig = Rig().started()
        val stream = thread { repeat(30) { rig.socket.emit(outputAudio(1, CHUNK_100)); SystemClock.sleep(100) } }
        SystemClock.sleep(500)
        var atFallback = 0L
        val fired = fire(rig) { SystemClock.sleep(ONSET_FALLBACK_MS); atFallback = rig.audio.writtenFrames() }
        stream.join()
        assertTrue("fired at ${fired.ms} ms", fired.ms in ONSET_WAIT_MS - 20..ONSET_WAIT_MS + 100)
        assertTrue("played ${fired.played} at the fire, $atFallback received at 0.45 s", fired.played >= atFallback - CHUNK_100)
    }

    @Test fun cancelOnsetStopsAFire() {
        val rig = Rig().started()
        rig.socket.emit(outputAudio(1, VOICED_600))
        repeat(3) { rig.socket.emit(silentAudio()) }
        val fires = AtomicInteger()
        main { rig.session.onsetAfter(SystemClock.elapsedRealtimeNanos()) { fires.incrementAndGet() } }
        main { rig.session.cancelOnset() }
        rig.socket.emit(outputAudio(2, VOICED_600))
        SystemClock.sleep(ONSET_WAIT_MS + 500)
        assertEquals(0, fires.get())
    }

    /** The skipped sentence comes once as a new reply, and once inside the reply before it after 600 ms of silent audio. */
    @Test fun aSkippedSentenceIsNeverPlayed() {
        for (inside in listOf(false, true)) {
            val rig = Rig(STREAM).started()
            rig.socket.emit(outputDelta("Первое предложение.", 0, 900))
            rig.socket.emit(outputAudio(1, VOICED_600))
            if (!inside) waitUntil("the end of the first reply") { rig.outputEnds() == 1 }
            main { rig.session.skip(SECOND) }
            val sent = rig.socket.sent.size
            rig.socket.emit(outputDelta(" Второе", 900, 1_200))
            repeat(6) { rig.socket.emit(silentAudio()) }
            rig.socket.emit(outputAudio(2, VOICED_600))
            rig.socket.emit(outputDelta(" предложение.", 1_200, 1_800))
            rig.socket.emit(outputAudio(2, VOICED_600))
            waitUntil("the end of the reply") { rig.outputEnds() == (if (inside) 1 else 2) }
            val case = if (inside) "inside the reply before" else "a new reply"
            assertTrue("$case: a voiced chunk of the skipped sentence played: ${rig.markers()}", 2_000 !in rig.markers())
            assertEquals(case, listOf("Первое предложение.:0:900:true"), rig.host.pieces.toList())
            assertEquals("$case: the session sent an event after the skip", sent, rig.socket.sent.size)
            main { rig.session.stop() }
        }
    }

    @Test fun aSkipActsOnce() {
        val rig = Rig().started()
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Второе предложение.", 0, 600))
        repeat(3) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(2, VOICED_600))
        waitUntil("the end of the skipped reply") { rig.outputEnds() == 1 }
        assertTrue(rig.markers().toString(), 2_000 !in rig.markers())
        rig.socket.emit(outputDelta("Второе предложение.", 1_000, 1_600))
        repeat(3) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(3, VOICED_600))
        waitUntil("the end of the later reply") { rig.outputEnds() == 2 }
        assertTrue(rig.markers().toString(), 3_000 in rig.markers())
        assertEquals(listOf("Второе предложение.:1000:1600:true"), rig.host.pieces.toList())
    }

    /**
     * Ruling 1 of stage 2: a skip of a sentence that is never said does no harm. A later other text plays, and the same sentence plays in
     * full when the host sends it again.
     */
    @Test fun aSkipOfASentenceNeverSaidDropsNothingLater() {
        val rig = Rig().started()
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Другое предложение.", 0, 600))
        rig.socket.emit(outputAudio(1, VOICED_600))
        waitUntil("the other reply") { rig.outputEnds() == 1 }
        main { rig.session.thinking(LiveProtocol.MARK + SECOND) }
        rig.socket.emit(outputDelta(SECOND, 1_000, 1_600))
        repeat(3) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(2, VOICED_600))
        waitUntil("the sentence sent again") { rig.outputEnds() == 2 }
        assertEquals(listOf(1_000, 2_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Другое предложение.:0:600:true", "$SECOND:1000:1600:true"), rig.host.pieces.toList())
    }

    /**
     * Fix list item 2a: a reply whose first words are the first words of the skipped sentence goes another way. The skip stops there,
     * the held audio plays, and the host gets the whole text.
     */
    @Test fun aSkipThatGoesAnotherWayPlaysItsReply() {
        val rig = Rig().started()
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Второе ", 0, 300))
        repeat(3) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(2, VOICED_600))
        rig.socket.emit(outputDelta("место заняла команда.", 300, 900))
        rig.socket.emit(outputAudio(3, VOICED_600))
        waitUntil("the end of the reply") { rig.outputEnds() == 1 }
        assertEquals(listOf(2_000, 3_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Второе место заняла команда.:0:900:true"), rig.host.pieces.toList())
    }

    /**
     * Fix list item 2b: a reply holds the skipped sentence and then a new text, in a later piece or in the same piece. The skip ends at the
     * end of its sentence: the new text reaches the host, and its audio plays from the next voiced onset.
     */
    @Test fun aSkipEndsAtTheEndOfItsSentence() {
        for (samePiece in listOf(false, true)) {
            val rig = Rig().started()
            main { rig.session.skip(SECOND) }
            if (samePiece) rig.socket.emit(outputDelta("$SECOND Новый ответ.", 0, 1_500))
            else rig.socket.emit(outputDelta(SECOND, 0, 900))
            repeat(3) { rig.socket.emit(silentAudio()) }
            rig.socket.emit(outputAudio(2, VOICED_600))
            if (!samePiece) rig.socket.emit(outputDelta(" Новый ответ.", 900, 1_500))
            repeat(3) { rig.socket.emit(silentAudio()) }
            rig.socket.emit(outputAudio(3, VOICED_600))
            // The 300 ms of silent audio end the reply of the sentence, and chunk 3 opens the next one: its end follows the write of chunk 3.
            waitUntil("the end of the reply of the new text") { rig.outputEnds() == 2 }
            val case = if (samePiece) "in the same piece" else "in a later piece"
            assertEquals(case, listOf(3_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
            // The skipped sentence opened the reply, so the first text that the host gets starts the reply in both cases.
            assertEquals(case, listOf(if (samePiece) " Новый ответ.:0:1500:true" else " Новый ответ.:900:1500:true"), rig.host.pieces.toList())
            main { rig.session.stop() }
        }
    }

    /**
     * Fix list item 2c: a pending skip waits through the reply that is open at the skip and through the next reply. A later reply with
     * the sentence plays it in full, with no new text of the host.
     */
    @Test fun aPendingSkipEndsAfterTheNextReply() {
        for (openAtSkip in listOf(false, true)) {
            val rig = Rig().started()
            if (openAtSkip) { rig.socket.emit(outputDelta("Первое.", 0, 300)); rig.socket.emit(outputAudio(1, VOICED_600)) }
            main { rig.session.skip(SECOND) }
            if (openAtSkip) waitUntil("the end of the open reply") { rig.outputEnds() == 1 }
            val ends = rig.outputEnds()
            rig.socket.emit(outputDelta("Другое.", 1_000, 1_300))
            rig.socket.emit(outputAudio(4, VOICED_600))
            waitUntil("the end of the next reply") { rig.outputEnds() == ends + 1 }
            rig.socket.emit(outputDelta(SECOND, 2_000, 2_600))
            rig.socket.emit(outputAudio(5, VOICED_600))
            waitUntil("the end of the later reply") { rig.outputEnds() == ends + 2 }
            val case = if (openAtSkip) "a skip in an open reply" else "a skip between replies"
            assertTrue("$case: ${rig.markers()}", 5_000 in rig.markers())
            assertEquals(case, "$SECOND:2000:2600:true", rig.host.pieces.last())
            main { rig.session.stop() }
        }
    }

    /**
     * Walk fix (live record live-2-uxHeart, step 1): the transcript runs ahead of the audio, and a reply ends by its audio. The first piece
     * of the skipped sentence comes in the open reply, that reply ends, and the rest comes with a reply start, before its audio. The skip
     * goes on: no text and no audio of the sentence reach the host or the speaker, and the new text after it plays.
     */
    @Test fun aSkipGoesOnAcrossAReplyEndInsideItsSentence() {
        val rig = Rig().started()
        rig.socket.emit(outputDelta("Первое.", 0, 300))
        rig.socket.emit(outputAudio(1, VOICED_600))
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Второе ", 300, 500))
        repeat(3) { rig.socket.emit(silentAudio()) }
        waitUntil("the reply end inside the sentence") { rig.outputEnds() == 1 }
        rig.socket.emit(outputDelta("предложение.", 500, 900))
        rig.socket.emit(outputAudio(2, VOICED_600))
        rig.socket.emit(outputDelta(" Новый ответ.", 900, 1_500))
        repeat(2) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(3, VOICED_600))
        waitUntil("the end of the reply") { rig.outputEnds() == 2 }
        assertEquals(listOf(1_000, 3_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Первое.:0:300:true", " Новый ответ.:900:1500:false"), rig.host.pieces.toList())
    }

    /**
     * Walk fix: a reply end inside a sentence is no reply end of the bound of a pending skip (fix list item 2c). The open reply ends inside
     * its sentence, the rest of that sentence is the next reply, and the skipped sentence comes after it: the skip still drops it.
     */
    @Test fun aReplyEndInsideASentenceKeepsAPendingSkip() {
        val rig = Rig().started()
        rig.socket.emit(outputDelta("Первое ", 0, 300))
        rig.socket.emit(outputAudio(1, VOICED_600))
        main { rig.session.skip(SECOND) }
        repeat(3) { rig.socket.emit(silentAudio()) }
        waitUntil("the reply end inside the first sentence") { rig.outputEnds() == 1 }
        rig.socket.emit(outputDelta("предложение.", 300, 900))
        rig.socket.emit(outputAudio(2, VOICED_600))
        waitUntil("the end of the first sentence") { rig.outputEnds() == 2 }
        rig.socket.emit(outputDelta(SECOND, 1_000, 1_600))
        repeat(2) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(3, VOICED_600))
        waitUntil("the end of the skipped reply") { rig.outputEnds() == 3 }
        assertEquals(listOf(1_000, 2_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Первое :0:300:true", "предложение.:300:900:true"), rig.host.pieces.toList())
    }

    /**
     * Walk fix: a barge-in cuts a reply inside the skipped sentence. That reply end ends the skip, so the answer after it reaches the host as
     * a new reply, with no word of the cut sentence.
     */
    @Test fun aBargeInEndsAStartedSkip() {
        val rig = Rig(TIMING.copy(replyGapMs = 1_500)).started()
        rig.audio.playbackActive = true
        rig.socket.emit(outputDelta("Первое.", 0, 300))
        rig.socket.emit(outputAudio(1))
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Второе ", 300, 500))
        waitUntil("first reply") { rig.audio.played.size == 1 }
        repeat(15) { rig.audio.capture(quiet()) }
        repeat(10) { rig.audio.capture(loud()) }
        waitUntil("hold") { rig.audio.pauses.get() == 1 }
        rig.socket.emit(inputDelta("Стоп", 0, 300))
        waitUntil("flush") { rig.audio.flushes.get() == 1 }
        rig.audio.playbackActive = false
        rig.audio.capture(quiet())
        waitUntil("user stopped") { !rig.session.userSpeaking }
        waitUntil("the end of the cut reply") { rig.outputEnds() == 1 }
        rig.socket.emit(outputDelta("Хорошо.", 1_000, 1_500))
        waitUntil("the answer") { rig.host.pieces.size == 2 }
        assertEquals(listOf("Первое.:0:300:true", "Хорошо.:1000:1500:true"), rig.host.pieces.toList())
    }

    /**
     * Mark fix (live record live-2b-uxHeart, step 1): the voice says the mark word aloud before the skipped sentence, in its own pieces and
     * right after the end of the sentence before it. The skip still drops the sentence, and the new text after it plays.
     */
    @Test fun aSkipDropsASentenceAfterASpokenMark() {
        val rig = Rig().started()
        main { rig.session.skip(SECOND) }
        rig.socket.emit(outputDelta("Первое. Дос", 0, 400))
        rig.socket.emit(outputAudio(1, VOICED_600))
        rig.socket.emit(outputDelta("ловно:", 400, 600))
        rig.socket.emit(outputDelta(" $SECOND", 600, 1_200))
        repeat(2) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(2, VOICED_600))
        rig.socket.emit(outputDelta(" Новый ответ.", 1_200, 1_800))
        repeat(2) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(3, VOICED_600))
        waitUntil("the end of the reply") { rig.outputEnds() == 1 }
        assertEquals(listOf(1_000, 3_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Первое. Дос:0:400:true", "ловно::400:600:false", " Новый ответ.:1200:1800:false"), rig.host.pieces.toList())
    }

    /** Walk fix: words with no sentence end in an older reply block no skip that starts at the start of the next reply. */
    @Test fun aSkipStartsAfterStaleWordsOfAnOlderReply() {
        val rig = Rig().started()
        rig.socket.emit(outputDelta("Смотри", 0, 300))
        rig.socket.emit(outputAudio(1, VOICED_600))
        main { rig.session.skip(SECOND) }
        waitUntil("the end of the reply with no sentence end") { rig.outputEnds() == 1 }
        rig.socket.emit(outputDelta(SECOND, 1_000, 1_600))
        repeat(2) { rig.socket.emit(silentAudio()) }
        rig.socket.emit(outputAudio(2, VOICED_600))
        waitUntil("the end of the skipped reply") { rig.outputEnds() == 2 }
        assertEquals(listOf(1_000), rig.markers().filter { it != SILENT_SAMPLE.toInt() })
        assertEquals(listOf("Смотри:0:300:true"), rig.host.pieces.toList())
    }

    /** The time of a fire after the arm and the frames that the speaker had played at it. */
    private class Fired(val ms: Long, val played: Long)

    /** Arms the sync rule now, runs [after] on this thread, and waits for the fire. */
    private fun fire(rig: Rig, after: () -> Unit): Fired {
        val fired = java.util.concurrent.CompletableFuture<Fired>()
        // The arm is on the main thread after the events that the test sent before it, as the narrator arms there at a transcript piece.
        main {
            val armed = SystemClock.elapsedRealtimeNanos()
            rig.session.onsetAfter(armed) { fired.complete(Fired((SystemClock.elapsedRealtimeNanos() - armed) / 1_000_000, rig.audio.playedFrames())) }
        }
        after()
        return fired.get(5, TimeUnit.SECONDS)
    }

    /** The fire came when the speaker played [frame], within 40 ms. */
    private fun assertOnset(fired: Fired, frame: Long) =
        assertTrue("played ${fired.played} at the fire, the onset at $frame", fired.played in frame..frame + 40L * LIVE_RATE / 1000)

    @Test fun startSendsSessionStartWithHistory() {
        val history = listOf(Message("m1", "user", "Привет", 1, "complete"), Message("m2", "assistant", "Здравствуйте", 2, "complete"))
        val rig = Rig(history = history)
        rig.start()
        waitUntil("session.start") { rig.socket.sent.isNotEmpty() }
        assertEquals("ws://127.0.0.1:4000/v1/live/sessions", rig.socket.url)
        // assertTrue keeps even the test key out of a failure message.
        assertTrue("The account key must authorize the socket", rig.socket.key == OPENAI.key)
        val first = JSONObject(rig.socket.sent.first())
        assertEquals("session.start", first.getString("type"))
        assertEquals(JSONObject(LiveProtocol.start(history)).getJSONObject("session").toString(), first.getJSONObject("session").toString())
        assertEquals(LivePhase.CONNECTING, main { rig.session.phase })
        assertTrue(main { rig.session.active })
    }

    @Test fun noAudioBeforeStarted() {
        val rig = Rig()
        rig.start()
        waitUntil("connect") { rig.socket.connected && rig.audio.opened }
        repeat(3) { rig.audio.capture(quiet()) }
        main { }
        assertEquals(LivePhase.CONNECTING, main { rig.session.phase })
        assertEquals("", main { rig.session.status })
        rig.socket.emit(LIVE_STARTED)
        waitUntil("listening") { rig.session.phase == LivePhase.LISTENING }
        rig.audio.capture(quiet())
        waitUntil("append") { rig.appends() == 1 }
        // Sends keep their order, so a block from before session.started would come before this one.
        assertEquals(listOf("session.start", "session.input_audio.append"), rig.socket.types())
    }

    @Test fun outputAudioPlaysAndSetsSpeaking() {
        val rig = Rig().started()
        rig.audio.playbackActive = true
        rig.socket.emit(outputAudio(1))
        waitUntil("playback") { rig.audio.played.size == 1 }
        assertEquals(listOf<Short>(1_000, 1_000, 1_000, 1_000), rig.audio.played.single().toList())
        waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
        rig.audio.playbackActive = false
        rig.audio.capture(quiet())
        waitUntil("listening") { rig.session.phase == LivePhase.LISTENING }
    }

    @Test fun bargeInFlushesAndDropsUntilTheNextReply() {
        val rig = Rig(TIMING.copy(replyGapMs = 500)).started()
        rig.audio.playbackActive = true
        rig.socket.emit(outputAudio(1))
        waitUntil("first reply") { rig.audio.played.size == 1 }
        // The detector learns the echo level in its 240 ms grace, then 200 ms of loud blocks are the user: the playback stops and holds.
        repeat(15) { rig.audio.capture(quiet()) }
        repeat(10) { rig.audio.capture(loud()) }
        waitUntil("hold") { rig.audio.pauses.get() == 1 }
        assertEquals(0, rig.audio.flushes.get())
        rig.audio.playbackActive = false
        repeat(5) { rig.audio.capture(loud()) }
        waitUntil("user speaking") { rig.session.userSpeaking }
        // The input transcript confirms the barge-in, so the flush empties the playback, but this turn still started over Alphy's voice.
        rig.socket.emit(inputDelta("Стоп", 100, 400))
        rig.socket.emit(outputAudio(2))
        rig.audio.capture(quiet())
        waitUntil("user stopped") { !rig.session.userSpeaking }
        rig.socket.emit(outputAudio(3))
        rig.socket.emit(outputDelta("Хорошо", 1_000, 1_500))
        main { }
        SystemClock.sleep(700)
        // A second turn before the next reply, longer after the playback than its own length, did not start over Alphy's voice.
        rig.socket.emit(inputDelta("Да", 1_600, 1_900))
        rig.socket.emit(outputAudio(4))
        rig.socket.emit(outputDelta("Понял", 2_000, 2_500))
        waitUntil("next reply") { rig.audio.played.size == 2 && rig.turns().size == 2 }
        // The playback is serial, so a dropped chunk would have played before chunk 4.
        assertEquals(listOf(1_000, 4_000), rig.markers())
        assertEquals(1, rig.audio.flushes.get())
        assertEquals(listOf("turn:Стоп:100:400:true", "turn:Да:1600:1900:false"), rig.turns())
    }

    /**
     * Voice fix 2 of the next-step job (review I3): after a barge-in that GPT-Live did not take as the end of its reply, the reply stays open.
     * The end of the turn of the person by its gap ends the drop, so the answer that follows inside the reply gap plays. A turn that an output
     * piece ends keeps the drop ([bargeInInADryPauseFlushesTheReply]).
     */
    @Test fun theEndOfTheTurnEndsTheDropOfABargeIn() {
        val rig = Rig(TIMING.copy(replyGapMs = 800, turnGapMs = 300)).started()
        rig.audio.playbackActive = true
        rig.socket.emit(outputAudio(1))
        waitUntil("first reply") { rig.audio.played.size == 1 }
        repeat(15) { rig.audio.capture(quiet()) }
        repeat(10) { rig.audio.capture(loud()) }
        waitUntil("hold") { rig.audio.pauses.get() == 1 }
        rig.audio.playbackActive = false
        repeat(5) { rig.audio.capture(loud()) }
        waitUntil("user speaking") { rig.session.userSpeaking }
        rig.socket.emit(inputDelta("Подожди", 100, 400))
        waitUntil("flush") { rig.audio.flushes.get() == 1 }
        // The rest of the old reply streams on, so the reply stays open, and it is dropped.
        rig.socket.emit(outputAudio(2))
        rig.audio.capture(quiet())
        waitUntil("user stopped") { !rig.session.userSpeaking }
        waitUntil("gap turn") { rig.turns().size == 1 }
        // The answer starts inside the reply gap of the old reply.
        rig.socket.emit(outputAudio(3))
        waitUntil("answer after the turn") { rig.audio.played.size == 2 }
        assertEquals(listOf(1_000, 3_000), rig.markers())
        assertEquals(listOf("turn:Подожди:100:400:true"), rig.turns())
    }

    /**
     * Alpha 46, V1 (suspect 1): a local barge-in that GPT-Live does not confirm with an input transcript piece loses no part of the reply.
     * The playback stops at the fire and keeps the audio that follows. With no piece within [LiveTiming.confirmMs] after the end of the sound,
     * it goes on from where it stopped. Alpha 45 flushed the reply here and dropped the rest of it until the reply ended.
     */
    @Test fun anUnconfirmedBargeInPlaysTheRestOfTheReply() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 10); stream.voiced(2, 10)
            waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
            SystemClock.sleep(300)
            stream.loud = true
            waitUntil("the stop") { rig.audio.pauses.get() == 1 }
            assertTrue("the speaker stops at the fire", rig.audio.paused)
            stream.loud = false
            waitUntil("user stopped") { !rig.session.userSpeaking }
            assertEquals(LivePhase.LISTENING, main { rig.session.phase })
            val stopped = SystemClock.uptimeMillis()
            waitUntil("the resume", 3_000) { rig.audio.resumes.get() == 1 }
            val held = SystemClock.uptimeMillis() - stopped
            assertTrue("the playback went on $held ms after the end of the sound", held in STREAM.confirmMs - 100..STREAM.confirmMs + 500)
            assertEquals(LivePhase.SPEAKING, main { rig.session.phase })
            stream.drain()
            waitUntil("output end", 8_000) { rig.outputEnds() == 1 }
            waitUntil("the whole reply played", 8_000) { !rig.audio.playbackActive }
            assertEquals(0, rig.audio.flushes.get())
            assertEquals(List(10) { 1_000 } + List(10) { 2_000 }, rig.markers())
            assertEquals(rig.audio.writtenFrames(), rig.audio.playedFrames())
            assertTrue(rig.turns().isEmpty())
        }
    }

    /** V1, the case of refusal: an input transcript piece in the hold confirms the barge-in, so the rest of the reply is dropped as in Alpha 45. */
    @Test fun aConfirmedBargeInDropsTheRestOfTheReply() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 10); stream.voiced(2, 10)
            waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
            stream.bargeIn()
            stream.drain()
            waitUntil("output end", 8_000) { rig.outputEnds() == 1 }
            assertEquals(0, rig.audio.resumes.get())
            assertEquals(1, rig.audio.flushes.get())
            assertTrue("the rest of the reply is dropped: ${rig.markers()}", rig.markers().count { it == 2_000 } < 10)
        }
    }

    /**
     * V3: the voice of the person over Alphy's voice stops the speaker at its 10th block, 200 ms, as in Alpha 45. The cases of refusal are
     * [echoAfterADryPauseIsNoBargeIn] and [BargeInDetectorTest.theEchoOfARealReplyWithPausesDoesNotFire].
     */
    @Test fun theVoiceOfThePersonStopsTheSpeakerAt200Ms() {
        val rig = Rig(TIMING.copy(replyGapMs = 1_500)).started()
        rig.audio.playbackActive = true
        rig.socket.emit(outputAudio(1))
        waitUntil("first reply") { rig.audio.played.size == 1 }
        repeat(15) { rig.audio.capture(quiet()) }
        repeat(9) { rig.audio.capture(loud()) }
        main { }
        assertEquals(0, rig.audio.pauses.get())
        assertEquals(LivePhase.SPEAKING, main { rig.session.phase })
        rig.audio.capture(loud())
        waitUntil("the stop") { rig.audio.pauses.get() == 1 }
        assertEquals(LivePhase.LISTENING, main { rig.session.phase })
    }

    /**
     * Voice fix 3 of the next-step job: a turn that ends by its gap and gets no output and no hand-off in [LiveTiming.unansweredMs] reaches the
     * host once. A reply of the voice or a hand-off after the turn stops the timer, and a hand-off before the end of the turn starts none.
     */
    @Test fun aTurnThatNothingAnswersReachesTheHostOnce() {
        val rig = Rig(TIMING.copy(turnGapMs = 300, unansweredMs = 400)).started()
        rig.socket.emit(inputDelta("Эй", 0, 300))
        waitUntil("unanswered", 2_000) { rig.host.unanswered.get() == 1 }
        SystemClock.sleep(800)
        assertEquals(1, rig.host.unanswered.get())
        rig.socket.emit(inputDelta("Как дела", 2_000, 2_400))
        waitUntil("second turn") { rig.turns().size == 2 }
        rig.socket.emit(outputDelta("Хорошо.", 2_800, 3_000))
        rig.socket.emit(inputDelta("Поставь таймер", 4_000, 4_400))
        waitUntil("third turn") { rig.turns().size == 3 }
        rig.socket.emit(liveDelegation("d1", 4_600))
        waitUntil("delegation") { rig.host.calls.any { it.startsWith("delegation:d1") } }
        SystemClock.sleep(800)
        assertEquals(1, rig.host.unanswered.get())
        assertEquals(listOf("turn:Эй:0:300:false", "turn:Как дела:2000:2400:false", "turn:Поставь таймер:4000:4400:false"), rig.turns())
        // GPT-Live can hand a turn over before its gap ends: that turn is answered too.
        rig.socket.emit(inputDelta("Покажи Луну", 6_000, 6_400))
        rig.socket.emit(liveDelegation("d2", 6_500))
        waitUntil("fourth turn") { rig.turns().size == 4 }
        SystemClock.sleep(800)
        assertEquals(1, rig.host.unanswered.get())
    }

    @Test fun muteSendsEventsAndStopsCapture() {
        val rig = Rig().started()
        rig.audio.capture(quiet())
        waitUntil("append") { rig.appends() == 1 }
        main { rig.session.mute(true) }
        assertTrue(rig.audio.captureMuted)
        assertEquals(LivePhase.MUTED, main { rig.session.phase })
        repeat(3) { rig.audio.capture(quiet()) }
        main { rig.session.mute(false) }
        assertFalse(rig.audio.captureMuted)
        rig.audio.capture(quiet())
        waitUntil("append after unmute") { rig.appends() == 2 }
        assertEquals(listOf("session.start", "session.input_audio.append", "session.input_audio.mute", "session.input_audio.unmute",
            "session.input_audio.append"), rig.socket.types())
        assertEquals(LivePhase.LISTENING, main { rig.session.phase })
    }

    @Test fun resonanceUsesAudioStatusThroughMuteAwayAndFocusLoss() {
        val rig = Rig()
        rig.start()
        waitUntil("connect") { rig.socket.connected }
        assertFalse(main { rig.session.microphoneActive })
        assertFalse(main { rig.session.playbackAudible })
        rig.socket.emit(LIVE_STARTED)
        waitUntil("microphone available") { rig.session.microphoneActive }

        main { rig.audio.playbackLevel = 0.3f }
        assertTrue(main { rig.session.playbackAudible })
        assertEquals(0.3f, main { rig.session.playbackLevel }, 0f)
        main { rig.session.mute(true) }
        assertFalse(main { rig.session.microphoneActive })
        assertTrue(main { rig.session.playbackAudible })
        main { rig.session.mute(false) }
        assertTrue(main { rig.session.microphoneActive })

        main { rig.session.away(true) }
        assertFalse(main { rig.session.microphoneActive })
        assertFalse(main { rig.session.playbackAudible })
        assertEquals(0f, main { rig.session.playbackLevel }, 0f)
        main { rig.session.away(false) }
        assertTrue(main { rig.session.microphoneActive })

        main { rig.audio.playbackLevel = 0.3f }
        rig.audio.loseFocus()
        waitUntil("focus loss") { !rig.session.active }
        assertFalse(main { rig.session.microphoneActive })
        assertFalse(main { rig.session.playbackAudible })
        assertEquals(0f, main { rig.session.playbackLevel }, 0f)
    }

    @Test fun awayMutesAndFlushesAndReturnUnmutes() {
        val rig = Rig().started()
        main { rig.session.away(true) }
        assertEquals(1, rig.audio.flushes.get())
        assertTrue(rig.audio.captureMuted)
        assertEquals(LivePhase.MUTED, main { rig.session.phase })
        main { rig.session.away(false) }
        assertFalse(rig.audio.captureMuted)
        assertEquals(LivePhase.LISTENING, main { rig.session.phase })
        assertEquals(listOf("session.start", "session.input_audio.mute", "session.input_audio.unmute"), rig.socket.types())
        // The flush is not a barge-in, so the first turn after the return did not start over Alphy's voice.
        rig.socket.emit(inputDelta("Привет", 0, 500))
        rig.socket.emit(outputDelta("Привет!", 600, 900))
        waitUntil("turn") { rig.turns().isNotEmpty() }
        assertEquals(listOf("turn:Привет:0:500:false"), rig.turns())
        // The return does not undo the user's own mute.
        main { rig.session.mute(true); rig.session.away(true); rig.session.away(false) }
        assertTrue(rig.audio.captureMuted)
        assertEquals(LivePhase.MUTED, main { rig.session.phase })
        assertEquals(listOf("session.start", "session.input_audio.mute", "session.input_audio.unmute", "session.input_audio.mute"),
            rig.socket.types())
    }

    /** Review I1: a microphone that does not start again at an unmute ends the mode with a status, and nothing throws. */
    @Test fun failedUnmuteEndsTheMode() {
        val button = Rig().started()
        main { button.session.mute(true) }
        button.audio.failUnmute = true
        main { button.session.mute(false) }
        // The return from a permission dialog or from Clock.
        val away = Rig().started()
        main { away.session.away(true) }
        away.audio.failUnmute = true
        main { away.session.away(false) }
        for (rig in listOf(button, away)) {
            assertEquals(listOf("ended:${text(R.string.live_voice_failed)}:false"), rig.ends())
            assertEquals(LivePhase.IDLE, main { rig.session.phase })
            assertEquals(1, rig.audio.closes.get())
            assertEquals(1, rig.socket.closes.get())
        }
    }

    @Test fun endsFollowTheSpecTable() {
        val connection = text(R.string.live_voice_connection)
        val openAiOnly = text(R.string.live_voice_openai_only)
        class Case(val name: String, val status: String, val settingsRequired: Boolean = false, val closeSent: Boolean = true,
            val audioCloses: Int = 1, val socketCloses: Int = 1, val account: suspend () -> AiAccount? = { OPENAI },
            val endpoints: Endpoints = LOOPBACK, val focusGranted: Boolean = true, val timing: LiveTiming = TIMING,
            val started: Boolean = true, val trigger: (Rig) -> Unit = { })
        val cases = listOf(
            Case("no session.started", connection, timing = TIMING.copy(startedMs = 300), started = false) { },
            Case("expired", text(R.string.live_voice_expired), closeSent = false) { it.socket.emit(closed("expired")) },
            Case("content", text(R.string.live_voice_content), closeSent = false) { it.socket.emit(closed("content")) },
            Case("connection_lost", connection, closeSent = false) { it.socket.emit(closed("connection_lost")) },
            Case("socket failure", connection, closeSent = false) { it.socket.fail(null) },
            Case("socket closed", connection, closeSent = false) { it.socket.closeRemote() },
            Case("refused key", providerFailure(AiProvider.OPENAI, 401, null).text(context), settingsRequired = true, closeSent = false) {
                it.socket.fail(401)
            },
            Case("error event", text(R.string.live_voice_failed)) {
                it.socket.emit("""{"type":"error","error":{"message":"Invalid key alpha-test-only"}}""")
            },
            Case("focus loss", text(R.string.live_voice_focus_lost)) { it.audio.loseFocus() },
            Case("no account", openAiOnly, settingsRequired = true, closeSent = false, audioCloses = 0, socketCloses = 0,
                account = { null }, started = false),
            Case("other provider", openAiOnly, settingsRequired = true, closeSent = false, audioCloses = 0, socketCloses = 0,
                account = { AiAccount(AiProvider.ANTHROPIC, "alpha-test-only") }, started = false),
            Case("account read failure", text(R.string.cloud_key_read), settingsRequired = true, closeSent = false, audioCloses = 0, socketCloses = 0,
                account = { throw CloudFailure("key_read", "Ключ не прочитан.") }, started = false),
            Case("focus denied", text(R.string.live_voice_focus_lost), closeSent = false, socketCloses = 0, focusGranted = false, started = false),
            Case("start error", text(R.string.live_voice_failed), closeSent = false, audioCloses = 0, socketCloses = 0,
                endpoints = Endpoints { "https://example.invalid" }, started = false),
        )
        for (case in cases) {
            val rig = Rig(case.timing, case.account, endpoints = case.endpoints)
            rig.audio.focusGranted = case.focusGranted
            if (case.started) rig.started() else rig.start()
            case.trigger(rig)
            waitUntil(case.name) { !rig.session.active }
            // A late socket close after the end must not end the session again.
            if (rig.socket.connected) rig.socket.closeRemote()
            main { }
            assertEquals(case.name, listOf("ended:${case.status}:${case.settingsRequired}"), rig.ends())
            assertEquals(case.name, case.status, main { rig.session.status })
            assertEquals(case.name, LivePhase.IDLE, main { rig.session.phase })
            assertEquals(case.name, case.audioCloses, rig.audio.closes.get())
            assertEquals(case.name, case.socketCloses, rig.socket.closes.get())
            assertEquals(case.name, case.closeSent, "session.close" in rig.socket.types())
        }
    }

    @Test fun overlapFollowsTheTurnStart() {
        val rig = Rig().started()
        rig.audio.playbackActive = true
        repeat(3) { rig.audio.capture(quiet()) }
        main { }
        rig.audio.playbackActive = false
        rig.audio.capture(quiet())
        main { }
        SystemClock.sleep(500)
        // A delta arrives after its own end: this 800 ms phrase began while the playback still had audio.
        rig.socket.emit(inputDelta("Да", 1_000, 1_800))
        rig.socket.emit(outputDelta("Хорошо", 2_000, 2_300))
        // This 200 ms phrase began after the playback stopped.
        rig.socket.emit(inputDelta("Нет", 3_000, 3_200))
        rig.socket.emit(outputDelta("Ладно", 3_400, 3_600))
        waitUntil("turns") { rig.turns().size == 2 }
        assertEquals(listOf("turn:Да:1000:1800:true", "turn:Нет:3000:3200:false"), rig.turns())
    }

    @Test fun silenceCountsFromTheEndOfAlphysReply() {
        val timing = TIMING.copy(silenceMs = 400, replyGapMs = 200)
        val rig = Rig(timing).started()
        repeat(8) { rig.socket.emit(outputAudio(1)); SystemClock.sleep(100) }
        assertTrue("Arriving output audio keeps the voice mode", main { rig.session.active })
        // The buffered reply still plays after its last chunk.
        rig.audio.playbackActive = true
        SystemClock.sleep(800)
        assertTrue("Playback keeps the voice mode", main { rig.session.active })
        rig.audio.playbackActive = false
        waitUntil("silence end") { !rig.session.active }
        assertEquals(listOf("ended:${text(R.string.live_voice_no_speech)}:false"), rig.ends())
        // Without speech, the mode ends silenceMs after the output end, which comes replyGapMs after the last chunk.
        val quiet = Rig(timing).started()
        quiet.socket.emit(outputAudio(1))
        val last = SystemClock.uptimeMillis()
        SystemClock.sleep(450)
        assertTrue("The count starts again at the output end", main { quiet.session.active })
        waitUntil("silence end after the reply") { !quiet.session.active }
        assertTrue(SystemClock.uptimeMillis() - last >= timing.replyGapMs + timing.silenceMs)
    }

    @Test fun silenceEndsOnlyWithoutRunningHandOff() {
        val rig = Rig(TIMING.copy(silenceMs = 400))
        rig.host.running = true
        rig.started()
        SystemClock.sleep(1_000)
        assertTrue("A running hand-off keeps the voice mode", main { rig.session.active })
        rig.host.running = false
        waitUntil("silence end") { !rig.session.active }
        assertEquals(listOf("ended:${text(R.string.live_voice_no_speech)}:false"), rig.ends())
    }

    /** Ruling R38: a hand-off that waits for the user holds off the silence end only until the hold after the last speech or output. */
    @Test fun handOffHoldsTheSilenceEndForALimitedTime() {
        val rig = Rig(TIMING.copy(silenceMs = 300, handOffHoldMs = 1_000))
        rig.host.running = true
        rig.started()
        val started = SystemClock.uptimeMillis()
        SystemClock.sleep(800)
        assertTrue("A running hand-off holds off the silence end", main { rig.session.active })
        waitUntil("silence end while the hand-off runs") { !rig.session.active }
        val elapsed = SystemClock.uptimeMillis() - started
        assertEquals(listOf("ended:${text(R.string.live_voice_no_speech)}:false"), rig.ends())
        assertTrue("Ended $elapsed ms after the start", elapsed >= 1_000)
    }

    @Test fun silentStreamIsNoReply() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            SystemClock.sleep(500)
            // The user's first words come while GPT-Live streams only silence.
            stream.loud = true
            waitUntil("user speaking") { rig.session.userSpeaking }
            SystemClock.sleep(200)
            stream.loud = false
            waitUntil("user stopped") { !rig.session.userSpeaking }
            SystemClock.sleep(1_200)
            assertEquals("Silence is no playback, so the user's voice is no barge-in", 0, rig.audio.flushes.get())
            assertEquals(emptyList<Int>(), rig.markers())
            assertEquals(LivePhase.LISTENING, main { rig.session.phase })
            assertEquals(0, rig.outputEnds())
        }
    }

    @Test fun replyWritesOnlyVoicedChunksAndEndsAfterItsLastVoicedChunk() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            SystemClock.sleep(300)
            // A reply with a 600 ms pause, as the live check heard between two sentences.
            stream.voiced(1, 3); stream.silent(6); stream.voiced(1, 3)
            waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
            stream.drain()
            waitUntil("output end") { rig.outputEnds() == 1 }
            waitUntil("listening") { rig.session.phase == LivePhase.LISTENING }
            // The device ran dry 300 ms into the pause, so its underrun played the pause, and no silence before or after it plays.
            val first = List(6) { 1_000 }
            assertEquals("Only voiced audio plays", first, rig.markers())
            stream.voiced(2, 2)
            stream.drain()
            waitUntil("second output end") { rig.outputEnds() == 2 }
            SystemClock.sleep(1_500)
            assertEquals("The silent stream ends no reply", 2, rig.outputEnds())
            assertEquals(LivePhase.LISTENING, main { rig.session.phase })
            assertEquals(first + listOf(2_000, 2_000), rig.markers())
        }
    }

    /** Ruling R26: the held pause is written only while the device still plays. */
    @Test fun heldPauseIsWrittenOnlyWhileTheDeviceStillPlays() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            // 600 ms of voice that arrives in 300 ms: the device runs dry 300 ms into the 600 ms pause.
            stream.voiced(1, 3); stream.silent(6); stream.voiced(1, 1)
            stream.drain()
            waitUntil("first output end") { rig.outputEnds() == 1 }
            assertEquals(List(4) { 1_000 }, rig.markers())
            // 1.6 s of voice that arrives in 800 ms: the device still plays when the pause ends.
            stream.voiced(2, 8); stream.silent(6); stream.voiced(2, 1)
            stream.drain()
            waitUntil("second output end") { rig.outputEnds() == 2 }
            assertEquals(List(4) { 1_000 } + List(8) { 2_000 } + List(6) { SILENT_SAMPLE.toInt() } + listOf(2_000), rig.markers())
        }
    }

    /** Ruling R27: the reply gap counts silent stream audio, so a late chunk does not split a reply. */
    @Test fun lateChunkAfterAPauseKeepsTheReply() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            // The first voiced chunk after a 600 ms pause comes 300 ms late, as network jitter can make it.
            stream.voiced(1, 3, CHUNK); stream.silent(6); stream.skip(3); stream.voiced(1, 3, CHUNK)
            stream.drain()
            waitUntil("output end") { rig.outputEnds() == 1 }
            SystemClock.sleep(1_000)
            assertEquals("One reply has one output end", 1, rig.outputEnds())
            // The same reply with a barge-in in its first part. GPT-Live streams on, and the session drops the rest of it.
            rig.audio.playbackActive = true
            stream.voiced(2, 8, CHUNK); stream.silent(6); stream.skip(3); stream.voiced(3, 3, CHUNK)
            waitUntil("second reply") { 2_000 in rig.markers() }
            stream.bargeIn()
            rig.audio.playbackActive = false
            stream.drain()
            waitUntil("second output end") { rig.outputEnds() == 2 }
            val markers = rig.markers()
            assertTrue("The rest of the interrupted reply stays dropped: $markers", 3_000 !in markers && markers.count { it == 2_000 } < 8)
        }
    }

    /** Ruling R27: when the stream stops, the reply ends replyGapMs after its last chunk of any kind. */
    @Test fun stalledStreamEndsTheReply() {
        val rig = Rig(STREAM).started()
        repeat(2) { rig.socket.emit(outputAudio(1, CHUNK)); SystemClock.sleep(100) }
        repeat(3) { rig.socket.emit(silentAudio()); SystemClock.sleep(100) }
        rig.socket.emit(silentAudio())
        val last = SystemClock.uptimeMillis()
        waitUntil("output end") { rig.outputEnds() == 1 }
        val elapsed = SystemClock.uptimeMillis() - last
        assertTrue("The output end came $elapsed ms after the last chunk", elapsed >= STREAM.replyGapMs - 50)
        SystemClock.sleep(1_000)
        assertEquals(1, rig.outputEnds())
    }

    /** Ruling R34: an open reply is playback for the barge-in check, also while the device runs dry in its pause. */
    @Test fun bargeInInADryPauseFlushesTheReply() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 5, CHUNK); stream.silent(7); stream.voiced(2, 5, CHUNK)
            // The device runs dry about 100 ms into the 700 ms pause, and the user starts to speak.
            waitUntil("dry pause") { rig.markers().count { it == 1_000 } == 5 && !rig.audio.playbackActive }
            stream.loud = true
            waitUntil("barge-in", 1_500) { rig.audio.pauses.get() == 1 }
            stream.loud = false
            waitUntil("user stopped") { !rig.session.userSpeaking }
            // The device was dry at the stop, and a held playback is no voice, so the turn did not start over Alphy's voice (R11 keeps the
            // device flag). The input transcript confirms the barge-in.
            rig.socket.emit(inputDelta("Стоп", 1_000, 1_100))
            waitUntil("flush") { rig.audio.flushes.get() == 1 }
            rig.socket.emit(outputDelta("Хорошо", 1_200, 1_400))
            stream.drain()
            waitUntil("turn") { rig.turns().isNotEmpty() }
            assertEquals(listOf("turn:Стоп:1000:1100:false"), rig.turns())
            assertTrue("The rest of the reply stays dropped: ${rig.markers()}", 2_000 !in rig.markers())
        }
    }

    /** Ruling R34: a short device gap inside a reply restarts no echo grace, so the user's voice still flushes the reply. */
    @Test fun bargeInSurvivesAShortDeviceGap() {
        val rig = Rig(STREAM).started()
        Stream(rig).use { stream ->
            rig.audio.playbackActive = true
            stream.voiced(1, 20, CHUNK)
            waitUntil("reply") { 1_000 in rig.markers() }
            // The detector learns the echo level in its 240 ms grace.
            SystemClock.sleep(300)
            stream.loud = true
            SystemClock.sleep(60)
            // A jitter gap of the device during the user's first words: about three capture blocks.
            rig.audio.playbackActive = false
            SystemClock.sleep(60)
            rig.audio.playbackActive = true
            waitUntil("barge-in", 1_500) { rig.audio.pauses.get() == 1 }
            stream.loud = false
        }
    }

    /** Ruling R34: the phase stays SPEAKING while the device runs dry in a pause of a reply, and returns to LISTENING at its end. */
    @Test fun phaseStaysSpeakingInADryPause() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 3, CHUNK); stream.silent(7); stream.voiced(1, 1, CHUNK)
            waitUntil("dry pause") { rig.markers().size == 3 && !rig.audio.playbackActive }
            repeat(3) {
                assertEquals(LivePhase.SPEAKING, main { rig.session.phase })
                SystemClock.sleep(100)
            }
            stream.drain()
            waitUntil("output end") { rig.outputEnds() == 1 }
            waitUntil("listening") { rig.session.phase == LivePhase.LISTENING }
        }
    }

    /** Ruling R35: a dry pause of an open reply keeps the learned echo level, so the echo after the pause is not the user's voice. */
    @Test fun echoAfterADryPauseIsNoBargeIn() {
        val rig = Rig(STREAM.copy(replyGapMs = 2_000), realTime = true).started()
        Stream(rig).use { stream ->
            stream.echo = 0.02
            // 1 s of voice arrives in 500 ms. The device then runs dry for about 1,100 ms of the 1,600 ms pause, and the reply stays open.
            stream.voiced(1, 5); stream.silent(16); stream.voiced(2, 5)
            waitUntil("dry pause", 3_000) { rig.markers().count { it == 1_000 } == 5 && !rig.audio.playbackActive }
            stream.drain()
            waitUntil("output end", 5_000) { rig.outputEnds() == 1 }
            assertEquals("The echo after the pause stopped the reply", 0, rig.audio.pauses.get())
            assertEquals("The echo after the pause flushed the reply", 0, rig.audio.flushes.get())
            assertEquals(5, rig.markers().count { it == 2_000 })
        }
    }

    /** Review m4: the user hears nothing of a dropped reply, so the phase leaves SPEAKING while the reply still streams. */
    @Test fun phaseLeavesSpeakingWhileADroppedReplyStreams() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 40)
            waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
            stream.bargeIn()
            waitUntil("listening", 1_000) { rig.session.phase == LivePhase.LISTENING }
            assertTrue("The dropped reply still streams", stream.streaming())
        }
    }

    @Test fun repliesPlayAfterABargeInAndAfterAway() {
        val rig = Rig(STREAM, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 15)
            waitUntil("speaking") { rig.session.phase == LivePhase.SPEAKING }
            stream.bargeIn()
            stream.drain()
            // GPT-Live answers after a pause longer than the reply gap.
            stream.silent(10); stream.voiced(2, 3)
            stream.drain()
            waitUntil("reply after the barge-in") { 2_000 in rig.markers() }
            stream.voiced(3, 15)
            waitUntil("third reply") { 3_000 in rig.markers() }
            main { rig.session.away(true) }
            main { rig.session.away(false) }
            stream.silent(10); stream.voiced(4, 3)
            stream.drain()
            waitUntil("reply after the return") { 4_000 in rig.markers() }
            assertEquals(2, rig.audio.flushes.get())
            val markers = rig.markers()
            assertTrue("The flushes dropped the rest of replies 1 and 3: $markers", markers.count { it == 1_000 } < 15 && markers.count { it == 3_000 } < 15)
        }
    }

    @Test fun silenceCountsFromTheLastVoicedChunkOfTheStream() {
        val timing = STREAM.copy(silenceMs = 1_500)
        val rig = Rig(timing, realTime = true).started()
        Stream(rig).use { stream ->
            stream.voiced(1, 2)
            stream.drain()
            val last = SystemClock.uptimeMillis()
            SystemClock.sleep(timing.silenceMs - 200)
            assertTrue("The mode waits silenceMs after the last voiced chunk", main { rig.session.active })
            waitUntil("silence end") { !rig.session.active }
            val elapsed = SystemClock.uptimeMillis() - last
            assertEquals(listOf("ended:${text(R.string.live_voice_no_speech)}:false"), rig.ends())
            // The count starts again at the output end, replyGapMs after the last voiced chunk (ruling R12).
            assertTrue("Ended $elapsed ms after the last voiced chunk", elapsed < timing.replyGapMs + timing.silenceMs + 1_000)
        }
    }

    @Test fun firstSpeechTimerOnlyForButtonStart() {
        val button = Rig(TIMING.copy(firstSpeechMs = 300)).started(firstSpeech = true)
        val plain = Rig(TIMING.copy(firstSpeechMs = 300)).started()
        val spoken = Rig(TIMING.copy(firstSpeechMs = 600)).started(firstSpeech = true)
        repeat(5) { spoken.audio.capture(quiet()) }
        repeat(10) { spoken.audio.capture(loud()) }
        waitUntil("speech") { spoken.session.userSpeaking }
        waitUntil("first speech end") { !button.session.active }
        assertEquals(listOf("ended:${text(R.string.live_voice_no_first_speech)}:false"), button.ends())
        SystemClock.sleep(900)
        assertTrue("Only a button start has the first speech timer", main { plain.session.active })
        assertTrue("Speech stops the first speech timer", main { spoken.session.active })
    }

    @Test fun delegationWaitsForTheRequestText() {
        val rig = Rig().started()
        rig.socket.emit(liveDelegation("d1", 3_000))
        rig.socket.emit(inputDelta("Поставь таймер", 1_000, 2_500))
        waitUntil("delegation") { rig.host.calls.size == 2 }
        assertEquals(listOf("turn:Поставь таймер:1000:2500:false", "delegation:d1:Поставь таймер"), rig.host.calls)
        // Without text in the wait, the host gets a blank request and answers it.
        rig.socket.emit(liveDelegation("d2", 5_000))
        waitUntil("blank delegation") { rig.host.calls.size == 3 }
        assertEquals("delegation:d2:", rig.host.calls.last())
    }

    @Test fun turnsEndAtOutputDelegationOrGap() {
        val rig = Rig(TIMING.copy(turnGapMs = 300)).started()
        rig.audio.playbackActive = true
        rig.socket.emit(inputDelta("Привет", 0, 800))
        main { }
        rig.audio.playbackActive = false
        rig.socket.emit(outputDelta("Привет!", 1_000, 1_600))
        // The next phrase arrives later after the playback than its own length.
        SystemClock.sleep(400)
        rig.socket.emit(inputDelta("Как", 2_000, 2_300))
        rig.socket.emit(inputDelta(" дела", 2_300, 2_600))
        waitUntil("gap turn") { rig.host.calls.size == 2 }
        // The answer after the gap starts the next request.
        rig.socket.emit(outputDelta("Хорошо.", 2_700, 2_900))
        // Shorter than the 400 ms sleep plus the 300 ms turn gap since the playback stopped. On the stamps, the request starts more
        // than 1,000 ms after «Как дела», so the answered small talk is a separate speech run (ruling R32).
        rig.socket.emit(inputDelta("Поставь таймер", 3_700, 4_100))
        rig.socket.emit(liveDelegation("d1", 4_600))
        waitUntil("delegation") { rig.host.calls.size == 4 }
        assertEquals(listOf("turn:Привет:0:800:true", "turn:Как дела:2000:2600:false", "turn:Поставь таймер:3700:4100:false",
            "delegation:d1:Поставь таймер"), rig.host.calls)
    }

    @Test fun commentaryAckAndOutputEndReachTheHost() {
        val rig = Rig().started()
        val id = main { rig.session.commentary("d1", "Ответ Alphy: готово.") }
        assertTrue(id.isNotBlank())
        val commentary = JSONObject(rig.socket.sent.last())
        assertEquals("session.commentary.append", commentary.getString("type"))
        assertEquals(id, commentary.getString("event_id"))
        assertEquals("d1", commentary.getString("delegation_id"))
        assertEquals("Ответ Alphy: готово.", commentary.getString("content"))
        rig.socket.emit("""{"type":"session.commentary.appended","client_event_id":"$id"}""")
        waitUntil("appended") { rig.host.calls.isNotEmpty() }
        rig.socket.emit(outputDelta("Готово", 4_000, 4_500))
        rig.socket.emit(outputAudio(1))
        rig.socket.emit(outputDelta(".", 4_500, 5_000))
        rig.socket.emit(outputAudio(2))
        waitUntil("output end") { rig.host.calls.size == 2 }
        SystemClock.sleep(700)
        assertEquals(listOf("appended:$id", "outputEnded:5000"), rig.host.calls)
        main { rig.session.thinking("Пользователь написал: привет.") }
        assertEquals("session.thinking.append", rig.socket.types().last())
    }

    /** Rulings R10 and R37: an error for an append, a mute, or an unmute of this session keeps the mode. */
    @Test fun rejectedAppendOrMuteKeepsTheMode() {
        val rig = Rig().started()
        val commentary = main { rig.session.commentary("d1", "Ответ Alphy: готово.") }
        main { rig.session.thinking("Пользователь написал: привет.") }
        val thinking = JSONObject(rig.socket.sent.last()).getString("event_id")
        main { rig.session.mute(true) }
        val mute = JSONObject(rig.socket.sent.last()).getString("event_id")
        main { rig.session.mute(false) }
        val unmute = JSONObject(rig.socket.sent.last()).getString("event_id")
        for (id in listOf(commentary, thinking, mute, unmute)) rig.socket.emit(failure(id))
        main { }
        assertTrue("A rejected append, mute, or unmute keeps the voice mode", main { rig.session.active })
        assertEquals("", main { rig.session.status })
        assertFalse("session.close" in rig.socket.types())
        assertTrue(rig.host.calls.isEmpty())
        // An error for an id that is not an append of this session is a session error.
        rig.socket.emit(failure("event_unknown"))
        waitUntil("unknown id end") { !rig.session.active }
        assertEquals(listOf("ended:${text(R.string.live_voice_failed)}:false"), rig.ends())
        assertTrue("session.close" in rig.socket.types())
    }

    /** Review m9: the history is read before the socket connects, so a failed read leaves no open socket. */
    @Test fun historyFailureOpensNoSocket() {
        val rig = Rig()
        rig.host.historyFails = true
        rig.start()
        waitUntil("start failure") { !rig.session.active }
        assertEquals(listOf("ended:${text(R.string.live_voice_failed)}:false"), rig.ends())
        assertFalse("The socket must not connect", rig.socket.connected)
    }

    @Test fun sessionRunsOverTheRealTransport() {
        val received = LinkedBlockingQueue<String>()
        MockWebServer().use { server ->
            server.enqueue(MockResponse.Builder().webSocketUpgrade(object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val type = JSONObject(text).getString("type")
                    received += type
                    if (type == "session.start") webSocket.send(LIVE_STARTED)
                }
                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) { webSocket.close(1000, null) }
            }).build())
            server.start()
            val rig = Rig(transport = OkHttpLiveTransport(), endpoints = Endpoints { server.url("/").toString().trimEnd('/') })
            rig.start()
            assertEquals("session.start", received.poll(5, TimeUnit.SECONDS))
            waitUntil("session.started") { rig.session.phase == LivePhase.LISTENING }
            rig.audio.capture(quiet())
            assertEquals("session.input_audio.append", received.poll(5, TimeUnit.SECONDS))
            main { rig.session.stop() }
            assertEquals("session.close", received.poll(5, TimeUnit.SECONDS))
            assertEquals(1, rig.audio.closes.get())
            SystemClock.sleep(300)
            assertEquals(listOf("ended::false"), rig.host.calls)
        }
    }

    @Test fun stopSendsCloseAndReleasesAudio() {
        val rig = Rig().started()
        main { rig.session.stop() }
        assertEquals("session.close", rig.socket.types().last())
        assertEquals(1, rig.socket.closes.get())
        assertEquals(1, rig.audio.closes.get())
        assertEquals(listOf("ended::false"), rig.host.calls)
        assertFalse(main { rig.session.active })
        assertEquals(LivePhase.IDLE, main { rig.session.phase })
        // A second stop and late calls release and send nothing.
        val sent = rig.socket.sent.size
        main { rig.session.stop(); rig.session.commentary("d1", "Поздний ответ"); rig.session.thinking("Поздно"); rig.session.mute(true) }
        rig.socket.closeRemote()
        main { }
        assertEquals(sent, rig.socket.sent.size)
        assertEquals(1, rig.socket.closes.get())
        assertEquals(1, rig.audio.closes.get())
        assertEquals(1, rig.host.calls.size)
    }

    private companion object {
        val OPENAI = AiAccount(AiProvider.OPENAI, "alpha-test-only")
        val LOOPBACK = Endpoints { "http://127.0.0.1:4000" }
        val TIMING = LiveTiming(startedMs = 5_000, silenceMs = 30_000, firstSpeechMs = 30_000, requestWaitMs = 400, turnGapMs = 30_000,
            replyGapMs = 300)
        /** The reply gap of ruling R27, pinned here: 600 ms of silent audio in a reply must not end it. */
        val STREAM = TIMING.copy(replyGapMs = 800)
        /** 600 ms and 100 ms of voiced audio in one chunk, and the times of the sync rule (LiveVoiceSession). */
        const val VOICED_600 = LIVE_RATE * 6 / 10
        const val CHUNK_100 = LIVE_RATE / 10
        const val ONSET_FALLBACK_MS = 450L
        const val ONSET_WAIT_MS = 1_500L
        const val SECOND = "Второе предложение."
        /** 200 ms of audio in each voiced chunk of [Stream]. */
        const val REPLY_SAMPLES = LIVE_RATE / 5
        /** 100 ms of audio: the chunk of the GPT-Live output stream. */
        const val CHUNK = LIVE_RATE / 10

        fun closed(reason: String) = JSONObject().put("type", "session.closed").put("reason", reason).toString()
        fun failure(eventId: String) = JSONObject().put("type", "error")
            .put("error", JSONObject().put("message", "Rejected append").put("event_id", eventId)).toString()
    }
}
