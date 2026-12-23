package com.alpha.assistant.ui

import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.alpha.assistant.R
import com.alpha.assistant.memory.DirectoryRow
import com.alpha.assistant.memory.accessGlyph
import com.alpha.assistant.memory.accessStatus

/** «Данные и сервисы»: what leaves the phone, and who gets it. */
@Composable internal fun DataSettings(model: ShellViewModel, openAccess: () -> Unit, guide: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    AlphaCard {
        DirectoryRow(accessGlyph(model.memoryPage), stringResource(R.string.access_title), accessStatus(model.memoryPage), onClick = openAccess)
    }
    SettingsPanel {
        StatusLine(Glyph.Cloud, ink, model.accountProvider?.let { stringResource(R.string.res_privacy_cloud, it.displayName) }
            ?: stringResource(R.string.res_privacy_missing))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine(Glyph.Mic, ink, voiceProcessing(model))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        StatusLine(Glyph.Shield, ink, stringResource(R.string.res_device_scope))
    }
    if (model.onboarding) TextButton(onClick = guide) { Text(stringResource(R.string.res_guide)) }
}
