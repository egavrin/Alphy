package com.alpha.assistant.ui

import android.net.Uri
import android.os.PowerManager
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.border
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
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
import com.alpha.assistant.surfaces.ToolWidgets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

private const val DISPLAY_SWITCH_MS = 8_000L
private const val WORK_CARD_MS = 7 * 86_400_000L
private const val NOTICE_MS = 86_400_000L

private val GoalView.goalText: String get() = fact.text
private val GoalView.prepared get() = lesson != null || health != null || benchmark != null || task != null || week != null
private val GoalView.healthRelated get() = capability == GoalCapability.VISIT || capability == GoalCapability.SLEEP

/** What the page of one goal from the talk shows beside the goal. [old] is a result of the goal before it came from the talk. */
internal class AgentPage(val id: String, val sources: List<MemoryFact>, val runs: List<RunRecord>, val past: List<AgentResult>, val old: GoalView?)
/** [GoalDesk.study] of the result in [AgentPage.old]. */
internal const val OLD_RESULT = "old"

internal class GoalDesk : ViewModel() {
    var enabled by mutableStateOf(false)
        private set
    var open by mutableStateOf(false)
        private set
    var composer by mutableStateOf<ComposerState?>(null)
        private set
    var views by mutableStateOf<List<GoalView>>(emptyList())
        private set
    /** The goals from the talk. Each one has its state, its present result, and its next step. */
    var agents by mutableStateOf<List<AgentGoal>>(emptyList())
        private set
    var page by mutableStateOf<AgentPage?>(null)
        private set
    val agent get() = agents.firstOrNull { it.fact.id == selected }
    var busy by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set
    var note by mutableIntStateOf(0)
        private set
    var preparedOnly by mutableStateOf(false)
        private set
    var area by mutableStateOf<MemoryArea?>(null)
        private set
    var selected by mutableStateOf<String?>(null)
    var study by mutableStateOf<String?>(null)
    /** The answer to the question of the open goal. */
    var reply by mutableStateOf<ComposerState?>(null)
        private set
    var capability by mutableStateOf(GoalCapability.LESSON)
    var picks by mutableStateOf(emptySet<WeekLink>())
    var course by mutableStateOf(CourseChoice())
        private set
    val lessonTime = LessonTimeChoice()
    var editing by mutableStateOf<GoalView?>(null)
        private set
    var day by mutableStateOf<LocalDate?>(null)
    var dating by mutableStateOf(false)
    var journalDay by mutableStateOf<LocalDate?>(null)
    var log by mutableStateOf<Triple<String, LocalDate, String>?>(null)
    var taskNote by mutableStateOf<Triple<String, String, String>?>(null)
    var taskItem by mutableStateOf<Pair<String, String>?>(null)
    var file by mutableStateOf<VisitSource?>(null)
        private set
    var reading by mutableStateOf(false)
        private set
    var fileFailed by mutableStateOf(false)
        private set
    var noteOnly by mutableStateOf(false)
        private set
    val linked: VisitFileStatus
        get() = editing?.let { old -> (views.firstOrNull { it.fact.id == old.fact.id } ?: old).visitFile } ?: VisitFileStatus.NONE
    var picking = false
        private set
    var launcher: (() -> Unit)? = null
    private var ticket: ComposerState? = null
    private var session: String? = null
    private var reader: Job? = null
    private var coverTimeout: Job? = null
    private var coverSession: String? = null
    private var coverDeadline = 0L
    var switchingDisplay by mutableStateOf(false)
        private set
    private var epoch = 0
    /** The page opens the result of its goal after the first read that is not superseded. */
    private var opensResult = false
    private val lock = Mutex()

    fun own(model: ShellViewModel) = model.memoryPage.space.id == SELF && !model.memoryPage.temporary
    fun shows(model: ShellViewModel) = enabled && own(model)
    fun refresh(model: ShellViewModel, invalidate: Boolean = false, done: () -> Unit = {}) {
        if (invalidate) clear()
        viewModelScope.launch {
            // A superseded or withdrawn read confirms nothing. Keep private content closed.
            val turn = epoch + 1
            load(model)
            if (turn == epoch && shows(model)) done()
        }
    }

    private fun clear() {
        views = emptyList()
        agents = emptyList()
        page = null
    }

    fun suspendViews() {
        epoch++
        clear()
        lessonTime.close()
    }

    private suspend fun <T : Any> io(model: ShellViewModel, allowed: () -> Boolean, block: MemoryStore.() -> T): T? = lock.withLock {
        if (!allowed()) null else withContext(Dispatchers.IO) { runCatching { model.memoryStore.block() }.getOrNull() }
    }

    private suspend fun load(model: ShellViewModel) {
        val turn = ++epoch
        if (!own(model)) return withdraw(model)
        val result = io(model, { own(model) }) {
            val on = goalsEnabled()
            // A new profile has the switch on and no vault yet. This look must not make one.
            if (on && !app.getDatabasePath(name).exists()) return@io Triple(true, emptyList<GoalView>(), emptyList<AgentGoal>() to null)
            val goals = if (on) agentGoals() else emptyList()
            val open = goals.firstOrNull { it.fact.id == selected }?.let { goal ->
                val sources = goal.result?.sources.orEmpty()
                AgentPage(goal.fact.id, list().filter { it.id in sources }, runRecords().filter { it.goal == goal.fact.id },
                    pastResults(goal.fact.id), previousResult(goal.fact.id))
            }
            Triple(on, if (on) goalViews() else emptyList(), goals to open)
        }
        if (turn != epoch) return
        if (!own(model)) return withdraw(model)
        // An agreement on another page can also turn the switch on.
        if (!enabled && result?.first == true) model.memoryPage.suggestions.restore()
        if (result?.first != true) return withdraw(model)
        enabled = true
        // The owner deleted the goal of the open page. [reply] marks such a page, because a reload clears [page] before the answer comes.
        val gone = reply != null && selected != null && result.third.first.none { it.fact.id == selected }
        views = result.second
        agents = result.third.first
        page = result.third.second?.takeIf { it.id == selected }
        val item = library(preparedOnly, area).firstOrNull { it.fact.id == selected }
        val talk = agent
        if (gone) {
            hide(model)
            io(model, { own(model) }) { plan() }
            return
        }
        if (item == null && talk == null) selected = null
        if (talk != null) {
            val shown = listOfNotNull(talk.result?.id) + page?.past.orEmpty().map { it.id } + listOfNotNull(page?.old?.let { OLD_RESULT })
            if (study !in shown) study = null
        } else if (item?.status != GoalStatus.READY || item.lesson == null || item.artifact != study) study = null
        if (item?.status != GoalStatus.READY || item.token != log?.first) log = null
        val stamp = item?.takeIf { it.status == GoalStatus.READY && it.task != null }?.let(::datedKey)
        if (taskNote?.first != stamp) taskNote = null
        if (taskItem?.first != stamp) taskItem = null
        if (item?.health == null) journalDay = null
        if (opensResult) {
            opensResult = false
            talk?.result?.let { read(model, it) }
        }
    }

    private fun withdraw(model: ShellViewModel) {
        hide(model)
        enabled = false
        clear()
    }

    fun enable(model: ShellViewModel, on: Boolean) {
        if (!own(model)) return
        if (!on) withdraw(model)
        epoch++
        viewModelScope.launch {
            // The one stop switch: it also ends the jobs, the alarms, and the reading of the talk.
            val ok = io(model, { !on || own(model) }) { setGoalsEnabled(on); plan() } != null
            // The cards of the talk follow the switch.
            model.memoryPage.suggestions.restore()
            load(model)
            failed = !ok
        }
    }

    // Closing a foldable can stop the inner activity for screen-off *before* its configuration change.
    // Hide the in-memory draft immediately. Only a quick return on the cover can reclaim it.
    fun screenStopped(model: ShellViewModel, innerScreenOff: Boolean) {
        if (composer == null && log == null && taskNote == null && taskItem == null) return
        model.voice.stop()
        if (!innerScreenOff || reading || !shows(model) || switchingDisplay) {
            discardInput(model)
            return
        }
        switchingDisplay = true
        coverSession = model.memoryStore.actionSession
        coverDeadline = SystemClock.elapsedRealtime() + DISPLAY_SWITCH_MS
        coverTimeout = viewModelScope.launch {
            delay(DISPLAY_SWITCH_MS)
            discardInput(model)
        }
    }

    fun resumeInput(model: ShellViewModel, onCover: Boolean) {
        if (!switchingDisplay) return
        if (onCover && SystemClock.elapsedRealtime() < coverDeadline && shows(model) &&
            coverSession != null && coverSession == model.memoryStore.actionSession) {
            endSwitch()
        } else discardInput(model)
    }

    private fun endSwitch() {
        coverTimeout?.cancel()
        coverTimeout = null
        coverSession = null
        switchingDisplay = false
    }

    private fun discardInput(model: ShellViewModel) {
        log = null
        taskNote = null
        taskItem = null
        cancelCapture(model)
    }

    fun cancelCapture(model: ShellViewModel) {
        endSwitch()
        removeFile()
        lessonTime.clear()
        composer?.let { model.closeComposer(it) }
        composer = null
        ticket = null
        picking = false
        editing = null
        day = null
        dating = false
        capability = GoalCapability.LESSON
        picks = emptySet()
        if (note == R.string.week_need || note == R.string.lesson_time_removed) note = 0
        course = CourseChoice()
    }

    fun select(kind: GoalCapability) {
        if (composer?.busy != false || editing != null || capability == kind) return
        removeFile()
        lessonTime.clear()
        ticket = null
        day = null
        dating = false
        capability = kind
        picks = emptySet()
        note = 0
        course = CourseChoice()
    }

    fun holds(model: ShellViewModel, state: ComposerState) =
        composer === state && shows(model) && model.memoryStore.actionSession == session

    fun suggestTime(model: ShellViewModel, state: ComposerState) {
        if (composer !== state || state.busy || switchingDisplay) return
        if (!holds(model, state)) return cancelCapture(model)
        if (note == R.string.lesson_time_removed) note = 0
        lessonTime.open(viewModelScope, model.getApplication<android.app.Application>()) {
            holds(model, state) && !switchingDisplay && !state.busy && editing == null && capability == GoalCapability.LESSON
        }
    }

    fun chooseTime(model: ShellViewModel, state: ComposerState, calendar: TimeCalendar) {
        if (composer !== state || state.busy || switchingDisplay) return
        if (!holds(model, state)) return cancelCapture(model)
        if (editing != null || capability != GoalCapability.LESSON) return
        val app = model.getApplication<android.app.Application>()
        if (!lessonTime.choose(app, calendar)) {
            failed = false
            note = R.string.lesson_time_removed
        }
    }

    fun removeCalendar(state: ComposerState) {
        if (composer === state && !state.busy) lessonTime.clear()
    }

    fun removeFile() {
        reader?.cancel()
        file = null
        reading = false
        fileFailed = false
        noteOnly = false
        if (note == R.string.visit_unavailable || note == R.string.visit_need_note) note = 0
    }

    fun toggleNoteOnly(state: ComposerState) {
        if (composer !== state || state.busy || picking) return
        val on = !noteOnly
        removeFile()
        noteOnly = on
    }

    fun pick() {
        val state = composer ?: return
        if (state.busy || picking || capability != GoalCapability.VISIT) return
        ticket = state
        picking = true
        if (runCatching { checkNotNull(launcher)() }.isFailure) {
            picking = false
            removeFile()
            fileFailed = true
        }
    }

    fun picked(model: ShellViewModel, uri: Uri?) {
        val state = ticket
        ticket = null
        picking = false
        if (state == null || state !== composer) return
        if (!shows(model) || model.memoryStore.actionSession != session) return cancelCapture(model)
        if (uri == null) return
        removeFile()
        reading = true
        val app = model.getApplication<android.app.Application>()
        reader = viewModelScope.launch {
            val result = runCatching { selectDocument(app, uri).let { VisitSource(it, extractDocument(app, it)) } }
            ensureActive()
            if (composer !== state || capability != GoalCapability.VISIT) return@launch
            if (!shows(model) || model.memoryStore.actionSession != session) {
                cancelCapture(model)
                return@launch
            }
            file = result.getOrNull()
            fileFailed = result.isFailure
            reading = false
        }
    }

    fun hide(model: ShellViewModel) {
        opensResult = false
        cancelCapture(model)
        log = null
        taskNote = null
        taskItem = null
        journalDay = null
        reply?.let(model::closeComposer)
        reply = null
        open = false
        area = null
        selected = null
        study = null
        failed = false
        note = 0
    }

    fun back(model: ShellViewModel) {
        when {
            composer != null -> if (composer?.busy != true) cancelCapture(model)
            study != null -> study = null
            // The list behind a page is of the first ledger. A goal from the talk is not in it.
            agent != null -> hide(model)
            selected != null -> {
                selected = null
                log = null
                taskNote = null
                taskItem = null
            }
            else -> hide(model)
        }
    }

    fun library(resultsOnly: Boolean, domain: MemoryArea?) = views.filter {
        (!resultsOnly || it.prepared) && (domain == null || domain == MemoryArea.ME || it.capability.area == domain)
    }

    fun show(model: ShellViewModel, id: String?, artifact: String? = null, prepared: Boolean = false,
             domain: MemoryArea? = null) {
        hide(model)
        model.voice.stop()
        preparedOnly = prepared
        area = domain
        selected = id
        study = artifact
        open = true
        refresh(model, invalidate = true)
    }

    /** Opens a goal from the talk. With [result], it opens its present result, and the goal then knows that the owner saw it. */
    fun showAgent(model: ShellViewModel, id: String, result: Boolean = false) {
        hide(model)
        model.voice.stop()
        selected = id
        open = true
        lateinit var state: ComposerState
        state = ComposerState(2_000, {
            val words = state.draft.text.trim()
            if (words.isNotEmpty() && agent != null) {
                state.busy = true
                state.cancellable = false
                change(model, { state.draft = com.alpha.assistant.data.Draft() }, { state.busy = false }) { answerGoal(id, words, it) }
            }
        }, {})
        reply = state
        opensResult = result
        refresh(model)
    }

    /** Opens a result that has a screen or a lesson. A question stays on the page of the goal. */
    fun read(model: ShellViewModel, result: AgentResult) {
        val goal = agent ?: return
        if (result.kind != ResultKind.QUESTION) study = result.id
        if (result.id == goal.result?.id && !goal.opened) change(model) { openResult(goal.fact.id, result.id, it) }
    }

    /** One change of a goal from the talk. The background work and the notices follow it. */
    fun change(model: ShellViewModel, done: () -> Unit = {}, end: () -> Unit = {}, block: MemoryStore.(now: Long) -> Unit) =
        write(model, done, end) { block(System.currentTimeMillis()); plan() }

    fun stop(model: ShellViewModel, id: String) = change(model) { stopRun(id, it) }

    fun less(model: ShellViewModel, id: String) =
        change(model, { note = R.string.goalwork_less_done }) { changeGoal(id, null, null, null, true, it) }

    private fun MemoryStore.plan() {
        AgentJobs.plan(this)
        MemoryJobs.reschedule(this)
    }

    fun capture(model: ShellViewModel, edit: GoalView? = null) {
        if (!shows(model)) return
        hide(model)
        model.voice.stop()
        lateinit var state: ComposerState
        state = ComposerState(500, { send(model, state) }, { cancelCapture(model) })
        if (edit != null) {
            state.draft = state.draft.copy(text = edit.goalText)
            capability = edit.capability
            day = edit.day
            picks = edit.selection.intersect(weekChoices().map { it.weekLink }.toSet())
        }
        editing = edit
        session = model.memoryStore.actionSession
        composer = state
        lessonTime.check(model.getApplication<android.app.Application>())
    }

    fun send(model: ShellViewModel, state: ComposerState, task: String = "") {
        val edit = editing
        val visit = capability == GoalCapability.VISIT
        val dated = DatedGoals.supports(capability)
        val typed = state.draft.text.trim()
        val text = typed.ifEmpty { task }
        if (switchingDisplay || composer !== state || text.isEmpty()) return
        if (model.memoryStore.actionSession != session) return cancelCapture(model)
        if (visit && (picking || reading || fileFailed)) return
        if ((visit || dated) && day?.isBefore(LocalDate.now()) != false) {
            dating = true
            return
        }
        val link = course.picked
        if (capability == GoalCapability.COURSE && edit == null && link == null) return
        val links = picks.takeIf { capability == GoalCapability.WEEKLY }
        if (links != null) {
            val usable = weekChoices().map { it.weekLink }.toSet()
            if (links.size !in 1..8 || !usable.containsAll(links)) {
                if (views.isNotEmpty()) picks = links.intersect(usable)
                note = R.string.week_need
                return
            }
        }
        val current = edit?.let { old -> views.firstOrNull { it.fact.id == old.fact.id && it.token == old.token && it.fact.revision == old.fact.revision } }
        if (edit != null && current == null) {
            failed = true
            return
        }
        if (busy || !shows(model)) return
        val fileEdit = when {
            current == null || !visit -> null
            noteOnly -> VisitFileEdit.NoteOnly
            else -> file?.let { VisitFileEdit.Replace(it) }
        }
        val missing = when {
            current?.visitFile == VisitFileStatus.UNAVAILABLE && fileEdit == null -> R.string.visit_unavailable
            fileEdit == VisitFileEdit.NoteOnly && (typed.isEmpty() || HealthGoals.isVisitTask(model.getApplication<android.app.Application>(), typed)) ->
                R.string.visit_need_note
            else -> 0
        }
        if (missing != 0) {
            failed = false
            note = missing
            return
        }
        val window = lessonTime.window.takeIf { edit == null && capability == GoalCapability.LESSON }
        if (window != null && !lessonTime.usable(model.getApplication<android.app.Application>(), window)) {
            lessonTime.clear()
            failed = false
            note = R.string.lesson_time_removed
            return
        }
        state.busy = true
        state.cancellable = false
        val kind = capability
        val date = day.takeIf { visit || dated }
        val source = file.takeIf { visit }
        write(model, { if (composer === state) hide(model) }, { state.busy = false; state.cancellable = true }) {
            if (current == null) saveGoal(text, kind, date, source, course = link, selection = links ?: emptySet(), window = window)
            else changeGoal(current, GoalAction.EDIT, text, date, selection = links, fileEdit = fileEdit)
        }
    }

    fun act(model: ShellViewModel, view: GoalView, action: GoalAction, value: String = "", day: LocalDate? = null) {
        if (action == GoalAction.RESUME && views.none { it.fact.id == view.fact.id && it.canResume }) return
        if (views.none { it.fact.id == view.fact.id && it.token == view.token && it.artifact == view.artifact }) return
        write(model, {
            if (action == GoalAction.LOG) log = null
            if (action == GoalAction.TASK_NOTE) taskNote = null
            if (action == GoalAction.ADD_ITEM) taskItem = null
            if (action == GoalAction.DISMISS) {
                selected = null
                study = null
                note = R.string.goal_dismissed
            }
            if (action == GoalAction.LESS && !view.less) note = R.string.goal_less_done
        }) { changeGoal(view, action, value, day) }
    }

    fun updatePlan(model: ShellViewModel, view: GoalView, action: String, value: Any?) {
        if (views.none { it.fact.id == view.fact.id && it.token == view.token && it.artifact == view.artifact && it.status == GoalStatus.READY }) return
        write(model, {}) { updateBenchmark(view, action, value) }
    }

    fun rate(model: ShellViewModel, view: GoalView, report: GoalReport?) {
        if (views.none { it.fact.id == view.fact.id && it.token == view.token && it.artifact == view.artifact }) return
        write(model, {}) { rateGoal(view, report) }
    }

    private fun write(model: ShellViewModel, done: () -> Unit, end: () -> Unit = {}, block: MemoryStore.() -> Unit) {
        if (busy || !shows(model)) return end()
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

/** The goal from the talk that needs the owner: an urgent or a new result first, then a question. */
internal fun GoalDesk.waiting(): AgentGoal? = agents.filter {
    it.state == GoalState.READY || it.state == GoalState.WAITING && it.waits == Waits.ANSWER || it.afterDate && it.state == GoalState.NEXT
}.minWithOrNull(compareBy({ it.result?.urgent != true }, { it.state }, { it.day ?: LocalDate.MAX }))

internal fun GoalDesk.featured(): GoalView? {
    val now = System.currentTimeMillis()
    return views.firstOrNull {
        val recent = now - it.lastChanged < NOTICE_MS
        val current = when (it.status) {
            GoalStatus.READY, GoalStatus.FAILED -> true
            GoalStatus.PENDING -> recent || it.day == null && it.capability != GoalCapability.COURSE
            GoalStatus.BLOCKED -> recent
            else -> false
        }
        current && !it.less && (it.snoozedUntil ?: 0L) <= now &&
            (it.capability != GoalCapability.BENCHMARK || now - it.due < WORK_CARD_MS) &&
            (it.capability != GoalCapability.WEEKLY || it.status == GoalStatus.READY && it.week != null)
    }
}

@Composable internal fun goalDesk(): GoalDesk {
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
    val contract = remember { LocalGoalDocument() }
    val picker = rememberLauncherForActivityResult(contract) { desk.picked(model, it) }
    DisposableEffect(desk, picker) {
        desk.launcher = { picker.launch(arrayOf("application/pdf", "text/plain", "text/markdown", "text/x-markdown", "application/octet-stream")) }
        onDispose { desk.launcher = null }
    }
    LaunchedEffect(desk, updates, space, temporary, facts) {
        if (activity.lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) desk.refresh(model)
    }
    DisposableEffect(activity, desk, model) {
        val wide = activity.windowManager.currentWindowMetrics.bounds.width() / activity.resources.displayMetrics.density >= 600
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                desk.resumeInput(model, onCover = !wide)
                desk.lessonTime.check(activity.applicationContext)
                desk.refresh(model, invalidate = true)
            }
            if (event == Lifecycle.Event.ON_STOP) {
                desk.suspendViews()
                if (!activity.isChangingConfigurations && !desk.picking) {
                    val screenOff = ToolWidgets.isLocked(activity) || !activity.getSystemService(PowerManager::class.java).isInteractive
                    desk.screenStopped(model, innerScreenOff = screenOff && wide)
                }
            }
        }
        activity.lifecycle.addObserver(observer)
        onDispose { activity.lifecycle.removeObserver(observer) }
    }
    return desk
}

private fun why(view: GoalView): Int = when {
    view.status == GoalStatus.FAILED -> R.string.gp_why_retry
    view.reconfirm -> R.string.goal_why_changed
    view.capability == GoalCapability.WEEKLY && view.status == GoalStatus.PENDING -> R.string.week_quiet
    view.capability == GoalCapability.WEEKLY && view.status == GoalStatus.READY -> R.string.week_ready
    view.capability == GoalCapability.WEEKLY && view.status == GoalStatus.BLOCKED -> R.string.week_blocked
    else -> datedWhy(view) ?: benchmarkWhy(view) ?: healthWhy(view) ?: courseWhy(view) ?: defaultGoalReason(view)
}

private fun defaultGoalReason(view: GoalView) = when (view.status) {
    GoalStatus.READY -> when {
        view.review -> R.string.goal_why_review
        view.cursor > 0 || view.feedback != null -> R.string.goal_why_continue
        view.lesson?.subject == "ai.experts" -> R.string.goal_why_experts
        else -> R.string.goal_why_ready
    }
    GoalStatus.PENDING -> if (view.completedAt != null) R.string.goal_why_waiting else R.string.goal_why_pending
    GoalStatus.BLOCKED -> when {
        view.learned -> R.string.goalwork_learned
        view.duplicateLesson -> R.string.goalwork_duplicate
        view.canResume -> R.string.goal_why_blocked
        else -> R.string.benchmark_ui_why_blocked
    }
    GoalStatus.PAUSED -> R.string.goal_why_paused
    GoalStatus.DONE -> R.string.goal_why_done
    GoalStatus.STOPPED -> R.string.goal_why_stopped
    GoalStatus.DISMISSED -> R.string.goal_why_dismissed
    GoalStatus.FAILED -> R.string.goal_why_failed
}

@Composable internal fun GoalNotice(desk: GoalDesk) {
    val id = if (desk.failed) R.string.goal_failed else desk.note
    if (id != 0) Text(stringResource(id), Modifier.then(PoliteLiveRegion), style = AlphaStyle.small)
}

@Composable internal fun GoalToggle(model: ShellViewModel) {
    val desk = goalDesk()
    if (!desk.own(model)) return
    val page = model.memoryPage
    Column {
        SwitchRow(stringResource(R.string.goal_assistance), desk.enabled, true, hint = stringResource(
            // With no reader, the owner adds each goal.
            if (page.suggestions.book.rules.cloud || personalAreas.any { page.cloudRules.agreed(it, page.recipient) }) R.string.goal_toggle_note
            else R.string.goal_toggle_manual)) { desk.enable(model, it) }
        GoalNotice(desk)
    }
}

internal fun GoalView.lessonButton() = when {
    capability == GoalCapability.COURSE && (cursor > 0 || feedback != null) -> R.string.gp_practice_resume
    cursor > 0 || feedback != null -> R.string.goal_continue
    capability == GoalCapability.COURSE -> R.string.cp_start
    review -> R.string.goal_review
    else -> R.string.goal_open
}

@Composable internal fun GoalConversation(model: ShellViewModel, desk: GoalDesk, standalone: Boolean = false) {
    if (!desk.shows(model) || desk.composer != null) return
    val talk = desk.waiting()
    val view = desk.featured().takeIf { talk == null }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        GoalNotice(desk)
        if (talk != null) WaitingCard(model, desk, talk)
        else if (view != null && view.capability == GoalCapability.WEEKLY) WeekCard(model, desk, view) else if (view != null) AlphaCard(Modifier.fillMaxWidth(), onClick = { desk.show(model, view.fact.id) }) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val ready = view.status == GoalStatus.READY
                val health = view.healthRelated
                val work = view.capability == GoalCapability.BENCHMARK
                val dated = DatedGoals.supports(view.capability)
                val title = if (dated) stringResource(datedTitle(view.capability)) else if (health) stringResource(healthTitle(view)) else if (ready && work) stringResource(R.string.benchmark_ui_ready_title)
                    else if (ready) view.lesson?.title ?: view.goalText else view.goalText
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = AlphaStyle.block) {
                        if (health) AlphaIcon(Glyph.Calendar, Modifier.padding(8.dp), color = ResonanceContext.Health.foreground(isSystemInDarkTheme()))
                        else AlphaIcon(if (work) Glyph.Flask else if (dated) Glyph.Calendar else Glyph.Learn, Modifier.padding(8.dp), accent = true)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(goalArea(view.capability)), style = AlphaStyle.label)
                        Text(stringResource(R.string.goal_device), style = AlphaStyle.small)
                    }
                    AlphaIcon(Glyph.Chevron)
                }
                Text(title, style = AlphaStyle.readingSection, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!standalone && ready && !health && !dated) Text(view.goalText, style = AlphaStyle.small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                view.day?.let {
                    val date = if (view.capability == GoalCapability.SLEEP)
                        stringResource(R.string.sleep_checkin, goalDate(it.plusDays(14))) else goalDate(it)
                    Text(date, style = AlphaStyle.small)
                }
                Text(stringResource(why(view)), style = AlphaStyle.small)
                LessonTimeOffer(view)
                if (work && ready) Text(stringResource(if (view.benchmark?.let(BenchmarkGoals::isComplete) == true)
                    R.string.benchmark_ui_finish else R.string.benchmark_ui_next), style = AlphaStyle.small)
                AlphaButton(onClick = { desk.show(model, view.fact.id, if (ready) view.artifact else null) },
                    modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(if (!ready) R.string.goal_details else if (health) healthOpen(view)
                        else if (work) R.string.benchmark_ui_open else if (dated) datedOpen(view.capability) else view.lessonButton()))
                }
            }
        }
    }
}

@Composable internal fun GoalCapture(model: ShellViewModel, desk: GoalDesk, compact: Boolean = false) {
    val composer = desk.composer ?: return
    if (desk.switchingDisplay || !desk.shows(model)) return
    Column(Modifier.widthIn(max = 620.dp).fillMaxWidth()) {
        val scroll = rememberScrollState()
        LaunchedEffect(desk.file, desk.fileFailed, desk.failed, desk.note) {
            if (desk.file != null || desk.fileFailed || desk.failed || desk.note != 0) {
                withFrameNanos { }
                scroll.scrollTo(scroll.maxValue)
            }
        }
        Column(Modifier.weight(1f, fill = false).heightIn(max = 280.dp).verticalScroll(scroll).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AlphaIcon(Glyph.Lock)
                Text(stringResource(R.string.goal_private), style = AlphaStyle.label, modifier = Modifier.weight(1f))
                TextButton(onClick = { desk.cancelCapture(model) }, enabled = !composer.busy) {
                    Text(stringResource(R.string.goal_cancel))
                }
            }
            HealthCapture(desk, composer) { desk.send(model, composer, it) }
            CourseCapture(model, desk, composer)
            LessonTimeCapture(model, desk, composer)
            GoalNotice(desk)
        }
        Composer(model, context = { desk.pick() }, compact = compact, attach = desk.capability == GoalCapability.VISIT,
            placeholder = goalHint(desk.capability), destination = composer, label = R.string.goal_new, settings = {}, liveVoice = false)
    }
}

@Composable internal fun GoalLibrary(model: ShellViewModel, desk: GoalDesk, workspace: Boolean) {
    if (!desk.shows(model)) return
    val area = model.memoryPage.area.takeUnless { workspace }
    val items = desk.library(workspace, area)
    if (workspace) WorkList(model, desk) else AgentLibrary(model, desk, area)
    if (items.isEmpty()) return
    val mixed = items.any { it.capability.area != MemoryArea.LEARNING }
    AlphaCard(Modifier.fillMaxWidth(), onClick = { desk.show(model, null, prepared = workspace, domain = area) }) {
        Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            AlphaIcon(if (workspace) Glyph.Folder else Glyph.Target, accent = true)
            Column(Modifier.weight(1f)) {
                Text(stringResource(if (!workspace) R.string.goal_list else if (mixed) R.string.visit_prepared else R.string.goal_prepared), style = AlphaStyle.heading)
                Text(stringResource(if (mixed) R.string.visit_progress else R.string.goal_progress, items.size,
                    items.count { if (mixed) it.status == GoalStatus.READY else it.completedAt != null }), style = AlphaStyle.small)
            }
            AlphaIcon(Glyph.Chevron)
        }
    }
    val only = items.singleOrNull()?.takeIf { workspace && !desk.busy && it.status == GoalStatus.READY && it.artifact != null }
    val lesson = only?.lesson
    // The Workspace header column puts this shortcut below the list card.
    if (only != null && lesson != null) Column(Modifier.fillMaxWidth().padding(top = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(lesson.title, style = AlphaStyle.heading)
        AlphaButton(onClick = { desk.show(model, only.fact.id, only.artifact, prepared = true) },
            modifier = Modifier.fillMaxWidth()) { Text(stringResource(only.lessonButton())) }
    }
}

@Composable internal fun GoalPanel(model: ShellViewModel, desk: GoalDesk, openApp: (String) -> Unit, openAutomation: (String) -> Unit) {
    if (desk.switchingDisplay || !desk.open || !desk.shows(model)) return
    desk.agent?.let { AgentGoalPage(model, it.fact.id, openApp, openAutomation); return }
    val items = desk.library(desk.preparedOnly, desk.area)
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
        Text(stringResource(if (!desk.preparedOnly) R.string.goal_list else if (items.any { it.capability.area != MemoryArea.LEARNING }) R.string.visit_prepared else R.string.goal_prepared),
            Modifier.semantics { heading() }, style = AlphaStyle.readingSection)
        GoalNotice(desk)
        if (!desk.preparedOnly) GoalSummary(items)
        items.forEach { item ->
            key(item.fact.id) {
                val current = desk.selected == item.fact.id
                val frame = if (current) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, AlphaStyle.card)
                    else Modifier
                AlphaCard(frame.fillMaxWidth().semantics { selected = current }, onClick = {
                    desk.show(model, item.fact.id, prepared = desk.preparedOnly, domain = desk.area)
                }) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        item.lesson?.let { Text(it.title, style = AlphaStyle.heading) }
                        val title = when {
                            item.capability == GoalCapability.WEEKLY -> stringResource(R.string.week_title)
                            DatedGoals.supports(item.capability) -> stringResource(datedTitle(item.capability))
                            item.healthRelated -> stringResource(healthTitle(item))
                            else -> item.goalText
                        }
                        Text(title, style = AlphaStyle.body)
                        item.day?.let { Text(goalDate(it), style = AlphaStyle.small) }
                        Text(stringResource(why(item)), style = AlphaStyle.small)
                        if (!desk.preparedOnly) GoalProgress(item)
                    }
                }
            }
        }
    }
}

/** [past]: the page of a goal from the talk shows this earlier result, and its own ledger has the controls. */
@Composable internal fun GoalDetail(model: ShellViewModel, desk: GoalDesk, view: GoalView, past: Boolean = false) {
    val status = view.status
    val lesson = view.progress.takeIf { status == GoalStatus.READY && !past }
    val ready = lesson != null
    if (lesson != null && view.artifact != null && desk.study == view.artifact) {
        Column {
            GoalNotice(desk)
            val course = view.capability == GoalCapability.COURSE
            val label = if (course) R.string.saved_course_practice else if (view.review) R.string.goal_review else R.string.goal_lesson
            GoalLesson(view.artifact, lesson, label, chart = !course, desk.busy, { action, value -> desk.act(model, view, action, value) }, { desk.study = null })
        }
        return
    }
    val scroll = key(view.fact.id) { rememberScrollState() }
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextButton(onClick = { desk.back(model) }) { Text(stringResource(R.string.goal_back)) }
        Text(stringResource(R.string.goal_device), style = AlphaStyle.label, color = MaterialTheme.colorScheme.onSurfaceVariant)
        val work = view.capability == GoalCapability.BENCHMARK
        val dated = DatedGoals.supports(view.capability)
        val title = when {
            view.capability == GoalCapability.WEEKLY -> stringResource(R.string.week_title)
            dated -> stringResource(datedTitle(view.capability))
            view.healthRelated -> stringResource(healthTitle(view))
            work -> stringResource(R.string.benchmark_ui_title)
            else -> view.goalText
        }
        Text(title, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
        if (work || view.capability == GoalCapability.WEEKLY) Text(view.goalText, style = AlphaStyle.body)
        view.courseTitle?.let { title ->
            Text(stringResource(R.string.cp_link, title), style = AlphaStyle.label)
        }
        if (!past) Text(stringResource(why(view)), style = AlphaStyle.body)
        if (view.visitFile == VisitFileStatus.UNAVAILABLE && status != GoalStatus.DISMISSED)
            Text(stringResource(R.string.visit_unavailable), style = AlphaStyle.body)
        LessonTimeOffer(view)
        if (status == GoalStatus.PENDING && view.completedAt != null) {
            Text(stringResource(R.string.goal_next_review,
                java.text.DateFormat.getDateInstance().format(java.util.Date(view.due))), style = AlphaStyle.label)
        }
        view.preparedAt?.let {
            Text(stringResource(R.string.gp_prepared_on,
                java.text.DateFormat.getDateInstance().format(java.util.Date(it))), style = AlphaStyle.small)
        }
        GoalNotice(desk)
        if (view.healthRelated) HealthDetail(model, desk, view)
        if (work && status == GoalStatus.FAILED)
            Text(stringResource(R.string.benchmark_ui_boundary), style = AlphaStyle.label)
        else if (work) WorkDetail(model, desk, view)
        if (dated) DatedDetail(model, desk, view)
        if (view.capability == GoalCapability.WEEKLY) WeekDetail(model, desk, view)
        view.lesson?.let { plan ->
            Text(plan.title, style = AlphaStyle.heading)
            val practice = view.capability == GoalCapability.COURSE
            if (view.completedAt != null) Text(stringResource(if (practice) R.string.gp_practice_date else R.string.goal_completed_on,
                java.text.DateFormat.getDateInstance().format(java.util.Date(view.completedAt))), style = AlphaStyle.small)
            if (!ready && view.completedAt != null) {
                var expanded by remember(view.artifact) { mutableStateOf(false) }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(stringResource(when {
                        practice && expanded -> R.string.gp_practice_hide
                        practice -> R.string.gp_practice_read
                        expanded -> R.string.goal_hide_lesson
                        else -> R.string.goal_read_lesson
                    }))
                }
                if (expanded) plan.steps.forEach { step ->
                    Text(step.text, style = AlphaStyle.body)
                    if (view.capability == GoalCapability.COURSE) {
                        step.question?.let { Text(it, style = AlphaStyle.label) }
                        Text(step.explanation, style = AlphaStyle.body)
                    }
                }
            } else Text(stringResource(R.string.goal_step, (view.cursor + 1).coerceAtMost(plan.steps.size), plan.steps.size), style = AlphaStyle.small)
            Text(stringResource(R.string.goal_sources), style = AlphaStyle.label)
            plan.steps.map { it.source }.filter { it.isNotEmpty() }.distinct().forEach { Text(it, style = AlphaStyle.small) }
        }
        if (ready) AlphaButton(onClick = { desk.show(model, view.fact.id, view.artifact, desk.preparedOnly, desk.area) }) {
            Text(stringResource(view.lessonButton()))
        }
        if (past) return@Column
        OldGoalAgreement(model, desk, view)
        if (view.preparedAt != null && status != GoalStatus.DISMISSED)
            GoalFeedback(view, desk.busy) { desk.rate(model, view, it) }
        HorizontalDivider()
        Text(stringResource(R.string.goal_controls), style = AlphaStyle.heading)
        val active = status != GoalStatus.DONE && status != GoalStatus.STOPPED && status != GoalStatus.DISMISSED
        val missingCourse = view.capability == GoalCapability.COURSE && status == GoalStatus.BLOCKED && view.course == null
        val actions = buildList {
            // A blocked Work tracker already offers Resume as Try again.
            if (status == GoalStatus.PENDING || status == GoalStatus.READY) add(GoalAction.PAUSE to R.string.goal_pause)
            else if (view.canResume && !(work && status == GoalStatus.BLOCKED)) add(GoalAction.RESUME to R.string.goal_resume)
            if (active) add(GoalAction.STOP to R.string.goal_stop)
            if (active) add(GoalAction.LESS to if (view.less) R.string.goal_less_undo else R.string.goal_less)
            if (status == GoalStatus.READY && !view.less && view.preparedAt != null) add(
                if ((view.snoozedUntil ?: 0L) > System.currentTimeMillis()) GoalAction.UNSNOOZE to R.string.gp_show
                else GoalAction.SNOOZE to R.string.gp_later)
            if (status != GoalStatus.DISMISSED && status != GoalStatus.DONE) add(GoalAction.DISMISS to R.string.goal_dismiss)
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (!missingCourse && status != GoalStatus.DISMISSED &&
                (status != GoalStatus.DONE || !dated && view.capability !in setOf(GoalCapability.BENCHMARK, GoalCapability.COURSE))) TextButton(onClick = { desk.capture(model, view) }, enabled = !desk.busy) {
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
