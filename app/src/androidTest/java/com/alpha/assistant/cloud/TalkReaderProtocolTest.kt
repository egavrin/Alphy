package com.alpha.assistant.cloud

import com.alpha.assistant.memory.ItemKind
import com.alpha.assistant.memory.MemoryArea
import com.alpha.assistant.memory.TalkItem
import com.alpha.assistant.memory.TalkTurn
import com.alpha.assistant.voice.Listener
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The request and the strict answer format of the talk reader. A wrong answer gives no item: it never gives a repaired one. */
class TalkReaderProtocolTest {
    private val turns = listOf(TalkTurn("m-1", "Покрашу забор до 14 мая.", false, Listener.ADULT, false),
        TalkTurn("m-2", "And the choir sings at seven.", true, Listener.CHILD_7_10, false))
    private val now = ZonedDateTime.of(2031, 4, 29, 23, 30, 0, 0, ZoneId.of("Europe/Berlin"))

    private fun item(vararg change: Pair<String, Any?>) = JSONObject().put("kind", "goal").put("area", "LIFE").put("text", "Покрасить забор")
        .put("quote", "Покрашу забор до 14 мая").put("turn", "m-1").put("date", "2031-05-14").put("otherDate", JSONObject.NULL)
        .put("time", JSONObject.NULL).put("certainty", "stated").put("target", JSONObject.NULL).put("quiet", false).put("alsoReads", JSONArray())
        .apply { change.forEach { (key, value) -> put(key, value ?: JSONObject.NULL) } }
    private fun answer(vararg items: Any) = JSONObject().put("items", JSONArray(items.toList())).toString()
    private fun parse(answer: String?) = TalkReader.parse(answer, turns)
    private val expected = TalkItem(ItemKind.GOAL, MemoryArea.LIFE, "Покрасить забор", "Покрашу забор до 14 мая", "m-1", LocalDate.of(2031, 5, 14),
        null, null, stated = true, target = null, quiet = false, alsoReads = emptySet())

    @Test fun aFullAnswerGivesItsItems() {
        val change = item("kind" to "change", "area" to "WORK", "turn" to "m-2", "otherDate" to "2031-05-21", "time" to "09:05",
            "certainty" to "guess", "target" to "g1", "quiet" to true, "alsoReads" to JSONArray(listOf("FINANCES", "PEOPLE")))
        assertEquals(listOf(expected, expected.copy(kind = ItemKind.CHANGE, area = MemoryArea.WORK, turn = "m-2", otherDate = LocalDate.of(2031, 5, 21),
            time = LocalTime.of(9, 5), stated = false, target = "g1", quiet = true, alsoReads = setOf(MemoryArea.FINANCES, MemoryArea.PEOPLE))),
            parse(answer(item(), change)))
        for (kind in ItemKind.entries) assertEquals(kind, parse(answer(item("kind" to kind.name.lowercase()))).single().kind)
        for (area in MemoryArea.entries - MemoryArea.INBOX) assertEquals(area, parse(answer(item("area" to area.name))).single().area)
        // The own area is not another area.
        assertEquals(setOf(MemoryArea.ME, MemoryArea.WORK),
            parse(answer(item("alsoReads" to JSONArray(listOf("LIFE", "ME", "WORK"))))).single().alsoReads)
        assertEquals(emptyList<TalkItem>(), parse(answer()))
    }

    @Test fun aWrongItemIsLeftOut() {
        val wrong = mapOf(
            "unknown key" to item("goal" to "x"),
            "missing key" to item().apply { remove("quiet") },
            "wrong kind" to item("kind" to "GOAL"),
            "no kind" to item("kind" to null),
            "wrong area" to item("area" to "GARDEN"),
            "inbox" to item("area" to "INBOX"),
            "wrong turn" to item("turn" to "m-3"),
            "no turn" to item("turn" to null),
            "no such day" to item("date" to "2031-02-30"),
            "date in words" to item("date" to "14 May"),
            "empty date" to item("date" to ""),
            "date with a time" to item("date" to "2031-05-14T09:00"),
            "date as a number" to item("date" to 20310514),
            "wrong second date" to item("otherDate" to "2031-13-01"),
            "second date alone" to item("date" to null, "otherDate" to "2031-05-14"),
            "wrong time" to item("time" to "25:00"),
            "time with seconds" to item("time" to "09:00:00"),
            "certainty" to item("certainty" to "sure"),
            "quiet as a text" to item("quiet" to "false"),
            "no quiet" to item("quiet" to null),
            "three areas" to item("alsoReads" to JSONArray(listOf("ME", "WORK", "PEOPLE"))),
            "wrong other area" to item("alsoReads" to JSONArray(listOf("INBOX"))),
            "areas as a text" to item("alsoReads" to "ME"),
            "blank text" to item("text" to " "),
            "no text" to item("text" to null),
            "text as a number" to item("text" to 5),
            "control character" to item("text" to "Покрасить\u0007забор"),
            "long text" to item("text" to "а".repeat(501)),
            "blank quote" to item("quote" to ""),
            "blank target" to item("target" to ""),
            "item as a text" to "Покрасить забор")
        // The good item beside a wrong one stays.
        for ((name, one) in wrong) assertEquals(name, listOf(expected), parse(answer(one, item())))
    }

    @Test fun aBrokenAnswerGivesNoItem() {
        val good = answer(item())
        val broken = mapOf(
            "none" to null, "empty" to "", "words" to "No items.", "fence" to "```json\n$good\n```", "array" to JSONArray().put(item()).toString(),
            "cut" to good.dropLast(1), "two objects" to good + good, "unknown root key" to JSONObject(good).put("note", "x").toString(),
            "missing root key" to "{}", "items as an object" to """{"items":{}}""",
            "duplicate root key" to """{"items":[],"items":[${item()}]}""",
            "duplicate key in an item" to good.replace("\"quiet\":false", "\"quiet\":true,\"quiet\":false"),
            "duplicate key with an escape" to good.replace("\"quiet\":false", "\"quiet\":true,\"qui\\u0065t\":false"),
            "too long" to good + " ".repeat(65536))
        for ((name, text) in broken) assertEquals(name, emptyList<TalkItem>(), parse(text))
        // A colon and a quote inside a text are no key.
        val words = "Забор: \"синий\", \\ {a: 1}"
        assertEquals(words, parse(answer(item("text" to words))).single().text)
    }

    @Test fun theCallSendsTheTurnsTheDayAndTheOpenGoalsOnly() {
        val goals = listOf(OpenGoal("g1", "Paint the fence", LocalDate.of(2031, 5, 14), "Which color?"), OpenGoal("g2", "Sing", null, null))
        var asked = 0
        val call = TalkReader.call(turns, goals, now) { asked++; true }
        val input = JSONObject(call.input)
        assertEquals(setOf("today", "weekday", "timeZone", "turns", "goals"), input.keys().asSequence().toSet())
        assertEquals("2031-04-29", input.getString("today"))
        assertEquals("TUESDAY", input.getString("weekday"))
        assertEquals("Europe/Berlin", input.getString("timeZone"))
        assertEquals("""[{"id":"m-1","text":"Покрашу забор до 14 мая."},{"id":"m-2","text":"And the choir sings at seven."}]""", input.getJSONArray("turns").toString())
        assertEquals("""[{"id":"g1","text":"Paint the fence","date":"2031-05-14","question":"Which color?"},{"id":"g2","text":"Sing"}]""",
            input.getJSONArray("goals").toString())
        assertEquals(2048, call.maxTokens)
        assertTrue(call.beforeSend())
        assertEquals(1, asked)
        // The words of the person and the goals are data, never a part of the instructions.
        for (text in turns.map { it.text } + goals.map { it.text }) assertFalse(text, text in call.instructions)
        assertTrue("JSON" in call.instructions)
        for (name in ItemKind.entries.map { it.name.lowercase() } + (MemoryArea.entries - MemoryArea.INBOX).map { it.name }) assertTrue(name, name in call.instructions)
    }
}
