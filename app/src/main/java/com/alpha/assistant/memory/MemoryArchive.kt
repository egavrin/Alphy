package com.alpha.assistant.memory

import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal const val MAX_ARCHIVE_BYTES = 48 * 1024 * 1024
internal data class RestoreResult(val added: Int, val conflicts: Int, val skipped: Int, val removed: List<String> = emptyList())

/** A file contains one explicitly chosen space. Never export credentials, URI grants, private chat or a device key. */
internal fun MemoryStore.backup(password: CharArray, access: MemoryAccess = MemoryAccess()): ByteArray {
    require(password.size in 12..256)
    val plain = transaction {
        val scope = space(access.space)
        val rows = JSONArray()
        var budget = MAX_ARCHIVE_BYTES - 1024
        for (fact in records(access)) {
            val row = fact.archiveRow()
            if (fact.hasOriginal) row.put("bytes", original(fact).base64())
            budget -= row.toString().toByteArray().size + 1
            require(budget > 0) { "This archive exceeds the file limit." }
            rows.put(row)
        }
        JSONObject().put("version", 1).put("space", scope.id).put("label", scope.label).put("kind", scope.kind.name)
            .put("records", rows).toString().toByteArray()
    }
    return try { RecoveryFile.seal(plain, password) } finally { plain.fill(0) }
}

internal val MemoryFact.hasOriginal: Boolean get() = details.sourceId?.startsWith("file:") == true && attachment != null

internal fun MemoryFact.archiveRow() = JSONObject().put("id", id).put("revision", revision).put("source", source.name)
    .put("body", copy(attachment = attachment?.copy(uri = "", retainedAccess = false)).payload())

/** Restoring a file cannot silently replace a correction or undo a local deletion. */
internal fun MemoryStore.restore(bytes: ByteArray, password: CharArray): RestoreResult {
    val data = RecoveryFile.open(bytes, password)
    val json = try { JSONObject(data.decodeToString()) } finally { data.fill(0) }
    require(json.getInt("version") == 1)
    val target = MemorySpace(json.getString("space"), SpaceKind.valueOf(json.getString("kind")), json.getString("label"))
    val rows = json.getJSONArray("records")
    require(rows.length() <= 20_000)
    return transaction {
        val existing = spaces().find { it.id == target.id }
        if (existing == null) addSpace(target) else require(existing.kind == target.kind)
        var added = 0
        var conflicts = 0
        var skipped = 0
        val ids = HashSet<String>()
        for (i in 0 until rows.length()) {
            val row = rows.getJSONObject(i)
            val fact = row.archiveFact(target)
            require(ids.add(fact.id))
            val local = read(fact.id)
            when {
                isForgotten(fact.id, target.id, fact.details.sourceId) -> skipped++
                local != null -> {
                    if (local.archiveRow().similarPayload(fact.archiveRow())) skipped++ else conflicts++
                }
                fact.details.sourceId?.let { fromSource(target.id, it) } != null -> skipped++
                else -> {
                    write(fact, true)
                    keepOnDevice(fact)
                    if (fact.hasOriginal) {
                        val original = row.getString("bytes").unbase64()
                        require(originalIdentity(original) == fact.details.sourceId)
                        putOriginal(fact.id, original)
                    } else require(!row.has("bytes"))
                    added++
                }
            }
        }
        RestoreResult(added, conflicts, skipped)
    }
}

private fun JSONObject.similarPayload(other: JSONObject) = toString() == other.toString()

internal fun JSONObject.archiveFact(space: MemorySpace): MemoryFact {
    val id = getString("id")
    require(id.length in 1..160 && id.none(Char::isISOControl))
    val original = getJSONObject("body").fact(id, MemorySource.valueOf(getString("source")), getLong("revision"))
    require(original.details.space == space.id && original.details.area in space.areas)
    require(original.attachment?.retainedAccess != true && original.attachment?.uri.isNullOrEmpty())
    require(original.savedAt >= 0 && original.revision >= 1 && original.text.isNotBlank())
    require((original.attachment?.text?.length ?: 0) <= MAX_DOCUMENT_CHARS)
    // An archive cannot grant a new device model access or access to the first device's providers.
    val d = original.details
    return original.copy(details = d.copy(disclosure = Disclosure.LOCAL_ONLY,
        sourceKind = if (d.origin == Origin.CONNECTOR) null else d.sourceKind))
}

internal object RecoveryFile {
    private val header = "Alphy-Memory-1\n".toByteArray()
    private const val SALT = 16
    private const val IV = 12

    private fun derive(password: CharArray, salt: ByteArray): SecretKeySpec {
        require(password.size in 12..256)
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        return try {
            val bytes = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { SecretKeySpec(bytes, "AES") } finally { bytes.fill(0) }
        } finally { spec.clearPassword() }
    }

    fun seal(plain: ByteArray, password: CharArray): ByteArray {
        require(plain.size <= MAX_ARCHIVE_BYTES - header.size - SALT - IV - 16)
        val salt = ByteArray(SALT).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, derive(password, salt))
        check(cipher.iv.size == IV)
        cipher.updateAAD(header)
        return header + salt + cipher.iv + cipher.doFinal(plain)
    }

    fun open(bytes: ByteArray, password: CharArray): ByteArray {
        val start = header.size + SALT + IV
        require(bytes.size in start + 16..MAX_ARCHIVE_BYTES && bytes.copyOfRange(0, header.size).contentEquals(header))
        val salt = bytes.copyOfRange(header.size, header.size + SALT)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, derive(password, salt), GCMParameterSpec(128, bytes, header.size + SALT, IV))
        cipher.updateAAD(header)
        return cipher.doFinal(bytes, start, bytes.size - start)
    }
}
