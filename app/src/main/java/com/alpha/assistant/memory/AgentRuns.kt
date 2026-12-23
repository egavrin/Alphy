package com.alpha.assistant.memory

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

internal enum class RunStep { RECORDS, DECIDE, BUILD, SAVE }

/** The step that a run does now. [requests] counts the requests that were sent. */
internal data class RunProgress(
    val goal: String, val occurrence: String, val step: RunStep, val facts: Int, val requests: Int, val startedAt: Long,
)

/** The run of this process. The ledger repairs a run of a lost process, so no step is saved. One job at a time makes a request. */
internal object AgentRuns {
    private val progress = MutableStateFlow<RunProgress?>(null)
    val current: StateFlow<RunProgress?> = progress.asStateFlow()
    @Volatile private var open: Pair<String, Job>? = null

    /** Runs [work] so that [cancel] ends only it. Null: it was cancelled. */
    suspend fun <T> track(run: Reservation, work: suspend () -> T): T? = coroutineScope {
        val job = async(start = CoroutineStart.LAZY) { work() }
        open = run.occurrence to job
        progress.value = RunProgress(run.goal.fact.id, run.occurrence, RunStep.RECORDS, run.facts.size, 0, run.at)
        try { job.await() } catch (_: CancellationException) {
            // The end of the job itself goes on to its caller.
            currentCoroutineContext().ensureActive()
            null
        } finally {
            progress.update { it?.takeIf { now -> now.occurrence != run.occurrence } }
            if (open?.first == run.occurrence) open = null
        }
    }

    fun report(occurrence: String, step: RunStep? = null, requests: Int? = null) = progress.update {
        if (it?.occurrence == occurrence) it.copy(step = step ?: it.step, requests = requests ?: it.requests) else it
    }

    fun cancel(occurrence: String) { open?.takeIf { it.first == occurrence }?.second?.cancel() }
}
