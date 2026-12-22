package com.alpha.assistant.memory

import com.alpha.assistant.cloud.AiProvider
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** Pending excerpts never enter the fact table, retrieval, export, the cloud, reminders or device actions. */
internal data class SuggestionEntry(
    val id: String,
    val chat: String?,
    val created: Long,
    val proposal: MemoryProposal,
    val previous: MemoryFact? = null,
    val record: MemoryFact? = null,
) {
    val text get() = proposal.text
    val area get() = proposal.area
    override fun toString() = "SuggestionEntry(area=$area, saved=${record != null})"
}

internal data class SuggestionBook(
    val rules: RememberRules = RememberRules(),
    val pending: List<SuggestionEntry> = emptyList(),
    val recent: List<SuggestionEntry> = emptyList(),
    /** The time of the last "Not now" for each area. */
    val declined: Map<MemoryArea, Long> = emptyMap(),
)

private const val LABEL = "suggestions-v1"
internal const val SUGGESTION_LIFETIME = 7L * 24 * 60 * 60 * 1000
private const val CAPACITY = 24
private fun stale(): Nothing = throw MemoryRequestInvalidatedException()

// Store one encrypted, bounded review queue. Receipts contain a revision reference, never a second copy of a saved note.
private fun SuggestionEntry.json(): JSONObject = JSONObject().put("id",id).put("chat",chat).put("at",created)
    .put("area",area.name).put("text",text.takeIf { record == null })
    .put("profile",proposal.provider?.id).put("device",proposal.device)
    .put("previous",previous?.id).put("saved",record?.id).put("revision",(record ?: previous)?.revision)

private fun VaultSession.saveBook(book: SuggestionBook) {
    val rules = book.rules
    val modes = JSONObject()
    rules.modes.forEach { (area,mode) -> modes.put(area.name,mode.name) }
    val data = JSONObject().put("version",rules.version).put("modes",modes).put("cloud",rules.cloud).put("local",rules.local)
        .put("pending",JSONArray(book.pending.take(CAPACITY).map { it.json() }))
        .put("recent",JSONArray(book.recent.take(CAPACITY).map { it.json() }))
    if (book.declined.isNotEmpty())
        data.put("declined",JSONObject().also { for ((area,time) in book.declined) it.put(area.name,time) })
    db.execSQL("INSERT OR REPLACE INTO memory_suggestions(id,payload) VALUES(1,?)",
        arrayOf(keys.seal(LABEL,data.toString().toByteArray())))
}

internal fun VaultSession.initializeSuggestions() = saveBook(SuggestionBook())

/** The sealed row as saved. [journal] can remove old entries, but this read never writes. */
internal fun VaultSession.suggestionData() = db.rawQuery("SELECT payload FROM memory_suggestions WHERE id=1",null).use { row ->
    check(row.moveToFirst())
    JSONObject(keys.open(LABEL,row.getBlob(0)).decodeToString())
}

private fun VaultSession.journal(): SuggestionBook {
    val data = suggestionData()
    val modes = data.getJSONObject("modes")
    val rules = RememberRules(data.getString("version"),
        modes.keys().asSequence().associate { MemoryArea.valueOf(it) to RememberMode.valueOf(modes.getString(it)) },
        data.getBoolean("local"),data.getBoolean("cloud"))
    val now = System.currentTimeMillis()
    var staleEntries = false
    fun entries(key: String): List<SuggestionEntry> {
        val array = data.getJSONArray(key)
        check(array.length() <= CAPACITY)
        return (0 until array.length()).mapNotNull { i ->
            val item = array.getJSONObject(i)
            val time = item.getLong("at")
            val area = MemoryArea.valueOf(item.getString("area"))
            val ref = if (key == "recent") "saved" else "previous"
            val fact = if (item.has(ref)) read(item.getString(ref)) else null
            if (now - time !in 0L until SUGGESTION_LIFETIME || (item.has(ref) && (fact == null || fact.revision != item.getLong("revision") ||
                    fact.details.space != SELF || fact.details.area != area || !fact.details.validAt(now)))) {
                staleEntries = true
                return@mapNotNull null
            }
            val saved = fact.takeIf { key == "recent" }
            val provider = if (item.has("profile")) AiProvider.entries.single { it.id == item.getString("profile") } else null
            val proposal = MemoryProposal(saved?.text ?: item.getString("text"),area,provider,item.getBoolean("device"))
            if (key == "pending" && ignored(proposal.text)) {
                staleEntries = true
                return@mapNotNull null
            }
            SuggestionEntry(item.getString("id"),item.optString("chat").takeIf(String::isNotEmpty),time,proposal,
                previous = fact.takeIf { key == "pending" }, record = saved)
        }
    }
    val times = data.optJSONObject("declined") ?: JSONObject()
    val book = SuggestionBook(rules,entries("pending"),entries("recent"),
        times.keys().asSequence().associate { MemoryArea.valueOf(it) to times.getLong(it) })
    if (staleEntries) saveBook(book)
    return book
}

internal fun VaultSession.verifySuggestionDefaults() = check(journal() == SuggestionBook())

internal fun MemoryStore.suggestionBook(): SuggestionBook = transaction { journal() }

internal fun MemoryStore.changeSuggestions(next: RememberRules): SuggestionBook = transaction {
    val book = journal()
    if (book.rules.version != next.version || actionSession == null || MemoryArea.INBOX in next.modes) stale()
    val rules = next.copy(version = UUID.randomUUID().toString())
    val pending = book.pending.filter { rules.mode(it.area) != RememberMode.MANUAL &&
        (rules.local && it.proposal.device || rules.cloud && it.proposal.provider != null) }
    book.copy(rules = rules,pending = pending).also { saveBook(it) }
}

internal fun MemoryStore.decline(area: MemoryArea, now: Long): Unit = transaction {
    val book = journal()
    if (actionSession == null || area == MemoryArea.INBOX) stale()
    saveBook(book.copy(declined = book.declined + (area to now)))
}

/** An agreement also lets Alphy remember from chat in this area. It ends an earlier "Not now". */
internal fun VaultSession.rememberAgreement(area: MemoryArea) {
    val book = journal()
    val rules = if (book.rules.mode(area) == RememberMode.AUTOMATIC) book.rules
        else book.rules.copy(version = UUID.randomUUID().toString(),modes = book.rules.modes + (area to RememberMode.AUTOMATIC))
    val next = book.copy(rules = rules,declined = book.declined - area)
    if (next != book) saveBook(next)
}

private fun VaultSession.token(text: String) = keys.bucket("suggestion:" + normalizedFact(text))
private fun VaultSession.ignored(text: String) = db.rawQuery("SELECT 1 FROM memory_suggestion_blocks WHERE token=?",
    arrayOf(token(text))).use { it.moveToFirst() }

/** A keyed equality marker prevents a dismissed, superseded or forgotten sentence from being learned again. */
internal fun VaultSession.suppressSuggestion(text: String) {
    if (text.trim().length !in 6..320) return
    db.execSQL("INSERT OR IGNORE INTO memory_suggestion_blocks(token) VALUES(?)",arrayOf(token(text)))
}

private fun VaultSession.saveSuggestion(text: String, area: MemoryArea, automatic: Boolean, previous: MemoryFact?): MemoryFact {
    val details = MemoryDetails(area,origin = Origin.MESSAGE,privateHistory = true,confirmed = !automatic,inferred = automatic)
    val fact = if (previous == null) MemoryFact(UUID.randomUUID().toString(),text,MemorySource.ACCEPTED_SUGGESTION,
        1,System.currentTimeMillis(),details.kind,details = details)
    else {
        val current = requireRevision(previous.id,previous.revision)
        if (!current.learned() || current.details.area != area || automatic) stale()
        suppressSuggestion(current.text)
        current.copy(text = text,revision = Math.incrementExact(current.revision),
            details = current.details.copy(confirmed = true,inferred = false,editedAt = System.currentTimeMillis()))
    }
    return write(fact,previous == null)
}

private fun MemoryFact.learned() = source == MemorySource.ACCEPTED_SUGGESTION && details.origin == Origin.MESSAGE &&
    details.space == SELF && details.type == RecordType.FACT && details.sourceId == null && attachment == null

/** Both models go through the same admission even if a stale worker or a malformed tool bypassed the first filter. */
internal fun MemoryStore.receiveSuggestions(
    version: String, chat: String?, input: String, proposals: List<MemoryProposal>, active: () -> Boolean,
): SuggestionBook = transaction {
    val book = journal()
    val rules = book.rules
    if (version != rules.version || !active() || actionSession == null) stale()
    val parts = statements(input)
    val receivedAt = System.currentTimeMillis()
    val pending = book.pending.toMutableList()
    val recent = book.recent.toMutableList()
    val accepted = proposals.filter { (it.device && rules.local || it.provider != null && rules.cloud) &&
        rules.mode(it.area) != RememberMode.MANUAL && parts.any { part -> part.permits(it) } }
    if (accepted.isEmpty()) return@transaction book
    val facts = records(MemoryAccess(areas = accepted.mapTo(mutableSetOf()) { it.area }))
    val seen = (facts.map { normalizedFact(it.text) } + pending.map { normalizedFact(it.text) }).toMutableSet()
    for ((_, group) in accepted.groupBy { normalizedFact(it.text) }) {
        val candidate = group.first()
        if (group.any { it.area != candidate.area } || !seen.add(normalizedFact(candidate.text)) || ignored(candidate.text)) continue
        val proposal = candidate.copy(device = group.any { it.device && rules.local },
            provider = group.firstNotNullOfOrNull { it.provider }.takeIf { rules.cloud })
        val part = parts.first { it.permits(proposal) }
        val slot = part.slot
        val conflicts = if (slot == null) emptyList() else facts.filter { it.details.area == proposal.area &&
            it.details.validAt(receivedAt) && factSlot(it.text) == slot }
        val previous = conflicts.singleOrNull()?.takeIf { it.learned() }
        val entry = SuggestionEntry(UUID.randomUUID().toString(),chat,receivedAt,proposal,previous)
        // Never reinterpret an existing draft as permission. A possibly conflicting or ambiguous fact needs a human.
        val auto = chat != null && rules.mode(proposal.area) == RememberMode.AUTOMATIC && part.area != null && !part.correction &&
            conflicts.isEmpty() && (slot == null ||
            parts.count { it.slot == slot } == 1 && pending.none { factSlot(it.text) == slot })
        if (auto) {
            val fact = saveSuggestion(proposal.text,proposal.area,true,null)
            recent.add(0,entry.copy(record = fact))
        } else if (pending.size < CAPACITY) pending.add(0,entry)
    }
    if (!active() || actionSession == null) stale()
    book.copy(pending = pending,recent = recent.take(CAPACITY)).also { saveBook(it) }
}

private fun SuggestionBook.without(item: SuggestionEntry): List<SuggestionEntry> {
    if (item !in pending) stale()
    return pending - item
}

internal fun MemoryStore.acceptSuggestion(item: SuggestionEntry, text: String, area: MemoryArea): SuggestionBook = transaction {
    val book = journal()
    val pending = book.without(item)
    val reviewed = text.trim()
    if (actionSession == null || reviewed.length !in 1..512 || area == MemoryArea.INBOX) stale()
    val current = records(MemoryAccess(areas = setOf(area)))
    if (current.any { normalizedFact(it.text) == normalizedFact(reviewed) && it.id != item.previous?.id }) stale()
    val slot = factSlot(reviewed)
    if (item.previous != null && slot != factSlot(item.previous.text)) stale()
    if (item.previous == null && slot != null && current.any { it.learned() && factSlot(it.text) == slot }) stale()
    val result = saveSuggestion(reviewed,area,false,item.previous)
    if (reviewed != item.text) suppressSuggestion(item.text)
    val remaining = pending.filterNot { normalizedFact(it.text) == normalizedFact(reviewed) }.map {
        if (it.area == area && slot != null && factSlot(it.text) == slot) it.copy(previous = result) else it
    }
    book.copy(pending = remaining,recent = book.recent.filterNot { it.record?.id == result.id }).also { saveBook(it) }
}

internal fun MemoryStore.dismissSuggestion(item: SuggestionEntry): SuggestionBook = transaction {
    val book = journal()
    if (actionSession == null) stale()
    val next = book.copy(pending = book.without(item))
    suppressSuggestion(item.text)
    saveBook(next)
    next
}

internal fun MemoryStore.hideReceipt(item: SuggestionEntry): SuggestionBook = transaction {
    val book = journal()
    if (actionSession == null || item !in book.recent) stale()
    book.copy(recent = book.recent.map { if (it.id == item.id) it.copy(chat = null) else it }).also { saveBook(it) }
}

internal fun MemoryStore.undoSuggestion(item: SuggestionEntry): SuggestionBook = transaction {
    val book = journal()
    if (actionSession == null || item !in book.recent) stale()
    val fact = item.record ?: stale()
    val current = requireRevision(fact.id,fact.revision)
    if (!current.learned()) stale()
    rememberDeletion(current)
    book.copy(recent = book.recent - item).also { saveBook(it) }
}

private fun VaultSession.retainChats(keep: (String) -> Boolean): SuggestionBook {
    val book = journal()
    val next = book.copy(pending = book.pending.filter { it.chat == null || keep(it.chat) },
        recent = book.recent.map { if (it.chat != null && !keep(it.chat)) it.copy(chat = null) else it })
    if (next != book) saveBook(next)
    return next
}

internal fun MemoryStore.dropChatSuggestions(chat: String) = transaction { retainChats { it != chat } }
internal fun MemoryStore.keepChatSuggestions(chats: Set<String>) = transaction { retainChats(chats::contains) }
