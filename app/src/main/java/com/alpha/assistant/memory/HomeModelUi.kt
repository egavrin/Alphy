package com.alpha.assistant.memory

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

@Composable internal fun HomeModelSettings(state: MemoryPageState) {
    var editing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf<Int?>(null) }
    var waiting by remember { mutableStateOf<HomeEndpoint?>(null) }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        val target = waiting
        waiting = null
        if (allowed && target != null) {
            state.configureHome(target)
            editing = false
        } else failed = R.string.vault_home_denied
    }
    val selected = state.homeModel
    Text(stringResource(R.string.vault_home_model), style = AlphaStyle.heading)
    Text(stringResource(R.string.vault_home_hint), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    if (selected == null) {
        AlphaButton({ editing = true; failed = null }, outlined = true) { Text(stringResource(R.string.vault_home_setup)) }
    } else {
        Text(selected.endpoint.label, style = AlphaStyle.label)
        Text(stringResource(R.string.vault_home_allowed), style = AlphaStyle.small)
        AlphaButton({ state.configureHome(null) }, outlined = true) { Text(stringResource(R.string.vault_home_disable)) }
    }
    if (!editing) return
    var address by remember { mutableStateOf("") }
    var model by remember { mutableStateOf("") }
    val dismiss = { editing = false; waiting = null }
    AlertDialog(onDismissRequest = dismiss, title = { Text(stringResource(R.string.vault_home_model)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(stringResource(R.string.vault_home_hint))
                AlphaField(address, { address = it.take(300); failed = null }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.vault_home_address)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri), singleLine = true)
                AlphaField(model, { model = it.take(128); failed = null }, Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.vault_home_id)) }, singleLine = true)
                failed?.let { MemoryNotice(it) }
            }
        },
        dismissButton = { TextButton(dismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            TextButton({
                val target = runCatching { HomeEndpoint.parse(address, model.trim()) }.getOrNull()
                val required = target?.missingPermission(state.store.app)
                when {
                    target == null -> failed = R.string.vault_home_bad
                    required != null -> {
                        waiting = target
                        permission.launch(required)
                    }
                    else -> { state.configureHome(target); editing = false }
                }
            }, enabled = waiting == null && address.isNotBlank() && model.isNotBlank()) {
                Text(stringResource(R.string.vault_home_enable))
            }
        })
}

/** Independent composer. A private question, chat history and voice controls never populate this field. */
@Composable internal fun ReviewHomeReply(model: HomeModel, fact: MemoryFact) {
    key(model, fact.id, fact.revision) { HomeReplyDialog(model, fact) }
}

@Composable private fun HomeReplyDialog(model: HomeModel, fact: MemoryFact) {
    var open by remember { mutableStateOf(false) }
    TextButton({ open = true }) {
        AlphaIcon(Glyph.Chat, accent = true)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.vault_home_ask))
    }
    if (!open) return
    val scope = rememberCoroutineScope()
    var question by remember { mutableStateOf("") }
    var answer by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf<Job?>(null) }
    var error by remember { mutableStateOf(false) }
    fun close() {
        sending?.cancel()
        open = false
    }
    LifecycleResumeEffect(model, fact) { onPauseOrDispose { close() } }
    AlertDialog(onDismissRequest = ::close,
        title = { Text(stringResource(if (answer == null) R.string.vault_home_confirm else R.string.vault_home_reply)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(model.endpoint.label, style = AlphaStyle.label, color = MaterialTheme.colorScheme.primary)
                if (answer != null) {
                    Text(question, style = AlphaStyle.label)
                    HorizontalDivider()
                    Text(answer.orEmpty(), PoliteLiveRegion, style = AlphaStyle.readingBody)
                } else {
                    Text(stringResource(R.string.vault_home_warning), style = AlphaStyle.small)
                    AlphaField(question, { question = it.take(2_000); error = false }, Modifier.fillMaxWidth(), enabled = sending == null,
                        maxLines = 6, label = { Text(stringResource(R.string.vault_home_question)) })
                    HorizontalDivider()
                    Text(fact.text)
                    if (sending != null) {
                        LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(stringResource(R.string.vault_home_wait), PoliteLiveRegion)
                    }
                    if (error) MemoryNotice(R.string.vault_home_failure)
                }
            }
        },
        dismissButton = {
            TextButton(::close) {
                Text(stringResource(when {
                    sending != null -> R.string.res_stop
                    answer != null -> R.string.vault_home_close
                    else -> R.string.cancel
                }))
            }
        },
        confirmButton = {
            if (answer == null && sending == null) AlphaButton({
                error = false
                sending = scope.launch {
                    try {
                        answer = model.answer(model.approve(fact, question))
                    } catch (cancel: CancellationException) {
                        throw cancel
                    } catch (_: Exception) { error = true }
                    finally { sending = null }
                }
            }, enabled = question.isNotBlank()) { Text(stringResource(R.string.vault_home_send)) }
        })
}
