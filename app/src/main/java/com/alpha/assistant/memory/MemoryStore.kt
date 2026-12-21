package com.alpha.assistant.memory

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.alpha.assistant.semantic.SemanticIndex
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SemanticUnavailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.Closeable
import java.util.UUID

/** Stores memory facts in an independent, private database. */
class MemoryStore(context: Context, name: String = "alpha-memory.db") : Closeable {
    init {
        require(name.isNotBlank() && '/' !in name && name != "." && name != "..") {
            "The memory database requires a file name."
        }
    }

    internal val app = context.applicationContext
    private val cipher = MemoryCipher(name)
    private val helper = MemoryDatabase(app, name)
    private val lifecycleLock = Any()
    @Volatile private var closeRequested = false

    /** Upgrade existing records without waiting for a visit to Memory. Retry old index cleanup on each launch. */
    internal suspend fun prepareExisting() = withContext(Dispatchers.IO) {
        val name = checkNotNull(helper.databaseName)
        if (!app.getDatabasePath(name).exists()) return@withContext
        try {
            SemanticIndex.get(app, "memory:$name").update({ emptyList() }) { _, _ -> false }
        } catch (_: SemanticUnavailable) {
            Log.w("AlphySemantic", "Could not remove the old memory search index.")
        }
        list()
        Unit
    }

    /** Reject new operations immediately. Call close to release the database. */
    fun beginClose() {
        closeRequested = true
    }

    /** Finish the current operation and close this store permanently. */
    override fun close() {
        beginClose()
        synchronized(lifecycleLock) { helper.close() }
    }

    /** The caller must verify that the user issued an explicit save command. */
    fun saveExplicitFact(
        text: String,
        kind: MemoryKind = MemoryKind.PERSONAL,
        attachment: MemoryAttachment? = null,
    ): MemoryFact = withOpenStore {
        require(text.isNotBlank()) { "The memory fact requires text." }
        transaction {
            val fact = MemoryFact(UUID.randomUUID().toString(), text, MemorySource.EXPLICIT_SAVE_COMMAND,
                1, System.currentTimeMillis(), kind, attachment)
            val empty = rawQuery("SELECT 1 FROM $TABLE LIMIT 1", null).use { !it.moveToFirst() }
            insertOrThrow(TABLE, null, ContentValues().apply {
                put("id", fact.id)
                put("text", cipher.seal(fact, create = empty))
                put("source", fact.source.name)
                put("revision", fact.revision)
            })
            verifyWrite(fact)
        }
    }

    internal fun current(fact: MemoryFact): MemoryFact = withOpenStore {
        writableDatabase.requireRevision(fact.id, fact.revision)
    }

    internal fun recordIds(): Set<String> = withOpenStore {
        if (!app.getDatabasePath(checkNotNull(helper.databaseName)).exists()) return@withOpenStore emptySet()
        readableDatabase.rawQuery("SELECT id FROM $TABLE", null).use { rows ->
            buildSet { while (rows.moveToNext()) add(rows.getString(0)) }
        }
    }

    fun list(): List<MemoryFact> = withOpenStore { readFacts().sortedByDescending { it.savedAt } }

    fun edit(id: String, expectedRevision: Long, text: String, kind: MemoryKind? = null): MemoryFact = withOpenStore {
        require(text.isNotBlank()) { "The memory fact requires text." }
        transaction {
            val current = requireRevision(id, expectedRevision)
            val edited = current.copy(text = text, kind = kind ?: current.kind, revision = Math.incrementExact(current.revision))
            val changed = update(TABLE, ContentValues().apply {
                put("text", cipher.seal(edited))
                put("revision", edited.revision)
            }, "id=?", arrayOf(id))
            check(changed == 1) { "The memory edit failed." }
            verifyWrite(edited)
        }
    }

    fun delete(id: String, expectedRevision: Long): Unit = withOpenStore {
        transaction {
            requireRevision(id, expectedRevision)
            check(delete(TABLE, "id=?", arrayOf(id)) == 1) { "The memory deletion failed." }
        }
    }

    // Private text and its embeddings have the same lifetime. Never put them in the persistent search catalog.
    internal suspend fun search(query: String, cutoff: Float, limit: Int): List<MemoryFact> = withContext(Dispatchers.IO) {
        val ranked = SemanticRuntime.get(app).rank(query, list(), { it.text })
        withOpenStore {
            ranked.asSequence().filter { it.score >= cutoff }.mapNotNull { (hit, _) ->
                writableDatabase.read(hit.id)?.takeIf { it.revision == hit.revision }
            }.take(limit).toList()
        }
    }

    /** Select once when the request starts. Keep only the matched IDs and revisions. */
    internal suspend fun selectForRequest(query: String, purpose: MemoryPurpose): MemoryRequestSelection {
        val family = purpose.requestFamily()
        val matches = if (query.none(Char::isLetterOrDigit)) emptyList() else try {
            search(query, 0.82f, 25).distinctBy { it.text.trim().lowercase() }.take(5)
        } catch (failure: SemanticUnavailable) {
            Log.w("AlphySemantic", "Automatic memory retrieval unavailable", failure)
            emptyList()
        }
        return SelectedFacts(family, matches.map { FactRevision(it.id, it.revision) })
    }

    /**
     * Validate the entire selection before serialization. An edit or delete invalidates the request.
     * Serialize synchronously in the callback. Send the request after the callback returns.
     */
    internal fun <T> withRequestFacts(
        selection: MemoryRequestSelection,
        purpose: MemoryPurpose,
        inheritedProvenance: MemoryProvenance,
        serialize: (MemoryRequestFacts) -> T,
    ): T {
        val selected = selection as SelectedFacts
        require(selected.family == purpose.requestFamily()) { "The memory selection belongs to another request family." }
        if (selected.revisions.isEmpty()) {
            return serialize(MemoryRequestFacts(emptyList(), inheritedProvenance))
        }

        // The transaction excludes writes from other store instances during serialization.
        return withOpenStore {
            transaction {
                val texts = buildList {
                    for ((id, revision) in selected.revisions) {
                        val fact = read(id)
                        if (fact == null || fact.revision != revision) throw MemoryRequestInvalidatedException()
                        add(fact.text)
                    }
                }
                serialize(MemoryRequestFacts(texts, MemoryProvenance.MEMORY_DERIVED))
            }
        }
    }

    private enum class RequestFamily { CHAT, AGENT_PLAN }

    private class SelectedFacts(val family: RequestFamily, val revisions: List<FactRevision>) : MemoryRequestSelection {
        override val recordIds get() = revisions.map { it.id }
    }

    private data class FactRevision(val id: String, val revision: Long)

    private fun MemoryPurpose.requestFamily(): RequestFamily = when (this) {
        MemoryPurpose.CHAT_DECISION, MemoryPurpose.CHAT_ANSWER -> RequestFamily.CHAT
        MemoryPurpose.AGENT_PLAN -> RequestFamily.AGENT_PLAN
        MemoryPurpose.MINI_APP_GENERATION, MemoryPurpose.LESSON, MemoryPurpose.AUTOMATION ->
            throw IllegalArgumentException("This request purpose cannot use memory.")
    }

    private fun MemoryDatabase.readFacts(): List<MemoryFact> = writableDatabase.rawQuery(
        "SELECT $COLUMNS FROM $TABLE ORDER BY id", null,
    ).use { rows ->
        buildList {
            while (rows.moveToNext()) add(rows.fact())
        }
    }

    private fun SQLiteDatabase.read(id: String): MemoryFact? = rawQuery(
        "SELECT $COLUMNS FROM $TABLE WHERE id=?", arrayOf(id),
    ).use { row -> if (row.moveToFirst()) row.fact() else null }

    private fun SQLiteDatabase.requireRevision(id: String, expectedRevision: Long): MemoryFact {
        val fact = read(id) ?: throw MemoryStoreException(MemoryRejection.FACT_NOT_FOUND)
        if (fact.revision != expectedRevision) throw MemoryStoreException(MemoryRejection.STALE_REVISION)
        return fact
    }

    private fun SQLiteDatabase.verifyWrite(fact: MemoryFact): MemoryFact {
        // An SQLite write can succeed even when Android cannot read the row through a cursor.
        check(read(fact.id) == fact) { "The memory write failed verification." }
        return fact
    }

    private fun Cursor.fact() = cipher.open(
        getString(0), getBlob(1), MemorySource.valueOf(getString(2)), getLong(3),
    )

    private fun checkOpen() {
        check(!closeRequested) { "The memory store is closed." }
    }

    private fun <T> withOpenStore(operation: MemoryDatabase.() -> T): T {
        checkOpen()
        return synchronized(lifecycleLock) {
            checkOpen()
            helper.operation()
        }
    }

    private fun <T> MemoryDatabase.transaction(operation: SQLiteDatabase.() -> T): T {
        val database = writableDatabase
        database.beginTransaction()
        try {
            val result = database.operation()
            database.setTransactionSuccessful()
            return result
        } finally {
            database.endTransaction()
        }
    }

    private inner class MemoryDatabase(context: Context, name: String) : SQLiteOpenHelper(
        context,
        name,
        VERSION,
        SQLiteDatabase.OpenParams.Builder()
            .addOpenFlags(SQLiteDatabase.NO_LOCALIZED_COLLATORS)
            // Android's default handler deletes the file on corruption.
            .setErrorHandler { }
            .build(),
    ) {
        override fun onConfigure(db: SQLiteDatabase) {
            db.rawQuery("PRAGMA secure_delete=ON", null).use { check(it.moveToFirst() && it.getInt(0) == 1) }
        }

        override fun onCreate(db: SQLiteDatabase) {
            // A second helper can finish creation before this helper acquires the transaction.
            if (db.version == VERSION) return
            db.requireSchema()
            db.execSQL(CREATE_TABLE)
            db.execSQL(CREATE_RECEIPTS)
        }

        override fun onOpen(db: SQLiteDatabase) {
            db.requireSchema(CREATE_TABLE, CREATE_RECEIPTS)
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            if (oldVersion != 2 || newVersion != VERSION) unknownVersion(oldVersion)
            db.requireSchema(CREATE_TABLE, CREATE_RECEIPTS)
            // SQLiteOpenHelper wraps the upgrade in one transaction. Verify each row before committing the new version.
            val ids = db.rawQuery("SELECT id FROM $TABLE", null).use { rows ->
                buildList { while (rows.moveToNext()) add(rows.getString(0)) }
            }
            for (id in ids) {
                val fact = db.rawQuery("SELECT $COLUMNS FROM $TABLE WHERE id=?", arrayOf(id)).use { row ->
                    check(row.moveToFirst() && row.getType(1) == Cursor.FIELD_TYPE_STRING)
                    MemoryFact(id, row.getString(1), MemorySource.valueOf(row.getString(2)), row.getLong(3))
                }
                val sealed = cipher.seal(fact, create = true)
                check(db.update(TABLE, ContentValues().apply { put("text", sealed) }, "id=?", arrayOf(id)) == 1)
                db.verifyWrite(fact)
            }
        }

        override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int): Unit = unknownVersion(oldVersion)

        private fun SQLiteDatabase.requireSchema(vararg definitions: String) {
            rawQuery(SCHEMA_QUERY, null).use { schema ->
                val actual = buildSet {
                    while (schema.moveToNext()) add(schema.getString(0))
                }
                check(actual == definitions.toSet()) { "Unknown memory database schema." }
            }
        }

        private fun unknownVersion(version: Int): Nothing = error("Unknown memory database version $version.")
    }

    private companion object {
        const val VERSION = 3
        const val TABLE = "memory_facts"
        const val COLUMNS = "id, text, source, revision"
        const val SCHEMA_QUERY = "SELECT sql FROM sqlite_master WHERE substr(name, 1, 7) <> 'sqlite_'"
        // Keep the exact v2 schema. SQLite stores encrypted bytes with the BLOB storage class in the text column.
        const val CREATE_TABLE = """CREATE TABLE memory_facts(
            id TEXT PRIMARY KEY NOT NULL,
            text TEXT NOT NULL,
            source TEXT NOT NULL CHECK(source IN ('EXPLICIT_SAVE_COMMAND', 'ACCEPTED_SUGGESTION')),
            revision INTEGER NOT NULL CHECK(revision >= 1)
        )"""
        const val CREATE_RECEIPTS = """CREATE TABLE memory_suggestion_receipts(
            acceptance_id TEXT PRIMARY KEY NOT NULL,
            fingerprint BLOB NOT NULL CHECK(typeof(fingerprint) = 'blob' AND length(fingerprint) = 32)
        )"""
    }
}
