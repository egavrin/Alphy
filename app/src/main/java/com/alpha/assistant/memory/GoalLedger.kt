package com.alpha.assistant.memory

import android.content.ContentValues
import android.content.Context
import androidx.core.content.edit
import com.alpha.assistant.memory.GoalAction.*
import com.alpha.assistant.memory.GoalStatus.*
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.Subject
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject

internal enum class GoalStatus { PENDING, READY, PAUSED, BLOCKED, DONE, STOPPED, DISMISSED, FAILED }
internal enum class GoalAction { PAUSE, RESUME, STOP, EDIT, DISMISS, LESS, ANSWER, NEXT }

internal data class GoalView(
    val fact: MemoryFact, val token: String, val status: GoalStatus, val artifact: String?, val lesson: GoalLessonPlan?,
    val cursor: Int, val feedback: String?, val correct: Boolean, val review: Boolean, val completedAt: Long?,
    val due: Long, val less: Boolean,
) {
    override fun toString() = "GoalView($status)"
}

/** Only a trusted local action can create a grant. No generated action can select a capability. */
internal enum class GoalCapability(
    val area: MemoryArea, val input: String, val output: String,
    val local: Boolean = true, val cloud: Boolean = false,
    val foreground: Boolean = true, val background: Boolean = true,
    val approval: String = "EXPLICIT_GOAL",
) {
    LESSON(MemoryArea.LEARNING, "GOAL_AND_BUNDLED_PACK", "LESSON_AND_PROGRESS"),
}

private const val POLICY = "owner-local-v1"
private val capability = GoalCapability.LESSON
private val enableLock = Any()
private const val SOON = 12_000L
private val LEASE = 7 * MemoryAgenda.DAY
private val openStatuses = setOf(PENDING, READY, PAUSED, BLOCKED, FAILED)
private val browse = MemoryAccess(SELF, setOf(capability.area))
private val followUp = browse.copy(purpose = LocalPurpose.FOLLOW_UP)
private val updates = MutableStateFlow(0L)
internal val goalUpdates: StateFlow<Long> = updates.asStateFlow()

/** Only these facts can grant work. A ledger row from saveGoal is also necessary. */
private fun MemoryFact.granted(): Boolean = followUp.permits(this) &&
    details.type == RecordType.GOAL && details.privateHistory && details.origin == Origin.STATEMENT &&
    details.disclosure == Disclosure.LOCAL_ONLY && details.validAt(System.currentTimeMillis()) &&
    source == MemorySource.EXPLICIT_SAVE_COMMAND && attachment == null

private fun VaultSession.authorized(id: String, state: JSONObject): MemoryFact? =
    scopedFact(id, followUp, state.getLong("revision"))?.takeIf { it.granted() }

private val JSONObject.status get() = GoalStatus.valueOf(getString("status"))
private fun JSONObject.str(name: String): String? = if (has(name)) getString(name) else null
private fun JSONObject.move(status: GoalStatus): JSONObject {
    if (status in setOf(PENDING, DONE) && has("completedArtifact")) put("artifact", getString("completedArtifact"))
    else remove("artifact")
    remove("expires")
    return put("status", status.name)
}
private fun JSONObject.lesson(context: Context) = str("subject")?.let {
    runCatching { loadGoalLesson(context, it, getString("language"), getString("hash")) }.getOrNull()
}
private fun reviewDelay(less: Boolean) = MemoryAgenda.DAY * if (less) 7 else 3
private fun freshGoal(id: String, revision: Long, now: Long, less: Boolean) = JSONObject()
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
        check(it.getString("source") == id && it.getString("owner") == SELF && it.getString("policy") == POLICY &&
            it.getString("capability") == capability.name && it.getString("domain") == capability.area.name &&
            it.getString("read") == capability.input && it.getString("write") == capability.output &&
            it.getString("delivery") == "IN_APP" && it.getString("approval") == capability.approval)
    }
}

/** Taps change the cursor, never the consent or preparation receipt. */
private fun JSONObject.record(event: String) {
    val receipts = optJSONArray("receipts") ?: JSONArray()
    while (receipts.length() >= 12) receipts.remove(0)
    val receipt = JSONObject().put("event", event).put("at", System.currentTimeMillis())
    for (field in listOf("occurrence", "trigger", "due", "source", "revision", "policy", "owner",
        "capability", "consentedAt", "approval", "status", "artifact", "hash", "completedAt")) {
        if (has(field)) receipt.put(field, get(field))
    }
    put("receipts", receipts.put(receipt))
}

private fun VaultSession.putGoal(id: String, state: JSONObject, event: String) {
    if (event != ANSWER.name && event != NEXT.name) state.record(event)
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
    val next = when {
        status !in setOf(PENDING, READY, PAUSED, FAILED, DONE) -> return false
        fact == null || fact.revision != state.getLong("revision") -> BLOCKED
        status != PENDING && status != READY -> return false
        state.targetFinished(stars) -> DISMISSED
        status == PENDING && now > state.getLong("due") + LEASE -> if (state.has("completedAt")) DONE else STOPPED
        status != READY -> return false
        now >= state.getLong("expires") -> if (state.has("completedAt")) DONE else STOPPED
        state.lesson(context) == null -> BLOCKED
        else -> return false
    }
    putGoal(id, state.move(next), "invalidated")
    return true
}

private fun JSONObject.view(context: Context, fact: MemoryFact, current: Boolean): GoalView {
    val ready = status == READY
    // A completed lesson stays readable while the approved revision is current.
    val kept = current && has("completedAt") && (status == PENDING || status == DONE)
    val lesson = if (ready || kept) lesson(context) else null
    val cursor = optInt("cursor")
    val answer = if (ready) optInt("answer") else 0
    val step = lesson?.steps?.getOrNull(cursor)
    val feedback = when (answer) { 1 -> step?.hint; 2 -> step?.explanation; else -> null }
    return GoalView(fact, getString("token"), status, str("artifact"), lesson, cursor, feedback, answer == 2,
        optBoolean("review"), str("completedAt")?.toLong(), getLong("due"), optBoolean("less"))
}

private fun MemoryStore.goalMap(): MyMap {
    val profile = if (name == "alpha-memory.db") "alpha.db" else name.removeSuffix("-memory.db")
    return MyMap(File(app.filesDir, "$profile-my-map"))
}

private fun MemoryStore.completedSubjects() = goalMap().stars().mapTo(mutableSetOf()) { it.id }

internal fun MemoryStore.goalsEnabled(): Boolean = actionSession != null && preferences.getBoolean("goals", false)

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

internal fun MemoryStore.saveGoal(text: String) {
    val session = requireNotNull(actionSession)
    val words = text.trim()
    require(words.isNotEmpty() && words.length <= 500)
    transaction {
        check(actionSession == session && goalsEnabled())
        val open = goalIds().mapNotNull { id -> goal(id)?.takeIf { it.status in openStatuses } }
        if (open.none { authorized(it.getString("source"), it)?.text == words }) {
            require(open.size < 16)
            val now = System.currentTimeMillis()
            val details = MemoryDetails(area = MemoryArea.LEARNING, type = RecordType.GOAL, origin = Origin.STATEMENT,
                disclosure = Disclosure.LOCAL_ONLY, confirmed = true, privateHistory = true)
            val fact = write(MemoryFact(UUID.randomUUID().toString(), words, MemorySource.EXPLICIT_SAVE_COMMAND, 1L,
                now, details.kind, details = details), true)
            keepOnDevice(fact)
            putGoal(fact.id, freshGoal(fact.id, fact.revision, now, false), "granted")
        }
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
            val fact = scopedFact(id, browse) ?: return@mapNotNull null
            val current = fact.takeIf { it.granted() && it.revision == state.getLong("revision") }
            if (refresh(app, id, state, current, stars)) changed = true
            if (state.has("completedAt") && current != null) finished.add(state.getString("subject"))
            state.view(app, fact, current != null)
        }
    }
    if (session != actionSession || !goalsEnabled()) return emptyList()
    finished.forEach { id ->
        runCatching { goalMap().star(Subject(id, id.substringBeforeLast('.'), id, "", null, emptyList(), true, null)) }
    }
    if (changed) {
        updates.update { it + 1 }
        MemoryJobs.planGoals(this)
    }
    return views.sortedWith(compareBy<GoalView> { it.status != READY }.thenBy { it.status !in openStatuses }
        .thenByDescending { it.fact.savedAt })
}

internal fun MemoryStore.changeGoal(view: GoalView, action: GoalAction, value: String = "") {
    val session = requireNotNull(actionSession)
    val id = view.fact.id
    transaction {
        check(actionSession == session)
        val state = requireNotNull(goal(id))
        val fact = requireNotNull(scopedFact(id, browse, view.fact.revision))
        check(state.getString("token") == view.token && state.str("artifact") == view.artifact &&
            fact.revision == view.fact.revision)
        check(goalsEnabled())
        val live = fact.granted()
        val status = state.status
        val now = System.currentTimeMillis()
        if (action == RESUME || action == ANSWER || action == NEXT) {
            check(capability.foreground && live && fact.revision == state.getLong("revision"))
            check(!state.targetFinished(completedSubjects()))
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
                if (state.has("completedAt")) state.put("due", state.getLong("completedAt") + reviewDelay(less))
            }
            RESUME -> {
                check(status != PENDING && status != READY && status != DONE)
                state.put("consentedAt", now)
                val review = state.optBoolean("review")
                if (!review && state.lesson(app) == null) {
                    state.remove("subject")
                    state.put("cursor", 0).put("answer", 0)
                }
                state.move(PENDING).put("due", if (review) maxOf(state.getLong("due"), now + SOON) else now + SOON)
            }
            EDIT -> {
                val words = value.trim()
                require(words.isNotEmpty() && words.length <= 500)
                check(live)
                val edited = write(fact.copy(text = words, revision = Math.incrementExact(fact.revision),
                    details = fact.details.copy(editedAt = now)), false)
                keepOnDevice(edited)
                next = freshGoal(id, edited.revision, now, state.optBoolean("less"))
                    .put("receipts", state.optJSONArray("receipts"))
            }
            ANSWER, NEXT -> {
                check(status == READY && now < state.getLong("expires"))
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
                    if (cursor == lesson.steps.lastIndex) {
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
        putGoal(id, next, event)
    }
    updates.update { it + 1 }
    goalViews() // Reconciles the public star before the caller reads progress.
    MemoryJobs.planGoals(this)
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
        done += states.filter { it.second.has("completedAt") }.map { it.second.getString("subject") }
        val now = System.currentTimeMillis()
        val due = states.filter { (_, state) ->
            state.status == PENDING && state.getLong("due") <= now ||
                state.status == READY && state.getLong("expires") <= now
        }
        // Unchanged wakes do not fetch goal text, load a pack or produce a new artifact.
        val reserved = states.filter { it.second.status == READY }.mapNotNullTo(mutableSetOf()) { it.second.str("subject") }
        due.sortedWith(compareByDescending<Pair<String, JSONObject>> {
            it.second.optInt("cursor") > 0 || it.second.optBoolean("review")
        }.thenByDescending { it.second.getLong("due") }).take(4).forEach { (id, state) ->
            val fact = authorized(id, state)
            changed = true
            if (refresh(app, id, state, fact, done)) return@forEach
            if (state.status != PENDING || fact == null) return@forEach
            check(session == actionSession && goalsEnabled() && capability.local && capability.background && !capability.cloud)
            val lesson = if (state.has("subject")) state.lesson(app)
                else runCatching { chooseGoalLesson(app, fact.text, done) }.getOrNull()
            if (lesson == null) state.move(BLOCKED)
            else if ((!state.optBoolean("review") && lesson.subject in completedSubjects()) ||
                !reserved.add(lesson.subject)) state.move(DISMISSED)
            else {
                check(authorized(id, state) != null && session == actionSession && goalsEnabled())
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
            when (it.status) { PENDING -> it.getLong("due"); READY -> it.getLong("expires"); else -> null }
        }
    }.minOrNull()
}?.let { (it - System.currentTimeMillis()).coerceAtLeast(1_000) }
