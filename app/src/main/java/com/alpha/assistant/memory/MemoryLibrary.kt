package com.alpha.assistant.memory

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.alpha.assistant.R
import com.alpha.assistant.ui.*

@Composable internal fun rememberMemoryImport(state: MemoryPageState, immediate: Boolean = true, show: () -> Unit = {}): (Uri?) -> Unit {
    fun review(uri: Uri) {
        show()
        if (immediate) state.saveDocument(uri) else state.importDocument(uri)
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

private val MemoryKind.icon get() = when (this) {
    MemoryKind.PERSONAL -> Glyph.Notebook
    MemoryKind.PREFERENCE -> Glyph.Settings
    MemoryKind.HEALTH -> Glyph.Heart
    MemoryKind.DOCUMENT -> Glyph.File
}

@Composable internal fun MemoryLibrary(state: MemoryPageState, ask: (MemoryFact?) -> Unit, scroll: LazyListState,
    courses: (@Composable () -> Unit)? = null, newGoal: (() -> Unit)? = null, onMenu: () -> Unit = {}, leave: (() -> Unit)? = null,
    goals: (@Composable () -> Unit)? = null, goalList: (@Composable () -> Unit)? = null, profile: (@Composable () -> Unit)? = null) {
    val facts = state.facts
    val area = state.area
    val query = state.query.trim()
    val records = remember(facts, area) { facts.orEmpty().filter { area == null || it.details.area == area } }
    val results by key(query, records) {
        val firstPage = remember { literalPage(query, records) }
        produceState(firstPage) {
            if (query.isNotBlank()) value = withContext(Dispatchers.Default) {
                lexicalPassages(query, records, records.size).map { it.record }
            }
        }
    }
    val import = rememberMemoryImport(state)
    val colors = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val focus = LocalFocusManager.current
    val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    LaunchedEffect(area, state.panel, state.space.id) {
        focus.clearFocus()
        keyboard?.hide()
    }
    val select: (MemoryFact) -> Unit = { record ->
        state.selectedId = record.id
        focus.clearFocus()
    }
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
    CaptureDialogs(state)
    val now by rememberMemoryTime(state)
    val panel = state.panel
    val home = area == null && panel == MemoryPanel.LIBRARY && query.isEmpty()
    val selection = facts?.find { it.id == state.selectedId }
    val list = when {
        panel == MemoryPanel.LIBRARY && query.isNotEmpty() -> results.orEmpty()
        panel == MemoryPanel.UPCOMING -> MemoryAgenda.upcoming(records, now)
        panel == MemoryPanel.VIEWS -> state.openedView?.records.orEmpty()
        else -> records
    }
    val content = key(area, panel, state.space.id, state.openedView?.view?.id) {
        if (area == null && panel == MemoryPanel.LIBRARY) scroll else androidx.compose.foundation.lazy.rememberLazyListState()
    }
    if (panel == MemoryPanel.REMEMBER) {
        val first = state.suggestions.book.pending.firstOrNull()
        LaunchedEffect(first?.id) {
            if (first != null) content.scrollToItem(0)
        }
    }
    val back = { if (leave != null && state.selectedId == null) leave() else state.back() }
    BackHandler(state.canGoBack && state.deleteTarget == null) { back() }
    CompositionLocalProvider(LocalGoalDays provides state.goalDays) { BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 540.dp && density.fontScale <= 1.3f && maxHeight >= 360.dp
        val split = wide && state.openedView?.view?.binding?.component != MemoryComponent.Exercise &&
            (panel == MemoryPanel.LIBRARY || panel == MemoryPanel.UPCOMING || state.openedView != null)
        val active = selection ?: if (!split || home) null
            else if (area != null && panel == MemoryPanel.LIBRARY && query.isEmpty()) area.firstInLayout(list) else list.firstOrNull()
        val left = when {
            split -> Modifier.fillMaxWidth(0.48f)
            else -> Modifier.widthIn(max = 660.dp).fillMaxWidth()
        }
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.Center) {
            if (split || selection == null) {
                LazyColumn(left.fillMaxHeight(), state = content,
                    contentPadding = PaddingValues(horizontal = if (split) 15.dp else 20.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    item("header") { MemoryHeader(state, home, back, onMenu, newGoal, import) }
                    if (selection == null || split) state.notice?.let { label -> item { MemoryNotice(label) } }
                    if (state.importing) item { ImportStatus(state) }
                    when {
                        state.loadFailed -> item { MemoryLoadFailure(state) }
                        facts == null -> item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                        panel == MemoryPanel.LIBRARY -> {
                            if (home) {
                                item {
                                    if (facts.isEmpty()) Text(stringResource(R.string.memory_empty),
                                        style = AlphaStyle.body, color = colors.onSurfaceVariant)
                                    else if (facts.size <= 3 && !split) RecordRow(facts.first(), false, select)
                                    else Text(stringResource(R.string.vault_intro), style = AlphaStyle.body, color = colors.onSurfaceVariant)
                                }
                            } else if (query.isEmpty() && area != null) {
                                item {
                                    Text(stringResource(area.hint), style = AlphaStyle.body, color = colors.onSurfaceVariant)
                                    if (area == MemoryArea.WORK || area == MemoryArea.LEARNING) SpaceMenu(state, area)
                                }
                            }
                            item("search") { FindMemory(state) }
                            when {
                                home -> {
                                    if (state.suggestions.available && state.suggestions.book.pending.isNotEmpty()) item {
                                        DirectoryRow(Glyph.Chat,stringResource(R.string.suggest_home),stringResource(R.string.suggest_title),
                                            count = state.suggestions.book.pending.size,accent = true) { state.showPanel(MemoryPanel.REMEMBER) }
                                    }
                                    item { AreaDirectory(state, facts, now) }
                                    if (!split && facts.size > 3) {
                                        item { SectionTitle(R.string.res_recent) }
                                        items(facts.take(4), key = { "recent-" + it.id }) { RecordRow(it, false, select) }
                                    }
                                }
                                query.isNotEmpty() -> {
                                    if (results == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                                    else if (list.isEmpty()) item { Text(stringResource(R.string.res_no_matches)) }
                                    else items(list, key = { it.id }) { RecordRow(it, it.id == active?.id, select) }
                                }
                                area != null -> {
                                    if (area == MemoryArea.LEARNING && state.space.id == SELF && !state.temporary && courses != null) {
                                        item("saved-courses") { courses() }
                                    }
                                    if (list.isEmpty()) item {
                                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                            val learning = area == MemoryArea.LEARNING
                                            Text(stringResource(if (learning) R.string.vault_no_skills else R.string.memory_empty),
                                                style = AlphaStyle.readingSection)
                                            Text(stringResource(if (learning) R.string.vault_skills_hint else R.string.vault_empty_area),
                                                color = colors.onSurfaceVariant)
                                            AlphaButton({ state.openEditor(type = if (learning) RecordType.SKILL else null) }) {
                                                Text(stringResource(if (learning) R.string.vault_new_skill else R.string.memory_add))
                                            }
                                        }
                                    } else areaContents(area, list, state, active?.id, now, select)
                                }
                            }
                            if (list.isNotEmpty() && !state.temporary && area != MemoryArea.INBOX && (!home || !split)) {
                                item { AskAboutArea(area, ask, state.busy) }
                            }
                            if (area != null && area != MemoryArea.INBOX && query.isEmpty()) item { SaveViewMenu(state, area) }
                            if (goalList != null && area != MemoryArea.INBOX && query.isEmpty()) item("goals") { goalList() }
                        }
                        panel == MemoryPanel.UPCOMING -> agendaItems(state, records, now, select)
                        panel == MemoryPanel.VIEWS -> viewItems(state, select)
                        panel == MemoryPanel.CONNECTORS -> if (state.space.id == SELF) item { SourcePanel(state) }
                        panel == MemoryPanel.SETTINGS -> item { MemorySettings(state, profile) }
                        panel == MemoryPanel.ACCESS -> item { AccessPanel(state, goals) }
                        panel == MemoryPanel.RUNS -> item { RunsPanel(state) }
                        panel == MemoryPanel.OWN_RULES -> item { OwnRulesPanel(state, select) }
                        panel == MemoryPanel.DEVELOPER -> item { DeveloperPanel(state) }
                        panel == MemoryPanel.REMEMBER -> item { RememberPanel(state) }
                        panel == MemoryPanel.BACKUP -> item { BackupPanel(state) }
                        panel == MemoryPanel.DEVICES -> item { DevicePanel(state) }
                    }
                }
            }
            if (split) VerticalDivider(color = colors.outlineVariant)
            if (split || selection != null) {
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                    when {
                        active != null -> key(active.id) { MemoryDetail(state, active, split, ask) }
                        home -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            item { SectionTitle(R.string.vault_coming) }
                            val upcoming = MemoryAgenda.upcoming(records, now)
                            if (upcoming.isEmpty()) item { Text(stringResource(R.string.vault_none_due), color = colors.onSurfaceVariant) }
                            items(upcoming.take(3)) { RecordRow(it, false, select) }
                            if (facts.isNullOrEmpty()) {
                                item { Text(stringResource(R.string.res_record_empty), style = AlphaStyle.readingBody) }
                                item { AlphaButton({ state.openEditor() }) { Text(stringResource(R.string.memory_add)) } }
                            } else {
                                item { SectionTitle(R.string.res_recent) }
                                items(records.take(5)) { RecordRow(it, false, select) }
                                if (!state.temporary) item { AskAboutArea(null, ask, state.busy) }
                            }
                        }
                        else -> Text(stringResource(R.string.res_memory_choose), Modifier.padding(24.dp), color = colors.onSurfaceVariant)
                    }
                }
            }
        }
    } }
}

@Composable private fun rememberMemoryTime(state: MemoryPageState): State<Long> =
    produceState(System.currentTimeMillis(), state.facts, state.panel, state.openedView) {
        val now = System.currentTimeMillis()
        value = now
        // Refresh visible dates once at their next boundary. Background work belongs to JobScheduler.
        val period = state.openedView?.view?.binding?.days?.let { it * MemoryAgenda.DAY }
        val next = state.facts.orEmpty().flatMap { row -> listOfNotNull(row.details.validUntil,
            period?.let { row.eventTime + it + 1 },
            row.details.commitment?.nextCheck, row.details.commitment?.dueAt?.minus(7 * MemoryAgenda.DAY)) }
            .filter { it > now }.distinct().sorted()
        for (boundary in next) {
            delay((boundary - System.currentTimeMillis()).coerceAtLeast(1L))
            value = System.currentTimeMillis()
            state.checkTime(value)
        }
    }

@Composable private fun MemoryHeader(state: MemoryPageState, home: Boolean, goBack: () -> Unit, onMenu: () -> Unit, newGoal: (() -> Unit)?, import: (Uri?) -> Unit) {
    val title = when (state.panel) {
        MemoryPanel.LIBRARY -> state.area?.label ?: R.string.res_your_memory
        MemoryPanel.UPCOMING -> R.string.vault_coming
        MemoryPanel.VIEWS -> state.openedView?.view?.binding?.component?.label ?: R.string.vault_views
        MemoryPanel.CONNECTORS -> R.string.memory_connector_title
        MemoryPanel.SETTINGS -> R.string.vault_preferences
        MemoryPanel.ACCESS -> R.string.access_title
        MemoryPanel.RUNS -> R.string.access_runs
        MemoryPanel.OWN_RULES -> R.string.access_own
        MemoryPanel.DEVELOPER -> R.string.memset_developer
        MemoryPanel.REMEMBER -> R.string.suggest_title
        MemoryPanel.BACKUP -> R.string.vault_archive
        MemoryPanel.DEVICES -> R.string.vault_peers
    }
    // With a large font, the title has its own line and the buttons keep their size.
    val stacked = LocalDensity.current.fontScale >= 1.4f
    @Composable fun Title(modifier: Modifier) = Text(stringResource(title), modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
    Column { Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (!home) GlyphButton(Glyph.Back, stringResource(R.string.res_memory_back), !state.busy, goBack)
        if (stacked) Spacer(Modifier.weight(1f)) else Title(Modifier.weight(1f))
        if (state.panel == MemoryPanel.LIBRARY) {
            Box {
                var more by remember { mutableStateOf(false) }
                GlyphButton(Glyph.More, stringResource(R.string.vault_options), !state.busy) { more = true }
                DropdownMenu(more, { more = false }) {
                    fun open(target: MemoryPanel) { more = false; state.showPanel(target) }
                    if (newGoal != null) DropdownMenuItem(text = { Text(stringResource(R.string.goal_new)) },
                        leadingIcon = { AlphaIcon(Glyph.Plus) }, onClick = { more = false; newGoal() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.vault_coming)) },
                        leadingIcon = { AlphaIcon(Glyph.Calendar) }, onClick = { open(MemoryPanel.UPCOMING) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.vault_views)) },
                        leadingIcon = { AlphaIcon(Glyph.Layers) }, onClick = { open(MemoryPanel.VIEWS) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.vault_preferences)) },
                        leadingIcon = { AlphaIcon(Glyph.Settings) }, onClick = { open(MemoryPanel.SETTINGS) })
                }
            }
            CaptureMenu(state, import)
        }
        if (home) ProfileMenuButton(onMenu)
    }
        if (stacked) Title(Modifier.fillMaxWidth())
        if (state.panel == MemoryPanel.LIBRARY) AccessLabel(state)
    }
}

/** What the connected service can use now. A tap opens the one page that changes it. */
@Composable private fun AccessLabel(state: MemoryPageState) {
    val own = state.space.id == SELF
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).clickable(own && !state.busy, stringResource(R.string.access_title), Role.Button) {
        state.showPanel(MemoryPanel.ACCESS)
    }.heightIn(min = 48.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        AlphaIcon(if (own) accessGlyph(state) else Glyph.Lock, Modifier.size(18.dp), accent = own)
        Text(if (own) accessStatus(state) else stringResource(R.string.access_other_profile), Modifier.weight(1f),
            style = AlphaStyle.small, color = colors.onSurfaceVariant)
        if (own) AlphaIcon(Glyph.Chevron, Modifier.size(16.dp), accent = true)
    }
}

@Composable private fun FindMemory(state: MemoryPageState) {
    val search = stringResource(R.string.res_search_memory)
    AlphaField(value = state.query, onValueChange = { state.query = it.take(512); state.selectedId = null },
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = search },
        placeholder = { Text(search, style = AlphaStyle.label.copy(fontWeight = androidx.compose.ui.text.font.FontWeight.Normal)) },
        singleLine = true, leadingIcon = { AlphaIcon(Glyph.Search, Modifier.size(20.dp)) },
        trailingIcon = if (state.query.isEmpty()) null else ({
            val clear = stringResource(R.string.res_clear_search)
            IconButton(onClick = { state.query = "" }, modifier = Modifier.semantics { contentDescription = clear }) {
                AlphaIcon(Glyph.Close)
            }
        }))
}

@Composable private fun AreaDirectory(state: MemoryPageState, facts: List<MemoryFact>, now: Long) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.fillMaxWidth().clip(AlphaStyle.card).background(colors.surfaceContainer)
            .border(1.dp, colors.outlineVariant, AlphaStyle.card)) {
            for (area in MemoryArea.entries) {
                val count = facts.count { it.details.area == area }
                if (area == MemoryArea.INBOX && count == 0) continue
                if (area != MemoryArea.ME) HorizontalDivider(Modifier.padding(start = 52.dp))
                DirectoryRow(area.icon, stringResource(area.label), stringResource(area.hint), count = count) {
                    state.showArea(area)
                }
            }
        }
        val upcoming = MemoryAgenda.upcoming(facts, now)
        Box(Modifier.clip(AlphaStyle.card).background(colors.primaryContainer)) {
            DirectoryRow(Glyph.Calendar, stringResource(R.string.vault_coming),
                stringResource(if (upcoming.isEmpty()) R.string.vault_none_due else R.string.vault_count, upcoming.size),
                accent = true) { state.showPanel(MemoryPanel.UPCOMING) }
        }
        if (state.views.isNotEmpty()) DirectoryRow(Glyph.Layers, stringResource(R.string.vault_views),
            stringResource(R.string.vault_view_fresh)) { state.showPanel(MemoryPanel.VIEWS) }
    }
}

@Composable internal fun DirectoryRow(icon: Glyph, label: String, hint: String, count: Int? = null,
    accent: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = 55.dp)
        .padding(horizontal = 13.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp)) {
        AlphaIcon(icon, Modifier.size(25.dp), color = if (accent) colors.primary else colors.onSurface)
        Column(Modifier.weight(1f)) {
            Text(label, style = AlphaStyle.heading)
            Text(hint, style = AlphaStyle.small, color = colors.onSurfaceVariant)
        }
        if (count != null && count > 0) Text(count.toString(), style = AlphaStyle.small, color = colors.onSurfaceVariant)
        if (enabled) AlphaIcon(Glyph.Chevron, Modifier.size(16.dp), accent = accent)
    }
}

@Composable private fun AskAboutArea(area: MemoryArea?, ask: (MemoryFact?) -> Unit, busy: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val color = area?.ink() ?: scheme.primary
    MaterialTheme(colorScheme = scheme.copy(primary = color)) {
        AlphaButton({ ask(null) }, Modifier.fillMaxWidth().heightIn(min = 50.dp), enabled = !busy) {
            AlphaIcon(Glyph.Chat, Modifier.size(20.dp), color = scheme.onPrimary)
            Spacer(Modifier.width(10.dp))
            Text(if (area == null) stringResource(R.string.res_try_local)
                else stringResource(R.string.vault_ask_area, stringResource(area.label)))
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
    val initialPage = state.selectedPage.takeIf { state.selectedId == fact.id }
    var readFull by remember(fact.id, initialPage) { mutableStateOf(initialPage != null) }
    var openOriginal by remember { mutableStateOf(false) }
    if (openOriginal && file != null && file.uri.isNotBlank()) {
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
            Text(stringResource(fact.details.area.label) + " · " + stringResource(fact.details.type.label), Modifier.weight(1f), style = AlphaStyle.label, color = colors.onSurfaceVariant)
            RecordMenu(state, fact)
        }
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(18.dp)) {
            state.notice?.let { MemoryNotice(it) }
            Text(title, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.heightIn(min = 32.dp), horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AlphaIcon(Glyph.Calendar, Modifier.size(18.dp))
                    Text(listOfNotNull(state.goalDays[fact.id]?.let { stringResource(R.string.vault_goal_day, talkDay(it)) },
                        stringResource(R.string.vault_recorded, localDate(fact.savedAt))).joinToString(" · "),
                        style = AlphaStyle.small, color = colors.onSurfaceVariant)
                }
                state.cloudRules.records[fact.id]?.rule?.let { own ->
                    val private = own.mode == CloudMode.DEVICE
                    Row(Modifier.heightIn(min = 32.dp), Arrangement.spacedBy(7.dp), Alignment.CenterVertically) {
                        AlphaIcon(if (private) Glyph.Lock else Glyph.Cloud, Modifier.size(18.dp), accent = true)
                        Text(stringResource(if (private) R.string.access_record_hidden else R.string.access_record_open), style = AlphaStyle.small)
                    }
                }
            }
            HorizontalDivider()
            RecordProperties(state, fact)
            OriginalMedia(state, fact)
            if (fact.reviewable && !state.temporary && state.space.id == SELF) {
                state.homeModel?.let { ReviewHomeReply(it, fact) }
            }
            if (title != fact.text.trim()) {
                Text(fact.body, style = AlphaStyle.readingBody)
            }
            // A document, or a measured value that comes from one, can differ from its original.
            if (fact.details.area == MemoryArea.HEALTH && (file != null || fact.details.value != null && fact.details.sourceId != null)) Text(stringResource(R.string.res_health_note), color = colors.onSurfaceVariant)
            Text(stringResource(R.string.res_record_source), style = AlphaStyle.label, color = colors.onSurfaceVariant)
            if (file == null) {
                Text(stringResource(if (fact.source == MemorySource.ACCEPTED_SUGGESTION && fact.details.origin != Origin.MESSAGE) R.string.res_original_legacy else fact.details.origin.label))
            } else {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AlphaIcon(Glyph.File, accent = true)
                    Column(Modifier.weight(1f)) {
                        Text(file.name, style = AlphaStyle.label)
                        Text(stringResource(fact.details.origin.label), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                    }
                    if (file.uri.isNotBlank()) TextButton({ openOriginal = true }) { Text(stringResource(R.string.res_open_doc)) }
                }
                if (file.text.isNotEmpty()) {
                    TextButton({ readFull = !readFull }) {
                        Text(stringResource(if (readFull) R.string.res_hide_full else R.string.res_read_full))
                    }
                    if (readFull) SourcePages(file, initialPage ?: fact.details.sourcePage)
                }
            }
        }
        Column {
            HorizontalDivider()
            FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                AlphaButton({ state.openEditor(fact) }, enabled = !state.busy && fact.details.processing != Processing.PENDING, outlined = true) {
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
        if (!state.temporary) AlphaButton({ ask(fact) }, Modifier.fillMaxWidth().heightIn(min = 52.dp),
            enabled = !state.busy && fact.details.processing == Processing.READY && fact.details.validAt(System.currentTimeMillis())) {
            AlphaIcon(Glyph.Chat, color = colors.onPrimary)
            Spacer(Modifier.width(12.dp))
            Text(stringResource(R.string.res_ask_record))
        }
    }
}

/** The rare actions with one record. */
@Composable private fun RecordMenu(state: MemoryPageState, fact: MemoryFact) {
    var more by remember { mutableStateOf(false) }
    Box {
        GlyphButton(Glyph.More, stringResource(R.string.access_record_menu), !state.busy) { more = true }
        DropdownMenu(more, { more = false }) {
            if (state.space.id == SELF && fact.details.area != MemoryArea.INBOX) {
                val private = state.cloudRules.records[fact.id]?.rule?.mode == CloudMode.DEVICE
                DropdownMenuItem(text = { Text(stringResource(R.string.access_hide)) }, modifier = Modifier.semantics { selected = private },
                    leadingIcon = { AlphaIcon(Glyph.Lock) }, trailingIcon = { if (private) AlphaIcon(Glyph.Check, accent = true) },
                    enabled = !state.temporary, onClick = { more = false; state.keepFromAi(fact, !private) })
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.res_export)) }, leadingIcon = { AlphaIcon(Glyph.Export) },
                onClick = { more = false; state.exportTarget = fact; state.exportWarning = true })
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
            InquiryScope(state, question)
            if (question.prompt.isBlank()) {
                question.source?.let { Text(it.title, style = AlphaStyle.readingTitle) }
            } else {
                Text(question.prompt, Modifier.align(Alignment.End).clip(AlphaStyle.card)
                    .background(colors.secondaryContainer).padding(horizontal = 16.dp, vertical = 12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Resonance(Modifier.size(26.dp),
                        if (question.composer.busy) ResonanceState.Working else ResonanceState.Ready,
                        if (question.source?.kind == MemoryKind.HEALTH) ResonanceContext.Health else ResonanceContext.Chat)
                    val heading = when {
                        question.composer.busy -> stringResource(R.string.res_local_searching)
                        question.notice != null -> stringResource(R.string.res_local_scope)
                        question.passages.size > 1 -> stringResource(R.string.vault_source_count, question.passages.size)
                        question.source == null -> stringResource(R.string.res_local_results)
                        else -> stringResource(R.string.res_local_record)
                    }
                    Text(heading, PoliteLiveRegion, style = AlphaStyle.heading)
                }
                question.notice?.let { MemoryNotice(it) }
                val all = state.space.areas - MemoryArea.INBOX
                if (question.notice == R.string.res_local_empty && question.source == null && question.access.areas != all) {
                    val searched = question.access.areas.map { stringResource(it.label) }.joinToString(", ")
                    Text(stringResource(R.string.vault_searched, searched), color = colors.onSurfaceVariant)
                    AlphaButton({ question.searchAgain(all) }, outlined = true) { Text(stringResource(R.string.vault_search_all)) }
                }
                for (evidence in question.passages) {
                    val (fact, passage) = evidence
                    Text(passage, style = AlphaStyle.readingBody)
                    val label = stringResource(R.string.res_local_source)
                    Row(Modifier.fillMaxWidth().clip(AlphaStyle.block).background(colors.surfaceContainer)
                        .clickable { openSource(fact) }.semantics { contentDescription = label }.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        AlphaIcon(fact.kind.icon, accent = true)
                        Column(Modifier.weight(1f)) {
                            val title = if (fact.title == passage) listOf(stringResource(fact.details.area.label),
                                stringResource(fact.details.type.label)).joinToString(" · ") else fact.title
                            Text(title, style = AlphaStyle.label, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(listOfNotNull(localDate(fact.eventTime), evidence.page?.let { stringResource(R.string.vault_page, it) })
                                .joinToString(" · "), style = AlphaStyle.small, color = colors.onSurfaceVariant)
                        }
                        AlphaIcon(Glyph.Chevron)
                    }
                }
            }
        }
    }
}
