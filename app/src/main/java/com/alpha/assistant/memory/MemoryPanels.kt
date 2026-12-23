package com.alpha.assistant.memory

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.memory.capture.MemoryAudioCaptureDialog
import com.alpha.assistant.memory.capture.MemoryCameraCaptureDialog
import com.alpha.assistant.memory.connectors.MemoryConnectorPanel
import com.alpha.assistant.ui.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable internal fun CaptureMenu(state: MemoryPageState, import: (android.net.Uri?) -> Unit) {
    var add by state::captureMenu
    val label = stringResource(R.string.res_list_menu)
    Box {
        IconButton(onClick = { add = true }, enabled = state.canOpenEditor,
            modifier = Modifier.size(48.dp).semantics { contentDescription = label }) {
            AlphaIcon(Glyph.Plus, Modifier.size(26.dp), accent = true)
        }
        DropdownMenu(add, { add = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.memory_add)) }, leadingIcon = { AlphaIcon(Glyph.Compose) },
                onClick = { add = false; state.openEditor() })
            DropdownMenuItem(text = { Text(stringResource(R.string.memory_capture_audio_title)) }, leadingIcon = { AlphaIcon(Glyph.Mic) },
                onClick = { add = false; state.captureMode = MemoryCapture.AUDIO })
            DropdownMenuItem(text = { Text(stringResource(R.string.res_import_short)) }, leadingIcon = { AlphaIcon(Glyph.Clip) },
                onClick = { add = false; import(null) })
            DropdownMenuItem(text = { Text(stringResource(R.string.memory_capture_camera_title)) }, leadingIcon = { AlphaIcon(Glyph.Camera) },
                onClick = { add = false; state.captureMode = MemoryCapture.CAMERA })
            state.area?.takeIf { it != MemoryArea.INBOX }?.let { area ->
                HorizontalDivider()
                area.types.filter { it != RecordType.FACT && it != RecordType.DOCUMENT }.forEach { type ->
                    DropdownMenuItem(text = { Text(stringResource(type.label)) }, leadingIcon = { AlphaIcon(type.icon) },
                        onClick = { add = false; state.openEditor(type = type) })
                }
            }
        }
    }
}

@Composable internal fun CaptureDialogs(state: MemoryPageState) {
    val dismiss = { state.captureMode = null }
    when (state.captureMode) {
        MemoryCapture.AUDIO -> MemoryAudioCaptureDialog(dismiss, state::acceptCapture)
        MemoryCapture.CAMERA -> MemoryCameraCaptureDialog(dismiss, state::acceptCapture)
        null -> Unit
    }
    ForgottenPrompt(state)
}

@Composable internal fun ForgottenPrompt(state: MemoryPageState) {
    if (state.forgotten) AlertDialog(onDismissRequest = state::cancelReAdd,
        title = { Text(stringResource(R.string.vault_readd_title)) },
        text = { Text(stringResource(R.string.vault_readd_hint)) },
        dismissButton = { TextButton(state::cancelReAdd) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton(state::reAddSource) { Text(stringResource(R.string.vault_readd)) } })
}

@Composable internal fun SourcePanel(state: MemoryPageState) {
    val sources = state.facts.orEmpty().mapNotNull { fact -> fact.connectorSource()?.let { it to fact.title } }.toMap()
    MemoryConnectorPanel(state::saveSnapshot, state::removeSnapshot,
        savedSources = sources.keys.toList(), savedSourceLabels = sources)
}

@Composable private fun SettingsGroup(title: Int?, content: @Composable ColumnScope.() -> Unit) {
    if (title != null) Text(stringResource(title), Modifier.padding(top = 8.dp).semantics { heading() }, style = AlphaStyle.heading)
    AlphaCard(Modifier.fillMaxWidth(), content = content)
}

/** The one page with the settings of Memory. A row opens the page of its subject. */
@Composable internal fun MemorySettings(state: MemoryPageState, profile: (@Composable () -> Unit)?) {
    val context = LocalContext.current
    var denied by remember { mutableStateOf(false) }
    val result = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        denied = !allowed
        state.changeReminders(allowed)
    }
    val own = state.space.id == SELF
    val inCard = Modifier.padding(horizontal = 14.dp, vertical = 4.dp)
    @Composable fun Line() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SettingsGroup(R.string.memset_access) {
            if (own) {
                DirectoryRow(accessGlyph(state), stringResource(R.string.access_title), accessStatus(state)) { state.showPanel(MemoryPanel.ACCESS) }
                Line()
            }
            SwitchRow(stringResource(R.string.vault_temporary), state.temporary, true, inCard, stringResource(R.string.vault_temporary_hint),
                change = state::changeTemporary)
            Line()
            SwitchRow(stringResource(R.string.vault_shield), state.screenShield, true, inCard, stringResource(R.string.vault_shield_hint),
                change = state::changeShield)
        }
        SettingsGroup(R.string.memset_sources) {
            if (own) {
                DirectoryRow(Glyph.Chat, stringResource(R.string.suggest_title), stringResource(R.string.memset_chat_hint)) { state.showPanel(MemoryPanel.REMEMBER) }
                Line()
                DirectoryRow(Glyph.Link, stringResource(R.string.memory_connector_title), stringResource(R.string.memset_device_hint)) { state.showPanel(MemoryPanel.CONNECTORS) }
                Line()
            }
            DirectoryRow(Glyph.Refresh, stringResource(R.string.vault_peers), stringResource(R.string.memset_peers_hint)) { state.showPanel(MemoryPanel.DEVICES) }
        }
        SettingsGroup(R.string.memset_behavior) {
            SwitchRow(stringResource(R.string.vault_group), state.grouping, true, inCard, stringResource(R.string.vault_group_hint),
                change = state::changeGrouping)
            Line()
            SwitchRow(stringResource(R.string.vault_reminders), state.reminders, true, inCard, stringResource(R.string.vault_reminder_hint)) { enabled ->
                val permission = Manifest.permission.POST_NOTIFICATIONS
                if (enabled && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) result.launch(permission)
                else { denied = false; state.changeReminders(enabled) }
            }
            if (denied || state.reminders && !context.getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled())
                Box(inCard) { MemoryNotice(R.string.vault_notification_off) }
            Line()
            SwitchRow(stringResource(R.string.vault_followups), state.followUpsEnabled, !state.busy && !state.temporary, inCard,
                stringResource(R.string.vault_followups_hint), change = state::changeFollowUps)
        }
        if (profile != null) SettingsGroup(R.string.memset_name) { Box(Modifier.padding(14.dp)) { profile() } }
        SettingsGroup(R.string.memset_copy) {
            DirectoryRow(Glyph.Archive, stringResource(R.string.vault_archive), stringResource(R.string.memset_copy_hint)) { state.showPanel(MemoryPanel.BACKUP) }
        }
        SettingsGroup(null) {
            DirectoryRow(Glyph.Settings, stringResource(R.string.memset_developer), stringResource(R.string.memset_developer_hint)) { state.showPanel(MemoryPanel.DEVELOPER) }
        }
    }
}

/** The technical controls. A person who only uses Memory needs none of them. */
@Composable internal fun DeveloperPanel(state: MemoryPageState) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SessionSearchSettings(state)
        if (!state.temporary && state.space.id == SELF) {
            HorizontalDivider()
            HomeModelSettings(state)
            SuggestionTrial(state.suggestions)
        }
    }
}

@Composable internal fun SpaceMenu(state: MemoryPageState, area: MemoryArea) {
    val learner = area == MemoryArea.LEARNING
    val kind = if (learner) SpaceKind.LEARNER else SpaceKind.WORKSPACE
    val title = stringResource(if (learner) R.string.vault_new_learner else R.string.vault_new_team)
    var expanded by remember { mutableStateOf(false) }
    var create by remember { mutableStateOf(false) }
    val label = stringResource(R.string.vault_spaces)
    Box(Modifier.fillMaxWidth().padding(top = 8.dp)) {
        AlphaButton({ expanded = true }, Modifier.fillMaxWidth().semantics { contentDescription = label },
            outlined = true, enabled = !state.busy) {
            AlphaIcon(area.icon, color = area.ink())
            Spacer(Modifier.width(10.dp))
            Text(state.space.label.ifEmpty { stringResource(R.string.vault_personal) }, Modifier.weight(1f))
            AlphaIcon(Glyph.Down)
        }
        DropdownMenu(expanded, { expanded = false }) {
            state.spaces.filter { area in it.areas }.forEach { entry ->
                DropdownMenuItem(text = { Text(entry.label.ifEmpty { stringResource(R.string.vault_personal) }) },
                    trailingIcon = { if (entry.id == state.space.id) AlphaIcon(Glyph.Check, accent = true) },
                    onClick = { expanded = false; state.selectSpace(entry, area) })
            }
            DropdownMenuItem(text = { Text(title) }, leadingIcon = { AlphaIcon(Glyph.Plus) },
                onClick = { expanded = false; create = true })
        }
    }
    if (create) {
        var name by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { create = false }, title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.vault_space_hint))
                AlphaField(name, { name = it.take(80) }, label = { Text(stringResource(R.string.vault_space_name)) }, singleLine = true)
            } },
            dismissButton = { TextButton({ create = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton({ create = false; state.createSpace(kind, name) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.vault_create))
            } })
    }
}

@Composable internal fun BackupPanel(state: MemoryPageState) {
    var password by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf("") }
    var restoring by remember { mutableStateOf(false) }
    fun complete(uri: android.net.Uri?, restore: Boolean) {
        if (uri != null && password.length in 12..256) state.archive(uri, password.toCharArray(), restore)
        password = ""
        confirm = ""
    }
    val writer = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { complete(it, false) }
    val reader = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { complete(it, true) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(state.space.label.ifEmpty { stringResource(R.string.vault_personal) }, style = AlphaStyle.heading)
        Text(stringResource(R.string.vault_archive_explain))
        Text(stringResource(R.string.vault_archive_scope), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(!restoring, { restoring = false }, { Text(stringResource(R.string.vault_archive_save)) })
            FilterChip(restoring, { restoring = true }, { Text(stringResource(R.string.vault_archive_restore)) })
        }
        SecretField(password, R.string.vault_passphrase) { password = it }
        if (!restoring) SecretField(confirm, R.string.vault_repeat_passphrase) { confirm = it }
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        AlphaButton({
            if (restoring) reader.launch(arrayOf("*/*"))
            else writer.launch("Alphy.alphybackup")
        }, Modifier.fillMaxWidth(), enabled = !state.busy && password.length >= 12 && (restoring || password == confirm)) {
            Text(stringResource(if (restoring) R.string.vault_archive_restore else R.string.vault_archive_save))
        }
        state.restoreResult?.let {
            Text(stringResource(R.string.vault_restored, it.added, it.conflicts, it.skipped), PoliteLiveRegion)
        }
    }
}

@Composable internal fun SecretField(value: String, label: Int, change: (String) -> Unit) {
    AlphaField(value, { change(it.take(256)) }, Modifier.fillMaxWidth(), label = { Text(stringResource(label)) },
        visualTransformation = PasswordVisualTransformation(), singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
}

@Composable internal fun SaveViewMenu(state: MemoryPageState, area: MemoryArea) {
    var create by remember { mutableStateOf(false) }
    AlphaButton({ create = true }, Modifier.fillMaxWidth(), outlined = true, enabled = !state.busy) {
        AlphaIcon(Glyph.Layers)
        Spacer(Modifier.width(8.dp))
        Text(stringResource(R.string.vault_view))
    }
    if (create) {
        val options = MemoryComponent.entries.filter { it.supports(area) }
        val scope = rememberCoroutineScope()
        var component by remember { mutableStateOf(options.first()) }
        var focus by remember { mutableStateOf<ViewFocus?>(null) }
        var days by remember { mutableIntStateOf(0) }
        var description by remember { mutableStateOf("") }
        var running by remember { mutableStateOf(false) }
        var proposal by remember { mutableStateOf<Int?>(null) }
        val filters = ViewFocus.entries.filter { it.supports(area, component) }
        AlertDialog(onDismissRequest = { create = false }, title = { Text(stringResource(R.string.vault_view)) },
            text = {
                val input = androidx.compose.ui.platform.LocalFocusManager.current
                val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(stringResource(area.label), style = AlphaStyle.readingSection)
                    Text(stringResource(R.string.vault_view_fresh), style = AlphaStyle.small)
                    AlphaField(description, { description = it.take(240); proposal = null }, enabled = !running,
                        label = { Text(stringResource(R.string.vault_view_describe)) }, maxLines = 4)
                    AlphaButton({
                        input.clearFocus()
                        keyboard?.hide()
                        running = true
                        val access = state.currentAccess
                        scope.launch {
                            val suggested = try {
                                state.store.designView(description, access)
                            } catch (cancel: CancellationException) {
                                throw cancel
                            } catch (_: Exception) { null }
                            running = false
                            if (suggested == null || state.currentAccess != access) proposal = R.string.vault_view_ambiguous
                            else {
                                component = suggested.component
                                days = suggested.days ?: 0
                                focus = suggested.focus
                                proposal = R.string.vault_view_preview
                            }
                        }
                    }, enabled = !running && description.isNotBlank(), outlined = true) {
                        Text(stringResource(R.string.vault_view_suggest))
                    }
                    if (running) LinearProgressIndicator(Modifier.fillMaxWidth())
                    proposal?.let { Text(stringResource(it), PoliteLiveRegion, style = AlphaStyle.small) }
                    HorizontalDivider()
                    Text(stringResource(R.string.vault_view_format), style = AlphaStyle.label)
                    MemoryChoice(component, options, { stringResource(it.label) }, enabled = !running) {
                        component = it
                        focus = focus?.takeIf { option -> option.supports(area, it) }
                    }
                    if (filters.isNotEmpty()) {
                        Text(stringResource(R.string.vault_view_metric), style = AlphaStyle.label)
                        MemoryChoice(focus, listOf(null) + filters, { stringResource(it?.label ?: R.string.vault_focus_all) },
                            enabled = !running) { focus = it }
                    }
                    Text(stringResource(R.string.vault_view_time), style = AlphaStyle.label)
                    MemoryChoice(days, (listOf(0, 7, 30, 90, 365) + days).distinct().sorted(),
                        { if (it == 0) stringResource(R.string.vault_all_time) else stringResource(R.string.vault_period, it) },
                        enabled = !running) { days = it }
                }
            },
            dismissButton = { TextButton({ create = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton({
                create = false
                state.saveView(ViewBinding(area, component, days.takeIf { it > 0 }, focus))
            }, enabled = !running) { Text(stringResource(R.string.memory_save)) } })
    }
}

@Composable private fun ViewBinding.description(): String = listOfNotNull(
    stringResource(area.label), focus?.let { stringResource(it.label) },
    days?.let { stringResource(R.string.vault_period, it) } ?: stringResource(R.string.vault_all_time),
).joinToString(" · ")

internal fun LazyListScope.viewItems(state: MemoryPageState, select: (MemoryFact) -> Unit) {
    val open = state.openedView
    if (open == null) {
        if (state.views.isEmpty()) item { Text(stringResource(R.string.vault_view_empty)) }
        items(state.views, key = { it.id }) { saved ->
            val area = saved.binding.area
            AlphaCard(Modifier.fillMaxWidth()) {
                DirectoryRow(area.icon, stringResource(saved.binding.component.label),
                    saved.binding.description()) { state.showView(saved.id) }
            }
        }
        return
    }
    val binding = open.view.binding
    val rows = open.records
    item {
        Text(binding.description(), style = AlphaStyle.label, color = binding.area.ink())
        Text(stringResource(R.string.vault_view_fresh), style = AlphaStyle.small)
        TextButton({ state.removeView(open.view) }, enabled = !state.busy) { Text(stringResource(R.string.vault_remove_view)) }
    }
    if (rows.isEmpty()) item { Text(stringResource(R.string.vault_empty_view)) }
    else {
        when (binding.component) {
            MemoryComponent.MetricChart -> charts(binding.area, rows, select)
            MemoryComponent.ComparisonTable -> compareValues(rows, select)
            MemoryComponent.Exercise -> item { Exercise(state, rows) }
            MemoryComponent.KnowledgeMap, MemoryComponent.ProjectCard ->
                linkedItems(rows, state.selectedId, select)
            else -> Unit
        }
        if (binding.component !in setOf(MemoryComponent.KnowledgeMap, MemoryComponent.ProjectCard,
                MemoryComponent.Exercise, MemoryComponent.ComparisonTable)) {
            val ordered = when (binding.component) {
                MemoryComponent.Timeline -> rows.sortedBy { it.details.commitment?.dueAt ?: it.eventTime }
                else -> rows
            }
            items(ordered, key = { it.id }) { row ->
                RecordRow(row, state.selectedId == row.id, select)
                if (binding.component == MemoryComponent.Checklist || binding.component == MemoryComponent.GoalProgress) {
                    GoalSteps(state, row)
                }
            }
        }
    }
}
