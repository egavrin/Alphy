package com.alpha.assistant.memory

import android.content.ContentValues
import android.content.Context
import androidx.core.content.edit
import com.alpha.assistant.memory.GoalAction.*
import com.alpha.assistant.memory.GoalCapability.*
import com.alpha.assistant.memory.GoalStatus.*
import com.alpha.assistant.store.MyMap
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal enum class GoalStatus { PENDING, READY, PAUSED, BLOCKED, DONE, STOPPED, DISMISSED, FAILED }
internal enum class GoalAction {
    PAUSE, RESUME, STOP, EDIT, DISMISS, LESS, ANSWER, NEXT, LOG, FINISH_PLAN,
    TASK_NOTE, TOGGLE_ITEM, ADD_ITEM, REMOVE_ITEM, RESOLVE,
}

internal data class GoalView(
    val fact: MemoryFact, val token: String, val status: GoalStatus, val artifact: String?, val lesson: GoalLessonPlan?,
    val cursor: Int, val feedback: String?, val correct: Boolean, val review: Boolean, val completedAt: Long?,
    val due: Long, val less: Boolean, val capability: GoalCapability, val day: LocalDate?, val health: GoalHealth?,
    val benchmark: GoalBenchmark? = null,
    val course: CourseRef? = null, val mistakes: Int = 0, val courseTitle: String? = null,
    val task: GoalTask? = null,
) {
    override fun toString() = "GoalView($status)"
}

/** Only a trusted local action can create a grant. No generated action can select a capability. */
internal enum class GoalCapability(
    val area: MemoryArea, val input: String, val output: String, val purpose: LocalPurpose,
    val local: Boolean = true, val cloud: Boolean = false,
    val foreground: Boolean = true, val background: Boolean = true,
    val approval: String = "EXPLICIT_GOAL",
) {
    LESSON(MemoryArea.LEARNING, "GOAL_AND_BUNDLED_PACK", "LESSON_AND_PROGRESS", LocalPurpose.FOLLOW_UP),
    VISIT(MemoryArea.HEALTH, "GOAL_AND_SELECTED_FILE", "VISIT_BRIEF", LocalPurpose.VIEW),
    SLEEP(MemoryArea.HEALTH, "GOAL_AND_SLEEP_NOTES", "SLEEP_JOURNAL", LocalPurpose.VIEW),
    BENCHMARK(MemoryArea.WORK, "GOAL_ONLY", "BENCHMARK_PLAN", LocalPurpose.FOLLOW_UP),
    COURSE(MemoryArea.LEARNING, "GOAL_AND_SAVED_COURSE", "COURSE_PRACTICE", LocalPurpose.FOLLOW_UP, approval = "EXPLICIT_COURSE_GOAL"),
    PROMISE(MemoryArea.PEOPLE, "GOAL_AND_OWNER_NOTE", "PROMISE_DRAFT", LocalPurpose.VIEW),
    BILL(MemoryArea.FINANCES, "GOAL_AND_OWNER_NOTE", "BILL_CHECKLIST", LocalPurpose.VIEW),
    TRIP(MemoryArea.LIFE, "GOAL_AND_OWNER_ITEMS", "TRIP_CHECKLIST", LocalPurpose.VIEW),
}

private const val POLICY = "owner-local-v1"
private val taskActions = setOf(TASK_NOTE, TOGGLE_ITEM, ADD_ITEM, REMOVE_ITEM, RESOLVE)
private val GoalCapability.dated get() = DatedGoals.supports(this)
private val enableLock = Any()
private const val SOON = 12_000L
private val LEASE = 7 * MemoryAgenda.DAY
private val openStatuses = setOf(PENDING, READY, PAUSED, BLOCKED, FAILED)
private val GoalCapability.browse get() = MemoryAccess(SELF, setOf(area))
private val GoalCapability.access get() = browse.copy(purpose = purpose)
private val updates = MutableStateFlow(0L)
internal val goalUpdates: StateFlow<Long> = updates.asStateFlow()

/** Only these facts can grant work. A ledger row from saveGoal is also necessary. */
private fun MemoryFact.granted(capability: GoalCapability): Boolean = capability.access.permits(this) &&
    details.type == RecordType.GOAL && details.privateHistory && details.origin == Origin.STATEMENT &&
    details.confirmed && !details.inferred && details.processing == Processing.READY &&
    details.disclosure == Disclosure.LOCAL_ONLY && details.validAt(System.currentTimeMillis()) &&
    source == MemorySource.EXPLICIT_SAVE_COMMAND && attachment == null

private fun VaultSession.goalSource(id: String, state: JSONObject) =
    scopedFact(id, state.capability.access, state.getLong("revision"))?.takeIf { it.granted(state.capability) }

private fun VaultSession.authorized(id: String, state: JSONObject): MemoryFact? =
    goalSource(id, state)?.takeIf { !state.has("documentId") || HealthGoals.source(this, state) != null }

private val JSONObject.status get() = GoalStatus.valueOf(getString("status"))
private val JSONObject.capability get() = GoalCapability.valueOf(getString("capability"))
private fun JSONObject.str(name: String): String? = if (has(name)) getString(name) else null
private fun JSONObject.move(status: GoalStatus): JSONObject {
    // A withdrawn practice keeps no course content and cannot return as obsolete evidence.
    if (status != READY && status != DONE && capability == COURSE) {
        val added = optJSONArray("practiceKeys") ?: JSONArray()
        (0 until added.length()).forEach { remove(added.getString(it)) }
        listOf("practiceKeys", "completedAt", "completedArtifact").forEach { remove(it) }
    }
    if (status in setOf(PENDING, DONE) && has("completedArtifact")) put("artifact", getString("completedArtifact"))
    else remove("artifact")
    remove("expires")
    // A withdrawn brief keeps no copy of file text. The job writes it again for a live file.
    listOf("excerpt", "page", "questions").forEach { remove(it) }
    return put("status", status.name)
}
private fun JSONObject.lesson(context: Context) = if (capability == COURSE) {
    runCatching { CoursePractice.read(this) }.getOrNull()
} else str("subject")?.let {
    runCatching { loadGoalLesson(context, it, getString("language"), getString("hash")) }.getOrNull()
}
private fun JSONObject.courseRef() = CourseRef(getString("courseId"), getLong("outlineRevision"))
private fun JSONObject.bind(course: CourseRef) = put("courseId", course.id)
    .put("outlineRevision", course.outlineRevision).put("trigger", "COURSE_COMPLETION")
private fun JSONObject.sourceCurrent(store: MemoryStore) =
    capability != COURSE || CoursePractice.current(store, this)
/** A course goal has work after completion, at the end of its lease, or after a source change. */
private fun JSONObject.courseDue(store: MemoryStore, now: Long) = when (status) {
    PENDING -> !sourceCurrent(store) || CoursePractice.finished(store, this)
    READY -> now < getLong("due") || getLong("expires") <= now || !sourceCurrent(store)
    else -> false
}
private fun VaultSession.courseLinked(course: CourseRef, except: String? = null) = goalIds().any { id ->
    id != except && goal(id)?.let {
        it.capability == COURSE && it.status in openStatuses && it.courseRef() == course && goalSource(id, it) != null
    } == true
}
/** A resumed or edited agreement cannot repeat an active one with the same words and day. */
private fun VaultSession.datedLinked(kind: GoalCapability, words: String, day: String, now: Long, except: String) =
    goalIds().any { id ->
        id != except && goal(id)?.let {
            it.capability == kind && it.status in openStatuses && it.getString("day") == day &&
                !DatedGoals.ended(it, now) && goalSource(id, it)?.text == words
        } == true
    }
/** The gate of [MemoryJobs.withCourseSignal]: an approved, current and active link to this course. */
internal fun MemoryStore.courseGoalActive(courseId: String): Boolean = goalsEnabled() && read {
    goalIds().any { id ->
        goal(id)?.let {
            it.capability == COURSE && (it.status == PENDING || it.status == READY) &&
                it.getString("courseId") == courseId && authorized(id, it) != null &&
                it.sourceCurrent(this@courseGoalActive)
        } == true
    }
}
private fun JSONObject.awaitsFollowUp() = capability == SLEEP && !optBoolean("followUp")
private fun JSONObject.earlyCheckIn(now: Long) =
    capability == SLEEP && optBoolean("followUp") && now < HealthGoals.checkInAt(this)
private fun reviewDelay(less: Boolean) = MemoryAgenda.DAY * if (less) 7 else 3
private fun freshGoal(id: String, capability: GoalCapability, revision: Long, now: Long, less: Boolean) = JSONObject()
    .put("policy", POLICY).put("owner", SELF).put("domain", capability.area.name)
    .put("capability", capability.name).put("read", capability.input).put("write", capability.output)
    .put("approval", capability.approval).put("trigger", "DUE").put("delivery", "IN_APP")
    .put("source", id).put("revision", revision).put("consentedAt", now).put("due", now + SOON)
    .put("status", PENDING.name).put("less", less).put("occurrence", UUID.randomUUID().toString())

private fun VaultSession.goalIds() = db.rawQuery("SELECT id FROM memory_goals", null).use { rows ->
    buildList { while (rows.moveToNext()) add(rows.getString(0)) }
}

private fun VaultSession.goalBytes(id: String) =
    db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use {
        if (it.moveToFirst()) keys.open("goal:$id", it.getBlob(0)) else null
    }

private fun VaultSession.goal(id: String) = goalBytes(id)?.let { bytes ->
    JSONObject(bytes.decodeToString()).also {
        val capability = it.capability
        check(it.getString("source") == id && it.getString("owner") == SELF && it.getString("policy") == POLICY &&
            it.getString("domain") == capability.area.name &&
            it.getString("read") == capability.input && it.getString("write") == capability.output &&
            it.getString("delivery") == "IN_APP" && it.getString("approval") == capability.approval &&
            (capability == VISIT || !it.has("documentId")) && (capability == COURSE) == it.has("courseId"))
    }
}

/** Taps change the cursor, never the consent or preparation receipt. */
private fun JSONObject.record(event: String) {
    val receipts = optJSONArray("receipts") ?: JSONArray()
    while (receipts.length() >= 12) receipts.remove(0)
    val receipt = JSONObject().put("event", event).put("at", System.currentTimeMillis())
    for (field in listOf("occurrence", "trigger", "due", "source", "revision", "policy", "owner",
        "capability", "consentedAt", "approval", "status", "artifact", "hash", "completedAt",
        "domain", "day", "zone", "documentId", "documentRevision", "expires", "followUp",
        "courseId", "outlineRevision", "courseRevision")) {
        if (has(field)) receipt.put(field, get(field))
    }
    // A check-in is a separate occurrence on the same journal, even after a restart or clock change.
    if (capability == SLEEP && optBoolean("followUp")) {
        receipt.put("trigger", "FOLLOW_UP").put("occurrence", getString("occurrence") + ":follow-up")
    }
    if (event == "ready" || event == "follow-up") {
        val repeated = (0 until receipts.length()).any { i ->
            val past = receipts.getJSONObject(i)
            past.optString("event") == event && past.optString("occurrence") == receipt.getString("occurrence")
        }
        if (repeated) receipt.put("event", "restored")
    }
    put("receipts", receipts.put(receipt))
}

private fun VaultSession.putGoal(id: String, state: JSONObject, event: String) {
    if (event != "manual" && event != ANSWER.name && event != NEXT.name && event != LOG.name) state.record(event)
    val data = state.put("token", UUID.randomUUID().toString()).toString().toByteArray()
    val row = ContentValues().apply {
        put("id", id)
        put("payload", keys.seal("goal:$id", data))
    }
    if (db.update("memory_goals", row, "id=?", arrayOf(id)) == 0) db.insertOrThrow("memory_goals", null, row)
    check(goalBytes(id).contentEquals(data)) { "The goal write failed verification." }
}

private fun JSONObject.targetFinished(stars: Set<String>) = !has("completedAt") && str("subject") in stars

private fun VaultSession.refresh(
    context: Context, id: String, state: JSONObject, fact: MemoryFact?, stars: Set<String>,
): Boolean {
    val status = state.status
    val now = System.currentTimeMillis()
    val health = state.capability.area == MemoryArea.HEALTH
    val next = when {
        status == BLOCKED && state.capability.dated && DatedGoals.ended(state, now) -> STOPPED
        status !in setOf(PENDING, READY, PAUSED, FAILED, DONE) -> return false
        health && HealthGoals.ended(state, now) -> STOPPED
        state.capability.dated && status != DONE && DatedGoals.ended(state, now) -> STOPPED
        fact == null || fact.revision != state.getLong("revision") -> BLOCKED
        state.capability == BENCHMARK && (status == READY || status == DONE) &&
            runCatching { BenchmarkGoals.result(state) }.isFailure -> BLOCKED
        state.capability.dated && (status == READY || status == DONE) &&
            runCatching { DatedGoals.result(state) }.isFailure -> BLOCKED
        status != PENDING && status != READY -> return false
        state.capability == LESSON && state.targetFinished(stars) -> DISMISSED
        status == READY && now < state.getLong("due") -> PENDING
        status == READY && state.earlyCheckIn(now) -> {
            state.put("followUp", false).put("expires", HealthGoals.checkInAt(state))
            putGoal(id, state, "check-in-withheld")
            return true
        }
        health || state.capability.dated || status == PENDING && state.capability == COURSE -> return false
        status == PENDING && now > state.getLong("due") + LEASE -> if (state.has("completedAt")) DONE else STOPPED
        status != READY -> return false
        state.capability == BENCHMARK -> return false
        now >= state.getLong("expires") -> if (state.has("completedAt")) DONE else STOPPED
        state.lesson(context) == null -> BLOCKED
        else -> return false
    }
    putGoal(id, state.move(next), "invalidated")
    return true
}

private fun JSONObject.view(context: Context, fact: MemoryFact, current: Boolean, file: MemoryFact?,
    courseTitle: String?): GoalView {
    val ready = status == READY
    // A completed lesson stays readable while the approved revision is current.
    val kept = current && has("completedAt") && (status == PENDING || status == DONE)
    val lesson = if ((capability == LESSON || capability == COURSE && current) && (ready || kept))
        lesson(context) else null
    val cursor = optInt("cursor")
    val answer = if (ready) optInt("answer") else 0
    val step = lesson?.steps?.getOrNull(cursor)
    val feedback = when (answer) { 1 -> step?.hint; 2 -> step?.explanation; else -> null }
    return GoalView(fact, getString("token"), status, str("artifact"), lesson, cursor, feedback, answer == 2,
        optBoolean("review"), str("completedAt")?.toLong(), getLong("due"), optBoolean("less"), capability,
        str("day")?.let(LocalDate::parse),
        if (ready && current && capability.area == MemoryArea.HEALTH) HealthGoals.result(this, file) else null,
        if (current && capability == BENCHMARK && (ready || status == DONE) &&
            System.currentTimeMillis() >= getLong("due")) BenchmarkGoals.result(this) else null,
        // A changed, missing or unreadable source exposes no link.
        course = if (courseTitle != null) courseRef() else null, mistakes = optInt("mistakes"), courseTitle = courseTitle,
        task = if (current && capability.dated && (ready || status == DONE)) DatedGoals.result(this) else null)
}

private fun MemoryStore.goalMap(): MyMap {
    val profile = if (name == "alpha-memory.db") "alpha.db" else name.removeSuffix("-memory.db")
    return MyMap(File(app.filesDir, "$profile-my-map"))
}

private fun MemoryStore.completedSubjects() = goalMap().stars().mapTo(mutableSetOf()) { it.id }

internal fun MemoryStore.goalsEnabled(): Boolean = actionSession != null && preferences.getBoolean("goals", false)

/** The synchronous commit result is necessary here. The AndroidX edit extension discards it. */
@android.annotation.SuppressLint("UseKtx")
internal fun MemoryStore.setGoalsEnabled(enabled: Boolean) {
    val session = requireNotNull(actionSession)
    synchronized(enableLock) {
        val was = preferences.getBoolean("goals", false)
        if (!enabled || !was) {
            transaction {
                check(actionSession == session)
                // Publish off first. A crash before commit cannot revive any prepared results.
                if (!enabled) check(preferences.edit().putBoolean("goals", false).commit())
                goalIds().forEach { id ->
                    goal(id)?.takeIf { it.status == PENDING || it.status == READY }
                        ?.let { putGoal(id, it.move(PAUSED), "disabled") }
                }
            }
            // Publish on only after all old grants have been paused durably.
            if (enabled) {
                check(actionSession == session)
                check(preferences.edit().putBoolean("goals", true).commit())
            }
        }
    }
    updates.update { it + 1 }
    MemoryJobs.planGoals(this)
}

internal fun MemoryStore.saveGoal(
    text: String, capability: GoalCapability = LESSON, day: LocalDate? = null, document: VisitSource? = null,
    course: CourseRef? = null,
) {
    val session = requireNotNull(actionSession)
    val words = text.trim()
    require(words.isNotEmpty() && words.length <= 500)
    require((capability == VISIT || capability.dated) == (day != null) && (capability == VISIT || document == null))
    require((capability == COURSE) == (course != null))
    transaction {
        check(actionSession == session && goalsEnabled())
        val now = System.currentTimeMillis()
        val file = document?.let { HealthGoals.capture(this@saveGoal, it) }
        if (course != null) require(CoursePractice.current(this@saveGoal, JSONObject().bind(course)))
        val open = goalIds().mapNotNull { id ->
            goal(id)?.takeIf { it.status in openStatuses && !(it.capability.area == MemoryArea.HEALTH && HealthGoals.ended(it, now)) &&
                !(it.capability.dated && DatedGoals.ended(it, now)) }
        }
        if (course?.let { !courseLinked(it) } ?: open.none {
                it.capability == capability && (day == null || it.str("day") == day.toString()) &&
                    it.str("documentId") == file?.id && authorized(it.getString("source"), it)?.text == words
            }) {
            require(open.size < 16)
            val details = MemoryDetails(area = capability.area, type = RecordType.GOAL, origin = Origin.STATEMENT,
                disclosure = Disclosure.LOCAL_ONLY, confirmed = true, privateHistory = true)
            val fact = write(MemoryFact(UUID.randomUUID().toString(), words, MemorySource.EXPLICIT_SAVE_COMMAND, 1L,
                now, details.kind, details = details), true)
            keepOnDevice(fact)
            val state = freshGoal(fact.id, capability, fact.revision, now, false)
            if (course != null) state.bind(course)
            if (capability.area == MemoryArea.HEALTH) {
                HealthGoals.setup(state, day, file, now)
                check(!HealthGoals.ended(state, now) && authorized(fact.id, state) != null)
            }
            if (capability.dated) {
                DatedGoals.setup(state, requireNotNull(day), now)
                check(!DatedGoals.ended(state, now) && authorized(fact.id, state) != null)
            }
            putGoal(fact.id, state, "granted")
        }
        check(actionSession == session && goalsEnabled())
    }
    updates.update { it + 1 }
    MemoryJobs.planGoals(this)
}

internal fun MemoryStore.goalViews(): List<GoalView> {
    if (!goalsEnabled()) return emptyList()
    val session = actionSession ?: return emptyList()
    var changed = false
    val finished = mutableSetOf<String>()
    val views = transaction {
        if (actionSession != session || !goalsEnabled()) return@transaction emptyList()
        val stars = completedSubjects()
        goalIds().mapNotNull { id ->
            val state = goal(id) ?: return@mapNotNull null
            val original = goalSource(id, state)
            val file = if (original != null && state.has("documentId") && state.status in openStatuses)
                HealthGoals.source(this, state) else null
            val checkCourse = state.capability == COURSE && state.status in setOf(PENDING, READY, DONE, BLOCKED)
            val courseTitle = if (checkCourse && original != null) CoursePractice.source(this@goalViews, state) else null
            val current = original?.takeIf {
                (!state.has("documentId") || file != null) && (!checkCourse || courseTitle != null)
            }
            if (refresh(app, id, state, current, stars)) changed = true
            if (state.capability == LESSON && state.has("completedAt") && current != null)
                finished.add(state.getString("subject"))
            val fact = original ?: scopedFact(id, state.capability.browse) ?: return@mapNotNull null
            state.view(app, fact, current != null, file, courseTitle)
        }
    }
    if (session != actionSession || !goalsEnabled()) return emptyList()
    finished.forEach { id ->
        runCatching { goalMap().star(id, id.substringBeforeLast('.')) }
    }
    if (changed) {
        updates.update { it + 1 }
        MemoryJobs.planGoals(this)
    }
    return views.sortedWith(compareBy<GoalView> { it.status != READY }.thenBy { it.status !in openStatuses }
        .thenBy { it.less }
        .thenBy { if (it.status == READY && it.capability == VISIT) it.day else LocalDate.MAX }
        .thenBy { if (it.status == READY && it.capability.dated) it.day else LocalDate.MAX }
        .thenByDescending { it.health?.followUp == true }
        .thenByDescending { it.status == READY && (it.cursor > 0 || it.feedback != null) }
        .thenByDescending { it.fact.savedAt })
}

internal fun MemoryStore.changeGoal(view: GoalView, action: GoalAction, value: String = "", day: LocalDate? = null) {
    val session = requireNotNull(actionSession)
    val id = view.fact.id
    transaction {
        check(actionSession == session)
        val state = requireNotNull(goal(id))
        val capability = state.capability
        val fact = requireNotNull(scopedFact(id, capability.browse, view.fact.revision))
        check(state.getString("token") == view.token && state.str("artifact") == view.artifact &&
            fact.revision == view.fact.revision && capability == view.capability)
        check(goalsEnabled())
        val health = capability.area == MemoryArea.HEALTH
        val file = if (health) HealthGoals.source(this, state) else null
        val readsCourse = capability == COURSE && action in setOf(RESUME, ANSWER, NEXT, EDIT)
        val live = fact.granted(capability) && (!state.has("documentId") || file != null) &&
            (!readsCourse || fact.revision == state.getLong("revision") && state.sourceCurrent(this@changeGoal))
        val status = state.status
        val now = System.currentTimeMillis()
        require(day == null || action == LOG || action == EDIT)
        if (action == RESUME || action == ANSWER || action == NEXT || action == LOG || action == FINISH_PLAN ||
            action in taskActions) {
            check(capability.foreground && live && fact.revision == state.getLong("revision"))
            if (action != RESUME) check(now >= state.getLong("due") && !state.earlyCheckIn(now))
            check(if (health) !HealthGoals.ended(state, now) else if (capability.dated) !DatedGoals.ended(state, now)
                else capability != LESSON || !state.targetFinished(completedSubjects()))
        }
        var event = action.name
        var next = state
        when (action) {
            PAUSE -> { check(status == PENDING || status == READY); state.move(PAUSED) }
            STOP -> { check(status != DONE && status != STOPPED); state.move(STOPPED) }
            DISMISS -> { check(status != DONE && status != DISMISSED); state.move(DISMISSED) }
            LESS -> {
                val less = !state.optBoolean("less")
                state.put("less", less)
                // A published review stays open. Only a waiting review moves to the new time.
                if (state.has("completedAt") && status != READY)
                    state.put("due", state.getLong("completedAt") + reviewDelay(less))
            }
            RESUME -> {
                check(status != PENDING && status != READY && status != DONE)
                check(capability != COURSE || !courseLinked(state.courseRef(), id))
                check(!capability.dated ||
                    !datedLinked(capability, fact.text, state.getString("day"), now, id))
                state.put("consentedAt", now)
                val review = state.optBoolean("review")
                if (capability == LESSON && !review && state.lesson(app) == null) {
                    state.remove("subject")
                    state.put("cursor", 0).put("answer", 0)
                }
                state.move(PENDING).put("due",
                    if (health || review || capability == BENCHMARK || capability.dated) maxOf(state.getLong("due"), now + SOON) else now + SOON)
            }
            FINISH_PLAN -> {
                check(capability == BENCHMARK && status == READY && view.status == READY && view.benchmark != null)
                check(state.has("artifact") && BenchmarkGoals.canFinish(state))
                state.put("status", DONE.name)
            }
            TASK_NOTE, TOGGLE_ITEM, ADD_ITEM, REMOVE_ITEM, RESOLVE -> {
                check(capability.dated && status == READY && view.status == READY && view.task != null && state.has("artifact"))
                if (action == RESOLVE) state.put("status", DONE.name) else {
                    DatedGoals.update(state, action, value)
                    event = "manual"
                }
            }
            EDIT -> {
                val words = value.trim()
                require(words.isNotEmpty() && words.length <= 500)
                require((capability == VISIT || capability.dated) == (day != null))
                check(live && (status != DONE || capability !in setOf(BENCHMARK, COURSE) && !capability.dated))
                check(capability != COURSE || !courseLinked(state.courseRef(), id))
                check(!capability.dated ||
                    !datedLinked(capability, words, day.toString(), now, id))
                val edited = write(fact.copy(text = words, revision = Math.incrementExact(fact.revision),
                    details = fact.details.copy(editedAt = now)), false)
                keepOnDevice(edited)
                next = freshGoal(id, capability, edited.revision, now, state.optBoolean("less"))
                    .put("receipts", state.optJSONArray("receipts"))
                if (capability == COURSE) next.bind(state.courseRef())
                if (health) {
                    HealthGoals.setup(next, day, file, now, state)
                    check(!HealthGoals.ended(next, now) && authorized(id, next) != null)
                }
                if (capability.dated) {
                    DatedGoals.setup(next, requireNotNull(day), now, state)
                    check(!DatedGoals.ended(next, now) && authorized(id, next) != null)
                }
            }
            LOG -> {
                check(capability == SLEEP && status == READY && state.has("artifact"))
                check(state.awaitsFollowUp() || now < state.getLong("expires"))
                HealthGoals.log(state, requireNotNull(day), value, now)
            }
            ANSWER, NEXT -> {
                check((capability == LESSON || capability == COURSE) && status == READY &&
                    now < state.getLong("expires"))
                val lesson = requireNotNull(state.lesson(app))
                val cursor = state.optInt("cursor")
                val step = lesson.steps[cursor]
                state.put("expires", now + LEASE)
                if (action == ANSWER) {
                    check(step.question != null && state.optInt("answer") != 2 && value in step.choices)
                    state.put("answer", if (value == step.answer) 2 else 1)
                } else {
                    check(step.question == null || state.optInt("answer") == 2)
                    state.put("answer", 0).put("cursor", cursor + 1)
                    if (cursor == lesson.steps.lastIndex && capability == COURSE) {
                        // One practice only: keep its artifact, with no review and no public star.
                        state.put("completedAt", now).put("completedArtifact", state.getString("artifact"))
                            .put("status", DONE.name).put("cursor", 0).remove("expires")
                        event = "completed"
                    } else if (cursor == lesson.steps.lastIndex) {
                        val review = state.optBoolean("review")
                        if (!review) state.put("completedAt", now).put("completedArtifact", state.getString("artifact"))
                        state.put("status", DONE.name).record(if (review) "reviewed" else "completed")
                        state.move(if (review) DONE else PENDING).put("cursor", 0)
                        if (!review) {
                            state.put("trigger", "COMPLETION").put("review", true)
                                .put("due", now + reviewDelay(state.optBoolean("less")))
                                .put("occurrence", UUID.randomUUID().toString())
                            event = "review-planned"
                        }
                    }
                }
            }
        }
        check(actionSession == session && goalsEnabled())
        if (action in taskActions) check(authorized(id, state) != null && !DatedGoals.ended(state, System.currentTimeMillis()))
        putGoal(id, next, event)
    }
    updates.update { it + 1 }
    goalViews() // Reconciles the public star before the caller reads progress.
    MemoryJobs.planGoals(this)
}

/** Manual tracker edits use the stored ledger as authority and keep all receipts. */
internal fun MemoryStore.updateBenchmark(view: GoalView, action: String, value: Any?) {
    val session = requireNotNull(actionSession)
    val id = view.fact.id
    var changed = false
    transaction {
        check(actionSession == session && goalsEnabled())
        val state = requireNotNull(goal(id))
        val capability = state.capability
        check(capability == BENCHMARK && view.capability == BENCHMARK && capability.foreground)
        val fact = requireNotNull(authorized(id, state))
        check(state.status == READY && view.status == READY && view.benchmark != null &&
            fact.revision == view.fact.revision && state.getString("token") == view.token &&
            state.str("artifact") != null && state.str("artifact") == view.artifact &&
            System.currentTimeMillis() >= state.getLong("due"))
        val before = BenchmarkGoals.result(state).state
        BenchmarkGoals.update(state, action, value)
        if (BenchmarkGoals.result(state).state != before) {
            check(actionSession == session && goalsEnabled() && authorized(id, state) != null)
            putGoal(id, state, "manual")
            changed = true
        }
    }
    if (changed) updates.update { it + 1 }
}

/** Only MemoryJobService calls this. One transaction leaves each occurrence pending or published. */
internal fun MemoryStore.prepareGoals() {
    if (!goalsEnabled()) return
    val session = actionSession ?: return
    var changed = false
    var published = 0
    transaction {
        if (actionSession != session || !goalsEnabled()) return@transaction
        val states = goalIds().mapNotNull { id -> goal(id)?.let { id to it } }
        val done = completedSubjects()
        done += states.mapNotNull { (_, state) -> state.takeIf { it.has("completedAt") }?.str("subject") }
        val now = System.currentTimeMillis()
        val due = states.filter { (id, state) ->
            if (state.capability == COURSE) return@filter state.status in setOf(PENDING, READY) &&
                (goalSource(id, state) == null || state.courseDue(this@prepareGoals, now))
            state.status == PENDING && state.getLong("due") <= now ||
                state.status == READY && (state.capability != BENCHMARK && state.getLong("expires") <= now ||
                    now < state.getLong("due") || state.earlyCheckIn(now)) ||
                state.status in setOf(PENDING, READY) && state.capability.area == MemoryArea.HEALTH &&
                    HealthGoals.ended(state, now) ||
                state.status in setOf(PENDING, READY) && state.capability.dated && DatedGoals.ended(state, now)
        }
        // Unchanged wakes do not load a lesson pack or produce a new artifact.
        val reserved = states.filter { it.second.status == READY }.mapNotNullTo(mutableSetOf()) { it.second.str("subject") }
        due.sortedWith(compareByDescending<Pair<String, JSONObject>> { it.second.capability == VISIT }
            .thenBy { pair -> pair.second.takeIf { it.capability == VISIT }?.str("day").orEmpty() }
            .thenBy { pair -> pair.second.takeIf { it.capability.dated }?.str("day") ?: "9999" }
            .thenByDescending {
                it.second.optInt("cursor") > 0 || it.second.status == READY && it.second.capability == SLEEP
            }.thenByDescending { it.second.optBoolean("review") }
            .thenByDescending { it.second.getLong("due") }).take(4).forEach { (id, state) ->
            val fact = authorized(id, state)?.takeIf { state.sourceCurrent(this@prepareGoals) }
            changed = true
            if (refresh(app, id, state, fact, done)) return@forEach
            val capability = state.capability
            val checkIn = state.status == READY && state.awaitsFollowUp() && state.getLong("expires") <= now
            if (state.status != PENDING && !checkIn || fact == null) return@forEach
            check(session == actionSession && goalsEnabled() && capability.local && capability.background && !capability.cloud)
            if (capability.dated) {
                state.move(READY).put("artifact", keys.bucket("artifact:$id"))
                val prepared = runCatching {
                    DatedGoals.prepare(state, app, fact.text)
                    DatedGoals.result(state)
                }.isSuccess
                if (prepared) {
                    check(authorized(id, state) != null && session == actionSession && goalsEnabled())
                    check(System.currentTimeMillis() in state.getLong("due") until state.getLong("expires"))
                    published++
                } else state.move(BLOCKED)
                putGoal(id, state, if (prepared) "ready" else "unavailable")
                return@forEach
            }
            if (capability.area == MemoryArea.HEALTH) {
                val file = if (state.has("documentId")) requireNotNull(HealthGoals.source(this, state)) else null
                if (!checkIn) state.move(READY)
                    .put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                HealthGoals.prepare(state, app, now, file)
                check(authorized(id, state) != null && session == actionSession && goalsEnabled())
                val publishAt = System.currentTimeMillis()
                check(publishAt >= state.getLong("due") && publishAt < state.getLong("expires") && !state.earlyCheckIn(publishAt))
                putGoal(id, state, if (state.optBoolean("followUp")) "follow-up" else "ready")
                published++
                return@forEach
            }
            if (capability == BENCHMARK) {
                val prepared = runCatching {
                    BenchmarkGoals.prepare(state, app, fact.text)
                    BenchmarkGoals.result(state)
                }.isSuccess
                if (prepared) {
                    check(authorized(id, state) != null && session == actionSession && goalsEnabled())
                    check(System.currentTimeMillis() in state.getLong("due")..state.getLong("due") + LEASE)
                    state.move(READY).put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                    published++
                } else state.move(BLOCKED)
                putGoal(id, state, if (prepared) "ready" else "unavailable")
                return@forEach
            }
            if (capability == COURSE) {
                if (!CoursePractice.finished(this@prepareGoals, state)) return@forEach
                state.move(READY).put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                    .put("due", now).put("expires", now + LEASE).put("cursor", 0).put("answer", 0)
                val before = state.keys().asSequence().toSet()
                val prepared = runCatching {
                    CoursePractice.prepare(this@prepareGoals, state) && CoursePractice.read(state) != null
                }.getOrDefault(false)
                // Record what preparation added, so that a withdrawal can remove it.
                state.put("practiceKeys", JSONArray((state.keys().asSequence().toSet() - before).toList()))
                if (prepared) {
                    check(authorized(id, state) != null && state.sourceCurrent(this@prepareGoals) &&
                        session == actionSession && goalsEnabled())
                    published++
                } else state.move(BLOCKED)
                putGoal(id, state, if (prepared) "ready" else "unavailable")
                return@forEach
            }
            check(capability == LESSON)
            val lesson = if (state.has("subject")) state.lesson(app)
                else runCatching { chooseGoalLesson(app, fact.text, done) }.getOrNull()
            if (lesson == null) state.move(BLOCKED)
            else if ((!state.optBoolean("review") && lesson.subject in completedSubjects()) ||
                !reserved.add(lesson.subject)) state.move(DISMISSED)
            else {
                check(authorized(id, state) != null && session == actionSession && goalsEnabled())
                check(System.currentTimeMillis() in state.getLong("due")..now + LEASE)
                state.move(READY).put("subject", lesson.subject).put("language", lesson.language)
                    .put("hash", lesson.hash).put("expires", now + LEASE)
                    .put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                published++
            }
            putGoal(id, state, when (state.status) { READY -> "ready"; BLOCKED -> "unavailable"; else -> "redundant" })
        }
    }
    val count = if (published > 0) "goalActionable" else "goalUnchanged"
    preferences.edit { putLong(count, preferences.getLong(count, 0) + 1) }
    if (changed) updates.update { it + 1 }
}

internal fun MemoryStore.nextGoalDelay(): Long? = if (!goalsEnabled()) null else read {
    goalIds().mapNotNull { id ->
        goal(id)?.let {
            when (it.status) {
                // A stale course link gets one wake, so that the job can withdraw it.
                PENDING -> if (it.capability != COURSE) it.getLong("due")
                    else if (goalSource(id, it) == null || !it.sourceCurrent(this@nextGoalDelay)) 0L
                    else if (!CoursePractice.finished(this@nextGoalDelay, it)) null
                    else minOf(it.getLong("due"), System.currentTimeMillis() + SOON)
                READY -> if (it.capability == BENCHMARK) null
                    else if (it.capability == COURSE && (goalSource(id, it) == null || !it.sourceCurrent(this@nextGoalDelay))) 0L
                    else it.getLong("expires")
                else -> null
            }
        }
    }.minOrNull()
}?.let { (it - System.currentTimeMillis()).coerceAtLeast(1_000) }
