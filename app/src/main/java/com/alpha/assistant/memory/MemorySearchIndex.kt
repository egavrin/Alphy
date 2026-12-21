package com.alpha.assistant.memory

import com.alpha.assistant.semantic.Ranked
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SessionVectors
import com.alpha.assistant.semantic.cosine
import com.alpha.assistant.semantic.textChunks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private fun MemoryFact.excerpts(): List<String> {
    val target = listOf(details.subject, text, attachment?.text.orEmpty()).filter { it.isNotBlank() }
        .distinct().joinToString("\n").take(1100)
    return textChunks(target).take(3).map { target.substring(it.start, it.end) }
}

/** An explicit foreground scan. Edits invalidate one record. Leaving the app drops the entire RAM index. */
internal suspend fun MemoryStore.prepareRecall(access: MemoryAccess, progress: (Int, Int) -> Unit): Int = withContext(Dispatchers.IO) {
    val now = System.currentTimeMillis()
    val eligible = records(access.copy(areas = access.areas - MemoryArea.INBOX, purpose = LocalPurpose.RECALL))
        .filter { it.details.validAt(now) }.take(512)
    populate(eligible, eligible.size, progress)
}

private suspend fun MemoryStore.populate(candidates: List<MemoryFact>, maximum: Int, progress: (Int, Int) -> Unit): Int {
    val runtime = SemanticRuntime.get(app)
    val epoch = runtime.ticket()
    val database = app.getDatabasePath(name).absolutePath
    val pending = candidates.asSequence().filter { SessionVectors.get(database, it.id, it.revision) == null }
        .take(maximum).toList()
    var processed = 0
    progress(0, pending.size)
    for (batch in pending.chunked(8)) {
        runtime.checkActive(epoch)
        val excerpts = batch.map { it.excerpts() }
        val text = excerpts.flatten().distinct()
        val embedded = text.zip(runtime.documents(text)).toMap()
        runtime.checkActive(epoch)
        val context = currentCoroutineContext()
        transaction {
            for ((record, chunks) in batch.zip(excerpts)) {
                context.ensureActive()
                val current = read(record.id) ?: continue
                if (current.revision != record.revision || current.details.processing != Processing.READY ||
                    !current.details.validAt(System.currentTimeMillis()) || chunks.isEmpty()) continue
                require(current.details.space == record.details.space && current.details.area == record.details.area)
                synchronized(SessionVectors) {
                    if (runtime.ticket() != epoch) throw com.alpha.assistant.semantic.SemanticUnavailable()
                    SessionVectors.put(db.path!!, record.id, record.revision, chunks.map(embedded::getValue))
                }
                processed++
            }
        }
        progress(processed, pending.size)
    }
    return processed
}

/** Score every permitted indexed candidate. Bound new inference for an interactive query. */
internal suspend fun MemoryStore.rankPrivate(
    query: String, candidates: List<MemoryFact>, expandLimit: Int = 16,
): List<Ranked<MemoryFact>> {
    if (query.isBlank() || candidates.isEmpty()) return emptyList()
    require(expandLimit in 0..32)
    val runtime = SemanticRuntime.get(app)
    val epoch = runtime.ticket()
    if (expandLimit > 0) populate(candidates, expandLimit) { _, _ -> }
    val queries = runtime.queries(query)
    val database = app.getDatabasePath(name).absolutePath
    val ranked = candidates.mapNotNull { fact ->
        val vectors = SessionVectors.get(database, fact.id, fact.revision) ?: return@mapNotNull null
        val score = queries.maxOfOrNull { q -> vectors.maxOf { v -> cosine(q, v) } } ?: return@mapNotNull null
        Ranked(fact, score)
    }.sortedByDescending { it.score }
    runtime.checkActive(epoch)
    return ranked
}
