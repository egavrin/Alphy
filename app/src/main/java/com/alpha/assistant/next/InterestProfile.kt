package com.alpha.assistant.next

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.VECTOR_SIGNATURE
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The profile of the person (next-step design, section 4): one private store of events on the phone. It starts empty, and the app fills it
 * with no model call. Each event keeps its text, the embedding of its text, and the signature of the model that made it, so a new embedding
 * model makes the vectors again. [Interests] derives the interests, the seen views, and the rhythm from the events. A test gives its own
 * [embed] and [clock].
 */
internal class InterestProfile(
    context: Context,
    name: String = "alpha-interests.db",
    private val embed: suspend (List<String>) -> List<FloatArray> = { texts -> vectors(context.applicationContext, texts) },
    private val signature: String = VECTOR_SIGNATURE,
    val clock: () -> Long = System::currentTimeMillis,
) {
    init { require(name.isNotBlank() && '/' !in name) { "The profile database requires a file name." } }

    private val helper = Database(context.applicationContext, name)
    private val lock = Mutex()
    private val writes = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Records one event in the background: a failed embedding keeps the event with no vector. */
    fun add(kind: EventKind, text: String, ref: String = "", seconds: Int = 0, at: Long = clock()) {
        writes.launch { record(kind, text, ref, seconds, at) }
    }

    /** Waits for the writes that [add] started: a test waits for them before it deletes the store, so no write of it runs in the next test. */
    suspend fun idle() = checkNotNull(writes.coroutineContext[Job]).children.toList().joinAll()

    /** Records one event now. */
    suspend fun record(kind: EventKind, text: String, ref: String = "", seconds: Int = 0, at: Long = clock()) = lock.withLock {
        val vector = vectors(listOf(text.trim()))?.firstOrNull()
        withContext(Dispatchers.IO) {
            helper.writableDatabase.insertOrThrow(TABLE, null, ContentValues().apply {
                put("at", at); put("kind", kind.name); put("text", text.trim()); put("ref", ref); put("seconds", seconds)
                if (vector != null) { put("signature", signature); put("vector", bytes(vector)) }
            })
        }
        Unit
    }

    /**
     * Each event, oldest first. With [renew], an event whose vector another model made, or that has none, gets a new vector now when the model
     * runs. The newest [MAX_EVENTS] events only, so a long use does not slow each decision.
     */
    suspend fun events(renew: Boolean = true): List<Event> = lock.withLock {
        val rows = withContext(Dispatchers.IO) {
            helper.writableDatabase.rawQuery("SELECT id, at, kind, text, ref, seconds, signature, vector FROM $TABLE ORDER BY id DESC LIMIT $MAX_EVENTS", null).use { row ->
                buildList {
                    while (row.moveToNext()) add(Row(row.getLong(0), Event(row.getLong(1), EventKind.valueOf(row.getString(2)), row.getString(3), row.getString(4),
                        row.getInt(5), row.getBlob(7)?.takeIf { row.getString(6) == signature }?.let(::floats))))
                }
            }.asReversed()
        }
        val stale = if (renew) rows.filter { it.event.vector == null && it.event.text.isNotBlank() } else emptyList()
        val fresh = if (stale.isEmpty()) null else vectors(stale.map { it.event.text })
        if (fresh == null) return@withLock rows.map { it.event }
        val renewed = stale.zip(fresh).associate { (row, vector) -> row.id to vector }
        withContext(Dispatchers.IO) {
            for ((id, vector) in renewed) helper.writableDatabase.update(TABLE, ContentValues().apply { put("signature", signature); put("vector", bytes(vector)) },
                "id=?", arrayOf(id.toString()))
        }
        rows.map { row -> renewed[row.id]?.let { Event(row.event.at, row.event.kind, row.event.text, row.event.ref, row.event.seconds, it) } ?: row.event }
    }

    /** Deletes each event (P3): the person asked for it in Settings. */
    suspend fun clear() = lock.withLock { withContext(Dispatchers.IO) { helper.writableDatabase.delete(TABLE, null, null) }; Unit }

    /**
     * Closes the store after the write that runs: a write that got the database before a close inserted into a closed database and stopped the
     * app (the final run of the next-step fix list). A later write opens the store again.
     */
    fun close() { writes.launch { lock.withLock { helper.close() } } }

    private suspend fun vectors(texts: List<String>): List<FloatArray>? = try {
        embed(texts).takeIf { it.size == texts.size }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: Exception) {
        // The model can be absent or still loading (SemanticUnavailable): the event keeps no vector, and a later read makes it.
        Log.w("AlphyInterests", "no embedding: ${failure.javaClass.simpleName}")
        null
    }

    private class Row(val id: Long, val event: Event)

    private class Database(context: Context, name: String) : SQLiteOpenHelper(context, name, null, VERSION) {
        override fun onCreate(db: SQLiteDatabase) = db.execSQL(CREATE)
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = error("Unknown profile database version $oldVersion.")
    }

    companion object {
        /** The embedding of the profile texts: the model of the app. A rehearsal test sets its own, so it loads no model. */
        @Volatile internal var vectors: suspend (Context, List<String>) -> List<FloatArray> = { context, texts -> SemanticRuntime.get(context).documents(texts) }
        private const val VERSION = 1
        private const val TABLE = "events"
        private const val MAX_EVENTS = 2000
        private const val CREATE = """CREATE TABLE events(
            id INTEGER PRIMARY KEY AUTOINCREMENT,
            at INTEGER NOT NULL,
            kind TEXT NOT NULL,
            text TEXT NOT NULL,
            ref TEXT NOT NULL,
            seconds INTEGER NOT NULL,
            signature TEXT,
            vector BLOB
        )"""

        private fun bytes(vector: FloatArray): ByteArray = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { vector.forEach { putFloat(it) } }.array()
        private fun floats(bytes: ByteArray): FloatArray = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).let { buffer -> FloatArray(bytes.size / 4) { buffer.float } }
    }
}
