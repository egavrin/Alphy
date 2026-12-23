package com.alpha.assistant.memory

import android.content.ContentValues
import com.alpha.assistant.memory.GoalState.*
import com.alpha.assistant.semantic.SemanticUnavailable
import com.alpha.assistant.tools.ToolUiCatalog
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/** The states that the owner sees. Only the owner can finish a goal. */
internal enum class GoalState { ACTIVE, WAITING, PREPARING, READY, NEXT, FINISHED, PAUSED }
internal enum class RunFailure { NOT_SENT, UNKNOWN, INVALID, STOPPED }
/** Why the last run ended with no result. [step] is null if no one knows it. */
internal data class RunFault(val kind: RunFailure, val step: RunStep?)
internal enum class Waits { DATE, ANSWER, NETWORK, LIMIT, RETRY }
internal enum class ResultKind { NONE, QUESTION, SCREEN, LESSON, APP }

internal data class LessonProgress(
    val plan: GoalLessonPlan, val cursor: Int, val feedback: String?, val correct: Boolean, val done: Boolean,
)

internal data class NextStep(val kind: Kind, val text: String) {
    enum class Kind { ASK, PREPARE, FINISH }
    override fun toString() = "NextStep($kind)"
}

/** [lesson] is `bundle:<subject>` or `store:<subject>`. [ui] and [state] belong to a native screen. A mini-app has the ID of its result. */
internal data class AgentResult(
    val id: String, val kind: ResultKind, val title: String, val why: String,
    val sources: List<String>, val ui: String?, val state: String?, val lesson: String?, val question: String?,
    val next: NextStep, val afterDate: String?, val urgent: Boolean, val madeAt: Long,
) {
    override fun toString() = "AgentResult($kind)"
}

internal data class AgentGoal(
    val fact: MemoryFact, val state: GoalState, val waits: Waits?, val occurrence: String,
    val areas: Set<MemoryArea>, val day: LocalDate?, val time: LocalTime?, val wakeAt: Long?,
    val result: AgentResult?, val opened: Boolean, val lesson: LessonProgress?,
    val less: Boolean, val pausedByUser: Boolean,
    /** The date passed, and the owner did not say how it was. */
    val afterDate: Boolean,
    /** Null also for a failure of a version that did not save its kind. */
    val fault: RunFault?,
) {
    override fun toString() = "AgentGoal($state)"
}

/** What the owner did with an earlier result. [about] is its question or title, and [text] has the words of the owner. */
internal data class GoalNote(val kind: Kind, val about: String, val text: String) {
    enum class Kind { ANSWER, CLOSED, LESSON }
    override fun toString() = "GoalNote($kind)"
}

/** One permitted request. [goal] still has the last result with the entries of the owner. */
internal data class Reservation(
    val goal: AgentGoal, val facts: List<MemoryFact>, val notes: List<GoalNote>, val occurrence: String,
    val recipient: MemoryRecipient, val version: String, val digest: String, val at: Long,
    /** The saved values of the mini-app of the last result. */
    val app: String? = null,
) {
    override fun toString() = "Reservation"
}

internal data class RunRecord(val at: Long, val areas: Set<MemoryArea>, val facts: Int, val outcome: String, val goal: String?, val requests: Int = 1)

private const val MINUTE = 60_000L
/** In this time, Undo of a new goal or record prevents its transfer. */
private const val START_DELAY = 2 * MINUTE
private const val INVALID_DELAY = 30 * MINUTE
private const val NETWORK_DELAY = 15 * MINUTE
private const val DAILY_LIMIT = 20
/** The requests of one run. The decision is the first one, and the generator of a mini-app can use the others. */
private const val RUN_LIMIT = 10
private const val OWN_FACTS = 12
private const val OTHER_FACTS = 6
private const val HISTORY = 20
private const val RECORDS = 400
private const val SENT = "SENT"
private const val BUNDLE = "bundle:"
private const val STORE = "store:"
private val inputs = ToolUiCatalog.booleanInputTypes + ToolUiCatalog.choiceTypes +
    setOf("input", "search", "numberInput", "slider", "dateInput", "timeInput", "rangeSlider", "dateRangeInput")

/** The runs of this process. After a process stop, no one knows if the provider received an unfinished run. */
private val live = ConcurrentHashMap<String, MemoryStore>()
private fun alive(occurrence: String) = live[occurrence]?.closed == false

private fun localDate(time: Long) = Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate()
private fun LocalDate.at(hour: Int) = atTime(hour, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

internal fun LessonProgress.step(action: GoalAction, value: String): LessonProgress {
    val step = plan.steps[cursor]
    check(!done)
    return when (action) {
        GoalAction.ANSWER -> {
            check(step.question != null && !correct && value in step.choices)
            val right = value == step.answer
            copy(feedback = if (right) step.explanation else step.hint, correct = right)
        }
        GoalAction.NEXT -> {
            check(step.question == null || correct)
            val last = cursor == plan.steps.lastIndex
            copy(cursor = if (last) cursor else cursor + 1, feedback = null, correct = false, done = last)
        }
        else -> error("Not a lesson step")
    }
}

/** Both ledgers save the place in the lesson, never its text. */
internal fun JSONObject.progress(plan: GoalLessonPlan, answered: Boolean = true): LessonProgress {
    val cursor = optInt("cursor")
    val answer = if (answered) optInt("answer") else 0
    val step = plan.steps.getOrNull(cursor)
    return LessonProgress(plan, cursor, when (answer) { 1 -> step?.hint; 2 -> step?.explanation; else -> null },
        answer == 2, optBoolean("done"))
}

internal fun JSONObject.save(progress: LessonProgress): JSONObject = put("cursor", progress.cursor)
    .put("answer", if (progress.correct) 2 else if (progress.feedback != null) 1 else 0)
    .apply { if (progress.done) put("done", true) else remove("done") }

/** The nearest shared state of a goal in the old ledger. */
internal fun GoalView.shown(now: Long): GoalState = when (status) {
    GoalStatus.DONE, GoalStatus.STOPPED, GoalStatus.DISMISSED -> FINISHED
    GoalStatus.PAUSED -> PAUSED
    else -> if (learned || endsAt != null && now >= endsAt) NEXT else when (status) {
        GoalStatus.PENDING -> ACTIVE
        GoalStatus.READY -> READY
        else -> WAITING
    }
}

private fun JSONObject.text(key: String): String? = if (isNull(key)) null else getString(key)
private fun <T> JSONArray?.items(read: JSONArray.(Int) -> T): List<T> = if (this == null) emptyList() else List(length()) { read(it) }
/** Keeps only the newest entries. */
private fun JSONObject.append(key: String, value: Any) {
    val items = optJSONArray(key).items { get(it) } + value
    put(key, JSONArray(items.takeLast(HISTORY)))
}

private fun AgentResult.json() = JSONObject().put("id", id).put("kind", kind.name).put("title", title).put("why", why)
    .put("sources", JSONArray(sources)).put("ui", ui).put("state", state).put("lesson", lesson).put("question", question)
    .put("next", next.kind.name).put("nextText", next.text).put("afterDate", afterDate).put("urgent", urgent).put("madeAt", madeAt)

private fun JSONObject.agentResult() = AgentResult(getString("id"), ResultKind.valueOf(getString("kind")), getString("title"),
    getString("why"), getJSONArray("sources").items { getString(it) }, text("ui"), text("state"), text("lesson"), text("question"),
    NextStep(NextStep.Kind.valueOf(getString("next")), getString("nextText")), text("afterDate"), getBoolean("urgent"),
    getLong("madeAt"))

private fun JSONObject.note() = GoalNote(GoalNote.Kind.valueOf(getString("kind")), getString("about"), getString("text"))

/** One goal: its record in Memory, and its sealed row in this ledger. */
private class Row(var fact: MemoryFact, val state: JSONObject) {
    val id get() = fact.id
    val own get() = fact.details.area
    val areas get() = setOf(own) + state.getJSONArray("areas").items { MemoryArea.valueOf(getString(it)) }
    val day get() = state.text("day")?.let(LocalDate::parse)
    val time get() = state.text("time")?.let(LocalTime::parse)
    val finished get() = state.has("finished")
    val paused get() = state.optBoolean("paused")
    val opened get() = state.optBoolean("opened")
    val run: JSONObject? get() = state.optJSONObject("run")
    val failure: JSONObject? get() = state.optJSONObject("failure")
    val fault get() = failure?.run { text("kind")?.let { RunFault(RunFailure.valueOf(it), text("step")?.let(RunStep::valueOf)) } }
    val result get() = state.optJSONObject("result")?.agentResult()
    val question get() = result?.takeIf { it.kind == ResultKind.QUESTION }
    val notes get() = state.optJSONArray("notes").items { getJSONObject(it).note() }

    fun passed(now: Long) = day?.let { localDate(now) > it } == true
    /** The date passed, and the owner did not say how it was. */
    fun asksAfterDate(now: Long) = passed(now) && state.text("answered") != state.text("day")
    /** The morning of the day before. The local date stays the same after a change of clock or time zone. */
    fun eve() = checkNotNull(day).minusDays(1).at(8)
    fun near(now: Long) = day != null && !passed(now) && (state.text("near") == state.text("day") || now >= eve())

    fun rotate() {
        state.remove("run")
        state.put("occurrence", UUID.randomUUID().toString())
    }

    /** A tap or the words of the owner start a new occurrence. This also ends an earlier fault. */
    fun start(at: Long) {
        rotate()
        state.remove("failure")
        state.put("wake", at)
    }

    /** The owner looked at the result. A follow-up can start on the next morning. */
    fun open(now: Long) {
        state.put("opened", true).put("from", localDate(now).plusDays(1).toString())
    }

    fun note(kind: GoalNote.Kind, about: String, text: String = "") =
        state.append("notes", JSONObject().put("kind", kind.name).put("about", about).put("text", text))

    /** A screen stays available if it has entries of the owner, or if only a question takes its place. A mini-app is always in the library. */
    fun removeResult(forQuestion: Boolean = false) {
        val keep = state.optBoolean("used") || forQuestion && result?.kind == ResultKind.SCREEN || result?.kind == ResultKind.APP
        val old = state.remove("result")
        if (old != null && keep) state.append("past", old)
        for (key in listOf("opened", "closed", "used", "lesson")) state.remove(key)
    }

    fun endLesson(now: Long) {
        val lesson = state.getJSONObject("lesson").put("done", true)
        note(GoalNote.Kind.LESSON, checkNotNull(result).title, lesson.optJSONArray("missed").items { getString(it) }.joinToString("\n"))
        open(now)
    }

    fun fail(failure: RunFailure, step: RunStep?, run: JSONObject, now: Long) {
        rotate()
        val digest = run.getString("digest")
        val before = this.failure?.takeIf { it.getString("digest") == digest }
        fun count(kind: RunFailure) = (before?.optInt(kind.name) ?: 0) + if (failure == kind) 1 else 0
        val next = JSONObject().put("digest", digest).put("kind", failure.name).put("step", step?.name)
        for (kind in listOf(RunFailure.INVALID, RunFailure.NOT_SENT)) next.put(kind.name, count(kind))
        when {
            failure == RunFailure.INVALID && count(failure) < 2 -> next.put("wake", now + INVALID_DELAY)
            failure == RunFailure.NOT_SENT && count(failure) < 3 ->
                next.put("wait", Waits.NETWORK.name).put("wake", now + NETWORK_DELAY)
            else -> next.put("wait", Waits.RETRY.name)
        }
        state.put("failure", next)
    }
}

/** One consistent look at the ledger, the agreements and the permitted facts, inside one transaction. */
private class Desk(val store: MemoryStore, val vault: VaultSession, val now: Long) {
    val account = store.connectedAccount()
    private val on = store.goalsEnabled()
    private val rules by lazy { vault.cloudRules() }
    val version get() = rules.version
    private val facts by lazy {
        if (account == null) emptyMap() else store.runFacts(MemoryArea.entries.toSet(), account).groupBy { it.details.area }
    }
    private val spent by lazy {
        val today = localDate(now)
        records().filter { localDate(it.at) == today && it.outcome != RunFailure.NOT_SENT.name }.sumOf { it.requests } +
            rows().count { it.run?.optBoolean("sent") == false }
    }
    val full get() = spent >= DAILY_LIMIT

    private fun bytes(id: String) = vault.db.rawQuery("SELECT payload FROM memory_agent_goals WHERE id=?", arrayOf(id)).use {
        if (it.moveToFirst()) vault.keys.open("agent-goal:$id", it.getBlob(0)) else null
    }

    fun rows(): List<Row> = vault.db.rawQuery("SELECT id FROM memory_agent_goals ORDER BY rowid", null).use { rows ->
        buildList { while (rows.moveToNext()) add(checkNotNull(row(rows.getString(0)))) }
    }

    fun row(id: String): Row? {
        val state = bytes(id)?.let { JSONObject(it.decodeToString()) } ?: return null
        val row = Row(checkNotNull(vault.read(id)), state)
        val run = row.run ?: return row
        if (!alive(run.getString("occurrence"))) {
            // A lost run without a transfer can start again. A possible transfer is never repeated.
            if (run.getBoolean("sent")) row.fail(RunFailure.UNKNOWN, null, run, now) else row.rotate()
            save(row)
        }
        return row
    }

    fun save(row: Row) {
        val data = row.state.toString().toByteArray()
        val values = ContentValues().apply {
            put("id", row.id)
            put("payload", vault.keys.seal("agent-goal:${row.id}", data))
        }
        if (vault.db.update("memory_agent_goals", values, "id=?", arrayOf(row.id)) == 0)
            vault.db.insertOrThrow("memory_agent_goals", null, values)
        check(bytes(row.id).contentEquals(data)) { "The goal write failed verification." }
    }

    fun records(): List<RunRecord> = vault.db.rawQuery("SELECT id,payload FROM memory_agent_runs ORDER BY rowid DESC", null).use { rows ->
        buildList {
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                val json = JSONObject(vault.keys.open("agent-run:$id", rows.getBlob(1)).decodeToString())
                val outcome = json.getString("outcome")
                add(RunRecord(json.getLong("at"), json.getJSONArray("areas").items { MemoryArea.valueOf(getString(it)) }.toSet(),
                    json.getInt("facts"), if (outcome == SENT && !alive(id)) RunFailure.UNKNOWN.name else outcome, json.text("goal"),
                    json.optInt("requests", 1)))
            }
        }
    }

    /** The occurrence is the key of the row, so a second transfer of it is not possible. */
    fun sent(run: Reservation) {
        val data = JSONObject().put("at", run.at).put("facts", run.facts.size).put("outcome", SENT).put("goal", run.goal.fact.id)
            .put("areas", JSONArray(run.goal.areas.filter { agreed(it) }.map { it.name }))
        vault.db.insertOrThrow("memory_agent_runs", null, ContentValues().apply {
            put("id", run.occurrence)
            put("payload", vault.keys.seal("agent-run:${run.occurrence}", data.toString().toByteArray()))
        })
        vault.db.execSQL("DELETE FROM memory_agent_runs WHERE rowid NOT IN " +
            "(SELECT rowid FROM memory_agent_runs ORDER BY rowid DESC LIMIT $RECORDS)")
    }

    /** Changes the record of a transfer that has no outcome yet. */
    private fun record(occurrence: String, change: JSONObject.() -> Unit) {
        val label = "agent-run:$occurrence"
        val json = vault.db.rawQuery("SELECT payload FROM memory_agent_runs WHERE id=?", arrayOf(occurrence)).use {
            if (it.moveToFirst()) JSONObject(vault.keys.open(label, it.getBlob(0)).decodeToString()) else return
        }
        if (json.getString("outcome") != SENT) return
        vault.db.update("memory_agent_runs", ContentValues().apply {
            put("payload", vault.keys.seal(label, json.apply(change).toString().toByteArray()))
        }, "id=?", arrayOf(occurrence))
    }

    /** Closes the record of one transfer. The first outcome stays, also for a run that this process lost. */
    fun outcome(occurrence: String, outcome: String) {
        val lost = !alive(occurrence)
        live.remove(occurrence)
        record(occurrence) { put("outcome", if (lost) RunFailure.UNKNOWN.name else outcome) }
    }

    /** Counts one more request of [run]. False: the run or the day is at its limit. */
    fun count(run: Reservation): Boolean {
        var counted = false
        if (!full) record(run.occurrence) {
            val requests = optInt("requests", 1) + 1
            counted = requests <= RUN_LIMIT
            if (counted) put("requests", requests)
        }
        return counted
    }

    /** What the owner has in the mini-app of the last result. A private value of the device stays on it. */
    fun appState(row: Row): String? = row.result?.takeIf { it.kind == ResultKind.APP }?.let { result ->
        store.openTools().use { tools -> if (tools.privateResults(result.id)) null else tools.tool(result.id)?.state }
    }

    private fun agreed(area: MemoryArea) = rules.agreed(area, account)

    /** The area has an agreement with this account, and the owner did not keep this record on the device. */
    fun agreed(row: Row): Boolean {
        val own = rules.records[row.id]
        return on && agreed(row.own) && (own == null || own.area == row.own && own.rule.effective(account).automatic)
    }

    fun facts(row: Row) = row.areas.flatMap { facts[it].orEmpty() }.filter { it.id != row.id }

    /** The first part covers the goal and its facts. The second part covers what the owner did with the results. */
    fun digest(row: Row, near: Boolean): String {
        val input = JSONArray(listOf(row.fact.text, row.state.text("day"), row.state.text("time"), near))
        row.areas.map { it.name }.sorted().forEach(input::put)
        facts(row).map { "${it.id}:${it.revision}" }.sorted().forEach(input::put)
        val feedback = JSONArray(row.notes.flatMap { listOf(it.kind.name, it.about, it.text) })
        if (row.state.optBoolean("used")) feedback.put(row.result?.state)
        appState(row)?.let(feedback::put)
        return listOf(input, feedback).joinToString(".") { vault.keys.bucket("agent-input:$it") }
    }

    /** The newest record of these areas can still be undone for a short time. */
    private fun settled(row: Row) = (facts(row) + row.fact).map { it.details.editedAt ?: it.savedAt }
        .filter { it <= now }.maxOrNull()?.plus(START_DELAY) ?: now

    /** The time of the next request, before the daily limit. Null: nothing changed, or the owner must act first. */
    private fun wake(row: Row): Long? {
        if (row.finished || row.paused || row.run != null || !agreed(row) || row.asksAfterDate(now)) return null
        val near = row.near(now)
        val dated = row.day != null && !row.passed(now)
        val digest = digest(row, near)
        val eve = if (dated && !near) row.eve() else null
        row.failure?.let {
            // Only the owner can start a stopped goal.
            if (row.fault?.kind == RunFailure.STOPPED) return null
            return if (it.has("wake")) it.getLong("wake") else if (it.getString("digest") != digest) settled(row) else eve
        }
        if (row.state.has("wake")) return row.state.getLong("wake")
        val seen = row.state.getString("seen")
        val morning = row.state.text("from")?.let { LocalDate.parse(it).at(8) } ?: now
        if (dated) return when {
            digest.substringBefore('.') != seen.substringBefore('.') -> settled(row)
            digest != seen -> minOf(morning, eve ?: morning)
            else -> eve
        }
        val waits = row.question != null || row.result != null && !row.opened
        return if (waits || digest == seen) null else maxOf(morning, settled(row))
    }

    private fun limited(wake: Long) = full && wake <= now
    fun due(row: Row): Long? = wake(row)?.let { if (full) maxOf(it, localDate(now).plusDays(1).at(0)) else it }

    fun view(row: Row): AgentGoal {
        val wake = wake(row)
        val fault = row.failure?.text("wait")?.let(Waits::valueOf)
        val waits = fault ?: Waits.LIMIT.takeIf { wake != null && limited(wake) }
        val (state, reason) = when {
            row.finished -> FINISHED to null
            row.paused || !agreed(row) -> PAUSED to null
            row.run != null -> PREPARING to null
            row.asksAfterDate(now) -> NEXT to null
            row.question != null -> WAITING to Waits.ANSWER
            row.result != null && !row.opened -> READY to waits
            waits != null -> WAITING to waits
            row.opened || row.state.optBoolean("closed") -> NEXT to null
            row.state.has("seen") && row.day != null && !row.passed(now) && wake == row.eve() -> WAITING to Waits.DATE
            else -> ACTIVE to null
        }
        return AgentGoal(row.fact, state, reason, row.state.getString("occurrence"), row.areas, row.day, row.time, due(row),
            row.result, row.opened, lesson(row), row.state.optBoolean("less"), row.paused, row.asksAfterDate(now),
            row.fault)
    }

    /** A new version of a bundled lesson starts from its first step. */
    fun lesson(row: Row): LessonProgress? {
        val subject = row.result?.lesson?.takeIf { it.startsWith(BUNDLE) }?.removePrefix(BUNDLE) ?: return null
        val saved = row.state.getJSONObject("lesson")
        val plan = bundledLesson(store.app, subject, saved.getString("language")) ?: return null
        return (if (plan.hash == saved.getString("hash")) saved else JSONObject()).progress(plan)
    }
}

/** One change by the owner in one transaction. */
private fun MemoryStore.update(id: String, now: Long, change: Desk.(Row) -> Unit): AgentGoal = transaction {
    check(actionSession != null)
    val desk = Desk(this@update, this, now)
    val row = requireNotNull(desk.row(id)) { "The goal is not in this ledger." }
    desk.change(row)
    desk.save(row)
    desk.view(row)
}.also { goalsChanged() }

private fun MemoryStore.updateOpen(id: String, now: Long, change: Desk.(Row) -> Unit) = update(id, now) { row ->
    check(!row.finished)
    change(row)
}

private fun Row.current(result: String) = requireNotNull(this.result?.takeIf { it.id == result }) { "The result changed." }

private fun MemoryStore.addGoal(fact: MemoryFact, areas: Set<MemoryArea>, day: LocalDate?, time: LocalTime?, now: Long) = transaction {
    require(time == null || day != null)
    val others = areas - fact.details.area
    require(others.size <= 2 && MemoryArea.INBOX !in others)
    val desk = Desk(this@addGoal, this, now)
    check(desk.row(fact.id) == null) { "The goal is already in this ledger." }
    val state = JSONObject().put("areas", JSONArray(others.map { it.name })).put("day", day?.toString()).put("time", time?.toString())
    val row = Row(fact, state).also { it.start(now + START_DELAY) }
    desk.save(row)
    desk.view(row)
}

/** Only words of the owner can start a goal. A record from a file cannot. */
internal fun MemoryStore.startGoal(
    fact: MemoryFact, areas: Set<MemoryArea>, day: LocalDate?, time: LocalTime?, now: Long,
): AgentGoal = transaction {
    check(actionSession != null)
    val current = requireRevision(fact.id, fact.revision)
    current.details.run {
        require(space == SELF && area != MemoryArea.INBOX && confirmed && !inferred && processing == Processing.READY &&
            (origin == Origin.MESSAGE || origin == Origin.STATEMENT) && current.attachment == null)
    }
    addGoal(current, areas, day, time, now)
}.also { goalsChanged() }

/** The tap on an old goal permits the transfer of this record. Its old row keeps only the earlier result. */
internal fun MemoryStore.adoptGoal(old: GoalView, now: Long): AgentGoal {
    val goal = transaction {
        check(actionSession != null && oldGoalToken(old.fact.id) == old.token)
        val fact = requireRevision(old.fact.id, old.fact.revision)
        changeCloudRule(cloudRules().version, fact.details.area, fact, null, null)
        // A journal also has a day, but that is its start.
        val day = old.day.takeIf { old.capability != GoalCapability.SLEEP }
        addGoal(fact, setOf(fact.details.area), day, null, now)
    }
    goalsChanged()
    MemoryJobs.planGoals(this)
    return goal
}

/** [now] selects the state of goals with a date. */
internal fun MemoryStore.agentGoals(now: Long = System.currentTimeMillis()): List<AgentGoal> = transaction {
    if (actionSession == null) return@transaction emptyList()
    Desk(this@agentGoals, this, now).run { rows().map(::view) }
}

/** The owner also sees the days in a chat without memory. */
internal fun MemoryStore.agentGoalDays(): Map<String, LocalDate> = transaction {
    Desk(this@agentGoalDays, this, System.currentTimeMillis()).rows().mapNotNull { row -> row.day?.let { row.id to it } }.toMap()
}

/** Null keeps the present value. */
internal fun MemoryStore.changeGoal(
    id: String, text: String?, day: LocalDate?, time: LocalTime?, less: Boolean?, now: Long,
): AgentGoal = transaction {
    if (text != null) requireNotNull(read(id)).let { if (it.text != text.trim()) edit(id, it.revision, text.trim()) }
    updateOpen(id, now) { row ->
        if (less != null) row.state.put("less", less)
        if (day != null) row.state.put("day", day.toString())
        if (time != null) row.state.put("time", time.toString())
        require(row.time == null || row.day != null)
        if (text != null || day != null || time != null) row.start(now + START_DELAY)
    }
}

/** Puts back the exact values of [before]. Null removes the day or the time, which [changeGoal] cannot do. */
internal fun MemoryStore.restoreGoal(id: String, before: Before, now: Long): AgentGoal = updateOpen(id, now) { row ->
    require(before.time == null || before.day != null)
    val moved = row.day != before.day || row.time != before.time
    // A null value removes the key.
    row.state.put("day", before.day?.toString()).put("time", before.time?.toString()).put("less", before.less)
    if (moved) row.start(now + START_DELAY)
}

internal fun MemoryStore.openResult(id: String, result: String, now: Long): AgentGoal = update(id, now) { row ->
    row.current(result)
    if (!row.opened) row.open(now)
}

/** Writes one entry of the owner into the saved screen. The screen starts no other action. */
internal fun MemoryStore.useResult(id: String, result: String, action: String, value: Any?, now: Long): AgentGoal = updateOpen(id, now) { row ->
    val screen = row.current(result)
    val ui = JSONObject(checkNotNull(screen.ui))
    val state = JSONObject(checkNotNull(screen.state))
    val node = ToolUiCatalog.validateAction(ui, action, value, state)
    require(node.getString("type") in inputs && ToolUiCatalog.actionTarget(ui, action)?.inRowTemplate == false)
    val path = node.getString("bind").split('.')
    path.dropLast(1).fold(state) { part, name -> part.getJSONObject(name) }.put(path.last(), value)
    row.state.put("result", screen.copy(state = state.toString()).json()).put("used", true)
    row.open(now)
}

/** The owner does not need this result. The next run learns this. */
internal fun MemoryStore.closeResult(id: String, result: String, now: Long): AgentGoal = updateOpen(id, now) { row ->
    val closed = row.current(result)
    row.removeResult()
    row.note(GoalNote.Kind.CLOSED, closed.question ?: closed.title)
    row.open(now)
    row.state.put("closed", true)
}

/** The words of the owner answer the open question, or the question after the date. They start a new occurrence. */
internal fun MemoryStore.answerGoal(id: String, words: String, now: Long): AgentGoal = updateOpen(id, now) { row ->
    val answer = words.trim()
    require(answer.isNotEmpty() && answer.length <= 2_000)
    val asked = row.question?.question
    val after = row.asksAfterDate(now)
    row.note(GoalNote.Kind.ANSWER, asked ?: row.result?.afterDate?.takeIf { after }.orEmpty(), answer)
    if (after) row.state.put("answered", row.state.text("day"))
    if (asked != null) row.removeResult() else if (row.result != null) row.open(now)
    row.start(now)
}

internal fun MemoryStore.lessonStep(id: String, result: String, action: GoalAction, value: String, now: Long): AgentGoal = updateOpen(id, now) { row ->
    row.current(result)
    val next = checkNotNull(lesson(row)).step(action, value)
    val saved = row.state.getJSONObject("lesson").put("hash", next.plan.hash).save(next)
    if (action == GoalAction.ANSWER && !next.correct) {
        val missed = "${next.plan.steps[next.cursor].question} — $value"
        if (missed !in saved.optJSONArray("missed").items { getString(it) }) saved.append("missed", missed)
    }
    row.state.put("lesson", saved)
    if (next.done) row.endLesson(now) else if (!row.opened) row.open(now)
}

/** A lesson of the map ends in its own player, which knows no goal. */
internal fun MemoryStore.lessonEnded(lesson: String, now: Long) {
    val changed = transaction {
        if (actionSession == null) return@transaction false
        val desk = Desk(this@lessonEnded, this, now)
        val rows = desk.rows().filter {
            !it.finished && it.result?.lesson == lesson && !it.state.getJSONObject("lesson").optBoolean("done")
        }
        for (row in rows) {
            row.endLesson(now)
            desk.save(row)
        }
        rows.isNotEmpty()
    }
    if (changed) goalsChanged()
}

internal fun MemoryStore.finishGoal(id: String, now: Long) {
    updateOpen(id, now) { row ->
        row.rotate()
        row.state.put("finished", now)
    }
}

internal fun MemoryStore.reopenGoal(id: String, now: Long) {
    update(id, now) { row -> check(row.state.remove("finished") != null) }
}

internal fun MemoryStore.pauseGoal(id: String, now: Long) {
    updateOpen(id, now) { row ->
        row.rotate()
        row.state.put("paused", true)
    }
}

/** Continues a paused goal. For a goal with a fault, this tap permits a new attempt. */
internal fun MemoryStore.resumeGoal(id: String, now: Long) {
    updateOpen(id, now) { row ->
        val paused = row.state.remove("paused") != null
        // The end of a pause does not repeat a stopped run.
        if (paused && row.fault?.kind == RunFailure.STOPPED) return@updateOpen
        if (row.run == null && (row.failure != null || !row.state.has("seen"))) row.start(now)
    }
}

/** Earlier screens that [Row.removeResult] kept, newest first. */
internal fun MemoryStore.pastResults(id: String): List<AgentResult> = transaction {
    if (actionSession == null) return@transaction emptyList()
    Desk(this@pastResults, this, System.currentTimeMillis()).row(id)?.state?.optJSONArray("past")
        .items { getJSONObject(it).agentResult() }.reversed()
}

internal fun MemoryStore.runRecords(): List<RunRecord> = transaction {
    Desk(this@runRecords, this, System.currentTimeMillis()).records()
}

internal fun MemoryStore.nextRunDelay(now: Long): Long? = transaction {
    if (actionSession == null) return@transaction null
    Desk(this@nextRunDelay, this, now).run { rows().mapNotNull(::due).minOrNull() }?.let { (it - now).coerceAtLeast(0) }
}

private class Candidate(val id: String, val digest: String, val text: String, val own: List<MemoryFact>, val others: List<List<MemoryFact>>)

private fun Desk.candidate(): Candidate? {
    if (full) return null
    val (row, _) = rows().mapNotNull { row -> due(row)?.takeIf { it <= now }?.let { row to it } }
        .minWithOrNull(compareBy({ it.first.day?.takeUnless { _ -> it.first.passed(now) } ?: LocalDate.MAX }, { it.second })) ?: return null
    val facts = facts(row).groupBy { it.details.area }
    return Candidate(row.id, digest(row, row.near(now)), row.fact.text, facts[row.own].orEmpty(), (facts - row.own).values.toList())
}

/** The most related facts by meaning. Without the model on the phone, equal words and then the newest facts. */
private suspend fun MemoryStore.nearest(query: String, facts: List<MemoryFact>, limit: Int): List<MemoryFact> {
    if (facts.size <= limit) return facts
    val words = lexicalPassages(query, facts, limit).map { it.record }
    val ranked = try {
        rankPrivate(query.take(220), (words + facts).distinctBy { it.id }, 32).map { it.item }
    } catch (_: SemanticUnavailable) { words }
    return (ranked + words + facts).distinctBy { it.id }.take(limit)
}

/** Reserves the next due goal inside the daily limit. The ranking of the facts holds no lock. */
internal suspend fun MemoryStore.reserveRun(now: Long): Reservation? = withContext(Dispatchers.IO) {
    // A record can change during the ranking. Then the choice starts again.
    repeat(3) {
        val session = actionSession ?: return@withContext null
        val choice = transaction { Desk(this@reserveRun, this, now).candidate() } ?: return@withContext null
        val facts = nearest(choice.text, choice.own, OWN_FACTS) + choice.others.flatMap { nearest(choice.text, it, OTHER_FACTS) }
        val run = transaction {
            val desk = Desk(this@reserveRun, this, now)
            val row = desk.row(choice.id)
            // The digest has the revision of each permitted fact.
            if (row == null || actionSession != session || desk.full || desk.due(row)?.let { it <= now } != true ||
                desk.digest(row, row.near(now)) != choice.digest) return@transaction null
            val recipient = checkNotNull(desk.account)
            val occurrence = row.state.getString("occurrence")
            if (row.near(now)) row.state.put("near", row.state.text("day"))
            row.state.put("run", JSONObject().put("occurrence", occurrence).put("digest", choice.digest)
                .put("near", row.near(now)).put("sent", false))
            val used = desk.appState(row)
            live.values.removeIf { it.closed }
            live[occurrence] = this@reserveRun
            desk.save(row)
            Reservation(desk.view(row), facts, row.notes, occurrence, recipient, desk.version, choice.digest, now, used)
        }
        if (run != null) return@withContext run.also { goalsChanged() }
    }
    null
}

/** The run still belongs to an open goal with the same input, agreement and account. */
private fun Desk.permits(row: Row, run: Reservation, sent: Boolean): Boolean {
    val saved = row.run ?: return false
    return store.actionSession != null && saved.getString("occurrence") == run.occurrence && saved.getBoolean("sent") == sent &&
        !row.finished && !row.paused && agreed(row) && account == run.recipient && version == run.version &&
        digest(row, saved.getBoolean("near")) == run.digest
}

/** Drops a run that can no longer end. The goal keeps its wake and starts again with the present input. */
private fun Desk.drop(row: Row?, run: Reservation) {
    if (row?.run?.getString("occurrence") != run.occurrence) return
    row.rotate()
    save(row)
}

/** The last check before the transfer. False: do not send. After true, this occurrence is never sent again. */
internal fun MemoryStore.markSending(run: Reservation): Boolean = transaction {
    val desk = Desk(this@markSending, this, run.at)
    val row = desk.row(run.goal.fact.id)
    val saved = row?.run
    // The reservation itself already has a place in the limit.
    if (row != null && saved != null && desk.permits(row, run, sent = false)) {
        saved.put("sent", true)
        desk.save(row)
        desk.sent(run)
        true
    } else {
        if (saved?.optBoolean("sent") == false && saved.getString("occurrence") == run.occurrence) {
            live.remove(run.occurrence)
            desk.drop(row, run)
        }
        false
    }
}.also { if (!it) goalsChanged() }

/** The check before each later request of the same run. False: do not send, because the input changed or a limit is reached. */
internal fun MemoryStore.countRequest(run: Reservation): Boolean {
    var old = false
    return transaction {
        val desk = Desk(this@countRequest, this, run.at)
        val row = desk.row(run.goal.fact.id)
        if (row != null && desk.permits(row, run, sent = true)) return@transaction desk.count(run)
        old = true
        desk.outcome(run.occurrence, "OLD")
        desk.drop(row, run)
        false
    }.also { if (old) goalsChanged() }
}

/**
 * Saves the answer of the present run. False: the goal, a fact or an agreement changed, so the answer is not used.
 * [publish] saves the mini-app of the result after the last check. A stop between the two writes can leave only an app with no result.
 */
internal fun MemoryStore.completeRun(run: Reservation, result: AgentResult, now: Long, publish: () -> Unit = {}): Boolean {
    val lesson = result.lesson.orEmpty()
    require(result.kind == ResultKind.NONE || result.title.isNotBlank() && result.next.text.isNotBlank())
    // A part of another kind would have no saved progress, and each later read of the ledger would stop on it.
    require((result.ui != null) == (result.kind == ResultKind.SCREEN) && (result.state != null) == (result.kind == ResultKind.SCREEN) &&
        (result.lesson != null) == (result.kind == ResultKind.LESSON) && (result.question != null) == (result.kind == ResultKind.QUESTION))
    val language = lessonLanguage(run.goal.fact.text)
    val plan = if (lesson.startsWith(BUNDLE)) bundledLesson(app, lesson.removePrefix(BUNDLE), language) else null
    when (result.kind) {
        ResultKind.NONE, ResultKind.APP -> Unit
        ResultKind.QUESTION -> require(result.question.orEmpty().isNotBlank())
        ResultKind.SCREEN -> { JSONObject(result.ui.orEmpty()); JSONObject(result.state.orEmpty()) }
        ResultKind.LESSON -> require(plan != null || lesson.startsWith(STORE))
    }
    return transaction {
        val desk = Desk(this@completeRun, this, now)
        val row = desk.row(run.goal.fact.id)
        if (row == null || !desk.permits(row, run, sent = true)) {
            desk.outcome(run.occurrence, "OLD")
            desk.drop(row, run)
            return@transaction false
        }
        val near = checkNotNull(row.run).getBoolean("near")
        val asked = result.question?.takeIf { result.kind == ResultKind.QUESTION }?.let(::normalizedFact)
        val repeated = asked != null && row.state.optJSONArray("asked").items { getString(it) }.contains(asked)
        val kind = if (repeated) ResultKind.NONE else result.kind
        if (kind == ResultKind.NONE) row.state.put("from", localDate(now).plusDays(1).toString())
        else {
            row.removeResult(forQuestion = kind == ResultKind.QUESTION)
            row.state.put("result", result.json())
            if (kind == ResultKind.LESSON)
                row.state.put("lesson", JSONObject().put("language", language).put("hash", plan?.hash))
            if (asked != null) row.state.append("asked", asked)
        }
        row.rotate()
        for (key in listOf("wake", "failure")) row.state.remove(key)
        publish()
        row.state.put("seen", desk.digest(row, near))
        desk.save(row)
        desk.outcome(run.occurrence, kind.name)
        true
    }.also { goalsChanged() }
}

internal fun MemoryStore.failRun(run: Reservation, failure: RunFailure, step: RunStep?, now: Long) {
    transaction {
        val desk = Desk(this@failRun, this, now)
        val row = desk.row(run.goal.fact.id)
        val saved = row?.run?.takeIf { it.getString("occurrence") == run.occurrence }
        if (row != null && saved != null) {
            row.fail(failure, step, saved, now)
            desk.save(row)
        }
        desk.outcome(run.occurrence, failure.name)
    }
    goalsChanged()
}

/** The owner ends the open run of [goal]. False: no run was open, so nothing changed. */
internal fun MemoryStore.stopRun(goal: String, now: Long): Boolean {
    val occurrence = transaction {
        check(actionSession != null)
        val desk = Desk(this@stopRun, this, now)
        val row = desk.row(goal)
        val run = row?.run ?: return@transaction null
        val open = run.getString("occurrence")
        row.fail(RunFailure.STOPPED, AgentRuns.current.value?.takeIf { it.occurrence == open }?.step, run, now)
        desk.save(row)
        desk.outcome(open, RunFailure.STOPPED.name)
        open
    } ?: return false
    // The ledger is closed, so a late answer of the request changes nothing.
    AgentRuns.cancel(occurrence)
    goalsChanged()
    return true
}
