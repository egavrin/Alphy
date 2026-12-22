package com.alpha.assistant.memory

import org.json.JSONArray
import org.json.JSONObject

internal data class WeekLink(val id: String, val revision: Long) {
    override fun toString() = "WeekLink(redacted)"
}

internal data class WeekEntry(
    val link: WeekLink,
    val capability: GoalCapability,
    val status: GoalStatus,
    val progress: Int,
    val changed: Boolean = false,
) {
    override fun toString() = "WeekEntry(redacted)"
}

internal class GoalWeek(val entries: List<WeekEntry>, val next: WeekLink) {
    override fun toString() = "GoalWeek(redacted)"
}

internal object WeekGoals {
    private val WEEK = 7L * MemoryAgenda.DAY
    private val NEXT = listOf(GoalStatus.READY, GoalStatus.BLOCKED, GoalStatus.FAILED, GoalStatus.PENDING)

    fun selection(state: JSONObject): Set<WeekLink> =
        if (!state.has("week")) emptySet()
        else baseline(state.getJSONObject("week")).mapTo(linkedSetOf()) { it.link }

    fun entry(link: WeekLink, source: JSONObject): WeekEntry {
        require(text(source, "source") == link.id && number(source, "revision") == link.revision)
        val capability = GoalCapability.valueOf(text(source, "capability"))
        require(capability != GoalCapability.WEEKLY)
        val status = GoalStatus.valueOf(text(source, "status"))
        val prepared = status == GoalStatus.READY || status == GoalStatus.DONE
        val progress = when (capability) {
            GoalCapability.BENCHMARK -> if (prepared) {
                val checks = JSONObject(BenchmarkGoals.result(source).state)
                listOf("inputsReady", "criteriaReady").count { checks.get(it) as Boolean }
            } else 0
            GoalCapability.BILL, GoalCapability.TRIP ->
                if (prepared) DatedGoals.result(source).items.count { it.checked } else 0
            GoalCapability.PROMISE -> if (status == GoalStatus.DONE) 1 else 0
            GoalCapability.LESSON, GoalCapability.COURSE -> if (source.isNull("completedAt")) 0 else 1
            GoalCapability.SLEEP -> source.optJSONObject("entries")?.length() ?: 0
            else -> 0
        }
        return WeekEntry(link, capability, status, progress)
    }

    fun setup(state: JSONObject, entries: List<WeekEntry>, now: Long) {
        require(now >= 0 && valid(entries))
        val due = Math.addExact(now, WEEK)
        state.put("week", JSONObject().put("base", encode(entries))).put("due", due).remove("expires")
    }

    fun prepare(state: JSONObject, entries: List<WeekEntry>, now: Long): Boolean {
        val week = state.getJSONObject("week")
        val before = baseline(week).associateBy { it.link }
        val due = number(state, "due")
        require(now >= 0 && due >= 0)
        week.remove("report")
        state.remove("expires")
        if (now < due) return false
        val late = now - due
        val exact = valid(entries) && entries.size == before.size &&
            entries.all { before[it.link]?.capability == it.capability }
        val marked = if (!exact) emptyList<WeekEntry>() else entries.map {
            val old = before.getValue(it.link)
            it.copy(changed = old.status != it.status || old.progress != it.progress)
        }
        if (exact) week.put("base", encode(entries))
        val next = marked.filter {
            it.status in NEXT && !(it.progress > 0 &&
                (it.capability == GoalCapability.LESSON || it.capability == GoalCapability.COURSE))
        }.minWithOrNull(compareBy<WeekEntry>({ NEXT.indexOf(it.status) }, { !it.changed }, { it.link.id }))
        if (late < WEEK && next != null && marked.any { it.changed }) {
            val changed = JSONArray()
            marked.filter { it.changed }.forEach { changed.put(it.link.id) }
            week.put("report", JSONObject().put("changed", changed).put("next", next.link.id))
            state.put("expires", Math.addExact(due, WEEK))
            return true
        }
        state.put("due", Math.addExact(now, WEEK - late % WEEK))
        return false
    }

    fun matches(state: JSONObject, entries: List<WeekEntry>): Boolean {
        val week = state.optJSONObject("week") ?: return false
        if (!week.has("report") || !valid(entries)) return false
        val stored = baseline(week)
        return entries.size == stored.size && entries.map { it.copy(changed = false) }.toSet() == stored.toSet()
    }

    fun result(state: JSONObject): GoalWeek {
        val week = state.getJSONObject("week")
        val report = week.getJSONObject("report")
        val ids = report.getJSONArray("changed")
        val changed = List(ids.length()) { ids.get(it) as String }.toSet()
        val entries = baseline(week).map { it.copy(changed = it.link.id in changed) }
        require(changed.isNotEmpty() && entries.count { it.changed } == changed.size)
        val next = text(report, "next")
        return GoalWeek(entries, entries.single { it.link.id == next }.link)
    }

    fun withdraw(state: JSONObject) {
        val week = state.optJSONObject("week") ?: return
        if (week.remove("report") != null && state.has("expires")) state.put("due", number(state, "expires"))
        state.remove("expires")
    }

    private fun valid(entries: List<WeekEntry>) = entries.size in 1..8 &&
        entries.map { it.link.id }.toSet().size == entries.size &&
        entries.all { it.link.id.isNotBlank() && it.capability != GoalCapability.WEEKLY && it.progress >= 0 }

    private fun baseline(week: JSONObject): List<WeekEntry> {
        val rows = week.getJSONArray("base")
        return List(rows.length()) {
            val row = rows.getJSONObject(it)
            val progress = number(row, "progress")
            require(progress in 0L..Int.MAX_VALUE.toLong())
            WeekEntry(WeekLink(text(row, "id"), number(row, "revision")),
                GoalCapability.valueOf(text(row, "capability")),
                GoalStatus.valueOf(text(row, "status")), progress.toInt())
        }.also { require(valid(it)) }
    }

    private fun encode(entries: List<WeekEntry>) = JSONArray().also { rows ->
        entries.forEach {
            rows.put(JSONObject().put("id", it.link.id).put("revision", it.link.revision)
                .put("capability", it.capability.name).put("status", it.status.name)
                .put("progress", it.progress))
        }
    }

    private fun text(row: JSONObject, key: String) = row.get(key) as String

    private fun number(row: JSONObject, key: String): Long {
        val value = row.get(key)
        require(value is Int || value is Long)
        return (value as Number).toLong()
    }
}
