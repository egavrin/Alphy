package com.alpha.assistant.memory

import android.graphics.BitmapFactory
import com.alpha.assistant.memory.capture.transcribeMemoryAudio
import com.alpha.assistant.memory.connectors.ConnectorKind
import com.alpha.assistant.memory.connectors.ConnectorSnapshot
import com.alpha.assistant.memory.connectors.ConnectorSource
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class ForgottenSource : IllegalStateException("This source was removed from Memory.")

internal class ReviewedDocument(val summary: String, val file: MemoryAttachment, val details: MemoryDetails)

/** Commit original bytes and the pending job together. The original, not its name or URI, identifies a duplicate. */
internal fun MemoryStore.capture(
    filename: String, mime: String, bytes: ByteArray, access: MemoryAccess, reAdd: Boolean = false,
    reviewed: ReviewedDocument? = null,
): MemoryFact {
    require(mime in setOf("text/plain", "text/markdown", "application/pdf", "audio/wav", "image/jpeg"))
    require(filename.isNotBlank() && filename.length <= 160)
    require(bytes.size in 1..MAX_ORIGINAL_BYTES)
    val identity = originalIdentity(bytes)
    return transaction {
        val scope = space(access.space)
        val area = access.areas.intersect(scope.areas).singleOrNull() ?: MemoryArea.INBOX
        require(area in access.areas && area in scope.areas)
        fromSource(scope.id, identity)?.let {
            require(access.permits(it))
            return@transaction it
        }
        val id = UUID.randomUUID().toString()
        if (!reAdd && isForgotten(id, scope.id, identity)) throw ForgottenSource()
        val origin = when (mime) {
            "audio/wav" -> Origin.RECORDING
            "image/jpeg" -> Origin.CAMERA
            else -> Origin.DOCUMENT
        }
        val data = if (reviewed == null) MemoryDetails(area, RecordType.DOCUMENT, scope.id, origin = origin,
            sourceId = identity, processing = Processing.PENDING)
        else {
            require(reviewed.details.area == area && reviewed.details.space == scope.id && origin == Origin.DOCUMENT)
            require(reviewed.file.name == filename && reviewed.file.mime == mime && reviewed.file.text.isNotBlank())
            reviewed.details.copy(origin = origin, sourceId = identity, processing = Processing.READY, disclosure = Disclosure.LOCAL_ONLY)
        }
        val fact = MemoryFact(id, reviewed?.summary ?: filename, MemorySource.EXPLICIT_SAVE_COMMAND, 1, System.currentTimeMillis(),
            data.kind, reviewed?.file ?: MemoryAttachment("", filename, mime, "", false), data)
        write(fact, true)
        putOriginal(id, bytes)
        fact
    }
}

internal fun MemoryStore.original(fact: MemoryFact): ByteArray = read {
    original(requireRevision(fact.id, fact.revision))
}

internal fun MemoryStore.setProcessing(fact: MemoryFact, state: Processing): MemoryFact = transaction {
    val current = requireRevision(fact.id, fact.revision)
    val from = current.details.processing
    require(from == Processing.PENDING && state in setOf(Processing.STOPPED, Processing.UNAVAILABLE) ||
        from in setOf(Processing.STOPPED, Processing.UNAVAILABLE) && state == Processing.PENDING)
    write(current.copy(revision = Math.incrementExact(current.revision),
        details = current.details.copy(processing = state)), false)
}

/** Android can initialize inSampleSize to zero. Set a valid scale before doing any arithmetic. */
internal fun decodeMemoryPhoto(bytes: ByteArray, maxSide: Int): android.graphics.Bitmap? {
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
    if (options.outWidth !in 1..12_000 || options.outHeight !in 1..12_000) return null
    options.inSampleSize = 1
    options.inJustDecodeBounds = false
    val side = maxOf(options.outWidth, options.outHeight)
    while (side / options.inSampleSize > maxSide) options.inSampleSize *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
}

private suspend fun recognizePhoto(bytes: ByteArray): String = withContext(Dispatchers.IO) {
    val image = checkNotNull(decodeMemoryPhoto(bytes, 2048))
    val reader = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    try {
        ensureActive()
        val task = reader.process(InputImage.fromBitmap(image, 0)).addOnCompleteListener { image.recycle() }
        // Let the reader finish before recycling its input. There is no network fallback.
        com.google.android.gms.tasks.Tasks.await(task, 30, TimeUnit.SECONDS).text.take(MAX_DOCUMENT_CHARS)
    } finally { reader.close() }
}

internal suspend fun MemoryStore.processSource(fact: MemoryFact, classify: Boolean = false): MemoryFact = withContext(Dispatchers.IO) {
    require(fact.details.processing == Processing.PENDING)
    val file = requireNotNull(fact.attachment)
    val extracted = try {
        val original = original(fact)
        withTimeoutOrNull(90_000) {
            when (file.mime) {
                "image/jpeg", "audio/wav" -> {
                    val text = if (file.mime == "image/jpeg") recognizePhoto(original) else transcribeMemoryAudio(app, original)
                    require(text.isNotBlank())
                    MemoryDocument(file.name, file.mime, text, text.take(1200))
                }
                else -> extractDocument(app, SelectedDocument(file.name, file.mime, original))
            }
        }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (changed: MemoryStoreException) {
        throw changed
    } catch (_: Exception) { null }
    ensureActive()
    if (extracted == null) return@withContext setProcessing(fact, Processing.UNAVAILABLE)
    val content = file.copy(text = extracted.text, pages = extracted.pages)
    val accepted = if (classify && fact.details.area == MemoryArea.INBOX)
        suggestGrouping(fact.details, extracted) else fact.details
    val details = accepted.copy(processing = Processing.READY, inferred = true)
    transaction {
        val current = requireRevision(fact.id, fact.revision)
        check(current.details.processing == Processing.PENDING)
        write(current.copy(revision = Math.incrementExact(current.revision), text = extracted.summary, attachment = content,
            details = details, kind = details.kind), false)
    }
}

internal fun suggestGrouping(details: MemoryDetails, file: MemoryDocument): MemoryDetails {
    val first = file.text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().trim()
    val type = when {
        Regex("""^(my goal( is)?|goal|моя цель|цель)\b""", RegexOption.IGNORE_CASE).containsMatchIn(first) ->
            MemoryArea.ME to RecordType.GOAL
        Regex("""^(decision|project decision|решение|решение проекта)\s*[:—-]""", RegexOption.IGNORE_CASE)
            .containsMatchIn(first) -> MemoryArea.WORK to RecordType.DECISION
        else -> classifyMemory(file.text.take(4096)) to RecordType.DOCUMENT
    }
    val steps = if (type.second == RecordType.GOAL) {
        val phrase = Regex("""(?:^|[.!?\n]\s*)(?:first step|первый шаг)\s*(?:is\s+|[:—–-]\s*)([^.!?\n]{1,320})(?=[.!?\n]|$)""",
            RegexOption.IGNORE_CASE).find(file.text)?.groupValues?.get(1)?.trim()
        if (phrase.isNullOrBlank()) emptyList() else listOf(GoalStep(phrase))
    } else emptyList()
    return details.copy(area = type.first, type = type.second, steps = steps,
        sourcePage = file.pages.indexOfFirst { first.isNotEmpty() && first in it }.takeIf { it >= 0 }?.plus(1))
}

internal fun MemoryFact.connectorSource(): ConnectorSource? {
    if (details.origin != Origin.CONNECTOR) return null
    val kind = ConnectorKind.entries.find { it.name == details.sourceKind } ?: return null
    return ConnectorSource(kind, details.sourceId ?: return null)
}

/** A picker or refresh callback supplies only the specific snapshot the person reviewed. */
internal fun MemoryStore.acceptSnapshot(snapshot: ConnectorSnapshot, expected: MemoryFact?): MemoryFact = transaction {
    val source = snapshot.source
    val old = fromSource(SELF, source.id)
    if (old?.id != expected?.id || old?.revision != expected?.revision)
        throw MemoryStoreException(MemoryRejection.STALE_REVISION)
    val role = when (source.kind) {
        ConnectorKind.CONTACT -> MemoryArea.PEOPLE to RecordType.RELATIONSHIP
        ConnectorKind.CALENDAR_EVENT -> MemoryArea.LIFE to RecordType.EVENT
        ConnectorKind.STEPS, ConnectorKind.SLEEP -> MemoryArea.HEALTH to RecordType.OBSERVATION
    }
    val commitment = if (source.kind == ConnectorKind.CALENDAR_EVENT)
        Commitment(dueAt = requireNotNull(snapshot.timestamp).toEpochMilli()) else null
    val value = snapshot.numericValue?.let {
        Measure(it.toString(), if (source.kind == ConnectorKind.STEPS) "steps" else "ms")
    }
    val id = old?.id ?: UUID.randomUUID().toString()
    val data = MemoryDetails(role.first, role.second, subject = snapshot.label.take(160),
        observedAt = (snapshot.timestamp ?: snapshot.observedAt).toEpochMilli(), origin = Origin.CONNECTOR,
        value = value, commitment = commitment, sourceId = source.id, sourceKind = source.kind.name,
        entityId = old?.details?.entityId ?: id, confirmed = true)
    if (old != null && old.text == snapshot.text && old.details.value == value &&
        old.details.commitment?.dueAt == commitment?.dueAt) return@transaction old
    val next = MemoryFact(id, snapshot.text, MemorySource.EXPLICIT_SAVE_COMMAND, Math.incrementExact(old?.revision ?: 0L),
        old?.savedAt ?: System.currentTimeMillis(), data.kind, details = data)
    write(next, old == null)
}
