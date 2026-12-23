package com.alpha.assistant.memory

import android.content.Context
import android.util.Log
import androidx.core.content.edit
import com.alpha.assistant.cloud.AiModels
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.OpenGoal
import com.alpha.assistant.cloud.TalkReader
import com.alpha.assistant.cloud.cloudKey
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.VoiceSettings
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val DAILY_READS = 20
private const val TURNS = 20
private const val GOALS = 40
/** An older turn is no open talk any more. */
private const val OPEN_TIME = 7 * MemoryAgenda.DAY
/** A turn after a message waits this long for its answer path and the next message. */
internal const val READ_DELAY = 10 * 60_000L
internal const val READ_AFTER_VOICE = 30_000L

/** The mark in [Message.receivedBy]. */
internal val MemoryRecipient.mark get() = "${provider.id}:$generation"

/** Only the plain words of the owner are a source: no file, no screen text, no text of the app, and no answer that used Memory. */
internal val Message.isTalk get() = role == "user" && provenance == MessageProvenance.CLEAN && attachments.isEmpty() && screenContext == null &&
    !appAuthored && text.isNotBlank() && !keepsOut(text)
internal fun Message.talkTurn(listener: Listener) = TalkTurn(id, text, byVoice, listener, appAuthored)

/**
 * The switch of the goals says if the reader works, also before the first agreement: the reader finds the first goal.
 * With "Remember from chat" off, it works only for agreed areas.
 */
internal fun MemoryStore.readsTalk(account: MemoryRecipient): Boolean {
    if (!goalsEnabled() || connectedAccount() != account) return false
    if (!app.getDatabasePath(name).exists()) return true
    return transaction {
        val areas = cloudRules()
        journal().rules.cloud || areas.areas.keys.any { areas.agreed(it, account) }
    }
}

/** Turns that a reader request holds now, in the open chat or in the job. */
private val reading = ConcurrentHashMap.newKeySet<String>()

/**
 * One reader request for [turns], each with the id of its chat, and the admission of its items. [present] is asked before the transfer and
 * before each save. False: no reader answered, so the turns stay open. A failed request throws.
 */
internal suspend fun MemoryStore.readTalk(
    provider: ChatProvider, key: String, session: CloudSession, turns: List<Pair<String, TalkTurn>>, account: MemoryRecipient, at: Long,
    beforeSend: () -> Boolean = { true }, present: (chat: String, turn: String) -> Boolean,
): Boolean = withContext(Dispatchers.IO) {
    val ids = turns.map { it.second.id }
    val held = ids.filter(reading::add)
    try {
        if (held.size < ids.size || !readsTalk(account)) return@withContext false
        val rules = if (app.getDatabasePath(name).exists()) cloudRules() else null
        val goals = if (rules == null) emptyList() else agentGoals().filter { it.state != GoalState.FINISHED && rules.agreed(it.fact.details.area, account) }
            // The owner can keep one goal of an agreed area from the service.
            .filter { rules?.records?.get(it.fact.id)?.rule?.mode != CloudMode.DEVICE }
            .takeLast(GOALS).mapIndexed { index, goal -> "g${index + 1}" to goal }
        val open = goals.map { (ref, goal) ->
            val question = goal.result?.takeIf { it.kind == ResultKind.QUESTION }?.question ?: goal.result?.afterDate?.takeIf { goal.state == GoalState.NEXT }
            OpenGoal(ref, goal.fact.text, goal.day, question)
        }
        val words = turns.map { it.second }
        val call = TalkReader.call(words, open, Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())) {
            turns.all { (chat, turn) -> present(chat, turn.id) } && readsTalk(account) && beforeSend()
        }
        val answer = provider.single(key, call, session) ?: return@withContext false
        for (item in TalkReader.parse(answer, words)) {
            val (chat, turn) = turns.first { it.second.id == item.turn }
            if (!present(chat, turn.id)) continue
            admit(item.copy(target = item.target?.let { ref -> goals.find { it.first == ref }?.second?.fact?.id }), turn, chat, account, System.currentTimeMillis())
            // The owner deleted the chat during the save. Its card must not stay.
            if (!present(chat, turn.id)) dropChatSuggestions(chat)
        }
        // A temporary chat or another account began during the call: the items had no place, so the turns stay open.
        readsTalk(account)
    } finally { reading -= held.toSet() }
}

/** Reads the turns that have no reader result. */
internal suspend fun readOpenTurns(context: Context, now: Long) = withContext(Dispatchers.IO) {
    val app = context.applicationContext
    if (!app.getDatabasePath("alpha-memory.db").exists() || !app.getDatabasePath("alpha.db").exists()) return@withContext
    val keys = SecureKeyStore(app)
    val done = MemoryStore(app).use { store ->
        ShellStore(app).use { chats ->
            readOpenTurns(chats, store, CloudChatProvider(keys, AiModels(app), SecureKeyStore.exa(app), AgentJobs.endpoints(app)), { keys.cloudKey(app) },
                VoiceSettings(app).listener, now)
        }
    }
    if (!done) AgentJobs.readLater(app, READ_DELAY)
}

/** False: a request failed, so its turns wait for a later call. */
internal suspend fun readOpenTurns(
    chats: ShellStore, store: MemoryStore, provider: ChatProvider, key: () -> String, listener: Listener, now: Long,
): Boolean {
    val account = store.connectedAccount() ?: return true
    val rules = store.cloudRules()
    if (!store.goalsEnabled() || rules.areas.keys.none { rules.agreed(it, account) }) return true
    fun day(message: Message) = Instant.ofEpochMilli(message.createdAt).atZone(ZoneId.systemDefault()).toLocalDate()
    val open = chats.searchConversations().filterNot(Conversation::temporary).flatMap { chat -> chat.messages.map { chat.id to it } }
        .filter { (_, it) -> it.isTalk && !it.talkRead && it.receivedBy == account.mark && now - it.createdAt in 0 until OPEN_TIME && it.id !in reading }
        .sortedBy { it.second.createdAt }
    // "Tomorrow" counts from the day of the words, so each day gets its own request.
    for (group in open.groupBy { day(it.second) }.values.flatMap { it.chunked(TURNS) }) {
        if (store.readsLeft(now) == 0) return true
        fun present(chat: String, turn: String) = chats.searchConversations(chat).singleOrNull()?.takeIf { !it.temporary }
            ?.messages?.any { it.id == turn && !it.talkRead } == true
        val session = CloudSession()
        try {
            val read = store.readTalk(provider, key(), session, group.map { (chat, message) -> chat to message.talkTurn(listener) }, account,
                group.last().second.createdAt, beforeSend = { store.countRead(now) }, present = ::present)
            if (!read) continue
            for ((chat, messages) in group.groupBy({ it.first }, { it.second.id })) chats.markTalkRead(chat, messages.toSet())
        } catch (cancelled: CancellationException) {
            session.cancel()
            throw cancelled
        } catch (failure: Exception) {
            logReader(failure)
            return false
        }
    }
    return true
}

/** The log gets the kind of the failure and no text. */
internal fun logReader(failure: Exception) {
    Log.w("AlphyReader", "read failed: ${(failure as? CloudFailure)?.code ?: failure.javaClass.simpleName}")
}

private fun localDay(now: Long) = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate().let(LocalDate::toString)
private fun MemoryStore.readsLeft(now: Long) =
    if (preferences.getString("reader-day", null) != localDay(now)) DAILY_READS else (DAILY_READS - preferences.getInt("reader-calls", 0)).coerceAtLeast(0)
private fun MemoryStore.countRead(now: Long): Boolean {
    val left = readsLeft(now)
    if (left > 0) preferences.edit(commit = true) { putString("reader-day", localDay(now)); putInt("reader-calls", DAILY_READS - left + 1) }
    return left > 0
}
