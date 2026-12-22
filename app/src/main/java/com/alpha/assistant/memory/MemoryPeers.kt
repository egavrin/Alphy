package com.alpha.assistant.memory

import android.content.ContentValues
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/** One pair of keys belongs to one exact area, space and counterpart. No network or provider capability. */
internal data class MemoryPeer(
    val id: String, val label: String, val area: MemoryArea, val space: String, val code: String, val paired: Boolean,
    val sent: Long, val received: Long,
)

private class Link(val id: String, val data: JSONObject) {
    val space = data.getString("space")
    val area = MemoryArea.valueOf(data.getString("area"))
    val scope = "$space/${area.name}"
    val access = MemoryAccess(space, setOf(area))
    val local = data.getJSONObject("local")
    val card = local.getString("card").unbase64()
    val peer get() = data.getString("peer").unbase64()
    val sent get() = data.getLong("sent")
    val received get() = data.getLong("received")
    // Each entry contains only the last received digest, or an empty string for a sent-only record.
    val known = data.getJSONObject("known")
    fun info() = MemoryPeer(id, data.getString("label"), area, space, MemoryDeviceKeys.code(scope, card),
        data.has("peer"), sent, received)
    fun context() = "Alphy/changes/v1/$scope".toByteArray()
}

private fun VaultSession.saveLink(link: Link, create: Boolean = false) {
    val data = link.data.toString().toByteArray()
    require(data.size <= 1_000_000)
    val values = ContentValues().apply {
        put("id", link.id)
        put("scope", keys.bucket("peers:${link.space}"))
        put("payload", keys.seal("peer:${link.id}", data))
    }
    if (create) db.insertOrThrow("memory_peers", null, values)
    else check(db.update("memory_peers", values, "id=?", arrayOf(link.id)) == 1)
}

private fun VaultSession.link(id: String): Link =
    db.rawQuery("SELECT payload FROM memory_peers WHERE id=?", arrayOf(id)).use { rows ->
        require(rows.moveToFirst())
        Link(id, JSONObject(keys.open("peer:$id", rows.getBlob(0)).decodeToString())).also {
            require(it.area in space(it.space).areas && it.area != MemoryArea.INBOX)
        }
    }

internal fun MemoryStore.peers(access: MemoryAccess): List<MemoryPeer> = read {
    val allowed = space(access.space).areas.intersect(access.areas)
    db.rawQuery("SELECT id FROM memory_peers WHERE scope=?", arrayOf(keys.bucket("peers:${access.space}"))).use { rows ->
        buildList {
            while (rows.moveToNext()) {
                val peer = link(rows.getString(0))
                check(peer.space == access.space)
                if (peer.area in allowed) add(peer.info())
            }
        }
    }
}

internal fun MemoryStore.newPeer(access: MemoryAccess, label: String): MemoryPeer = transaction {
    val area = requireNotNull(access.areas.singleOrNull())
    require(area in space(access.space).areas && area != MemoryArea.INBOX)
    require(label.isNotBlank() && label.length <= 60 && label.none(Char::isISOControl))
    val id = UUID.randomUUID().toString()
    val data = JSONObject().put("space", access.space).put("area", area.name).put("label", label.trim())
        .put("local", MemoryDeviceKeys.create(keys, id)).put("known", JSONObject()).put("sent", 0L).put("received", 0L)
    val peer = Link(id, data)
    saveLink(peer, create = true)
    peer.info()
}

internal fun MemoryStore.peerCard(id: String): ByteArray = read { link(id).card }

internal fun MemoryStore.pairPeer(id: String, card: ByteArray, code: String) = transaction {
    val link = link(id)
    require(!link.data.has("peer") && !link.card.contentEquals(card))
    MemoryDeviceKeys.checkCard(card)
    require(MemoryDeviceKeys.code(link.scope, card).replace(" ", "") == code.replace(" ", "").uppercase())
    val fingerprint = keys.bucket("blocked:" + card.digest().base64())
    db.rawQuery("SELECT 1 FROM memory_revoked WHERE fingerprint=?", arrayOf(fingerprint)).use { require(!it.moveToFirst()) }
    link.data.put("peer", card.base64())
    saveLink(link)
    link.info()
}

internal fun MemoryStore.revokePeer(id: String) = transaction {
    val link = link(id)
    if (link.data.has("peer")) {
        db.execSQL("INSERT OR IGNORE INTO memory_revoked VALUES (?)", arrayOf(keys.bucket("blocked:" + link.peer.digest().base64())))
    }
    check(db.delete("memory_peers", "id=?", arrayOf(id)) == 1)
}

/** Remove model consent, source-provider access and local revision numbers from the comparison. */
private fun MemoryFact.portable(): MemoryFact = copy(
    revision = 1L,
    attachment = attachment?.copy(uri = "", retainedAccess = false),
    details = details.copy(disclosure = Disclosure.LOCAL_ONLY,
        sourceKind = details.sourceKind.takeUnless { details.origin == Origin.CONNECTOR }),
)

private fun MemoryFact.versionHash() = portable().archiveRow().toString().toByteArray().digest().base64()

/** Private proactive statements and files stay on this device, also after reclassification. */
private val MemoryFact.localCommitment get() = details.privateHistory &&
    (details.type == RecordType.GOAL || details.type == RecordType.APPOINTMENT || hasOriginal || attachment != null ||
        details.origin == Origin.STATEMENT || details.origin == Origin.DOCUMENT)

/** A full snapshot can cross a lost file. Explicit withdrawals apply only to records known on this link. */
internal fun MemoryStore.sendChanges(id: String): ByteArray = transaction {
    val link = link(id)
    val receiver = link.peer
    val current = records(link.access).filterNot { it.localCommitment }
    val present = current.mapTo(mutableSetOf()) { it.id }
    val gone = link.known.keys().asSequence().filterNot { it in present || read(it)?.localCommitment == true }.toList()
    val rows = JSONArray()
    var budget = MAX_EXCHANGE_BYTES - 2048 - gone.sumOf { it.length + 4 }
    for (record in current) {
        if (record.details.processing == Processing.PENDING) continue
        val row = record.portable().archiveRow().put("base", link.known.optString(record.id, ""))
        if (record.hasOriginal) row.put("bytes", original(record).base64())
        budget -= row.toString().toByteArray().size + 1
        require(budget > 0)
        rows.put(row)
        if (!link.known.has(record.id)) link.known.put(record.id, "")
    }
    val next = Math.incrementExact(link.sent)
    val bytes = JSONObject().put("version", 1).put("sequence", next).put("records", rows)
        .put("withdrawn", JSONArray(gone)).toString().toByteArray()
    val packet = try {
        MemoryDeviceKeys.seal(keys, id, link.local, receiver, link.context(), bytes)
    } finally { bytes.fill(0) }
    link.data.put("sent", next)
    saveLink(link)
    packet
}

internal data class PeerConflict(val local: MemoryFact, val incoming: MemoryFact)

internal class PeerPreview internal constructor(
    val id: String, val sequence: Long, val added: Int, val updated: Int, val skipped: Int,
    val conflicts: List<PeerConflict>, val removed: List<MemoryFact>,
    internal val packet: ByteArray, internal val before: Map<String, Long>, internal val digest: String,
)

private class ImportPlan(
    val link: Link,
    val preview: PeerPreview,
    val writes: List<Pair<MemoryFact, Boolean>>,
    val originals: Map<String, ByteArray>,
)

private fun VaultSession.plan(id: String, packet: ByteArray): ImportPlan {
    val link = link(id)
    val data = MemoryDeviceKeys.open(keys, id, link.local, link.peer, link.context(), packet)
    val document = try { JSONObject(data.decodeToString()) } finally { data.fill(0) }
    val counter = document.getLong("sequence")
    require(document.getInt("version") == 1 && counter > link.received)
    val scope = space(link.space)
    val current = records(link.access).filterNot { it.localCommitment }.associateBy { it.id }
    val writes = mutableListOf<Pair<MemoryFact, Boolean>>()
    val removed = mutableListOf<MemoryFact>()
    val conflicts = mutableListOf<PeerConflict>()
    val originals = mutableMapOf<String, ByteArray>()
    val processed = HashSet<String>()
    val sources = HashSet<String>()
    val deleted = document.getJSONArray("withdrawn")
    val rows = document.getJSONArray("records")
    require(rows.length() + deleted.length() <= 20_000)
    for (i in 0 until deleted.length()) {
        val key = deleted.getString(i)
        require(processed.add(key))
        if (link.known.has(key)) current[key]?.let { removed.add(it) }
    }
    var added = 0
    var skipped = 0
    for (i in 0 until rows.length()) {
        val row = rows.getJSONObject(i)
        val remote = row.archiveFact(scope)
        val key = remote.id
        val source = remote.details.sourceId
        require(processed.add(key) && remote.details.area == link.area && remote.details.processing != Processing.PENDING)
        require(source == null || sources.add(source))
        val local = current[key]
        if (isForgotten(key, link.space, source) || local == null && (read(key) != null ||
            source != null && fromSource(scope.id, source) != null)) {
            skipped++
            continue
        }
        val theirs = remote.versionHash()
        val previous = link.known.optString(key, "")
        link.known.put(key, theirs)
        if (local == null) {
            if (remote.hasOriginal) {
                val bytes = row.getString("bytes").unbase64()
                require(bytes.size in 1..MAX_ORIGINAL_BYTES && originalIdentity(bytes) == source)
                originals[key] = bytes
            } else require(!row.has("bytes"))
            writes.add(remote.copy(revision = 1L) to true)
            added++
            continue
        }
        require(local.details.sourceId == source && local.details.origin == remote.details.origin &&
            local.source == remote.source && local.savedAt == remote.savedAt && local.hasOriginal == remote.hasOriginal)
        val ours = local.versionHash()
        if (ours == theirs || previous == theirs) { skipped++; continue }
        val update = remote.copy(revision = Math.incrementExact(local.revision),
            attachment = remote.attachment?.copy(uri = local.attachment?.uri.orEmpty(),
                retainedAccess = local.attachment?.retainedAccess == true),
            details = remote.details.copy(sourceKind = local.details.sourceKind))
        if (ours == previous || ours == row.getString("base")) writes.add(update to false)
        else conflicts.add(PeerConflict(local, update))
    }
    val preview = PeerPreview(id, counter, added, writes.size - added, skipped, conflicts, removed,
        packet, current.mapValues { it.value.revision }, packet.digest().base64())
    return ImportPlan(link, preview, writes, originals)
}

internal fun MemoryStore.previewChanges(id: String, packet: ByteArray) = transaction { plan(id, packet).preview }

/** Nothing is written at preview time. A new revision, a revoked peer or a newer packet invalidates the review. */
internal fun MemoryStore.applyChanges(preview: PeerPreview, acceptIncoming: Set<String>): List<MemoryFact> = transaction {
    require(preview.packet.digest().base64() == preview.digest)
    val plan = plan(preview.id, preview.packet)
    val now = plan.preview
    require(now.sequence == preview.sequence && now.before == preview.before &&
        now.conflicts == preview.conflicts && now.removed == preview.removed &&
        now.added == preview.added && now.updated == preview.updated && now.skipped == preview.skipped)
    require(acceptIncoming.all { id -> now.conflicts.any { it.local.id == id } })
    val changed = mutableListOf<MemoryFact>()
    now.removed.forEach { rememberDeletion(it); changed.add(it) }
    for ((fact, insert) in plan.writes) {
        write(fact, insert)
        keepOnDevice(fact)
        plan.originals[fact.id]?.let { putOriginal(fact.id, it) }
        changed.add(fact)
    }
    now.conflicts.filter { it.local.id in acceptIncoming }.forEach {
        write(it.incoming, false)
        keepOnDevice(it.incoming)
        changed.add(it.incoming)
    }
    plan.link.data.put("received", now.sequence)
    saveLink(plan.link)
    changed
}
