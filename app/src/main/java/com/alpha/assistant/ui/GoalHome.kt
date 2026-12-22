package com.alpha.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.*

/** The empty Assistant with one relevant goal. The caller applies the lock and host gates. */
@Composable internal fun GoalHome(model: ShellViewModel, desk: GoalDesk) {
    if (!desk.shows(model)) return
    val talk = desk.waiting()
    val view = desk.featured().takeIf { talk == null }
    if (view == null && talk == null) return
    val ready = view?.status == GoalStatus.READY
    // Quote only a Learning or Work intent that the card does not show as its title.
    val request = view?.fact?.text?.takeIf { text ->
        ready && when (view.capability) {
            GoalCapability.BENCHMARK -> true
            GoalCapability.LESSON, GoalCapability.COURSE -> (view.lesson?.title ?: text) != text
            else -> false
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 620.dp).fillMaxWidth().padding(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (request != null) Surface(Modifier.align(Alignment.End).padding(start = 64.dp, end = 16.dp),
                color = MaterialTheme.colorScheme.primaryContainer, shape = AlphaStyle.block) {
                Text(request, Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    style = AlphaStyle.body, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
            Text(stringResource(if (talk != null) R.string.goalwork_goals else if (ready) R.string.goal_home_ready else R.string.goal_home_saved),
                Modifier.padding(horizontal = 16.dp).semantics { heading() }, style = AlphaStyle.heading)
            GoalConversation(model, desk, standalone = true)
        }
    }
}
