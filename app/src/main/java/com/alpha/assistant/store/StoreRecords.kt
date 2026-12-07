package com.alpha.assistant.store

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import org.json.JSONArray
import org.json.JSONObject

/**
 * A9: the record of one store answer or lesson. [mode] is live or lesson. The times are in ms: [packMs] from the start of the request to the
 * pack, [viewMs] from the start of the request (the end of the phrase of the person) to the first view on the stage, and [wordMs] from the
 * start of the request to the first transcript piece of the first told step. [waits] holds the end of each wait (done, continue, or timeout),
 * and [answers] each answer of the learner to a question of a step, as heard, not graded. [routingMs] is the time from the start of the request
 * to the routing decision, [routeMs] the time of each route call, and [retellMs] the time of each retell batch in the order of their
 * answers. [retold] is true when a batch gave the voice its retold texts.
 */
internal data class StoreRecord(val at: Long, val question: String, val mode: String, val subjects: List<String> = emptyList(),
    val steps: Int = 0, val views: List<String> = emptyList(), val links: List<String> = emptyList(), val cards: List<Pair<String, String>> = emptyList(),
    val dropped: PackCheck.Dropped = PackCheck.Dropped(), val waits: List<String> = emptyList(), val answers: List<String> = emptyList(),
    val packMs: Long? = null, val viewMs: Long? = null, val wordMs: Long? = null, val routeCalls: Int = 0, val routeFaults: Int = 0,
    val retold: Boolean = false, val routingMs: Long? = null, val routeMs: List<Long> = emptyList(), val retellMs: List<Long> = emptyList()) {
    fun json(): JSONObject = JSONObject().put("at", at).put("question", question).put("mode", mode).put("subjects", JSONArray(subjects))
        .put("steps", steps).put("views", JSONArray(views)).put("links", JSONArray(links))
        .put("cards", JSONArray(cards.map { (id, link) -> JSONObject().put("id", id).put("source", link) }))
        .put("dropped", JSONObject().put("steps", dropped.steps).put("shows", dropped.shows).put("links", dropped.links).put("waits", dropped.waits)
            .put("subjects", dropped.subjects))
        .put("waits", JSONArray(waits)).put("answers", JSONArray(answers)).put("packMs", packMs ?: JSONObject.NULL)
        .put("viewMs", viewMs ?: JSONObject.NULL).put("wordMs", wordMs ?: JSONObject.NULL).put("routeCalls", routeCalls)
        .put("routeFaults", routeFaults).put("retold", retold).put("routingMs", routingMs ?: JSONObject.NULL).put("routeMs", JSONArray(routeMs))
        .put("retellMs", JSONArray(retellMs))
}

/** The last [MAX] records of this app, newest last, in the file [FILE] of the files directory. «Проверка» shows [last]. */
internal object StoreLog {
    const val MAX = 20
    const val FILE = "store-records.json"
    var last by mutableStateOf<StoreRecord?>(null); private set
    private val records = ArrayDeque<StoreRecord>()
    @Volatile private var dir: File? = null

    /** The directory of the record file: the app sets it once. A test reads the file as its evidence. */
    fun use(directory: File) { dir = directory }

    /** Adds [record], or replaces the record of the same start ([StoreRecord.at]), and writes the file. */
    @Synchronized fun put(record: StoreRecord) {
        val index = records.indexOfFirst { it.at == record.at }
        if (index >= 0) records[index] = record else { records.addLast(record); while (records.size > MAX) records.removeFirst() }
        last = record
        dir?.let { directory -> runCatching { File(directory, FILE).writeText(JSONArray(records.map(StoreRecord::json)).toString()) } }
    }

    @Synchronized fun all(): List<StoreRecord> = records.toList()
}
