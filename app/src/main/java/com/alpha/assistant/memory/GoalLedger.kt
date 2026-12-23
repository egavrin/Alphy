package com.alpha.assistant.memory

import android.content.ContentValues
import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.alpha.assistant.memory.GoalAction.*
import com.alpha.assistant.memory.GoalCapability.*
import com.alpha.assistant.memory.GoalStatus.*
import com.alpha.assistant.store.MyMap
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal enum class GoalStatus { PENDING, READY, PAUSED, BLOCKED, DONE, STOPPED, DISMISSED, FAILED }
internal enum class GoalAction {
    PAUSE, RESUME, STOP, EDIT, DISMISS, LESS, ANSWER, NEXT, LOG, FINISH_PLAN,
    TASK_NOTE, TOGGLE_ITEM, ADD_ITEM, REMOVE_ITEM, RESOLVE, SNOOZE, UNSNOOZE,
}

internal enum class GoalUse { USED, SKIPPED }
/** An optional owner estimate. Only [rateGoal] writes it. */
internal data class GoalReport(val use: GoalUse, val minutes: Int?, val interrupted: Boolean, val steps: Int? = null) {
    override fun toString() = "GoalReport"
}

internal data class GoalView(
    val fact: MemoryFact, val token: String, val status: GoalStatus, val artifact: String?, val lesson: GoalLessonPlan?,
    val cursor: Int, val feedback: String?, val correct: Boolean, val review: Boolean, val completedAt: Long?,
    val due: Long, val less: Boolean, val capability: GoalCapability, val day: LocalDate?, val health: GoalHealth?,
    val benchmark: GoalBenchmark? = null,
    val course: CourseRef? = null, val mistakes: Int = 0, val courseTitle: String? = null,
    val task: GoalTask? = null,
    val report: GoalReport? = null, val preparedAt: Long? = null, val lastChanged: Long = fact.savedAt,
    val snoozedUntil: Long? = null,
    val selection: Set<WeekLink> = emptySet(), val week: GoalWeek? = null, val slot: LessonSlot? = null,
    val visitFile: VisitFileStatus = VisitFileStatus.NONE,
    val canResume: Boolean = false, val reconfirm: Boolean = false,
    /** The agreed date passed at this time. The goal and its result stay open. */
    val endsAt: Long? = null,
    /** The owner finished this lesson in another place. */
    val learned: Boolean = false,
    /** Another goal already has the only suitable lesson. */
    val duplicateLesson: Boolean = false,
) {
    val progress get() = lesson?.let { LessonProgress(it, cursor, feedback, correct, done = false) }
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
    WEEKLY(MemoryArea.ME, "SELECTED_GOAL_PROGRESS", "WEEKLY_REVIEW", LocalPurpose.VIEW,
        approval = "EXPLICIT_WEEKLY_REVIEW"),
}

private const val POLICY = "owner-local-v1"
private const val WINDOW_POLICY = "calendar-local-only-v1"
private val taskActions = setOf(TASK_NOTE, TOGGLE_ITEM, ADD_ITEM, REMOVE_ITEM, RESOLVE)
private val snoozeActions = setOf(SNOOZE, UNSNOOZE)
private val GoalCapability.dated get() = DatedGoals.supports(this)
private val enableLock = Any()
private const val SOON = 12_000L
private val LEASE = 7 * MemoryAgenda.DAY
private val openStatuses = setOf(PENDING, READY, PAUSED, BLOCKED, FAILED)
private val GoalCapability.browse get() = MemoryAccess(SELF, setOf(area))
private val GoalCapability.access get() = browse.copy(purpose = purpose)
private val fileAccess = MemoryAccess(areas = setOf(MemoryArea.HEALTH), purpose = LocalPurpose.VIEW)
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

/** Only an explicit grant or goal edit calls this. The identities stay in the sealed goal state. */
private fun VaultSession.bindGrant(id: String, state: JSONObject) {
    val fact = requireNotNull(goalSource(id, state))
    val file = if (state.has("documentId")) requireNotNull(HealthGoals.source(this, state)) else null
    state.put("stamp", requireNotNull(scopedStamp(id, state.capability.access, fact.revision)))
    if (file != null) state.put("documentStamp", requireNotNull(scopedStamp(file.id, fileAccess, file.revision)))
    listOfNotNull(fact.details.validUntil, file?.details?.validUntil).minOrNull()?.let { state.put("grantUntil", it) }
}

/** Checks identity only, for weekly evidence. It opens no linked content and grants no capability. */
private fun VaultSession.grantCurrent(id: String, state: JSONObject): Boolean {
    if (state.has("grantUntil") && System.currentTimeMillis() >= state.getLong("grantUntil")) return false
    if (!state.has("stamp") ||
        state.getString("stamp") != scopedStamp(id, state.capability.access, state.getLong("revision"))) return false
    return !state.has("documentId") || state.has("documentStamp") && state.getString("documentStamp") ==
        scopedStamp(state.getString("documentId"), fileAccess, state.getLong("documentRevision"))
}

/** Status and progress of the approved links only. Null: a link has no current authority. */
private fun VaultSession.weekEvidence(
    store: MemoryStore, week: String, links: Set<WeekLink>, consent: Boolean = false,
) = runCatching {
    require(links.size in 1..8 && links.distinctBy { it.id }.size == links.size)
    links.map { link ->
        val source = requireNotNull(goal(link.id))
        val status = source.status
        require(link.id != week && source.capability != WEEKLY && source.getLong("revision") == link.revision)
        require(status == PENDING || status == READY ||
            !consent && (status == DONE || status == BLOCKED || status == FAILED))
        require(grantCurrent(link.id, source) && source.sourceCurrent(store))
        WeekGoals.entry(link, source)
    }
}.getOrNull()
/** Links are followed only for an active review with its own live grant at the sealed revision. */
private fun VaultSession.weekOf(store: MemoryStore, id: String, state: JSONObject) =
    if (state.capability != WEEKLY || !state.inForce || goalSource(id, state) == null) null
    else weekEvidence(store, id, WeekGoals.selection(state))
private fun VaultSession.weekMatches(store: MemoryStore, id: String, state: JSONObject) =
    weekOf(store, id, state)?.let { WeekGoals.matches(state, it) } == true
private fun VaultSession.weekLinked(words: String, links: Set<WeekLink>, except: String) = goalIds().any { id ->
    id != except && goal(id)?.let {
        it.capability == WEEKLY && it.status in openStatuses && WeekGoals.selection(it) == links &&
            goalSource(id, it)?.text == words
    } == true
}
/** Changes weekly rows only. A changed, expired or unauthorized report loses its content. */
private fun VaultSession.withdrawWeeks(store: MemoryStore) = goalIds().count { id ->
    val state = goal(id)?.takeIf { it.capability == WEEKLY && it.inForce }
    state != null &&
        refresh(store.app, id, state, authorized(id, state), { emptySet() }, weekOf(store, id, state))
} > 0

private val JSONObject.status get() = GoalStatus.valueOf(getString("status"))
private val JSONObject.inForce get() = status == PENDING || status == READY
private val JSONObject.capability get() = GoalCapability.valueOf(getString("capability"))
private fun JSONObject.str(name: String): String? = if (has(name)) getString(name) else null
/** Only the explicit grant of a first lesson can use Calendar time. */
private val JSONObject.offerable get() = capability == LESSON && !optBoolean("review") && has("window") &&
    optString("windowPolicy") == WINDOW_POLICY
/** Verifies a prepared offer. It never makes or moves one. */
private fun JSONObject.offer(context: Context): LessonSlot? =
    if (offerable && status == READY && has("slot"))
        LessonCalendar.current(context, this, System.currentTimeMillis()) else null
private fun JSONObject.dropWindow(): Boolean {
    if (capability != LESSON || !has("window") && !has("slot")) return false
    LessonCalendar.clear(this)
    remove("windowPolicy")
    return true
}
private fun JSONObject.move(status: GoalStatus): JSONObject {
    if (status != READY) dropWindow()
    remove("duplicate")
    // A withdrawn week keeps only its links and baseline. Its next report is a new occurrence.
    if (status != READY && capability == WEEKLY && has("expires")) {
        WeekGoals.withdraw(this)
        put("occurrence", UUID.randomUUID().toString())
    }
    // A withdrawn practice keeps no course content and cannot return as obsolete evidence.
    if (status != READY && status != DONE && capability == COURSE) {
        val added = optJSONArray("practiceKeys") ?: JSONArray()
        (0 until added.length()).forEach { remove(added.getString(it)) }
        listOf("practiceKeys", "completedAt", "completedArtifact").forEach { remove(it) }
    }
    // A report and its time stay only with the same artifact.
    if (status !in setOf(PENDING, DONE) || str("artifact") == null || str("artifact") != str("completedArtifact")) {
        remove("preparedAt")
        remove("report")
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
/** A course goal has work after completion or after a source change. */
private fun JSONObject.courseDue(store: MemoryStore, now: Long) = when (status) {
    PENDING -> !sourceCurrent(store) || CoursePractice.finished(store, this)
    READY -> now < getLong("due") || !sourceCurrent(store)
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
private fun JSONObject.report() = optJSONObject("report")?.let {
    GoalReport(GoalUse.valueOf(it.getString("use")), it.str("minutes")?.toInt(), it.getBoolean("interrupted"),
        it.str("steps")?.toInt())
}
/** The publication time of this exact artifact. A completed lesson finds it again after a review. */
private fun JSONObject.preparedAt(): Long? = str("preparedAt")?.toLong() ?: str("artifact")?.let { artifact ->
    val receipts = optJSONArray("receipts") ?: return@let null
    (receipts.length() - 1 downTo 0).map { receipts.getJSONObject(it) }.firstOrNull {
        it.optString("event") in setOf("ready", "follow-up", "restored") && it.optString("artifact") == artifact &&
            it.optLong("revision") == getLong("revision") && it.optBoolean("followUp") == optBoolean("followUp")
    }?.getLong("at")
}
private fun JSONObject.endsAt(): Long? = when {
    capability.area == MemoryArea.HEALTH -> HealthGoals.endsAt(this)
    capability.dated -> DatedGoals.endsAt(this)
    else -> null
}
private fun JSONObject.ended(now: Long) = endsAt()?.let { now >= it } == true
/** Only a weekly report and a first sleep journal get new content at a set time. Each other result stays open. */
private fun JSONObject.renewsAt(now: Long): Long? =
    if (status == READY && (capability == WEEKLY || awaitsFollowUp()) && !ended(now)) getLong("expires") else null
private fun JSONObject.renews(now: Long) = renewsAt(now)?.let { now >= it } == true
/** A preparation that can still run for a current source. */
private fun VaultSession.stillDue(store: MemoryStore, id: String, state: JSONObject): Boolean {
    val now = System.currentTimeMillis()
    if (authorized(id, state) == null || !state.sourceCurrent(store) || state.ended(now)) return false
    return when (state.status) {
        PENDING -> when {
            state.capability == COURSE -> CoursePractice.finished(store, state)
            state.capability == WEEKLY -> state.getLong("due") <= now && weekOf(store, id, state) != null
            state.capability == LESSON && state.targetFinished(store::completedSubjects) -> false
            else -> state.getLong("due") <= now
        }
        READY -> state.renews(now) && (state.capability != WEEKLY || weekOf(store, id, state) != null)
        else -> false
    }
}
/** A prepared result that the owner can use now. Rating and snooze need it. */
private fun VaultSession.visibleResult(store: MemoryStore, id: String, state: JSONObject): Boolean {
    val now = System.currentTimeMillis()
    if (!state.has("artifact") || state.preparedAt() == null || authorized(id, state) == null ||
        !state.sourceCurrent(store)) return false
    return when (state.status) {
        DONE -> true
        PENDING -> state.has("completedAt")
        READY -> now >= state.getLong("due") && !state.renews(now) && !state.earlyCheckIn(now) &&
            (state.capability != LESSON || !state.targetFinished(store::completedSubjects)) &&
            (state.capability != WEEKLY || weekMatches(store, id, state))
        else -> false
    }
}
private fun reviewDelay(less: Boolean) = MemoryAgenda.DAY * if (less) 7 else 3
private fun JSONObject.wakeAt(now: Long) =
    if (status == PENDING) getLong("due") else renewsAt(now) ?: Long.MAX_VALUE
private fun freshGoal(id: String, capability: GoalCapability, revision: Long, now: Long, less: Boolean) = JSONObject()
    .put("policy", POLICY).put("owner", SELF).put("domain", capability.area.name)
    .put("capability", capability.name).put("read", capability.input).put("write", capability.output)
    .put("approval", capability.approval).put("trigger", "DUE").put("delivery", "IN_APP")
    .put("source", id).put("revision", revision).put("consentedAt", now).put("due", now + SOON)
    .put("status", PENDING.name).put("less", less).put("occurrence", UUID.randomUUID().toString())

/** A goal in the new ledger keeps its old row only for the old result. Only [previousResult] reads that row. */
private fun VaultSession.goalIds() = db.rawQuery(
    "SELECT id FROM memory_goals WHERE id NOT IN (SELECT id FROM memory_agent_goals)", null,
).use { rows ->
    buildList { while (rows.moveToNext()) add(rows.getString(0)) }
}

private fun VaultSession.goalBytes(id: String) =
    db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use {
        if (it.moveToFirst()) keys.open("goal:$id", it.getBlob(0)) else null
    }

private fun VaultSession.goal(id: String) = if (id in goalIds()) storedGoal(id) else null

/** Also reads the old row of a goal in the new ledger. */
private fun VaultSession.storedGoal(id: String) = goalBytes(id)?.let { bytes ->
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
        "courseId", "outlineRevision", "courseRevision", "windowPolicy")) {
        if (has(field)) receipt.put(field, get(field))
    }
    // A check-in is a separate occurrence on the same journal, even after a restart or clock change.
    if (capability == SLEEP && optBoolean("followUp")) {
        receipt.put("trigger", "FOLLOW_UP").put("occurrence", getString("occurrence") + ":follow-up")
    }
    if (event == "ready" || event == "follow-up") {
        put("preparedAt", receipt.getLong("at"))
        remove("report")
        remove("snoozedUntil")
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
    if (state.status != READY) state.remove("snoozedUntil")
    state.put("changedAt", System.currentTimeMillis())
    val data = state.put("token", UUID.randomUUID().toString()).toString().toByteArray()
    val row = ContentValues().apply {
        put("id", id)
        put("payload", keys.seal("goal:$id", data))
    }
    if (db.update("memory_goals", row, "id=?", arrayOf(id)) == 0) db.insertOrThrow("memory_goals", null, row)
    check(goalBytes(id).contentEquals(data)) { "The goal write failed verification." }
}

/** Reads the map only for an unfinished lesson that already names a subject. */
private fun JSONObject.targetFinished(stars: () -> Set<String>) =
    !has("completedAt") && str("subject")?.let { it in stars() } == true

private fun VaultSession.refresh(
    context: Context, id: String, state: JSONObject, fact: MemoryFact?, stars: () -> Set<String>, week: List<WeekEntry>?,
): Boolean {
    val status = state.status
    val now = System.currentTimeMillis()
    val next = when {
        status !in setOf(PENDING, READY, PAUSED, FAILED, DONE) -> return false
        fact == null || fact.revision != state.getLong("revision") -> BLOCKED
        state.capability == BENCHMARK && (status == READY || status == DONE) &&
            runCatching { BenchmarkGoals.result(state) }.isFailure -> BLOCKED
        state.capability.dated && (status == READY || status == DONE) &&
            runCatching { DatedGoals.result(state) }.isFailure -> BLOCKED
        status != PENDING && status != READY -> return false
        // A changed, early or expired report waits for its next boundary.
        state.capability == WEEKLY -> when {
            week == null -> BLOCKED
            status == READY && (now < state.getLong("due") || now >= state.getLong("expires") ||
                !WeekGoals.matches(state, week)) -> PENDING
            else -> return false
        }
        state.capability == LESSON && state.targetFinished(stars) -> {
            state.put("learned", true)
            BLOCKED
        }
        status == READY && now < state.getLong("due") -> PENDING
        status == READY && state.earlyCheckIn(now) -> {
            state.put("followUp", false).put("expires", HealthGoals.checkInAt(state))
            listOf("preparedAt", "report", "snoozedUntil").forEach { state.remove(it) }
            putGoal(id, state, "check-in-withheld")
            return true
        }
        status == READY && state.capability in setOf(LESSON, COURSE) && state.lesson(context) == null -> BLOCKED
        else -> return false
    }
    putGoal(id, state.move(next), "invalidated")
    return true
}

private fun JSONObject.view(context: Context, fact: MemoryFact, current: Boolean, file: MemoryFact?,
    courseTitle: String?, entries: List<WeekEntry>?, offer: LessonSlot?): GoalView {
    val ready = status == READY
    // A completed lesson stays readable while the approved revision is current.
    val kept = current && has("completedAt") && (status == PENDING || status == DONE)
    val lesson = if ((capability == LESSON || capability == COURSE && current) && (ready || kept))
        lesson(context) else null
    val progress = lesson?.let { progress(it, answered = ready) }
    val now = System.currentTimeMillis()
    val available = current && has("artifact") && (status == DONE || kept ||
        ready && now >= getLong("due") && !renews(now))
    return GoalView(fact, getString("token"), status, str("artifact"), lesson, optInt("cursor"), progress?.feedback, progress?.correct == true,
        optBoolean("review"), str("completedAt")?.toLong()?.takeIf { current }, getLong("due"), optBoolean("less"), capability,
        str("day")?.let(LocalDate::parse),
        if (ready && current && capability.area == MemoryArea.HEALTH) HealthGoals.result(this, file) else null,
        if (current && capability == BENCHMARK && (ready || status == DONE) &&
            System.currentTimeMillis() >= getLong("due")) BenchmarkGoals.result(this) else null,
        // A changed, missing or unreadable source exposes no link.
        course = if (courseTitle != null) courseRef() else null, mistakes = optInt("mistakes"), courseTitle = courseTitle,
        task = if (current && capability.dated && (ready || status == DONE)) DatedGoals.result(this) else null,
        report = if (available) report() else null, preparedAt = if (available) preparedAt() else null,
        lastChanged = maxOf(fact.savedAt, optLong("changedAt")),
        snoozedUntil = str("snoozedUntil")?.toLong()?.takeIf { available && ready && it > now },
        selection = if (capability == WEEKLY) WeekGoals.selection(this) else emptySet(),
        week = if (ready && available && entries != null) WeekGoals.result(this) else null,
        slot = offer.takeIf { available && lesson != null },
        visitFile = if (!has("documentId")) VisitFileStatus.NONE
            else if (file != null) VisitFileStatus.CURRENT else VisitFileStatus.UNAVAILABLE,
        // Uses only the state already read for this view. Each mutation repeats its authority checks.
        canResume = current && !ended(now) && when (status) {
            PAUSED, STOPPED, DISMISSED, FAILED -> true
            BLOCKED -> capability != WEEKLY && !optBoolean("learned")
            PENDING, READY, DONE -> false
        },
        // Edit goal can confirm the new words. Course and weekly reviews keep their own guidance.
        reconfirm = status == BLOCKED && fact.revision != getLong("revision") && fact.granted(capability) &&
            capability != COURSE && capability != WEEKLY && (capability != SLEEP || !ended(now)),
        endsAt = endsAt(), learned = optBoolean("learned"),
        duplicateLesson = status == BLOCKED && optBoolean("duplicate"))
}

internal fun MemoryStore.goalMap(): MyMap {
    val profile = if (name == "alpha-memory.db") "alpha.db" else name.removeSuffix("-memory.db")
    return MyMap(File(app.filesDir, "$profile-my-map"))
}

private fun MemoryStore.completedSubjects() = goalMap().stars().mapTo(mutableSetOf()) { it.id }

/** The switch "Goal assistance". It is on in a new profile, because the reader of the talk works to find the first goal. */
internal val SharedPreferences.goalsOn get() = getBoolean("goals", true)
internal fun MemoryStore.goalsEnabled(): Boolean = actionSession != null && preferences.goalsOn

/** The synchronous commit result is necessary here. The AndroidX edit extension discards it. */
@android.annotation.SuppressLint("UseKtx")
internal fun MemoryStore.setGoalsEnabled(enabled: Boolean) {
    val session = requireNotNull(actionSession)
    beforeStore(enableLock) {
        if (!enabled || !preferences.goalsOn) {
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
    course: CourseRef? = null, selection: Set<WeekLink> = emptySet(), window: LessonWindow? = null,
) {
    val session = requireNotNull(actionSession)
    val words = text.trim()
    require(words.isNotEmpty() && words.length <= 500)
    require((capability == VISIT || capability.dated) == (day != null) && (capability == VISIT || document == null))
    require((capability == COURSE) == (course != null))
    require(capability == WEEKLY || selection.isEmpty())
    require(window == null || capability == LESSON)
    MemoryJobs.withGoalCommit(this) { arm ->
        var granted = false
        check(actionSession == session && goalsEnabled())
        val now = System.currentTimeMillis()
        val file = document?.let { HealthGoals.capture(this@saveGoal, it) }
        if (course != null) require(CoursePractice.current(this@saveGoal, JSONObject().bind(course)))
        val entries = if (capability != WEEKLY) null
            else requireNotNull(weekEvidence(this@saveGoal, "", selection, true))
        val open = goalIds().mapNotNull { id ->
            goal(id)?.takeIf { it.status in openStatuses && !it.ended(now) }
        }
        if (course?.let { !courseLinked(it) } ?: open.none {
                it.capability == capability && (day == null || it.str("day") == day.toString()) &&
                    it.str("documentId") == file?.id && authorized(it.getString("source"), it)?.text == words &&
                    (capability != WEEKLY || WeekGoals.selection(it) == selection)
            }) {
            require(open.size < 16)
            val details = MemoryDetails(area = capability.area, type = RecordType.GOAL, origin = Origin.STATEMENT,
                disclosure = Disclosure.LOCAL_ONLY, confirmed = true, privateHistory = true)
            val fact = write(MemoryFact(UUID.randomUUID().toString(), words, MemorySource.EXPLICIT_SAVE_COMMAND, 1L,
                now, details.kind, details = details), true)
            keepOnDevice(fact)
            val state = freshGoal(fact.id, capability, fact.revision, now, false)
            if (course != null) state.bind(course)
            if (window != null) {
                LessonCalendar.attach(state, window)
                state.put("windowPolicy", WINDOW_POLICY)
            }
            if (entries != null) WeekGoals.setup(state, entries, now)
            if (capability.area == MemoryArea.HEALTH) {
                HealthGoals.setup(state, day, file, now)
                check(!HealthGoals.ended(state, now) && authorized(fact.id, state) != null)
            }
            if (capability.dated) {
                DatedGoals.setup(state, requireNotNull(day), now)
                check(!DatedGoals.ended(state, now) && authorized(fact.id, state) != null)
            }
            bindGrant(fact.id, state)
            putGoal(fact.id, state, "granted")
            granted = true
        }
        check(actionSession == session && goalsEnabled())
        if (granted) arm()
    }
    updates.update { it + 1 }
    MemoryJobs.planGoals(this)
}

/** The day of each goal that has one. It makes no plan and changes no goal. */
internal fun MemoryStore.goalDays(): Map<String, LocalDate> = transaction {
    val days = goalIds().mapNotNull { id ->
        goal(id)?.takeIf { it.capability == VISIT || it.capability.dated }?.str("day")?.let { id to LocalDate.parse(it) }
    }
    days.toMap() + agentGoalDays()
}

internal fun MemoryStore.goalViews(): List<GoalView> {
    if (!goalsEnabled()) return emptyList()
    val session = actionSession ?: return emptyList()
    var changed = false
    var stale = false
    val finished = mutableSetOf<String>()
    val views = transaction {
        if (actionSession != session || !goalsEnabled()) return@transaction emptyList()
        val stars = lazy { completedSubjects() }
        // Open each row once. Refresh source goals before projecting reviews that depend on them.
        val rows = goalIds().mapNotNull { id -> goal(id)?.let { id to it } }
        rows.sortedBy { it.second.capability == WEEKLY }.mapNotNull { (id, state) ->
            val original = goalSource(id, state)
            // A changed statement no longer authorizes a read of its linked file.
            val file = if (original != null) HealthGoals.source(this, state) else null
            val checkCourse = state.capability == COURSE && state.status in setOf(PENDING, READY, DONE, BLOCKED, FAILED)
            val courseTitle = if (checkCourse && original != null) CoursePractice.source(this@goalViews, state) else null
            val current = original?.takeIf {
                (!state.has("documentId") || file != null) && (!checkCourse || courseTitle != null)
            }
            val week = weekOf(this@goalViews, id, state)
            if (refresh(app, id, state, current, { stars.value }, week)) changed = true
            if (state.capability == LESSON && state.has("completedAt") && current != null)
                finished.add(state.getString("subject"))
            val fact = original ?: scopedFact(id, state.capability.browse) ?: return@mapNotNull null
            val offer = state.offer(app)
            // Without an offer, a ready lesson keeps no window. A revoked permission also ends a pending grant.
            if (offer == null && state.has("window") &&
                (state.status == READY || !LessonCalendar.allowed(app)) && state.dropWindow()) {
                putGoal(id, state, "manual")
                stale = true
            }
            state.view(app, fact, current != null, file, courseTitle, week, offer)
        }
    }
    if (session != actionSession || !goalsEnabled()) return emptyList()
    finished.forEach { id ->
        runCatching { goalMap().star(id, id.substringBeforeLast('.')) }
    }
    if (changed) {
        updates.update { it + 1 }
        MemoryJobs.planGoals(this)
    } else if (stale) updates.update { it + 1 }
    return views.sortedWith(compareBy<GoalView> { it.status != READY }.thenBy { it.status !in openStatuses }
        .thenBy { it.less }
        .thenBy { if (it.status == READY && it.capability == VISIT) it.day else LocalDate.MAX }
        .thenBy { if (it.status == READY && it.capability.dated) it.day else LocalDate.MAX }
        .thenByDescending { it.health?.followUp == true }
        .thenByDescending { it.status == READY && (it.cursor > 0 || it.feedback != null) }
        .thenByDescending { it.fact.savedAt })
}

/** The result that a goal had before it joined the new ledger. It is read only and starts no work. */
internal fun MemoryStore.previousResult(id: String): GoalView? = transaction {
    if (actionSession == null || id in goalIds()) return@transaction null
    val state = storedGoal(id) ?: return@transaction null
    val fact = read(id)
    if (fact == null || !state.has("artifact")) return@transaction null
    val file = HealthGoals.source(this, state)
    val course = if (state.capability == COURSE) CoursePractice.source(this@previousResult, state) else null
    // The owner can correct the words of the goal later. Only a lost file or course withdraws the old result.
    val current = (!state.has("documentId") || file != null) && (state.capability != COURSE || course != null)
    // No generator renews this row, so its content has no end.
    if (state.has("expires")) state.put("expires", Long.MAX_VALUE)
    state.view(app, fact, current, file, course, emptyList<WeekEntry>().takeIf { state.capability == WEEKLY }, null)
}

/** The identity of an old row that can still join the new ledger. */
internal fun VaultSession.oldGoalToken(id: String): String? = goal(id)?.getString("token")

internal fun goalsChanged() = updates.update { it + 1 }

/** Commits week withdrawals first. A tap on an older view then fails its token check. */
private fun MemoryStore.refreshWeeks() {
    if (!goalsEnabled() || !transaction { withdrawWeeks(this@refreshWeeks) }) return
    updates.update { it + 1 }
    MemoryJobs.planGoals(this)
}

internal fun MemoryStore.changeGoal(
    view: GoalView, action: GoalAction, value: String = "", day: LocalDate? = null, selection: Set<WeekLink>? = null,
    fileEdit: VisitFileEdit? = null,
) {
    require(fileEdit == null || action == EDIT && view.capability == VISIT)
    val session = requireNotNull(actionSession)
    val id = view.fact.id
    if (view.capability == WEEKLY) refreshWeeks()
    MemoryJobs.withGoalCommit(this) { arm ->
        check(actionSession == session)
        val state = requireNotNull(goal(id))
        val capability = state.capability
        val fact = requireNotNull(scopedFact(id, capability.browse, view.fact.revision))
        check(state.getString("token") == view.token && state.str("artifact") == view.artifact &&
            fact.revision == view.fact.revision && capability == view.capability)
        check(goalsEnabled())
        val health = capability.area == MemoryArea.HEALTH
        val allowed = fact.granted(capability)
        val file = if (allowed && health && fileEdit == null && fact.revision == state.getLong("revision"))
            HealthGoals.source(this, state) else null
        val readsCourse = capability == COURSE && action in setOf(RESUME, ANSWER, NEXT, EDIT, SNOOZE, UNSNOOZE)
        val live = allowed && (fileEdit != null || !state.has("documentId") || file != null) &&
            (!readsCourse || fact.revision == state.getLong("revision") && state.sourceCurrent(this@changeGoal))
        val status = state.status
        val now = System.currentTimeMillis()
        require(day == null || action == LOG || action == EDIT)
        require(selection == null || action == EDIT && capability == WEEKLY)
        if (action == RESUME || action == ANSWER || action == NEXT || action == LOG || action == FINISH_PLAN ||
            action in taskActions || action in snoozeActions) {
            check(capability.foreground && live && fact.revision == state.getLong("revision"))
            if (action != RESUME) check(now >= state.getLong("due") && !state.earlyCheckIn(now))
            // A result stays usable after its date. Only new local work needs a date that is still open.
            check(action != RESUME && action != LOG || !state.ended(now))
            check(capability != LESSON || !state.targetFinished({ completedSubjects() }))
        }
        var event = action.name
        var next = state
        val before = state.wakeAt(now)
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
                if (capability == WEEKLY) {
                    // An explicit resume makes a new baseline and no immediate report.
                    check(!weekLinked(fact.text, WeekGoals.selection(state), id))
                    WeekGoals.setup(state, requireNotNull(weekOf(this@changeGoal, id, state)), now)
                    state.put("occurrence", UUID.randomUUID().toString())
                }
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
            SNOOZE, UNSNOOZE -> {
                check(status == READY && view.status == READY && visibleResult(this@changeGoal, id, state))
                if (action == SNOOZE) {
                    check(state.optLong("snoozedUntil") <= now)
                    val until = state.optLong("expires").takeIf { it > now } ?: Long.MAX_VALUE
                    state.put("snoozedUntil", minOf(now + MemoryAgenda.DAY, until))
                } else {
                    check(state.has("snoozedUntil"))
                    state.remove("snoozedUntil")
                }
                // No receipt, so taps cannot remove publication evidence.
                event = "manual"
            }
            EDIT -> {
                val words = value.trim()
                require(words.isNotEmpty() && words.length <= 500)
                require((capability == VISIT || capability.dated) == (day != null))
                check(live && (status != DONE || capability !in setOf(BENCHMARK, COURSE) && !capability.dated))
                check(capability != COURSE || !courseLinked(state.courseRef(), id))
                check(!capability.dated ||
                    !datedLinked(capability, words, day.toString(), now, id))
                val linked = when (fileEdit) {
                    null -> file
                    is VisitFileEdit.Replace -> HealthGoals.capture(this@changeGoal, fileEdit.source)
                    VisitFileEdit.NoteOnly -> {
                        check(state.has("documentId") && !HealthGoals.isVisitTask(app, words))
                        null
                    }
                }
                val edited = write(fact.copy(text = words, revision = Math.incrementExact(fact.revision),
                    details = fact.details.copy(editedAt = now)), false)
                keepOnDevice(edited)
                next = freshGoal(id, capability, edited.revision, now, state.optBoolean("less"))
                    .put("receipts", state.optJSONArray("receipts"))
                if (capability == COURSE) next.bind(state.courseRef())
                if (capability == WEEKLY) {
                    val links = requireNotNull(selection)
                    check(!weekLinked(words, links, id))
                    WeekGoals.setup(next, requireNotNull(weekEvidence(this@changeGoal, id, links, true)), now)
                }
                if (health) {
                    HealthGoals.setup(next, day, linked, now, state)
                    check(!HealthGoals.ended(next, now) && authorized(id, next) != null)
                }
                if (capability.dated) {
                    DatedGoals.setup(next, requireNotNull(day), now, state)
                    check(!DatedGoals.ended(next, now) && authorized(id, next) != null)
                }
                bindGrant(id, next)
            }
            LOG -> {
                check(capability == SLEEP && status == READY && state.has("artifact"))
                check(state.awaitsFollowUp() || now < state.getLong("expires"))
                HealthGoals.log(state, requireNotNull(day), value, now)
            }
            ANSWER, NEXT -> {
                check((capability == LESSON || capability == COURSE) && status == READY)
                val step = state.progress(requireNotNull(state.lesson(app))).step(action, value)
                // A later review reads the same lesson from its first step.
                state.save(if (step.done) step.copy(cursor = 0, done = false) else step)
                if (step.done) {
                    if (capability == COURSE) {
                        // One practice only: keep its artifact, with no review and no public star.
                        state.put("completedAt", now).put("completedArtifact", state.getString("artifact"))
                            .put("status", DONE.name)
                        event = "completed"
                    } else {
                        val review = state.optBoolean("review")
                        state.dropWindow()
                        if (!review) state.put("completedAt", now).put("completedArtifact", state.getString("artifact"))
                        state.put("status", DONE.name).record(if (review) "reviewed" else "completed")
                        state.move(if (review) DONE else PENDING)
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
        if (action in taskActions) check(authorized(id, state) != null)
        if (action in snoozeActions) check(visibleResult(this@changeGoal, id, state))
        putGoal(id, next, event)
        // Only a new or earlier due check needs a wake.
        if (action == RESUME || action == EDIT || event == "review-planned" ||
            (action == LESS || action == LOG) && next.wakeAt(now) < before) arm()
    }
    updates.update { it + 1 }
    if (action in snoozeActions) return // A snooze creates no wake.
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
    if (changed) {
        updates.update { it + 1 }
        refreshWeeks()
    }
}

/** One optional report for the visible result. It writes no receipt and starts no work. */
internal fun MemoryStore.rateGoal(view: GoalView, report: GoalReport?) {
    val session = requireNotNull(actionSession)
    require(report == null ||
        (report.minutes == null || report.use == GoalUse.USED && report.minutes in 0..1440) &&
        (report.steps == null || report.use == GoalUse.USED && report.steps in 0..100))
    val id = view.fact.id
    var changed = false
    if (view.capability == WEEKLY) refreshWeeks()
    transaction {
        check(actionSession == session && goalsEnabled())
        val state = requireNotNull(goal(id))
        check(state.capability == view.capability && state.capability.foreground &&
            state.getString("token") == view.token && state.str("artifact") == view.artifact &&
            state.getLong("revision") == view.fact.revision && visibleResult(this@rateGoal, id, state))
        if (state.report() != report) {
            if (report == null) state.remove("report")
            else state.put("report", JSONObject().put("use", report.use.name).put("minutes", report.minutes)
                .put("interrupted", report.interrupted).put("steps", report.steps))
            check(actionSession == session && goalsEnabled() && visibleResult(this@rateGoal, id, state))
            putGoal(id, state, "manual")
            changed = true
        }
    }
    if (changed) updates.update { it + 1 }
}

/** Only MemoryJobService calls this. One transaction leaves each occurrence pending or published. */
internal fun MemoryStore.prepareGoals(finalAttempt: Boolean = false, active: () -> Boolean = { true }) {
    if (!goalsEnabled()) return
    val session = actionSession ?: return
    var changed = false
    var published = 0
    var attempted: Pair<String, String>? = null
    fun ensureEligible() {
        if (!active() || actionSession != session || !goalsEnabled()) throw CancellationException()
    }
    val batch: VaultSession.() -> Unit = {
        ensureEligible()
        val states = goalIds().mapNotNull { id -> goal(id)?.let { id to it } }
        val completed = states.mapNotNull { (_, state) -> state.takeIf { it.has("completedAt") }?.str("subject") }
        // The map is read only when a live lesson row asks for it.
        val done = lazy { completedSubjects().apply { addAll(completed) } }
        val now = System.currentTimeMillis()
        val due = states.filter { (id, state) ->
            if (state.capability == COURSE) return@filter state.status in setOf(PENDING, READY) &&
                (goalSource(id, state) == null || state.courseDue(this@prepareGoals, now))
            state.status == PENDING && state.getLong("due") <= now && !state.ended(now) ||
                state.status == READY && (state.renews(now) || now < state.getLong("due") || state.earlyCheckIn(now))
        }
        // Unchanged wakes do not load a lesson pack or produce a new artifact.
        val reserved = states.filter { it.second.status == READY }.mapNotNullTo(mutableSetOf()) { it.second.str("subject") }
        due.sortedWith(compareBy<Pair<String, JSONObject>> { it.second.capability == WEEKLY }
            .thenByDescending { it.second.capability == VISIT }
            .thenBy { pair -> pair.second.takeIf { it.capability == VISIT }?.str("day").orEmpty() }
            .thenBy { pair -> pair.second.takeIf { it.capability.dated }?.str("day") ?: "9999" }
            .thenByDescending {
                it.second.optInt("cursor") > 0 || it.second.status == READY && it.second.capability == SLEEP
            }.thenByDescending { it.second.optBoolean("review") }
            .thenByDescending { it.second.getLong("due") }).take(4).forEach { (id, state) ->
            attempted = null
            ensureEligible()
            val fact = authorized(id, state)?.takeIf { state.sourceCurrent(this@prepareGoals) }
            changed = true
            val week = weekOf(this@prepareGoals, id, state)
            // This expiry is also the next agreed check. Close and evaluate it in one wake.
            if (week != null && fact != null && state.renews(now)) {
                state.move(PENDING)
            }
            if (refresh(app, id, state, fact, { done.value }, week)) return@forEach
            val capability = state.capability
            val checkIn = state.awaitsFollowUp() && state.renews(now)
            if (state.status != PENDING && !checkIn || fact == null) return@forEach
            attempted = id to state.getString("token")
            check(session == actionSession && goalsEnabled() && capability.local && capability.background && !capability.cloud)
            if (capability == WEEKLY) {
                val entries = requireNotNull(week)
                // A missed window gets a new baseline, never a late report.
                val missed = now >= state.getLong("due") + LEASE
                state.move(READY).put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                val useful = !missed && WeekGoals.prepare(state, entries, now)
                if (missed) WeekGoals.setup(state, entries, now)
                if (useful) {
                    check(authorized(id, state) != null && weekMatches(this@prepareGoals, id, state))
                    check(System.currentTimeMillis() in state.getLong("due") until state.getLong("expires"))
                    check(session == actionSession && goalsEnabled())
                    published++
                } else {
                    state.move(PENDING).record("unchanged")
                    // The receipt closes this interval. The next check is a new occurrence.
                    state.put("occurrence", UUID.randomUUID().toString())
                }
                putGoal(id, state, if (useful) "ready" else "manual")
                return@forEach
            }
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
                    check(System.currentTimeMillis() >= state.getLong("due"))
                    state.move(READY).put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                    published++
                } else state.move(BLOCKED)
                putGoal(id, state, if (prepared) "ready" else "unavailable")
                return@forEach
            }
            if (capability == COURSE) {
                if (!CoursePractice.finished(this@prepareGoals, state)) return@forEach
                state.move(READY).put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                    .put("due", now).put("cursor", 0).put("answer", 0)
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
                else done.value.let { used -> runCatching { chooseGoalLesson(app, fact.text, used) }.getOrNull() }
            if (lesson == null) state.move(BLOCKED)
            else if (!state.optBoolean("review") && lesson.subject in completedSubjects())
                state.put("learned", true).move(BLOCKED)
            else if (!reserved.add(lesson.subject)) state.move(BLOCKED).put("duplicate", true)
            else {
                check(authorized(id, state) != null && session == actionSession && goalsEnabled())
                check(System.currentTimeMillis() >= state.getLong("due"))
                state.move(READY).put("subject", lesson.subject).put("language", lesson.language)
                    .put("hash", lesson.hash)
                    .put("artifact", keys.bucket("artifact:$id:${state.getString("occurrence")}"))
                // Calendar work is optional. The lesson publishes with or without an offer.
                if (state.offerable) LessonCalendar.prepare(app, state, System.currentTimeMillis())
                if (state.offer(app) == null) state.dropWindow()
                published++
            }
            putGoal(id, state, if (state.status == READY) "ready" else if (lesson == null) "unavailable" else "redundant")
        }
        attempted = null
        if (withdrawWeeks(this@prepareGoals)) changed = true
        // Every prepared row and receipt is still inside the transaction.
        ensureEligible()
    }
    try {
        transaction(batch)
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (error: Exception) {
        // The batch is rolled back. Only the failed row can change on the last attempt.
        val (id, token) = attempted?.takeIf { finalAttempt && active() } ?: throw error
        published = 0
        val recorded = transaction {
            if (actionSession != session || !goalsEnabled()) return@transaction false
            val state = goal(id)?.takeIf { it.getString("token") == token && stillDue(this@prepareGoals, id, it) }
                ?: return@transaction false
            state.move(FAILED)
            putGoal(id, state, "failed")
            ensureEligible()
            check(authorized(id, state) != null && state.sourceCurrent(this@prepareGoals))
            true
        }
        if (!recorded) throw error
        changed = true
    }
    val count = if (published > 0) "goalActionable" else "goalUnchanged"
    preferences.edit { putLong(count, preferences.getLong(count, 0) + 1) }
    if (changed) updates.update { it + 1 }
}

internal fun MemoryStore.nextGoalDelay(): Long? = if (!goalsEnabled()) null else read {
    val now = System.currentTimeMillis()
    goalIds().mapNotNull { id ->
        goal(id)?.takeIf { !it.ended(now) }?.let {
            when (it.status) {
                // A stale course link gets one wake, so that the job can withdraw it.
                PENDING -> if (it.capability == WEEKLY && weekOf(this@nextGoalDelay, id, it) == null) 0L
                    else if (it.capability != COURSE) it.getLong("due")
                    else if (goalSource(id, it) == null || !it.sourceCurrent(this@nextGoalDelay)) 0L
                    else if (!CoursePractice.finished(this@nextGoalDelay, it)) null
                    else minOf(it.getLong("due"), now + SOON)
                READY -> if (it.capability == WEEKLY && !weekMatches(this@nextGoalDelay, id, it)) 0L
                    else if (it.capability == COURSE && (goalSource(id, it) == null || !it.sourceCurrent(this@nextGoalDelay))) 0L
                    else it.renewsAt(now)
                else -> null
            }
        }
    }.minOrNull()
}?.let { (it - System.currentTimeMillis()).coerceAtLeast(1_000) }
