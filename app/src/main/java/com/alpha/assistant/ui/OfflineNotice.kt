package com.alpha.assistant.ui

import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R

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
