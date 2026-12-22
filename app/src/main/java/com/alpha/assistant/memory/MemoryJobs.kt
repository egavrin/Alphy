package com.alpha.assistant.memory

import androidx.core.content.edit
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.alpha.assistant.MainActivity
import com.alpha.assistant.R
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal val MemoryStore.preferences get() =
    app.getSharedPreferences("private-settings-$name", Context.MODE_PRIVATE)

/** The foreground and Android job runner may race after a restart. Only one extractor owns the original. */
internal object MemoryJobs {
    const val OPEN_AGENDA = "com.alpha.assistant.OPEN_LOCAL_AGENDA"
    private const val OWNER_DATABASE = "alpha-memory.db"
    private const val OWNER_COURSES = "alpha-courses.db"
    private const val CHANNEL = "private-follow-up"
    private const val NOTICE = 7796
    private const val EXTRACT = 1
    private const val REMIND = 2
    private const val RECHECK = 3
    private const val GOALS = 4
    private const val NEXT_GOALS = 5
    private val reader = Mutex()
    private val planLock = Any()

    private fun scheduler(context: Context) =
        context.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-memory")

    private fun schedule(context: Context, id: Int, delay: Long) {
        val info = JobInfo.Builder(id, ComponentName(context, MemoryJobService::class.java))
            .setMinimumLatency(delay.coerceAtLeast(1_000)).setPersisted(true).build()
        check(scheduler(context).schedule(info) == JobScheduler.RESULT_SUCCESS)
    }

    /** The work item contains no URI, query, record ID or content. Pending state lives with the source. */
    fun recoverPending(store: MemoryStore) {
        if (store.name != OWNER_DATABASE) return
        if (scheduler(store.app).getPendingJob(EXTRACT) == null) schedule(store.app, EXTRACT, 30_000)
    }

    /** Two interchangeable slots let the running job persist its successor before jobFinished.
     * They share one due queue. There is no periodic work and neither slot carries user data. */
    fun planGoals(store: MemoryStore, running: Int? = null) {
        if (store.name != OWNER_DATABASE) return
        synchronized(planLock) {
            val next = if (running == GOALS) NEXT_GOALS else GOALS
            val delay = store.nextGoalDelay()
            if (delay != null) schedule(store.app, next, delay)
            for (slot in listOf(GOALS, NEXT_GOALS)) {
                if (slot != running && (delay == null || slot != next)) scheduler(store.app).cancel(slot)
            }
        }
        // Each change of the goals, the stop switch and each start of the app come here.
        AgentJobs.plan(store)
    }

    /** Arms the goal slot before a course commit, so that process death cannot lose the wake.
     * The lock stops [planGoals] from cancelling the slot before the commit. The commit runs once. */
    internal fun <T> withCourseSignal(context: Context, database: String, courseId: String, commit: () -> T): T {
        val possible = database == OWNER_COURSES && runCatching {
            context.getSharedPreferences("private-settings-$OWNER_DATABASE", Context.MODE_PRIVATE)
                .getBoolean("goals", false) && context.getDatabasePath(OWNER_DATABASE).exists()
        }.getOrDefault(false)
        if (!possible) return commit()
        return synchronized(planLock) {
            runCatching {
                MemoryStore(context).use { store ->
                    // The shorter delay keeps earlier due work on time.
                    if (store.courseGoalActive(courseId))
                        schedule(context, GOALS, minOf(12_000L, store.nextGoalDelay() ?: 12_000L))
                }
            }
            commit()
        }
    }

    /** Lock order is that of [execute]: plan, store, transaction. [change] calls `arm` last, before its commit.
     * A failed arm stops the commit. The short wake covers process death before [planGoals]. */
    internal fun <T> withGoalCommit(store: MemoryStore, change: VaultSession.(arm: () -> Unit) -> T): T =
        synchronized(planLock) {
            store.transaction { change { if (store.name == OWNER_DATABASE) prearmGoals(store.app) } }
        }

    /** A free slot leaves pending and running work alone. With both in use, replace the later one. */
    private fun prearmGoals(context: Context) {
        val slots = listOf(GOALS, NEXT_GOALS).map { it to scheduler(context).getPendingJob(it) }
        val (slot, old) = slots.firstOrNull { it.second == null }
            ?: slots.maxBy { it.second?.minLatencyMillis ?: 0L }
        schedule(context, slot, minOf(12_000L, old?.minLatencyMillis ?: 12_000L))
    }

    suspend fun process(store: MemoryStore, fact: MemoryFact) = reader.withLock {
        withContext(Dispatchers.IO) {
            store.current(fact)
            store.processSource(fact, store.preferences.getBoolean("grouping", false))
        }
    }

    private suspend fun retryPending(store: MemoryStore) {
        for (space in store.spaces()) {
            val pending = store.records(MemoryAccess(space.id, space.areas)).filter { it.details.processing == Processing.PENDING }
            for (record in pending) {
                try { process(store, record) } catch (_: MemoryStoreException) {
                    // The owner changed, stopped or deleted the source before the job started.
                }
            }
        }
    }

    /** Reconcile only the next eligible reminder. There is no timer when no commitment needs attention. */
    fun reschedule(store: MemoryStore) {
        if (store.name != OWNER_DATABASE) return
        synchronized(planLock) {
            reconcile(store, deliver = false)
            // Startup also repairs an interruption between a committed edit and scheduling.
            if (store.goalsEnabled()) planGoals(store)
        }
    }

    fun clockChanged(context: Context) {
        if (!context.getDatabasePath(OWNER_DATABASE).exists()) return
        val prefs = context.getSharedPreferences("private-settings-$OWNER_DATABASE", Context.MODE_PRIVATE)
        if (prefs.getBoolean("goals", false)) runCatching { schedule(context, GOALS, 0) }
        if (!prefs.getBoolean("reminders", false)) return
        runCatching { schedule(context, RECHECK, 0) }
    }

    internal suspend fun execute(context: Context, id: Int, finalAttempt: Boolean = false) = withContext(Dispatchers.IO) {
        if (!context.getDatabasePath(OWNER_DATABASE).exists()) return@withContext
        MemoryStore(context).use { store ->
            if (id == EXTRACT) retryPending(store)
            else if (id == GOALS || id == NEXT_GOALS) {
                ensureActive()
                synchronized(planLock) {
                    store.prepareGoals(finalAttempt) { isActive }
                    planGoals(store, running = id)
                }
            }
            else {
                ensureActive()
                synchronized(planLock) { reconcile(store, deliver = id == REMIND) }
            }
        }
    }

    private fun reconcile(store: MemoryStore, deliver: Boolean) {
        val context = store.app
        val prefs = store.preferences
        val manager = context.getSystemService(NotificationManager::class.java)
        val scheduler = scheduler(context)
        fun enabled() = prefs.getBoolean("reminders", false) &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE
        if (!enabled()) {
            scheduler.cancel(REMIND)
            manager.cancel(NOTICE)
            return
        }
        val zone = ZoneId.systemDefault()
        val now = System.currentTimeMillis()
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val key = today.toEpochDay()
        val spent = if (prefs.getLong("date", -1) == key) prefs.getInt("count", 0) else 0
        val tomorrow = today.plusDays(1).atTime(8, 0).atZone(zone).toInstant().toEpochMilli()
        // The lock spans the final policy check and notification. A correction cannot race old evidence into a notice.
        val next = store.transaction {
            val pending = records(MemoryAccess(purpose = LocalPurpose.REMINDER))
                .filter { it.details.commitment?.progress == Progress.OPEN && it.details.validAt(now) }
            // The occurrence survives a title correction. A new due time or snooze is a new occurrence.
            fun token(fact: MemoryFact): String {
                val agreement = requireNotNull(fact.details.commitment)
                return keys.bucket("reminder:${fact.id}:${agreement.dueAt}:${agreement.nextCheck}")
            }
            val current = pending.associateBy(::token)
            val sent = prefs.getStringSet("seen", emptySet()).orEmpty().intersect(current.keys).toMutableSet()
            if (prefs.getString("posted", null) !in current.keys) manager.cancel(NOTICE)
            val unsent = current.filterKeys { it !in sent }.values.toList()
            var remaining = MemoryAgenda.MAX_PER_DAY - spent
            val due = if (deliver && remaining > 0) MemoryAgenda.due(unsent, now, zone).take(remaining) else emptyList()
            if (due.isNotEmpty() && enabled()) {
                val tokens = due.map(::token)
                sent.addAll(tokens)
                // Reserve the budget durably first. Process death can suppress a notice, never duplicate one.
                if (prefs.edit().putStringSet("seen", sent).putString("posted", tokens.first())
                        .putLong("date", key).putInt("count", spent + due.size).commit() && enabled()) {
                    post(context, manager)
                }
                remaining -= due.size
            } else if (sent != prefs.getStringSet("seen", emptySet())) {
                prefs.edit { putStringSet("seen", sent) }
            }
            MemoryAgenda.next(unsent - due.toSet(), now, zone)?.let {
                if (remaining <= 0) maxOf(it, tomorrow) else it
            }
        }
        if (next != null && enabled()) schedule(context, REMIND, next - now)
        else if (!deliver) scheduler.cancel(REMIND)
    }

    private fun post(context: Context, manager: NotificationManager) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.vault_reminders),
            NotificationManager.IMPORTANCE_DEFAULT).apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        val open = PendingIntent.getActivity(context, NOTICE, Intent(context, MainActivity::class.java).setAction(OPEN_AGENDA),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify(NOTICE, Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_alpha).setVisibility(Notification.VISIBILITY_SECRET)
            .setContentTitle(context.getString(R.string.app_name)).setContentText(context.getString(R.string.vault_notice))
            .setAutoCancel(true).setLocalOnly(true).setContentIntent(open).build())
    }
}

open class MemoryJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = mutableMapOf<Int, Job>()

    /** [last]: earlier retries of this slot make this run the last one. */
    internal open suspend fun execute(slot: Int, last: Boolean) = MemoryJobs.execute(applicationContext, slot, last)

    /** Persist the retry budget across service restarts. A new explicit save can always schedule fresh work. */
    private fun retry(params: JobParameters, success: Boolean = false): Boolean {
        val prefs = getSharedPreferences("private-job-retries", Context.MODE_PRIVATE)
        val key = params.jobId.toString()
        if (success || params.stopReason == JobParameters.STOP_REASON_CANCELLED_BY_APP ||
            params.stopReason == JobParameters.STOP_REASON_USER) {
            prefs.edit { remove(key) }
            return false
        }
        val count = prefs.getInt(key, 0) + 1
        if (count >= 3) {
            prefs.edit { remove(key) }
            return false
        }
        prefs.edit { putInt(key, count) }
        return true
    }

    override fun onStartJob(params: JobParameters): Boolean {
        // Two earlier retries of this slot make this run the last one.
        val last = getSharedPreferences("private-job-retries", Context.MODE_PRIVATE).getInt(params.jobId.toString(), 0) >= 2
        active[params.jobId] = scope.launch {
            var needsRetry = false
            try {
                execute(params.jobId, last)
                retry(params, success = true)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                needsRetry = retry(params)
            } finally {
                if (active[params.jobId] === coroutineContext[Job]) {
                    active.remove(params.jobId)
                    jobFinished(params, needsRetry)
                }
            }
        }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        active.remove(params.jobId)?.cancel()
        return retry(params)
    }

    override fun onDestroy() { scope.cancel(); super.onDestroy() }
}
