package com.alpha.assistant.memory

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.ConnectivityManager
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AgentRun
import com.alpha.assistant.cloud.AiModels
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.LessonChoice
import com.alpha.assistant.cloud.checked
import com.alpha.assistant.cloud.cloudKey
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.store.StoreAddress
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The background jobs of the goals from the talk. A job carries no data: the ledger and the chats have the open work. */
internal object AgentJobs {
    private const val OWNER_DATABASE = "alpha-memory.db"
    private const val MAX_LESSONS = 60
    private const val CHANNEL = "alphy-work"
    const val NOTICE = 7201
    /** A plan for a slot stops a job that runs in it, so each kind of work has two slots. [MemoryJobService] counts retries by the ID alone,
     * so these IDs differ from the IDs of [MemoryJobs]. */
    private val RUNS = listOf(11, 12)
    private val READS = listOf(13, 14)
    private val planLock = Any()
    /** One job at a time makes a request. */
    private val turn = Mutex()
    private var running: Int? = null

    private fun scheduler(context: Context) =
        context.getSystemService(JobScheduler::class.java).forNamespace("alphy.private-agent")

    /** Replaces the plan of this kind of work. Call it with [planLock]. */
    private fun place(context: Context, slots: List<Int>, delay: Long?) {
        val free = slots.filter { it != running }
        if (delay != null) {
            val info = JobInfo.Builder(free.first(), ComponentName(context, AgentJobService::class.java))
                .setMinimumLatency(delay.coerceAtLeast(1_000)).setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY).setPersisted(true).build()
            check(scheduler(context).schedule(info) == JobScheduler.RESULT_SUCCESS)
        }
        for (slot in if (delay == null) free else free.drop(1)) scheduler(context).cancel(slot)
    }

    /** Plans the next run. The stop switch cancels each job, also a request in progress. Lock order: [MemoryJobs], this plan, store. */
    fun plan(store: MemoryStore) {
        store.beforeStore(planLock) {
            // A temporary chat has no session. It changes no plan, because the work of the owner continues.
            if (store.name != OWNER_DATABASE || store.actionSession == null) return@beforeStore
            if (store.goalsEnabled()) place(store.app, RUNS, store.nextRunDelay(System.currentTimeMillis()))
            else scheduler(store.app).cancelAll()
        }
    }

    /** Plans one read of the open turns. A new call replaces the old plan. */
    fun readLater(context: Context, delay: Long) {
        val prefs = context.getSharedPreferences("private-settings-$OWNER_DATABASE", Context.MODE_PRIVATE)
        synchronized(planLock) { if (prefs.goalsOn) place(context, READS, delay) }
    }

    /** [show] puts the notice of the present step on the job. */
    internal suspend fun execute(context: Context, slot: Int, show: (Notification) -> Unit): Unit = withContext(Dispatchers.IO) {
        if (!context.getDatabasePath(OWNER_DATABASE).exists()) return@withContext
        turn.withLock {
            synchronized(planLock) { running = slot }
            try {
                if (slot in READS) readOpenTurns(context, System.currentTimeMillis()) else run(context, show)
            } finally { synchronized(planLock) { running = null } }
        }
    }

    private suspend fun run(context: Context, show: (Notification) -> Unit) = MemoryStore(context).use { store ->
        val now = System::currentTimeMillis
        if (store.nextRunDelay(now()) != 0L) return@use MemoryJobs.reschedule(store)
        val keys = SecureKeyStore(context)
        // An unreadable key fails here, before the reservation. The goal stays due, and the job comes back.
        val key = keys.cloudKey(context)
        try {
            if (context.getSystemService(ConnectivityManager::class.java).activeNetwork == null)
                store.reserveRun(now())?.let { store.failRun(it, RunFailure.NOT_SENT, null, now()) }
            else coroutineScope {
                val steps = launch { AgentRuns.current.filterNotNull().collect { run -> notice(store, run)?.let(show) } }
                AgentRun.execute(store, CloudChatProvider(keys, AiModels(context), SecureKeyStore.exa(context), endpoints(context)),
                    key, lessons(store), now)
                steps.cancel()
            }
        } finally { MemoryJobs.reschedule(store) }
    }

    /** It names no goal, and its intents have only opaque values. Null: the owner permits no notices, and the run continues without one. */
    private fun notice(store: MemoryStore, run: RunProgress): Notification? {
        val context = store.app
        if (!store.preferences.getBoolean("reminders", false) || !MemoryJobs.noticesAllowed(context, CHANNEL)) return null
        val stop = PendingIntent.getBroadcast(context, NOTICE, Intent(context, AgentStopReceiver::class.java)
            .putExtra(AgentStopReceiver.OCCURRENCE, run.occurrence), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val steps = RunStep.entries.size
        return quiet(context, R.string.work_notice).setOngoing(true).setOnlyAlertOnce(true)
            .setContentText(context.getString(R.string.goal_step, run.step.ordinal + 1, steps))
            // The middle of the present step, as in the list of the app.
            .setProgress(2 * steps, 2 * run.step.ordinal + 1, false)
            .setContentIntent(MemoryJobs.openIntent(context, NOTICE, store.transaction { keys.goalToken(run.goal, run.occurrence) }))
            .addAction(Notification.Action.Builder(null, context.getString(R.string.agent_stop), stop).build())
            .build()
    }

    internal fun noticesAllowed(context: Context) = MemoryJobs.noticesAllowed(context, CHANNEL)

    /** A silent notice of the work of Alphy, with its channel. */
    internal fun quiet(context: Context, title: Int): Notification.Builder {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.goalwork_list), NotificationManager.IMPORTANCE_LOW)
                .apply { lockscreenVisibility = Notification.VISIBILITY_SECRET })
        return Notification.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_alpha).setVisibility(Notification.VISIBILITY_SECRET).setLocalOnly(true)
            .setContentTitle(context.getString(title))
    }

    /** The lessons that this phone can open. A lesson of the map comes from the store when it starts. */
    fun lessons(
        store: MemoryStore, hasStore: Boolean = StoreAddress.base(VoiceSettings(store.app).storeAddress) != null,
    ): List<LessonChoice> {
        val language = if (store.app.resources.configuration.locales[0].language == "ru") "ru" else "en"
        val bundled = bundledLessons.mapNotNull { subject ->
            bundledLesson(store.app, subject, language)?.let { LessonChoice("bundle:$subject", it.title) }
        }
        val subjects = if (hasStore) store.goalMap().lands().flatMap { it.subjects }.filter { it.ready }.distinctBy { it.id } else emptyList()
        return (bundled + subjects.map { LessonChoice("store:${it.id}", it.name) }).take(MAX_LESSONS)
    }

    /** The provider address. Only a debuggable build reads the file of the device check, and the file can name only a loopback address. */
    fun endpoints(
        context: Context, debuggable: Boolean = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0,
    ): Endpoints {
        val file = File(context.filesDir, "qa-agent-endpoint")
        if (!debuggable || !file.exists()) return Endpoints.PRODUCTION
        val base = file.readText().trim()
        return Endpoints { base }.also { it.checked(AiProvider.OPENAI) }
    }
}

class AgentJobService : MemoryJobService() {
    override suspend fun execute(params: JobParameters, last: Boolean) = AgentJobs.execute(applicationContext, params.jobId) {
        setNotification(params, AgentJobs.NOTICE, it, JOB_END_NOTIFICATION_POLICY_REMOVE)
    }
}
