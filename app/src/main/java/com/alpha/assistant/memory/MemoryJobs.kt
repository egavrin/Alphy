package com.alpha.assistant.memory

import androidx.core.content.edit
import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.alpha.assistant.MainActivity
import com.alpha.assistant.R
import com.alpha.assistant.automations.AutomationRuntime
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
    /** Its extra [TOKEN] is opaque: [noticeTarget] knows what it opens. */
    const val OPEN_RESULT = "com.alpha.assistant.OPEN_RESULT"
    const val TOKEN = "token"
    private const val OWNER_DATABASE = "alpha-memory.db"
    private const val OWNER_COURSES = "alpha-courses.db"
    private const val CHANNEL = "private-follow-up"
    private const val NOTICE = 7796
    private const val EXTRACT = 1
    internal const val REMIND = 2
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
        store.beforeStore(planLock) {
            if (store.name != OWNER_DATABASE) return@beforeStore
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
                .goalsOn && context.getDatabasePath(OWNER_DATABASE).exists()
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
        store.beforeStore(planLock) {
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
        store.beforeStore(planLock) {
            if (store.name != OWNER_DATABASE) return@beforeStore
            reconcile(store, deliver = false)
            // Startup also repairs an interruption between a committed edit and scheduling.
            if (store.goalsEnabled()) planGoals(store)
        }
    }

    fun clockChanged(context: Context) {
        if (!context.getDatabasePath(OWNER_DATABASE).exists()) return
        val prefs = context.getSharedPreferences("private-settings-$OWNER_DATABASE", Context.MODE_PRIVATE)
        if (prefs.goalsOn) runCatching { schedule(context, GOALS, 0) }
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

    internal fun noticesAllowed(context: Context, channel: String = CHANNEL): Boolean {
        val manager = context.getSystemService(NotificationManager::class.java)
        return context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() && manager.getNotificationChannel(channel)?.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** An exact alarm delivers a reminder at its named time. Without the permission of Android, this alarm can be late, as a job can. */
    private fun setAlarm(context: Context, at: Long?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val wake = PendingIntent.getBroadcast(context, NOTICE, Intent(context, MemoryAlarmReceiver::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        when {
            at == null -> alarms.cancel(wake)
            AutomationRuntime.exactAllowed(context) -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
            else -> alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, wake)
        }
    }

    /** Posts the due items of [store] as one notice if [deliver] permits it. Then it plans the next one. */
    internal fun reconcile(store: MemoryStore, deliver: Boolean, now: Long = System.currentTimeMillis()) {
        val context = store.app
        val prefs = store.preferences
        val manager = context.getSystemService(NotificationManager::class.java)
        fun enabled() = prefs.getBoolean("reminders", false) && noticesAllowed(context)
        if (!enabled()) {
            scheduler(context).cancel(REMIND)
            setAlarm(context, null)
            manager.cancel(NOTICE)
            return
        }
        val zone = ZoneId.systemDefault()
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()
        // The lock spans the final policy check and notification. A correction cannot race old evidence into a notice.
        val (next, exact) = store.transaction {
            var count = if (prefs.getLong("date", -1) == day) prefs.getInt("count", 0) else 0
            var all = store.notices(now, zone).map { it.due }
            val sent = prefs.getStringSet("seen", emptySet()).orEmpty().toMutableSet()
            sent.retainAll(all.mapTo(mutableSetOf()) { it.token })
            val shown = prefs.getStringSet("shown", emptySet()).orEmpty().let { old -> all.filter { it.token in old } }
            if (shown.isEmpty()) manager.cancel(NOTICE)
            val due = if (deliver) Attention.due(all, sent, count, now, zone) else emptyList()
            sent.addAll(due.map { it.token })
            if (due.isEmpty()) prefs.edit { putStringSet("seen", sent) }
            else {
                // One notice stays on the screen, so the new one also stands for the old one.
                val visible = if (manager.activeNotifications.any { it.id == NOTICE }) shown else emptyList()
                val items = (due + visible).distinctBy { it.token }.sortedWith(compareBy(Due::kind, Due::at))
                count += due.count { it.kind == NoticeKind.RESULT || it.kind == NoticeKind.OFFER }
                // Reserve the budget durably first. Process death can suppress a notice, never duplicate one.
                if (prefs.edit().putStringSet("seen", sent).putStringSet("shown", items.map { it.token }.toSet())
                        .putLong("date", day).putInt("count", count).commit() && enabled()) {
                    store.offersSent(due, now)
                    post(context, manager, items)
                    all = store.notices(now, zone).map { it.due }
                }
            }
            Attention.next(all, sent, count, now, zone) to all.filter { it.exact && it.token !in sent }.minOfOrNull { it.at }
        }
        setAlarm(context, exact)
        if (next != null) schedule(context, REMIND, next.at - now)
        else if (!deliver) scheduler(context).cancel(REMIND)
    }

    /** Android keeps one intent for each [request], so two notices need two numbers. */
    internal fun openIntent(context: Context, request: Int, token: String): PendingIntent = PendingIntent.getActivity(context, request,
        Intent(context, MainActivity::class.java).setAction(OPEN_RESULT).putExtra(TOKEN, token), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    /** The text names no goal, and the intent has only the token of the most important item. */
    private fun post(context: Context, manager: NotificationManager, items: List<Due>) {
        if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.vault_reminders),
            NotificationManager.IMPORTANCE_DEFAULT).apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        val notice = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_alpha).setVisibility(Notification.VISIBILITY_SECRET)
            .setAutoCancel(true).setLocalOnly(true).setContentIntent(openIntent(context, NOTICE, items.first().token))
        when {
            items.first().kind == NoticeKind.URGENT -> notice.setContentTitle(context.getString(R.string.notice_urgent))
            items.any { it.kind != NoticeKind.REMINDER } -> notice.setContentTitle(context.getString(R.string.notice_ready))
            else -> notice.setContentTitle(context.getString(R.string.app_name)).setContentText(context.getString(R.string.vault_notice))
        }
        manager.notify(NOTICE, notice.build())
    }
}

/** Does [work] after the return of onReceive. A failure ends only this work. */
internal fun BroadcastReceiver.inBackground(work: suspend () -> Unit) {
    val pending = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
        try { work() } catch (_: Exception) { } finally { pending.finish() }
    }
}

/** The alarm of a reminder with a named time. A job of the same time follows and has its own retries. */
class MemoryAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = inBackground { MemoryJobs.execute(context.applicationContext, MemoryJobs.REMIND) }
}

open class MemoryJobService : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val active = mutableMapOf<Int, Job>()

    /** [last]: earlier retries of this slot make this run the last one. */
    internal open suspend fun execute(params: JobParameters, last: Boolean) = MemoryJobs.execute(applicationContext, params.jobId, last)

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
                execute(params, last)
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
