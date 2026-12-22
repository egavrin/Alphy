package com.alpha.assistant.memory

import android.content.Context
import com.alpha.assistant.R
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

internal class GoalCheck(val label: String, val checked: Boolean, val personal: Boolean)
internal class GoalTask(
    val draft: String?, val note: String, val items: List<GoalCheck>, val stated: Boolean,
)

internal object DatedGoals {
    private const val BOX = "datedTask"
    private const val NOTE_MAX = 500
    private const val LABEL_MAX = 80
    private const val SUPPLIED_MAX = 16
    private const val PERSONAL_MAX = 12
    private val marker = Regex(
        """(?:^|[.!?;]\s*|\n\s*)(?:pack|взять|собрать)(?:\s*:|\s+)""", RegexOption.IGNORE_CASE,
    )
    private val notAnItem = Regex("""^(?:for|to|before|in|на|для|к|в)\s""", RegexOption.IGNORE_CASE)
    private val listEnd = Regex("[.!?;](?=\\s|$)|\\n\\s*\\n")
    private val separator = Regex("[,\\n]")
    private val punctuation = Regex("[^\\p{L}\\p{M}\\p{N}'’ -]")
    private val spaces = Regex(" +")

    fun supports(kind: GoalCapability) =
        kind == GoalCapability.PROMISE || kind == GoalCapability.BILL || kind == GoalCapability.TRIP

    fun setup(state: JSONObject, day: LocalDate, now: Long, prior: JSONObject? = null) {
        val kind = capability(state)
        val zone = ZoneId.systemDefault()
        require(supports(kind) && !day.isBefore(Instant.ofEpochMilli(now).atZone(zone).toLocalDate()))
        val lead = when (kind) {
            GoalCapability.PROMISE -> 1L
            GoalCapability.BILL -> 3L
            else -> 7L
        }
        state.put("day", day.toString()).put("zone", zone.id)
        state.put("due", maxOf(now + 12_000L, start(day.minusDays(lead), zone)))
        state.put("expires", start(day.plusDays(1), zone))
        (prior?.opt(BOX) as? JSONObject)?.let { state.put(BOX, JSONObject(it.toString())) }
    }

    fun ended(state: JSONObject, now: Long) = now >= expiry(state)

    fun prepare(state: JSONObject, context: Context, words: String) {
        val kind = capability(state)
        require(supports(kind) && words.isNotBlank())
        state.put("expires", expiry(state))
        val revision = state.getLong("revision")
        val old = stored(state)
        if (old?.optLong("revision") == revision) return
        val before = checks(old)
        val listed = if (kind == GoalCapability.TRIP) supplied(words) else emptyList()
        val derived = when (kind) {
            GoalCapability.BILL -> listOf(
                R.string.dated_step_bill_terms, R.string.dated_step_bill_amount,
                R.string.dated_step_bill_record, R.string.dated_step_bill_decide,
            ).map { context.getString(it) }
            GoalCapability.TRIP -> listed.ifEmpty {
                listOf(
                    R.string.dated_step_trip_route, R.string.dated_step_trip_documents,
                    R.string.dated_step_trip_items,
                ).map { context.getString(it) }
            }
            else -> emptyList()
        }
        // A derived item replaces an equal personal item. A removal then cannot empty the list.
        val named = derived.map(::key).toSet()
        val personal = before.filter { it.personal && key(it.label) !in named }
        val ticked = if (kind == GoalCapability.TRIP) {
            before.filter { it.checked }.map { key(it.label) }.toSet()
        } else {
            emptySet()
        }
        val box = JSONObject().put("kind", kind.name).put("revision", revision)
            .put("stated", listed.isNotEmpty())
            .put("note", old?.let { note(it) }.orEmpty())
        if (kind == GoalCapability.PROMISE) {
            val length = NOTE_MAX - context.getString(R.string.dated_step_follow_up, "").length
            val quote = if (words.length <= length) words
                else words.take(length - 1).dropLastWhile(Char::isHighSurrogate).trimEnd() + "…"
            box.put("draft", context.getString(R.string.dated_step_follow_up, quote))
        }
        save(box, derived.map { GoalCheck(it, key(it) in ticked, false) } + personal)
        state.put(BOX, box)
    }

    fun result(state: JSONObject): GoalTask {
        val box = checkNotNull(stored(state))
        check(box.getLong("revision") == state.getLong("revision"))
        val draft = box.opt("draft") as? String
        val items = checks(box)
        if (capability(state) == GoalCapability.PROMISE)
            check(!draft.isNullOrBlank() && draft.length <= NOTE_MAX && items.isEmpty())
        else check(draft == null && items.isNotEmpty())
        return GoalTask(draft, note(box), items, box.getBoolean("stated"))
    }

    fun update(state: JSONObject, action: GoalAction, value: String) {
        val box = checkNotNull(stored(state))
        val rows = checks(box)
        val trip = capability(state) == GoalCapability.TRIP
        when (action) {
            GoalAction.TASK_NOTE -> {
                require(value.length <= NOTE_MAX)
                box.put("note", value)
            }
            GoalAction.TOGGLE_ITEM -> {
                require(rows.any { it.label == value })
                save(box, rows.map { if (it.label == value) GoalCheck(value, !it.checked, it.personal) else it })
            }
            GoalAction.ADD_ITEM -> {
                val label = value.trim()
                require(trip && value.length <= LABEL_MAX && label.isNotEmpty() && label.none(Char::isISOControl))
                require(rows.none { key(it.label) == key(label) } && rows.count { it.personal } < PERSONAL_MAX)
                save(box, rows + GoalCheck(label, false, true))
            }
            GoalAction.REMOVE_ITEM -> {
                require(trip && rows.any { it.personal && it.label == value })
                save(box, rows.filterNot { it.label == value })
            }
            else -> throw IllegalArgumentException()
        }
    }

    private fun capability(state: JSONObject) = GoalCapability.valueOf(state.getString("capability"))

    private fun start(day: LocalDate, zone: ZoneId) = day.atStartOfDay(zone).toInstant().toEpochMilli()

    private fun expiry(state: JSONObject) =
        start(LocalDate.parse(state.getString("day")).plusDays(1), ZoneId.of(state.getString("zone")))

    private fun stored(state: JSONObject) =
        (state.opt(BOX) as? JSONObject)?.takeIf { it.opt("kind") == state.getString("capability") }

    private fun key(label: String) = label.lowercase(Locale.ROOT)

    private fun clean(text: String) = text.replace(punctuation, " ").replace(spaces, " ")
        .trim(' ', '-', '\'', '’').take(LABEL_MAX).trim(' ', '-', '\'', '’')

    private fun supplied(words: String): List<String> {
        for (found in marker.findAll(words)) {
            val text = words.substring(found.range.last + 1).trimStart().split(listEnd, 2).first()
            if (notAnItem.containsMatchIn(text)) continue
            val items = text.split(separator).map(::clean).filter { it.isNotEmpty() }
                .distinctBy(::key).take(SUPPLIED_MAX)
            if (items.isNotEmpty()) return items
        }
        return emptyList()
    }

    private fun note(box: JSONObject): String {
        val note = box.opt("note") as? String
        check(note != null && note.length <= NOTE_MAX)
        return note
    }

    private fun checks(box: JSONObject?): List<GoalCheck> {
        if (box == null) return emptyList()
        val rows = checkNotNull(box.opt("items") as? JSONArray)
        check(rows.length() <= SUPPLIED_MAX + PERSONAL_MAX)
        return List(rows.length()) { index ->
            val row = checkNotNull(rows.opt(index) as? JSONObject)
            val label = row.opt("label") as? String
            val checked = row.opt("checked") as? Boolean
            val personal = row.opt("personal") as? Boolean
            check(label != null && label.length in 1..LABEL_MAX && checked != null && personal != null)
            GoalCheck(label, checked, personal)
        }
    }

    private fun save(box: JSONObject, rows: List<GoalCheck>) {
        val items = rows.map {
            JSONObject().put("label", it.label).put("checked", it.checked).put("personal", it.personal)
        }
        box.put("items", JSONArray(items))
    }
}
