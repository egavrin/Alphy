package com.alpha.assistant.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import com.alpha.assistant.data.Draft
import com.alpha.assistant.ui.ComposerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class MemoryPassage(val record: MemoryFact, val passage: String, val page: Int? = null)

/** A private turn shares the composer and local dictation, never the chat draft, provider or history. */
internal class MemoryQuestion(
    val source: MemoryFact?,
    private val store: MemoryStore,
    private val scope: CoroutineScope,
    initialAccess: MemoryAccess = MemoryAccess(),
) {
    var access by mutableStateOf(initialAccess)
        private set
    var related by mutableStateOf(false)
        private set

    fun changeScope(areas: Set<MemoryArea>, includeRelated: Boolean = false) {
        if (composer.busy || areas.isEmpty()) return
        if (source == null) require(MemoryArea.INBOX !in areas && !includeRelated)
        else require(areas == setOf(source.details.area) && (!includeRelated ||
            source.details.entityId != null && source.details.type == source.details.area.entityType))
        expiry?.cancel()
        access = access.copy(areas = areas, entityId = if (includeRelated) source?.details?.entityId else null)
        related = includeRelated
        prompt = ""
        notice = null
        passages = emptyList()
    }

    val composer = ComposerState(2_000, ::submit, ::cancel)
    var prompt by mutableStateOf("")
        private set
    var passages by mutableStateOf<List<MemoryPassage>>(emptyList())
        private set
    var notice by mutableStateOf<Int?>(null)
        private set
    private var job: Job? = null

    private var expiry: Job? = null

    fun checkTime() {
        expiry?.cancel()
        if (passages.isEmpty()) return
        val deadline = (passages.mapNotNull { it.record.details.validUntil } + listOfNotNull(source?.details?.validUntil))
            .minOrNull() ?: return
        val remaining = deadline - System.currentTimeMillis()
        if (remaining <= 0) {
            passages = emptyList()
            notice = R.string.res_local_changed
        } else expiry = scope.launch { delay(remaining); checkTime() }
    }

    fun cancel() {
        expiry?.cancel()
        job?.cancel() ?: return
        job = null
        notice = R.string.res_search_stopped
        composer.busy = false
    }

    /** The same question in more areas. */
    fun searchAgain(areas: Set<MemoryArea>) {
        val query = prompt
        changeScope(areas)
        search(query)
    }

    private fun submit() { search(composer.draft.text.trim()) }

    private fun search(query: String) {
        if (composer.busy || !composer.active || query.isBlank()) return
        expiry?.cancel()
        composer.busy = true
        prompt = query
        notice = null
        passages = emptyList()
        job = scope.launch {
            try {
                passages = withContext(Dispatchers.IO) { findPassages(query) }
                if (passages.isEmpty()) notice = R.string.res_local_empty
                else checkTime()
                if (composer.draft.text.trim() == query) composer.draft = Draft()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: MemoryStoreException) {
                notice = R.string.res_local_changed
            } catch (_: RuntimeException) {
                notice = R.string.memory_load_failed
            } finally {
                if (job === coroutineContext[Job]) {
                    job = null
                    composer.busy = false
                }
            }
        }
    }

    private suspend fun findPassages(query: String): List<MemoryPassage> =
        store.recall(query, access, source.takeUnless { related })
}
