package com.alpha.assistant.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R

@Composable internal fun PrivacyPanel(model: ShellViewModel, settings: (SettingsSection) -> Unit, guide: () -> Unit, close: () -> Unit) {
    val provider = model.accountProvider
    AlertDialog(onDismissRequest = close,
        title = { Text(stringResource(R.string.res_privacy)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                StatusLine(Glyph.Lock, MaterialTheme.colorScheme.onSurface, stringResource(R.string.res_privacy_local))
                StatusLine(Glyph.Cloud, MaterialTheme.colorScheme.onSurface,
                    if (provider == null) stringResource(R.string.res_privacy_missing) else stringResource(R.string.res_privacy_cloud, provider.displayName))
                StatusLine(Glyph.Mic, MaterialTheme.colorScheme.onSurface, voiceProcessing(model))
                StatusLine(Glyph.Shield, MaterialTheme.colorScheme.onSurface, stringResource(R.string.res_device_scope))
                GoalToggle(model)
                if (model.onboarding) TextButton(onClick = guide) { Text(stringResource(R.string.res_guide)) }
                TextButton(onClick = { settings(SettingsSection.Ai) }) { Text(stringResource(R.string.settings_ai)) }
                TextButton(onClick = { settings(SettingsSection.Voice) }) { Text(stringResource(R.string.settings_voice)) }
                TextButton(onClick = { settings(SettingsSection.Access) }) { Text(stringResource(R.string.res_permissions)) }
            }
        },
        confirmButton = { TextButton(onClick = close) { Text(stringResource(R.string.understood)) } })
}

/** True while the phone has no network with a checked connection. */
@Composable internal fun rememberOffline(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(ConnectivityManager::class.java) }
    fun offline() = manager.getNetworkCapabilities(manager.activeNetwork)
        ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) != true
    var unavailable by remember(manager) { mutableStateOf(offline()) }
    DisposableEffect(manager) {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                unavailable = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }
            // The default network is lost only if no other one takes its place. A query from here can still return the lost one.
            override fun onLost(network: Network) { unavailable = true }
        }
        manager.registerDefaultNetworkCallback(callback)
        onDispose { manager.unregisterNetworkCallback(callback) }
    }
    return unavailable
}

@Composable internal fun OfflineNotice() {
    val context = LocalContext.current
    if (rememberOffline()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.res_offline), Modifier.weight(1f).then(PoliteLiveRegion), style = AlphaStyle.small)
            TextButton(onClick = {
                runCatching { context.startActivity(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)) }
                    .recoverCatching { context.startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
            }) { Text(stringResource(R.string.res_reconnect)) }
        }
    }
}
