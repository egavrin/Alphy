package com.alpha.assistant.memory

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.semantic.SessionVectors
import com.alpha.assistant.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable internal fun InquiryScope(state: MemoryPageState, question: MemoryQuestion) {
    val record = question.source
    if (record != null) {
        if (record.details.entityId != null && record.details.type == record.details.area.entityType) {
            OptionRow(R.string.vault_link_search, question.related, enabled = !question.composer.busy) {
                question.changeScope(setOf(record.details.area), it)
            }
        }
        return
    }
    val space = state.space
    val offered = space.areas - MemoryArea.INBOX
    val selected = question.access.areas.intersect(offered)
    var choosing by remember(question) { mutableStateOf(false) }
    val name = if (selected.size == 1) stringResource(selected.single().label)
        else if (selected.size == 7) stringResource(R.string.vault_scope_all)
        else stringResource(R.string.vault_scope_count, selected.size)
    val caption = listOf(stringResource(R.string.vault_scope), space.label, name).filter(String::isNotEmpty).joinToString(" · ")
    if (offered.size == 1) Text(caption, style = AlphaStyle.label)
    else AlphaButton({ choosing = true }, outlined = true, enabled = !question.composer.busy) {
        AlphaIcon(Glyph.Layers)
        Spacer(Modifier.width(8.dp))
        Text(caption)
        AlphaIcon(Glyph.Down)
    }
    if (choosing) {
        var next by remember { mutableStateOf(selected) }
        AlertDialog(onDismissRequest = { choosing = false }, title = { Text(stringResource(R.string.vault_scope)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.vault_scope_hint), style = AlphaStyle.small)
                for (area in offered) OptionRow(area.label, area in next) { next = if (it) next + area else next - area }
            } },
            dismissButton = { TextButton({ choosing = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton({
                choosing = false
                question.changeScope(next)
            }, enabled = next.isNotEmpty()) { Text(stringResource(R.string.vault_scope_apply)) } })
    }
}

@Composable internal fun SessionSearchSettings(state: MemoryPageState) {
    val access = state.currentAccess
    val scope = rememberCoroutineScope()
    var operation by remember { mutableStateOf<Job?>(null) }
    var progress by remember(access) { mutableStateOf<Pair<Int, Int>?>(null) }
    var error by remember(access) { mutableStateOf(false) }
    var cleared by remember(access) { mutableStateOf(false) }
    val area = access.areas.singleOrNull()
    if (area == MemoryArea.INBOX) return
    val label = listOfNotNull(state.space.label.takeIf(String::isNotBlank),
        stringResource(area?.label ?: R.string.vault_scope_all)).joinToString(" · ")
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.vault_search_prep), style = AlphaStyle.heading)
        Text(label, color = MaterialTheme.colorScheme.primary, style = AlphaStyle.label)
        Text(stringResource(R.string.vault_search_fast), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val running = operation != null
        if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
        when {
            error -> MemoryNotice(R.string.vault_search_fallback)
            cleared -> Text(stringResource(R.string.vault_search_cleared), PoliteLiveRegion)
            else -> progress?.let { (done, count) ->
                Text(if (running) stringResource(R.string.vault_search_stage, done, count)
                    else stringResource(R.string.vault_search_ready, done), PoliteLiveRegion)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AlphaButton({
                if (running) operation?.cancel() else {
                    cleared = false
                    error = false
                    progress = null
                    operation = scope.launch {
                        try {
                            state.store.prepareRecall(access) { done, count -> progress = done to count }
                        } catch (cancel: CancellationException) {
                            progress = null
                            throw cancel
                        } catch (_: Exception) { error = true }
                        finally { operation = null }
                    }
                }
            }, outlined = true) { Text(stringResource(if (running) R.string.res_stop else R.string.vault_search_prep)) }
            TextButton({
                SessionVectors.forget(state.store.app.getDatabasePath(state.store.name).absolutePath)
                cleared = true
                error = false
                progress = null
            }, enabled = !running) { Text(stringResource(R.string.vault_search_clear)) }
        }
    }
}
