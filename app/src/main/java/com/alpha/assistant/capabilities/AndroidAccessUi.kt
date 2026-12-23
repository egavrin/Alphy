package com.alpha.assistant.capabilities

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.app.NotificationManager
import android.app.role.RoleManager
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.app.ActivityCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.assistant.R
import com.alpha.assistant.network.ui.MiniAppNetworkAccessHost
import com.alpha.assistant.network.ui.MiniAppNetworkAccessSection
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaIcon
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.ui.Glyph
import com.alpha.assistant.ui.PoliteLiveRegion
import com.alpha.assistant.ui.StatusLine
import com.alpha.assistant.ui.SettingsDisclosure
import com.alpha.assistant.ui.SettingsHeading
import com.alpha.assistant.ui.SettingsPanel

private fun Context.activity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.activity()
    else -> null
}

@Composable internal fun platformAccessRevision(): Int {
    var revision by remember { mutableIntStateOf(0) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) revision++ }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    return revision
}

@Composable internal fun AndroidPermissionControl(title: String, permissions: List<String>, feature: String? = null,
    @StringRes partial: Int = R.string.access_partial, onChanged: () -> Unit = {}, divider: Boolean = true) {
    val context = LocalContext.current
    val revision = platformAccessRevision()
    var resultRevision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<Int?>(null) }
    val asked = remember { context.getSharedPreferences("android-access-requests", Context.MODE_PRIVATE) }
    val available = feature == null || context.packageManager.hasSystemFeature(feature)
    val granted = remember(revision, resultRevision) { permissions.filter { context.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED } }
    val missing = permissions - granted.toSet()
    val blocked = missing.any { asked.getBoolean(it, false) && context.activity()?.let { activity -> !ActivityCompat.shouldShowRequestPermissionRationale(activity, it) } == true }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { resultRevision++; onChanged() }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        when {
            !available -> StatusLine(Glyph.Shield, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.access_no_hardware))
            missing.isEmpty() -> StatusLine(Glyph.Check, MaterialTheme.colorScheme.primary, stringResource(R.string.access_granted))
            granted.isNotEmpty() -> StatusLine(Glyph.Shield, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(partial))
            blocked -> StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, stringResource(R.string.access_blocked))
            missing.any { asked.getBoolean(it, false) } -> StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, stringResource(R.string.access_denied))
            else -> StatusLine(Glyph.Shield, MaterialTheme.colorScheme.onSurfaceVariant, stringResource(R.string.access_not_asked))
        }
        if (available && missing.isNotEmpty()) TextButton(onClick = {
            asked.edit().apply { permissions.forEach { putBoolean(it, true) } }.apply()
            runCatching { request.launch(permissions.toTypedArray()) }.onFailure { error = R.string.access_request_failed }
        }) { Text(stringResource(R.string.access_request)) }
        TextButton(onClick = {
            runCatching { context.startActivity(appDetails(context)) }
                .onFailure { error = R.string.access_app_settings_failed }
        }) { Text(stringResource(R.string.access_app_settings)) }
        error?.let { StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, stringResource(it), PoliteLiveRegion) }
    }
    if (divider) HorizontalDivider()
}

/** The access page of Settings, inside its scroll container. */
@Composable internal fun AccessSettings(network: MiniAppNetworkAccessHost?, hidden: (String) -> Boolean) {
    val context = LocalContext.current
    var openFailed by remember { mutableStateOf(false) }
    AndroidAccessOverview()
    SettingsPanel {
        MiniAppNetworkAccessSection(network, showDisclosure = true, hidden)
        Text(stringResource(R.string.access_note), style = AlphaStyle.small)
    }
    SettingsPanel {
        SettingsHeading(R.string.automations)
        com.alpha.assistant.automations.AutomationDeviceSettings()
    }
    AlphaButton(onClick = { openFailed = runCatching { context.startActivity(appDetails(context)) }.isFailure },
        Modifier.fillMaxWidth(), outlined = true) { Text(stringResource(R.string.access_system_settings), textAlign = TextAlign.Center) }
    if (openFailed) StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, stringResource(R.string.access_app_settings_failed), PoliteLiveRegion)
}

internal fun appDetails(context: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))

/** The groups of the accesses in the order of the page: the ones that the person can still decide on come first. */
private enum class AccessGroup(@param:StringRes val title: Int, @param:StringRes val state: Int) {
    OPEN(R.string.access_group_open, R.string.access_state_off),
    GRANTED(R.string.access_group_granted, R.string.access_state_on),
    ABSENT(R.string.access_group_absent, R.string.access_state_absent),
}

/** One access of Android: what Alphy uses it for, its state, and the one action of its row. */
private class Access(val glyph: Glyph, @param:StringRes val title: Int, @param:StringRes val purpose: Int, val group: AccessGroup,
    @param:StringRes val state: Int = group.state, val open: () -> Unit)

/** One row for each access of Android, in groups. The caller gives the column. */
@Composable fun AndroidAccessOverview() {
    val context = LocalContext.current
    val revision = platformAccessRevision()
    var refresh by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val page = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { refresh++ }
    fun open(intent: Intent) { failed = runCatching { page.launch(intent) }.isFailure }
    val asked = remember { context.getSharedPreferences("android-access-requests", Context.MODE_PRIVATE) }
    fun silent(permissions: List<String>) = context.activity()?.let { activity ->
        permissions.none { ActivityCompat.shouldShowRequestPermissionRationale(activity, it) } } == true
    // Android shows no dialog after repeated refusals, so its page follows a request that nobody saw.
    var fallback by remember { mutableStateOf<Pair<List<String>, Intent>?>(null) }
    val request = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
        refresh++
        fallback?.let { (missing, settings) -> if (missing.none { results[it] == true } && silent(missing)) open(settings) }
        fallback = null
    }
    fun ask(permissions: List<String>, missing: List<String>, settings: Intent) {
        fallback = (missing to settings).takeIf { missing.any { asked.getBoolean(it, false) } && silent(missing) }
        asked.edit().apply { permissions.forEach { putBoolean(it, true) } }.apply()
        failed = runCatching { request.launch(permissions.toTypedArray()) }.isFailure
    }
    // Reading these values on resume and after each request keeps Android as the source of truth.
    val accesses = remember(revision, refresh) {
        val packages = context.packageManager
        val notifications = context.getSystemService(NotificationManager::class.java)
        val details = appDetails(context)
        val notificationSettings = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        val location = listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)
        fun granted(permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
        fun permission(glyph: Glyph, title: Int, purpose: Int, permissions: List<String>, feature: String? = null,
            partial: Int = R.string.access_state_off, settings: Intent = details): Access {
            val missing = permissions.filterNot(::granted)
            return when {
                feature != null && !packages.hasSystemFeature(feature) -> Access(glyph, title, purpose, AccessGroup.ABSENT) {}
                missing.isEmpty() -> Access(glyph, title, purpose, AccessGroup.GRANTED) { open(settings) }
                else -> Access(glyph, title, purpose, AccessGroup.OPEN, if (missing.size < permissions.size) partial else R.string.access_state_off) {
                    ask(permissions, missing, settings)
                }
            }
        }
        fun setting(glyph: Glyph, title: Int, purpose: Int, on: Boolean, intent: Intent) =
            Access(glyph, title, purpose, if (on) AccessGroup.GRANTED else AccessGroup.OPEN) { open(intent) }
        listOfNotNull(
            permission(Glyph.Mic, R.string.access_microphone, R.string.access_microphone_purpose, listOf(Manifest.permission.RECORD_AUDIO), PackageManager.FEATURE_MICROPHONE),
            permission(Glyph.Bell, R.string.access_notifications_title, R.string.access_notifications_purpose,
                listOf(Manifest.permission.POST_NOTIFICATIONS), settings = notificationSettings),
            permission(Glyph.Calendar, R.string.access_calendar, R.string.access_calendar_purpose, listOf(Manifest.permission.READ_CALENDAR)),
            permission(Glyph.Compose, R.string.access_owned_calendar, R.string.access_owned_calendar_purpose,
                listOf(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR), partial = R.string.access_state_read_only),
            permission(Glyph.Camera, R.string.access_camera, R.string.access_camera_purpose, listOf(Manifest.permission.CAMERA), PackageManager.FEATURE_CAMERA_ANY),
            permission(Glyph.Target, R.string.access_location, R.string.access_location_purpose, location, PackageManager.FEATURE_LOCATION,
                partial = R.string.access_state_approximate),
            when {
                !packages.hasSystemFeature(PackageManager.FEATURE_LOCATION) || granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION) ->
                    permission(Glyph.Repeat, R.string.access_background_title, R.string.access_background_purpose,
                        listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION), PackageManager.FEATURE_LOCATION)
                location.none(::granted) -> Access(Glyph.Repeat, R.string.access_background_title, R.string.access_background_needs_location, AccessGroup.OPEN) {
                    ask(location, location, details)
                }
                // Android answers this request with its own page and gives no result for a visit without a choice, so the next tap opens the page of the app.
                else -> Access(Glyph.Repeat, R.string.access_background_title, R.string.access_background_purpose, AccessGroup.OPEN) {
                    val background = listOf(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                    if (asked.getBoolean(background.single(), false)) open(details) else ask(background, background, details)
                }
            },
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) permission(Glyph.Link, R.string.access_local_network,
                R.string.access_local_network_purpose, listOf(Manifest.permission.ACCESS_LOCAL_NETWORK)) else null,
            setting(Glyph.Alarm, R.string.access_exact_title, R.string.access_exact_purpose,
                context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms(),
                Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.fromParts("package", context.packageName, null))),
            setting(Glyph.Filter, R.string.access_listener_title, R.string.access_listener_purpose, notifications.isNotificationListenerAccessGranted(
                ComponentName(context, com.alpha.assistant.automations.AutomationNotificationListener::class.java)),
                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)),
            setting(Glyph.Voice, R.string.assistant_title, R.string.access_assistant_purpose,
                context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true, Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)),
        )
    }
    if (failed) StatusLine(Glyph.Close, MaterialTheme.colorScheme.error, stringResource(R.string.access_window_failed), PoliteLiveRegion)
    for (group in AccessGroup.entries) {
        val rows = accesses.filter { it.group == group }
        if (rows.isNotEmpty()) SettingsPanel {
            SettingsHeading(group.title)
            Column { for (row in rows) AccessRow(row) }
        }
    }
    SettingsDisclosure(R.string.settings_access_scope) {
        Column(verticalArrangement = Arrangement.spacedBy(AlphaStyle.space2)) {
            Text(stringResource(R.string.access_intro), style = AlphaStyle.small)
            Text(stringResource(R.string.access_scope_note), style = AlphaStyle.small)
        }
    }
}

@Composable private fun AccessRow(access: Access) {
    val colors = MaterialTheme.colorScheme
    // A large font needs the width of the row for the words, so the state goes under them.
    val below = LocalDensity.current.fontScale >= 1.3f
    @Composable fun State() = Text(stringResource(access.state), style = AlphaStyle.small,
        color = if (access.group == AccessGroup.GRANTED) colors.primary else colors.onSurfaceVariant)
    Row(Modifier.fillMaxWidth().clickable(enabled = access.group != AccessGroup.ABSENT, role = Role.Button, onClick = access.open)
        .heightIn(min = 55.dp).padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        AlphaIcon(access.glyph, Modifier.size(24.dp), color = colors.onSurface)
        Column(Modifier.weight(1f)) {
            Text(stringResource(access.title), style = AlphaStyle.label)
            Text(stringResource(access.purpose), style = AlphaStyle.small, color = colors.onSurfaceVariant)
            if (below) State()
        }
        if (!below) State()
    }
}

/** The assistant role is not requestable, so the row opens the Android assistant settings and tells the user to pick Alphy there. */
@Composable fun AssistantSettingsRow() {
    val context = LocalContext.current
    val revision = platformAccessRevision()
    val selected = remember(revision) { context.getSystemService(RoleManager::class.java)?.isRoleHeld(RoleManager.ROLE_ASSISTANT) == true }
    var openFailed by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Surface(shape = MaterialTheme.shapes.small, color = colors.surfaceContainerHigh) {
                Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) { AlphaIcon(Glyph.Mic) }
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SettingsHeading(R.string.assistant_title)
                if (selected) StatusLine(Glyph.Check, colors.primary, stringResource(R.string.assistant_selected))
                else Text(stringResource(R.string.assistant_not_selected), color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.labelMedium)
            }
        }
        Text(stringResource(R.string.assistant_invoke_hint))
        AlphaButton(modifier = Modifier.fillMaxWidth(), onClick = {
            openFailed = try { context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)); false } catch (_: ActivityNotFoundException) { true }
        }) { Text(stringResource(R.string.assistant_open), textAlign = TextAlign.Center) }
        if (openFailed) StatusLine(Glyph.Close, colors.error, stringResource(R.string.assistant_open_failed), PoliteLiveRegion)
        HorizontalDivider()
        Text(stringResource(R.string.assistant_pick_hint), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.assistant_device_hint), style = MaterialTheme.typography.bodySmall)
    }
}
