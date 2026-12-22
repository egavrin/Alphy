package com.alpha.assistant.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.courses.CourseSnapshot
import com.alpha.assistant.memory.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val CourseSnapshot.ref get() = CourseRef(id, outlineRevision)

// One instance per capture and mode. Replacing it discards the choice and stale reads.
internal class CourseChoice {
    var rows by mutableStateOf<List<CourseSnapshot>?>(null)
        private set
    var picked by mutableStateOf<CourseRef?>(null)
    var failed by mutableStateOf(false)
        private set
    var changed by mutableStateOf(false)
        private set

    suspend fun load(model: ShellViewModel, allowed: () -> Boolean) {
        if (!allowed()) return
        val found = withContext(Dispatchers.IO) { runCatching { model.courseStore.courses() }.getOrNull() }
        if (!allowed()) return
        rows = found
        failed = found == null
        if (picked != null && found?.any { it.ref == picked } != true) {
            changed = found != null
            picked = null
        }
    }
}

@Composable internal fun CourseCapture(model: ShellViewModel, desk: GoalDesk, composer: ComposerState) {
    if (desk.capability != GoalCapability.COURSE || desk.editing != null) return
    val choice = desk.course
    LaunchedEffect(choice, composer, desk.failed) {
        choice.load(model) { desk.course === choice && desk.holds(model, composer) }
    }
    if (choice.changed && choice.picked == null) Text(stringResource(R.string.cp_changed), Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
    val rows = choice.rows
    val status = when {
        choice.failed -> R.string.cp_list_failed
        rows == null -> R.string.cp_loading
        rows.isEmpty() -> R.string.cp_empty
        else -> R.string.cp_pick
    }
    Text(stringResource(status), Modifier.then(PoliteLiveRegion), style = AlphaStyle.label)
    rows?.forEach { row ->
        key(row.id) {
            val on = choice.picked == row.ref
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(on, !composer.busy, Role.RadioButton) { choice.picked = row.ref },
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RadioButton(on, null)
                Text(row.setup.topic, style = AlphaStyle.body)
            }
        }
    }
}

internal fun courseWhy(view: GoalView): Int? = if (view.capability != GoalCapability.COURSE) null else when (view.status) {
    GoalStatus.READY -> if (view.mistakes > 1) R.string.cp_ready_again else R.string.cp_ready
    GoalStatus.PENDING -> R.string.cp_pending
    // The ledger supplies the link only while the saved source is current.
    GoalStatus.BLOCKED -> if (view.course == null) R.string.cp_unavailable else R.string.cp_no_question
    GoalStatus.FAILED -> R.string.cp_unavailable
    GoalStatus.DONE -> R.string.cp_done
    else -> null
}
