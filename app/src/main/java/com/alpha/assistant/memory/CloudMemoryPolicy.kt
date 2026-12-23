package com.alpha.assistant.memory

import com.alpha.assistant.cloud.AiProvider
import org.json.JSONObject
import java.util.UUID

/** A credential generation is a random identifier. The credential itself stays in SecureKeyStore. */
internal data class MemoryRecipient(val provider: AiProvider, val generation: String) {
    init { require(generation.isNotBlank()) }
    override fun toString() = "MemoryRecipient(${provider.id})"
}

internal enum class CloudMode {
    DEVICE, ASK, AUTOMATIC,
    /** Chat answers as with [AUTOMATIC]. Alphy also prepares results for this area without a question. */
    PROACTIVE;

    val automatic get() = this == AUTOMATIC || this == PROACTIVE
}

/** Background work reads a record saved before [grantedAt] only if the owner added the saved records. */
internal data class CloudRule(
    val mode: CloudMode, val recipient: MemoryRecipient? = null, val grantedAt: Long? = null, val includeSaved: Boolean = false,
) {
    init {
        require(mode.automatic == (recipient != null) && (mode == CloudMode.PROACTIVE) == (grantedAt != null))
        require(!includeSaved || mode == CloudMode.PROACTIVE)
    }
    fun effective(account: MemoryRecipient?) =
        if (recipient != null && recipient != account) CloudMode.DEVICE else mode

    fun json() = JSONObject().put("mode", mode.name)
        .put("provider", recipient?.provider?.id).put("generation", recipient?.generation)
        .put("grantedAt", grantedAt).also { if (includeSaved) it.put("includeSaved", true) }

    companion object {
        val device = CloudRule(CloudMode.DEVICE)
        fun decode(json: JSONObject): CloudRule {
            val mode = CloudMode.valueOf(json.getString("mode"))
            val recipient = if (mode.automatic)
                MemoryRecipient(AiProvider.entries.single { it.id == json.getString("provider") }, json.getString("generation"))
            else null
            return CloudRule(mode, recipient, json.optionalLong("grantedAt"), json.optBoolean("includeSaved"))
        }
    }
}

/** Cloud chat can use only original typed records in the owner's seven areas. */
internal val MemoryFact.cloudEligible get() = details.run {
    source == MemorySource.EXPLICIT_SAVE_COMMAND && space == SELF && area != MemoryArea.INBOX &&
        origin == Origin.STATEMENT && !privateHistory && !inferred && sourceId == null && attachment == null &&
        type != RecordType.DOCUMENT && processing == Processing.READY && validAt(System.currentTimeMillis())
}

internal data class RecordCloudRule(val area: MemoryArea, val rule: CloudRule)
internal data class CloudRules(
    val version: String,
    val areas: Map<MemoryArea, CloudRule> = emptyMap(),
    val records: Map<String, RecordCloudRule> = emptyMap(),
) {
    fun rule(fact: MemoryFact): CloudRule {
        if (!fact.cloudEligible) return CloudRule.device
        val override = records[fact.id]
        if (override != null) return if (override.area == fact.details.area) override.rule else CloudRule.device
        return areas[fact.details.area] ?: if (fact.manualChatReview) CloudRule(CloudMode.ASK) else CloudRule.device
    }
    fun mode(fact: MemoryFact, account: MemoryRecipient?) = rule(fact).effective(account)

    /** Show the broadest active setting in chat. Individual records still have independent gates. */
    fun accessFor(account: MemoryRecipient): CloudMode {
        val rules = areas.values.asSequence() + records.values.asSequence().map { it.rule }
        var result = CloudMode.DEVICE
        for (rule in rules) when (rule.effective(account)) {
            CloudMode.AUTOMATIC, CloudMode.PROACTIVE -> return CloudMode.AUTOMATIC
            CloudMode.ASK -> result = CloudMode.ASK
            CloudMode.DEVICE -> Unit
        }
        return result
    }

    /** Old per-reply review permissions alone must never expose a tool to a provider. */
    fun selectedAreas(account: MemoryRecipient, tool: Boolean): Set<MemoryArea> = buildSet {
        if (!tool && MemoryArea.ME !in areas) add(MemoryArea.ME)
        for ((area, rule) in areas) if (rule.effective(account) != CloudMode.DEVICE) add(area)
        for ((_, record) in records) if (record.rule.effective(account) != CloudMode.DEVICE) add(record.area)
    }

    fun permitted(fact: MemoryFact, account: MemoryRecipient, tool: Boolean): Boolean =
        (!tool || fact.details.area in areas || fact.id in records) && mode(fact, account) != CloudMode.DEVICE
}

/** What the connected service can use now. The access page, the label in Memory, and the line in the chat read this one view. */
internal class MemoryAccessView(private val rules: CloudRules, facts: List<MemoryFact>?, account: MemoryRecipient?) {
    /** The present mode of each area. A rule for an old key gives no access. */
    val modes: Map<MemoryArea, CloudMode> = MemoryArea.entries.filterNot { it == MemoryArea.INBOX }.associateWith { area ->
        val manual = area == MemoryArea.ME && facts.orEmpty().any { it.manualChatReview && it.id !in rules.records }
        rules.areas[area]?.effective(account) ?: if (manual) CloudMode.ASK else CloudMode.DEVICE
    }
    val open = modes.filterValues { it != CloudMode.DEVICE }.keys
    /** The service gets records of these areas with no question. */
    val automatic = modes.filterValues { it.automatic }.keys
    /** The one mode of all open areas, or null when they differ. */
    val common = open.mapTo(mutableSetOf()) { modes.getValue(it) }.singleOrNull()
    val includesSaved get() = open.isNotEmpty() && open.all { rules.areas[it]?.includeSaved == true }
    /** The owner keeps some records of an open area private. */
    val hidden = rules.records.values.any { it.area in open && it.rule.mode == CloudMode.DEVICE }
    /** The service gets some records of a closed area. */
    val granted = rules.records.values.any { it.area !in open && it.rule.effective(account) != CloudMode.DEVICE }
    val shared = account != null && (open.isNotEmpty() || granted)
    val oldKey = account != null && !shared && rules.areas.values.any { it.recipient != null && it.recipient != account }
}

private const val DEFAULTS = "cloud-defaults"
private fun VaultSession.saveDefaults(areas: Map<MemoryArea, CloudRule>) {
    val defaults = JSONObject()
    for ((area, rule) in areas) defaults.put(area.name, rule.json())
    val payload = JSONObject().put("version", UUID.randomUUID().toString()).put("areas", defaults)
    db.execSQL("INSERT OR REPLACE INTO memory_cloud_defaults(id,payload) VALUES(1,?)",
        arrayOf(keys.seal(DEFAULTS, payload.toString().toByteArray())))
}

internal fun VaultSession.initializeCloudRules() = saveDefaults(emptyMap())

private fun VaultSession.defaults(): JSONObject = db.rawQuery(
    "SELECT payload FROM memory_cloud_defaults WHERE id=1", null,
).use { row ->
    check(row.moveToFirst())
    JSONObject(keys.open(DEFAULTS, row.getBlob(0)).decodeToString())
}

internal fun VaultSession.cloudVersion(): String = defaults().getString("version")

internal fun VaultSession.cloudRules(): CloudRules {
    val data = defaults()
    val values = data.getJSONObject("areas")
    val areas = values.keys().asSequence().associate { area ->
        MemoryArea.valueOf(area) to CloudRule.decode(values.getJSONObject(area))
    }
    val records = db.rawQuery("SELECT id,payload FROM memory_cloud_records", null).use { cursor ->
        buildMap {
            while (cursor.moveToNext()) {
                val id = cursor.getString(0)
                val entry = JSONObject(this@cloudRules.keys.open("cloud-record:$id", cursor.getBlob(1)).decodeToString())
                put(id, RecordCloudRule(MemoryArea.valueOf(entry.getString("area")), CloudRule.decode(entry)))
            }
        }
    }
    return CloudRules(data.getString("version"), areas, records)
}

internal fun MemoryStore.cloudRules() = transaction { cloudRules() }

private fun VaultSession.recordRule(id: String, area: MemoryArea, rule: CloudRule?) {
    if (rule == null) db.delete("memory_cloud_records", "id=?", arrayOf(id))
    else {
        val data = rule.json().put("area", area.name).toString().toByteArray()
        db.execSQL("INSERT OR REPLACE INTO memory_cloud_records(id,payload) VALUES(?,?)",
            arrayOf(id, keys.seal("cloud-record:$id", data)))
    }
}

/** A restored, received or moved record cannot inherit the destination's wider access. */
internal fun VaultSession.keepOnDevice(fact: MemoryFact) {
    if (fact.details.space == SELF && fact.details.area != MemoryArea.INBOX)
        recordRule(fact.id, fact.details.area, CloudRule.device)
}

internal fun MemoryStore.changeCloudRule(
    version: String, area: MemoryArea, record: MemoryFact?, rule: CloudRule?, account: MemoryRecipient?,
): CloudRules = transaction {
    require(actionSession != null && area != MemoryArea.INBOX)
    val book = cloudRules()
    if (book.version != version || rule?.recipient != null && rule.recipient != account)
        throw MemoryRequestInvalidatedException()
    val areas = book.areas.toMutableMap()
    if (record != null) {
        val current = requireRevision(record.id, record.revision)
        require(current.details.space == SELF && current.details.area == area && rule?.mode != CloudMode.PROACTIVE)
        // The owner can keep each record on the device. A wider rule needs an original typed record.
        require(rule == null || rule.mode == CloudMode.DEVICE || current.cloudEligible)
        recordRule(current.id, area, rule)
    } else {
        requireNotNull(rule)
        // A new key confirms the present agreement. Records learned under it stay available.
        val since = book.areas[area]?.grantedAt
        areas[area] = if (rule.mode == CloudMode.PROACTIVE && since != null) rule.copy(grantedAt = since) else rule
        if (rule.mode == CloudMode.PROACTIVE) rememberAgreement(area)
        // Lowering an area to Ask or Device also revokes more permissive exceptions.
        for ((id, entry) in book.records) if (entry.area == area &&
            (rule.mode == CloudMode.DEVICE && entry.rule.mode != CloudMode.DEVICE ||
             rule.mode == CloudMode.ASK && entry.rule.mode == CloudMode.AUTOMATIC)) {
            recordRule(id, area, null)
        }
    }
    saveDefaults(areas)
    revokeApprovals()
    cloudRules()
}

// A user can revoke every grant even while chat is paused or the former account is disconnected.
internal fun MemoryStore.disableCloudRules(version: String): CloudRules = transaction {
    val book = cloudRules()
    if (book.version != version) throw MemoryRequestInvalidatedException()
    for ((id, item) in book.records) {
        if (item.rule.mode != CloudMode.DEVICE) recordRule(id, item.area, null)
    }
    saveDefaults(MemoryArea.entries.filterNot { it == MemoryArea.INBOX }.associateWith { CloudRule.device })
    revokeApprovals()
    cloudRules()
}

internal enum class AreaState { AGREED, OPEN, MANUAL, DECLINED }

/** The time in which "Not now" keeps the agreement card of an area away. */
private const val DECLINE_TIME = 14 * MemoryAgenda.DAY

/** One rule for several areas, or no change at all. An old [version] is refused. A tap that has no page passes null. */
internal fun MemoryStore.changeAreas(
    version: String?, areas: Set<MemoryArea>, rule: CloudRule, account: MemoryRecipient?,
): CloudRules = transaction {
    areas.fold(cloudRules().also { if (version != null && it.version != version) throw MemoryRequestInvalidatedException() }) { book, area ->
        changeCloudRule(book.version, area, null, rule, account)
    }
}

/** The owner's tap for [areas]. The work for a goal needs the switch, so the tap also turns it on, after the store has the agreement. */
internal fun MemoryStore.agree(
    areas: Set<MemoryArea>, account: MemoryRecipient, includeSaved: Boolean, now: Long, version: String? = null,
): CloudRules = changeAreas(version, areas, CloudRule(CloudMode.PROACTIVE, account, now, includeSaved), account)
    .also { if (!goalsEnabled()) setGoalsEnabled(true) }

internal fun MemoryStore.areaState(area: MemoryArea, account: MemoryRecipient?, now: Long): AreaState = transaction {
    val book = suggestionBook()
    val declined = book.declined[area]
    when {
        book.rules.mode(area) == RememberMode.MANUAL -> AreaState.MANUAL
        cloudRules().agreed(area, account) -> AreaState.AGREED
        declined != null && now - declined in 0 until DECLINE_TIME -> AreaState.DECLINED
        else -> AreaState.OPEN
    }
}

internal fun CloudRules.agreed(area: MemoryArea, account: MemoryRecipient?) =
    areas[area]?.effective(account) == CloudMode.PROACTIVE

/** The only source of facts for background work. Chat has its own rule, [cloudEligible]. */
internal fun MemoryStore.runFacts(areas: Set<MemoryArea>, account: MemoryRecipient): List<MemoryFact> = transaction {
    val book = cloudRules()
    val agreed = areas.filterTo(mutableSetOf()) { book.agreed(it, account) }
    if (actionSession == null || agreed.isEmpty()) return@transaction emptyList()
    val now = System.currentTimeMillis()
    records(MemoryAccess(areas = agreed)).filter { fact ->
        val rule = checkNotNull(book.areas[fact.details.area])
        val own = book.records[fact.id]
        fact.forBackground(now) && (rule.includeSaved || fact.savedAt >= checkNotNull(rule.grantedAt)) &&
            (own == null || own.area == fact.details.area && own.rule.effective(account).automatic)
    }
}

private fun MemoryFact.forBackground(now: Long) = attachment == null &&
    details.run { processing == Processing.READY && validAt(now) && type != RecordType.DOCUMENT && origin !in fileOrigins }

/** The number of records that [runFacts] adds to each area if an agreement includes the saved ones. */
internal fun MemoryStore.savedRecords(areas: Set<MemoryArea>): Map<MemoryArea, Int> = transaction {
    val book = cloudRules()
    val now = System.currentTimeMillis()
    val facts = records(MemoryAccess(areas = areas)).filter { fact ->
        val own = book.records[fact.id]
        fact.forBackground(now) && fact.savedAt < (book.areas[fact.details.area]?.grantedAt ?: Long.MAX_VALUE) &&
            (own == null || own.area == fact.details.area && own.rule.mode.automatic)
    }
    areas.associateWith { area -> facts.count { it.details.area == area } }
}

/** The text of a file does not enter background work, also after its extraction into a record. */
private val fileOrigins = setOf(Origin.DOCUMENT, Origin.RECORDING, Origin.CAMERA, Origin.EXTRACT)

internal class CloudOffer(
    val query: String, val recipient: MemoryRecipient, val generation: Long, val version: String,
)

/** Only this text enters the preview or result. No file, link, entity, internal ID or other record. */
internal fun MemoryFact.cloudText(query: String, anchor: String?): String = buildString {
    if (text.length <= 440 && '\n' !in text && '\r' !in text) append(text) else {
        val excerpt = cloudPassage(query, anchor)
        append(excerpt)
        if (!text.trimEnd().endsWith(excerpt)) append('…')
    }
    details.value?.let { append("\n").append(it.amount).append(' ').append(it.unit) }
    details.observedAt?.let { append("\nObserved ").append(java.time.Instant.ofEpochMilli(it)) }
    details.commitment?.dueAt?.let { append("\nDue ").append(java.time.Instant.ofEpochMilli(it)) }
}
