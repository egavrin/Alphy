package com.alpha.assistant.ui.world

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.alpha.assistant.R
import com.alpha.assistant.store.Subject

/**
 * The sheet of a stop (knowledge map plan, job 1, R10): `Open` and ready «Поехали!», `Open` and not ready «Скоро будет», `Got` «Повторить», `Shut`
 * «Сначала пройди: …» with the needs in the land that are not got. [subjects] give the names of the needs; [voiceMessage] shows why the lesson
 * did not start.
 */
@Composable internal fun StopSheet(stop: TrailStop, subjects: List<Subject>, stars: Set<String>, voiceMessage: String?, close: () -> Unit, go: () -> Unit) {
    BackHandler(onBack = close)
    val subject = stop.subject
    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = .25f))
        .clickable(remember { MutableInteractionSource() }, null, onClick = close), contentAlignment = Alignment.BottomCenter) {
        Surface(Modifier.fillMaxWidth().testTag("stop-sheet").clickable(remember { MutableInteractionSource() }, null) {}, color = Color.White,
            shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp), shadowElevation = 12.dp) {
            Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(subject.name, fontSize = 19.sp, fontWeight = FontWeight.ExtraBold, color = MapColors.ink)
                if (subject.line.isNotBlank()) Text(subject.line, fontSize = 14.sp, color = MapColors.soft)
                val (chip, chipColor, chipInk) = when (stop.state) {
                    StopState.Got -> Triple(R.string.map_state_got, Color(0xFFE3F6EC), Color(0xFF1E6B45))
                    StopState.Open -> Triple(R.string.map_state_open, Color(0xFFFFF0C7), Color(0xFF6B5200))
                    StopState.Shut -> Triple(R.string.map_state_shut, Color(0xFFF3EEE2), Color(0xFF8A7B55))
                }
                Text(stringResource(chip), Modifier.background(chipColor, RoundedCornerShape(50)).padding(horizontal = 8.dp, vertical = 3.dp),
                    color = chipInk, fontWeight = FontWeight.Bold, fontSize = 11.5.sp)
                if (stop.state == StopState.Shut) {
                    val byId = subjects.associateBy { it.id }
                    val needs = subject.needs.filter { it in byId && it !in stars }.map { byId.getValue(it).name }
                    if (needs.isNotEmpty()) Text(stringResource(R.string.map_first, needs.joinToString(", ")), color = MapColors.soft, fontSize = 14.sp)
                }
                voiceMessage?.let { Text(it, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, color = Color(0xFF8A2A1C), fontSize = 14.sp) }
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(close, Modifier.weight(1f).heightIn(min = 48.dp)) { Text(stringResource(R.string.map_close), fontWeight = FontWeight.ExtraBold) }
                    val main = when {
                        stop.state == StopState.Got -> R.string.map_again
                        stop.state == StopState.Open && subject.ready -> R.string.map_go
                        stop.state == StopState.Open -> R.string.map_soon
                        else -> null
                    }
                    if (main != null) Button(go, Modifier.weight(1f).heightIn(min = 48.dp), enabled = main != R.string.map_soon,
                        colors = ButtonDefaults.buttonColors(containerColor = MapColors.stage, contentColor = MapColors.stageInk)) {
                        Text(stringResource(main), fontWeight = FontWeight.ExtraBold)
                    }
                }
            }
        }
    }
}
