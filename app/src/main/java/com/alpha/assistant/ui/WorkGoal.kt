package com.alpha.assistant.ui

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import com.alpha.assistant.tools.ToolContent

internal fun benchmarkWhy(view: GoalView): Int? = if (view.capability != GoalCapability.BENCHMARK) null else when (view.status) {
    GoalStatus.READY -> R.string.benchmark_ui_why_ready
    GoalStatus.PENDING -> R.string.benchmark_ui_why_pending
    GoalStatus.BLOCKED, GoalStatus.FAILED -> R.string.benchmark_ui_why_blocked
    GoalStatus.PAUSED -> R.string.benchmark_ui_why_paused
    GoalStatus.DONE -> R.string.benchmark_ui_why_done
    GoalStatus.STOPPED -> R.string.benchmark_ui_why_cancelled
    GoalStatus.DISMISSED -> null
}

@Composable internal fun WorkDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    Text(stringResource(R.string.benchmark_ui_boundary), style = AlphaStyle.label)
    val plan = view.benchmark
    val ready = view.status == GoalStatus.READY
    val retry = view.canResume && (view.status == GoalStatus.BLOCKED || view.status == GoalStatus.FAILED)
    if (retry || ready && plan == null) {
        Text(stringResource(R.string.benchmark_ui_error), style = AlphaStyle.body)
        AlphaButton(onClick = {
            if (ready) desk.refresh(model, invalidate = true) else desk.act(model, view, GoalAction.RESUME)
        }, enabled = !desk.busy) { Text(stringResource(R.string.benchmark_ui_retry)) }
        return
    }
    if (plan == null || !ready && view.status != GoalStatus.DONE) return
    Text(stringResource(if (ready) R.string.benchmark_ui_next else R.string.benchmark_ui_done_next), style = AlphaStyle.body)
    // Stable identity keeps drafts in other fields when one Apply changes the token.
    // The ready key removes unapplied drafts, so a finished plan shows only saved values.
    key(view.fact.id, view.artifact, ready) {
        ToolContent(ui = plan.ui, state = plan.state, enabled = ready && !desk.busy, embedded = true) { action, value ->
            desk.updatePlan(model, view, action, value)
        }
    }
    if (!ready) return
    val complete = remember(plan.state) { BenchmarkGoals.isComplete(plan) }
    if (!complete) Text(stringResource(R.string.benchmark_ui_finish_hint), style = AlphaStyle.small)
    AlphaButton(onClick = { desk.act(model, view, GoalAction.FINISH_PLAN) }, enabled = complete && !desk.busy) {
        Text(stringResource(R.string.benchmark_ui_finish))
    }
}
