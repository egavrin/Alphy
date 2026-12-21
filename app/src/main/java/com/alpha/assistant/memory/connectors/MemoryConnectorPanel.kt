package com.alpha.assistant.memory.connectors

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract.Contacts
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.capabilities.platformAccessRevision
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.SettingsPanel
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.launch

/**
 * Shows source controls and reads only after a user action.
 * The caller owns persistence. It should return accepted identities in [savedSources].
 * [onSourceDeleted] runs only when the user confirms removal after an authoritative missing result.
 */
@Composable
fun MemoryConnectorPanel(
    onSnapshot: (ConnectorSnapshot) -> Unit,
    onSourceDeleted: (ConnectorSource) -> Unit,
    modifier: Modifier = Modifier,
    savedSources: List<ConnectorSource> = emptyList(),
    savedSourceLabels: Map<ConnectorSource, String> = emptyMap(),
) {
    val context = LocalContext.current
    val reader = remember(context) { ConnectorReader(context) }
    val scope = rememberCoroutineScope()
    val accessRevision = platformAccessRevision()
    var yesterday by remember { mutableStateOf(true) }
    var busy by remember { mutableStateOf(false) }
    var pickingContact by remember { mutableStateOf(false) }
    var pendingPermission by remember { mutableStateOf<ConnectorAction?>(null) }
    var dialog by remember { mutableStateOf<ConnectorDialog?>(null) }
    var status by remember { mutableStateOf<Int?>(null) }
    val enabled = !busy && !pickingContact && pendingPermission == null && dialog == null

    fun show(result: ConnectorReadResult, action: ConnectorAction? = null) {
        val refresh = action as? ConnectorAction.Refresh
        when (result) {
            is ConnectorReadResult.Found -> dialog = ConnectorDialog.Review(result.snapshot, action?.kind)
            is ConnectorReadResult.CalendarChoices -> dialog = ConnectorDialog.Calendar(result)
            ConnectorReadResult.Deleted -> {
                if (refresh?.saved == true) dialog = ConnectorDialog.Missing(refresh.source)
                else status = R.string.memory_connector_source_gone
            }
            ConnectorReadResult.Empty -> status = R.string.memory_connector_empty
            ConnectorReadResult.Denied -> status = R.string.memory_connector_denied
            ConnectorReadResult.Unavailable -> status = R.string.memory_connector_unavailable
        }
    }

    fun run(action: ConnectorAction) {
        busy = true
        status = null
        scope.launch {
            try {
                val result = when (action) {
                    is ConnectorAction.Calendar -> reader.readCalendar(action.day, action.zone)
                    is ConnectorAction.Health -> reader.readHealth(action.kind, action.day, action.zone)
                    is ConnectorAction.Refresh -> reader.refresh(action.source)
                }
                show(result, action)
            } finally {
                busy = false
            }
        }
    }

    val requestPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingPermission
        pendingPermission = null
        if (action != null) {
            if (granted && reader.hasAccess(action.kind)) run(action)
            else status = R.string.memory_connector_denied
        }
    }

    val pickContact = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (pickingContact) {
            pickingContact = false
            val uri = result.data?.data
            when {
                result.resultCode != Activity.RESULT_OK -> status = R.string.memory_connector_cancelled
                uri == null -> status = R.string.memory_connector_unavailable
                else -> {
                    busy = true
                    scope.launch {
                        try {
                            show(reader.readPickedContact(uri))
                        } finally {
                            busy = false
                        }
                    }
                }
            }
        }
    }

    fun start(action: ConnectorAction) {
        status = null
        if ((action.kind == ConnectorKind.STEPS || action.kind == ConnectorKind.SLEEP) && !reader.healthAvailable()) {
            status = R.string.memory_connector_health_unavailable
        } else if (reader.hasAccess(action.kind)) {
            run(action)
        } else {
            dialog = ConnectorDialog.Permission(action)
        }
    }

    LaunchedEffect(accessRevision) {
        val kind = when (val shown = dialog) {
            is ConnectorDialog.Calendar -> ConnectorKind.CALENDAR_EVENT
            is ConnectorDialog.Review -> shown.requiredKind
            is ConnectorDialog.Missing -> shown.source.kind
            else -> null
        }
        if (kind != null && !reader.hasAccess(kind)) {
            dialog = null
            status = R.string.memory_connector_denied
        }
    }

    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        SettingsPanel {
            Text(stringResource(R.string.memory_connector_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.memory_connector_privacy))
            AlphaButton(enabled = enabled, outlined = true, onClick = {
                status = null
                pickingContact = true
                try {
                    pickContact.launch(Intent(Intent.ACTION_PICK).setType(Contacts.CONTENT_TYPE))
                } catch (_: ActivityNotFoundException) {
                    pickingContact = false
                    status = R.string.memory_connector_unavailable
                } catch (_: SecurityException) {
                    pickingContact = false
                    status = R.string.memory_connector_unavailable
                }
            }) { Text(stringResource(R.string.memory_connector_contact)) }
            AlphaButton(enabled = enabled, outlined = true, onClick = {
                val zone = ZoneId.systemDefault()
                start(ConnectorAction.Calendar(LocalDate.now(zone), zone))
            }) { Text(stringResource(R.string.memory_connector_calendar)) }

            Text(stringResource(R.string.memory_connector_health), style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(!yesterday, { yesterday = false }, { Text(stringResource(R.string.memory_connector_today)) }, enabled = enabled)
                FilterChip(yesterday, { yesterday = true }, { Text(stringResource(R.string.memory_connector_yesterday)) }, enabled = enabled)
            }
            for (kind in listOf(ConnectorKind.STEPS, ConnectorKind.SLEEP)) {
                AlphaButton(enabled = enabled, outlined = true, onClick = {
                    val zone = ZoneId.systemDefault()
                    val day = LocalDate.now(zone)
                    start(ConnectorAction.Health(kind, if (yesterday) day.minusDays(1) else day, zone))
                }) { Text(stringResource(if (kind == ConnectorKind.STEPS) R.string.memory_connector_read_steps
                    else R.string.memory_connector_read_sleep)) }
            }
            if (busy) Text(stringResource(R.string.memory_connector_loading))
            status?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.onSurfaceVariant) }
            if (status == R.string.memory_connector_denied) {
                TextButton(onClick = {
                    try {
                        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.fromParts("package", context.packageName, null)))
                    } catch (_: ActivityNotFoundException) {
                        status = R.string.memory_connector_unavailable
                    } catch (_: SecurityException) {
                        status = R.string.memory_connector_unavailable
                    }
                }) { Text(stringResource(R.string.memory_connector_open_settings)) }
            }
        }

        if (savedSources.isNotEmpty()) SettingsPanel {
            Text(stringResource(R.string.memory_connector_refresh_title), style = MaterialTheme.typography.titleMedium)
            savedSources.distinct().forEach { source ->
                val label = savedSourceLabels[source] ?: stringResource(source.kind.labelResource)
                ListItem(headlineContent = { Text(label) }, trailingContent = {
                    TextButton(enabled = enabled, onClick = { start(ConnectorAction.Refresh(source, saved = true)) }) {
                        Text(stringResource(R.string.memory_connector_refresh))
                    }
                })
            }
        }
    }

    val dismiss = { dialog = null }
    when (val shown = dialog) {
        is ConnectorDialog.Permission -> ConnectorConfirmation(
            title = R.string.memory_connector_permission,
            confirm = R.string.memory_connector_continue,
            dismiss = dismiss,
            onConfirm = {
                dialog = null
                pendingPermission = shown.action
                try {
                    requestPermission.launch(shown.action.kind.permission)
                } catch (_: ActivityNotFoundException) {
                    pendingPermission = null
                    status = R.string.memory_connector_unavailable
                } catch (_: SecurityException) {
                    pendingPermission = null
                    status = R.string.memory_connector_denied
                }
            },
        ) { Text(stringResource(shown.action.kind.rationaleResource)) }

        is ConnectorDialog.Calendar -> AlertDialog(
            onDismissRequest = dismiss,
            title = { Text(stringResource(R.string.memory_connector_choose_event)) },
            text = {
                LazyColumn(Modifier.heightIn(max = 360.dp)) {
                    if (shown.result.limited) item { Text(stringResource(R.string.memory_connector_event_limit, CALENDAR_LIMIT)) }
                    items(shown.result.choices, key = { it.source.id }) { choice ->
                        TextButton(onClick = {
                            dialog = null
                            start(ConnectorAction.Refresh(choice.source, saved = choice.source in savedSources))
                        }) { Text(stringResource(R.string.memory_connector_event_text, choice.label, choice.date)) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        )

        is ConnectorDialog.Review -> ConnectorConfirmation(
            title = R.string.memory_connector_review,
            confirm = if (shown.snapshot.source in savedSources) R.string.memory_connector_update else R.string.memory_connector_save,
            dismiss = dismiss,
            onConfirm = {
                dialog = null
                if (shown.requiredKind != null && !reader.hasAccess(shown.requiredKind)) {
                    status = R.string.memory_connector_denied
                } else {
                    onSnapshot(shown.snapshot)
                }
            },
        ) { Text(shown.snapshot.text) }

        is ConnectorDialog.Missing -> ConnectorConfirmation(
            title = R.string.memory_connector_source_gone,
            confirm = R.string.memory_connector_remove,
            dismiss = dismiss,
            onConfirm = {
                dialog = null
                if (!reader.hasAccess(shown.source.kind)) status = R.string.memory_connector_denied
                else if (shown.source in savedSources) onSourceDeleted(shown.source)
            },
        ) { Text(stringResource(R.string.memory_connector_remove_explanation)) }

        null -> Unit
    }
}

private sealed interface ConnectorAction {
    val kind: ConnectorKind

    data class Calendar(val day: LocalDate, val zone: ZoneId) : ConnectorAction {
        override val kind = ConnectorKind.CALENDAR_EVENT
    }

    data class Health(override val kind: ConnectorKind, val day: LocalDate, val zone: ZoneId) : ConnectorAction

    data class Refresh(val source: ConnectorSource, val saved: Boolean) : ConnectorAction {
        override val kind get() = source.kind
    }
}

private sealed interface ConnectorDialog {
    data class Permission(val action: ConnectorAction) : ConnectorDialog
    data class Review(val snapshot: ConnectorSnapshot, val requiredKind: ConnectorKind?) : ConnectorDialog
    data class Calendar(val result: ConnectorReadResult.CalendarChoices) : ConnectorDialog
    data class Missing(val source: ConnectorSource) : ConnectorDialog
}

@Composable
private fun ConnectorConfirmation(
    title: Int,
    confirm: Int,
    dismiss: () -> Unit,
    onConfirm: () -> Unit,
    text: @Composable () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(stringResource(title)) },
        text = text,
        dismissButton = { TextButton(onClick = dismiss) { Text(stringResource(R.string.cancel)) } },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(confirm)) } },
    )
}

private val ConnectorKind.labelResource: Int
    get() = when (this) {
        ConnectorKind.CONTACT -> R.string.memory_connector_contact_label
        ConnectorKind.CALENDAR_EVENT -> R.string.memory_connector_event
        ConnectorKind.STEPS -> R.string.health_steps
        ConnectorKind.SLEEP -> R.string.health_sleep
    }

private val ConnectorKind.rationaleResource: Int
    get() = when (this) {
        ConnectorKind.CONTACT -> R.string.memory_connector_contact_permission
        ConnectorKind.CALENDAR_EVENT -> R.string.memory_connector_calendar_permission
        ConnectorKind.STEPS -> R.string.memory_connector_steps_permission
        ConnectorKind.SLEEP -> R.string.memory_connector_sleep_permission
    }
