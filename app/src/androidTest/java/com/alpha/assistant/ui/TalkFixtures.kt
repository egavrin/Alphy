package com.alpha.assistant.ui

import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.SingleCall
import com.alpha.assistant.memory.ItemKind
import com.alpha.assistant.memory.MemoryArea
import java.time.LocalDate
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** One item of a scripted reader answer. The turn is the one with [quote] in it. */
internal fun readerItem(quote: String, kind: ItemKind = ItemKind.GOAL, area: MemoryArea = MemoryArea.LIFE, text: String = quote,
    date: LocalDate? = null, target: String? = null, quiet: Boolean = false): JSONObject =
    JSONObject().put("kind", kind.name.lowercase()).put("area", area.name).put("text", text).put("quote", quote).put("turn", JSONObject.NULL)
        .put("date", date?.toString() ?: JSONObject.NULL).put("otherDate", JSONObject.NULL).put("time", JSONObject.NULL)
        .put("certainty", "stated").put("target", target ?: JSONObject.NULL).put("quiet", quiet).put("alsoReads", JSONArray())

/** The answer of the reader to [input] with those of [items] that have their quote in a turn. */
internal fun readerAnswer(input: String, items: List<JSONObject>): String {
    val turns = JSONObject(input).getJSONArray("turns").let { all -> List(all.length(), all::getJSONObject) }
    return JSONObject().put("items", JSONArray(items.mapNotNull { item ->
        turns.find { item.getString("quote") in it.getString("text") }?.let { JSONObject(item.toString()).put("turn", it.getString("id")) }
    })).toString()
}

/** The scripted chat [chat] with a scripted talk reader. */
internal class ReadingProvider(private val chat: ChatProvider, @Volatile var items: List<JSONObject> = emptyList()) : ChatProvider by chat {
    /** The input of each reader request that left the phone. */
    val reads = CopyOnWriteArrayList<JSONObject>()
    @Volatile var gate: CompletableDeferred<Unit>? = null
    @Volatile var failure: Exception? = null
    val turns get() = reads.map { read -> read.getJSONArray("turns").let { all -> List(all.length()) { all.getJSONObject(it).getString("text") } } }

    override suspend fun single(key: String, call: SingleCall, session: CloudSession): String? {
        if (!call.beforeSend()) throw CloudFailure("cancelled", "not sent")
        reads += JSONObject(call.input)
        gate?.await()
        failure?.let { throw it }
        return readerAnswer(call.input, items)
    }
}

/** [ShellFixture.remove] with the stores of Memory. The background writes of the interests end first. */
internal fun ShellFixture.removeWithMemory() {
    model?.interests?.let { profile -> runBlocking { withTimeoutOrNull(10_000) { profile.idle() } } }
    remove()
    for (part in listOf("memory", "agent", "courses", "interests")) context.deleteDatabase("${store.databaseName}-$part.db")
    context.deleteSharedPreferences("private-settings-${store.databaseName}-memory.db")
}
