package com.alpha.assistant.memory

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** «Остановить» of the notice. The notice of an earlier run has an old occurrence, so it stops nothing. */
class AgentStopReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        intent.getStringExtra(COURSE)?.let { course ->
            val database = intent.getStringExtra(DATABASE) ?: return
            return inBackground { com.alpha.assistant.courses.CoursePreparations.stop(context.applicationContext, database, course) }
        }
        val run = AgentRuns.current.value?.takeIf { it.occurrence == intent.getStringExtra(OCCURRENCE) } ?: return
        inBackground { MemoryStore(context.applicationContext).use { it.stopRun(run.goal, System.currentTimeMillis()) } }
    }

    internal companion object {
        const val OCCURRENCE = "occurrence"
        const val COURSE = "course"
        const val DATABASE = "database"
    }
}
