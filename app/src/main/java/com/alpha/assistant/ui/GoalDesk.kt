package com.alpha.assistant.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val GoalView.goalText: String get() = fact.text

internal class GoalDesk : ViewModel() {
    var enabled by mutableStateOf(false)
        private set
    var open by mutableStateOf(false)
        private set
    var composer by mutableStateOf<ComposerState?>(null)
        private set
    var views by mutableStateOf<List<GoalView>>(emptyList())
        private set
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var note by mutableStateOf(0)
        private set
    var preparedOnly by mutableStateOf(false)
        private set
    var selected by mutableStateOf<String?>(null)
    var study by mutableStateOf<String?>(null)
    private var epoch = 0
    private val lock = Mutex()

    fun own(model: ShellViewModel) = model.memoryPage.space.id == SELF && !model.memoryPage.temporary
    fun shows(model: ShellViewModel) = enabled && own(model)
    fun refresh(model: ShellViewModel, invalidate: Boolean = false) {
        if (invalidate) views = emptyList()
        viewModelScope.launch { load(model) }
    }

    fun suspendViews() {
        epoch++
        views = emptyList()
    }

    private suspend fun <T : Any> io(model: ShellViewModel, allowed: () -> Boolean, block: MemoryStore.() -> T): T? = lock.withLock {
        if (!allowed()) null else withContext(Dispatchers.IO) { runCatching { model.memoryStore.block() }.getOrNull() }
    }

    private suspend fun load(model: ShellViewModel) {
        val turn = ++epoch
        if (!own(model)) return withdraw(model)
        val result = io(model, { own(model) }) {
            val on = goalsEnabled()
            on to (if (on) goalViews() else emptyList())
        }
        if (turn != epoch) return
        if (!own(model) || result?.first != true) return withdraw(model)
        enabled = true
        views = result.second
        val item = views.firstOrNull { it.fact.id == selected && (!preparedOnly || it.lesson != null) }
        if (item == null) selected = null
        if (item?.status != GoalStatus.READY || item.artifact != study) study = null
    }

    private fun withdraw(model: ShellViewModel) {
        hide(model)
        enabled = false
        views = emptyList()
    }

    fun enable(model: ShellViewModel, on: Boolean) {
        if (!own(model)) return
        if (!on) withdraw(model)
        epoch++
        viewModelScope.launch {
            val ok = io(model, { !on || own(model) }) { setGoalsEnabled(on) } != null
            load(model)
            failed = !ok
        }
    }

    fun cancelCapture(model: ShellViewModel) {
        composer?.let { model.closeComposer(it) }
        composer = null
    }

    fun hide(model: ShellViewModel) {
        cancelCapture(model)
        open = false
        selected = null
        study = null
        failed = false
        note = 0
    }

    fun back(model: ShellViewModel) {
        when {
            composer != null -> if (composer?.busy != true) cancelCapture(model)
            study != null -> study = null
            selected != null -> selected = null
            else -> hide(model)
        }
    }

    fun show(model: ShellViewModel, id: String?, artifact: String? = null, prepared: Boolean = false) {
        hide(model)
        model.voice.stop()
        preparedOnly = prepared
        selected = id
        study = artifact
        open = true
        refresh(model, invalidate = true)
    }

    fun capture(model: ShellViewModel, edit: GoalView? = null) {
        if (!shows(model)) return
        hide(model)
        model.voice.stop()
        lateinit var state: ComposerState
        state = ComposerState(500, { send(model, state, edit) }, { cancelCapture(model) })
        if (edit != null) state.draft = state.draft.copy(text = edit.goalText)
        composer = state
    }

    private fun send(model: ShellViewModel, state: ComposerState, edit: GoalView?) {
        val text = state.draft.text.trim()
        if (composer !== state || text.isEmpty()) return
        val current = edit?.let { old -> views.firstOrNull { it.fact.id == old.fact.id && it.token == old.token && it.fact.revision == old.fact.revision } }
        if (edit != null && current == null) {
            failed = true
            return
        }
        if (busy || !shows(model)) return
        state.busy = true
        state.cancellable = false
        write(model, { if (composer === state) hide(model) }, { state.busy = false; state.cancellable = true }) {
            if (current == null) saveGoal(text) else changeGoal(current, GoalAction.EDIT, text)
        }
    }

    fun act(model: ShellViewModel, view: GoalView, action: GoalAction, value: String = "") {
        if (views.none { it.fact.id == view.fact.id && it.token == view.token && it.artifact == view.artifact }) return
        write(model, {
            if (action == GoalAction.DISMISS) {
                selected = null
                study = null
                note = R.string.goal_dismissed
            }
            if (action == GoalAction.LESS && !view.less) note = R.string.goal_less_done
        }) { changeGoal(view, action, value) }
    }

    private fun write(model: ShellViewModel, done: () -> Unit, end: () -> Unit = {}, block: MemoryStore.() -> Unit) {
        if (busy || !shows(model)) return
        busy = true
        failed = false
        note = 0
        viewModelScope.launch {
            val ok = io(model, { shows(model) }, block) != null
            if (ok) done()
            load(model)
            failed = !ok && shows(model)
            busy = false
            end()
        }
    }
}

@Composable private fun goalDesk(): GoalDesk {
    val activity = LocalActivity.current as ComponentActivity
    return remember(activity) { ViewModelProvider(activity)[GoalDesk::class.java] }
}

@Composable internal fun rememberGoalDesk(model: ShellViewModel): GoalDesk {
    val activity = LocalActivity.current as ComponentActivity
    val desk = goalDesk()
    val updates by goalUpdates.collectAsState()
    val space = model.memoryPage.space.id
    val temporary = model.memoryPage.temporary
    val facts = model.memoryPage.facts
    LaunchedEffect(desk, updates, space, temporary, facts) {
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) desk.refresh(model)
    }
    DisposableEffect(activity, desk, model) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) desk.refresh(model, invalidate = true)
            if (event == Lifecycle.Event.ON_STOP) desk.suspendViews()
            if (event == Lifecycle.Event.ON_STOP && !activity.isChangingConfigurations) desk.cancelCapture(model)
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    return desk
}

private fun why(view: GoalView): Int = when (view.status) {
    GoalStatus.READY -> when {
        view.review -> R.string.goal_why_review
        view.cursor > 0 || view.feedback != null -> R.string.goal_why_continue
        view.lesson?.subject == "ai.experts" -> R.string.goal_why_experts
        else -> R.string.goal_why_ready
    }
    GoalStatus.PENDING -> if (view.completedAt != null) R.string.goal_why_waiting else R.string.goal_why_pending
    GoalStatus.BLOCKED -> R.string.goal_why_blocked
    GoalStatus.PAUSED -> R.string.goal_why_paused
    GoalStatus.DONE -> R.string.goal_why_done
    GoalStatus.STOPPED -> R.string.goal_why_stopped
    GoalStatus.DISMISSED -> R.string.goal_why_dismissed
    GoalStatus.FAILED -> R.string.goal_why_failed
}

@Composable private fun GoalNotice(desk: GoalDesk) {
    val id = if (desk.failed) R.string.goal_failed else desk.note
    if (id != 0) Text(stringResource(id), Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
}

@Composable internal fun GoalToggle(model: ShellViewModel) {
    val desk = goalDesk()
    if (!desk.own(model)) return
    Column {
        Row(Modifier.fillMaxWidth().toggleable(desk.enabled, role = Role.Switch) { desk.enable(model, it) }, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.goal_assistance), Modifier.weight(1f), style = AlphaStyle.body)
            Switch(desk.enabled, null)
        }
        Text(stringResource(R.string.goal_toggle_note), style = AlphaStyle.small)
        GoalNotice(desk)
    }
}

private fun GoalView.lessonButton() = when {
    cursor > 0 || feedback != null -> R.string.goal_continue
    review -> R.string.goal_review
    else -> R.string.goal_open
}

@Composable internal fun GoalConversation(model: ShellViewModel, desk: GoalDesk) {
    if (!desk.shows(model) || desk.composer != null) return
    val view = desk.views.firstOrNull {
        it.status in setOf(GoalStatus.READY, GoalStatus.PENDING, GoalStatus.BLOCKED, GoalStatus.FAILED) &&
            (!it.less || it.status == GoalStatus.READY)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GoalNotice(desk)
        if (view != null) AlphaCard(Modifier.fillMaxWidth(), onClick = { desk.show(model, view.fact.id) }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ready = view.status == GoalStatus.READY
                val title = if (ready) view.lesson?.title ?: view.goalText else view.goalText
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = AlphaStyle.block) {
                        AlphaIcon(Glyph.Learn, Modifier.padding(8.dp), accent = true)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.goal_area), style = AlphaStyle.label)
                        Text(stringResource(R.string.goal_device), style = AlphaStyle.small)
                    }
                    AlphaIcon(Glyph.Chevron)
                }
                Text(title, style = AlphaStyle.readingSection, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (ready) Text(view.goalText, style = AlphaStyle.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(stringResource(why(view)), style = AlphaStyle.small)
                AlphaButton(onClick = { desk.show(model, view.fact.id, if (ready) view.artifact else null) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (ready) view.lessonButton() else R.string.goal_details))
                }
            }
        }
        TextButton(onClick = { desk.capture(model) }) {
            AlphaIcon(Glyph.Plus, accent = true)
            Spacer(Modifier.width(6.dp))
            Text(stringResource(R.string.goal_new))
        }
    }
}

@Composable internal fun GoalCapture(model: ShellViewModel, desk: GoalDesk, compact: Boolean = false) {
    val composer = desk.composer ?: return
    if (!desk.shows(model)) return
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth()) {
        Column(Modifier.weight(1f, fill = false).heightIn(max = 180.dp).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlphaIcon(Glyph.Lock)
                Text(stringResource(R.string.goal_private), style = AlphaStyle.label, modifier = Modifier.weight(1f))
                TextButton(onClick = { desk.cancelCapture(model) }, enabled = !composer.busy) {
                    Text(stringResource(R.string.goal_cancel))
                }
            }
            Text(stringResource(R.string.goal_consent), style = AlphaStyle.small)
            GoalNotice(desk)
        }
        Composer(model, context = {}, compact = compact, attach = false, placeholder = R.string.goal_placeholder, destination = composer, label = R.string.goal_new, settings = {}, liveVoice = false)
    }
}

@Composable internal fun GoalLibrary(model: ShellViewModel, desk: GoalDesk, workspace: Boolean) {
    if (!desk.shows(model)) return
    val items = desk.views.filter { !workspace || it.lesson != null }
    if (items.isEmpty()) return
    AlphaCard(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), onClick = { desk.show(model, null, prepared = workspace) }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AlphaIcon(if (workspace) Glyph.Folder else Glyph.Target, accent = true)
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (workspace) R.string.goal_prepared else R.string.goal_list), style = AlphaStyle.heading)
                Text(stringResource(R.string.goal_progress, items.size, items.count { it.completedAt != null }), style = AlphaStyle.small)
            }
            AlphaIcon(Glyph.Chevron)
        }
    }
}

@Composable internal fun GoalPanel(model: ShellViewModel, desk: GoalDesk) {
    if (!desk.open || !desk.shows(model)) return
    val items = desk.views.filter { !desk.preparedOnly || it.lesson != null }
    val view = items.firstOrNull { it.fact.id == desk.selected }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 540.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)) Row(Modifier.fillMaxSize()) {
            GoalList(model, desk, items, Modifier.weight(2f))
            Box(Modifier.weight(3f)) {
                if (view != null) GoalDetail(model, desk, view)
                else Text(stringResource(R.string.goal_pick), Modifier.padding(24.dp), style = AlphaStyle.body)
            }
        } else if (view == null) GoalList(model, desk, items, Modifier.fillMaxWidth())
        else GoalDetail(model, desk, view)
    }
}

@Composable private fun GoalList(model: ShellViewModel, desk: GoalDesk, items: List<GoalView>, modifier: Modifier) {
    Column(modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = { desk.hide(model) }) { Text(stringResource(R.string.goal_close)) }
        Text(stringResource(if (desk.preparedOnly) R.string.goal_prepared else R.string.goal_list), Modifier.semantics { heading() }, style = AlphaStyle.readingSection)
        GoalNotice(desk)
        items.forEach { item ->
            key(item.fact.id) {
                AlphaCard(Modifier.fillMaxWidth(), onClick = {
                    desk.show(model, item.fact.id, prepared = desk.preparedOnly)
                }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.lesson?.let { Text(it.title, style = AlphaStyle.heading) }
                        Text(item.goalText, style = AlphaStyle.body)
                        Text(stringResource(why(item)), style = AlphaStyle.small)
                    }
                }
            }
        }
    }
}

@Composable private fun GoalDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val status = view.status
    val ready = status == GoalStatus.READY && view.lesson != null
    if (ready && view.artifact != null && desk.study == view.artifact) {
        Column {
            GoalNotice(desk)
            GoalLesson(view, desk.busy, { action, value -> desk.act(model, view, action, value) }, { desk.study = null })
        }
        return
    }
    val scroll = key(view.fact.id) { rememberScrollState() }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = { desk.selected = null }) { Text(stringResource(R.string.goal_back)) }
        Text(stringResource(R.string.goal_device), style = AlphaStyle.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(view.goalText, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
        Text(stringResource(why(view)), style = AlphaStyle.body)
        if (status == GoalStatus.PENDING && view.completedAt != null) {
            Text(stringResource(R.string.goal_next_review,
                java.text.DateFormat.getDateInstance().format(java.util.Date(view.due))), style = AlphaStyle.label)
        }
        GoalNotice(desk)
        view.lesson?.let { plan ->
            Text(plan.title, style = AlphaStyle.heading)
            if (view.completedAt != null) Text(stringResource(R.string.goal_completed_on,
                java.text.DateFormat.getDateInstance().format(java.util.Date(view.completedAt))), style = AlphaStyle.small)
            if (!ready && view.completedAt != null) {
                var expanded by remember(view.artifact) { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(if (expanded) R.string.goal_hide_lesson else R.string.goal_read_lesson))
                }
                if (expanded) plan.steps.forEach { Text(it.text, style = AlphaStyle.body) }
            } else Text(stringResource(R.string.goal_step, (view.cursor + 1).coerceAtMost(plan.steps.size), plan.steps.size), style = AlphaStyle.small)
            Text(stringResource(R.string.goal_sources), style = AlphaStyle.label)
            plan.steps.map { it.source }.filter { it.isNotEmpty() }.distinct().forEach { Text(it, style = AlphaStyle.small) }
        }
        if (ready) AlphaButton(onClick = { desk.show(model, view.fact.id, view.artifact, desk.preparedOnly) }) {
            Text(stringResource(view.lessonButton()))
        }
        HorizontalDivider()
        Text(stringResource(R.string.goal_controls), style = AlphaStyle.heading)
        val active = status != GoalStatus.DONE && status != GoalStatus.STOPPED && status != GoalStatus.DISMISSED
        val actions = buildList {
            if (status == GoalStatus.PENDING || status == GoalStatus.READY) add(GoalAction.PAUSE to R.string.goal_pause)
            else if (status != GoalStatus.DONE) add(GoalAction.RESUME to R.string.goal_resume)
            if (active) add(GoalAction.STOP to R.string.goal_stop)
            if (active) add(GoalAction.LESS to if (view.less) R.string.goal_less_undo else R.string.goal_less)
            if (status != GoalStatus.DISMISSED && status != GoalStatus.DONE) add(GoalAction.DISMISS to R.string.goal_dismiss)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (status != GoalStatus.DISMISSED) TextButton(onClick = { desk.capture(model, view) }, enabled = !desk.busy) {
                Text(stringResource(R.string.goal_edit))
            }
            actions.forEach { (action, label) ->
                TextButton(onClick = { desk.act(model, view, action) }, enabled = !desk.busy) { Text(stringResource(label)) }
            }
        }
        TextButton(onClick = {
            desk.hide(model)
            model.openMemoryRecord(view.fact.id)
        }) { Text(stringResource(R.string.goal_record)) }
    }
}
