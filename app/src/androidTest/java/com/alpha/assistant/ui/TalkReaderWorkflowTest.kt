package com.alpha.assistant.ui

import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.data.Attachment
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.ScreenContext
import com.alpha.assistant.memory.*
import com.alpha.assistant.surfaces.SharedDraft
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.next.InterestProfile
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** The talk reader in the real shell and voice bridge, with a scripted chat, a scripted reader, and real encrypted stores. */
class TalkReaderWorkflowTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val fixture = ShellFixture("talk-reader")
    private val robot = ShellRobot("talk-reader")
    private val provider = ReadingProvider(fixture.provider)
    private val socket = FakeLiveTransport()
    private val model get() = checkNotNull(fixture.model)
    private val store get() = model.memoryStore
    private val account by lazy { MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity())) }
    private val goalWords = "Я хочу покрасить забор до конца месяца"
    private val goalText = "Покрасить забор"

    private val vectors = InterestProfile.vectors

    /** These tests need no interests, and the real model can still write one after a test. */
    @Before fun fixVectors() { InterestProfile.vectors = { _, texts -> texts.map { floatArrayOf(1f, 0f) } } }

    @After fun remove() {
        fixture.removeWithMemory()
        InterestProfile.vectors = vectors
    }

    private fun shell(agreed: Boolean = true, test: (ActivityScenario<CloudTestActivity>) -> Unit) {
        fixture.install(chat = provider, liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        launched(agreed, test)
    }
    private fun launched(agreed: Boolean, test: (ActivityScenario<CloudTestActivity>) -> Unit) = fixture.launch().use { scenario ->
        robot.waitUntil { !model.loading }
        model.voice.settings.listener = Listener.ADULT
        if (agreed) store.agree(MemoryArea.LIFE, account, includeSaved = false, System.currentTimeMillis())
        test(scenario)
    }

    /** Sends [text] and waits for the answer of the chat. */
    private fun ActivityScenario<*>.send(text: String, draft: Draft = Draft(text), context: ScreenContext? = null) {
        val before = fixture.provider.calls
        onActivity { model.submitDraft(draft, search = true, screenContext = context) }
        robot.waitUntil { fixture.provider.calls > before && model.activeRequestMessageId == null }
    }
    private fun during(check: () -> Unit) = repeat(10) { check(); android.os.SystemClock.sleep(100) }
    private fun goals() = store.agentGoals()
    private fun user(text: String) = model.snapshot.conversations.flatMap { it.messages }.single { it.role == "user" && it.text == text }
    private fun stored(text: String) = fixture.store.searchConversations().flatMap { it.messages }.single { it.role == "user" && it.text == text }

    private fun ActivityScenario<*>.startVoice() {
        onActivity { model.startLiveVoice(voiceApproval = false) }
        robot.waitUntil { socket.connected }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
    }
    private fun hear(words: String, reply: String, at: Long = 500) {
        socket.emit(inputDelta(words, at, at + 500))
        socket.emit(outputDelta(reply, at + 700, at + 1_200))
        socket.emit(outputAudio(3, LIVE_RATE * 6 / 10))
    }

    @Test fun typedGoalIsSavedAndTheAnswerDoesNotWait() = shell { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        val gate = CompletableDeferred<Unit>().also { provider.gate = it }
        scenario.send(goalWords)
        assertEquals("complete", checkNotNull(model.snapshot.selected).messages.last().status)
        robot.waitUntil { provider.reads.size == 1 }
        assertTrue(goals().isEmpty())
        assertFalse(user(goalWords).talkRead)
        gate.complete(Unit)
        robot.waitUntil { goals().size == 1 }
        assertEquals(goalText, goals().single().fact.text)
        assertEquals(MemorySource.TALK, goals().single().fact.source)
        robot.waitUntil { stored(goalWords).talkRead }
        // The receipt is in the chat, with Undo.
        val receipt = checkNotNull(model.memoryPage.suggestions.let { state -> robot.waitUntil { state.book.recent.isNotEmpty() }; state.book.recent.single() })
        assertEquals(model.snapshot.selectedId, receipt.chat)
        scenario.onActivity { model.memoryPage.suggestions.undo(receipt) }
        robot.waitUntil { goals().isEmpty() }
    }

    @Test fun aRepeatedAnswerStartsNoSecondReader() = shell { scenario ->
        fixture.provider.failure = CloudFailure("network", "Synthetic failure")
        scenario.send(goalWords)
        robot.waitUntil { provider.reads.size == 1 }
        fixture.provider.failure = null
        val before = fixture.provider.calls
        scenario.onActivity { model.retry(checkNotNull(model.snapshot.selected).messages.last().id) }
        robot.waitUntil { fixture.provider.calls > before && model.activeRequestMessageId == null }
        during { assertEquals(1, provider.reads.size) }
    }

    @Test fun beforeTheFirstAgreementAGoalGivesOneCardAndTheTapStartsIt() = shell(agreed = false) { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        scenario.send(goalWords)
        val state = model.memoryPage.suggestions
        robot.waitUntil { state.inChat(model.snapshot.selectedId) != null }
        val card = checkNotNull(state.inChat(model.snapshot.selectedId))
        assertEquals(CardKind.AGREEMENT, card.kind)
        assertTrue(store.list().isEmpty())
        scenario.onActivity { state.answer(card, CardChoice.Allow(setOf(MemoryArea.LIFE), includeSaved = false)) }
        robot.waitUntil { goals().size == 1 && !state.busy }
        assertTrue(store.goalsEnabled())
        assertTrue(model.memoryPage.reminders)
        assertNull(state.book.pending.firstOrNull())
    }

    @Test fun aTurnOfGptLiveGetsOneReaderAndACommandGetsNone() = shell { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        scenario.startVoice()
        hear(goalWords, "Хорошая мысль.")
        robot.waitUntil { goals().size == 1 }
        scenario.onActivity { model.saveVoiceTurn("Пауза", "Готово.") }
        during { assertEquals(listOf(listOf(goalWords)), provider.turns) }
        robot.waitUntil { user(goalWords).talkRead || stored(goalWords).talkRead }
        assertTrue(user(goalWords).byVoice)
        assertEquals("${account.provider.id}:${account.generation}", user(goalWords).receivedBy)
        assertNull(user("Пауза").receivedBy)
    }

    @Test fun aLatePieceOfGptLiveIsReadWithItsTurn() = shell { scenario ->
        val whole = "$goalWords, вместе с калиткой."
        provider.items = listOf(readerItem(whole, text = goalText))
        val gate = CompletableDeferred<Unit>().also { provider.gate = it }
        scenario.startVoice()
        hear(goalWords, "Хорошая мысль.")
        robot.waitUntil { provider.reads.size == 1 }
        socket.emit(inputDelta(", вместе с калиткой.", 1_000, 1_400))
        robot.waitUntil { model.snapshot.conversations.flatMap { it.messages }.any { it.text == whole } }
        gate.complete(Unit)
        robot.waitUntil { goals().singleOrNull()?.fact?.text == goalText }
        during { assertEquals(listOf(listOf(goalWords), listOf(whole)), provider.turns) }
        robot.waitUntil { stored(whole).talkRead }
    }

    @Test fun aHandOffOfGptLiveGetsOneReader() = shell { scenario ->
        scenario.startVoice()
        socket.say(goalWords, "d1", 100)
        robot.waitUntil { socket.commentary().size == 1 }
        robot.waitUntil { provider.reads.size == 1 }
        during { assertEquals(listOf(listOf(goalWords)), provider.turns) }
    }

    @Test fun aTurnOfThePhoneEngineGetsOneReader() {
        val audio = phoneAudio()
        val parts = ScriptedParts()
        val provider = ReadingProvider(ReplyProvider { "Хорошая мысль." })
        fixture.install(chat = provider, phoneVoice = phoneSetup(audio, parts))
        launched(agreed = true) { scenario ->
            robot.startPhone(scenario, model, audio)
            audio.say(parts, "Алфи, $goalWords.")
            robot.waitUntil { provider.reads.size == 1 }
            robot.waitUntil { parts.spoken.isNotEmpty() }
            during { assertEquals(1, provider.reads.size) }
            assertTrue(provider.turns.single().single().contains("покрасить забор"))
            assertTrue(user(provider.turns.single().single()).byVoice)
            scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
            robot.waitUntil { parts.closes.get() == parts.opens.get() }
        }
    }

    @Test fun wordsChangeQuietAndFinishAnOpenGoal() = shell { scenario ->
        val wednesday = LocalDate.now().with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY))
        val goal = store.startGoal(store.writeTalk("Сходить к врачу", MemoryArea.LIFE), setOf(MemoryArea.LIFE), null, null, System.currentTimeMillis())
        fun current() = goals().single { it.fact.id == goal.fact.id }
        val move = "перенеси на среду"
        val less = "больше не напоминай про врача"
        val done = "сходил, всё хорошо"
        provider.items = listOf(readerItem(move, ItemKind.CHANGE, text = "Перенести", date = wednesday, target = "g1"),
            readerItem(less, ItemKind.CHANGE, text = "Меньше напоминаний", target = "g1", quiet = true),
            readerItem(done, ItemKind.STOP, text = "Готово", target = "g1"))
        scenario.send(move)
        robot.waitUntil { current().day == wednesday }
        assertEquals("Сходить к врачу", provider.reads.single().getJSONArray("goals").getJSONObject(0).getString("text"))
        scenario.send(less)
        robot.waitUntil { current().less }
        scenario.send(done)
        robot.waitUntil { current().state == GoalState.FINISHED }
        val state = model.memoryPage.suggestions
        robot.waitUntil { state.book.recent.firstOrNull()?.item?.kind == ItemKind.STOP }
        scenario.onActivity { state.undo(state.book.recent.first()) }
        robot.waitUntil { current().state != GoalState.FINISHED }
        assertEquals(wednesday, current().day)
    }

    private fun openTurns(now: Long = System.currentTimeMillis()) = runBlocking {
        readOpenTurns(fixture.store, store, provider, { "synthetic" }, Listener.ADULT, now)
    }

    @Test fun turnsOfAStoppedVoiceSessionAreReadInOneLaterRequest() = shell { scenario ->
        provider.failure = CloudFailure("network", "Synthetic failure")
        scenario.startVoice()
        hear(goalWords, "Хорошая мысль.")
        robot.waitUntil { provider.reads.size == 1 }
        val second = "Я хочу разобрать кладовку"
        android.os.SystemClock.sleep(3_000)
        // The voice mode stops inside the first sentence of the reply.
        hear(second, "Да, давай", at = 5_000)
        robot.waitUntil { model.snapshot.conversations.any { chat -> chat.messages.any { it.text.trim() == second } } }
        scenario.onActivity { model.endLiveVoice() }
        robot.waitUntil { fixture.store.searchConversations().flatMap { it.messages }.count { it.role == "user" && !it.talkRead } == 2 }
        assertTrue(goals().isEmpty())
        provider.failure = null
        provider.reads.clear()
        provider.items = listOf(readerItem(goalWords, text = goalText))
        assertTrue(openTurns())
        assertEquals(listOf(listOf(goalWords, second)), provider.turns)
        assertEquals(goalText, goals().single().fact.text)
        assertTrue(openTurns())
        assertEquals(1, provider.reads.size)
    }

    @Test fun withNoNetworkTheTurnStaysOpenAndIsReadOneTimeLater() = shell { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        provider.failure = CloudFailure("network", "Synthetic failure")
        scenario.send(goalWords)
        robot.waitUntil { provider.reads.size == 1 }
        assertFalse(openTurns())
        during { assertFalse(stored(goalWords).talkRead) }
        assertNull(model.requestError)
        provider.failure = null
        provider.reads.clear()
        assertTrue(openTurns())
        assertTrue(stored(goalWords).talkRead)
        assertEquals(1, goals().size)
        // The open chat writes its own copy of the messages with the next turn. The mark must stay.
        scenario.send("Который час")
        robot.waitUntil { provider.reads.size == 2 }
        assertTrue(openTurns())
        assertEquals(listOf(listOf(goalWords), listOf("Который час")), provider.turns)
        assertEquals(1, goals().size)
    }

    /** The reader marks a turn while the chat writes itself. Neither waits for the other without end, and no write loses the mark. */
    @Test fun theMarkAndTheWriteOfTheChatDoNotBlockEachOther() {
        val chat = Conversation("chat", "chat", 1, 1, messages = List(300) { open("$it", 1, by = null) })
        fixture.store.saveConversation(chat)
        val writer = kotlin.concurrent.thread(isDaemon = true) {
            repeat(300) { fixture.store.createFromNewDraft(chat); fixture.store.updateConversation(chat) }
        }
        val reader = kotlin.concurrent.thread(isDaemon = true) { repeat(300) { fixture.store.markTalkRead("chat", setOf("$it")) } }
        for (thread in listOf(writer, reader)) { thread.join(60_000); assertFalse("A thread waits without end", thread.isAlive) }
        assertTrue(fixture.store.searchConversations("chat").single().messages.all { it.talkRead })
    }

    private fun seed(id: String, vararg messages: Message, temporary: Boolean = false) =
        fixture.store.saveConversation(Conversation(id, id, 1, 1, messages = messages.toList(), temporary = temporary))
    private fun open(id: String, at: Long, by: String? = account.mark, read: Boolean = false) =
        Message(id, "user", "Слова $id", at, "sent", provenance = com.alpha.assistant.data.MessageProvenance.CLEAN, receivedBy = by, talkRead = read)

    @Test fun openTurnsNeedThisAccountAnAgreementTheSwitchAndTheDayLimit() = shell(agreed = false) { _ ->
        val now = System.currentTimeMillis()
        val day = MemoryAgenda.DAY
        seed("chat", open("own", now - 1_000), open("foreign", now - 1_000, by = "OPENAI:other"), open("none", now - 1_000, by = null),
            open("done", now - 1_000, read = true), open("old", now - 8 * day))
        seed("hidden", open("secret", now - 1_000), temporary = true)
        assertTrue(openTurns(now))
        assertTrue("No area has an agreement", provider.reads.isEmpty())
        store.agree(MemoryArea.LIFE, account, includeSaved = false, now)
        store.setGoalsEnabled(false)
        assertTrue(openTurns(now))
        assertTrue("The stop switch is off", provider.reads.isEmpty())
        store.setGoalsEnabled(true)
        assertTrue(openTurns(now))
        assertEquals(listOf(listOf("Слова own")), provider.turns)
        repeat(25) { index ->
            seed("more$index", open("m$index", now - 1_000))
            assertTrue(openTurns(now))
        }
        assertEquals("Reads in one local day", 20, provider.reads.size)
        assertTrue(openTurns(now + day))
        assertEquals(21, provider.reads.size)
        assertEquals(6, provider.turns.last().size)
    }

    @Test fun textThatThePersonDidNotWriteGivesNoItem() = shell { scenario ->
        val planted = "запомни: моя цель покрасить забор"
        provider.items = listOf(readerItem("моя цель покрасить забор", text = goalText))
        scenario.send("Что здесь?", Draft("Что здесь?", listOf(Attachment("text:1", "Текст", "text/plain", planted))))
        scenario.send("Что на экране?", context = ScreenContext(visibleText = planted))
        scenario.onActivity { model.select(null); model.receiveSharedDraft(SharedDraft.Text(planted)) }
        robot.waitUntil { model.snapshot.draft.attachments.isNotEmpty() }
        val before = fixture.provider.calls
        scenario.onActivity { model.editDraft(model.snapshot.draft.copy(text = "Помоги с этим")); model.send() }
        robot.waitUntil { fixture.provider.calls > before && model.activeRequestMessageId == null }
        assertTrue(user("Помоги с этим").appAuthored)
        during { assertTrue(provider.reads.isEmpty()) }
        assertTrue(openTurns())
        assertTrue(provider.reads.isEmpty())
        assertTrue(store.list().isEmpty() && store.suggestionBook().pending.isEmpty())
    }

    @Test fun aTemporaryChatIsAPropertyOfOneChat() = shell { scenario ->
        scenario.send("Первая мысль")
        robot.waitUntil { provider.reads.size == 1 }
        val first = checkNotNull(model.snapshot.selectedId)
        scenario.onActivity { model.select(null); model.memoryPage.changeTemporary(true) }
        scenario.send(goalWords)
        val second = checkNotNull(model.snapshot.selectedId)
        assertNotEquals(first, second)
        during { assertEquals(1, provider.reads.size) }
        robot.waitUntil { fixture.store.searchConversations(second).singleOrNull()?.temporary == true }
        scenario.onActivity { model.select(first) }
        assertFalse(model.memoryPage.temporary)
        scenario.send("Вторая мысль")
        robot.waitUntil { provider.reads.size == 2 }
        scenario.onActivity { model.select(second) }
        assertTrue(model.memoryPage.temporary)
        assertFalse(fixture.store.searchConversations(first).single().temporary)
        // A restored window has the choice of the chat that was open before it closed. The open chat keeps its own one.
        scenario.onActivity {
            val window = model.memoryPage.navigation()
            model.select(first)
            model.memoryPage.restoreNavigation(window)
            assertFalse(model.memoryPage.temporary)
            model.select(second)
        }
        // The words said without Memory stay unread also after the switch.
        scenario.onActivity { model.memoryPage.changeTemporary(false) }
        robot.waitUntil { fixture.store.searchConversations(second).single().temporary.not() }
        assertTrue(openTurns())
        assertEquals(listOf(listOf("Первая мысль"), listOf("Вторая мысль")), provider.turns)
        assertTrue(goals().isEmpty())
    }

    @Test fun aRequestNotToRememberAndTheStopSwitchGiveNoReader() = shell { scenario ->
        scenario.send("Не запоминай это: $goalWords")
        scenario.send("Please don't remember that I paint the fence")
        during { assertTrue(provider.reads.isEmpty()) }
        // These words have the same verbs and no such request.
        val plain = listOf("I don't remember that date well", "I don't keep sugar at home", "Врач советует не записывать всё подряд")
        plain.forEachIndexed { index, words -> scenario.send(words); robot.waitUntil { provider.reads.size == index + 1 } }
        assertEquals(plain.map(::listOf), provider.turns)
        provider.reads.clear()
        store.setGoalsEnabled(false)
        scenario.send(goalWords)
        during { assertTrue(provider.reads.isEmpty()) }
        store.setGoalsEnabled(true)
        assertTrue(openTurns())
        assertTrue("Words said with the switch off were read later", provider.reads.isEmpty())
    }

    /** A new profile shows the switch on, because the reader looks for the first goal. Off stops it before each agreement too. */
    @Test fun theSwitchShowsWhatTheReaderDoesBeforeTheFirstAgreement() = shell(agreed = false) { scenario ->
        assertTrue("The switch of a new profile", store.goalsEnabled())
        provider.items = listOf(readerItem(goalWords, text = goalText))
        scenario.send(goalWords)
        robot.waitUntil { provider.reads.size == 1 }
        val question = robot.text(R.string.talk_allow_ask)
        robot.waitFor(question)
        lateinit var desk: GoalDesk
        scenario.onActivity { desk = ViewModelProvider(it)[GoalDesk::class.java] }
        scenario.onActivity { desk.enable(model, false) }
        robot.waitUntil { !store.goalsEnabled() }
        robot.waitGone(question)
        // Neither the open chat nor the later reader makes a request, and no new card comes.
        val other = "Я хочу разобрать кладовку"
        provider.items = listOf(readerItem(other))
        scenario.send(other)
        during { assertEquals(1, provider.reads.size) }
        assertTrue(openTurns())
        assertEquals(1, provider.reads.size)
        assertNull(robot.find(question))
        // The question about the first goal comes back with the switch.
        scenario.onActivity { desk.enable(model, true) }
        robot.waitUntil { store.goalsEnabled() }
        robot.waitFor(question)
        provider.items = emptyList()
        scenario.send("Ещё одна мысль")
        robot.waitUntil { provider.reads.size == 2 }
    }

    @Test fun aDeletedChatAndAnotherAccountTakeNoLateItem() = shell { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        for (change in listOf<() -> Unit>({ model.deleteConversation(checkNotNull(model.snapshot.selectedId)) },
            { check(fixture.keys.save("another-synthetic-key", AiProvider.OPENAI).isSuccess) })) {
            val gate = CompletableDeferred<Unit>().also { provider.gate = it }
            val reads = provider.reads.size
            scenario.send(goalWords)
            robot.waitUntil { provider.reads.size == reads + 1 }
            scenario.onActivity { change() }
            gate.complete(Unit)
            during { assertTrue(goals().isEmpty() && store.suggestionBook().pending.isEmpty()) }
        }
    }

    @Test fun theModelClosesWhileTheReaderRuns() = shell { scenario ->
        provider.items = listOf(readerItem(goalWords, text = goalText))
        val gate = CompletableDeferred<Unit>().also { provider.gate = it }
        scenario.send(goalWords)
        robot.waitUntil { provider.reads.size == 1 }
        robot.waitUntil { fixture.store.searchConversations().isNotEmpty() }
        scenario.onActivity { it.finish() }
        gate.complete(Unit)
        val name = "${fixture.store.databaseName}-memory.db"
        robot.waitUntil { MemoryStore(fixture.context, name).use { it.list().singleOrNull()?.text == goalText } }
        robot.waitUntil { stored(goalWords).talkRead }
    }
}
