package com.alpha.assistant.memory

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*
import java.text.DateFormat
import java.util.Date

@Composable internal fun rememberMemoryImport(state: MemoryPageState, show: () -> Unit = {}): (Uri?) -> Unit {
    fun review(uri: Uri) {
        show()
        state.importDocument(uri)
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && uri != null) review(uri)
    }
    return { selected ->
        if (selected != null) review(selected)
        else picker.launch(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "text/markdown", "text/x-markdown", "application/pdf"))
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        })
    }
}

private val MemoryKind.label get() = when (this) {
    MemoryKind.PERSONAL -> R.string.res_personal
    MemoryKind.PREFERENCE -> R.string.res_preferences
    MemoryKind.HEALTH -> R.string.res_health
    MemoryKind.DOCUMENT -> R.string.res_documents
}

private val MemoryKind.icon get() = when (this) {
    MemoryKind.PERSONAL -> Glyph.Notebook
    MemoryKind.PREFERENCE -> Glyph.Settings
    MemoryKind.HEALTH -> Glyph.Heart
    MemoryKind.DOCUMENT -> Glyph.File
}

@Composable private fun date(fact: MemoryFact): String {
    if (fact.savedAt == 0L) return stringResource(R.string.res_unknown_date)
    val locale = LocalConfiguration.current.locales[0]
    return remember(fact.savedAt, locale) { DateFormat.getDateInstance(DateFormat.MEDIUM, locale).format(Date(fact.savedAt)) }
}

@Composable internal fun MemoryKindMenu(
    kind: MemoryKind?,
    choose: (MemoryKind) -> Unit,
    enabled: Boolean,
    allowDocument: Boolean,
    clear: (() -> Unit)? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { expanded = true }, enabled = enabled) {
            AlphaIcon(if (clear == null) kind?.icon ?: Glyph.Notebook else Glyph.Filter, Modifier.size(18.dp), accent = true)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(kind?.label ?: R.string.res_all))
            AlphaIcon(Glyph.Down, Modifier.size(18.dp), accent = true)
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            if (clear != null) DropdownMenuItem(text = { Text(stringResource(R.string.res_all)) },
                onClick = { expanded = false; clear() })
            MemoryKind.entries.filter { it != MemoryKind.DOCUMENT || allowDocument }.forEach { item ->
                DropdownMenuItem(text = { Text(stringResource(item.label)) },
                    leadingIcon = { AlphaIcon(item.icon) },
                    onClick = { expanded = false; choose(item) })
            }
        }
    }
}

@Composable private fun LocalBadge() {
    val tint = ResonanceContext.Chat.foreground(isSystemInDarkTheme())
    Row(Modifier.clip(AlphaStyle.pill).background(MaterialTheme.colorScheme.primaryContainer)
        .padding(horizontal = 10.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        AlphaIcon(Glyph.Lock, Modifier.size(16.dp), color = tint)
        Text(stringResource(R.string.res_local_only), style = AlphaStyle.small, color = tint)
    }
}

@Composable internal fun MemoryLibrary(state: MemoryPageState, ask: (MemoryFact?) -> Unit, scroll: LazyListState) {
    val facts = state.facts
    val query = state.query.trim()
    val filter = state.filter
    val visible = remember(facts, query, filter) {
        facts.orEmpty().filter {
            (filter == null || it.kind == filter || filter == MemoryKind.DOCUMENT && it.attachment != null) &&
                (query.isBlank() || it.text.contains(query, true) || it.attachment?.name?.contains(query, true) == true ||
                    it.attachment?.text?.contains(query, true) == true)
        }
    }
    val import = rememberMemoryImport(state)
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val density = LocalDensity.current
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val target = state.exportTarget
        state.exportTarget = null
        if (uri != null && target != null) state.export(target, uri)
    }
    if (state.exportWarning) {
        val name = stringResource(R.string.res_export_file)
        fun dismiss() { state.exportWarning = false; state.exportTarget = null }
        AlertDialog(onDismissRequest = ::dismiss, title = { Text(stringResource(R.string.res_export)) },
            text = { Text(stringResource(R.string.res_export_warning)) },
            dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton(onClick = { state.exportWarning = false; export.launch(name) }) {
                Text(stringResource(R.string.res_export))
            } })
    }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 510.dp && density.fontScale <= 1.3f && maxHeight >= 360.dp
        val selected = visible.find { it.id == state.selectedId } ?: visible.firstOrNull()?.takeIf { wide }
        val showList = wide || selected == null
        BackHandler(!wide && selected != null && state.deleteTarget == null && !state.busy) { state.selectedId = null }
        val inset = if (wide) 14.dp else 20.dp
        Row(Modifier.fillMaxSize().padding(vertical = if (wide) 8.dp else 0.dp)) {
            if (showList) {
                val listArea = if (wide) Modifier.fillMaxWidth(0.42f).clip(AlphaStyle.card).background(colors.surfaceContainer)
                    else Modifier.fillMaxWidth()
                LazyColumn(listArea.fillMaxHeight(), state = scroll,
                    contentPadding = PaddingValues(horizontal = inset, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(if (wide) 6.dp else 10.dp)) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(stringResource(R.string.res_your_memory), Modifier.weight(1f).semantics { heading() },
                                style = AlphaStyle.readingTitle)
                            var add by remember { mutableStateOf(false) }
                            Box {
                                val label = stringResource(R.string.res_list_menu)
                                IconButton(onClick = { add = true }, enabled = !state.busy,
                                    modifier = Modifier.semantics { contentDescription = label }) {
                                    AlphaIcon(Glyph.Plus, accent = true)
                                }
                                DropdownMenu(add, { add = false }) {
                                    DropdownMenuItem(text = { Text(stringResource(R.string.memory_add)) }, leadingIcon = { AlphaIcon(Glyph.Compose) },
                                        onClick = { add = false; state.openEditor() })
                                    DropdownMenuItem(text = { Text(stringResource(R.string.res_import_short)) }, leadingIcon = { AlphaIcon(Glyph.Clip) },
                                        onClick = { add = false; import(null) })
                                }
                            }
                        }
                    }
                    item {
                        val search = stringResource(R.string.res_search_memory)
                        AlphaField(value = state.query, onValueChange = { state.query = it; state.selectedId = null },
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = search },
                            placeholder = { Text(search, style = AlphaStyle.small) }, singleLine = true,
                            leadingIcon = { AlphaIcon(Glyph.Search, Modifier.size(20.dp)) },
                            trailingIcon = if (state.query.isEmpty()) null else ({
                                val clear = stringResource(R.string.res_clear_search)
                                IconButton(onClick = { state.query = "" }, modifier = Modifier.semantics { contentDescription = clear }) {
                                    AlphaIcon(Glyph.Close)
                                }
                            }))
                    }
                    item {
                        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                            verticalArrangement = Arrangement.Center) {
                            Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterStart) { LocalBadge() }
                            if (!wide) MemoryKindMenu(filter, { state.filter = it; state.selectedId = null }, !state.busy, true) {
                                state.filter = null; state.selectedId = null
                            }
                        }
                    }
                    if (wide && !facts.isNullOrEmpty() && query.isEmpty()) {
                        items(MemoryKind.entries) { kind ->
                            val active = state.filter == kind
                            Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).selectable(active) {
                                state.filter = kind.takeUnless { active }; state.selectedId = null
                            }.heightIn(min = 48.dp).padding(horizontal = 10.dp), verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                AlphaIcon(kind.icon, accent = active)
                                Text(stringResource(kind.label), Modifier.weight(1f), style = AlphaStyle.body)
                                AlphaIcon(if (active) Glyph.Check else Glyph.Chevron, Modifier.size(18.dp))
                            }
                        }
                        item { HorizontalDivider(Modifier.padding(vertical = 10.dp)) }
                        item { Text(stringResource(R.string.res_recent), style = AlphaStyle.label, color = colors.onSurfaceVariant) }
                    }
                    if (selected == null) state.notice?.let { label -> item { MemoryNotice(label) } }
                    when {
                        state.importing -> item { ImportStatus(state) }
                        state.loadFailed -> item { MemoryLoadFailure(state) }
                        facts == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        facts.isEmpty() -> item {
                            Column(Modifier.fillMaxWidth().padding(vertical = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(stringResource(R.string.memory_empty), style = AlphaStyle.heading)
                                Text(stringResource(R.string.res_record_empty), color = colors.onSurfaceVariant)
                                AlphaButton({ state.openEditor() }, enabled = !state.busy) { Text(stringResource(R.string.memory_add)) }
                                TextButton({ import(null) }, enabled = !state.busy) { Text(stringResource(R.string.res_import_short)) }
                                Text(stringResource(R.string.res_import_hint), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                            }
                        }
                        visible.isEmpty() -> item { Text(stringResource(R.string.res_no_matches)) }
                        else -> {
                            items(visible, key = { it.id }) { fact ->
                                val active = selected?.id == fact.id
                                val tint = when {
                                    active -> colors.primaryContainer
                                    wide -> colors.surfaceContainer
                                    else -> colors.surfaceContainer
                                }
                                Row(Modifier.fillMaxWidth().clip(AlphaStyle.card).background(tint)
                                    .selectable(active, role = Role.Button) { state.selectedId = fact.id; focus.clearFocus() }
                                    .padding(horizontal = if (wide) 10.dp else 16.dp, vertical = if (wide) 12.dp else 16.dp),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    AlphaIcon(fact.kind.icon, Modifier.size(if (wide) 22.dp else 27.dp), accent = active)
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                        Text(fact.title, style = if (wide) AlphaStyle.label else AlphaStyle.heading,
                                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                                        Text(date(fact), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                                    }
                                    if (active) AlphaIcon(Glyph.Check, Modifier.size(18.dp), accent = true)
                                }
                            }
                            item {
                                TextButton(onClick = { ask(null) }) {
                                    AlphaIcon(Glyph.Chat, Modifier.size(18.dp), accent = true)
                                    Spacer(Modifier.width(8.dp))
                                    Text(stringResource(R.string.res_try_local))
                                }
                            }
                        }
                    }
                }
            }
            if (wide) VerticalDivider(color = colors.outlineVariant)
            if (wide || selected != null) {
                Box(Modifier.weight(1f).fillMaxHeight().then(
                    if (wide) Modifier.clip(AlphaStyle.card).background(colors.surfaceContainer) else Modifier),
                    contentAlignment = Alignment.Center) {
                    when {
                        state.importing && !showList -> ImportStatus(state)
                        selected == null -> Text(stringResource(R.string.res_memory_choose), Modifier.padding(24.dp), color = colors.onSurfaceVariant)
                        else -> key(selected.id) { MemoryDetail(state, selected, wide, ask) }
                    }
                }
            }
        }
    }
}

@Composable private fun ImportStatus(state: MemoryPageState) {
    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.res_import_busy), PoliteLiveRegion)
        LinearProgressIndicator(Modifier.fillMaxWidth())
        TextButton(state::cancelImport) { Text(stringResource(R.string.cancel)) }
    }
}

@Composable private fun MemoryDetail(state: MemoryPageState, fact: MemoryFact, wide: Boolean, ask: (MemoryFact) -> Unit) {
    val colors = MaterialTheme.colorScheme
    val context = LocalContext.current
    val file = fact.attachment
    val title = fact.title
    var readFull by remember { mutableStateOf(false) }
    var openOriginal by remember { mutableStateOf(false) }
    if (openOriginal && file != null) {
        AlertDialog(onDismissRequest = { openOriginal = false }, title = { Text(file.name) },
            text = { Text(stringResource(R.string.res_choose_source)) },
            dismissButton = { TextButton({ openOriginal = false }) { Text(stringResource(R.string.cancel)) } },
            confirmButton = { TextButton({
                openOriginal = false
                val intent = Intent(Intent.ACTION_VIEW).setDataAndType(file.uri.toUri(), file.mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                try { context.startActivity(intent) } catch (_: RuntimeException) { state.originalUnavailable() }
            }) { Text(stringResource(R.string.res_open_doc)) } })
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (!wide) {
                val back = stringResource(R.string.res_memory_back)
                IconButton({ state.selectedId = null }, Modifier.semantics { contentDescription = back }) { AlphaIcon(Glyph.Back) }
            }
            Text(stringResource(fact.kind.label), Modifier.weight(1f), style = AlphaStyle.label, color = colors.onSurfaceVariant)
            val export = stringResource(R.string.res_export)
            IconButton({ state.exportTarget = fact; state.exportWarning = true },
                Modifier.semantics { contentDescription = export }, enabled = !state.busy) { AlphaIcon(Glyph.Export) }
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            state.notice?.let { MemoryNotice(it) }
            Text(title, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.heightIn(min = 32.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AlphaIcon(Glyph.Calendar, Modifier.size(18.dp))
                    Text(date(fact), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                }
                LocalBadge()
            }
            HorizontalDivider()
            if (file != null || title != fact.text.trim()) {
                Text(fact.body, style = AlphaStyle.readingBody)
            }
            if (fact.kind == MemoryKind.HEALTH) Text(stringResource(R.string.res_health_note), color = colors.onSurfaceVariant)
            Text(stringResource(R.string.res_record_source), style = AlphaStyle.label, color = colors.onSurfaceVariant)
            if (file == null) {
                Text(stringResource(if (fact.source == MemorySource.ACCEPTED_SUGGESTION) R.string.res_original_legacy else R.string.res_record_note))
            } else {
                Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).clickable { openOriginal = true }.padding(8.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    AlphaIcon(Glyph.File, accent = true)
                    Column(Modifier.weight(1f)) {
                        Text(file.name, style = AlphaStyle.label)
                        Text(stringResource(R.string.res_open_doc), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                    }
                    AlphaIcon(Glyph.Open)
                }
                TextButton({ readFull = !readFull }) {
                    Text(stringResource(if (readFull) R.string.res_hide_full else R.string.res_read_full))
                }
                if (readFull) Text(file.text, style = AlphaStyle.readingBody)
            }
            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AlphaButton({ state.openEditor(fact) }, enabled = !state.busy, outlined = true) {
                    AlphaIcon(Glyph.Compose, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.memory_edit))
                }
                AlphaButton({ state.requestDelete(fact) }, enabled = !state.busy, outlined = true) {
                    AlphaIcon(Glyph.Trash, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.memory_delete))
                }
            }
        }
        AlphaButton({ ask(fact) }, Modifier.fillMaxWidth().heightIn(min = 52.dp), enabled = !state.busy) {
            AlphaIcon(Glyph.Chat, color = colors.onPrimary)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.res_ask_record))
        }
    }
}

@Composable internal fun MemoryInquiry(state: MemoryPageState, openSource: (MemoryFact) -> Unit) {
    val question = state.question ?: return
    val colors = MaterialTheme.colorScheme
    BackHandler { state.endQuestion() }
    Column(Modifier.widthIn(max = 620.dp).fillMaxSize().padding(horizontal = 18.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            AlphaIcon(Glyph.Lock, accent = true)
            Text(stringResource(R.string.res_local_scope), Modifier.weight(1f), style = AlphaStyle.heading)
            val close = stringResource(R.string.res_local_cancel)
            IconButton(state::endQuestion, Modifier.semantics { contentDescription = close }) { AlphaIcon(Glyph.Close) }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)) {
            Text(stringResource(R.string.res_local_explain), style = AlphaStyle.small, color = colors.onSurfaceVariant)
            if (question.prompt.isBlank()) {
                question.source?.let { Text(it.title, style = AlphaStyle.readingTitle) }
            } else {
                Text(question.prompt, Modifier.align(Alignment.End).clip(AlphaStyle.card)
                    .background(colors.secondaryContainer).padding(horizontal = 16.dp, vertical = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Resonance(Modifier.size(26.dp),
                        if (question.composer.busy) ResonanceState.Working else ResonanceState.Ready,
                        if (question.source?.kind == MemoryKind.HEALTH) ResonanceContext.Health else ResonanceContext.Chat)
                    Text(stringResource(when {
                        question.composer.busy -> R.string.res_local_searching
                        question.notice != null -> R.string.res_local_scope
                        question.source == null -> R.string.res_local_results
                        else -> R.string.res_local_record
                    }), PoliteLiveRegion, style = AlphaStyle.heading)
                }
                question.notice?.let { MemoryNotice(it) }
                for ((fact, passage) in question.passages) {
                    Text(passage, style = AlphaStyle.readingBody)
                    val label = stringResource(R.string.res_local_source)
                    Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).background(colors.surfaceContainer)
                        .clickable { openSource(fact) }.semantics { contentDescription = label }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AlphaIcon(fact.kind.icon, accent = true)
                        Column(Modifier.weight(1f)) {
                            Text(fact.title, style = AlphaStyle.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(date(fact), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                        }
                        AlphaIcon(Glyph.Chevron)
                    }
                }
            }
        }
    }
}
