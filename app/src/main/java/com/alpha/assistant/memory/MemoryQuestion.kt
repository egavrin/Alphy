package com.alpha.assistant.memory

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.R
import com.alpha.assistant.data.Draft
import com.alpha.assistant.semantic.SemanticUnavailable
import com.alpha.assistant.ui.ComposerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class MemoryPassage(val record: MemoryFact, val passage: String)

/** A private turn shares the composer and local dictation, never the chat draft, provider or history. */
internal class MemoryQuestion(
    val source: MemoryFact?,
    private val store: MemoryStore,
    private val scope: CoroutineScope,
) {
    val composer = ComposerState(2_000, ::submit, ::cancel)
    var prompt by mutableStateOf("")
        private set
    var passages by mutableStateOf<List<MemoryPassage>>(emptyList())
        private set
    var notice by mutableStateOf<Int?>(null)
        private set
    private var job: Job? = null

    fun cancel() {
        job?.cancel() ?: return
        job = null
        notice = R.string.res_search_stopped
        composer.busy = false
    }

    private fun submit() {
        if (composer.busy || !composer.active) return
        val query = composer.draft.text.trim().ifBlank { return }
        composer.busy = true
        prompt = query
        notice = null
        passages = emptyList()
        job = scope.launch {
            try {
                passages = withContext(Dispatchers.IO) { findPassages(query) }
                if (passages.isEmpty()) notice = R.string.res_local_empty
                composer.draft = Draft()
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

    private suspend fun findPassages(query: String): List<MemoryPassage> {
        val records = if (source != null) listOf(store.current(source)) else store.list()
        val words = tokens(query)
        val hits = records.mapNotNull { fact ->
            val title = fact.title
            val candidates = sequenceOf(fact.text, fact.attachment?.text.orEmpty(), fact.attachment?.name.orEmpty())
                .flatMap { it.lineSequence() }
                .map { it.trim() }.filter { it.isNotBlank() }.flatMap { it.chunked(440).asSequence() }
            val best = candidates.map { passage ->
                val found = tokens(passage)
                val score = if (passage.contains(query, ignoreCase = true)) Int.MAX_VALUE else words.count(found::contains)
                score to passage
            }.maxByOrNull { it.first }
            best?.takeIf { it.first > 0 }?.let { (score, excerpt) ->
                // The source link already names the record. A title match should reveal the note below it.
                val passage = if (excerpt == title) fact.body.trim().take(440).ifBlank { excerpt } else excerpt
                score to MemoryPassage(fact, passage)
            }
        }.sortedByDescending { it.first }.take(3).map { it.second }
        val matches = when {
            hits.isNotEmpty() -> hits
            source != null -> emptyList()
            else -> try {
                store.search(query, 0.82f, 3).map { MemoryPassage(it, it.text.take(440)) }
            } catch (_: SemanticUnavailable) {
                emptyList()
            }
        }
        return matches.onEach { store.current(it.record) }
    }

    private fun tokens(text: String) = words.findAll(text.lowercase()).map { it.value }
        .filter { (it.length > 2 || it.any(Char::isDigit)) && it !in ignored }.toSet()

    private companion object {
        val words = Regex("""[\p{L}\p{N}]+""")
        val ignored = setOf("the", "what", "which", "who", "where", "when", "how", "with", "and", "does", "was",
            "are", "for", "that", "from", "что", "как", "когда", "где", "кто", "какой", "какие", "мне", "для", "это", "или", "мой", "моя")
    }
}
