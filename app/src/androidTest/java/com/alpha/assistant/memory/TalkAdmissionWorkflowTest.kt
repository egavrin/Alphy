package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.memory.ItemKind.*
import com.alpha.assistant.memory.MemoryArea.*
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.ui.VisibleSemanticRuntime
import com.alpha.assistant.voice.Listener
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** Items of the reader against a real encrypted store and the real search model. The test takes the place of the provider. */
class TalkAdmissionWorkflowTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "admission-${UUID.randomUUID()}-memory.db"
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation-a")
    private var current: MemoryRecipient? = account
    private val today = LocalDate.now()
    private val friday = today.with(TemporalAdjusters.next(DayOfWeek.FRIDAY))
    private val russian = Locale.forLanguageTag("ru")
    private val numbers = DateTimeFormatter.ofPattern("dd.MM.yyyy")
    private val work = setOf(GOAL, PROMISE, EVENT)
    private lateinit var store: MemoryStore

    @Before fun open() {
        store = MemoryStore(context, name)
        store.connectedAccount = { current }
    }

    @After fun close() {
        store.close()
        context.deleteDatabase(name)
        context.deleteSharedPreferences("private-settings-$name")
    }

    private fun reopen() { store.close(); open() }

    private fun item(text: String = "Покрасить забор", kind: ItemKind = GOAL, area: MemoryArea = LIFE, quote: String = text, date: LocalDate? = null,
        otherDate: LocalDate? = null, time: LocalTime? = null, stated: Boolean = true, target: String? = null, quiet: Boolean = false,
        alsoReads: Set<MemoryArea> = emptySet()) =
        TalkItem(kind, area, text, quote, "turn", date, otherDate, time, stated, target, quiet, alsoReads)

    /** The message has the words of the item, so that each case differs from a good one in one property only. */
    private fun turn(item: TalkItem) = TalkTurn("turn", "Кстати. ${item.quote}. Вот так.", false, Listener.CHILD_7_10, false)
    private fun admit(item: TalkItem, turn: TalkTurn = turn(item), chat: String = "chat", now: Long = System.currentTimeMillis()) =
        runBlocking { store.admit(item, turn, chat, account, now) }
    private fun answer(card: SuggestionEntry, choice: CardChoice, now: Long = System.currentTimeMillis()) =
        runBlocking { store.answer(card, choice, account, now) }
    private fun agree(vararg areas: MemoryArea) =
        areas.forEach { store.agree(it, account, includeSaved = false, System.currentTimeMillis()) }
    private fun allow(vararg areas: MemoryArea) = CardChoice.Allow(areas.toSet(), includeSaved = false)
    private fun mode(area: MemoryArea, mode: RememberMode) = store.suggestionBook().rules.let {
        store.changeSuggestions(it.copy(modes = it.modes + (area to mode)))
    }

    private fun saved(result: Admission): SuggestionEntry {
        assertTrue("$result", result is Admission.Saved)
        val receipt = (result as Admission.Saved).receipt
        assertEquals(listOf(receipt), store.suggestionBook().recent.filter { it.id == receipt.id })
        return receipt
    }
    private fun card(kind: CardKind, result: Admission): SuggestionEntry {
        assertTrue("$result", result is Admission.Ask)
        val card = (result as Admission.Ask).card
        assertEquals(kind, card.kind)
        assertEquals(listOf(card), store.suggestionBook().pending.filter { it.id == card.id })
        return card
    }
    private fun nothing(result: Admission) = assertTrue("$result", result is Admission.Nothing)
    private fun goals() = store.agentGoals()
    private fun assertEmpty() {
        assertEquals(emptyList<MemoryFact>(), store.list())
        assertEquals(emptyList<AgentGoal>(), goals())
        store.suggestionBook().run { assertTrue(pending.isEmpty() && recent.isEmpty()) }
    }

    /** One neutral sentence for each kind. An event has a future day. */
    private fun sample(kind: ItemKind) = when (kind) {
        GOAL -> item("Покрасить забор")
        PROMISE -> item("Вернуть соседям лестницу", PROMISE)
        EVENT -> item("Концерт хора", EVENT, date = today.plusDays(9))
        FACT -> item("Дом стоит у реки", FACT)
        else -> item("Любит бумажные книги", PREFERENCE, ME)
    }

    @Test fun agreedArea_savesEachKind_andWorkStarts() {
        agree(LIFE, ME)
        for (kind in work + FACT + PREFERENCE) {
            val item = sample(kind)
            val receipt = saved(admit(item))
            val fact = checkNotNull(receipt.record)
            assertEquals(kind, receipt.item?.kind)
            assertEquals(item.text, fact.text)
            assertEquals(MemorySource.TALK, fact.source)
            assertEquals(item.area, fact.details.area)
            assertTrue(fact.details.confirmed && !fact.details.inferred && fact.details.origin == Origin.MESSAGE)
            assertFalse(fact.cloudEligible)
            assertEquals(when (kind) {
                GOAL -> RecordType.GOAL
                PROMISE -> RecordType.COMMITMENT
                EVENT -> RecordType.EVENT
                PREFERENCE -> RecordType.PREFERENCE
                else -> RecordType.FACT
            }, fact.details.type)
            assertEquals(kind in work, goals().any { it.fact.id == fact.id })
        }
        assertEquals(3, goals().size)
        assertTrue(goals().all { it.wakeAt != null })
        // The own words of the goal and its agreement time let a run read the record.
        assertEquals(5, store.runFacts(setOf(LIFE, ME), account).size)
    }

    @Test fun openArea_asksForTheAgreement_andSavesNothing() {
        for (kind in work) card(CardKind.AGREEMENT, admit(sample(kind)))
        for (kind in listOf(FACT, PREFERENCE)) card(CardKind.SUGGESTION, admit(sample(kind)))
        assertEquals(emptyList<MemoryFact>(), store.list())
        assertEquals(emptyList<AgentGoal>(), goals())
        val pending = store.suggestionBook().pending
        reopen()
        assertEquals(pending, store.suggestionBook().pending)
        assertEquals(sample(EVENT), pending.single { it.item?.kind == EVENT }.item)
    }

    @Test fun manualArea_givesNothing() {
        mode(LIFE, RememberMode.MANUAL)
        mode(ME, RememberMode.MANUAL)
        for (kind in work + FACT + PREFERENCE) nothing(admit(sample(kind)))
        nothing(admit(sample(GOAL).copy(stated = false)))
        assertEmpty()
    }

    @Test fun declinedArea_keepsTheCardAwayFor14Days() {
        val start = System.currentTimeMillis() - 14 * MemoryAgenda.DAY
        store.decline(LIFE, start)
        for (kind in work) nothing(admit(sample(kind), now = start + 1))
        store.decline(LIFE, System.currentTimeMillis())
        for (kind in work) nothing(admit(sample(kind)))
        card(CardKind.SUGGESTION, admit(sample(FACT)))
        store.decline(LIFE, start)
        card(CardKind.AGREEMENT, admit(sample(GOAL)))
    }

    @Test fun onlyTheOwnWordsAreASource() {
        agree(LIFE)
        val item = item()
        nothing(admit(item.copy(quote = "этого нет в сообщении"), turn(item)))
        nothing(admit(item.copy(quote = "…"), turn(item).copy(text = "Покрасить забор…")))
        nothing(admit(item, turn(item).copy(appAuthored = true)))
        nothing(admit(item, turn(item).copy(id = "other")))
        current = account.copy(generation = "synthetic-generation-b")
        nothing(admit(item))
        current = null
        nothing(admit(item))
        current = account
        store.allowPersonalActions(false)
        nothing(admit(item))
        store.allowPersonalActions(true)
        assertEmpty()
        // Spaces and letter size of a copied quote can differ.
        saved(admit(item.copy(quote = "покрасить  забор"), turn(item)))
    }

    @Test fun secretsAreNeverSaved() {
        agree(LIFE, WORK, ME, LEARNING, FINANCES)
        val secrets = listOf("Карта 4111 1111 1111 1111", "Карта 4111-1111-1111-1111", "Счёт DE89 3704 0044 0532 0130 00", "Пароль: tulip77", "мой пароль tulip77",
            "The password is tulip77", "Ключ API sk-abcdefgh12345678", "PIN 4821", "Код из СМС 482113", "Звонить +7 912 345-67-89",
            "Писать на anna@example.com", "Смотреть https://example.com/a", "Смотреть www.example.com")
        for (secret in secrets) {
            nothing(admit(item(secret)))
            // The words of the message have it, and the short text does not.
            nothing(admit(item("Важная запись", quote = secret)))
        }
        assertEmpty()
        val day = today.plusDays(24)
        val fine = listOf(item("Чекап ${numbers.format(day)}", date = day), item("Созвон ${numbers.format(day)} 10:30", area = WORK, date = day, time = LocalTime.of(10, 30)),
            item("Купить токены для карусели", PROMISE), item("Прочитать 3 книги до конца 2031 года", area = LEARNING), item("Сменить пароль на почте", area = ME), item("Накопить 1 200 000 рублей", area = FINANCES))
        for (one in fine) saved(admit(one))
    }

    @Test fun anUnclearDateGivesOneQuestion() {
        agree(LIFE)
        val month = today.plusMonths(3).withDayOfMonth(14)
        val name = month.month.getDisplayName(TextStyle.FULL, russian)
        val conflicts = listOf(
            item("Сдать отчёт клуба", quote = "в следующую пятницу", date = friday, otherDate = friday.plusDays(7)),
            item("Забрать велосипед", quote = "в среду", date = friday),
            item("Посадить сирень", quote = "посадить 15 $name", date = month),
            item("Вымыть окна", quote = "вымыть окна 14 $name", date = month.plusMonths(1)),
            item("Собрать урожай", quote = "к ${month.plusMonths(1).month.getDisplayName(TextStyle.FULL, russian)}", date = month),
            item("Починить лодку", quote = "починить ${numbers.format(month)}", date = month.plusDays(1)),
            item("Paint the gate", quote = "paint the gate on Wednesday", date = friday),
            item("Полить кактус", quote = "полить кактус вчера", date = today.minusDays(1)))
        for (one in conflicts) card(CardKind.DATE, admit(one))
        assertEquals(emptyList<MemoryFact>(), store.list())

        val card = store.suggestionBook().pending.single { it.text == "Забрать велосипед" }
        val wednesday = today.with(TemporalAdjusters.next(DayOfWeek.WEDNESDAY))
        saved(answer(card, CardChoice.Day(wednesday)))
        assertEquals(wednesday, goals().single().day)
        assertFalse(store.suggestionBook().pending.any { it.id == card.id })
    }

    @Test fun aClearDateGivesNoQuestion() {
        agree(LIFE)
        val month = today.plusMonths(3).withDayOfMonth(14)
        val name = month.month.getDisplayName(TextStyle.FULL, russian)
        val standalone = month.month.getDisplayName(TextStyle.FULL_STANDALONE, russian)
        val english = month.month.getDisplayName(TextStyle.FULL, Locale.ENGLISH)
        val good = listOf(
            item("Сдать отчёт клуба", quote = "в пятницу", date = friday),
            item("Забрать велосипед", quote = "среди дел забрать велосипед в пятницу", date = friday),
            item("Прочитать три романа", quote = "прочитать 3 романа до 14 $name", date = month),
            item("Выставка цветов", quote = "с 10 по 14 $name", date = month),
            item("Почистить камин", quote = standalone, date = month),
            item("Paint the gate", quote = "paint the gate by $english 14", date = month),
            item("Oil the hinges", quote = "oil the hinges on the 14th of $english", date = month),
            item("Настроить рояль", quote = "настроить рояль завтра в 10.30", date = today.plusDays(1), time = LocalTime.of(10, 30)))
        for (one in good) saved(admit(one))
        // A fact needs no day.
        saved(admit(item("Забор построен давно", FACT, quote = "построен в среду", date = friday.minusDays(700))))
    }

    @Test fun oneDateLivesInOnePlace() {
        agree(LIFE, WORK)
        val day = today.plusDays(20)
        fun due(hour: Int, minute: Int = 0) = day.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        fun commitment(item: TalkItem) = checkNotNull(saved(admit(item)).record).details.commitment
        assertEquals(Commitment(dueAt = due(9)), commitment(item("Вернуть соседям лестницу", PROMISE, date = day)))
        assertEquals(Commitment(dueAt = due(19, 30)), commitment(item("Концерт хора", EVENT, date = day, time = LocalTime.of(19, 30))))
        assertNull(commitment(item("Покрасить забор", date = day)))
        assertNull(commitment(item("Выставка кошек", EVENT, date = day)))
        // An area without events keeps the day in the goal only.
        assertNull(commitment(item("Встреча отделов", EVENT, WORK, date = day))?.dueAt)
        assertNull(commitment(item("Помочь новичку", PROMISE, WORK))?.dueAt)
        assertEquals(listOf(day, day, day, day, day, null), goals().map { it.day })
        assertEquals(listOf(null, LocalTime.of(19, 30), null, null, null, null), goals().map { it.time })
        // A past event is only a record.
        saved(admit(item("Праздник улицы", EVENT, date = today.minusDays(3), time = LocalTime.of(12, 0)))).run { assertNull(record?.details?.commitment) }
        assertEquals(6, goals().size)
        saved(admit(item("Меню на неделю", alsoReads = setOf(HEALTH, ME))))
        assertEquals(setOf(LIFE, HEALTH, ME), goals().last().areas)
    }

    @Test fun aChildSpeaks_onlyLearningIsSaved() {
        agree(HEALTH, LEARNING)
        fun spoken(item: TalkItem, listener: Listener) = turn(item).copy(spoken = true, listener = listener)
        val health = item("Больше спать", area = HEALTH)
        val card = card(CardKind.IS_IT_YOU, admit(health, spoken(health, Listener.CHILD_7_10)))
        assertEquals(emptyList<MemoryFact>(), store.list())
        val learning = item("Выучить таблицу умножения", area = LEARNING)
        saved(admit(learning, spoken(learning, Listener.CHILD_7_10)))
        saved(answer(card, CardChoice.Yes))
        assertEquals(setOf(HEALTH, LEARNING), goals().map { it.fact.details.area }.toSet())
        val fact = item("Пьёт воду утром", FACT, HEALTH)
        val refused = card(CardKind.IS_IT_YOU, admit(fact, spoken(fact, Listener.TEEN)))
        nothing(answer(refused, CardChoice.No))
        nothing(admit(fact))
        val adult = item("Носит очки", FACT, HEALTH)
        saved(admit(adult, spoken(adult, Listener.ADULT)))
        // Typed text always belongs to the owner.
        saved(admit(item("Реже есть сладкое", PROMISE, HEALTH)))
    }

    @Test fun twoAreasInOneSentence_secondCardWaits() {
        val first = card(CardKind.AGREEMENT, admit(item("Покрасить забор", area = LIFE)))
        val second = card(CardKind.AGREEMENT, admit(item("Подготовить доклад", area = WORK)))
        assertEquals(first, store.suggestionBook().inChat("chat"))
        val receipt = saved(answer(first, allow(LIFE)))
        assertEquals(second, store.suggestionBook().inChat("chat"))
        assertEquals(listOf("Покрасить забор"), goals().map { it.fact.text })
        nothing(answer(second, CardChoice.NotNow))
        assertEquals(AreaState.DECLINED, store.areaState(WORK, account, System.currentTimeMillis()))
        assertEquals(receipt, store.suggestionBook().inChat("chat"))
        nothing(admit(item("Навести порядок в документах", area = WORK)))
    }

    @Test fun oneTapCanAllowMoreAreas_andKeepsEarlierChoices() {
        store.agree(HEALTH, account, includeSaved = true, System.currentTimeMillis())
        val first = card(CardKind.AGREEMENT, admit(item("Покрасить забор", area = LIFE)))
        card(CardKind.AGREEMENT, admit(item("Разобрать чердак", area = LIFE), chat = "second"))
        card(CardKind.AGREEMENT, admit(item("Подготовить доклад", area = WORK)))
        card(CardKind.AGREEMENT, admit(item("Отложить на отпуск", area = FINANCES)))
        saved(answer(first, allow(LIFE, WORK, HEALTH)))
        assertEquals(setOf("Покрасить забор", "Разобрать чердак", "Подготовить доклад"), goals().map { it.fact.text }.toSet())
        assertTrue(store.cloudRules().areas.getValue(HEALTH).includeSaved)
        assertEquals(listOf("Отложить на отпуск"), store.suggestionBook().pending.map { it.text })
        assertTrue(store.goalsEnabled())
        // The same tap a second time finds no card.
        assertTrue(runCatching { answer(first, allow(LIFE)) }.exceptionOrNull() is MemoryRequestInvalidatedException)
        assertEquals(3, goals().size)
    }

    @Test fun anAgreementTurnsTheSwitchOn_andOffStopsEachItem() {
        val card = card(CardKind.AGREEMENT, admit(item()))
        store.setGoalsEnabled(false)
        assertEquals("No screen has the question", emptyList<SuggestionEntry>(), store.shown(store.suggestionBook().pending))
        // The switch went off while the reader worked.
        nothing(admit(item("Разобрать чердак")))
        nothing(admit(item("Дом стоит у реки", FACT)))
        assertEquals(listOf(card), store.suggestionBook().pending)
        saved(answer(card, allow(LIFE)))
        assertTrue(store.goalsEnabled())
        assertEquals(GoalState.ACTIVE, goals().single().state)
        assertNotNull(store.nextRunDelay(System.currentTimeMillis()))
    }

    @Test fun aChangedAccountStopsTheTap() {
        val card = card(CardKind.AGREEMENT, admit(item()))
        current = account.copy(generation = "synthetic-generation-b")
        assertTrue(runCatching { answer(card, allow(LIFE)) }.exceptionOrNull() is MemoryRequestInvalidatedException)
        assertEquals(emptyList<MemoryFact>(), store.list())
        assertEquals(listOf(card), store.suggestionBook().pending)
        assertEquals(emptyMap<MemoryArea, CloudRule>(), store.cloudRules().areas)
    }

    @Test fun sameGoalInOtherWords_isOneGoal() {
        agree(LIFE)
        saved(admit(item("Покрасить забор на даче")))
        nothing(admit(item("покрасить забор на даче!")))
        nothing(admit(item("Выкрасить забор на даче")))
        assertEquals(1, goals().size)
        // The same words about a different day are a second item.
        saved(admit(item("Концерт хора", EVENT, date = today.plusDays(9))))
        nothing(admit(item("Концерт хора", EVENT, date = today.plusDays(9))))
        saved(admit(item("Концерт хора", EVENT, date = today.plusDays(30))))
        // A finished goal can start again.
        store.finishGoal(goals().first().fact.id, System.currentTimeMillis())
        saved(admit(item("Выкрасить забор на даче")))
        // A waiting card also counts.
        card(CardKind.AGREEMENT, admit(item("Подготовить доклад о птицах", area = WORK)))
        nothing(admit(item("Приготовить доклад о птицах", area = WORK), chat = "second"))
    }

    @Test fun anotherGoalWithNearWords_isASecondGoal() {
        agree(LEARNING)
        saved(admit(item("Выучить испанский", area = LEARNING)))
        saved(admit(item("Выучить итальянский", area = LEARNING)))
        assertEquals(setOf("Выучить испанский", "Выучить итальянский"), goals().map { it.fact.text }.toSet())
    }

    @Test fun refusedItemInOtherWords_staysAway() {
        agree(LIFE)
        val card = card(CardKind.AGREEMENT, admit(item("Подготовить доклад о птицах", area = WORK)))
        nothing(answer(card, CardChoice.No))
        store.undo(saved(admit(item("Покрасить забор на даче"))), System.currentTimeMillis())
        assertEquals(emptyList<AgentGoal>(), goals())
        assertEquals(emptyList<MemoryFact>(), store.list())
        reopen()
        nothing(admit(item("Приготовить доклад о птицах", area = WORK)))
        nothing(admit(item("Покрасить забор на даче")))
        nothing(admit(item("Выкрасить забор на даче")))
        saved(admit(item("Записаться в бассейн")))
        // The newest hundred refused texts stay.
        val suggestion = card(CardKind.SUGGESTION, admit(item("Кошку зовут Муся", FACT, PEOPLE)))
        store.dismissSuggestion(suggestion)
        assertEquals("Кошку зовут Муся", store.suggestionBook().refused.first().text)
        assertEquals(3, store.suggestionBook().refused.size)
    }

    @Test fun withoutTheSearchModel_onlyEqualTextCounts() {
        agree(LIFE)
        saved(admit(item("Покрасить забор на даче")))
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        instrumentation.runOnMainSync { SemanticRuntime.activityStopped() }
        try {
            nothing(admit(item("Покрасить забор на даче.")))
            saved(admit(item("Выкрасить забор на даче")))
        } finally { instrumentation.runOnMainSync { SemanticRuntime.activityStarted() } }
    }

    @Test fun theSameItemFromTwoReaders_isSavedOnce() {
        agree(LIFE)
        val results = runBlocking {
            List(4) { async(Dispatchers.IO) { store.admit(item(), turn(item()), "chat", account, System.currentTimeMillis()) } }.awaitAll()
        }
        assertEquals(1, results.count { it is Admission.Saved })
        assertEquals(1, goals().size)
    }

    @Test fun deletedChat_removesTheCard_keepsTheGoal() {
        agree(LIFE)
        val goal = checkNotNull(saved(admit(item())).record)
        card(CardKind.AGREEMENT, admit(item("Подготовить доклад", area = WORK)))
        val other = card(CardKind.AGREEMENT, admit(item("Отложить на отпуск", area = FINANCES), chat = "second"))
        store.dropChatSuggestions("chat")
        assertEquals(listOf(other), store.suggestionBook().pending)
        assertEquals(goal.id, goals().single().fact.id)
        assertNull(store.suggestionBook().inChat("chat"))
    }

    @Test fun aGuessWaitsAndIsNotShownInTheChat() {
        agree(LIFE)
        val guess = card(CardKind.GUESS, admit(item(stated = false)))
        assertNull(store.suggestionBook().inChat("chat"))
        assertEquals(emptyList<MemoryFact>(), store.list())
        nothing(admit(item(stated = false)))
        saved(answer(guess, CardChoice.Yes))
        assertEquals(1, goals().size)
    }

    @Test fun aChangeMovesTheGoal_andUndoRestoresIt() {
        agree(LIFE)
        val goal = checkNotNull(saved(admit(item(date = friday))).record).id
        fun goal() = goals().single()
        val wednesday = friday.plusDays(5)
        val moved = saved(admit(item("Перенести покраску на среду", CHANGE, quote = "перенеси на среду", date = wednesday, target = goal)))
        assertEquals(wednesday, goal().day)
        assertEquals("Покрасить забор", goal().fact.text)
        store.undo(moved, System.currentTimeMillis())
        assertEquals(friday, goal().day)

        val quiet = saved(admit(item("Не напоминать про забор", CHANGE, quote = "больше не напоминай про забор", target = goal, quiet = true)))
        assertTrue(goal().less)
        store.undo(quiet, System.currentTimeMillis())
        assertFalse(goal().less)

        val stop = saved(admit(item("Забор готов", STOP, quote = "забор готов", target = goal)))
        assertEquals(GoalState.FINISHED, goal().state)
        store.undo(stop, System.currentTimeMillis())
        assertTrue(goal().state != GoalState.FINISHED)
        assertTrue(runCatching { store.undo(stop, System.currentTimeMillis()) }.isFailure)
        // A day that does not agree with the words asks first.
        val asked = card(CardKind.DATE, admit(item("Перенести", CHANGE, quote = "перенеси на среду", date = friday, target = goal)))
        saved(answer(asked, CardChoice.Day(wednesday)))
        assertEquals(wednesday, goal().day)
        assertEquals(1, store.list().size)
    }

    @Test fun undoOfTheFirstDayAndTime_removesThem() {
        agree(LIFE)
        val goal = checkNotNull(saved(admit(item())).record).id
        fun goal() = goals().single { it.fact.id == goal }
        val quote = "пусть будет ${friday.format(numbers)} в 18:30"
        val dated = saved(admit(item("Назначить день", CHANGE, quote = quote, date = friday, time = LocalTime.of(18, 30), target = goal, quiet = true)))
        assertEquals(Triple(friday, LocalTime.of(18, 30), true), goal().run { Triple(day, time, less) })
        val now = System.currentTimeMillis()
        store.undo(dated, now)
        assertEquals(Triple(null, null, false), goal().run { Triple(day, time, less) })
        assertEquals(GoalState.ACTIVE, goal().state)
        assertEquals(now + 2 * 60_000L, goal().wakeAt)
        assertEquals(emptyList<SuggestionEntry>(), store.suggestionBook().recent.filter { it.id == dated.id })
        // Undo of a new time keeps the day that was there before.
        saved(admit(item("Назначить день", CHANGE, quote = quote, date = friday, target = goal)))
        val timed = saved(admit(item("Назначить время", CHANGE, quote = "в 9:15", time = LocalTime.of(9, 15), target = goal)))
        assertEquals(LocalTime.of(9, 15), goal().time)
        store.undo(timed, System.currentTimeMillis())
        assertEquals(friday to null, goal().day to goal().time)
        reopen()
        assertEquals(friday to null, goal().day to goal().time)
        // Undo of an older change keeps a later change of another value.
        val moved = saved(admit(item("Перенести", CHANGE, quote = "перенеси", date = friday.plusDays(7), target = goal)))
        saved(admit(item("Меньше", CHANGE, quote = "реже", target = goal, quiet = true)))
        store.undo(moved, System.currentTimeMillis())
        assertEquals(Triple(friday, null, true), goal().run { Triple(day, time, less) })
    }

    @Test fun aChangeNeedsAnOpenGoalOfAnAgreedArea() {
        agree(LIFE)
        val goal = checkNotNull(saved(admit(item())).record).id
        val stop = item("Забор готов", STOP, target = goal)
        nothing(admit(stop.copy(target = null)))
        nothing(admit(stop.copy(target = "unknown")))
        nothing(admit(item("Перенести", CHANGE, date = friday)))
        // The area of the goal counts, not the area that the model names.
        store.changeCloudRule(store.cloudRules().version, LIFE, null, CloudRule.device, account)
        agree(WORK)
        nothing(admit(stop.copy(area = WORK)))
        agree(LIFE)
        saved(admit(stop))
        nothing(admit(stop))
    }

    @Test fun anAnswerReachesTheQuestionOfTheGoal() {
        agree(LIFE)
        val goal = checkNotNull(saved(admit(item())).record).id
        val before = goals().single().occurrence
        admit(item("Забор деревянный", CHANGE, target = goal))
        assertTrue(goals().single().occurrence != before)
        val due = goals().single().wakeAt
        val run = checkNotNull(runBlocking { store.reserveRun(checkNotNull(due)) })
        assertEquals(listOf("Забор деревянный"), run.notes.map { it.text })
    }

    @Test fun theOldPageCannotSaveAnItemBeforeItsAgreement() {
        val card = card(CardKind.AGREEMENT, admit(item()))
        assertTrue(runCatching { store.acceptSuggestion(card, card.text, card.area) }.isFailure)
        assertEquals(emptyList<MemoryFact>(), store.list())
    }
}
