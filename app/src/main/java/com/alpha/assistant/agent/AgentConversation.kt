package com.alpha.assistant.agent

import android.app.Application
import android.app.KeyguardManager
import android.content.Intent
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alpha.assistant.capabilities.PhotoCapture
import com.alpha.assistant.capabilities.PhotoLens
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.semantic.SemanticUnavailable
import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatDecisionContext
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.ui.ComposerState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.time.ZonedDateTime

/** Shares one foreground run between chat and the Android assistant. */
internal class AgentConversation(private val app: Application, private val scope: CoroutineScope, name: String,
    private val provider: ChatProvider, private val memory: MemoryStore, private val tools: ToolStore,
    private val getKey: suspend () -> String, private val selectedChat: () -> String?,
    // A screen that the run or the plan card opens keeps the voice mode (spec 5.8.1).
    val expectScreen: () -> Unit, private val onClosed: (AgentPlan) -> Unit,
    private val clearApproval: () -> Unit, private val closeComposer: (ComposerState) -> Unit,
    private val onMemorySaved: suspend (String?) -> Unit) {
    private val runtime = AgentRuntime(app, name, memory, tools)
    private val journalFile = app.getDatabasePath(name)
    var historyFailed by mutableStateOf(false)
        private set

    suspend fun prepareHistory() {
        if (!journalFile.exists()) return
        try {
            withContext(Dispatchers.IO) { runtime.reconcileMemory(memory.actionRevisions()) }
            historyFailed = false
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: Exception) {
            historyFailed = true
        }
    }

    fun retryHistory() {
        scope.launch {
            prepareHistory()
            val chat = selectedChat() ?: return@launch
            if (!historyFailed) {
                load(chat)
                refreshPhotos(chat)
            }
        }
    }

    private fun launchStorage(block: suspend () -> Unit) {
        scope.launch {
            try { block() }
            catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { historyFailed = true }
        }
    }
    private val hosts = linkedMapOf<ComponentActivity, LifecycleEventObserver>()
    private val dismissed = mutableSetOf<String>()
    private var running: Job? = null
    private var change: Job? = null
    private var revisionSession: CloudSession? = null
    private data class ClockReturn(val planId: String, val revision: Int, val activity: ComponentActivity,
        val departed: Boolean = false, val returned: Boolean = false)
    private var clockReturn by mutableStateOf<ClockReturn?>(null)
    private var alarmSequence: ClockAlarmSequence? = null
    private var captureHost: ComponentActivity? = null
    private var photoCapture by mutableStateOf<PhotoCapture?>(null)
    private var photoChat by mutableStateOf<String?>(null)
    private var photoQuery = 0
    private var photos by mutableStateOf<List<AgentPhoto>>(emptyList())
    var plan by mutableStateOf<AgentPlan?>(null)
        private set
    var correction by mutableStateOf<ComposerState?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf(false)
        private set

    private data class Request(val text: String, val reviewedText: String, val reviewedImages: List<String>)

    fun host(activity: ComponentActivity, attached: Boolean) {
        if (!attached) {
            hosts.remove(activity)?.let(activity.lifecycle::removeObserver)
            if (captureHost === activity) photoCapture?.finish("cancelled")
            alarmSequence?.takeIf { it.activity === activity }?.let(::stopAlarms)
            return
        }
        if (activity in hosts) return
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_DESTROY) alarmSequence?.takeIf { it.activity === activity }?.let(::stopAlarms)
            val handoff = clockReturn?.takeIf { it.activity === activity } ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE -> clockReturn = handoff.copy(departed = true, returned = false)
                Lifecycle.Event.ON_RESUME -> if (handoff.departed) clockReturn = handoff.copy(returned = true)
                else -> Unit
            }
        }
        hosts[activity] = observer
        activity.lifecycle.addObserver(observer)
    }

    private fun foreground(): ComponentActivity? = hosts.keys.lastOrNull { activity ->
        activity.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) && !activity.isFinishing &&
            app.getSystemService(PowerManager::class.java).isInteractive && !app.getSystemService(KeyguardManager::class.java).isDeviceLocked
    }

    suspend fun propose(conversation: String, messageId: String, text: String, reviewedText: String, reviewedImages: List<String>,
        needs: List<PhoneActionEvidence>, key: String,
        session: CloudSession, active: () -> Boolean): Boolean {
        if (!active() || selectedChat() != conversation || running?.isActive == true || busy || correction != null) return false
        val request = Request(text, reviewedText, reviewedImages)
        busy = true
        try {
            plan?.takeIf { it.phase == AgentPhase.WAITING_FOR_CAMERA }?.let { waiting ->
                clockReturn = null
                withContext(Dispatchers.IO) { runtime.stop(waiting.id) }
                if (plan == waiting) plan = withContext(Dispatchers.IO) { runtime.latest(waiting.conversationId) }
            }
            val previous = plan?.takeIf { it.conversationId == conversation && it.phase in AgentRuntime.editable }
            val next = withContext(Dispatchers.IO) { prepare(conversation, request, needs, key, session, previous, messageId) }
            if (!active() || selectedChat() != conversation || running?.isActive == true ||
                next.usesMemory && (next.memorySession == null || next.memorySession != memory.actionSession)) {
                withContext(Dispatchers.IO) { runtime.discard(next, previous) }
                return false
            }
            plan?.takeIf { it.conversationId == conversation }?.let(onClosed)
            plan = next
            error = false
            return true
        } finally { busy = false }
    }

    private suspend fun prepare(conversation: String, request: Request, needs: List<PhoneActionEvidence>, key: String, session: CloudSession,
        replacing: AgentPlan?, messageId: String? = replacing?.messageId): AgentPlan {
        if (!PhoneActionEvidence.valid(request.text, needs)) throw CloudFailure("agent_plan", app.getString(R.string.agent_plan_error))
        val embeddings = SemanticRuntime.get(app)
        val candidates = try {
            needs.map { need ->
                AgentCommand.shortlist(need.context, embeddings).filterNot {
                    it.startsWith("memory.") && memory.actionSession == null
                }
            }
        } catch (_: SemanticUnavailable) {
            throw CloudFailure("agent_plan", app.getString(R.string.agent_plan_error))
        }
        if (candidates.any { it.isEmpty() }) throw CloudFailure("agent_plan", app.getString(R.string.agent_plan_error))
        repeat(2) { attempt ->
            currentCoroutineContext().ensureActive()
            session.check()
            val context = JSONObject().put("currentRequest", request.text).put("steps", JSONArray(needs.map(PhoneActionEvidence::json)))
                .put("deviceTime", ZonedDateTime.now().toString()).apply {
                    if (request.reviewedText.isNotEmpty()) put("reviewedReference", request.reviewedText)
                }.toString()
            val correction = if (attempt == 0) "" else
                "\nThe prior response failed validation. Stay within the allowed commands and return only the supported JSON fields."
            val instructions = AgentCommand.instructions(candidates) + correction
            var raw: String? = null
            provider.respond(key, CloudRequest(listOf(CloudTurn("user", context, request.reviewedImages)), false,
                instructions, jsonObject = true, agentPlan = true, capabilityDiscovery = {
                    com.alpha.assistant.capabilities.AndroidCapabilities(app)
                        .discover(com.alpha.assistant.capabilities.CapabilityCaller.PHONE)
                        .put("eligibleByStep", JSONArray(candidates.map { JSONArray(it) }))
                }), session) { event ->
                if (event is CloudEvent.RoundComplete && !event.hasToolCalls) raw = event.text
            }
            session.check()
            val reply = raw
            val commands = reply?.let { runCatching { AgentCommand.parse(it) }.getOrNull() }
            if (reply != null && commands?.size == candidates.size &&
                commands.withIndex().all { (index, command) -> command.grant in candidates[index] }) {
                val prepared = runtime.prepare(conversation, request.text, reply, replacing, messageId)
                if (currentCoroutineContext()[Job]?.isActive != true || runCatching { session.check() }.isFailure) {
                    runtime.discard(prepared, replacing)
                    currentCoroutineContext().ensureActive()
                    session.check()
                }
                return prepared
            }
        }
        throw CloudFailure("agent_plan", app.getString(R.string.agent_plan_error))
    }

    fun load(conversation: String) {
        if (historyFailed || plan?.conversationId == conversation) return
        launchStorage {
            val saved = withContext(Dispatchers.IO) { runtime.latest(conversation) }
            if (selectedChat() != conversation || running?.isActive == true || plan?.conversationId == conversation) return@launchStorage
            if (saved == null || saved.id in dismissed) return@launchStorage
            plan = saved
            error = false
        }
    }

    fun chatChanged(conversation: String?) {
        alarmSequence?.takeIf { it.plan.conversationId != conversation }?.let(::stopAlarms)
        plan?.takeIf { it.conversationId != conversation }?.let { previous ->
            if (correction != null) cancelRevision()
            photoCapture?.finish("cancelled")
            if (clockReturn?.planId == previous.id) {
                clockReturn = null
                stop(previous)
            }
        }
        if (photoChat != conversation) {
            photoChat = conversation
            photos = emptyList()
            if (conversation != null && !historyFailed) launchStorage { refreshPhotos(conversation) }
        }
        if (conversation != null) load(conversation)
    }

    fun keptPhotos(conversation: String): List<AgentPhoto> = if (photoChat == conversation) photos else emptyList()
    fun photoFile(photo: AgentPhoto) = runtime.photoFile(photo)

    fun deletePhoto(conversation: String, photo: AgentPhoto) {
        if (selectedChat() != conversation || photo !in keptPhotos(conversation)) return
        launchStorage {
            withContext(Dispatchers.IO) { runtime.deletePhoto(conversation, photo) }
            refreshPhotos(conversation)
        }
    }

    private suspend fun refreshPhotos(conversation: String) {
        if (photoChat != conversation || selectedChat() != conversation) return
        val query = ++photoQuery
        val kept = withContext(Dispatchers.IO) { runtime.keptPhotos(conversation) }
        if (photoChat == conversation && selectedChat() == conversation && query == photoQuery) photos = kept
    }

    fun select(plan: AgentPlan, step: Int, option: Int) = change(plan) { runtime.select(it.id, it.revision, step, option) }
    fun refreshPermissions(plan: AgentPlan) = change(plan, operation = runtime::refreshPermissions)

    fun edit(expected: AgentPlan) {
        if (busy || correction != null || plan != expected || selectedChat() != expected.conversationId ||
            expected.phase !in AgentRuntime.editable) return
        clearApproval()
        correction = ComposerState(2000, { correction?.let { revise(expected, it.draft.text) } }, ::cancelRevision)
    }

    private fun finishEdit() {
        correction?.let(closeComposer)
        correction = null
    }

    fun revise(plan: AgentPlan, instruction: String) {
        if (instruction.isBlank() || instruction.length > 2000 || plan.phase !in AgentRuntime.editable) return
        // An attachment was approved for the original request only.
        val revised = Request(plan.instruction + "\n" + instruction.trim(), "", emptyList())
        if (revised.text.length > 16000) { error = true; return }
        val session = CloudSession()
        change(plan, revising = true) {
            val key = getKey()
            val turn = CloudTurn("user", revised.text)
            val instructions = ChatToolReply.instructions(available = false)
            var needs: List<PhoneActionEvidence>? = null
            provider.respond(key, CloudRequest(listOf(turn), false, instructions, chatDecision = true, allowDevicePlan = true,
                decisionContext = ChatDecisionContext(turn, emptyList(), instructions, MessageProvenance.CLEAN)), session) { event ->
                if (event is CloudEvent.RoundComplete && !event.hasToolCalls && event.text.isEmpty() &&
                    event.provenance == MessageProvenance.CLEAN) needs = event.devicePlanSteps
            }
            val allowed = needs?.takeIf { PhoneActionEvidence.valid(revised.text, it) }
                ?: throw CloudFailure("agent_plan", app.getString(R.string.agent_plan_error))
            prepare(plan.conversationId, revised, allowed, key, session, it)
        }?.let { job ->
            revisionSession = session
            scope.launch {
                job.join()
                if (revisionSession === session) revisionSession = null
            }
        }
    }

    private fun change(expected: AgentPlan, revising: Boolean = false, operation: suspend (AgentPlan) -> AgentPlan): Job? {
        if (busy || expected != plan || selectedChat() != expected.conversationId || !revising && correction != null) return null
        busy = true
        error = false
        val editor = correction
        editor?.busy = true
        return scope.launch {
            // Cancellation can arrive between the journal write and the return to the main thread.
            var pending: AgentPlan? = null
            try {
                val next = withContext(Dispatchers.IO) { operation(expected).also { pending = it } }
                if (plan == expected && selectedChat() == expected.conversationId) {
                    plan = next
                    pending = null
                    finishEdit()
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = true }
            finally {
                try {
                    pending?.let { withContext(NonCancellable + Dispatchers.IO) { runtime.discard(it, expected) } }
                } catch (_: Exception) { historyFailed = true }
                editor?.busy = false
                busy = false
            }
        }.also { change = it }
    }

    fun cameraFor(activity: ComponentActivity?) = photoCapture.takeIf { activity != null && captureHost === activity }

    fun canContinue(expected: AgentPlan): Boolean = expected.phase == AgentPhase.WAITING_FOR_CAMERA &&
        clockReturn?.let { it.planId == expected.id && it.revision == expected.revision && it.returned } == true

    fun execute(expected: AgentPlan) {
        if (busy || correction != null || running?.isActive == true || expected != plan || selectedChat() != expected.conversationId) return
        val origin = foreground() ?: return
        val continuing = expected.phase == AgentPhase.WAITING_FOR_CAMERA
        if (continuing && !canContinue(expected)) return
        val alarms = if (expected.alarmSequence()) ClockAlarmSequence(expected, origin) else null
        alarmSequence = alarms
        busy = true
        error = false
        running = scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    val approved = runtime.approve(expected.id, expected.revision, continuing) ?: return@withContext
                    withContext(Dispatchers.Main) {
                        if (continuing) clockReturn = null
                        plan = approved
                        busy = false
                    }
                    val corrected = mutableSetOf<String>()
                    var created = false
                    val finished = runtime.execute(approved, active = { awaitForeground(approved.conversationId, alarms) }, launch = { intent ->
                        withContext(Dispatchers.Main) {
                            val activity = foreground()?.takeIf { selectedChat() == approved.conversationId }
                                ?: throw SecurityException("Foreground approval expired")
                            if (approved.timerThenPhoto() && !continuing) clockReturn = ClockReturn(approved.id, approved.revision, activity)
                            expectScreen()
                            try { activity.startActivity(intent) }
                            catch (failure: Exception) { clockReturn = null; throw failure }
                        }
                    }, capture = { lens -> withContext(Dispatchers.Main.immediate) { capturePhoto(approved, lens) } },
                        launchAlarm = alarms?.let { sequence -> { intent -> dispatchAlarm(sequence, intent) } },
                        onUpdate = { state ->
                            if (state.claimed == null && state.lastOutcome == "succeeded") {
                                val step = approved.steps.getOrNull(state.results.lastIndex)
                                if (step?.command?.function == "memory.write") {
                                    if (JSONObject(step.command.arguments).has("match")) {
                                        corrected += JSONArray(checkNotNull(step.target).identity).getString(0)
                                    } else created = true
                                }
                            }
                            withContext(Dispatchers.Main) { showRun(state) }
                        })
                    withContext(Dispatchers.Main) {
                        showRun(finished)
                        corrected.forEach { onMemorySaved(it) }
                        if (created && corrected.isEmpty()) onMemorySaved(null)
                    }
                }
            } catch (cancel: CancellationException) { throw cancel }
            catch (_: Exception) { error = true }
            finally {
                alarmSequence = null
                busy = false
                selectedChat()?.takeIf { it != expected.conversationId }?.let(::load)
            }
        }
    }

    private suspend fun dispatchAlarm(alarms: ClockAlarmSequence, intent: Intent): Unit = withContext(Dispatchers.Main) {
        try {
            val expected = alarms.plan
            val step = plan?.takeIf { it.id == expected.id && it.revision == expected.revision }?.claimed
            if (step == null || alarms.stopping || selectedChat() != expected.conversationId || foreground() !== alarms.activity) {
                throw SecurityException("Foreground alarm approval expired")
            }
            // Clock comes to the front for each alarm, so it keeps the voice mode (spec 5.8.1, ruling R18).
            expectScreen()
            check(alarms.dispatch(intent, step) && awaitForeground(expected.conversationId, alarms))
        } finally {
            // Clock can return while Stop is still being recorded on IO.
            alarms.awaitStopRecorded()
        }
    }

    private suspend fun capturePhoto(approved: AgentPlan, lens: PhotoLens): Pair<String, Bitmap?> {
        val activity = foreground()?.takeIf { selectedChat() == approved.conversationId } ?: return "cancelled" to null
        val step = plan?.claimed ?: return "cancelled" to null
        val answer = CompletableDeferred<Pair<String, Bitmap?>>()
        val request = PhotoCapture(lens, {
            foreground() === activity && selectedChat() == approved.conversationId &&
                plan?.let { it.id == approved.id && it.revision == approved.revision && it.claimed == step } == true
        }) { status, photo -> answer.complete(status to photo) }
        captureHost = activity
        photoCapture = request
        try { return answer.await() }
        finally {
            request.finish("cancelled")
            captureHost = null
            photoCapture = null
        }
    }

    private suspend fun awaitForeground(conversation: String, alarms: ClockAlarmSequence? = null): Boolean =
        withContext(Dispatchers.Main) {
            // The compact panel can pause before the full chat resumes during a handoff.
            fun active() = selectedChat() == conversation && alarms?.stopping != true
            val ready = withTimeoutOrNull(750) {
                while (active() && foreground() == null) delay(25)
                active() && foreground()?.let { alarms == null || it === alarms.activity } == true
            } == true
            alarms?.awaitStopRecorded()
            ready && alarms?.stopping != true
        }

    private suspend fun showRun(state: AgentPlan) {
        val previous = plan?.takeIf { it.id == state.id } ?: return
        plan = state
        if (state.phase != AgentPhase.RUNNING && state.phase != AgentPhase.WAITING_FOR_CAMERA) clockReturn = null
        if (previous.keptPhotos != state.keptPhotos) refreshPhotos(state.conversationId)
    }

    private fun stopAlarms(alarms: ClockAlarmSequence) {
        if (!alarms.requestStop()) return
        launchStorage {
            try { withContext(Dispatchers.IO) { runtime.stop(alarms.plan.id) } }
            finally { alarms.releaseWait() }
        }
    }

    fun stop(plan: AgentPlan) {
        alarmSequence?.takeIf { it.plan.id == plan.id }?.let {
            stopAlarms(it)
            return
        }
        if (clockReturn?.planId == plan.id) clockReturn = null
        if (this.plan?.id == plan.id) photoCapture?.finish("cancelled")
        launchStorage {
            val stopped = withContext(Dispatchers.IO) {
                runtime.stop(plan.id)
                if (plan.phase == AgentPhase.WAITING_FOR_CAMERA) runtime.latest(plan.conversationId) else null
            }
            if (this@AgentConversation.plan == plan && stopped?.id == plan.id) this@AgentConversation.plan = stopped
        }
    }

    fun dismiss(current: AgentPlan) {
        if (current != plan || current.phase == AgentPhase.RUNNING || busy || correction != null) return
        if (clockReturn?.planId == current.id) clockReturn = null
        dismissed += current.id
        onClosed(current)
        plan = null
        launchStorage { withContext(Dispatchers.IO) { runtime.discard(current) } }
    }

    fun cancelRevision() {
        revisionSession?.cancel()
        change?.cancel()
        finishEdit()
    }

    fun revokeMemoryAccess() {
        val current = plan?.takeIf { it.usesMemory } ?: return
        if (correction != null) cancelRevision()
        if (current.phase == AgentPhase.RUNNING) stop(current)
        plan = null
        clearApproval()
    }

    suspend fun forgetRecord(id: String) {
        val current = plan
        val updated = withContext(Dispatchers.IO) {
            runtime.forgetRecord(id)
            current?.let { runtime.latest(it.conversationId) }
        }
        if (plan == current && current != null && updated?.id == current.id && current != updated) {
            if (correction != null) cancelRevision()
            plan = updated
        }
    }

    fun forget(conversation: String) {
        val alarms = alarmSequence?.takeIf { it.plan.conversationId == conversation }
        alarms?.let(::stopAlarms)
        if (plan?.conversationId == conversation) {
            cancelRevision()
            clockReturn = null
            photoCapture?.finish("cancelled")
        }
        val run = running.takeIf { plan?.conversationId == conversation }
        launchStorage {
            withContext(Dispatchers.IO) {
                if (alarms == null) runtime.latest(conversation)?.takeIf { it.phase == AgentPhase.RUNNING }?.let { runtime.stop(it.id) }
                run?.join()
                runtime.forget(conversation)
            }
        }
        if (plan?.conversationId == conversation) plan = null
    }

    fun close() {
        cancelRevision()
        val work = listOfNotNull(running, change)
        work.forEach { it.cancel() }
        CoroutineScope(Dispatchers.IO + NonCancellable).launch {
            work.forEach { it.join() }
            runtime.close()
            tools.close()
        }
    }
}
