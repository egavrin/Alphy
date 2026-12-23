package com.alpha.assistant.ui.world

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.store.Subject
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaStyle

/**
 * The sheet of a stop (knowledge map plan, job 1, R10): `Open` and ready «Поехали!», `Open` and not ready «Скоро будет», `Got` «Повторить», `Shut`
 * «Сначала пройди: …» with the lessons that it waits for. [subjects] give the names of the needs; [voiceMessage] shows why the lesson
 * did not start.
 */
@Composable internal fun StopSheet(stop: TrailStop, subjects: List<Subject>, stars: Set<String>, voiceMessage: String?, close: () -> Unit, go: () -> Unit) {
    BackHandler(onBack = close)
    val subject = stop.subject
    val colors = MaterialTheme.colorScheme
    val success = AlphaStyle.colors(isSystemInDarkTheme()).success
    Box(Modifier.fillMaxSize().background(colors.scrim.copy(alpha = .25f))
        .clickable(remember { MutableInteractionSource() }, null, onClick = close), contentAlignment = Alignment.BottomCenter) {
        Surface(Modifier.fillMaxWidth().testTag("stop-sheet").clickable(remember { MutableInteractionSource() }, null) {}, color = colors.surfaceContainer,
            shape = AlphaStyle.sheet) {
            Column(Modifier.padding(AlphaStyle.space3), verticalArrangement = Arrangement.spacedBy(AlphaStyle.space1)) {
                Text(subject.name, style = AlphaStyle.heading, color = colors.onSurface)
                if (subject.line.isNotBlank()) Text(subject.line, style = AlphaStyle.body, color = colors.onSurfaceVariant)
                if (stop.state != StopState.Open || subject.ready) {
                    val (chip, chipColor, chipInk) = when (stop.state) {
                        StopState.Got -> Triple(R.string.map_state_got, success.soft, success.onSoft)
                        StopState.Open -> Triple(R.string.map_state_open, colors.primaryContainer, colors.primary)
                        StopState.Shut -> Triple(R.string.map_state_shut, colors.surfaceVariant, colors.onSurfaceVariant)
                    }
                    Text(stringResource(chip), Modifier.background(chipColor, AlphaStyle.pill).padding(horizontal = 12.dp, vertical = 6.dp),
                        color = chipInk, style = AlphaStyle.small)
                }
                if (stop.state == StopState.Shut) {
                    val needs = waitsFor(subject, subjects.associateBy { it.id }, stars)
                    if (needs.isNotEmpty()) Text(stringResource(R.string.map_first, needs.joinToString(", ") { it.name }), color = colors.onSurfaceVariant, style = AlphaStyle.body)
                }
                voiceMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = colors.error, style = AlphaStyle.body) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AlphaButton(close, Modifier.weight(1f).heightIn(min = 48.dp), outlined = true) { Text(stringResource(R.string.map_close)) }
                    val main = when {
                        stop.state == StopState.Got -> R.string.map_again
                        stop.state == StopState.Open && subject.ready -> R.string.map_go
                        stop.state == StopState.Open -> R.string.map_soon
                        else -> null
                    }
                    if (main != null) AlphaButton(go, Modifier.weight(1f).heightIn(min = 48.dp), enabled = main != R.string.map_soon) {
                        Text(stringResource(main))
                    }
                }
            }
        }
    }
}
