package com.alpha.assistant.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.alpha.assistant.courses.CoursePreparationState
import com.alpha.assistant.courses.CoursePrepared
import com.alpha.assistant.courses.CourseSnapshot
import com.alpha.assistant.R
import com.alpha.assistant.automations.AutomationRuntime
import com.alpha.assistant.memory.*
import com.alpha.assistant.tools.ArtifactCard
import com.alpha.assistant.tools.LISTED_TITLE_CUT
import com.alpha.assistant.tools.MiniAppActionDialogs
import com.alpha.assistant.tools.MiniAppActions
import com.alpha.assistant.tools.ToolContent
import com.alpha.assistant.tools.designedCut
import kotlinx.coroutines.delay
import androidx.compose.runtime.produceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

private const val STORE_LESSON = "store:"

@Composable private fun whenText(at: Long): String {
    val time = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
    val clock = talkTime(time.toLocalTime())
    val today = LocalDate.now()
    return when (time.toLocalDate()) {
        today -> stringResource(R.string.talk_today, clock)
        today.plusDays(1) -> stringResource(R.string.talk_tomorrow, clock)
        else -> stringResource(R.string.talk_date_time, talkDay(time.toLocalDate()), clock)
    }
}

@Composable private fun GoalChip(text: String, tone: AlphaTone?) {
    val colors = MaterialTheme.colorScheme
    Text(text, Modifier.background(tone?.soft ?: colors.surfaceVariant, AlphaStyle.pill).padding(horizontal = 12.dp, vertical = 5.dp),
        color = tone?.onSoft ?: colors.onSurface, style = AlphaStyle.label)
}

/** Without a network, Android does not start the job, so a goal that is due stays [GoalState.ACTIVE] in the ledger. */
private fun AgentGoal.needsNetwork(offline: Boolean, now: Long = System.currentTimeMillis()) = waits == Waits.NETWORK ||
    offline && state == GoalState.ACTIVE && (wakeAt ?: Long.MAX_VALUE) <= now

private val AgentGoal.asks get() = afterDate && state == GoalState.NEXT || waits == Waits.ANSWER

/** The last run failed or was stopped, and no other reason stops the goal now. */
private val AgentGoal.failed get() = waits == Waits.RETRY || fault != null && waits == null && !afterDate &&
    state != GoalState.PREPARING && state != GoalState.PAUSED && state != GoalState.FINISHED

/** The progress of the open run of [goal]. */
@Composable private fun runOf(goal: AgentGoal): RunProgress? {
    val run by AgentRuns.current.collectAsStateWithLifecycle()
    return run?.takeIf { goal.state == GoalState.PREPARING && it.occurrence == goal.occurrence }
}

/** [fresh]: the result was new when the owner came to this page. */
@Composable private fun GoalChips(goal: AgentGoal, noNetwork: Boolean, fresh: Boolean = false, kept: Boolean = false) {
    val tones = AlphaStyle.colors(isSystemInDarkTheme())
    val asks = goal.asks
    val ready = goal.state == GoalState.READY || kept && asks || fresh && goal.state == GoalState.NEXT
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (asks) GoalChip(stringResource(R.string.goalwork_state_answer), tones.warning)
        if (ready) GoalChip(stringResource(R.string.goalwork_state_ready), tones.success)
        if (!asks && !ready) if (goal.failed && !noNetwork) {
            if (goal.fault?.kind == RunFailure.STOPPED) GoalChip(stringResource(R.string.goalwork_state_stopped), null)
            else GoalChip(stringResource(R.string.goalwork_state_failed), AlphaTone(tones.error, tones.errorSoft, tones.onErrorSoft))
        } else GoalChip(stringResource(if (noNetwork) R.string.goalwork_state_network else when (goal.state) {
            GoalState.ACTIVE -> R.string.goalwork_state_active
            GoalState.WAITING -> R.string.goalwork_state_waiting
            GoalState.PREPARING -> R.string.goalwork_state_preparing
            GoalState.READY -> R.string.goalwork_state_ready
            GoalState.NEXT -> R.string.goalwork_state_next
            GoalState.FINISHED -> R.string.goalwork_state_finished
            GoalState.PAUSED -> R.string.goalwork_state_paused
        }), if (goal.state == GoalState.PREPARING) AlphaTone(tones.accent, tones.accentSoft, tones.accent) else null)
    }
}

@Composable private fun goalDetail(goal: AgentGoal): String {
    val area = stringResource(goal.fact.details.area.label)
    val day = goal.day?.let { talkDay(it, weekday = true) } ?: return area
    return "$area · " + (goal.time?.let { stringResource(R.string.talk_date_time, day, talkTime(it)) } ?: day)
}

/** The sentence of the state: what Alphy does now, or what stops it. */
@Composable private fun stateText(goal: AgentGoal, noNetwork: Boolean): String? = when (if (noNetwork) Waits.NETWORK else goal.waits) {
    Waits.NETWORK -> R.string.goalwork_wait_network
    Waits.LIMIT -> R.string.goalwork_wait_limit
    Waits.RETRY -> R.string.goalwork_wait_retry
    Waits.DATE -> R.string.goalwork_wait_date
    Waits.ANSWER -> null
    null -> when (goal.state) {
        GoalState.ACTIVE -> if (goal.wakeAt != null) R.string.goalwork_active else R.string.goalwork_active_quiet
        GoalState.PREPARING -> R.string.goalwork_preparing
        GoalState.NEXT -> (if (goal.wakeAt != null) R.string.goalwork_next_timed else R.string.goalwork_next).takeUnless { goal.afterDate }
        GoalState.FINISHED -> R.string.goalwork_finished
        GoalState.PAUSED -> if (goal.pausedByUser) R.string.goalwork_paused
            else return stringResource(R.string.goalwork_unagreed, stringResource(goal.fact.details.area.label))
        GoalState.READY, GoalState.WAITING -> null
    }
}?.let { stringResource(it) }

/** Null: only the general text of a failure is true. */
private val RunFault.title get() = when (kind) {
    RunFailure.UNKNOWN -> if (step == null) null else R.string.goalwork_fault_unknown
    RunFailure.INVALID -> R.string.run_invalid
    RunFailure.NOT_SENT -> R.string.goalwork_fault_not_sent
    RunFailure.STOPPED -> R.string.goalwork_state_stopped
}

/** What Alphy does after the failure of [goal]. */
@Composable private fun afterFault(goal: AgentGoal): String {
    val again = goal.wakeAt.takeIf { goal.waits == null && goal.fault?.kind != RunFailure.STOPPED }
    return if (again == null) stringResource(R.string.goalwork_no_repeat) else stringResource(R.string.goalwork_repeats, whenText(again))
}

@Composable private fun factsText(count: Int, area: MemoryArea?) = when {
    count == 0 -> stringResource(R.string.goalwork_used_none)
    area == null -> pluralStringResource(R.plurals.goalwork_facts, count, count)
    else -> pluralStringResource(R.plurals.goalwork_records, count, count, areaOf(area))
}

private enum class StepState(val label: Int) { DONE(R.string.goalwork_step_done), NOW(R.string.goalwork_step_now), NEXT(R.string.goalwork_step_next), FAILED(R.string.goalwork_state_failed), STOPPED(R.string.goalwork_state_stopped) }

private fun RunStep.title(state: StepState) = when (this) {
    RunStep.RECORDS -> if (state == StepState.DONE) R.string.goalwork_records_done else R.string.goalwork_records_now
    RunStep.DECIDE -> when (state) { StepState.DONE -> R.string.goalwork_decide_done; StepState.NEXT -> R.string.goalwork_decide_next; else -> R.string.goalwork_decide_now }
    RunStep.BUILD -> when (state) { StepState.DONE -> R.string.goalwork_build_done; StepState.NEXT -> R.string.goalwork_build_next; else -> R.string.goalwork_build_now }
    RunStep.SAVE -> if (state == StepState.NEXT) R.string.goalwork_save_next else R.string.goalwork_save_now
}

@Composable private fun StepRow(state: StepState, title: String, detail: String?) {
    val colors = MaterialTheme.colorScheme
    val label = stringResource(state.label)
    val row = Modifier.fillMaxWidth().then(if (state != StepState.DONE && state != StepState.NEXT) PoliteLiveRegion else Modifier)
    Row(row.semantics(mergeDescendants = true) { if (state <= StepState.NEXT) stateDescription = label }, Arrangement.spacedBy(12.dp)) {
        val mark = Modifier.size(22.dp)
        when (state) {
            StepState.DONE -> AlphaIcon(Glyph.Check, mark, color = AlphaStyle.colors(isSystemInDarkTheme()).success.ink)
            StepState.NOW -> CircularProgressIndicator(mark.padding(1.dp), strokeWidth = 2.dp, trackColor = colors.outlineVariant)
            StepState.NEXT -> Box(mark.padding(1.dp).border(2.dp, colors.outlineVariant, AlphaStyle.pill))
            StepState.FAILED -> AlphaIcon(Glyph.Close, mark, color = colors.error)
            // The owner stopped it, so it is no error.
            StepState.STOPPED -> AlphaIcon(Glyph.Close, mark, color = colors.onSurfaceVariant)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = if (state == StepState.NEXT) colors.onSurfaceVariant else colors.onSurface, style = AlphaStyle.label)
            if (detail != null) Muted(detail)
        }
    }
}

/** The steps of a run to its present step [at], or to its [fault]. [built]: the run made requests for a mini-app. */
@Composable private fun RunSteps(goal: AgentGoal, at: RunStep?, facts: Int?, built: Boolean, fault: RunFault? = null) =
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(12.dp)) {
        for (step in RunStep.entries) {
            // No one knows the later steps of a failed run. A result with no mini-app has no build step.
            if (fault != null && (at == null || step >= at) || step == RunStep.BUILD && at == RunStep.SAVE && !built) continue
            val state = if (at == null || step > at) StepState.NEXT else if (step == at) StepState.NOW else StepState.DONE
            StepRow(state, stringResource(step.title(state)), when {
                step == RunStep.RECORDS && facts != null -> factsText(facts, goal.areas.singleOrNull())
                step == RunStep.DECIDE && built -> stringResource(R.string.run_app)
                else -> null
            })
        }
        val title = fault?.title
        if (fault != null && title != null) StepRow(if (fault.kind == RunFailure.STOPPED) StepState.STOPPED else StepState.FAILED, stringResource(title), when (fault.kind) {
            RunFailure.UNKNOWN -> stringResource(R.string.goalwork_fault_sent)
            RunFailure.STOPPED -> stringResource(R.string.goalwork_stopped_note)
            else -> afterFault(goal)
        })
    }

@Composable private fun HeadBar(model: ShellViewModel, desk: GoalDesk, edit: (() -> Unit)?) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        GlyphButton(Glyph.Back, stringResource(R.string.goal_back)) { desk.back(model) }
        Spacer(Modifier.weight(1f))
        if (edit != null) GlyphButton(Glyph.Compose, stringResource(R.string.goalwork_edit), onClick = edit)
    }
}

/** A row with a muted glyph, a title, and a detail. [onClick] opens or folds its list. */
@Composable private fun FactRow(glyph: Glyph, title: String, detail: String?, onClick: (() -> Unit)? = null) {
    val shape = Modifier.fillMaxWidth().then(if (onClick == null) Modifier else Modifier.clip(AlphaStyle.block).clickable(role = Role.Button, onClick = onClick))
    Row(shape.heightIn(min = 52.dp).padding(vertical = 6.dp), Arrangement.spacedBy(12.dp), Alignment.CenterVertically) {
        AlphaIcon(glyph)
        Column(Modifier.weight(1f)) {
            Text(title, style = AlphaStyle.label)
            if (!detail.isNullOrBlank()) Muted(detail)
        }
        if (onClick != null) AlphaIcon(Glyph.Chevron, Modifier.size(18.dp))
    }
}

@Composable private fun Line() = HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

/** The next steps, and what Alphy used and sent. */
@Composable private fun Ahead(goal: AgentGoal, page: AgentPage?, provider: String, wide: Boolean, now: Long) {
    val rows = buildList<@Composable () -> Unit> {
        val working = goal.state != GoalState.FINISHED && goal.state != GoalState.PAUSED
        val wake = goal.wakeAt.takeIf { working && goal.state != GoalState.PREPARING }
        val next = goal.result?.next
        if (wake != null || working && next != null && !goal.afterDate)
            add { FactRow(Glyph.Clock, next?.text ?: stringResource(R.string.goalwork_prepare), wake?.takeIf { it > now }?.let { whenText(it) }) }
        val named = goal.time?.let { goal.day?.atTime(it) }?.takeIf { working && !goal.afterDate }
        if (named != null) add {
            FactRow(Glyph.Bell, stringResource(R.string.goalwork_remind), whenText(named.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()))
        }
        val after = goal.result?.afterDate
        if (working && !goal.afterDate && after != null && goal.day != null)
            add { FactRow(Glyph.Chat, after, talkDay(goal.day.plusDays(1))) }
        if (goal.result != null) add {
            var shown by rememberSaveable(goal.fact.id) { mutableStateOf(false) }
            val facts = page?.sources.orEmpty()
            val one = facts.map { it.details.area }.distinct().singleOrNull()
            Column {
                FactRow(Glyph.Notebook, stringResource(R.string.goalwork_used), factsText(facts.size, one), if (facts.isEmpty()) null else ({ shown = !shown }))
                if (shown) facts.forEach { Muted(it.text, Modifier.padding(start = 34.dp, bottom = 8.dp)) }
            }
        }
        val sent = page?.runs.orEmpty().filter { it.outcome != RunFailure.NOT_SENT.name }.sumOf { it.requests }
        add {
            var shown by rememberSaveable(goal.fact.id) { mutableStateOf(false) }
            Column {
                FactRow(Glyph.Cloud, stringResource(R.string.goalwork_sent),
                    if (sent == 0) stringResource(R.string.goalwork_sent_none)
                    else pluralStringResource(R.plurals.goalwork_sent_times, sent, sent, provider),
                    if (page?.runs.isNullOrEmpty()) null else ({ shown = !shown }))
                if (shown) page?.runs?.forEach { RunLine(it, Modifier.padding(start = 34.dp, bottom = 8.dp)) }
            }
        }
    }
    Column {
        rows.forEachIndexed { index, row ->
            if (index > 0 && !wide) Line()
            row()
        }
    }
}

/** One background request: its time, its areas, the number of records, and its outcome. */
@Composable internal fun RunLine(run: RunRecord, modifier: Modifier = Modifier) {
    val areas = run.areas.map { stringResource(it.label) }.joinToString(", ")
    val facts = pluralStringResource(R.plurals.goalwork_facts, run.facts, run.facts)
    Column(modifier.fillMaxWidth()) {
        Text(whenText(run.at), style = AlphaStyle.label)
        Muted(listOf(areas, facts, stringResource(when (run.outcome) {
            ResultKind.NONE.name -> R.string.run_none
            ResultKind.QUESTION.name -> R.string.run_question
            ResultKind.SCREEN.name -> R.string.run_screen
            ResultKind.LESSON.name -> R.string.run_lesson
            ResultKind.APP.name -> R.string.run_app
            RunFailure.NOT_SENT.name -> R.string.run_not_sent
            RunFailure.UNKNOWN.name -> R.string.run_unknown
            RunFailure.INVALID.name -> R.string.run_invalid
            RunFailure.STOPPED.name -> R.string.goalwork_state_stopped
            "OLD" -> R.string.run_old
            else -> R.string.run_sent
        })).filter { it.isNotEmpty() }.joinToString(" · "))
    }
}

/** Android's own settings decide if a notice can come, and if it comes at its named time. */
@Composable private fun NoticeSettings(model: ShellViewModel, goal: AgentGoal, card: @Composable (@Composable ColumnScope.() -> Unit) -> Unit) {
    val context = LocalContext.current
    val page = model.memoryPage
    var allowed by remember { mutableStateOf(MemoryJobs.noticesAllowed(context)) }
    var exact by remember { mutableStateOf(AutomationRuntime.exactAllowed(context)) }
    LifecycleResumeEffect(context) {
        allowed = MemoryJobs.noticesAllowed(context)
        exact = AutomationRuntime.exactAllowed(context)
        onPauseOrDispose { }
    }
    if (goal.state == GoalState.FINISHED || goal.state == GoalState.PAUSED) return
    if (!allowed || !page.reminders) card {
        Text(stringResource(R.string.goalwork_notices_off), style = AlphaStyle.heading)
        Muted(stringResource(R.string.goalwork_notices_note))
        TextButton({
            page.changeReminders(true)
            if (!allowed) context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
        }) { Text(stringResource(R.string.goalwork_notices_on)) }
    } else if (goal.time != null && !exact && !goal.afterDate) card {
        Muted(stringResource(R.string.goalwork_inexact))
        TextButton({
            context.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, "package:${context.packageName}".toUri()))
        }) { Text(stringResource(R.string.goalwork_exact_on)) }
    }
}

/** The page of a goal without an agreement for its area. One tap gives it, and the goal continues. */
@Composable private fun GoalAgreement(model: ShellViewModel, desk: GoalDesk, fact: MemoryFact, then: MemoryStore.(Long) -> Unit) {
    val page = model.memoryPage
    val area = fact.details.area
    val recipient = page.recipient
    val give = rememberAgreement(page) { choice ->
        if (recipient != null) desk.change(model, { page.refresh() }) { now ->
            agree(choice.areas, recipient, choice.includeSaved, now)
            then(now)
        }
    }
    AgreementCard(area, null, null, recipient?.provider?.displayName, savedCounts(page, setOf(area))?.get(area), !desk.busy,
        { give(CardChoice.Allow(setOf(area), it)) }, choose = null, later = null)
}

/** A goal of the first ledger can continue as a goal from the talk. Its result stays as an earlier result. */
@Composable internal fun OldGoalAgreement(model: ShellViewModel, desk: GoalDesk, view: GoalView) {
    val page = model.memoryPage
    if (view.shown(System.currentTimeMillis()) == GoalState.FINISHED || view.capability == GoalCapability.WEEKLY) return
    fun MemoryStore.adopt(now: Long) { adoptGoal(view, now) }
    if (!page.cloudRules.agreed(view.fact.details.area, page.recipient)) GoalAgreement(model, desk, view.fact) { adopt(it) }
    else TalkCard {
        Text(stringResource(R.string.goalwork_old_note), style = AlphaStyle.body)
        AlphaButton({ desk.change(model) { adopt(it) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), !desk.busy) {
            Text(stringResource(R.string.goalwork_old_allow))
        }
    }
}

/** The one button that opens a result. A lesson of the map starts its own voice lesson. */
@Composable private fun ResultCard(model: ShellViewModel, desk: GoalDesk, result: AgentResult, current: Boolean, modifier: Modifier = Modifier) {
    TalkCard(modifier) {
        CardHeading(if (result.kind == ResultKind.LESSON) Glyph.Learn else Glyph.File, result.title,
            listOf(stringResource(R.string.goalwork_ready, whenText(result.madeAt)), result.why).filter { it.isNotBlank() }.joinToString(" · "))
        AlphaButton({ desk.read(model, result) }, Modifier.fillMaxWidth().heightIn(min = 48.dp), !desk.busy, outlined = !current) {
            Text(stringResource(if (result.kind == ResultKind.LESSON) R.string.goalwork_open_lesson else R.string.goalwork_open))
        }
    }
}

@Composable private fun GoalBody(model: ShellViewModel, desk: GoalDesk, goal: AgentGoal, wide: Boolean, modifier: Modifier) {
    val page = desk.page?.takeIf { it.id == goal.fact.id }
    val id = goal.fact.id
    val result = goal.result
    val kept = page?.past.orEmpty()
    val fresh = rememberSaveable(id, result?.id) { goal.state == GoalState.READY }
    var editing by rememberSaveable(id) { mutableStateOf(false) }
    val enabled = !desk.busy
    val offline = rememberOffline()
    // The page can be open when the work becomes due.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(goal.wakeAt) {
        val wake = goal.wakeAt ?: return@LaunchedEffect
        delay(wake - System.currentTimeMillis())
        // The delay does not use the wall clock, so it can end a moment before it.
        now = maxOf(wake, System.currentTimeMillis())
    }
    val noNetwork = goal.needsNetwork(offline, now)
    val run = runOf(goal)
    val provider = model.memoryPage.recipient?.provider?.displayName ?: stringResource(R.string.goalwork_service)
    // The ledger counts each request, and the page shows the same number under its records of the runs.
    LaunchedEffect(run?.requests) { if (run != null) desk.refresh(model) }
    // On a wide window, one card has the whole goal, and its sections have no cards of their own.
    @Composable fun Section(content: @Composable ColumnScope.() -> Unit) {
        if (wide) Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { Line(); content() }
        else TalkCard(content = content)
    }
    // Each button has its own effect: a pause, an end, or the removal of the record.
    @Composable fun Actions(modifier: Modifier) = FlowRow(modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
        if (goal.state != GoalState.FINISHED) {
            if (!goal.pausedByUser) TextButton({ desk.change(model) { pauseGoal(id, it) } }, enabled = enabled) { Text(stringResource(R.string.goalwork_pause)) }
            TextButton({ desk.change(model) { finishGoal(id, it) } }, enabled = enabled) { Text(stringResource(R.string.goalwork_finish)) }
        }
        TextButton({ model.memoryPage.requestDelete(goal.fact) }, enabled = enabled) {
            Text(stringResource(R.string.goalwork_delete), color = MaterialTheme.colorScheme.error)
        }
    }
    Column(modifier) {
        HeadBar(model, desk, if (goal.state == GoalState.FINISHED) null else ({ editing = true }))
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
            Arrangement.spacedBy(12.dp)) {
            GoalChips(goal, noNetwork, fresh, kept.isNotEmpty())
            Text(goal.fact.text, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
            Muted(goalDetail(goal))
            GoalNotice(desk)
            // On a wide window the result opens beside the goal, so the page does not say yet that the owner saw it.
            if (run != null) Section {
                RunSteps(goal, run.step, run.facts, built = run.step == RunStep.BUILD || run.requests > 1)
                Line()
                val sent = if (run.requests == 0) null else pluralStringResource(R.plurals.goalwork_requests, run.requests, run.requests, provider)
                Muted(listOfNotNull(stringResource(R.string.goalwork_can_close), sent).joinToString(" "))
                SecondChoice(stringResource(R.string.agent_stop), Modifier.fillMaxWidth(), enabled) { desk.stop(model, id) }
            } else if (goal.failed && !noNetwork) Section {
                val fault = goal.fault?.takeIf { it.title != null }
                // Only a run that sent something has a record.
                val facts = page?.runs?.firstOrNull()?.takeIf { it.outcome == fault?.kind?.name }?.facts
                if (fault == null) Text(stringResource(R.string.goalwork_wait_retry), PoliteLiveRegion, style = AlphaStyle.body)
                else RunSteps(goal, fault.step, facts, built = fault.step == RunStep.BUILD, fault)
                if (goal.waits == Waits.RETRY) {
                    AlphaButton({ desk.change(model) { resumeGoal(id, it) } }, Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled) {
                        Text(stringResource(R.string.goalwork_retry))
                    }
                    Muted(stringResource(R.string.goalwork_retry_paid), Modifier.fillMaxWidth(), TextAlign.Center)
                }
            } else stateText(goal, noNetwork)?.takeUnless { fresh && goal.state == GoalState.NEXT }?.let { text -> Text(text, Modifier.then(PoliteLiveRegion), style = AlphaStyle.body) }
            if (goal.state == GoalState.PAUSED && !goal.pausedByUser)
                GoalAgreement(model, desk, goal.fact) { }
            else if (goal.pausedByUser && goal.state == GoalState.PAUSED || goal.state == GoalState.FINISHED)
                AlphaButton({ desk.change(model) { now -> if (goal.state == GoalState.FINISHED) reopenGoal(id, now) else resumeGoal(id, now) } },
                    Modifier.fillMaxWidth().heightIn(min = 48.dp), enabled) {
                    Text(stringResource(if (goal.state == GoalState.FINISHED) R.string.goalwork_reopen else R.string.goal_resume))
                }
            val question = when {
                goal.state == GoalState.FINISHED || goal.state == GoalState.PAUSED -> null
                goal.afterDate -> result?.afterDate ?: stringResource(R.string.goalwork_after)
                else -> result?.question
            }
            val reply = desk.reply
            if (question != null && reply != null) Section {
                Text(question, Modifier.semantics { heading() }, style = AlphaStyle.heading)
                Muted(stringResource(if (goal.afterDate) R.string.goalwork_after_note else R.string.goalwork_question_note))
                Composer(model, context = {}, compact = true, attach = false, placeholder = R.string.goalwork_answer, destination = reply,
                    label = R.string.goalwork_answer_label, settings = {}, margin = PaddingValues())
            }
            if (result != null && result.kind != ResultKind.QUESTION) {
                if (!wide) ResultCard(model, desk, result, current = true)
                else Section { FactRow(Glyph.File, result.title, stringResource(R.string.goalwork_ready, whenText(result.madeAt))) { desk.read(model, result) } }
            }
            NoticeSettings(model, goal) { Section(it) }
            Section {
                if (!wide) Text(stringResource(R.string.goalwork_ahead), color = MaterialTheme.colorScheme.onSurfaceVariant, style = AlphaStyle.label)
                Ahead(goal, page, provider, wide, now)
            }
            val old = page?.old
            if (kept.isNotEmpty() || old != null) Section {
                Text(stringResource(R.string.goalwork_past), color = MaterialTheme.colorScheme.onSurfaceVariant, style = AlphaStyle.label)
                Column {
                    kept.forEach { past ->
                        FactRow(Glyph.File, past.title, whenText(past.madeAt)) { desk.study = past.id }
                    }
                    if (old != null) FactRow(Glyph.History, stringResource(R.string.goalwork_previous), old.preparedAt?.let { whenText(it) }) { desk.study = OLD_RESULT }
                }
            }
            if (goal.less) TextButton({ desk.change(model) { changeGoal(id, null, null, null, false, it) } }, enabled = enabled) {
                Text(stringResource(R.string.goalwork_less_off))
            }
            if (!wide) Actions(Modifier)
        }
        if (wide) Actions(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
    }
    if (editing) GoalEditor(goal, enabled, { editing = false }) { text, day, time ->
        desk.change(model, { editing = false }) { changeGoal(id, text, day, time, null, it) }
    }
}

/** A change of the words, the day, or the time. Null keeps the present value. */
@Composable private fun GoalEditor(goal: AgentGoal, enabled: Boolean, close: () -> Unit, save: (String?, LocalDate?, LocalTime?) -> Unit) {
    val activity = LocalActivity.current ?: return
    var text by rememberSaveable { mutableStateOf(goal.fact.text) }
    var day by rememberSaveable { mutableStateOf(goal.day) }
    var time by rememberSaveable { mutableStateOf(goal.time) }
    val label = stringResource(R.string.goalwork_edit)
    AlertDialog(close, title = { Text(label) }, text = {
        Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            AlphaField(text, { text = it.take(500) }, Modifier.fillMaxWidth().semantics { contentDescription = label }, enabled)
            TextButton({
                val start = day ?: LocalDate.now()
                DatePickerDialog(activity, { _, year, month, date -> day = LocalDate.of(year, month + 1, date) }, start.year, start.monthValue - 1, start.dayOfMonth)
                    .apply { datePicker.minDate = System.currentTimeMillis() }.show()
            }, enabled = enabled) {
                Text(day?.let { stringResource(R.string.goalwork_day, talkDay(it, weekday = true)) } ?: stringResource(R.string.goalwork_day_add))
            }
            if (day != null) TextButton({
                val start = time ?: LocalTime.of(9, 0)
                TimePickerDialog(activity, { _, hour, minute -> time = LocalTime.of(hour, minute) }, start.hour, start.minute, DateFormat.is24HourFormat(activity)).show()
            }, enabled = enabled) {
                Text(time?.let { stringResource(R.string.goalwork_time, talkTime(it)) } ?: stringResource(R.string.goalwork_time_add))
            }
        }
    }, confirmButton = {
        TextButton({
            val words = text.trim().takeIf { it != goal.fact.text }
            val date = day.takeIf { it != goal.day }
            val clock = time.takeIf { it != goal.time }
            if (words == null && date == null && clock == null) close() else save(words, date, clock)
        }, enabled = enabled && text.isNotBlank()) { Text(stringResource(R.string.goalwork_save)) }
    }, dismissButton = { TextButton(close, enabled = enabled) { Text(stringResource(R.string.goal_cancel)) } })
}

@Composable private fun ResultBody(model: ShellViewModel, desk: GoalDesk, goal: AgentGoal, result: AgentResult, wide: Boolean, openApp: (String) -> Unit,
    openAutomation: (String) -> Unit, modifier: Modifier) {
    val id = goal.fact.id
    val current = result.id == goal.result?.id
    val enabled = !desk.busy && current && goal.state != GoalState.FINISHED
    val lesson = goal.lesson.takeIf { current }
    if (result.kind == ResultKind.LESSON && lesson != null && !lesson.done) {
        Column(modifier) {
            GoalLesson(result.id, lesson, R.string.goal_lesson, chart = true, !enabled,
                { action, value -> desk.change(model) { lessonStep(id, result.id, action, value, it) } }, { desk.study = null })
        }
        return
    }
    @Composable fun Actions(modifier: Modifier) {
        if (current && goal.state != GoalState.FINISHED) FlowRow(modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            if (!goal.less) TextButton({ desk.less(model, id) }, enabled = enabled) { Text(stringResource(R.string.goalwork_less)) }
            TextButton({ desk.change(model, { desk.study = null }) { closeResult(id, result.id, it) } }, enabled = enabled) {
                Text(stringResource(R.string.goalwork_unneeded))
            }
        }
    }
    @Composable fun Content(content: @Composable ColumnScope.() -> Unit) = if (wide) Column(Modifier.fillMaxWidth(), content = content) else TalkCard(content = content)
    Column(modifier) {
        if (!wide) HeadBar(model, desk, null)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = if (wide) 16.dp else 0.dp, bottom = 16.dp), Arrangement.spacedBy(12.dp)) {
            Text(result.title, Modifier.semantics { heading() }, style = AlphaStyle.readingTitle)
            val facts = desk.page?.sources.orEmpty().takeIf { current }.orEmpty()
            val area = facts.map { it.details.area }.distinct().singleOrNull()
            val made = when {
                facts.isEmpty() -> null
                area != null -> pluralStringResource(R.plurals.goalwork_made_from, facts.size, facts.size, areaOf(area))
                else -> pluralStringResource(R.plurals.goalwork_made_from_all, facts.size, facts.size)
            }
            Muted(listOfNotNull(result.why.takeIf { it.isNotBlank() }, made).joinToString(" "))
            GoalNotice(desk)
            if (wide) Line()
            val ui = result.ui
            if (ui != null) key(id, result.id) {
                Content {
                    ToolContent(ui = ui, state = result.state.orEmpty(), enabled = enabled, embedded = true,
                        background = MaterialTheme.colorScheme.surfaceContainer) { action, value ->
                        desk.change(model) { useResult(id, result.id, action, value, it) }
                    }
                }
            }
            if (result.kind == ResultKind.APP) key(result.id) { MiniAppResult(model, result.id, openApp, openAutomation) }
            if (result.lesson?.startsWith(STORE_LESSON) == true) Content { MapLesson(model, desk, result.lesson.removePrefix(STORE_LESSON)) }
            else if (lesson != null) Content { Text(stringResource(R.string.goal_why_done), style = AlphaStyle.body) }
            if (current && !wide) {
                val step = if (goal.day != null && result.afterDate != null) result.afterDate to talkDay(goal.day.plusDays(1))
                    else result.next.text to goal.wakeAt?.let { whenText(it) }
                Content { FactRow(if (step.first == result.afterDate) Glyph.Chat else Glyph.Clock, step.first, step.second) }
                Actions(Modifier)
            }
        }
        if (wide) Actions(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp))
    }
}

/** The complete mini-app of a result, in the card of the chat. It is also in the library, so its values are the same in each place. */
@Composable private fun MiniAppResult(model: ShellViewModel, id: String, open: (String) -> Unit, openAutomation: (String) -> Unit) {
    val actions = remember { MiniAppActions() }
    // A background job can save an app that the list of this process does not have yet.
    LaunchedEffect(id) { if (model.tools.tools.none { it.id == id }) model.tools.reload() }
    ArtifactCard(model.tools, id, actions, open, openAutomation, preview = false)
    MiniAppActionDialogs(model.tools, actions)
}

/** A lesson of the map runs in the voice mode, as the trail starts it. The land of the lesson is on the phone. */
@Composable private fun MapLesson(model: ShellViewModel, desk: GoalDesk, id: String) {
    val start = rememberLiveVoiceStart(model)
    var missing by remember(id) { mutableStateOf(false) }
    var pressed by remember(id) { mutableStateOf(false) }
    AlphaButton({
        val subject = model.world.subject(id)
        missing = subject == null
        if (subject != null) {
            pressed = true
            model.startLandLesson(subject)
            start()
        }
    }, Modifier.fillMaxWidth().heightIn(min = 48.dp), !desk.busy) { Text(stringResource(R.string.goalwork_open_map), textAlign = TextAlign.Center) }
    val message = if (missing) stringResource(R.string.goalwork_map_missing)
        else model.liveVoice.status.takeIf { pressed && it.isNotBlank() && !model.liveVoice.active }
    if (message != null) Muted(message, Modifier.then(PoliteLiveRegion))
}

/** The page of one goal from the talk: its state, its question or result, its next steps, and what Alphy used and sent. */
@Composable internal fun AgentGoalPage(model: ShellViewModel, id: String, openApp: (String) -> Unit, openAutomation: (String) -> Unit) {
    val desk = goalDesk()
    val goal = desk.agent?.takeIf { it.fact.id == id } ?: return
    val page = desk.page?.takeIf { it.id == id }
    val shown = listOfNotNull(goal.result).plus(page?.past.orEmpty()).find { it.id == desk.study }
    val old = page?.old?.takeIf { desk.study == OLD_RESULT }
    BoxWithConstraints(Modifier.fillMaxSize().testTag("agent_goal"), Alignment.TopCenter) {
        val wide = maxWidth >= 600.dp
        val present = goal.result?.takeIf { it.kind != ResultKind.QUESTION }
        // A wide window shows the result beside the goal, so the owner sees it at once.
        LaunchedEffect(wide, present?.id, goal.state) {
            if (wide && desk.study == null && present != null) desk.read(model, present)
        }
        @Composable fun Result(modifier: Modifier) {
            if (old != null) Column(modifier) { GoalDetail(model, desk, old, past = true) }
            else if (shown != null) key(shown.id) { ResultBody(model, desk, goal, shown, wide, openApp, openAutomation, modifier) }
        }
        // Another goal starts at the top of its own page.
        @Composable fun Goal(wide: Boolean, modifier: Modifier) = key(id) { GoalBody(model, desk, goal, wide, modifier) }
        val single = Modifier.widthIn(max = 620.dp).fillMaxSize()
        if (!wide) { if (old != null || shown != null) Result(single) else Goal(false, single) }
        else if (old == null && shown == null) AlphaCard(Modifier.widthIn(max = 620.dp).fillMaxSize()) { Goal(true, Modifier.fillMaxSize()) }
        else Row(Modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
            AlphaCard(Modifier.weight(1f).fillMaxHeight()) { Goal(true, Modifier.fillMaxSize()) }
            AlphaCard(Modifier.weight(1f).fillMaxHeight()) { Result(Modifier.fillMaxSize()) }
        }
    }
    val apps = listOfNotNull(goal.result).plus(page?.past.orEmpty()).any { it.kind == ResultKind.APP }
    DeleteRecordDialog(model.memoryPage, if (apps) stringResource(R.string.goalwork_apps_stay) else null)
}

@Composable private fun askedText(goal: AgentGoal) =
    if (goal.afterDate) goal.result?.afterDate ?: stringResource(R.string.goalwork_after) else goal.result?.question ?: goal.fact.text

/** The goal from the talk that needs the owner now, in the Assistant. */
@Composable internal fun WaitingCard(model: ShellViewModel, desk: GoalDesk, goal: AgentGoal) {
    val result = goal.result
    val ready = goal.state == GoalState.READY && result != null
    TalkCard {
        GoalChips(goal, noNetwork = false)
        CardHeading(if (ready) Glyph.File else Glyph.Chat,
            if (ready) checkNotNull(result).title else askedText(goal),
            if (ready) stringResource(R.string.goalwork_ready, whenText(checkNotNull(result).madeAt)) else goal.fact.text)
        AlphaButton({ desk.showAgent(model, goal.fact.id, result = ready) }, Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(if (ready) R.string.goalwork_open else R.string.goalwork_answer_open))
        }
    }
}

/** One goal in a list: its [chips], a title, a detail, and [more]. */
@Composable private fun ListedGoal(title: String, detail: String, open: () -> Unit, more: @Composable ColumnScope.() -> Unit = {}, chips: @Composable () -> Unit) =
    AlphaCard(Modifier.fillMaxWidth(), onClick = open) {
        Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
            chips()
            Text(title, Modifier.designedCut(LISTED_TITLE_CUT), style = AlphaStyle.heading, maxLines = 3, overflow = TextOverflow.Ellipsis)
            Muted(detail)
            more()
        }
    }

/** The groups of [WorkList] in their order. */
private enum class Work { RUNS, ASKS, NEW, FAILED, OPENED }

/** Null: the list has nothing to say about this goal. */
private fun AgentGoal.work(offline: Boolean): Work? {
    val made = result != null && result.kind != ResultKind.QUESTION
    return when {
        state == GoalState.FINISHED -> null
        state == GoalState.PREPARING -> Work.RUNS
        asks -> Work.ASKS
        made && !opened -> Work.NEW
        needsNetwork(offline) || waits == Waits.LIMIT -> Work.RUNS
        failed -> Work.FAILED
        made -> Work.OPENED
        else -> null
    }
}

/** The goals that [WorkList] shows. In one group, the newest result is first. */
internal fun workOrder(goals: List<AgentGoal>, offline: Boolean): List<AgentGoal> = goals.filter { it.work(offline) != null }
    .sortedWith(compareBy({ it.work(offline) }, { it.state != GoalState.PREPARING }, { -(it.result?.madeAt ?: 0) }))

@Composable private fun WorkCard(model: ShellViewModel, desk: GoalDesk, goal: AgentGoal, work: Work?, offline: Boolean) {
    val run = runOf(goal)
    val result = goal.result.takeIf { work == Work.NEW || work == Work.OPENED }
    val noNetwork = goal.needsNetwork(offline)
    val area = stringResource(goal.fact.details.area.label)
    val fault = goal.fault?.title
    val detail = when {
        result != null -> "$area · ${whenText(result.madeAt)}"
        run != null -> "$area · " + stringResource(R.string.goalwork_started, talkTime(Instant.ofEpochMilli(run.startedAt).atZone(ZoneId.systemDefault()).toLocalTime()))
        work == Work.ASKS -> listOfNotNull(goal.fact.text, goal.day?.let { talkDay(it) }).joinToString(" · ")
        work == Work.FAILED && goal.fault?.kind == RunFailure.STOPPED -> goalDetail(goal)
        work == Work.FAILED && fault != null -> "${stringResource(fault)}. ${afterFault(goal)}"
        else -> stateText(goal, noNetwork) ?: goalDetail(goal)
    }
    ListedGoal(result?.title ?: if (work == Work.ASKS) askedText(goal) else goal.fact.text, detail, { desk.showAgent(model, goal.fact.id, result != null) }, more = {
        if (run != null) {
            // The middle of the present step: the bar counts steps, and the last one is not done yet.
            LinearProgressIndicator(progress = { (run.step.ordinal + 0.5f) / RunStep.entries.size }, modifier = Modifier.fillMaxWidth())
            Muted(stringResource(R.string.goal_step, run.step.ordinal + 1, RunStep.entries.size) + " · " + stringResource(run.step.title(StepState.NOW)))
            TextButton({ desk.stop(model, goal.fact.id) }, Modifier.align(Alignment.End), !desk.busy) { Text(stringResource(R.string.agent_stop)) }
        }
    }) { if (work != Work.OPENED) GoalChips(goal, noNetwork) }
}

/** The work of Alphy on the goals from the talk, in Workspace. Only the results that the owner opened fold. */
@Composable internal fun WorkList(model: ShellViewModel, desk: GoalDesk) {
    val offline = rememberOffline()
    val goals = workOrder(desk.agents, offline)
    // A course that is made, that stopped, or that waits for its first opening.
    val courses by produceState(emptyList<Pair<CourseSnapshot, CoursePrepared>>(), model.courseWork) {
        value = withContext(Dispatchers.IO) { runCatching { model.courseStore.courses() }.getOrDefault(emptyList()) }
            .mapNotNull { course -> model.courseWork[course.id]?.let { course to it } }
            .filter { (course, at) -> at.state != CoursePrepared.State.READY || course.progress.completedSlides == 0 }
    }
    if (goals.isEmpty() && courses.isEmpty()) return
    var all by rememberSaveable { mutableStateOf(false) }
    val folded = if (all) emptyList() else goals.filter { it.work(offline) == Work.OPENED }.drop(3)
    Column(Modifier.fillMaxWidth().testTag("work_list"), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.goalwork_list), Modifier.semantics { heading() }, style = AlphaStyle.readingSection)
        for ((course, at) in courses) key(course.id) {
            AlphaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), Arrangement.spacedBy(8.dp)) {
                    Text(course.setup.topic, style = AlphaStyle.heading, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    CoursePreparationState(model, course, at) { model.playCourse(course.id) }
                }
            }
        }
        for (goal in goals - folded.toSet()) key(goal.fact.id) { WorkCard(model, desk, goal, goal.work(offline), offline) }
        if (folded.isNotEmpty()) TextButton({ all = true }) { Text(stringResource(R.string.suggest_more)) }
    }
}

/** The goals from the talk in Memory. A finished goal comes last. */
@Composable internal fun AgentLibrary(model: ShellViewModel, desk: GoalDesk, area: MemoryArea?) {
    val goals = desk.agents.filter { area == null || area in it.areas }.sortedBy { it.state == GoalState.FINISHED }
    if (goals.isEmpty()) return
    val offline = rememberOffline()
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp), Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.goalwork_goals), Modifier.semantics { heading() }, style = AlphaStyle.heading)
        for (goal in goals) key(goal.fact.id) {
            ListedGoal(goal.fact.text, goalDetail(goal), { desk.showAgent(model, goal.fact.id) }) { GoalChips(goal, goal.needsNetwork(offline)) }
        }
    }
}
