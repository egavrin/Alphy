package com.alpha.assistant.memory

import com.alpha.assistant.cloud.AiProvider
import org.json.JSONObject
import java.util.UUID

/** A credential generation is a random identifier. The credential itself stays in SecureKeyStore. */
internal data class MemoryRecipient(val provider: AiProvider, val generation: String) {
    init { require(generation.isNotBlank()) }
    override fun toString() = "MemoryRecipient(${provider.id})"
}

internal enum class CloudMode { DEVICE, ASK, AUTOMATIC }

internal data class CloudRule(val mode: CloudMode, val recipient: MemoryRecipient? = null) {
    init { require((mode == CloudMode.AUTOMATIC) == (recipient != null)) }
    fun effective(account: MemoryRecipient?) =
        if (recipient != null && recipient != account) CloudMode.DEVICE else mode

    fun json() = JSONObject().put("mode", mode.name)
        .put("provider", recipient?.provider?.id).put("generation", recipient?.generation)

    companion object {
        val device = CloudRule(CloudMode.DEVICE)
        fun decode(json: JSONObject): CloudRule {
            val mode = CloudMode.valueOf(json.getString("mode"))
            val recipient = if (mode == CloudMode.AUTOMATIC)
                MemoryRecipient(AiProvider.entries.single { it.id == json.getString("provider") }, json.getString("generation"))
            else null
            return CloudRule(mode, recipient)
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
            CloudMode.AUTOMATIC -> return CloudMode.AUTOMATIC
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

internal data class CloudChoice(val version: String, val rule: CloudRule?)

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
        require(current.cloudEligible && current.details.area == area)
        recordRule(current.id, area, rule)
    } else {
        requireNotNull(rule)
        areas[area] = rule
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
