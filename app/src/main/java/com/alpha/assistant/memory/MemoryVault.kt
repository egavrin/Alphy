package com.alpha.assistant.memory

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

internal fun ByteArray.base64(): String = Base64.encodeToString(this, Base64.NO_WRAP)
internal fun String.unbase64(): ByteArray = Base64.decode(this, Base64.NO_WRAP)

/** Each database has an independent content key and lookup key, wrapped together by Android Keystore. */
internal class VaultKeys(bytes: ByteArray) {
    private val content = SecretKeySpec(bytes, 0, 32, "AES")
    private val lookup = SecretKeySpec(bytes, 32, 32, "HmacSHA256")
    init { require(bytes.size == 64) }

    fun bucket(label: String): String = Mac.getInstance("HmacSHA256").run {
        init(lookup)
        doFinal(label.toByteArray()).base64()
    }

    fun seal(label: String, data: ByteArray): ByteArray = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(Cipher.ENCRYPT_MODE, content)
        updateAAD(label.toByteArray())
        check(iv.size == 12)
        iv + doFinal(data)
    }

    fun open(label: String, data: ByteArray): ByteArray = try {
        check(data.size >= 28)
        Cipher.getInstance("AES/GCM/NoPadding").run {
            init(Cipher.DECRYPT_MODE, content, GCMParameterSpec(128, data, 0, 12))
            updateAAD(label.toByteArray())
            doFinal(data, 12, data.size - 12)
        }
    } catch (failure: Exception) {
        throw IllegalStateException("Cannot verify a Memory payload.", failure)
    }
}

internal fun MemoryFact.payload(): JSONObject = JSONObject()
    .put("text", text).put("savedAt", savedAt).put("kind", kind.name).put("details", details.json())
    .put("file", attachment?.let { a -> JSONObject().put("uri", a.uri).put("name", a.name).put("mime", a.mime)
        .put("text", a.text).put("retained", a.retainedAccess).put("pages", JSONArray(a.pages)) })
    .also { if (source == MemorySource.TALK) it.put("source", source.name) }

/** The checked column has the two first sources only. A record from talk names its source in the sealed payload. */
private val MemorySource.column get() = if (this == MemorySource.TALK) MemorySource.ACCEPTED_SUGGESTION else this

internal fun JSONObject.fact(id: String, source: MemorySource, revision: Long): MemoryFact {
    val file = optJSONObject("file")?.let { a ->
        val pages = a.getJSONArray("pages")
        require(pages.length() <= 32)
        MemoryAttachment(a.getString("uri"), a.getString("name"), a.getString("mime"), a.getString("text"),
            a.getBoolean("retained"), List(pages.length()) { pages.getString(it) })
    }
    val origin = if (has("source")) MemorySource.valueOf(getString("source")) else source
    return MemoryFact(id, getString("text"), origin, revision, getLong("savedAt"), MemoryKind.valueOf(getString("kind")),
        file, getJSONObject("details").details())
}

/** A session never crosses a store lock. SQLite transactions protect the boundaries between store instances. */
internal class VaultSession(val db: SQLiteDatabase, val keys: VaultKeys) {
    private fun route(space: String, area: MemoryArea) = keys.bucket("area:$space:${area.name}")
    private fun label(id: String, source: MemorySource, revision: Long) = "record:$id:${source.column.name}:$revision"

    fun space(id: String): MemorySpace {
        if (id == SELF) return MemorySpace.owner
        return db.rawQuery("SELECT payload FROM memory_spaces WHERE id=?", arrayOf(id)).use { rows ->
            require(rows.moveToFirst()) { "Unknown Memory space." }
            decodeSpace(id, rows.getBlob(0))
        }
    }

    private fun decodeSpace(id: String, data: ByteArray): MemorySpace {
        val json = JSONObject(keys.open("space:$id", data).decodeToString())
        return MemorySpace(id, SpaceKind.valueOf(json.getString("kind")), json.getString("label"))
    }

    fun spaces(): List<MemorySpace> = db.rawQuery("SELECT id,payload FROM memory_spaces ORDER BY rowid", null).use { rows ->
        buildList {
            add(MemorySpace.owner)
            while (rows.moveToNext()) add(decodeSpace(rows.getString(0), rows.getBlob(1)))
        }
    }

    fun addSpace(space: MemorySpace) {
        require(space.kind != SpaceKind.PERSONAL && space.label.isNotBlank() && space.label.length <= 80)
        require(UUID.fromString(space.id).toString() == space.id)
        val data = JSONObject().put("kind", space.kind.name).put("label", space.label).toString().toByteArray()
        db.insertOrThrow("memory_spaces", null, ContentValues().apply {
            put("id", space.id)
            put("payload", keys.seal("space:${space.id}", data))
        })
    }

    fun records(access: MemoryAccess): List<MemoryFact> {
        val allowed = space(access.space).areas.intersect(access.areas)
        if (allowed.isEmpty()) return emptyList()
        val buckets = allowed.associateBy { route(access.space, it) }
        val slots = buckets.keys.joinToString(",") { "?" }
        val sql = "SELECT f.id,f.text,f.source,f.revision,r.bucket FROM memory_routes r " +
            "JOIN memory_facts f ON r.id=f.id WHERE r.bucket IN ($slots) ORDER BY f.rowid DESC"
        return db.rawQuery(sql, buckets.keys.toTypedArray()).use { rows ->
            val result = buildList {
                while (rows.moveToNext()) {
                    val fact = decode(rows.getString(0), rows.getBlob(1), rows.getString(2), rows.getLong(3))
                    check(fact.details.space == access.space && fact.details.area == buckets[rows.getString(4)])
                    if (access.permits(fact)) add(fact)
                }
            }
            if (access.entityId != null && result.none { it.details.type == it.details.area.entityType &&
                it.details.validAt(System.currentTimeMillis()) && it.details.processing == Processing.READY }) emptyList()
            else result
        }
    }

    /** Check the host-selected route and revision before opening this one encrypted record. */
    fun scopedFact(id: String, access: MemoryAccess, revision: Long? = null): MemoryFact? {
        require(access.entityId == null)
        val area = access.areas.single()
        if (area !in space(access.space).areas) return null
        return db.rawQuery(
            "SELECT f.text,f.source,f.revision FROM memory_routes r JOIN memory_facts f ON r.id=f.id " +
                "WHERE r.id=? AND r.bucket=?",
            arrayOf(id, route(access.space, area)),
        ).use { row ->
            if (!row.moveToFirst() || revision != null && revision != row.getLong(2)) return null
            decode(id, row.getBlob(0), row.getString(1), row.getLong(2)).takeIf(access::permits)
        }
    }

    /** The identity of one explicit sealed row. It decrypts nothing and grants no access. */
    fun scopedStamp(id: String, access: MemoryAccess, revision: Long): String? {
        require(access.entityId == null)
        val area = access.areas.single()
        if (area !in space(access.space).areas) return null
        return db.rawQuery(
            "SELECT f.text FROM memory_routes r JOIN memory_facts f ON r.id=f.id " +
                "WHERE r.id=? AND r.bucket=? AND f.source=? AND f.revision=?",
            arrayOf(id, route(access.space, area), MemorySource.EXPLICIT_SAVE_COMMAND.name, revision.toString()),
        ).use { row ->
            if (!row.moveToFirst()) null
            else java.security.MessageDigest.getInstance("SHA-256").digest(row.getBlob(0)).base64()
        }
    }

    private fun decode(id: String, bytes: ByteArray, source: String, revision: Long): MemoryFact {
        val kind = MemorySource.valueOf(source)
        val json = JSONObject(keys.open(label(id, kind, revision), bytes).decodeToString())
        return json.fact(id, kind, revision)
    }

    fun read(id: String): MemoryFact? = db.rawQuery(
        "SELECT id,text,source,revision FROM memory_facts WHERE id=?", arrayOf(id),
    ).use { row -> if (row.moveToFirst()) decode(row.getString(0), row.getBlob(1), row.getString(2), row.getLong(3)) else null }

    fun requireRevision(id: String, revision: Long): MemoryFact {
        val fact = read(id) ?: throw MemoryStoreException(MemoryRejection.FACT_NOT_FOUND)
        if (fact.revision != revision) throw MemoryStoreException(MemoryRejection.STALE_REVISION)
        return fact
    }

    fun write(fact: MemoryFact, insert: Boolean): MemoryFact {
        require(fact.text.isNotBlank() && fact.revision >= 1)
        fact.details.validate()
        require(fact.details.area in space(fact.details.space).areas)
        val bytes = keys.seal(label(fact.id, fact.source, fact.revision), fact.payload().toString().toByteArray())
        val row = ContentValues().apply {
            put("id", fact.id)
            put("text", bytes)
            put("source", fact.source.column.name)
            put("revision", fact.revision)
        }
        if (insert) db.insertOrThrow("memory_facts", null, row)
        else check(db.update("memory_facts", row, "id=?", arrayOf(fact.id)) == 1)
        val route = ContentValues().apply {
            put("id", fact.id)
            put("bucket", route(fact.details.space, fact.details.area))
            put("source_token", fact.details.sourceId?.let { sourceToken(fact.details.space, it) })
        }
        if (db.update("memory_routes", route, "id=?", arrayOf(fact.id)) == 0) db.insertOrThrow("memory_routes", null, route)
        com.alpha.assistant.semantic.SessionVectors.invalidate(requireNotNull(db.path), fact.id)
        // Android can write a row too large for a cursor window. Verify it before commit.
        check(read(fact.id) == fact) { "The Memory write failed verification." }
        return fact
    }

    fun sourceToken(space: String, source: String) = keys.bucket("source:$space:$source")
    fun fromSource(space: String, source: String): MemoryFact? =
        db.rawQuery("SELECT id FROM memory_routes WHERE source_token=?", arrayOf(sourceToken(space, source))).use { row ->
            if (!row.moveToFirst()) null else checkNotNull(read(row.getString(0))).also {
                check(it.details.space == space && it.details.sourceId == source)
            }
        }

    fun rememberDeletion(fact: MemoryFact) {
        if (fact.details.space == SELF && fact.attachment == null && fact.details.origin in setOf(Origin.MESSAGE, Origin.STATEMENT))
            suppressSuggestion(fact.text)
        val tombstone = JSONObject().put("space", fact.details.space).put("source", fact.details.sourceId)
            .put("revision", fact.revision).put("deletedAt", System.currentTimeMillis())
        db.insertOrThrow("memory_forgotten", null, ContentValues().apply {
            put("id", fact.id)
            fact.details.sourceId?.let { put("source_token", sourceToken(fact.details.space, it)) }
            put("payload", keys.seal("forgotten:${fact.id}", tombstone.toString().toByteArray()))
        })
        check(db.delete("memory_facts", "id=?", arrayOf(fact.id)) == 1)
        com.alpha.assistant.semantic.SessionVectors.invalidate(requireNotNull(db.path), fact.id)
    }

    fun isForgotten(id: String, space: String, source: String?): Boolean {
        val token = source?.let { sourceToken(space, it) } ?: ""
        return db.rawQuery("SELECT 1 FROM memory_forgotten WHERE id=? OR source_token=? LIMIT 1", arrayOf(id, token))
            .use { it.moveToFirst() }
    }

    fun putOriginal(id: String, bytes: ByteArray) {
        require(bytes.isNotEmpty() && bytes.size <= MAX_ORIGINAL_BYTES)
        var offset = 0
        var position = 0
        while (offset < bytes.size) {
            val end = minOf(bytes.size, offset + 256 * 1024)
            db.insertOrThrow("memory_originals", null, ContentValues().apply {
                put("id", id)
                put("position", position)
                put("payload", keys.seal("part:$id:$position", bytes.copyOfRange(offset, end)))
            })
            offset = end
            position++
        }
    }

    fun original(fact: MemoryFact): ByteArray {
        val output = java.io.ByteArrayOutputStream()
        db.rawQuery("SELECT position,payload FROM memory_originals WHERE id=? ORDER BY position", arrayOf(fact.id)).use { rows ->
            var expected = 0
            while (rows.moveToNext()) {
                check(rows.getInt(0) == expected)
                output.write(keys.open("part:${fact.id}:$expected", rows.getBlob(1)))
                check(output.size() <= MAX_ORIGINAL_BYTES)
                expected++
            }
        }
        return output.toByteArray().also { check(it.isNotEmpty() && originalIdentity(it) == fact.details.sourceId) }
    }
}

internal const val MAX_ORIGINAL_BYTES = 8 * 1024 * 1024
internal fun originalIdentity(data: ByteArray) = "file:" + java.security.MessageDigest.getInstance("SHA-256").digest(data).base64()

/** Keep the exact v2/v3 tables. A failed upgrade rolls back all payloads and the schema version. */
internal class MemoryVault(context: Context, name: String) : SQLiteOpenHelper(
    context, name, VERSION, SQLiteDatabase.OpenParams.Builder().addOpenFlags(SQLiteDatabase.NO_LOCALIZED_COLLATORS)
        .setErrorHandler { }.build(),
) {
    private val wrapping = MemoryCipher(name, "alpha.memory.vault.v4")
    private val previous = MemoryCipher(name)
    private lateinit var keys: VaultKeys

    fun session(): VaultSession = VaultSession(writableDatabase, keys)
    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
        db.rawQuery("PRAGMA secure_delete=ON", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
    }

    override fun onCreate(db: SQLiteDatabase) {
        if (db.version == VERSION) return
        db.requireSchema(emptyList())
        oldSchema.forEach(db::execSQL)
        initialize(db)
    }

    private fun initialize(db: SQLiteDatabase): VaultSession {
        (additions + deviceTables + cloudTables + suggestionTables + goalTables + agentTables).forEach(db::execSQL)
        val material = ByteArray(64).also { SecureRandom().nextBytes(it) }
        try {
            val wrapped = wrapping.sealOutput("content-keys", material.base64())
            db.execSQL("INSERT INTO memory_vault VALUES (1,?)", arrayOf(wrapped))
            keys = unwrap(db)
        } finally { material.fill(0) }
        return VaultSession(db, keys).also { it.initializeCloudRules(); it.initializeSuggestions() }
    }

    private fun unwrap(db: SQLiteDatabase) = db.rawQuery("SELECT wrapped FROM memory_vault WHERE id=1", null).use {
        check(it.moveToFirst())
        val material = wrapping.openOutput("content-keys", it.getString(0)).unbase64()
        try { VaultKeys(material) } finally { material.fill(0) }
    }

    override fun onOpen(db: SQLiteDatabase) {
        db.requireSchema(oldSchema + additions + deviceTables + cloudTables + suggestionTables + goalTables + agentTables)
        keys = unwrap(db)
        VaultSession(db, keys).cloudVersion()
        db.rawQuery("SELECT COUNT(*) FROM memory_facts f LEFT JOIN memory_routes r ON f.id=r.id WHERE r.id IS NULL", null)
            .use { check(it.moveToFirst() && it.getLong(0) == 0L) }
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 2..8 && newVersion == VERSION) { "Unknown memory database version $oldVersion." }
        if (oldVersion >= 4) {
            db.requireSchema(oldSchema + additions + (if (oldVersion >= 5) deviceTables else emptyList()) +
                (if (oldVersion >= 6) cloudTables else emptyList()) + (if (oldVersion >= 7) suggestionTables else emptyList()) +
                (if (oldVersion >= 8) goalTables else emptyList()))
            val vault = VaultSession(db, unwrap(db))
            // Add policy tables only after authenticating the existing rows. Never rewrite their contents.
            db.rawQuery("SELECT id FROM memory_facts", null).use { rows ->
                while (rows.moveToNext()) checkNotNull(vault.read(rows.getString(0)))
            }
            vault.authenticate(oldVersion)
            if (oldVersion == 4) deviceTables.forEach(db::execSQL)
            if (oldVersion < 6) {
                cloudTables.forEach(db::execSQL)
                vault.initializeCloudRules()
                check(vault.cloudRules().areas.isEmpty())
            } else vault.cloudRules() // Authenticate every prior cloud policy without changing it.
            if (oldVersion < 7) {
                suggestionTables.forEach(db::execSQL)
                vault.initializeSuggestions()
                vault.verifySuggestionDefaults()
            }
            if (oldVersion < 8) goalTables.forEach(db::execSQL)
            agentTables.forEach(db::execSQL)
            return
        }
        db.requireSchema(oldSchema)
        val vault = initialize(db)
        val ids = db.rawQuery("SELECT id FROM memory_facts", null).use { rows ->
            buildList { while (rows.moveToNext()) add(rows.getString(0)) }
        }
        for (id in ids) {
            val original = db.rawQuery("SELECT text,source,revision FROM memory_facts WHERE id=?", arrayOf(id)).use { row ->
                check(row.moveToFirst())
                val source = MemorySource.valueOf(row.getString(1))
                val revision = row.getLong(2)
                if (oldVersion == 2) {
                    check(row.getType(0) == android.database.Cursor.FIELD_TYPE_STRING)
                    MemoryFact(id, row.getString(0), source, revision)
                } else previous.open(id, row.getBlob(0), source, revision)
            }
            vault.write(original.copy(details = original.details.copy(origin = Origin.LEGACY, disclosure = Disclosure.LOCAL_ONLY)), false)
        }
    }

    /** Open each other sealed row of the old version. This writes nothing. */
    private fun VaultSession.authenticate(oldVersion: Int) {
        fun rows(sql: String, label: (String) -> String) = db.rawQuery(sql, null).use { rows ->
            while (rows.moveToNext()) this.keys.open(label(rows.getString(0)), rows.getBlob(1)).fill(0)
        }
        val scopes = spaces().associate { this.keys.bucket("views:${it.id}") to it.id }
        rows("SELECT id||':'||position,payload FROM memory_originals") { "part:$it" }
        rows("SELECT id,payload FROM memory_forgotten") { "forgotten:$it" }
        rows("SELECT scope||':'||id,payload FROM memory_views") {
            "view:${scopes.getValue(it.substringBefore(':'))}:${it.substringAfter(':')}"
        }
        if (oldVersion >= 5) rows("SELECT id,payload FROM memory_peers") { "peer:$it" }
        if (oldVersion >= 7) suggestionData()
        if (oldVersion >= 8) rows("SELECT id,payload FROM memory_goals") { "goal:$it" }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int): Unit =
        error("Unknown memory database version $oldVersion.")

    private fun SQLiteDatabase.requireSchema(schema: List<String>) {
        rawQuery("SELECT sql FROM sqlite_master WHERE substr(name, 1, 7) <> 'sqlite_'", null).use { rows ->
            val actual = buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
            check(actual == schema.toSet()) { "Unknown memory database schema." }
        }
    }

    private companion object {
        const val VERSION = 9
        val agentTables = listOf(
            "CREATE TABLE memory_agent_goals(id TEXT PRIMARY KEY NOT NULL REFERENCES memory_facts(id) ON DELETE CASCADE,payload BLOB NOT NULL)",
            "CREATE TABLE memory_agent_runs(id TEXT PRIMARY KEY NOT NULL,payload BLOB NOT NULL)",
        )
        val goalTables = listOf(
            "CREATE TABLE memory_goals(id TEXT PRIMARY KEY NOT NULL REFERENCES memory_facts(id) ON DELETE CASCADE,payload BLOB NOT NULL)",
        )
        val suggestionTables = listOf(
            "CREATE TABLE memory_suggestions(id INTEGER PRIMARY KEY CHECK(id=1),payload BLOB NOT NULL)",
            "CREATE TABLE memory_suggestion_blocks(token TEXT PRIMARY KEY NOT NULL)",
        )
        val cloudTables = listOf(
            "CREATE TABLE memory_cloud_defaults(id INTEGER PRIMARY KEY CHECK(id=1),payload BLOB NOT NULL)",
            "CREATE TABLE memory_cloud_records(id TEXT PRIMARY KEY NOT NULL REFERENCES memory_facts(id) ON DELETE CASCADE,payload BLOB NOT NULL)",
        )
        val deviceTables = listOf(
            "CREATE TABLE memory_peers(id TEXT PRIMARY KEY NOT NULL,scope TEXT NOT NULL,payload BLOB NOT NULL)",
            "CREATE TABLE memory_revoked(fingerprint TEXT PRIMARY KEY NOT NULL)",
        )
        val oldSchema = listOf("""CREATE TABLE memory_facts(
            id TEXT PRIMARY KEY NOT NULL,
            text TEXT NOT NULL,
            source TEXT NOT NULL CHECK(source IN ('EXPLICIT_SAVE_COMMAND', 'ACCEPTED_SUGGESTION')),
            revision INTEGER NOT NULL CHECK(revision >= 1)
        )""", """CREATE TABLE memory_suggestion_receipts(
            acceptance_id TEXT PRIMARY KEY NOT NULL,
            fingerprint BLOB NOT NULL CHECK(typeof(fingerprint) = 'blob' AND length(fingerprint) = 32)
        )""")
        val additions = listOf(
            "CREATE TABLE memory_vault(id INTEGER PRIMARY KEY CHECK(id=1),wrapped TEXT NOT NULL)",
            "CREATE TABLE memory_spaces(id TEXT PRIMARY KEY NOT NULL,payload BLOB NOT NULL)",
            "CREATE TABLE memory_routes(id TEXT PRIMARY KEY NOT NULL REFERENCES memory_facts(id) ON DELETE CASCADE,bucket TEXT NOT NULL,source_token TEXT UNIQUE)",
            "CREATE INDEX memory_bucket ON memory_routes(bucket)",
            "CREATE TABLE memory_originals(id TEXT NOT NULL REFERENCES memory_facts(id) ON DELETE CASCADE,position INTEGER NOT NULL,payload BLOB NOT NULL,PRIMARY KEY(id,position))",
            "CREATE TABLE memory_forgotten(id TEXT PRIMARY KEY NOT NULL,source_token TEXT,payload BLOB NOT NULL)",
            "CREATE INDEX memory_tokens ON memory_forgotten(source_token)",
            "CREATE TABLE memory_views(id TEXT PRIMARY KEY NOT NULL,scope TEXT NOT NULL,payload BLOB NOT NULL)",
        )
    }
}
