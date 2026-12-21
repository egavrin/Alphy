package com.alpha.assistant.ui

import android.Manifest
import android.os.SystemClock
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.GigaamModel
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.ModelParts
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSession
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.WavFeeder
import com.alpha.assistant.voice.pacedMicrophone
import com.alpha.assistant.voice.wavSamples
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import kotlin.math.roundToInt

/**
 * The voice mode on the phone (split voice design, sections 2 to 7 and 9; plan stage 1, T2 to T4, T6, T9, T10): the real shell and bridge,
 * scripted audio, a scripted phrase end, recognizer, and voice, and a scripted chat provider. No test reaches a paid service.
 */
class PhoneVoiceWorkflowTest {
    private val fixture = ShellFixture("phone-voice")
    private val robot = ShellRobot("phone-voice")
    private val audio = phoneAudio()
    private val provider = ReplyProvider()
    private val decisions = ScriptedDecisions()
    private val log = ArrayList<String>()

    @Before fun clean() {
        LiveVoiceBridge.classifierOffForApp = false
        robot.shell("logcat -c")
    }
    @After fun remove() = fixture.remove()

    private fun install(parts: ScriptedParts, timing: PhoneTiming = PhoneTiming(followMs = 2_000, listenMs = 2_000), voice: VoiceFactory? = null,
        setup: PhoneVoiceSetup = phoneSetup(audio, parts, decisions, timing)) =
        fixture.install(chat = provider, phoneVoice = setup, voice = voice)

    private fun phone(parts: ScriptedParts, test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) = fixture.launch().use { scenario ->
        val model = checkNotNull(fixture.model)
        robot.startPhone(scenario, model, audio)
        test(scenario, model)
        // The listening in the app takes the same scripted parts after the end, so it goes off first.
        scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
        robot.waitUntil { parts.closes.get() == parts.opens.get() }
    }

    private fun note(line: String) { log += "${SystemClock.uptimeMillis()} $line" }

    /** The lines of the log tag of the voice since the start of the test: numbers only (E12). */
    private fun voiceLog(): List<String> = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { "AlphyVoice" in it }

    /** T10 and E15: one script of two turns gives the same chat and the same spoken text on GPT-Live and on the engine on the phone. */
    @Test fun oneScriptOnBothEngines() {
        val script = listOf("Какая погода?", "А завтра?")
        val live = scriptOn(VoiceEngineKind.GPT_LIVE, script)
        val phone = scriptOn(VoiceEngineKind.PHONE, script)
        phoneRecord("one-script-both-engines", listOf("Script: $script", "GPT-Live: $live", "Phone: $phone",
            "Expected: equal outcomes. Observed: ${if (live == phone) "equal" else "different"}"))
        assertEquals(live, phone)
    }

    /** The chat messages and the spoken text of [script] on [kind]. The engine on the phone never opens the GPT-Live socket. */
    private fun scriptOn(kind: VoiceEngineKind, script: List<String>): List<String> {
        val shell = ShellFixture("phone-script")
        val shellRobot = ShellRobot("phone-script")
        val socket = FakeLiveTransport()
        val parts = ScriptedParts()
        val replies = ReplyProvider { "Ответ на вопрос ${it.trimEnd('?')}." }
        try {
            shell.install(chat = replies, liveVoice = shell.liveVoice(socket, FakeLiveAudio()), phoneVoice = phoneSetup(audio, parts))
            return shell.launch().use { scenario ->
                val model = checkNotNull(shell.model)
                val spoken = ArrayList<String>()
                if (kind == VoiceEngineKind.GPT_LIVE) {
                    shellRobot.waitUntil { !model.loading }
                    scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
                    shellRobot.waitUntil { socket.connected }
                    socket.emit(LIVE_STARTED)
                    shellRobot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
                    script.forEachIndexed { i, said ->
                        socket.say(said, "d$i", 100L + i * 3_000)
                        shellRobot.waitUntil { socket.commentary().size == i + 1 }
                    }
                    spoken += socket.commentary().map { it.second.removePrefix(MARK) }
                } else {
                    shellRobot.startPhone(scenario, model, audio)
                    script.forEachIndexed { i, said ->
                        // The first turn needs the name, and the next one comes in the follow time of the answer (E14).
                        audio.say(parts, if (i == 0) "Алфи, ${said.lowercase()}" else said)
                        shellRobot.waitUntil { parts.spoken.size == i + 1 }
                        shellRobot.waitUntil { model.phone.state == TalkState.FOLLOW }
                        SystemClock.sleep(AFTER_REPLY_MS)
                    }
                    spoken += parts.spoken
                    assertFalse("The engine on the phone opened the GPT-Live socket", socket.connected)
                    assertTrue(socket.sent.isEmpty())
                }
                val messages = model.snapshot.selected?.messages.orEmpty().map { "${it.role}: ${it.text}" }
                scenario.onActivity { model.endLiveVoice() }
                messages + spoken.map { "spoken: $it" }
            }
        } finally { shell.remove() }
    }

    /** E4, E5, E10, E14: the name gate, the name alone, the follow time, and the way «Всегда»; each phrase gets one call of the decisions. */
    @Test fun nameGateFollowTimeAndAlways() {
        val parts = ScriptedParts()
        install(parts)
        phone(parts) { scenario, model ->
            // A start by the button listens at once: the first phrase needs no name.
            robot.waitUntil { model.phone.state == TalkState.LISTEN }
            audio.say(parts, "Сколько времени?")
            robot.waitUntil { provider.asked == listOf("Сколько времени?") }
            note("start by hand: a phrase with no name is a turn")
            robot.waitUntil { model.phone.state == TalkState.FOLLOW }
            robot.waitUntil { model.phone.state == TalkState.WAIT_NAME }
            assertEquals(LivePhase.WAITING, model.liveVoice.phase)
            audio.say(parts, "Какая погода?")
            robot.waitUntil { parts.heard.isEmpty() }
            SystemClock.sleep(500)
            assertEquals("A phrase with no name started a turn", 1, provider.asked.size)
            note("no name in WAIT_NAME: no turn")
            audio.say(parts, "Альфа.")
            robot.waitUntil { model.phone.state == TalkState.LISTEN }
            audio.say(parts, "Какая погода?")
            robot.waitUntil { provider.asked == listOf("Сколько времени?", "Какая погода?") }
            note("name alone (the form «Альфа»), then a phrase: one turn")
            robot.waitUntil { model.phone.state == TalkState.FOLLOW }
            SystemClock.sleep(AFTER_REPLY_MS)
            audio.say(parts, "А завтра?")
            robot.waitUntil { provider.asked.size == 3 }
            note("phrase in the follow time: one turn")
            robot.waitUntil { model.phone.state == TalkState.FOLLOW }
            val followAt = SystemClock.uptimeMillis()
            robot.waitUntil { model.phone.state == TalkState.WAIT_NAME }
            note("follow time ended after ${SystemClock.uptimeMillis() - followAt} ms (set 2000 ms)")
            audio.say(parts, "А послезавтра?")
            robot.waitUntil { parts.heard.isEmpty() }
            SystemClock.sleep(500)
            assertEquals(3, provider.asked.size)
            scenario.onActivity { model.voice.settings.listenWay = ListenWay.ALWAYS }
            audio.say(parts, "Алфи.")
            robot.waitUntil { model.phone.state == TalkState.LISTEN }
            SystemClock.sleep(2_500)
            assertEquals("«Всегда» keeps recognition open", TalkState.LISTEN, model.phone.state)
            audio.say(parts, "А послезавтра?")
            robot.waitUntil { provider.asked.size == 4 }
            note("ALWAYS: a phrase with no name after the follow time: one turn")
            assertEquals(provider.asked, decisions.asked.map { it.words })
        }
        phoneRecord("name-gate-follow-always", log + "Turns: ${provider.asked}" + voiceLog())
    }

    /** T3 and E8: other speech during a reply, and a stop word that is a word of the sentence that sounds, do not stop the reply. */
    @Test fun otherSpeechAndOwnWordsKeepTheReply() {
        val parts = ScriptedParts(sentenceMs = 1_500)
        provider.reply = { "Первая фраза ответа. Тише едешь, дальше будешь. Третья фраза ответа." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Алфи, расскажи пословицу.")
            robot.waitUntil { model.liveVoice.speech.startsWith("Первая") }
            audio.say(parts, "Мама, где мои ключи?")
            robot.waitUntil { "Тише" in model.phone.speech }
            audio.say(parts, "Тише.")
            robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW }
            assertEquals(listOf("Первая фраза ответа.", "Тише едешь, дальше будешь.", "Третья фраза ответа."), parts.spoken.toList())
            assertEquals(1, provider.asked.size)
        }
        val stops = voiceLog().filter { "stop cause" in it }
        phoneRecord("other-speech-keeps-reply", listOf("Spoken: ${parts.spoken}", "Turns: ${provider.asked}", "Stop lines: $stops"))
        assertTrue(stops.isEmpty())
    }

    /** T4, E8, E9, E12: a stop word, «Продолжай», the name with a new question, and a tap stop; the log has numbers only. */
    @Test fun stopWordContinueNameAndTap() {
        val parts = ScriptedParts(sentenceMs = 1_500)
        provider.reply = { if (it.startsWith("А сколько")) "Сейчас день. Солнце высоко. Птицы поют." else "Первая фраза. Вторая фраза. Третья фраза." }
        install(parts)
        phone(parts) { scenario, model ->
            audio.say(parts, "Алфи, расскажи что-нибудь.")
            robot.waitUntil { model.liveVoice.speech.startsWith("Первая") }
            val stopAt = SystemClock.uptimeMillis()
            audio.say(parts, "Стоп!")
            robot.waitUntil { model.phone.state == TalkState.STOPPED }
            note("stop word: STOPPED after ${SystemClock.uptimeMillis() - stopAt} ms")
            assertTrue(model.liveVoice.speaksNow)
            assertTrue(audio.flushes.get() > 0)
            SystemClock.sleep(AFTER_REPLY_MS)
            audio.say(parts, "Продолжай.")
            robot.waitUntil { parts.spoken.count { it == "Первая фраза." } == 2 }
            note("continue: the cut sentence again from its start")
            robot.waitUntil { model.phone.speech.startsWith("Первая") && model.phone.state == TalkState.SPEAK }
            audio.say(parts, "Алфи, а сколько времени?")
            robot.waitUntil { provider.asked.size == 2 }
            assertEquals("А сколько времени?", provider.asked.last())
            robot.waitUntil { model.phone.speech.startsWith("Сейчас день") }
            note("name: the reply stopped and the words after the name are the next turn")
            robot.tapStatus(scenario)
            robot.waitUntil { model.phone.state == TalkState.STOPPED }
            note("tap: STOPPED")
            assertTrue(model.liveVoice.phase != LivePhase.SPEAKING)
        }
        val lines = voiceLog()
        val causes = lines.mapNotNull { Regex("stop cause=(\\w+)").find(it)?.groupValues?.get(1) }
        phoneRecord("stop-continue-name-tap", log + "Spoken: ${parts.spoken}" + lines)
        assertEquals(listOf("word", "name", "tap"), causes)
        assertTrue("A log line holds words", lines.none { line -> line.substringAfter("AlphyVoice").any { it in 'а'..'я' || it in 'А'..'Я' } })
    }

    /**
     * The stop phrases of the owner's list (2026-12-03): «Минутку» is no stop, «Одну секунду» stops the reply, and the name with only a stop
     * phrase is no question.
     */
    @Test fun stopPhraseStopsAndIsNoQuestion() {
        val parts = ScriptedParts(sentenceMs = 1_500)
        provider.reply = { "Первая фраза. Вторая фраза. Третья фраза." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Алфи, расскажи что-нибудь.")
            robot.waitUntil { model.liveVoice.speech.startsWith("Первая") }
            audio.say(parts, "Минутку.")
            SystemClock.sleep(300)
            assertEquals(TalkState.SPEAK, model.phone.state)
            audio.say(parts, "Одну секунду.")
            robot.waitUntil { model.phone.state == TalkState.STOPPED }
            note("stop phrase: STOPPED")
            SystemClock.sleep(AFTER_REPLY_MS)
            audio.say(parts, "Алфи, одну секундочку.")
            SystemClock.sleep(1_000)
            assertEquals(listOf("Расскажи что-нибудь."), provider.asked.toList())
        }
        phoneRecord("stop-phrase", log + "Turns: ${provider.asked}" + "Spoken: ${parts.spoken}")
    }

    /** E8: the name with a new question while the first one still waits for its answer: the late answer of the first one is not spoken. */
    @Test fun aNewQuestionDropsTheLateAnswer() {
        val parts = ScriptedParts()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        provider.hold = { if (it.startsWith("Первый")) gate else null }
        provider.reply = { "Ответ: ${it.trimEnd('?')}." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Алфи, первый вопрос?")
            robot.waitUntil { provider.asked.size == 1 && model.phone.state == TalkState.THINK }
            audio.say(parts, "Алфи, второй вопрос?")
            robot.waitUntil { model.messages().count { it.role == "user" } == 2 }
            // The chat sends the second request after the answer of the first one.
            gate.complete(Unit)
            robot.waitUntil(15_000) { provider.asked.size == 2 && parts.spoken.isNotEmpty() && model.phone.state == TalkState.FOLLOW }
            assertEquals(listOf("Ответ: Второй вопрос."), parts.spoken.toList())
        }
        phoneRecord("new-question-drops-late-answer", listOf("Turns: ${provider.asked}", "Spoken: ${parts.spoken}"))
    }

    private fun ShellViewModel.messages() = snapshot.selected?.messages.orEmpty()

    /** Own speech (iv): a stop word of the sentence before the one that sounds is a word of the reply, so it does not stop the reply. */
    @Test fun aStopWordOfAnEarlierSentenceKeepsTheReply() {
        val parts = ScriptedParts(sentenceMs = 1_500)
        provider.reply = { "Скажи стоп, если устанешь. Вторая фраза ответа. Третья фраза ответа." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Алфи, расскажи что-нибудь.")
            robot.waitUntil { model.phone.speech.contains("Вторая") }
            audio.say(parts, "Стоп.")
            robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW }
            assertEquals(3, parts.spoken.size)
        }
        val stops = voiceLog().filter { "stop cause" in it }
        phoneRecord("own-stop-word-earlier-sentence", listOf("Spoken: ${parts.spoken}", "Stop lines: $stops"))
        assertTrue(stops.isEmpty())
    }

    /**
     * The voice mode with real ears ([EarsParts]) and the recordings in real time: the first turn «Алфи, что едят киты?» gets the reply
     * [OWN_TEXT], one sentence of [sentenceMs] of scripted voice. [test] gets the feeder of the microphone.
     */
    private fun echo(name: String, sentenceMs: Int = 3_000, test: (ShellViewModel, WavFeeder, EarsParts) -> Unit) {
        val voice = ScriptedParts(sentenceMs = sentenceMs)
        val ears = EarsParts(fixture.context, voice)
        provider.reply = { if (it.contains("киты", ignoreCase = true)) OWN_TEXT else "Ответ." }
        install(voice, setup = PhoneVoiceSetup({ audio }, { ears }, decisions, PhoneTiming()))
        phone(voice) { _, model ->
            val feeder = WavFeeder(audio)
            feeder.start()
            try {
                feeder.say(asset("keyword/test-pos-6-xenia.wav"))
                robot.waitUntil(30_000) { provider.asked.size == 1 }
                test(model, feeder, ears)
            } finally { feeder.stop() }
        }
        val lines = voiceLog()
        phoneRecord(name, log + "Recognized: ${ears.recognized}" + "Turns: ${provider.asked}" + "Spoken: ${voice.spoken}" + lines)
        assertTrue("Own speech stopped the reply", lines.none { "stop cause" in it })
    }

    private fun asset(path: String) = wavSamples(robot.instrumentation.context.assets.open(path).use { it.readBytes() })

    /** Own speech (i): the recording of Alphy's own sentence starts before the end of the reply and ends after it: no turn, no stop. */
    @Test fun ownSentenceAcrossTheEndIsNoTurn() = echo("own-sentence-across-the-end") { model, feeder, ears ->
        robot.waitUntil(15_000) { model.phone.speech.isNotEmpty() }
        SystemClock.sleep(1_500)
        note("own recording starts 1500 ms into the 3000 ms sentence")
        feeder.say(asset(OWN_WAV))
        robot.waitUntil(30_000) { ears.recognized.size >= 2 && feeder.idle }
        SystemClock.sleep(1_500)
        assertEquals(1, provider.asked.size)
    }

    /** Own speech (ii): the same recording 1 s after the end of the reply is dropped as own words. */
    @Test fun ownSentenceAfterTheEndIsDropped() = echo("own-sentence-after-the-end") { model, feeder, ears ->
        robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW }
        SystemClock.sleep(1_000)
        note("own recording starts 1000 ms after the end of the reply")
        feeder.say(asset(OWN_WAV))
        robot.waitUntil(30_000) { ears.recognized.size >= 2 && feeder.idle }
        SystemClock.sleep(1_500)
        assertEquals(1, provider.asked.size)
    }

    /** Own speech (iii): a follow phrase of other words 1 s after the end of the reply is a turn. */
    @Test fun otherWordsAfterTheEndAreATurn() = echo("other-words-after-the-end") { model, feeder, _ ->
        robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW }
        SystemClock.sleep(1_000)
        note("other recording starts 1000 ms after the end of the reply")
        feeder.say(asset("voice/explain-atom.wav"))
        robot.waitUntil(30_000) { provider.asked.size == 2 }
        assertTrue(provider.asked.last().contains("атом", ignoreCase = true))
    }

    /**
     * Alpha 51, R4: the voice makes the wait phrases ahead. A reply with no sound 1500 ms after the phrase end gets one phrase of the first
     * set, and 6 s later one phrase of the second set, never a third. A running web search gives the phrase of the search. The first set
     * goes in turn, so two turns in a row get two other phrases. No wait phrase goes into the chat or the speech line.
     */
    @Test fun aSlowReplyGetsWaitPhrasesThenTheReply() {
        val parts = ScriptedParts()
        val gates = HashMap<String, kotlinx.coroutines.CompletableDeferred<Unit>>()
        provider.hold = { text -> synchronized(gates) { gates.getOrPut(text) { kotlinx.coroutines.CompletableDeferred() } } }
        provider.searching = { it.contains("курс") }
        provider.reply = { "Ответ готов." }
        install(parts, timing = PhoneTiming(followMs = 4_000, listenMs = 4_000))
        val times = ArrayList<Long>()
        phone(parts) { _, model ->
            robot.waitUntil(20_000) { parts.made.toSet() == WAIT_PHRASES.toSet() }
            note("made ahead: ${parts.made}")
            fun turn(text: String, phrases: Int, holdMs: Long) {
                val before = audio.waitPhrases().size
                audio.say(parts, text)
                val endAt = SystemClock.uptimeMillis()
                repeat(phrases) { index ->
                    robot.waitUntil(10_000) { audio.waitPhrases().size == before + index + 1 }
                    times += SystemClock.uptimeMillis() - endAt
                    assertFalse(model.phone.speech, WAIT_PHRASES.any { it.trimEnd('.') in model.phone.speech })
                }
                SystemClock.sleep(holdMs)
                assertEquals("Wait phrases of «$text»", before + phrases, audio.waitPhrases().size)
                synchronized(gates) { gates.getValue(text) }.complete(Unit)
                robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW && parts.spoken.size == provider.asked.size }
                SystemClock.sleep(AFTER_REPLY_MS)
            }
            turn("Сколько звёзд на небе?", 2, 7_000)
            turn("Найди курс доллара.", 1, 500)
            turn("А сколько планет?", 1, 500)
        }
        val said = audio.waitPhrases()
        phoneRecord("wait-phrases", log + "Wait phrases: $said" + "Times from the phrase end: $times" + "Spoken: ${parts.spoken}" + voiceLog())
        assertEquals(4, said.size)
        assertTrue(said.toString(), said[0] in WAIT_FIRST && said[1] in WAIT_SECOND && said[2] == WAIT_SEARCH && said[3] in WAIT_FIRST)
        assertTrue(said.toString(), said[3] != said[0])
        assertTrue(times.toString(), times[0] in 1_100L..2_300L && times[1] in 6_900L..8_300L)
        assertEquals(List(3) { "Ответ готов." }, parts.spoken.toList())
        val texts = model().messages().map { it.text }
        assertTrue(texts.toString(), texts.none { text -> WAIT_PHRASES.any { it.trimEnd('.') in text } })
    }

    /**
     * Alpha 52, L2 (live check: «Секунду.» before the question for the city, then «Сейчас посмотрю.» and «Ищу в интернете.» after the city):
     * a turn that answers a question of Alphy (a clarify) continues its request, so the two turns get at most two wait phrases together. The
     * turn after it is a new request and gets its own phrases.
     */
    @Test fun anAnswerToAQuestionSharesTheWaitPhrasesOfItsRequest() {
        val parts = ScriptedParts()
        val gates = HashMap<String, kotlinx.coroutines.CompletableDeferred<Unit>>()
        provider.hold = { text -> synchronized(gates) { gates.getOrPut(text) { kotlinx.coroutines.CompletableDeferred() } } }
        provider.kind = { if (it == WEATHER) "clarify" else "answer" }
        provider.reply = { if (it == WEATHER) "Назови город." else "Ответ готов." }
        install(parts, timing = PhoneTiming(followMs = 4_000, listenMs = 4_000))
        val counts = ArrayList<Int>()
        phone(parts) { _, model ->
            robot.waitUntil(20_000) { parts.made.toSet() == WAIT_PHRASES.toSet() }
            fun turn(text: String, holdMs: Long) {
                val before = audio.waitPhrases().size
                audio.say(parts, text)
                SystemClock.sleep(holdMs)
                synchronized(gates) { gates.getOrPut(text) { kotlinx.coroutines.CompletableDeferred() } }.complete(Unit)
                robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW && parts.spoken.size == provider.asked.size }
                counts += audio.waitPhrases().size - before
                SystemClock.sleep(AFTER_REPLY_MS)
            }
            turn(WEATHER, 2_800)
            turn("Казань.", 9_000)
            turn("Сколько звёзд на небе?", 2_800)
        }
        phoneRecord("wait-phrases-of-a-request", log + "Wait phrases by turn: $counts" + "Wait phrases: ${audio.waitPhrases()}" + voiceLog())
        assertEquals(listOf(1, 1, 1), counts)
    }

    private fun model() = checkNotNull(fixture.model)

    /** Alpha 51, R4: a fast reply (under 1500 ms) gets no wait phrase. */
    @Test fun aFastReplyGetsNoWaitPhrase() {
        val parts = ScriptedParts()
        provider.reply = { "Сейчас десять часов." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Сколько времени?")
            robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW }
            SystemClock.sleep(2_000)
        }
        phoneRecord("no-wait-phrase", listOf("Wait phrases: ${audio.waitPhrases()}", "Spoken: ${parts.spoken}"))
        assertEquals(emptyList<String>(), audio.waitPhrases())
        assertEquals(listOf("Сейчас десять часов."), parts.spoken.toList())
    }

    /** Alpha 51, R4: a stop word while a wait phrase sounds stops it, and no later wait phrase comes. */
    @Test fun aStopWordStopsTheWaitPhrase() {
        val parts = ScriptedParts()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        provider.hold = { gate }
        provider.reply = { "Ответ готов." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Сколько звёзд на небе?")
            robot.waitUntil(10_000) { audio.waitPhrases().size == 1 }
            val flushes = audio.flushes.get()
            audio.say(parts, "Стоп.")
            robot.waitUntil(5_000) { model.phone.state == TalkState.STOPPED }
            assertTrue(audio.flushes.get() > flushes)
            SystemClock.sleep(7_000)
            assertEquals(1, audio.waitPhrases().size)
            gate.complete(Unit)
        }
        phoneRecord("stop-wait-phrase", log + "Wait phrases: ${audio.waitPhrases()}" + voiceLog())
    }

    /**
     * Alpha 51, R4 and R2: a wait phrase is own speech. Its echo in the microphone, which starts while it sounds, is no turn, also when the
     * reply that came meanwhile has no sentence that the voice can say, so the engine already listens.
     */
    @Test fun theEchoOfAWaitPhraseIsNoTurn() {
        val parts = ScriptedParts().apply { modelText = true }
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        provider.hold = { gate }
        provider.reply = { "It is sunny." }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Какая погода?")
            robot.waitUntil(10_000) { audio.waitPhrases().size == 1 }
            gate.complete(Unit)
            robot.waitUntil(1_500) { model.phone.state == TalkState.FOLLOW }
            audio.say(parts, audio.waitPhrases().single())
            robot.waitUntil { parts.heard.isEmpty() }
            SystemClock.sleep(1_500)
            assertEquals(listOf("Какая погода?"), provider.asked.toList())
        }
        phoneRecord("wait-phrase-echo", log + "Turns: ${provider.asked}" + voiceLog())
    }

    /**
     * Alpha 51, R2 (scenario test of 2026-12-03, fault 4): a reply with no sentence that the Silero voice can say. The engine leaves THINK
     * within 2 s, the chat keeps the text, the strip says that the phone voice speaks only Russian, and the status is not «Alphy говорит».
     */
    @Test fun anEnglishReplyLeavesThinkAtOnce() {
        val parts = ScriptedParts().apply { modelText = true }
        provider.reply = { "The weather is fine today. It is sunny." }
        install(parts)
        var leftMs = -1L
        phone(parts) { scenario, model ->
            audio.say(parts, "What is the weather?")
            robot.waitUntil(15_000) { model.messages().lastOrNull()?.let { it.role == "assistant" && it.status == "complete" } == true }
            val doneAt = SystemClock.uptimeMillis()
            robot.waitUntil(2_000) { model.phone.state != TalkState.THINK }
            leftMs = SystemClock.uptimeMillis() - doneAt
            assertEquals("The weather is fine today. It is sunny.", model.messages().last().text)
            robot.waitUntil(5_000) { robot.composedText(scenario, robot.text(R.string.live_voice_phone_only_russian)) }
            assertFalse(robot.composedText(scenario, robot.text(R.string.live_voice_speaking)))
            // Alpha 51, F7: the person sees the text of the reply in the caption line beside the note.
            assertEquals("The weather is fine today. It is sunny.", model.phone.speech)
            robot.awaitFrames(20)
            robot.saveScreen(File(fixture.context.getExternalFilesDir(null), "split-voice-engine/only-russian.png"))
        }
        phoneRecord("english-reply", listOf("Left THINK ${leftMs} ms after the reply", "Spoken: ${parts.spoken}"))
        assertTrue(parts.spoken.isEmpty())
    }

    /**
     * Alpha 51, F7: in a reply of two languages, the voice says only the Russian sentences, and the caption line keeps each sentence in its
     * order, also the sentence with no Russian.
     */
    @Test fun aMixedReplyKeepsEachSentenceInTheCaption() {
        val parts = ScriptedParts().apply { modelText = true }
        provider.reply = { MIXED }
        install(parts)
        phone(parts) { _, model ->
            audio.say(parts, "Как будет кот по-английски?")
            robot.waitUntil(15_000) { parts.spoken.size == 2 && model.phone.state == TalkState.FOLLOW }
            assertEquals(MIXED, model.phone.speech)
        }
        phoneRecord("mixed-reply", listOf("Spoken: ${parts.spoken}"))
        assertEquals(2, parts.spoken.size)
        assertTrue(parts.spoken.toString(), parts.spoken.none { "cat" in it })
    }

    /**
     * Alpha 51, F4 (live check of 2026-12-03: «Ищу в интернете» 0 times in 5 searched turns): a web search that starts between the two
     * check times gives the phrase of the search at its start, when the first phrase ended at least 1500 ms before. The limit of two stays.
     */
    @Test fun theSearchPhraseComesWhenTheSearchStarts() {
        val parts = ScriptedParts()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        provider.hold = { gate }
        provider.searching = { true }
        provider.searchAfterMs = SEARCH_AFTER_MS
        provider.reply = { "Ответ готов." }
        install(parts)
        val times = ArrayList<Long>()
        phone(parts) { _, model ->
            robot.waitUntil(20_000) { parts.made.toSet() == WAIT_PHRASES.toSet() }
            audio.say(parts, "Найди курс доллара.")
            val endAt = SystemClock.uptimeMillis()
            robot.waitUntil(10_000) { audio.waitPhrases().size == 1 }
            times += SystemClock.uptimeMillis() - endAt
            robot.waitUntil(10_000) { audio.waitPhrases().size == 2 }
            times += SystemClock.uptimeMillis() - endAt
            // Past the second check time (7.5 s): no third phrase.
            SystemClock.sleep(3_000)
            assertEquals(2, audio.waitPhrases().size)
            gate.complete(Unit)
            robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW && parts.spoken.isNotEmpty() }
        }
        val said = audio.waitPhrases()
        phoneRecord("search-phrase", listOf("Wait phrases: $said", "Times from the phrase end: $times") + voiceLog())
        assertTrue(said.toString(), said[0] in WAIT_FIRST && said[1] == WAIT_SEARCH)
        assertTrue(times.toString(), times[1] in SEARCH_AFTER_MS..SEARCH_AFTER_MS + 1_500)
    }

    /**
     * Alpha 52, K4 (live check: «Ищу в интернете» in 1 of 7 searched turns): a search that starts while the first phrase sounds and ends
     * 0.5 s later gets no second phrase. The reply comes before the search runs [SEARCH_HOLD_MS] more.
     */
    @Test fun aShortSearchDuringTheFirstPhraseGetsNoSecondPhrase() {
        val said = searchDuringTheFirstPhrase("short-search", gateAtMs = 2_600)
        assertEquals(said.toString(), 1, said.size)
    }

    /** Alpha 52, K4: a search that starts while the first phrase sounds and runs on gets «Ищу в интернете» as phrase 2, [SEARCH_HOLD_MS] after its start. */
    @Test fun aLongSearchDuringTheFirstPhraseGetsTheSearchPhraseSecond() {
        val times = ArrayList<Long>()
        val said = searchDuringTheFirstPhrase("long-search", gateAtMs = 8_000, times)
        assertTrue(said.toString(), said.size == 2 && said[0] in WAIT_FIRST && said[1] == WAIT_SEARCH)
        assertTrue(times.toString(), times[1] in EARLY_SEARCH_MS + SEARCH_HOLD_MS..EARLY_SEARCH_MS + SEARCH_HOLD_MS + 600)
    }

    /**
     * A turn whose search starts [EARLY_SEARCH_MS] after the routing call, while the first phrase sounds, and whose reply comes [gateAtMs] after
     * the phrase end. Gives the wait phrases, and fills [times] with the arrival of each phrase after the phrase end.
     */
    private fun searchDuringTheFirstPhrase(name: String, gateAtMs: Long, times: MutableList<Long> = ArrayList()): List<String> {
        val parts = ScriptedParts()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        provider.hold = { gate }
        provider.searching = { true }
        provider.searchAfterMs = EARLY_SEARCH_MS
        provider.reply = { "Ответ готов." }
        install(parts)
        phone(parts) { _, model ->
            robot.waitUntil(20_000) { parts.made.toSet() == WAIT_PHRASES.toSet() }
            audio.say(parts, "Найди курс доллара.")
            val endAt = SystemClock.uptimeMillis()
            var seen = 0
            while (SystemClock.uptimeMillis() - endAt < gateAtMs) {
                val count = audio.waitPhrases().size
                if (count > seen) { repeat(count - seen) { times += SystemClock.uptimeMillis() - endAt }; seen = count }
                SystemClock.sleep(20)
            }
            gate.complete(Unit)
            robot.waitUntil(15_000) { model.phone.state == TalkState.FOLLOW && parts.spoken.isNotEmpty() }
            // Past the second check time (7.5 s) of a short turn: no later phrase.
            SystemClock.sleep(maxOf(0L, 8_000 - (SystemClock.uptimeMillis() - endAt)))
        }
        val said = audio.waitPhrases()
        phoneRecord(name, listOf("Wait phrases: $said", "Times from the phrase end: $times") + voiceLog())
        return said
    }

    private companion object {
        /** The search of [theSearchPhraseComesWhenTheSearchStarts] starts this long after its routing call, after the end of the first phrase. */
        const val SEARCH_AFTER_MS = 5_500L
        /** The search of the K4 tests starts while the first phrase («Секунду.», 1.5 s to 2.4 s) sounds. */
        const val EARLY_SEARCH_MS = 2_100L
        /** A search that started during the first phrase gets its phrase this long after its start (Alpha 52, K4). */
        const val SEARCH_HOLD_MS = 2_000L
        /** A reply of two languages (Alpha 51, F7). */
        const val MIXED = "Кот по-английски звучит так. The cat sits on the mat. Так говорят в Лондоне."
        /** A person answers after the end of a reply, past the own-speech margin of the engine. */
        const val AFTER_REPLY_MS = 600L
        /** A request that the routing call answers with a question back (Alpha 52, L2). */
        const val WEATHER = "Покажи погоду."
        /** The text of the recording [OWN_WAV], used as the reply of Alphy, so the recording is Alphy's own sentence in the microphone. */
        const val OWN_TEXT = "Какая планета самая большая в Солнечной системе?"
        const val OWN_WAV = "voice/ask-largest-planet.wav"
        /** The note of a reply that the phone voice cannot say (Alpha 51, R2). */
    }

    /** T6 and E3: mute and a touch close the microphone gate. */
    @Test fun muteAndTouchCloseTheGate() {
        val parts = ScriptedParts()
        install(parts)
        phone(parts) { scenario, model ->
            scenario.onActivity { model.liveVoice.mute(true) }
            robot.waitUntil { model.liveVoice.phase == LivePhase.MUTED }
            assertTrue(audio.captureMuted)
            audio.say(parts, "Алфи, какая погода?")
            SystemClock.sleep(700)
            assertTrue(provider.asked.isEmpty())
            parts.heard.clear()
            scenario.onActivity { model.liveVoice.mute(false) }
            robot.waitUntil { model.liveVoice.phase == LivePhase.WAITING }
            scenario.onActivity { model.liveVoice.touch(true) }
            audio.say(parts, "Алфи, какая погода?")
            SystemClock.sleep(700)
            assertTrue(provider.asked.isEmpty())
            parts.heard.clear()
            scenario.onActivity { model.liveVoice.touch(false) }
            SystemClock.sleep(400)
            audio.say(parts, "Алфи, какая погода?")
            robot.waitUntil { provider.asked == listOf("Какая погода?") }
        }
        phoneRecord("mute-and-touch", listOf("Muted phrase: no turn", "Touched phrase: no turn", "Open gate: ${provider.asked}"))
    }

    /** E2, E10, E16: the choices of «Голос»: the engine, «Когда слушать», and the listening in the app. */
    @Test fun engineChoicesInSettings() {
        install(ScriptedParts())
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            assertEquals(VoiceEngineKind.GPT_LIVE, model.voiceEngineKind)
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.settings))
            robot.awaitDrawerClosed(scenario)
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.click(robot.text(R.string.settings_voice))
            robot.reveal(robot.text(R.string.voice_engine_phone))
            robot.click(robot.text(R.string.voice_engine_phone))
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.PHONE }
            robot.reveal(robot.text(R.string.voice_listen_always))
            robot.click(robot.text(R.string.voice_listen_always))
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).listenWay == ListenWay.ALWAYS }
            robot.reveal(robot.text(R.string.voice_app_listening))
            assertFalse(VoiceSettings(fixture.context, fixture.voiceStore).appListening)
            robot.click(robot.text(R.string.voice_app_listening))
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).appListening }
            assertTrue(model.appListeningOn)
            robot.waitUntil {
                generateSequence(robot.find(robot.text(R.string.voice_app_listening))) { it.parent }.firstOrNull { it.isCheckable }?.isChecked == true
            }
            robot.click(robot.text(R.string.voice_app_listening))
            robot.waitUntil { !VoiceSettings(fixture.context, fixture.voiceStore).appListening }
            assertFalse(model.appListeningOn)
        }
        phoneRecord("engine-choices", listOf("Engine PHONE, way ALWAYS, app listening off: stored"))
    }

    /**
     * T9 and E16: the chat on the screen listens for the name with the real GigaAM model, shows the mark, and the name with a question opens
     * the voice mode on the phone with that question as its first turn. The switch turns the listening off, and the recognizer goes.
     */
    @Test fun nameInTheAppOpensTheVoiceMode() {
        val parts = ScriptedParts()
        val said = wavSamples(robot.instrumentation.context.assets.open("keyword/test-pos-0-xenia.wav").use { it.readBytes() })
        robot.instrumentation.uiAutomation.grantRuntimePermission(fixture.context.packageName, Manifest.permission.RECORD_AUDIO)
        val setup = PhoneVoiceSetup({ audio }, { voice -> if (voice) parts else ModelParts(fixture.context, false) }, decisions,
            PhoneTiming(followMs = 2_000, listenMs = 2_000))
        install(parts, setup = setup, voice = { app, scope, transcript ->
            VoiceSession(app, scope, transcript, VoiceSettings(app, fixture.voiceStore), microphone = pacedMicrophone(said))
        })
        VoiceSettings(fixture.context, fixture.voiceStore).engine = VoiceEngineKind.PHONE
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            assertFalse(model.appListeningOn)
            assertFalse(robot.composed(scenario, "app_keyword_mark"))
            assertFalse(model.appKeyWord.listening)
            scenario.onActivity { model.chooseAppListening(true) }
            val shownAt = SystemClock.uptimeMillis()
            robot.waitUntil(30_000) { robot.composed(scenario, "app_keyword_mark") }
            note("mark shown after ${SystemClock.uptimeMillis() - shownAt} ms")
            robot.waitUntil(30_000) { model.liveVoice.active }
            note("voice mode opened ${SystemClock.uptimeMillis() - shownAt} ms after the mark")
            robot.waitUntil(10_000) { provider.asked.isNotEmpty() }
            note("first turn: ${provider.asked}")
            assertTrue(provider.asked.single().startsWith("Почему небо"))
            assertFalse(robot.composed(scenario, "app_keyword_mark"))
            scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
            robot.waitUntil { !model.liveVoice.active }
            robot.waitUntil(10_000) { !GigaamModel.loaded }
            SystemClock.sleep(1_000)
            assertFalse(robot.composed(scenario, "app_keyword_mark"))
            assertFalse(model.appKeyWord.listening)
            note("switch off: no mark, recognizer released")
        }
        phoneRecord("name-in-the-app", log + voiceLog())
    }

    /**
     * T4, a screenshot of the owner's phone (2026-12-03): the greeting card hid half of the mark «Слушаю «Альфи»». At 360 dp and at 760 dp the
     * mark is fully on the screen and does not overlap the greeting card. The microphone gives silence, so the name never comes.
     */
    @Test fun theNameMarkStandsClearOfTheGreetingCard() {
        val parts = ScriptedParts()
        robot.instrumentation.uiAutomation.grantRuntimePermission(fixture.context.packageName, Manifest.permission.RECORD_AUDIO)
        val setup = PhoneVoiceSetup({ audio }, { voice -> if (voice) parts else ModelParts(fixture.context, false) }, decisions,
            PhoneTiming(followMs = 2_000, listenMs = 2_000))
        install(parts, setup = setup, voice = { app, scope, transcript ->
            VoiceSession(app, scope, transcript, VoiceSettings(app, fixture.voiceStore), microphone = pacedMicrophone(ShortArray(0)))
        })
        VoiceSettings(fixture.context, fixture.voiceStore).apply {
            engine = VoiceEngineKind.PHONE
            appListening = true
        }
        val density = fixture.context.resources.displayMetrics.density
        val before = Regex("""Override size: (\S+)""").find(robot.shell("wm size"))?.groupValues?.get(1)
        val lines = ArrayList<String>()
        val faults = ArrayList<String>()
        try {
            for (dp in listOf(360, 760)) {
                robot.shell("wm size ${(dp * density).roundToInt()}x${(800 * density).roundToInt()}")
                robot.waitUntil { kotlin.math.abs(robot.instrumentation.targetContext.resources.configuration.screenWidthDp - dp) <= 1 }
                fixture.launch().use { scenario ->
                    val model = checkNotNull(fixture.model)
                    robot.waitUntil { !model.loading }
                    robot.waitUntil(30_000) { robot.composed(scenario, "app_keyword_mark") && robot.composed(scenario, "desktop_greeting") }
                    robot.awaitFrames(20)
                    val (mark, width) = robot.composedBounds(scenario, "app_keyword_mark")
                    val card = robot.composedBounds(scenario, "desktop_greeting").first
                    lines += "$dp dp: mark $mark, greeting card $card, window width $width"
                    if (mark.left < 0 || mark.top < 0 || mark.right > width) faults += "$dp dp: the mark $mark is not inside the window width $width"
                    if (android.graphics.Rect.intersects(mark, card)) faults += "$dp dp: the mark $mark overlaps the greeting card $card"
                    // The switch is stored, so only the last launch turns the listening off.
                    if (dp == 760) {
                        robot.click(robot.text(R.string.res_stop_wake))
                        robot.waitUntil { !model.appKeyWord.listening && !model.appListeningOn }
                        assertFalse(VoiceSettings(fixture.context, fixture.voiceStore).appListening)
                    }
                }
            }
        } finally { robot.shell("wm size ${before ?: "reset"}") }
        photoRecord("name-mark-bounds", lines + "Faults: $faults")
        assertEquals(emptyList<String>(), faults)
    }

    /**
     * The timing of one turn with the real models (E12): the recording «Алфи, что едят киты?» in real time, the real phrase end, GigaAM, and
     * the Silero voice, with the scripted chat provider. The record keeps the log line of the turn.
     */
    @Test fun realModelsTurnTiming() {
        val realAudio = phoneAudio()
        val setup = PhoneVoiceSetup({ realAudio }, { voice -> ModelParts(fixture.context, voice) }, decisions,
            PhoneTiming(followMs = 2_000, listenMs = 2_000))
        provider.reply = { "Киты едят планктон и мелкую рыбу." }
        fixture.install(chat = provider, phoneVoice = setup)
        val said = wavSamples(robot.instrumentation.context.assets.open("keyword/test-pos-6-xenia.wav").use { it.readBytes() })
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            val startAt = SystemClock.uptimeMillis()
            scenario.onActivity { model.chooseVoiceEngine(VoiceEngineKind.PHONE); model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil(60_000) { realAudio.opened && model.liveVoice.phase != LivePhase.CONNECTING }
            note("models loaded and mode ready after ${SystemClock.uptimeMillis() - startAt} ms")
            val feeder = WavFeeder(realAudio)
            feeder.start()
            try {
                feeder.say(said)
                robot.waitUntil(30_000) { provider.asked.isNotEmpty() }
                note("turn: ${provider.asked}")
                robot.waitUntil(30_000) { model.phone.state == TalkState.FOLLOW }
            } finally { feeder.stop() }
            scenario.onActivity { model.endLiveVoice() }
        }
        val lines = voiceLog()
        phoneRecord("real-models-turn", log + lines)
        assertTrue(provider.asked.single().contains("киты", ignoreCase = true))
        assertTrue(lines.any { "turn text_ms=" in it })
    }
}
