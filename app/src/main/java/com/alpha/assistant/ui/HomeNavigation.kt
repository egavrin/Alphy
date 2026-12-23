package com.alpha.assistant.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.tools.WholeWordAutoSize

internal enum class Home(val destination: ShellDestination?, val label: Int, val icon: Glyph?) {
    Assistant(null, R.string.res_assistant, null),
    Memory(ShellDestination.Memory, R.string.res_memory, Glyph.Layers),
    Workspace(ShellDestination.Workspace, R.string.res_workspace, Glyph.Folder),
}

@Composable internal fun HomeNavigation(
    destination: ShellDestination?, rail: Boolean, navigate: (ShellDestination?) -> Unit, shortRail: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val large = LocalDensity.current.fontScale > 1.15f
    @Composable fun Destination(home: Home, modifier: Modifier) {
        val active = destination == home.destination
        val tint = if (active) ResonanceContext.Chat.foreground(isSystemInDarkTheme()) else colors.onSurface
        val label = stringResource(home.label)
        val item = modifier.clip(AlphaStyle.block).selectable(active, role = Role.Tab) {
            if (!active) navigate(home.destination)
        }
        @Composable fun Symbol() {
            if (home.icon == null) Resonance(Modifier.size(24.dp), tint = tint)
            else AlphaIcon(home.icon, Modifier.size(24.dp), color = tint)
        }
        if (rail && !large) {
            Row(item.fillMaxWidth().heightIn(min = 52.dp)
                .then(if (active) Modifier.background(colors.primaryContainer) else Modifier)
                .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Symbol()
                Text(label, color = tint, style = if (active) AlphaStyle.label else AlphaStyle.body)
            }
        } else {
            Column(item.heightIn(min = 64.dp).padding(horizontal = 2.dp, vertical = 5.dp),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Symbol()
                // A third of a narrow screen has no room for «Ассистент» in the largest font, and a word must not break.
                Text(label, style = AlphaStyle.small, color = tint, textAlign = TextAlign.Center,
                    autoSize = WholeWordAutoSize(AlphaStyle.fitFloor, AlphaStyle.small.fontSize))
                Box(Modifier.width(58.dp).height(3.dp).clip(AlphaStyle.pill)
                    .then(if (active) Modifier.background(tint) else Modifier))
            }
        }
    }
    if (rail) {
        Column(Modifier.testTag("home-rail").width(if (large) 152.dp else 178.dp).fillMaxHeight().verticalScroll(rememberScrollState())
            .padding(horizontal = 10.dp, vertical = if (shortRail) 8.dp else 26.dp).selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(7.dp, if (shortRail) Alignment.CenterVertically else Alignment.Top)) {
            if (!shortRail) Row(Modifier.padding(start = 10.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Resonance(Modifier.size(32.dp))
                if (!large) Text(stringResource(R.string.app_name), style = AlphaStyle.readingTitle)
            }
            Home.entries.forEach { Destination(it, Modifier.fillMaxWidth()) }
        }
    } else {
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 4.dp, vertical = 4.dp)) {
            Home.entries.forEach { Destination(it, Modifier.weight(1f)) }
        }
    }
}
