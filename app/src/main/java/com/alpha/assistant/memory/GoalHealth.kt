package com.alpha.assistant.memory

import android.content.Context
import android.content.res.Configuration
import com.alpha.assistant.R
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

internal class VisitSource(val selected: SelectedDocument, val document: MemoryDocument)

internal enum class VisitFileStatus { NONE, CURRENT, UNAVAILABLE }

internal sealed interface VisitFileEdit {
    data object NoteOnly : VisitFileEdit
    class Replace(val source: VisitSource) : VisitFileEdit
}

internal class GoalHealth(
    val document: MemoryFact?,
    val questions: List<String>,
    val entries: Map<LocalDate, String>,
    val followUp: Boolean,
    val today: LocalDate,
    val excerpt: String?,
    val page: Int?,
)

internal object HealthGoals {
    private const val SLEEP_DAYS = 14L
    private const val AGREEMENT_DAYS = SLEEP_DAYS + 7
    private const val PREPARE_DELAY = 12_000L

    // A file-only caption is not a statement by the owner, even after a language change.
    fun isVisitTask(context: Context, text: String) = listOf("ru", "en").any { tag ->
        val config = Configuration(context.resources.configuration).apply { setLocale(Locale.forLanguageTag(tag)) }
        context.createConfigurationContext(config).getString(R.string.visit_task) == text
    }

    fun capture(store: MemoryStore, input: VisitSource): MemoryFact {
        val selected = input.selected
        val document = input.document
        require(selected.name == document.name && selected.mime == document.mime)
        require(selected.mime in setOf("text/plain", "text/markdown", "application/pdf"))
        require(selected.bytes.size in 1..MAX_ORIGINAL_BYTES)
        require(document.text.isNotBlank() && document.text.length <= MAX_DOCUMENT_CHARS)
        val reviewed = ReviewedDocument(
            document.summary.ifBlank { document.name },
            MemoryAttachment("", document.name, document.mime, document.text, false, document.pages),
            MemoryDetails(MemoryArea.HEALTH, RecordType.DOCUMENT, origin = Origin.DOCUMENT,
                disclosure = Disclosure.LOCAL_ONLY, confirmed = true, privateHistory = true),
        )
        val fact = store.capture(selected.name, selected.mime, selected.bytes,
            MemoryAccess(areas = setOf(MemoryArea.HEALTH)), reviewed = reviewed)
        // Deduplication can return an older record. Accept it only unchanged and equally restricted.
        val file = requireNotNull(fact.attachment)
        require(authorized(fact) && fact.revision == 1L && fact.details.editedAt == null)
        require(file.mime == document.mime && file.text == document.text && file.pages == document.pages)
        return fact
    }

    fun source(vault: VaultSession, state: JSONObject): MemoryFact? {
        if (!state.has("documentId")) return null
        val id = state.getString("documentId")
        val revision = state.getLong("documentRevision")
        val access = MemoryAccess(areas = setOf(MemoryArea.HEALTH), purpose = LocalPurpose.VIEW)
        val fact = try {
            vault.scopedFact(id, access, revision)
        } catch (_: MemoryStoreException) {
            null
        }
        return fact?.takeIf { it.id == id && it.revision == revision && authorized(it) }
    }

    fun setup(state: JSONObject, day: LocalDate?, file: MemoryFact?, now: Long, prior: JSONObject? = null) {
        val visit = isVisit(state)
        val journal = prior.takeUnless { visit }
        val zone = journal?.let { ZoneId.of(it.getString("zone")) } ?: ZoneId.systemDefault()
        val today = date(now, zone)
        require(if (visit) day != null && !day.isBefore(today) else day == null && file == null)
        val start = day ?: journal?.let { LocalDate.parse(it.getString("day")) } ?: today
        val entries = journal?.optJSONObject("entries")?.toString()
        require(file == null || authorized(file))
        listOf("entries", "questions", "followUp", "expires").forEach { state.remove(it) }
        state.put("day", start.toString()).put("zone", zone.id)
        if (entries != null) state.put("entries", JSONObject(entries))
        if (file != null) state.put("documentId", file.id).put("documentRevision", file.revision)
        require(!ended(state, now))
        // A preparation time is not an appointment time.
        val due = if (visit && start.isAfter(today.plusDays(1))) millis(start.minusDays(1), zone) else now + PREPARE_DELAY
        state.put("due", due)
    }

    fun ended(state: JSONObject, now: Long) = now >= endsAt(state)

    fun endsAt(state: JSONObject) = boundary(state, if (isVisit(state)) 1L else AGREEMENT_DAYS)

    fun checkInAt(state: JSONObject) = boundary(state, SLEEP_DAYS)

    fun prepare(state: JSONObject, context: Context, now: Long, file: MemoryFact?) {
        val visit = isVisit(state)
        val followUp = !visit && now >= checkInAt(state)
        // Preserve the user's words. File text never selects a day, question, action or permission.
        if (visit && file != null) {
            val attachment = requireNotNull(file.attachment)
            val index = attachment.pages.indexOfFirst { it.isNotBlank() }
            val text = (attachment.pages.getOrNull(index) ?: attachment.text).trim()
            val excerpt = text.take(240).dropLastWhile(Char::isHighSurrogate)
            state.put("excerpt", if (excerpt.length < text.length) "$excerpt…" else excerpt)
            if (index >= 0) state.put("page", index + 1)
        }
        val questions = if (!visit) emptyList<String>() else listOfNotNull(
            R.string.visit_question_note,
            R.string.visit_question_document.takeIf { state.has("documentId") },
            R.string.visit_question_clarify,
        ).map { context.getString(it) }
        val days = if (visit) 1L else if (followUp) AGREEMENT_DAYS else SLEEP_DAYS
        state.put("questions", JSONArray(questions)).put("followUp", followUp).put("expires", boundary(state, days))
    }

    fun result(state: JSONObject, file: MemoryFact?): GoalHealth {
        val questions = state.optJSONArray("questions")?.let { a -> List(a.length()) { a.getString(it) } }.orEmpty()
        val entries = state.optJSONObject("entries")?.let { e ->
            e.keys().asSequence().sorted().associate { LocalDate.parse(it) to e.getString(it) }
        }.orEmpty()
        return GoalHealth(file, questions, entries, state.optBoolean("followUp"),
            date(System.currentTimeMillis(), ZoneId.of(state.getString("zone"))),
            state.optString("excerpt").takeIf { file != null && it.isNotBlank() },
            state.optInt("page").takeIf { file != null && it > 0 })
    }

    fun log(state: JSONObject, day: LocalDate, note: String, now: Long) {
        require(!isVisit(state) && !ended(state, now))
        val start = LocalDate.parse(state.getString("day"))
        val today = date(now, ZoneId.of(state.getString("zone")))
        require(!day.isBefore(start) && day.isBefore(start.plusDays(SLEEP_DAYS)) && !day.isAfter(today))
        val text = note.trim()
        require(text.length in 1..500)
        val entries = state.optJSONObject("entries") ?: JSONObject()
        state.put("entries", entries.put(day.toString(), text))
    }

    private fun authorized(fact: MemoryFact): Boolean {
        val d = fact.details
        val file = fact.attachment ?: return false
        return fact.kind == MemoryKind.DOCUMENT && d.type == RecordType.DOCUMENT && d.space == SELF &&
            d.area == MemoryArea.HEALTH && d.origin == Origin.DOCUMENT && d.privateHistory && d.confirmed && !d.inferred &&
            d.disclosure == Disclosure.LOCAL_ONLY && d.processing == Processing.READY &&
            d.validAt(System.currentTimeMillis()) && file.uri.isEmpty() && !file.retainedAccess && file.text.isNotBlank()
    }

    private fun isVisit(state: JSONObject) = when (state.getString("capability")) {
        "VISIT" -> true
        "SLEEP" -> false
        else -> error("Unsupported health capability")
    }

    private fun date(time: Long, zone: ZoneId) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate()

    private fun millis(day: LocalDate, zone: ZoneId) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun boundary(state: JSONObject, days: Long) =
        millis(LocalDate.parse(state.getString("day")).plusDays(days), ZoneId.of(state.getString("zone")))
}
