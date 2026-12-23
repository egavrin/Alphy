package com.alpha.assistant.memory

import com.alpha.assistant.memory.ItemKind.*
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SemanticUnavailable
import com.alpha.assistant.voice.Listener
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What the phone did with one item of the reader. */
internal sealed interface Admission {
    /** Saved. The receipt is the line with Undo. */
    data class Saved(val receipt: SuggestionEntry) : Admission
    data class Ask(val card: SuggestionEntry) : Admission
    data class Nothing(val reason: String) : Admission
}

/** Different goals with near words, such as two languages, score up to 0.895. A lower limit drops one of them with no message. */
private const val SAME_MEANING = 0.91f
/** The reader of a new message and the reader of the open turns can find the same item at one time. */
private val admitting = Mutex()
private val children = setOf(Listener.CHILD_4_6, Listener.CHILD_7_10, Listener.TEEN)
internal val TalkItem.startsWork get() = kind == GOAL || kind == PROMISE || kind == EVENT
private val TalkItem.changes get() = kind == CHANGE || kind == STOP
private val TalkItem.type get() = when (kind) {
    GOAL -> RecordType.GOAL
    EVENT -> if (RecordType.EVENT in area.types) RecordType.EVENT else RecordType.COMMITMENT
    PROMISE -> RecordType.COMMITMENT
    PREFERENCE -> if (area == MemoryArea.ME) RecordType.PREFERENCE else RecordType.FACT
    else -> RecordType.FACT
}
private fun stale(): Nothing = throw MemoryRequestInvalidatedException()

/** Checks one item of the reader, and then saves it, asks one question, or drops it. */
internal suspend fun MemoryStore.admit(item: TalkItem, turn: TalkTurn, chat: String, account: MemoryRecipient, now: Long): Admission =
    withContext(Dispatchers.IO) {
        val quote = normalizedFact(item.quote)
        when {
            turn.appAuthored || turn.id != item.turn || quote.none(Char::isLetterOrDigit) || quote !in normalizedFact(turn.text) ->
                return@withContext Admission.Nothing("source")
            hasSecret(item.text) || hasSecret(item.quote) -> return@withContext Admission.Nothing("secret")
        }
        admitting.withLock {
            if (!item.changes && repeatsMeaning(item, now)) Admission.Nothing("repeated")
            else transaction {
                // The owner can turn the switch off while the reader works.
                if (!goalsEnabled() || connectedAccount() != account) Admission.Nothing("account")
                else Place(this@admit, this, chat, account, now).place(item, otherSpeaker = turn.spoken && turn.listener in children)
            }
        }.also { if (it is Admission.Saved) planWork() }
    }

/** The tap of the owner on [card]. The next question of the same item can follow. An old card throws [MemoryRequestInvalidatedException]. */
internal suspend fun MemoryStore.answer(card: SuggestionEntry, choice: CardChoice, account: MemoryRecipient, now: Long): Admission =
    withContext(Dispatchers.IO) {
        admitting.withLock {
            transaction {
                if (actionSession == null || connectedAccount() != account || card !in journal().pending) stale()
                val place = Place(this@answer, this, card.chat, account, now)
                val item = card.item
                when (choice) {
                    CardChoice.NotNow -> {
                        if (card.kind == CardKind.AGREEMENT) decline(card.area, now)
                        remove { it == card || card.kind == CardKind.AGREEMENT && it.kind == CardKind.AGREEMENT && it.area == card.area }
                        Admission.Nothing("not now")
                    }
                    CardChoice.No -> {
                        remove { it == card }
                        refuse(card.text, card.area, item?.kind ?: FACT)
                        Admission.Nothing("refused")
                    }
                    CardChoice.Yes -> when {
                        card.kind == CardKind.AGREEMENT || card.kind == CardKind.DATE -> stale()
                        // A reviewed replacement of an older fact, or an item of the search model on this phone.
                        item == null || card.previous != null -> {
                            acceptSuggestion(card, card.text, card.area)
                            Admission.Nothing("accepted")
                        }
                        else -> {
                            remove { it == card }
                            place.place(item.copy(stated = true), accepted = card.kind == CardKind.SUGGESTION)
                        }
                    }
                    is CardChoice.Day -> {
                        if (card.kind != CardKind.DATE || item == null) stale()
                        remove { it == card }
                        place.place(item.copy(date = choice.date, otherDate = null), dated = true)
                    }
                    is CardChoice.Allow -> {
                        if (card.kind != CardKind.AGREEMENT) stale()
                        changeAreas(null, choice.areas.filterTo(mutableSetOf()) { areaState(it, account, now) != AreaState.AGREED },
                            CloudRule(CloudMode.PROACTIVE, account, now, choice.includeSaved), account)
                        val open = journal().pending.filter { it.kind == CardKind.AGREEMENT && it.area in choice.areas }
                        remove { it in open }
                        // The oldest item gets the oldest receipt.
                        val results = open.reversed().associateWith { waiting ->
                            Place(this@answer, this, waiting.chat, account, now).place(checkNotNull(waiting.item), dated = true)
                        }
                        results[card] ?: Admission.Ask(card)
                    }
                }
            }
        }.also {
            if (choice is CardChoice.Allow && !goalsEnabled()) setGoalsEnabled(true)
            planWork()
        }
    }

/** With the switch off, a question about a goal waits in the store, and no screen has it. */
internal fun MemoryStore.shown(pending: List<SuggestionEntry>) =
    if (preferences.goalsOn) pending else pending.filterNot { it.item?.startsWork == true }

/** Takes back one saved item. The refused words do not come back. */
internal fun MemoryStore.undo(receipt: SuggestionEntry, now: Long) {
    transaction {
        val book = journal()
        val entry = book.recent.find { it.id == receipt.id }
        if (actionSession == null || entry == null) stale()
        val item = entry.item
        val fact = checkNotNull(entry.record)
        when (item?.kind) {
            null -> { undoSuggestion(entry); return@transaction }
            STOP -> reopenGoal(fact.id, now)
            CHANGE -> {
                val before = checkNotNull(entry.before)
                val goal = agentGoals(now).find { it.fact.id == fact.id } ?: stale()
                // A later change of another value stays. A time without a day has no meaning.
                val day = if (item.date != null) before.day else goal.day
                val time = if (item.time != null) before.time else goal.time
                restoreGoal(fact.id, Before(day, time.takeIf { day != null }, if (item.quiet) before.less else goal.less), now)
            }
            else -> {
                rememberDeletion(requireRevision(fact.id, fact.revision))
                refuse(fact.text, fact.details.area, item.kind)
            }
        }
        saveBook(journal().let { next -> next.copy(recent = next.recent.filterNot { it.id == entry.id }) })
    }
    goalsChanged()
    planWork()
}

/** The item is already saved. A schedule that fails here is made again at the next start. */
private fun MemoryStore.planWork() {
    try {
        AgentJobs.plan(this)
        MemoryJobs.reschedule(this)
    } catch (_: RuntimeException) { }
}

private fun VaultSession.remove(gone: (SuggestionEntry) -> Boolean) = journal().let { saveBook(it.copy(pending = it.pending.filterNot(gone))) }

private fun TalkItem.sameDay(day: LocalDate?) = date == null || day == null || date == day

/** Saved records of the area with their days. A finished goal can start again. */
private fun VaultSession.known(store: MemoryStore, item: TalkItem, now: Long): List<Pair<MemoryFact, LocalDate?>> {
    val goals = store.agentGoals(now).associateBy { it.fact.id }
    return store.records(MemoryAccess(areas = setOf(item.area))).filter { it.details.validAt(now) && goals[it.id]?.state != GoalState.FINISHED }
        .map { fact -> fact to (goals[fact.id]?.day ?: (fact.details.commitment?.dueAt ?: fact.details.observedAt)?.let(::localDay)) }
}
private fun localDay(time: Long) = java.time.Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()

/** The same item in other words: a saved, a waiting, or a refused one of the same area and kind. */
private suspend fun MemoryStore.repeatsMeaning(item: TalkItem, now: Long): Boolean {
    // "I live in A" and "I live in B" are near in meaning, and the second one corrects the first one.
    val slot = factSlot(item.text)
    fun corrects(text: String) = slot != null && factSlot(text) == slot
    val (facts, texts) = transaction {
        val book = journal()
        val facts = known(this@repeatsMeaning, item, now)
            .filter { (fact, day) -> fact.details.type == item.type && item.sameDay(day) && !corrects(fact.text) }
        val waiting = book.pending.filter { it.area == item.area && (it.item?.kind ?: FACT) == item.kind && item.sameDay(it.item?.date) &&
            !corrects(it.text) }
        facts.map { it.first }.sortedByDescending { it.savedAt } to
            waiting.map { it.text } + book.refused.filter { it.area == item.area && it.kind == item.kind }.map { it.text }
    }
    return try {
        // shortcut: rankPrivate reads at most 32 new records in one call; raise it if an area gets more records of one kind in one session.
        rankPrivate(item.text, facts, 32).any { it.score >= SAME_MEANING } ||
            SemanticRuntime.get(app).rank(item.text, texts, { it }).any { it.score >= SAME_MEANING }
    } catch (_: SemanticUnavailable) { false }
}

/** Puts one item in its place in the transaction of [vault]. Each parameter of [place] says which question the owner already answered. */
private class Place(
    val store: MemoryStore, val vault: VaultSession, val chat: String?, val account: MemoryRecipient, val now: Long,
) {
    fun place(item: TalkItem, otherSpeaker: Boolean = false, dated: Boolean = false, accepted: Boolean = false): Admission {
        val goal = if (item.changes) store.agentGoals(now).find { it.fact.id == item.target && it.state != GoalState.FINISHED }
            ?: return Admission.Nothing("target") else null
        // The model can name another area for a goal. The own area of the goal has the agreement.
        val placed = if (goal == null) item else item.copy(area = goal.fact.details.area)
        val book = vault.journal()
        val state = store.areaState(placed.area, account, now)
        when {
            state == AreaState.MANUAL || state != AreaState.AGREED && (goal != null || !book.rules.cloud) -> return Admission.Nothing("area")
            state == AreaState.DECLINED && placed.startsWork -> return Admission.Nothing("declined")
            goal == null && repeats(placed, book) -> return Admission.Nothing("repeated")
        }
        return when {
            !placed.stated -> ask(CardKind.GUESS, placed)
            otherSpeaker && placed.area != MemoryArea.LEARNING -> ask(CardKind.IS_IT_YOU, placed)
            !dated && !clear(placed) -> ask(CardKind.DATE, placed)
            goal != null -> change(goal, placed)
            placed.startsWork -> if (state == AreaState.AGREED) save(placed) else ask(CardKind.AGREEMENT, placed)
            else -> remember(placed, accepted || state == AreaState.AGREED || book.rules.mode(placed.area) == RememberMode.AUTOMATIC)
        }
    }

    private fun repeats(item: TalkItem, book: SuggestionBook): Boolean {
        val text = normalizedFact(item.text)
        return vault.ignored(item.text) || book.pending.any { it.area == item.area && normalizedFact(it.text) == text && item.sameDay(it.item?.date) } ||
            vault.known(store, item, now).any { (fact, day) -> normalizedFact(fact.text) == text && item.sameDay(day) }
    }

    /** A day in the past is no day for work. An event can be over. */
    private fun clear(item: TalkItem): Boolean {
        val date = item.date ?: return true
        if (item.kind == FACT || item.kind == PREFERENCE) return true
        return item.otherDate == null && agrees(item.quote, date, item.time) && (item.kind == EVENT || date >= localDay(now))
    }

    private fun entry(item: TalkItem, kind: CardKind = CardKind.SUGGESTION, previous: MemoryFact? = null) =
        SuggestionEntry(UUID.randomUUID().toString(), chat, now, MemoryProposal(item.text, item.area, account.provider), previous, kind = kind, item = item)

    private fun ask(kind: CardKind, item: TalkItem, previous: MemoryFact? = null): Admission {
        val book = vault.journal()
        if (book.pending.size >= CAPACITY) return Admission.Nothing("full")
        val card = entry(item, kind, previous)
        vault.saveBook(book.copy(pending = listOf(card) + book.pending))
        return Admission.Ask(card)
    }

    private fun receipt(item: TalkItem, fact: MemoryFact, before: Before? = null): Admission {
        // The record keeps the words, so the receipt holds no second copy.
        val receipt = entry(item.copy(text = fact.text, quote = "")).copy(record = fact, before = before)
        val book = vault.journal()
        vault.saveBook(book.copy(recent = (listOf(receipt) + book.recent).take(CAPACITY)))
        return Admission.Saved(receipt)
    }

    /** A fact that can replace an older one needs the owner, as in [receiveSuggestions]. */
    private fun remember(item: TalkItem, permitted: Boolean): Admission {
        val slot = factSlot(item.text)
        val conflicts = if (slot == null) emptyList() else store.records(MemoryAccess(areas = setOf(item.area)))
            .filter { it.details.validAt(now) && factSlot(it.text) == slot }
        return if (permitted && conflicts.isEmpty()) save(item)
            else ask(CardKind.SUGGESTION, item, conflicts.singleOrNull()?.takeIf { it.learned() })
    }

    private fun save(item: TalkItem): Admission {
        val day = item.date
        val over = day != null && day < localDay(now)
        val due = day?.takeIf { !over && (item.time != null || item.kind == PROMISE) }?.at(item.time ?: LocalTime.of(9, 0))
        val commitment = when {
            due != null && item.type in MemoryDetails.schedulable -> Commitment(dueAt = due)
            // Without a time of day, the goal has the day, so that one day gives one notice.
            item.type == RecordType.COMMITMENT -> Commitment(condition = item.text.take(320))
            else -> null
        }
        val details = MemoryDetails(item.area, item.type, origin = Origin.MESSAGE, confirmed = true, privateHistory = true, commitment = commitment,
            observedAt = day?.takeIf { item.kind == EVENT && over }?.at(item.time ?: LocalTime.MIDNIGHT))
        val fact = vault.write(MemoryFact(UUID.randomUUID().toString(), item.text, MemorySource.TALK, 1, now, details.kind, details = details), true)
        if (item.startsWork && !(item.kind == EVENT && (day == null || over)))
            store.startGoal(fact, item.alsoReads + item.area, day, item.time.takeIf { day != null }, now)
        return receipt(item, fact)
    }

    private fun change(goal: AgentGoal, item: TalkItem): Admission {
        val before = Before(goal.day, goal.time, goal.less)
        when {
            item.kind == STOP -> store.finishGoal(goal.fact.id, now)
            item.date != null || item.quiet || item.time != null && goal.day != null ->
                store.changeGoal(goal.fact.id, null, item.date, item.time, true.takeIf { item.quiet }, now)
            else -> {
                store.answerGoal(goal.fact.id, item.text, now)
                return Admission.Nothing("answer")
            }
        }
        return receipt(item, goal.fact, before)
    }

    private fun LocalDate.at(time: LocalTime) = atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}
