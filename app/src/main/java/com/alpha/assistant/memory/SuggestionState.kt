package com.alpha.assistant.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Bind discovery to the submitted turn, account, profile, foreground session and exact policy. */
internal class SuggestionTurn(
    val chat: String?, val text: String, val rules: RememberRules, val account: MemoryRecipient?,
    val consent: Long, val generation: Long,
)

internal class SuggestionState(private val page: MemoryPageState, private val scope: CoroutineScope) {
    private val store get() = page.store
    private val generation = AtomicLong()
    private val serial = Mutex()
    var book by mutableStateOf(SuggestionBook())
        private set
    var ready by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var editing by mutableStateOf<SuggestionEntry?>(null)
        private set
    var text by mutableStateOf("")
    var area by mutableStateOf(MemoryArea.ME)
    var testing by mutableStateOf(false)
        private set
    var notice by mutableStateOf<Int?>(null)
        private set
    private var expiry: Job? = null
    val available get() = ready && !page.temporary && page.space.id == SELF && store.actionSession != null

    private suspend fun publish(read: () -> SuggestionBook) = serial.withLock {
        val next = withContext(Dispatchers.IO) { read() }
        if (book != next) {
            book = next
            expiry?.cancel()
            val earliest = (next.pending + next.recent).minOfOrNull { it.created }
            expiry = earliest?.let { time ->
                scope.launch {
                    delay((time + SUGGESTION_LIFETIME - System.currentTimeMillis()).coerceAtLeast(1L))
                    expiry = null
                    restore()
                }
            }
        }
        ready = true
        if (editing != null && editing !in next.pending) close()
    }

    suspend fun restore(chats: Set<String>? = null) {
        try {
            publish {
                when {
                    !store.app.getDatabasePath(store.name).exists() -> SuggestionBook()
                    chats != null -> store.keepChatSuggestions(chats)
                    else -> store.suggestionBook()
                }
            }
        } catch (error: CancellationException) { throw error }
        catch (_: RuntimeException) { ready = false }
    }

    fun turn(chat: String?, text: String): SuggestionTurn? {
        val rules = book.rules
        if (!available || busy || !(rules.local || rules.cloud && chat != null) ||
            statements(text).none(rules::accepts)) return null
        return SuggestionTurn(chat,text,rules,if (chat == null) null else page.recipient,
            store.approvalGeneration,generation.get())
    }

    private fun current(turn: SuggestionTurn) =
        turn.consent == store.approvalGeneration && turn.generation == generation.get()
    fun eligible(turn: SuggestionTurn) = available && current(turn) && book.rules.version == turn.rules.version &&
        (turn.chat == null || page.recipient == turn.account)
    fun hide(item: SuggestionEntry) = change { store.hideReceipt(item) }
    fun inChat(chat: String?): SuggestionEntry? {
        if (!available || chat == null) return null
        val draft = book.pending.firstOrNull { it.chat == chat }
        val receipt = book.recent.firstOrNull { it.chat == chat } ?: return draft
        // Newer saves must surface Undo even if an earlier suggestion is still waiting for review.
        return if (draft == null || receipt.created >= draft.created) receipt else draft
    }

    fun close() {
        editing = null
        if (testing) generation.incrementAndGet()
        testing = false
        text = ""
        notice = null
    }

    fun invalidate() {
        generation.incrementAndGet()
        close()
    }

    fun review(item: SuggestionEntry) {
        if (available && !busy && item in book.pending) {
            notice = null
            text = item.text
            area = item.area
            editing = item
        }
    }

    fun tryLocal() {
        if (available && !busy && book.rules.local) {
            notice = null
            text = ""
            testing = true
        }
    }

    private fun change(refresh: Boolean = false, write: () -> SuggestionBook) {
        if (!available || busy) return
        busy = true
        notice = null
        scope.launch {
            try {
                publish(write)
                if (refresh) page.refresh()
            } catch (error: CancellationException) {
                throw error
            } catch (_: RuntimeException) {
                restore()
                notice = R.string.res_review_changed
            } finally { busy = false }
        }
    }

    fun configure(rules: RememberRules) {
        if (!available || busy) return
        invalidate()
        change { store.changeSuggestions(rules) }
    }
    fun dismiss(item: SuggestionEntry) = change { store.dismissSuggestion(item) }
    fun accept(item: SuggestionEntry, text: String, area: MemoryArea) =
        change(refresh = true) { store.acceptSuggestion(item,text,area) }
    fun undo(item: SuggestionEntry) = change(refresh = true) { store.undoSuggestion(item) }

    fun forgetChat(chat: String) {
        generation.incrementAndGet()
        if (editing?.chat == chat) close()
        scope.launch {
            try {
                if (store.app.getDatabasePath(store.name).exists()) publish { store.dropChatSuggestions(chat) }
            } catch (error: CancellationException) { throw error }
            catch (_: RuntimeException) { ready = false }
        }
    }

    fun analyze(text: String) {
        if (!testing || busy) return
        val turn = turn(null,text)
        if (turn == null) { notice = R.string.suggest_no_matches; return }
        busy = true
        notice = null
        discover(turn,null) { testing }
    }

    fun discover(turn: SuggestionTurn, remote: MemoryProposal?, stillPresent: () -> Boolean) {
        scope.launch {
            val offline = turn.chat == null
            try {
                if (!eligible(turn) || !stillPresent()) return@launch
                val cloud = remote?.takeIf { turn.rules.cloud && it.provider != null && it.provider == turn.account?.provider }
                val local = try {
                    withContext(Dispatchers.Default) { localProposals(store.app,turn.text,turn.rules) }
                } catch (error: CancellationException) { throw error }
                catch (_: Exception) {
                    if (offline) { notice = R.string.suggest_unavailable; return@launch }
                    emptyList()
                }
                if (!eligible(turn) || !stillPresent()) return@launch
                val items = local + listOfNotNull(cloud)
                val before = book
                if (items.isNotEmpty()) {
                    val context = currentCoroutineContext()
                    publish {
                        store.receiveSuggestions(turn.rules.version,turn.chat,turn.text,items) {
                            context.isActive && current(turn)
                        }
                    }
                    if (book.recent != before.recent && page.facts != null) page.refresh()
                }
                if (offline) {
                    if (book.pending == before.pending) notice = R.string.suggest_no_matches else close()
                }
            } catch (error: CancellationException) { throw error }
            catch (_: RuntimeException) {
                if (offline && testing) notice = R.string.suggest_unavailable
            } finally {
                if (offline) busy = false
            }
        }
    }
}
