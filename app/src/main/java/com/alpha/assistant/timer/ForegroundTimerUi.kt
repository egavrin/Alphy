package com.alpha.assistant.timer

import android.view.ViewTreeObserver
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.R
import com.alpha.assistant.timer.ForegroundTimerLedger.Phase
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.TimerDisplay
import com.alpha.assistant.tools.miniAppString

internal class ForegroundTimerUiHost(val controller: ToolController, val tool: ToolRecord, val active: Boolean, val unlocked: () -> Boolean)

@Composable internal fun ForegroundTimerUi(title: String, spec: ForegroundTimerSpec, enabled: Boolean, host: ForegroundTimerUiHost?, modifier: Modifier) {
    var inWindow by remember { mutableStateOf(false) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val view = LocalView.current
    val visible = host?.active == true && inWindow
    val live by rememberUpdatedState(visible)
    val unlocked by rememberUpdatedState(host?.unlocked)
    val scope = rememberCoroutineScope()
    val driver = remember(host?.controller, host?.tool?.id, host?.tool?.revision, spec, lifecycle, view) {
        host?.controller?.foregroundTimerDriver(host.tool, spec, scope) {
            live && view.hasWindowFocus() && unlocked?.invoke() == true && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        }
    }
    if (driver != null) DisposableEffect(driver, lifecycle, visible, view) {
        fun refresh() = driver.updateEligibility(visible && view.hasWindowFocus() && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
        val observer = LifecycleEventObserver { _, _ -> refresh() }
        val focus = ViewTreeObserver.OnWindowFocusChangeListener { refresh() }
        lifecycle.addObserver(observer)
        view.viewTreeObserver.addOnWindowFocusChangeListener(focus)
        refresh()
        onDispose {
            lifecycle.removeObserver(observer)
            if (view.viewTreeObserver.isAlive) view.viewTreeObserver.removeOnWindowFocusChangeListener(focus)
            driver.updateEligibility(false)
        }
    }

    val run = driver?.state
    val phase = run?.phase
    val seconds = ((run?.remainingMillis ?: spec.durationMillis) + 999L) / 1_000L
    val countdown = stringResource(R.string.tool_timer_clock, seconds / 3_600L, seconds / 60L % 60L, seconds % 60L)
    val status = when (phase) {
        Phase.RUNNING -> miniAppString(R.string.tool_timer_remaining, countdown)
        Phase.PAUSED -> miniAppString(R.string.foreground_timer_paused, countdown)
        Phase.SUPPRESSED -> miniAppString(R.string.foreground_timer_suppressed)
        Phase.ADMITTED, Phase.CLAIMED -> miniAppString(R.string.foreground_timer_uncertain)
        Phase.FINISHED -> miniAppString(when (run?.outcome) {
            "succeeded" -> R.string.tool_timer_expired
            "denied" -> R.string.foreground_timer_denied
            "unavailable", "cancelled" -> R.string.foreground_timer_unavailable
            else -> R.string.foreground_timer_uncertain
        })
        else -> miniAppString(R.string.foreground_timer_ready, countdown)
    }
    // The clock shows the time. Only an outcome adds a status line. The Start or Resume button shows a paused or ready timer.
    val note = status.takeIf { phase != null && phase !in setOf(Phase.IDLE, Phase.RUNNING, Phase.PAUSED) }
    Column(modifier.onGloballyPositioned { inWindow = !it.boundsInWindow().isEmpty }, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        TimerDisplay(title, countdown, note, stringResource(R.string.tool_timer_value, title, status))
        if (driver != null) {
            if (spec.alert.vibrationMillis != null) Text(miniAppString(R.string.foreground_timer_vibration))
            spec.alert.notification?.let { Text(miniAppString(R.string.foreground_timer_notification, it.title, it.text)) }
            if (driver.failed) Text(miniAppString(R.string.foreground_timer_failed))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (phase != Phase.RUNNING) AlphaButton(driver::start, Modifier.heightIn(min = 48.dp), enabled = driver.eligible && enabled) {
                    Text(miniAppString(if (phase == Phase.PAUSED) R.string.foreground_timer_resume else R.string.foreground_timer_start))
                }
                if (phase != null && phase != Phase.IDLE) TextButton(driver::reset, Modifier.heightIn(min = 48.dp), enabled = driver.eligible && enabled) {
                    Text(miniAppString(R.string.foreground_timer_reset))
                }
            }
        }
    }
}
