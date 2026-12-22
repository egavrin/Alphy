package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.memory.ItemKind
import com.alpha.assistant.memory.MemoryArea
import com.alpha.assistant.memory.TalkItem
import com.alpha.assistant.memory.TalkTurn
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.voice.Listener
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The paid check of the talk reader on `assets/talk/reader.json`: one request for each sentence through the product path, with the expected
 * items in the host. A sentence of the group `nothing` must give no stated item. `run.py live-check` starts it with the one-use account.
 */
class LiveTalkReaderCheckTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }
    private fun JSONArray.texts() = List(length()) { if (isNull(it)) null else getString(it) }

    @Test fun sentences() = liveCheck("LiveTalkReaderCheckTest#sentences", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        val set = JSONObject(instrumentation.context.assets.open("talk/reader.json").use { it.readBytes() }.decodeToString())
        val now = ZonedDateTime.parse(set.getString("now"))
        val provider = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) })
        val cases = listOf("mockups", "changes", "more").flatMap { group -> set.getJSONArray(group).objects().map { it.put("group", group) } } +
            set.getJSONArray("nothing").texts().map { JSONObject().put("group", "nothing").put("text", it) }
        val rows = runBlocking {
            cases.chunked(8).flatMap { part -> part.map { case -> async(Dispatchers.IO) { ask(provider, account.key, case, now) } }.awaitAll() }
        }
        val runId = checkNotNull(InstrumentationRegistry.getArguments().getString("liveRunId"))
        File(checkNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "live-check/$runId/reader.json").writeText(JSONArray(rows).toString(2))
        val failed = rows.filter { it.getString("faults").isNotEmpty() }.map { "${it.getString("text")}: ${it.getString("faults")}" }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
        "${rows.size} sentences with no fault"
    }

    private suspend fun ask(provider: ChatProvider, key: String, case: JSONObject, now: ZonedDateTime): JSONObject {
        val turns = listOf(TalkTurn("m-1", case.getString("text"), false, Listener.ADULT, false))
        val goals = case.optJSONArray("goals")?.objects().orEmpty().map { goal ->
            OpenGoal(goal.getString("ref"), goal.getString("text"), LocalDate.parse(goal.getString("date")), if (goal.isNull("question")) null else goal.getString("question"))
        }
        val answer = provider.single(key, TalkReader.call(turns, goals, now) { true }, CloudSession())
        val items = TalkReader.parse(answer, turns)
        val found = JSONObject(checkNotNull(answer)).getJSONArray("items").length()
        val faults = if (items.size == found) faults(case, items) else listOf("${found - items.size} invalid items")
        return JSONObject().put("group", case.getString("group")).put("text", case.getString("text")).put("answer", answer).put("faults", faults.joinToString())
    }

    private fun faults(case: JSONObject, items: List<TalkItem>): List<String> {
        val stated = items.filter { it.stated }
        if (case.getString("group") == "nothing") return stated.map { "saved ${it.kind} in ${it.area}" }
        val kinds = case.getJSONArray("kinds").texts().map { ItemKind.valueOf(checkNotNull(it).uppercase()) }
        val areas = case.getJSONArray("areas").texts().map { MemoryArea.valueOf(checkNotNull(it)) }
        val dates = case.getJSONArray("dates").texts().map { it?.let(LocalDate::parse) }
        return buildList {
            if (stated.size != case.optInt("count", 1)) add("${stated.size} stated items")
            for (item in stated) {
                if (item.quote !in case.getString("text")) add("quote")
                if (item.kind !in kinds) add("kind ${item.kind}")
                if (item.area !in areas) add("area ${item.area}")
                if (item.date !in dates) add("date ${item.date}")
                if (case.optBoolean("both") && setOf(item.date, item.otherDate) != dates.toSet()) add("second date ${item.otherDate}")
                if (case.has("time") && item.time.toString() != case.getString("time")) add("time ${item.time}")
                if (case.has("target") && item.target != case.getString("target")) add("target ${item.target}")
                if (item.quiet != case.optBoolean("quiet")) add("quiet")
            }
        }
    }
}
