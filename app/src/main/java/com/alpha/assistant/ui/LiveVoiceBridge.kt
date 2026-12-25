package com.alpha.assistant.ui

import android.app.Application
import android.content.Context
import android.os.SystemClock
import com.alpha.assistant.voice.PhoneVoiceEngine
import com.alpha.assistant.voice.VOICE_LOG
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.viewModelScope
import com.alpha.assistant.R
import com.alpha.assistant.agent.AgentPhase
import com.alpha.assistant.agent.AgentPlan
import com.alpha.assistant.agent.AgentStep
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.FollowDecision
import com.alpha.assistant.cloud.LiveVoice
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.Message
import com.alpha.assistant.images.GeneratedImage
import com.alpha.assistant.next.Candidate
import com.alpha.assistant.next.EventKind
import com.alpha.assistant.next.NextCandidates
import com.alpha.assistant.surfaces.AssistCapture
import com.alpha.assistant.surfaces.AssistantCapture
import com.alpha.assistant.tools.SceneAction
import com.alpha.assistant.tools.SceneNarration
import com.alpha.assistant.tools.ShownControl
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.ToolUiCatalog
import com.alpha.assistant.tools.VoicePress
import com.alpha.assistant.tools.agent.AppFileNames
import com.alpha.assistant.voice.ApprovalWindow
import com.alpha.assistant.voice.LiveEvent
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.LiveVoiceHost
import com.alpha.assistant.voice.SileroText
import com.alpha.assistant.voice.VoiceEngine
import com.alpha.assistant.voice.SpokenAnswer
import com.alpha.assistant.voice.UserTurn
import com.alpha.assistant.voice.spokenAnswer
import com.alpha.assistant.memory.CardKind
import com.alpha.assistant.memory.resultTold
import com.alpha.assistant.memory.untoldResult
import com.alpha.assistant.voice.LivePhase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.delay
import org.json.JSONObject

/**
 * The text of the present step of a stage scene (decision 14), which the narrator says for a step with no sentence: the texts after the title
 * of the last card that is not the picture card, or, in a scene with no such card, its caption (Stage A, F5). A bound text gives its value in
 * [state]. Null when the screen has no such text.
 */
internal fun stepText(ui: JSONObject, state: JSONObject): String? {
    val all = uiNodes(ui)
    val card = all.lastOrNull { it.optString("type") == "card" && it.optString("variant") != "hero" }
    val texts = if (card != null) uiNodes(card).drop(1).map { shownText(it, state) }.filter { it.isNotBlank() }.let { it.drop(1).ifEmpty { it } }
        else all.filter { emphasis(it) == "caption" }.map { shownText(it, state) }
    return texts.joinToString(" ").takeIf { it.isNotBlank() }
}

/**
 * The caption of a task screen (stage B, B4): its texts with the emphasis caption, when the screen has a text with the emphasis task. Null
 * for each other screen. A bound text gives its value in [state].
 */
internal fun taskCaption(ui: JSONObject, state: JSONObject): String? {
    val all = uiNodes(ui)
    if (all.none { emphasis(it) == "task" }) return null
    return all.filter { emphasis(it) == "caption" }.joinToString(" ") { shownText(it, state) }
}

private fun uiNodes(node: JSONObject): List<JSONObject> = listOf(node) + node.optJSONArray("children")?.let { children ->
    List(children.length()) { children.getJSONObject(it) }.flatMap(::uiNodes) }.orEmpty()

private fun emphasis(node: JSONObject) = node.optJSONObject("style")?.optString("emphasis")?.takeIf { node.optString("type") == "text" }

private fun shownText(node: JSONObject, state: JSONObject) = node.optString("bind").takeIf { node.optString("type") == "text" && it.isNotEmpty() }
    ?.let { runCatching { ToolUiCatalog.value(state, it) }.getOrNull()?.takeIf { value -> value != JSONObject.NULL }?.toString() }
    ?: node.optString("text")

/**
 * The chat side of the voice mode (spec 5.5 to 5.8). Each hand-off goes to the chat agent as a normal message, and its result goes
 * to the engine once, by its delegation id: GPT-Live or the engine on the phone ([VoiceEngine]). A request outlives the mode (spec 5.5.9), so an end stops only the watch.
 */
internal class LiveVoiceBridge(
    private val model: ShellViewModel,
    private val session: VoiceEngine,
    // The first hand-off of an assistant button press carries the screen of this invocation (spec 5.11.4). The capture can hold a
    // screenshot, so the bridge drops it after that hand-off and at the end.
    private val assistantInvocation: String?,
    private var capture: AssistCapture?,
    // A spoken «да» or «нет» can decide a phone plan (spec 5.5.10 rule 10).
    private val voiceApproval: Boolean,
) : LiveVoiceHost {
    /** The delegation id to the assistant message id of each hand-off (spec 5.5.4). */
    val handOffs = LinkedHashMap<String, String>()
    /** The assistant message id to the user text of each typed turn (spec 5.7). */
    private val typed = LinkedHashMap<String, String>()
    /** The assistant message of each hand-off and typed turn, as state, so that [working] is state. The maps above stay ordered maps. */
    private val tracked = mutableStateListOf<String>()
    private val progressed = HashSet<String>()
    private val done = HashSet<String>()
    /** The assistant message id of each running screen of a hand-off (plan D, Db2). */
    private val screens = HashSet<String>()
    /** The assistant message id of each running change of the stage app by a hand-off (plan D, Dc2). */
    private val changes = HashSet<String>()
    /** The assistant message id of each hand-off whose screen or change goes on to the full generation (ruling FX-4). */
    private val fulls = HashSet<String>()
    /** The assistant message of the latest hand-off or typed turn (spec 5.2.3). */
    var cardId by mutableStateOf<String?>(null); private set
    /** The app of the latest tracked message that made or changed one, for the stage (plan D, Da1). The end of the mode clears it. */
    var stageToolId by mutableStateOf<String?>(null); private set
    /** The new stepped scene on the stage until it shows step 1: the stage keeps it hidden, so its first frame holds step 1 (Alpha 52, K3). */
    var opening by mutableStateOf<String?>(null); private set
    private var watch: Job? = null
    /** The press of step 1 of the scene of [opening]. */
    private var openJob: Job? = null
    /** The delegation id of the hand-off that proposed the phone plan, and the plan id (spec 5.5.8). */
    private var planHandOff: Pair<String, String>? = null
    /** Each plan state goes out once: plan id, revision, and phase. */
    private val planStates = HashSet<Triple<String, Int, AgentPhase>>()
    private var approval: Approval? = null
    /** The decided answer of the latest user turn and its rule-5 text. A delegation of that turn takes the text (rule 7). */
    private var answered: Pair<SpokenAnswer, String>? = null
    /** An assistant hand-off can wait for the screen capture, so the hand-offs go to the chat one at a time, in order. */
    private val handOffOrder = Mutex()

    /** The voice approval of one spoken REVIEW revision: its proposal event id and its window (spec 5.5.10 rules 2 and 3). */
    private class Approval(val plan: AgentPlan, val proposal: String) {
        var acknowledged = false
        var window: ApprovalWindow? = null
    }

    private val pressed = MutableSharedFlow<VoicePress>(extraBufferCapacity = 8)
    /** Each spoken press of a control of the stage app (plan D, Dc1). The stage runs it as a tap of that control. */
    val presses: SharedFlow<VoicePress> = pressed.asSharedFlow()

    /** A hand-off or typed turn is queued or runs. A reader sees it change when one starts and when it ends. */
    val working: Boolean get() = tracked.any { message(it)?.status in unfinishedStatuses }

    /** The last actions on the stage app, oldest first (plan "one scene", decision 10). A new stage app clears them. */
    val actions: List<SceneAction> get() = recent.toList()
    private val recent = ArrayDeque<SceneAction>()
    /** The stage app that the watcher reads, and the value of each of its inputs by label. */
    private var watchedTool: String? = null
    private var watchedValues: Map<String, Any?> = emptyMap()
    /**
     * The stage app, the control and the who, and the uptime of each own press that has not changed its input yet, oldest first: the next
     * change of that control is this who (decision 10). A list, so a voice press right after a press of the walk does not take the who of the
     * walk. A press of the walk (who narrator) has no time limit and outlives a switch to its own app (W3): it stays until the stage shows its
     * value, which a later commit of it can no longer change, or until its app leaves the stage.
     */
    private class Expected(val toolId: String, val action: SceneAction, val at: Long) {
        val narrator get() = action.who == "narrator"
    }
    private val expected = ArrayDeque<Expected>()
    private var lastTapMs = 0L
    /**
     * The revision, the state version, and the task caption ([taskCaption]) of the watched stage app, the who of the last input change, and
     * the wait of a spoken press for the caption that it changes (stage B, B4).
     */
    private var watchedVersion = 0 to 0
    private var watchedCaption: String? = null
    private var changedBy: String? = null
    private var feedback: CompletableDeferred<String?>? = null
    /** The newest feedback that came while the voice spoke (fix round 1, R4): said when the voice stops, if the screen still shows it. */
    private var heldFeedback: String? = null
    /** The new scene of a hand-off whose start waits for its narration call or for the list of tools (decision 14). */
    private var sceneWaits: String? = null

    /** The person turn of the follow signal and of the classifier (plan "one scene", decisions 19 and 20, K3 to K7). */
    private class PersonTurn(val texts: Int, val firstPiece: Long, val consent: ShellViewModel.VoiceConsent?) {
        val words = StringBuilder()
        /** The server event ids of the caption pieces of the person, in order. */
        val pieces = ArrayList<String>()
        var handOff = false
        var pair: SpokenPair? = null
        /** The words of the voice in this turn while the host sent no text, and whether the follow call started. */
        val said = StringBuilder()
        var followed = false
        var followDue = false
        /** The end of the phrase came (K3), a command answered the turn ([acted]), and K4 or K6 moved the picture ([moved], K7). */
        var ended = false
        var acted = false
        var moved = false
        /** The classifier named a command of the steps at its threshold (F1). */
        var command = false
        /** The hand-off of this turn, and whether its words asked for web photos (E2). */
        var delegation: String? = null
        var photos = false
        /** The request of a taken option with no ready view (I2): its hand-off sends it in place of the words of the person. */
        var request: String? = null
        /** The idea call of a voice-only reply, started at the reply start (fix list 1). */
        var ideas: Deferred<List<Pair<NextIdeas.Idea, String?>>>? = null
    }
    private var personTurn: PersonTurn? = null
    /** The input answers of the classifier by the event id of their caption piece, for the turn that runs (K3). */
    private val inputAnswers = HashMap<String, LiveEvent.Decision>()
    private var phraseJob: Job? = null
    /** The number of each output caption piece by its event id, and the count so far (K5). */
    private val outputPieces = HashMap<String, Long>()
    private var pieceCount = 0L
    /** The scene item of the classifier: its server id, its scene and text, and the client event id of a create with no answer yet (K2). */
    private var sceneItem: String? = null
    private var sceneItemTool: String? = null
    private var sceneItemText: String? = null
    private var sceneItemCreate: String? = null
    /** The follow screens of voice-only turns by their assistant message id, with whether the voice gave the answer (decision 19, C5). */
    private val follows = HashMap<String, Boolean>()
    /**
     * The steps and narration lines ([walkLines]) of the stage scene of each running change before the change, and the changed scene, its
     * revision, and those lines before it, which can walk (C4, W7).
     */
    private val changedFrom = HashMap<String, List<String>>()
    private var changeWalk: Triple<String, Int, List<String>>? = null
    /** The scene of [sceneWaits] may only walk: a changed scene says no narration line (C4). */
    private var sceneWalkOnly = false
    /** The scene and the step of a move of the voice that runs, so a repeated answer for the same step presses nothing more (K4, K6). */
    private var moving: Pair<String, Int>? = null
    /** The scene of the walk that the last stop of the reply on the phone ended, or null when that stop ended no walk. */
    private var stoppedWalk: String? = null

    /** The walk of a new stepped scene (plan "one scene", decisions 14 to 17). Branch (b) of Task 24, by ruling 1 of stage 2. */
    private val narrator = StageNarrator(send = { session.thinking(it) }, press = ::pressStep, stepText = ::stepText,
        onsetAfter = session::onsetAfter, cancelOnset = session::cancelOnset, skip = session::skip, skipAfterSpeech = true,
        scope = model.viewModelScope, pieces = { pieceCount }, sayable = session::sayable)

    /** An offer that the voice said (next-step design 5a, 6): its one or two options and its sentence, a hint as a rule. */
    private class Offer(val options: List<Candidate>, val sentence: String)
    /**
     * The next step of one answer (design 6) until its offer goes out: the message whose answer must be visible, the words of the person, and the
     * idea call, which started when the turn of the person ended (fix list 1). The decision runs when the answer is visible, and [picked] goes out as a second text when the
     * voice is silent. An answer of the same pass is spoken first ([afterSpeech]).
     */
    private class Due(val messageId: String, val words: String, val consent: ShellViewModel.VoiceConsent,
        val ideas: Deferred<List<Pair<NextIdeas.Idea, String?>>>) {
        var visible = false
        var afterSpeech = false
        var job: Job? = null
        var picked: List<Candidate>? = null
        /** A7: the options from the links of the last subject of a walk of the Content Store, in place of the ideas. */
        var links: List<Candidate> = emptyList()
    }
    /** The offer that waits for the person (design 5a): a taken, refused, or passed hint, a voice-only turn off it, and the end of the mode end it. */
    private var waiting: Offer? = null
    /** The offer that a turn with a hand-off passed: its routing reply can still open a hinted view, which then counts as taken. */
    private var passed: Offer? = null
    private var due: Due? = null
    /** The hint that the classifier has now (F3). */
    private var hintOn: String? = null
    /** F4: the last answer ended with an offer. F1: the last offer was a question. D2: a refusal came, and no answer since had its decision. */
    private var lastHadOffer = false
    private var lastQuestion = false
    private var refusedTurn = false
    /** D3: the results of the offers of this talk since the last pause, and the answers that still get no offer. */
    private val results = ArrayList<EventKind>()
    private var pause = 0
    /** The start of the talk in the time of the profile: the offers since then are no candidates (C2). */
    private var talkStart = 0L
    /** The stage app, its title, and the uptime when it came on the stage, for the event of its time on the stage (P1). */
    private var viewOn: Triple<String, String, Long>? = null

    /** A walk goes on: the strip keeps the speaking status, and a reply end opens no approval window (decision 17). */
    val walking: Boolean get() = narrator.walking

    /** The plan card that left the stage (plan "one scene", decision 21). The chat keeps it. */
    var hiddenPlan by mutableStateOf<String?>(null); private set

    /** A waiting plan card leaves the stage (decision 21): at a follow clear or screen, or at a later completed hand-off. */
    private fun planLeaves() {
        model.agent.plan?.takeIf { it.phase == AgentPhase.REVIEW || it.phase in SCREEN_PHASES }?.let { hiddenPlan = it.id }
    }

    /**
     * The text of the work card that replaces the stage app while the latest hand-off searches, or builds a screen with no frame yet (decision
     * 21). The subject is the words of the hand-off, cut at a word end at [WORK_SUBJECT_MAX] characters. Null when no card shows.
     */
    val workCard: String? get() {
        val id = cardId?.takeIf { it in handOffs.values } ?: return null
        val message = message(id)?.takeIf { it.status in unfinishedStatuses } ?: return null
        val words = message.replyTo?.let(::message)?.text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val subject = if (words.length <= WORK_SUBJECT_MAX) words else words.take(WORK_SUBJECT_MAX + 1).substringBeforeLast(' ', words.take(WORK_SUBJECT_MAX)).trimEnd()
        // The frame of a searched data form shows under the card until the data call draws (move A).
        val frame = model.tools.stagePreviews.current?.operationId == "${message.toolOperationId ?: id}:${AppFileNames.EARLY_FRAME}"
        return when {
            id == lessonWork -> string(R.string.stage_work_lesson, subject)
            message.searchStatus == "searching" -> string(R.string.stage_work_search, subject)
            frame || id in screens && model.tools.stagePreviews.current == null && id != sceneMessage -> string(R.string.stage_work_build, subject)
            else -> null
        }
    }

    /**
     * Runs [control] of the stage app [toolId] as a tap. [who] is "voice" for a routing press and «Дальше», and "narrator" for a press of a
     * walk: the next change of that control is an action of [who]. A press of a step of a stepped scene waits for the ready stage and tries
     * again until the list of tools shows that step, for at most [STEP_PRESS_MS] (stage 7, fix list 2, H2): the set of a step is idempotent,
     * and a press that did not run changed nothing. Any other press, such as a toggle, runs one time: false when no stage ran it in
     * [PRESS_WAIT_MS].
     */
    suspend fun press(toolId: String, control: ShownControl, who: String = "voice", cause: String? = null): Boolean {
        fun screen() = model.tools.tools.find { it.id == toolId }?.let { ShownScreen.of(it) }
        val stepControl = screen()?.takeIf { s -> s.steps.any { control.label == "${s.stepControl}: $it" } }?.stepControl
            ?: return tap(toolId, control, who, cause)
        fun shown() = screen()?.step?.let { "$stepControl: ${it.label}" } == control.label
        // The stage commits the tap, and the list of tools reloads after the store changes.
        return (withTimeoutOrNull(STEP_PRESS_MS) {
            while (!shown()) if (!tap(toolId, control, who, cause) || withTimeoutOrNull(PRESS_WAIT_MS) { while (!shown()) delay(20) } == null) delay(RETRY_MS)
            true
        } == true).also { if (!it) android.util.Log.w("AlphyPress", "${control.actionId}: the step did not show in $STEP_PRESS_MS ms") }
    }

    private suspend fun tap(toolId: String, control: ShownControl, who: String, cause: String?): Boolean {
        val own = Expected(toolId, SceneAction(who, control.label, control.value, cause), SystemClock.uptimeMillis())
        expected.addLast(own)
        val press = VoicePress(toolId, control)
        var ran = false
        try {
            if (pressed.subscriptionCount.value > 0 && pressed.tryEmit(press)) ran = withTimeoutOrNull(PRESS_WAIT_MS) { press.ran.await() } == true
            else android.util.Log.w("AlphyPress", "${control.actionId}: no stage took the press")
        } finally {
            // A stage that takes the press later, or after a cancel of a press of a stopped walk, finds it failed, so no tap runs.
            press.ran.complete(false)
            // A stage can run the press and answer after the wait: a press of the walk keeps its entry, so its late commit stays its own (W3).
            if (!ran && !own.narrator) expected.remove(own)
        }
        return ran
    }

    /** The routing decision of the newest turn asks the person back, so the next turn continues its request (Alpha 52, L2). */
    fun replyAsks() = session.replyAsks()

    /** The routing decision close (Alpha 52, L1): the stage shows nothing, as after the follow decision clear. The scene stays in its message. */
    fun closeScreen() {
        narrator.stop(WalkStop.STAGE)
        stageToolId = null
        planLeaves()
    }

    /**
     * Runs the spoken press [control] of the stage app [toolId] ([press]), and gives the words of the voice for it: [PRESS_FAILED] when no stage
     * ran it, the sentence of a step ([stepSentence]), the caption of a task that the press changed (stage B, B4), or null for the routing
     * text. The list of tools shows the commit of the press a little later, so a task waits for it for at most [FEEDBACK_WAIT_MS].
     */
    suspend fun answerPress(toolId: String, control: ShownControl): String? {
        val wait = CompletableDeferred<String?>().also { feedback = it }
        try {
            if (!press(toolId, control)) return PRESS_FAILED
            stepSentence(toolId, control)?.let { return it }
            val record = model.tools.tools.find { it.id == toolId } ?: return null
            if (runCatching { taskCaption(JSONObject(record.ui), JSONObject(record.state)) }.getOrNull() == null) return null
            return withTimeoutOrNull(FEEDBACK_WAIT_MS) { wait.await() }
        } finally { if (feedback === wait) feedback = null }
    }

    /**
     * The sentence that the voice says for a press of a step of the stepped scene [toolId] by [control] («Дальше», decision 16), or null for
     * any other press. A press of a step stops a walk.
     */
    fun stepSentence(toolId: String, control: ShownControl): String? {
        val record = model.tools.tools.find { it.id == toolId } ?: return null
        val screen = ShownScreen.of(record) ?: return null
        val step = screen.stepControl?.let { control.label.removePrefix("$it: ").takeIf { label -> label != control.label } } ?: return null
        val index = screen.steps.indexOf(step).takeIf { it >= 0 } ?: return null
        narrator.stop(WalkStop.COMMAND)
        return SceneNarration.of(appFileOf(record)).sentence(index + 1)
    }

    /** «Продолжай» (decision 16): the walk of the rest of the steps of [toolId], and the sentence that the voice says first, or null. */
    fun rest(toolId: String): String? {
        val record = model.tools.tools.find { it.id == toolId } ?: return null
        val screen = ShownScreen.of(record) ?: return null
        val present = screen.step?.index ?: return null
        return narrator.rest(toolId, screen.steps, SceneNarration.of(appFileOf(record)), present)
    }

    /** The app file of [record], or the kept text with the narration that the controller saved at its revision, before the list of tools reloads. */
    private fun appFileOf(record: ToolRecord) = model.tools.savedNarration(record) ?: ToolSpec.availablePersisted(record)?.appFile

    /** The press of [step] of the scene of the walk, as a narrator action with [cause]. It returns when the list of tools shows the step. */
    private suspend fun pressStep(step: String, cause: String?): Boolean {
        store?.takeIf { narrator.scene == it.key }?.let { return showStore(it, step.toInt()) }
        val toolId = narrator.scene ?: return false
        val screen = model.tools.tools.find { it.id == toolId }?.let { ShownScreen.of(it) } ?: return false
        if (screen.step?.label == step) return true
        val control = screen.controls.find { it.label == "${screen.stepControl}: $step" }
            ?: return false.also { android.util.Log.w("AlphyPress", "${screen.stepControl?.let { "a step" } ?: "no step control"}: no control in the shown screen") }
        return press(toolId, control, "narrator", cause)
    }

    /**
     * A new scene on the stage (revision 1) stays hidden while the stage opens it: a stepped scene holds its answer, the last step (kit decision
     * 3), so the stage first presses step 1, and its first visible frame holds step 1 (Alpha 52, K3). Each other scene shows at once.
     */
    private fun open(toolId: String, revision: Int?) {
        if (toolId == stageToolId || revision != 1) return
        opening = toolId
        openSteps()
    }

    /** Presses step 1 of the scene of [opening] once the list of tools holds it, then shows the scene. A press that fails shows it too. */
    private fun openSteps() {
        val id = opening ?: return
        if (openJob?.isActive == true) return
        val screen = model.tools.tools.find { it.id == id }?.let { ShownScreen.of(it) } ?: return
        val first = screen.steps.firstOrNull()?.takeIf { screen.step?.label != it }
        val control = first?.let { step -> screen.controls.find { it.label == "${screen.stepControl}: $step" } }
            ?: run { opening = null; return }
        openJob = model.viewModelScope.launch { try { press(id, control, "narrator") } finally { if (opening == id) opening = null } }
    }

    /** The text of the step of the scene of the walk now ([stepText]). */
    private fun stepText(): String? {
        val record = narrator.scene?.let { id -> model.tools.tools.find { it.id == id } } ?: return null
        return runCatching { stepText(JSONObject(record.ui), JSONObject(record.state)) }.getOrNull()
    }

    /**
     * The watcher of the stage app (decision 10). Each change of an input is one action: of the who of an own press, else a tap. Changes of
     * one control by tap less than 1 s apart replace the last action, so a slider drag is one action. A new stage app adds no action.
     * A commit of the state of a task that changes its caption is the feedback of a press (stage B, B4): a new revision or a saved
     * narration changes no state version, so it says nothing.
     */
    private fun observe(record: ToolRecord?) {
        // The scene of the walk left the stage: the walk of the old scene ends at once (W5).
        if (narrator.walking && narrator.scene != model.stageToolId && narrator.scene != store?.key) narrator.stop(WalkStop.STAGE, "на экране другое", " cause=other-scene")
        openSteps()
        viewChanged(record)
        syncSceneItem()
        changeWalks()
        if (record == null) return
        sceneWaits?.takeIf { it == record.id }?.let { beginScene(it) }
        val screen = ShownScreen.of(record) ?: return
        val values = screen.values.toMap()
        val caption = runCatching { taskCaption(JSONObject(record.ui), JSONObject(record.state)) }.getOrNull()
        val version = record.revision to record.stateVersion
        if (record.id != watchedTool) {
            watchedTool = record.id; watchedValues = values; recent.clear(); expected.removeAll { it.toolId != record.id }
            watchedVersion = version; watchedCaption = caption; heldFeedback = null
            return
        }
        val previous = watchedValues
        val committed = version.first == watchedVersion.first && version.second > watchedVersion.second
        val said = watchedCaption
        watchedValues = values; watchedVersion = version; watchedCaption = caption
        changedBy = null
        for ((label, value) in values) if (previous.containsKey(label) && previous[label] != value) changed(record, screen, label, value)
        // A press of the walk whose value the stage shows now changes nothing more (W3).
        expected.removeAll { own -> own.narrator && values.any { (label, value) -> mine(own.action, label) && own.action.value == value } }
        if (committed) feedback(caption.takeIf { it != said && !it.isNullOrBlank() }, values.keys)
    }

    /** P1: the view that leaves the stage gets its event with its time on the stage, and the new one starts its time. */
    private fun viewChanged(record: ToolRecord?) {
        if (viewOn?.first == record?.id) return
        val now = SystemClock.uptimeMillis()
        viewOn?.let { (id, title, since) -> model.interests.add(EventKind.VIEW, title, model.viewEntry(id).orEmpty(), ((now - since) / 1000).toInt()) }
        viewOn = record?.let { Triple(it.id, ShownScreen.of(it)?.title.orEmpty(), now) }
    }

    /**
     * B4: the who of the commit is the who of its input change, else of the oldest own press of a button, which changes no input, else a tap.
     * A spoken press that waits gets the changed [caption] as its answer (or null). Else a tap or a press of the follow call says the caption
     * while the voice is silent, and a press of a walk says nothing more. A caption that comes while the voice speaks waits for its end (R4).
     */
    private fun feedback(caption: String?, inputs: Set<String>) {
        expire()
        val button = expected.firstOrNull { own -> inputs.none { mine(own.action, it) } }?.takeIf { changedBy == null }?.also(expected::remove)
        // A caption with no own press is the feedback of a tap, such as the verdict at the end of a run that a tap started; it stops no walk.
        val who = changedBy ?: button?.action?.who ?: "tap"
        val wait = feedback
        if (who == "voice" && wait != null) { wait.complete(caption); return }
        if (caption == null || who == "narrator") return
        heldFeedback = caption.takeIf { session.speaksNow }
        if (heldFeedback == null) session.thinking(spoken(LiveProtocol.MARK, caption))
    }

    /** R4: when the voice stops, says the held feedback if the stage app still shows that caption. */
    private fun sayHeldFeedback() {
        val held = heldFeedback?.takeIf { !session.speaksNow } ?: return
        heldFeedback = null
        val record = watchedTool?.let { id -> model.tools.tools.find { it.id == id } } ?: return
        if (runCatching { taskCaption(JSONObject(record.ui), JSONObject(record.state)) }.getOrNull() == held) session.thinking(spoken(LiveProtocol.MARK, held))
    }

    private fun changed(record: ToolRecord, screen: ShownScreen, label: String, value: Any?) {
        val now = SystemClock.uptimeMillis()
        expire()
        // The oldest own press of this control with this value, else the oldest of this control that is no press of the walk: a press of the
        // walk names only its own value, so a tap on another step is never taken for it (W3).
        val own = expected.firstOrNull { mine(it.action, label) && it.action.value == value } ?: expected.firstOrNull { mine(it.action, label) && !it.narrator }
        own?.let(expected::remove)
        // A change with no own press and no gesture of a person is a report of the stage, never a tap (P0 of Alpha 58).
        val who = own?.action?.who ?: return stageReport(label == screen.stepControl, screen)
        changedBy = who
        if (who == "tap" && now - lastTapMs < TAP_MERGE_MS && recent.lastOrNull()?.let { it.who == "tap" && it.control == label } == true) recent.removeLast()
        recent.addLast(SceneAction(who, label, value, own?.action?.cause))
        if (who == "voice") model.interests.add(EventKind.ACTION, "$label: $value", model.viewEntry(record.id).orEmpty())
        while (recent.size > ShownScreen.MAX_ACTIONS) recent.removeFirst()
        if (who != "tap") return
        lastTapMs = now
        // A tap stops a walk (decision 11). A tap on a step while the voice is silent says the sentence of that step (ruling 3 of stage 2:
        // the touch gate holds only the microphone, so it does not hold this append).
        // The block names the control and the value in plain words; the log line holds no text of the screen, only the place of the step.
        if (narrator.walking) narrator.stop(WalkStop.TAP, "касание: $label → $value", " cause=gesture control=${if (label == screen.stepControl) "step" else "other"} step=${screen.step?.index ?: 0}")
        if (label != screen.stepControl || session.speaksNow) return
        val sentence = screen.step?.let { step -> SceneNarration.of(appFileOf(record)).sentence(step.index) } ?: return
        session.thinking(LiveProtocol.MARK + sentence)
    }

    /** A gesture of a person on the control [actionId] of [toolId] (ToolController.gesture): the next change of that control is a tap. */
    private fun gesture(toolId: String, actionId: String, value: Any?) {
        val controls = model.tools.tools.find { it.id == toolId }?.let { ShownScreen.of(it) }?.controls.orEmpty().filter { it.actionId == actionId }
        val control = controls.find { it.value == value } ?: controls.firstOrNull() ?: return
        expected.addLast(Expected(toolId, SceneAction("tap", control.label, value), SystemClock.uptimeMillis()))
    }

    /** A change of the input [label] that no press and no gesture made: a log line, and the walk counts it. It stops nothing and says nothing. */
    private fun stageReport(step: Boolean, screen: ShownScreen) {
        android.util.Log.i(VOICE_LOG, "stage report control=${if (step) "step" else "other"} step=${screen.step?.index ?: 0} walking=${narrator.walking}")
        if (narrator.walking) narrator.unmarked()
    }

    /** [action] is a press of the input [label] or of one of its options. */
    private fun mine(action: SceneAction, label: String) = action.control == label || action.control.startsWith("$label: ")

    /** An own press that is no press of the walk names the next change of its control only within [EXPECT_MS] (decision 10). */
    private fun expire() {
        val now = SystemClock.uptimeMillis()
        expected.removeAll { !it.narrator && now - it.at >= EXPECT_MS }
    }

    /** A new scene of a hand-off came on the stage (decision 14): it starts when its narration call ended and the list of tools holds it. */
    private fun sceneCame(toolId: String, walkOnly: Boolean = false) {
        narrator.stop(WalkStop.ANSWER)
        sceneWaits = toolId
        sceneWalkOnly = walkOnly
        beginScene(toolId)
    }

    /** A stepped scene starts its walk. A scene with one narration line says it once, unless only a walk may start. Each other scene says nothing. */
    private fun beginScene(toolId: String) {
        if (sceneWaits != toolId || model.tools.narrationPending(toolId)) return
        val record = model.tools.tools.find { it.id == toolId } ?: return
        sceneWaits = null
        val narration = SceneNarration.of(appFileOf(record))
        val screen = ShownScreen.of(record) ?: return
        if (narration.stepped && screen.steps.isNotEmpty()) {
            narrator.start(toolId, screen.steps, narration)
            // A stored scene holds its answer (the last step, kit decision 3), so the screen opens on step 1 before the voice says the
            // first sentence (Alpha 51, F6). The sync fire of step 1 then finds it shown and keeps its own cause.
            // A walk that ended at once on a sentence that the voice cannot say keeps step 1 too (Alpha 52, L4).
            model.viewModelScope.launch { if (narrator.scene == toolId && narrator.step == 0) pressStep(screen.steps[0], null) }
        }
        else if (!sceneWalkOnly) narration.say?.let { session.thinking(LiveProtocol.MARK + it) }
        // An offer that waited for the scene to begin goes out now, unless its walk through steps began.
        sendDue()
    }

    /**
     * C4, W7: the changed scene of [changeWalk] walks from step 1 when the list of tools holds its revision with its narration, and its steps or
     * narration lines differ from those before the change. A result with no steps, or a change that only moves the step or a value, says nothing.
     */
    private fun changeWalks() {
        val (id, revision, before) = changeWalk ?: return
        val record = model.tools.tools.find { it.id == id }?.takeIf { it.revision >= revision && !model.tools.narrationPending(id) } ?: return
        changeWalk = null
        val lines = walkLines(record)
        if (lines.isEmpty() || lines == before) return
        sceneCame(id, walkOnly = true)
    }

    /** The steps of a stepped scene and the narration sentence of each, or empty for any other screen (W7). */
    private fun walkLines(record: ToolRecord): List<String> {
        val steps = ShownScreen.of(record)?.steps.orEmpty()
        val narration = SceneNarration.of(appFileOf(record))
        return if (steps.isEmpty()) emptyList() else steps + steps.indices.map { narration.sentence(it + 1).orEmpty() }
    }

    /** A touch on the stage starts ([down]) or ends. A press by voice is no touch. The session hears no microphone sound for its time. */
    fun stageTouch(down: Boolean) = session.touch(down)

    /** A sound of a screen on the stage plays for [ms] (content base plan, C2.1). The session hears no microphone sound for its time. */
    fun stageSound(ms: Long) = session.sound(ms)

    /** The cards that the voice told about, a result that it did not tell about yet, and whether it spoke in this session. */
    private val mentioned = mutableSetOf<String>()
    private var news: String? = null
    private var spoke = false

    fun start(firstSpeech: Boolean) {
        talkStart = model.interests.clock()
        session.start(this, firstSpeech, LiveProtocol.triggers().takeUnless { classifierOffForApp })
        model.tools.narrationEnded = { toolId -> beginScene(toolId); changeWalks(); syncSceneItem() }
        model.tools.gesture = ::gesture
        watch = model.viewModelScope.launch {
            // onHide, onLockscreenShown, and a new press end the system session of the press, and its voice mode (spec 5.11.6, 5.11.7).
            assistantInvocation?.let { id -> launch { snapshotFlow { AssistantCapture.isOpen(id) }.first { !it }; session.stop() } }
            // The stage app that the person and the voice change (plan "one scene", decision 10).
            launch { snapshotFlow { model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } } }.collect(::observe) }
            launch { snapshotFlow { session.phase }.collect {
                if (it == LivePhase.SPEAKING) {
                    spoke = true
                    due?.run { if (visible) afterSpeech = false }
                }
                sayHeldFeedback(); mention(); sendDue()
            } }
            launch { snapshotFlow { model.openCard() }.collect { mention() } }
            launch { news = withContext(Dispatchers.IO) { runCatching { model.memoryStore.untoldResult(System.currentTimeMillis()) }.getOrNull() } }
            // The wait phrase of a search comes when the search starts (Alpha 51, F4). The hand-off list is no state, so the flow reads the snapshot.
            launch { snapshotFlow { model.snapshot.let { searching() } }.collect { if (it) session.searchStarted() } }
            // No offer during a walk through steps (D2): the decision of a held next step runs when the walk ends.
            launch { snapshotFlow { narrator.walking }.collect { if (!it) { storeWalkEnded(); mention(); sendDue() } } }
            snapshotFlow { model.snapshot to model.agent.plan }.collect { report() }
        }
    }

    fun invalidateVoiceHelpers() {
        dropDue()
        personTurn?.ideas?.cancel()
        handOffOffers.values.forEach { it.ideas?.cancel() }
        handOffOffers.clear()
        storeOfferConsent = null
        if (waiting != null) dropWaiting()
        passed = null
        lastHadOffer = false
        lastQuestion = false
    }

    // The session reads the credential at start (spec 5.8).
    fun accountChanged(provider: AiProvider?) {
        if (!session.active || !session.openAiOnly) return
        if (provider == AiProvider.OPENAI) session.stop()
        else session.stop(string(R.string.live_voice_openai_only))
    }

    fun typed(messageId: String, text: String) {
        typed[messageId] = text
        tracked += messageId
        cardId = messageId
    }

    /**
     * The screen of the hand-off of [messageId] starts: the voice says [answer] now, and nothing when the screen comes or when a screen
     * that the person did not ask to see is dropped. A screen that the person asked to see goes on to the full generation
     * ([fullStarted]) when the fast path gives no app. A message of no hand-off gets nothing.
     */
    fun screenStarted(messageId: String, answer: String) {
        val delegation = handOffs.entries.firstOrNull { it.value == messageId }?.key ?: return
        screens += messageId
        session.commentary(delegation, spoken(LiveProtocol.MARK, answer))
    }

    /**
     * A stored scene of a working screen goes on the stage now (views spec 7.4): its message completes after the first frame of the scene,
     * and a scene that does not show gives its place to the drawn screen of that message.
     */
    fun showScene(messageId: String, toolId: String) {
        sceneMessage = messageId
        stageToolId = toolId
    }

    /** F3: the early view [toolId] of [messageId] leaves the stage, which shows the app [before] it again. */
    fun earlyLeft(messageId: String, toolId: String, before: String?) {
        if (stageToolId == toolId) stageToolId = before
        if (sceneMessage == messageId) sceneMessage = null
    }

    /** F1: the fast open of a stored view runs only with no offer that waits and for a turn that is no spoken command. */
    fun fastOpenAllowed(): Boolean = waiting == null && personTurn?.command != true

    /** The message whose stored scene [showScene] put on the stage: its work card does not cover the scene. */
    private var sceneMessage by mutableStateOf<String?>(null)

    /**
     * The change of the stage app by the hand-off of [messageId] starts: the voice says nothing while it runs, and the answer when the
     * changed or the new screen is there. A change that gives neither goes on to the full generation ([fullStarted]). A message of no
     * hand-off gets nothing.
     */
    fun changeStarted(messageId: String) {
        if (messageId !in handOffs.values) return
        changes += messageId
        changedFrom[messageId] = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }?.let(::walkLines).orEmpty()
    }

    /**
     * The full generation of the hand-off of [messageId] starts, because its screen or its change gave no app on the fast path (ruling FX-4).
     * The voice says [FULL_WAIT] now, and at the end what its screen or its change says. A failure says its reason group and [FULL_HINT].
     */
    fun fullStarted(messageId: String) {
        val delegation = handOffs.entries.firstOrNull { it.value == messageId }?.key ?: return
        fulls += messageId
        session.commentary(delegation, FULL_WAIT)
    }

    /** The capture of the press for the first request, spoken or typed. Later requests get null (spec 5.11.4). */
    fun takeFirstCapture(): AssistCapture? = capture?.takeIf { it.id == assistantInvocation }.also { capture = null }

    override fun history(): List<Message> = model.snapshot.selected?.messages.orEmpty()

    override fun liveVoice(): LiveVoice = model.voice.settings.liveVoice

    override fun telling(): String = model.telling()

    override fun outputPiece(eventId: String?) { pieceCount++; eventId?.let { outputPieces[it] = pieceCount } }

    override fun outputText(text: String, startMs: Long, endMs: Long, replyStart: Boolean, arrivedNanos: Long) {
        followWords(text, replyStart)
        store?.takeIf { it.begun && it.record.wordMs == null }?.let { walk -> walk.note { it.copy(wordMs = SystemClock.elapsedRealtime() - walk.startedAt) } }
        narrator.output(text, replyStart, arrivedNanos)
    }

    /**
     * The follow signal (plan "one scene", decisions 19 and 20): the first reply of a person turn with no hand-off and no host text after it
     * makes the spoken pair, and the words of the voice go to the pair. The follow call starts at the first sentence end of the voice,
     * [FOLLOW_START_MS] after the voice began its reply, or at the reply end, the earliest of the three (block 2 plan, V2). So the call sees
     * whether the voice answered or only promised an answer (C5), and one long sentence does not delay the scene.
     */
    private fun followWords(text: String, replyStart: Boolean) {
        val turn = personTurn?.takeIf { !it.handOff && !it.acted && session.texts == it.texts } ?: return
        if (turn.pair == null) {
            if (!replyStart || turn.words.isBlank()) return
            // The ideas start before the pair is in the chat, so the earlier turns hold no empty pair.
            turn.ideas = earlyIdeas(turn.words.toString(), turn.consent)
            turn.pair = model.startSpokenPair(turn.words.toString())
            // A later turn closes this one, so the timer starts no call for it then.
            model.viewModelScope.launch { delay(FOLLOW_START_MS); if (personTurn === turn) follow(turn) }
        }
        turn.said.append(text)
        model.appendSpokenWords(checkNotNull(turn.pair), text)
        if (turn.said.any { it in SENTENCE_ENDS }) follow(turn)
    }

    /** Starts the follow call of [turn] once. While the end of its phrase can still find a command (K3), the call waits for that end. */
    private fun follow(turn: PersonTurn) {
        val pair = turn.pair ?: return
        if (turn.followed || turn.handOff || turn.acted || session.texts != turn.texts) return
        if (!turn.ended && phraseJob?.isActive == true) { turn.followDue = true; return }
        turn.followed = true
        dropDue()
        if (turn.request == null) model.interests.add(EventKind.QUESTION, turn.words.toString())
        model.followTurn(turn.words.toString().trim(), pair)
    }

    /**
     * The follow decision of a voice-only turn (decision 18). Mark and press select the option quietly. After a classifier move, no screen and no
     * clear (K7). The answer then gets its next step (next-step design 6): a new view after it is visible, else the answer of the voice at once.
     */
    fun followed(decision: FollowDecision, pair: SpokenPair, toolId: String?) {
        val turn = personTurn?.takeIf { it.pair == pair } ?: return
        model.tools.traceFollow(decision.kind)
        resolvePassed((decision as? FollowDecision.Screen)?.view)
        var opened: String? = null
        when (decision) {
            is FollowDecision.None -> Unit
            is FollowDecision.Screen -> if (!turn.moved) model.followScreen(pair, decision, turn.consent)?.let { id ->
                follows[id] = decision.answered; tracked += id; planLeaves(); opened = id
            }
            is FollowDecision.Mark, is FollowDecision.Press -> {
                val target = if (decision is FollowDecision.Mark) decision.target else (decision as FollowDecision.Press).target
                val record = toolId?.let { id -> model.tools.tools.find { it.id == id } } ?: return
                // The list of the follow call: with the continue control, which walks the rest of the steps as the routing press does.
                val screen = ShownScreen.of(record, continueLabel = string(R.string.stage_continue_steps))
                val control = screen?.controls?.singleOrNull { it.label == target } ?: return
                if (control.actionId == ShownScreen.CONTINUE_ACTION) rest(record.id)?.let { session.thinking(LiveProtocol.MARK + it) }
                else model.viewModelScope.launch { press(record.id, control, "voice") }
            }
            is FollowDecision.Clear -> if (!turn.moved) { stageToolId = null; planLeaves() }
        }
        if (decision is FollowDecision.Screen && opened == null) return
        val topic = (decision as? FollowDecision.Screen)?.brief ?: stageScreen()?.title
        newDue(opened ?: pair.assistantId, turn.words.toString(), topic, turn.consent, visible = opened == null, early = turn.ideas.also { turn.ideas = null })
    }

    override fun inputStarted() {
        pauseStore()
        narrator.stop(WalkStop.SPEECH)
        // A new turn before the answer is visible drops its next step, which does not count as made. A visible one (held by a walk, or waiting for
        // silence) stays for a spoken command, and a new answer replaces it.
        if (due?.visible != true) dropDue()
        resolvePassed(null)
        closeTurn()
        personTurn = PersonTurn(session.texts, pieceCount, model.voiceConsent())
        inputAnswers.clear()
    }

    override fun inputText(delta: String, eventId: String?) {
        // K3: the phrase end (1000 ms) comes before the turn gap of the session (1200 ms), so a piece after it starts a new person turn.
        if (personTurn?.ended == true && delta.isNotBlank()) inputStarted()
        val turn = personTurn ?: return
        turn.words.append(delta)
        // A caption piece can come after the voice began its reply, so the pair of the turn gets the whole words of the person.
        turn.pair?.let { model.spokenUserWords(it, turn.words.toString()) }
        eventId?.let { turn.pieces += it }
        // K3: with no hand-off, the end of a phrase is 1000 ms with no new caption piece of the person.
        if (turn.handOff || turn.ended || classifiedScreen() == null && waiting == null && !storePaused()) return
        phraseJob?.cancel()
        phraseJob = model.viewModelScope.launch {
            delay(PHRASE_END_MS)
            phraseJob = null
            if (!phraseEnd(turn, null, turn.words.toString().trim()) && turn.followDue) follow(turn)
        }
    }

    /** The turn before a new turn or the end: its spoken pair persists, and its follow call and the screen build of its follow call stop (decisions 19, 20). */
    private fun closeTurn() {
        phraseJob?.cancel(); phraseJob = null
        val turn = personTurn ?: return
        personTurn = null
        turn.ideas?.cancel()
        turn.pair?.let(model::persistSpokenPair)
        model.cancelFollow()
    }

    override fun delegation(id: String, request: String) {
        pauseStore()
        // A new hand-off stops a walk (decision 14).
        narrator.stop(WalkStop.ANSWER)
        // A hand-off drops the spoken pair of its turn and stops the follow call (decisions 19 and 20, review focus 3).
        val turn = personTurn
        // A waiting phrase of the voice before a late hand-off cuts the request of the session, but the turn still has the words of the person.
        val words = request.ifBlank { turn?.takeUnless { it.handOff }?.words?.trim()?.toString().orEmpty() }
        turn?.let { it.handOff = true; it.pair?.let(model::dropSpokenPair); it.pair = null; it.ideas?.cancel(); it.ideas = null }
        model.cancelFollow()
        // K3: the hand-off is the end of the phrase, so the 1000 ms timer stops, and the hand-off gets the one answer.
        phraseJob?.cancel(); phraseJob = null
        // A6: the answer to a question of the walk on a hand-off: the record keeps it, and the walk goes on with no routing call.
        if (words.isNotBlank() && storeAnswer(id, words)) { turn?.acted = true; return }
        // Rule 7: the hand-off of an approval or rejection turn gets the rule-5 text, and the chat saves nothing.
        answered?.takeIf { spokenAnswer(words) == it.first }?.let { answered = null; session.commentary(id, it.second); return }
        // K3, Assumption: a hand-off of a turn that the host already answered gets an empty append and no routing call.
        if (turn?.acted == true) { session.thinking("", id); return }
        if (words.isBlank()) { session.commentary(id, NOT_HEARD); return }
        // K3: the newest piece of the turn can still wait for its answer, for at most 300 ms.
        val last = turn?.pieces?.lastOrNull()
        if (turn != null && !turn.ended && last != null && last !in inputAnswers && (classifiedScreen() != null || waiting != null || storePaused() || storeEnded() != null)) {
            model.viewModelScope.launch {
                withTimeoutOrNull(HAND_OFF_WAIT_MS) { while (last !in inputAnswers) delay(10) }
                handOff(id, words, turn)
            }
            return
        }
        handOff(id, words, turn)
    }

    private fun handOff(id: String, words: String, turn: PersonTurn?) {
        if (turn != null && phraseEnd(turn, id, words)) return
        turn?.let { it.delegation = id; photoCheck(it) }
        // A taken option with no ready view goes the way of a spoken request with its own request text (I2).
        val request = turn?.request ?: words
        dropDue()
        if (turn?.request == null) model.interests.add(EventKind.QUESTION, words)
        val consent = if (turn == null) model.voiceConsent() else turn.consent
        consent?.takeIf(model::hasVoiceConsent)?.let {
            handOffOffers[id] = HandOffOffer(it, earlyIdeas(request, it))
        }
        val taken = turn?.request != null
        if (assistantInvocation == null) { track(id, model.submitDraft(Draft(request), search = true, spoken = true, appAuthored = taken)); return }
        val first = takeFirstCapture()
        model.viewModelScope.launch { track(id, handOffOrder.withLock { model.submitLiveRequest(request, assistantInvocation, first, taken) }) }
    }

    /**
     * The end of a phrase (K3, K4): the newest input answer of the turn decides. A command moves the step, and the voice says its sentence with
     * no routing call: then this gives true. A question about another step moves the picture and says nothing, and the turn goes on.
     */
    private fun phraseEnd(turn: PersonTurn, handOff: String?, words: String): Boolean {
        if (turn.ended) return turn.acted
        turn.ended = true
        phraseJob?.cancel()
        if (turn !== personTurn) return false
        if (answerOffer(turn, handOff, words)) return true
        if (storeContinue(turn, handOff, words)) return true
        val screen = classifiedScreen() ?: return false
        val present = screen.step?.index ?: return false
        val answer = turn.pieces.lastOrNull()?.let(inputAnswers::get) ?: return false
        fun of(name: String) = answer.answers.find { it.name == name }
        fun step(min: Double) = of(LiveProtocol.USER_STEP)?.takeIf { it.confidence >= min }?.choice?.toIntOrNull()?.takeIf { it in 1..screen.steps.size }
        val command = of(LiveProtocol.USER_COMMAND)
        if (command != null && command.choice in COMMANDS && command.confidence >= COMMAND_MIN) {
            turn.command = true
            // V1: continue walks the rest of the steps as the routing press does. At the last step it goes to the routing call, as next does.
            if (command.choice == "continue") {
                if (present >= screen.steps.size) return false
                val say = answer(turn, handOff, words)
                rest(screen.toolId)?.let { say(LiveProtocol.MARK + it, it) } ?: say(PRESS_FAILED, PRESS_FAILED)
                return true
            }
            // W8: repeat with no step named, after the walk of this scene ended at its last step and the scene still shows it, walks it again.
            if (command.choice == "repeat" && step(GO_TO_STEP_MIN) == null && walkEnded(screen, present)) {
                answer(turn, handOff, words)
                handOff?.let { session.thinking("", it) }
                model.tools.tools.find { it.id == screen.toolId }?.let { SceneNarration.of(appFileOf(it)).sentence(1) }?.let { model.saveVoiceTurn(words, it) }
                sceneCame(screen.toolId, walkOnly = true)
                return true
            }
            val target = when (command.choice) {
                "next" -> present + 1
                "back" -> present - 1
                "repeat" -> present
                else -> step(GO_TO_STEP_MIN)
            }
            // next at the last step and go_to with no valid step go to the routing call, as in Alpha 19.
            if (target == null || target > screen.steps.size) return false
            act(turn, screen, target, handOff, words)
            return true
        }
        if (command?.choice == "none") step(QUESTION_MIN)?.takeIf { it != present }?.let { turn.moved = true; moveTo(screen, it, "question") }
        return false
    }

    /** The last walk was of the scene of [screen], it ended at its last step, and the scene still shows that step ([present]). */
    private fun walkEnded(screen: ShownScreen, present: Int) =
        !narrator.walking && narrator.scene == screen.toolId && WalkLog.last?.end == WalkStop.LAST && narrator.step == present

    /**
     * The answer to the offer that waits (next-step design 5a, F3), by the newest input answer of the turn, for a turn of at most [ACCEPT_WORDS]
     * words. A command of the steps of the scene keeps the offer, also when the offer question hears a yes in it (Alpha 46, B). Taken: accept of
     * [LiveProtocol.USER_OFFER] for one option, or the named option of two ([LiveProtocol.USER_PICK]). A ready option opens with no routing call
     * (true), and an option with no ready view sends its request on the hand-off. Refused: refuse of the offer question, and the turn goes on to
     * the routing step or the voice. Each other turn passes the offer. True when the turn is answered here.
     */
    private fun answerOffer(turn: PersonTurn, handOff: String?, words: String): Boolean {
        val offer = waiting ?: return false
        val answers = turn.pieces.lastOrNull()?.let(inputAnswers::get)?.answers.orEmpty()
        fun sure(name: String, min: Double = COMMAND_MIN) = answers.find { it.name == name }?.takeIf { it.confidence >= min }?.choice
        if (sure(LiveProtocol.USER_COMMAND) in COMMANDS && classifiedScreen() != null) return false
        val short = words.split(' ', ',', '.', '!', '?').count { word -> word.any(Char::isLetterOrDigit) } <= ACCEPT_WORDS
        // A4: a request to see a thing that the offer does not name, such as «покажи» with another object, is a new request and no yes, also
        // when the classifier hears accept. A bare «покажи» or «давай» names no thing and stays a yes.
        val another = sure(LiveProtocol.USER_VIEW, PHOTOS_MIN) == LiveProtocol.PHOTOS && namesAnother(words, offer)
        val chosen = when {
            !short || another -> null
            offer.options.size == 2 -> sure(LiveProtocol.USER_PICK)?.toIntOrNull()?.let { offer.options.getOrNull(it - 1) }
            sure(LiveProtocol.USER_OFFER, ACCEPT_MIN) == LiveProtocol.ACCEPT -> offer.options[0]
            else -> null
        }
        if (chosen != null) return take(turn, offer, chosen, handOff, words)
        if (sure(LiveProtocol.USER_OFFER, ACCEPT_MIN) == LiveProtocol.REFUSE) {
            // The app says no fixed line: the routing step, or the voice of a voice-only turn, answers the refusal.
            dropWaiting()
            record(offer, EventKind.REFUSED)
            refusedTurn = true
            return false
        }
        // Going on with another thing passes the hint (a small minus).
        dropWaiting()
        passed = offer
        return false
    }

    /**
     * [words] name a thing that [offer] does not name: a word of 3 or more letters after the first word whose first 4 letters stand in no word
     * of the sentence, the topics, or the requests of the offer.
     */
    private fun namesAnother(words: String, offer: Offer): Boolean {
        fun stems(text: String) = text.lowercase().split(Regex("""[^\p{L}\p{N}]+""")).filter { it.length >= 3 }.map { it.take(4) }
        val named = stems(offer.sentence + " " + offer.options.joinToString(" ") { it.topic + " " + it.request }).toSet()
        return stems(words).drop(1).any { it !in named }
    }

    /**
     * The person took [chosen] of [offer]. A ready option opens with no routing call, and the voice says the opener of its entry: then true. An
     * option with no ready view sends its request on the hand-off of this turn, or after [TAKE_WAIT_MS] with no hand-off: then false.
     */
    private fun take(turn: PersonTurn, offer: Offer, chosen: Candidate, handOff: String?, words: String): Boolean {
        dropWaiting()
        recordTaken(offer, chosen)
        val entry = chosen.entry
        if (entry == null) {
            turn.request = chosen.request
            if (handOff == null) model.viewModelScope.launch {
                delay(TAKE_WAIT_MS)
                if (turn.delegation != null || turn.handOff || turn.acted) return@launch
                turn.acted = true
                turn.pair?.let(model::dropSpokenPair); turn.pair = null
                model.cancelFollow()
                model.submitDraft(Draft(chosen.request), search = true, spoken = true, appAuthored = true)?.let { id -> follows[id] = true; tracked += id }
            }
            return false
        }
        turn.acted = true
        turn.pair?.let(model::dropSpokenPair); turn.pair = null
        model.cancelFollow()
        narrator.stop(WalkStop.ANSWER)
        val language = talkLanguage(offer.sentence)
        val opener = model.viewOpener(entry, language)
        when {
            handOff != null && opener != null -> session.commentary(handOff, spoken(LiveProtocol.MARK, opener))
            handOff != null -> session.thinking("", handOff)
            opener != null -> session.thinking(spoken(LiveProtocol.MARK, opener))
        }
        val id = model.openStoredView(words, entry, opener.orEmpty(), language) ?: return true
        follows[id] = false
        tracked += id
        // F4: this answer followed an offer, so it ends with no offer.
        newDue(id, words, chosen.topic, turn.consent)
        return true
    }

    /**
     * The trail starts the store lesson of [entry] (knowledge map plan, R11): the chat keeps [words] as the question, the view opens with no routing
     * call, and the walk begins when its message completes. Gives the id of its answer message, or null when the queue is full.
     */
    fun lesson(words: String, entry: String): String? {
        model.cancelFollow()
        narrator.stop(WalkStop.ANSWER)
        val id = model.openStoredView(words, entry, "", talkLanguage(words)) ?: return null
        follows[id] = false
        tracked += id
        return id
    }

    /** The profile events of a result of [offer]: one for each option, with the same time, so the offer counts once (M1). D3 counts the result. */
    private fun record(offer: Offer, kind: EventKind) {
        val at = model.interests.clock()
        offer.options.forEach { model.interests.add(kind, it.topic, it.entry.orEmpty(), at = at) }
        results += kind
        if (results.size >= 2 && results.takeLast(2).all { it == EventKind.REFUSED || it == EventKind.NO_ANSWER }) { pause = PAUSE_TURNS; results.clear() }
    }

    /** [chosen] is taken, and the other option of an offer of two is lost (P2). */
    private fun recordTaken(offer: Offer, chosen: Candidate) {
        val at = model.interests.clock()
        model.interests.add(EventKind.TAKEN, chosen.topic, chosen.entry.orEmpty(), at = at)
        offer.options.filter { it !== chosen }.forEach { model.interests.add(EventKind.LOST, it.topic, it.entry.orEmpty(), at = at) }
        results += EventKind.TAKEN
    }

    /** The offer that a turn passed: a reply that opens one of its ready views ([view]) took it, and each other reply passed it (no answer). */
    private fun resolvePassed(view: String?) {
        val offer = passed ?: return
        passed = null
        val taken = offer.options.find { it.entry != null && it.entry == view }
        if (taken == null) record(offer, EventKind.NO_ANSWER) else recordTaken(offer, taken)
    }

    /**
     * The routing decision of the hand-off [messageId] to [words] (next-step design 6): a passed offer whose view it opens counts as taken, and its
     * answer gets its next step when it is visible. Its idea call started at the hand-off.
     */
    fun decided(messageId: String, decision: ChatToolReply.Decision, words: String) {
        if (messageId !in handOffs.values) return
        resolvePassed(decision.view)
        val id = handOffs.entries.first { it.value == messageId }.key
        val offer = handOffOffers.remove(id)
        newDue(messageId, words, decision.brief.takeIf { decision.isScreen && it.isNotBlank() } ?: stageScreen()?.title,
            offer?.consent, early = offer?.ideas)
    }

    /** The consent and any idea call of a hand-off, until its routing decision comes. */
    private class HandOffOffer(val consent: ShellViewModel.VoiceConsent, val ideas: Deferred<List<Pair<NextIdeas.Idea, String?>>>?)
    private val handOffOffers = HashMap<String, HandOffOffer>()

    /**
     * The idea call of a turn that ends now (fix list 1): it starts when the turn of the person ends, so the ideas are ready when the voice ends
     * the answer. Null for a turn whose answer gets no offer (F4, D2, D3), as [newDue] decides later.
     */
    private fun earlyIdeas(words: String, consent: ShellViewModel.VoiceConsent?) =
        if (consent == null || lastHadOffer || refusedTurn || pause > 0) null
        else model.startIdeas(words, stageScreen()?.title, lastQuestion, talkStart, consent)

    /** The ready views of the offer that waits, or that the turn of a running hand-off passed, and the next lesson: the routing step lists them. */
    fun hintedViews(): List<String> = (listOfNotNull(waiting, passed).flatMap { it.options } + listOfNotNull(storeEnded()?.offered))
        .mapNotNull { it.entry }.distinct()

    /**
     * A next step for the answer [messageId]. With [visible], the answer is visible now, as the words of the voice of a voice-only turn. These
     * answers get none, with no idea call and no decision call: an answer after an answer with an offer (F4), the answer after a refusal (D2),
     * and the answers of a pause after two bad results (D3).
     */
    private fun newDue(messageId: String, words: String, topic: String?, consent: ShellViewModel.VoiceConsent?, visible: Boolean = false,
        early: Deferred<List<Pair<NextIdeas.Idea, String?>>>? = null) {
        dropDue()
        // An answer in the middle of a store walk gets no offer: the walk goes on, and its end gives the offer of its links ([finishStore]).
        if (storeOpen()) { early?.cancel(); return }
        if (lastHadOffer) { lastHadOffer = false; early?.cancel(); return }
        if (refusedTurn || pause > 0) { refusedTurn = false; if (pause > 0) pause--; early?.cancel(); return }
        if (consent == null || !model.hasVoiceConsent(consent)) { early?.cancel(); return }
        due = Due(messageId, words, consent, early ?: model.startIdeas(words, topic, lastQuestion, talkStart, consent)).also { it.visible = visible }
        if (visible) sendDue()
    }

    private fun dropDue() {
        due?.let { it.job?.cancel(); it.ideas.cancel() }
        due = null
    }

    /**
     * The decision of the visible next step (D2): the hard rules first, with no call. A walk through steps or a new scene holds it until it ends.
     * A task screen and an offer that waits give no offer ([newDue] has the other rules).
     */
    private fun decideDue(pending: Due) {
        if (pending.job != null || narrator.walking || sceneWaits != null || storeOpen()) return
        val task = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
            ?.let { runCatching { taskCaption(JSONObject(it.ui), JSONObject(it.state)) }.getOrNull() } != null
        if (task || waiting != null) {
            lastHadOffer = false
            dropDue()
            return
        }
        pending.job = model.viewModelScope.launch {
            // The idea call can end while the voice says the answer: its wait of IDEAS_WAIT_MS counts from the end of the answer (design 6).
            while (!pending.ideas.isCompleted && (pending.afterSpeech || session.speaksNow)) delay(SPEECH_POLL_MS)
            val picks = model.nextOffer(pending.words, pending.ideas, talkStart, pending.links, pending.consent)
            if (due !== pending) return@launch
            if (picks.isEmpty()) { lastHadOffer = false; due = null; return@launch }
            pending.picked = picks
            sendDue()
        }
    }

    /** The offer of a visible answer goes out as a second text when the voice is silent (V1). An answer of the same pass is spoken first. */
    private fun sendDue() {
        val pending = due?.takeIf { it.visible } ?: return
        if (!model.hasVoiceConsent(pending.consent)) { dropDue(); return }
        val picks = pending.picked ?: return decideDue(pending)
        // A new scene first begins (its narration call), and its walk through steps runs with no offer.
        if (narrator.walking || sceneWaits != null || storeOpen()) return
        if (session.speaksNow) { pending.afterSpeech = false; return }
        if (pending.afterSpeech) return
        due = null
        val sentence = NextCandidates.sentence(picks)
        session.thinking(spoken(LiveProtocol.MARK, sentence))
        model.endAnswerWith(pending.messageId, sentence)
        offered(picks, sentence)
    }

    /** The voice says the offer [sentence] of [picks] now: it waits for the person. */
    private fun offered(picks: List<Candidate>, sentence: String) {
        val at = model.interests.clock()
        picks.forEach { model.interests.add(EventKind.OFFER, it.topic, it.entry.orEmpty(), at = at) }
        lastHadOffer = true
        lastQuestion = NextIdeas.isQuestion(sentence)
        Offer(picks, sentence).let { waiting = it; setHint(it) }
    }

    /**
     * The voice tells one time about a card on the stage, and about a result that the owner did not open. It says no private text, and
     * only a tap answers the card. This sentence takes the place of the offer after an answer.
     */
    private fun mention() {
        if (!spoke || due?.run { !visible || afterSpeech } == true || narrator.walking || sceneWaits != null || storeOpen() || session.speaksNow) return
        val card = model.openCard()?.takeIf { mentioned.add(it.id) }
        val text = when {
            card?.kind == CardKind.AGREEMENT -> R.string.talk_voice_allow
            card != null -> R.string.talk_voice_question
            else -> {
                val result = news ?: return
                news = null
                model.viewModelScope.launch(Dispatchers.IO) { runCatching { model.memoryStore.resultTold(result) } }
                R.string.talk_voice_ready
            }
        }
        dropDue()
        session.thinking(spoken(LiveProtocol.MARK, string(text)))
    }

    /** The answer of [messageId] is visible: its offer goes out when the voice is silent, at the latest [OFFER_SPEECH_WAIT_MS] later. */
    private fun answerVisible(messageId: String, answerSaidNow: Boolean) {
        val pending = due?.takeIf { it.messageId == messageId && !it.visible } ?: return
        pending.visible = true
        pending.afterSpeech = answerSaidNow
        if (answerSaidNow) model.viewModelScope.launch {
            delay(OFFER_SPEECH_WAIT_MS)
            if (due === pending && pending.afterSpeech) { pending.afterSpeech = false; mention(); sendDue() }
        }
        sendDue()
    }

    private fun dropWaiting() { waiting = null; setHint(null) }

    /** E2: the hand-offs that asked for web photos before their request had its message. */
    private val photoHandOffs = HashSet<String>()

    /**
     * E2 (views job, part 5): the answer [LiveProtocol.PHOTOS] at [PHOTOS_MIN] or more for the newest caption piece of a turn with a hand-off
     * gives the request of that hand-off the photo grant and starts its one search. The routing step stays the judge (E3).
     */
    private fun photoCheck(turn: PersonTurn) {
        val delegation = turn.delegation?.takeIf { !turn.photos } ?: return
        val answer = turn.pieces.lastOrNull()?.let(inputAnswers::get)?.answers?.find { it.name == LiveProtocol.USER_VIEW } ?: return
        if (answer.choice != LiveProtocol.PHOTOS || answer.confidence < PHOTOS_MIN) return
        turn.photos = true
        handOffs[delegation]?.let(model::photosEarly) ?: photoHandOffs.add(delegation)
    }

    /** F3: the classifier gets the hint and the values accept and refuse while an offer waits, with the two options of an offer of two. */
    private fun setHint(offer: Offer?) {
        if (hintOn == offer?.sentence) return
        hintOn = offer?.sentence
        session.updateTriggers(offer?.sentence, offer?.options?.takeIf { it.size == 2 }?.map { it.topic }.orEmpty())
    }

    /** The language of the talk for an opener: Russian for a Russian text, else English. */
    private fun talkLanguage(text: String) = if (text.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.CYRILLIC }) "ru" else "en"

    /** A spoken command (K3): the step moves with who voice, and the voice says its sentence. The chat keeps the words and the sentence. */
    private fun act(turn: PersonTurn, screen: ShownScreen, target: Int, handOff: String?, words: String) {
        narrator.stop(WalkStop.COMMAND)
        val say = answer(turn, handOff, words)
        if (target < 1) { say(FIRST_STEP, FIRST_STEP); return }
        val record = model.tools.tools.find { it.id == screen.toolId }
        val sentence = record?.let { SceneNarration.of(appFileOf(it)).sentence(target) } ?: screen.steps[target - 1]
        moveTo(screen, target, "command") { ran -> if (ran) say(LiveProtocol.MARK + sentence, sentence) else say(PRESS_FAILED, PRESS_FAILED) }
    }

    /**
     * A command answers [turn]: its spoken pair and its follow call stop. The result says a sentence to the voice, on the hand-off when there
     * is one, and the chat keeps the words of the person with the saved text.
     */
    private fun answer(turn: PersonTurn, handOff: String?, words: String): (String, String) -> Unit {
        turn.acted = true
        turn.pair?.let(model::dropSpokenPair); turn.pair = null
        model.cancelFollow()
        return { text, saved ->
            if (handOff != null) session.commentary(handOff, text) else session.thinking(text)
            model.saveVoiceTurn(words, saved)
        }
    }

    /** Moves the stepped [screen] to [step] with who voice. [then] gets whether the stage shows the step. */
    private fun moveTo(screen: ShownScreen, step: Int, cause: String, then: ((Boolean) -> Unit)? = null) {
        val move = screen.toolId to step
        // An answer comes for each caption piece, so the same step can be named again before the stage shows the first press.
        if (moving == move) { then?.invoke(true); return }
        val control = screen.controls.find { it.label == "${screen.stepControl}: ${screen.steps[step - 1]}" }
        moving = move
        model.viewModelScope.launch {
            val ran = try { screen.step?.index == step || control != null && press(screen.toolId, control, "voice", cause) }
                finally { if (moving == move) moving = null }
            then?.invoke(ran)
        }
    }

    override fun decision(decision: LiveEvent.Decision) {
        if (decision.input) {
            inputAnswers[decision.sourceEventId] = decision
            // E2: an answer that comes after the hand-off counts too. The request takes it until its routing reply.
            personTurn?.takeIf { it.delegation != null && it.pieces.lastOrNull() == decision.sourceEventId }?.let(::photoCheck)
            return
        }
        val screen = classifiedScreen() ?: return
        val answer = decision.answers.find { it.name == LiveProtocol.SPOKEN_STEP } ?: return
        val step = answer.choice.toIntOrNull()?.takeIf { it in 1..screen.steps.size } ?: return
        val piece = outputPieces[decision.sourceEventId] ?: return
        // K5: in a walk, only the step of the waiting sentence counts.
        if (narrator.walking) { if (answer.confidence >= WALK_MIN && narrator.scene == screen.toolId) narrator.classified(step, piece); return }
        // K6: a free answer in a turn where the host sent no text. A reply to a host text never moves the picture this way.
        val turn = personTurn ?: return
        if (!FREE_ANSWER_MOVES || answer.confidence < FREE_MIN || turn.acted || session.texts != turn.texts || piece <= turn.firstPiece) return
        if (screen.step?.index == step) return
        turn.moved = true
        moveTo(screen, step, "classifier")
    }

    override fun itemCreated(clientEventId: String, itemId: String) {
        // An item that a newer scene replaced before its create came back goes at once.
        if (clientEventId == sceneItemCreate) { sceneItemCreate = null; sceneItem = itemId } else session.deleteItem(itemId)
    }

    override fun classifierOff(appRun: Boolean) {
        if (appRun) classifierOffForApp = true
        sceneItem = null; sceneItemText = null; sceneItemCreate = null
        phraseJob?.cancel()
    }

    /** The stage app as a shown screen, or null. */
    private fun stageScreen(): ShownScreen? = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }?.let { ShownScreen.of(it) }

    /** The stepped scene on the stage that the classifier knows from its scene item, or null: then each classifier answer is ignored (K2). */
    private fun classifiedScreen(): ShownScreen? =
        if (!session.classifierOn || sceneItemText == null) null else stageScreen()?.takeIf { it.steps.isNotEmpty() }

    /** K2: one scene item for the stepped scene on the stage. A new or changed scene deletes the old item first. With no stepped scene, none. */
    private fun syncSceneItem() {
        if (!session.classifierOn) return
        // A store walk is the scene while it runs, and after its end while its view stays on the stage: its items are the steps, so the
        // commands of the steps are asked as for a stepped scene, and the continue command after the end gets its answer ([storeContinue]).
        val walk = store?.takeIf { it.begun && (!it.done || model.stageToolId in it.views.values) }
        val record = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
        val text = if (walk != null) storeSceneText(walk) else record?.takeIf { !model.tools.narrationPending(it.id) }?.let(::sceneText)
        val owner = walk?.key ?: record?.id
        // Another scene with the same text still replaces the item, as K2 asks.
        if (text == sceneItemText && (text == null || owner == sceneItemTool)) return
        sceneItem?.let(session::deleteItem)
        sceneItem = null; sceneItemText = text; sceneItemTool = owner?.takeIf { text != null }
        sceneItemCreate = text?.let(session::createItem)
    }

    /** The scene text of K2 for a store walk: each item as a step, with the title of its subject as the label. */
    private fun storeSceneText(walk: StoreWalk): String {
        fun title(item: StoreWalk.Item) = walk.pack.subject(item.subject)?.title ?: item.subject
        val steps = walk.items.mapIndexed { index, item -> "${index + 1}. ${title(item)}: ${item.sentence}" }
        return "На экране сцена «${title(walk.items.first())}». Шаги сцены:\n" + steps.joinToString("\n")
    }

    /** The scene text of K2: the title, then each step as number, label, and narration sentence, with no line about the present step. */
    private fun sceneText(record: ToolRecord): String? {
        val screen = ShownScreen.of(record) ?: return null
        val narration = SceneNarration.of(appFileOf(record))
        if (!narration.stepped || screen.steps.isEmpty()) return null
        val steps = screen.steps.mapIndexed { index, label -> "${index + 1}. $label" + narration.sentence(index + 1)?.let { ": $it" }.orEmpty() }
        return "На экране сцена «${screen.title}». Шаги сцены:\n" + steps.joinToString("\n")
    }

    // shortcut: every refusal gets the busy text. A spoken request reaches only the full queue, a busy «+» attachment, or a failed
    // screenshot copy, which shows its own error.
    private fun track(id: String, messageId: String?) {
        if (messageId == null) {
            handOffOffers.remove(id)?.ideas?.cancel()
            photoHandOffs -= id
            session.commentary(id, BUSY)
            return
        }
        handOffs[id] = messageId
        if (photoHandOffs.remove(id)) model.photosEarly(messageId)
        tracked += messageId
        cardId = messageId
    }

    /** Decides a turn in the approval window before the session hands the same turn over (spec 5.5.10 rules 4 to 8). */
    override fun turn(turn: UserTurn) {
        answered = null
        val window = approval?.window ?: return
        val answer = window.decide(turn)?.takeIf { it != SpokenAnswer.OTHER } ?: return
        val agent = model.agent
        // Rule 5: only the spoken revision, still in REVIEW, runs or closes. On any doubt, nothing runs and the card waits for a tap.
        val plan = agent.plan?.takeIf {
            it.id == window.planId && it.revision == window.revision && it.phase == AgentPhase.REVIEW && !agent.busy && agent.correction == null
        }
        val text = when {
            // The card disables its execute button while the agent is busy, so a busy plan in REVIEW names no button.
            plan == null -> onScreen(agent.plan?.takeIf { !agent.busy && agent.correction == null }?.phase)
            answer == SpokenAnswer.APPROVE -> { agent.execute(plan); if (agent.busy) string(R.string.res_action_start) else onScreen(agent.plan?.phase) }
            else -> { agent.dismiss(plan); if (agent.plan == null) string(R.string.res_action_stop) else onScreen(null) }
        }
        val decided = answer to text
        answered = decided
        // A delegation of this turn comes in the same main-thread pass and takes the text. Otherwise the plan's hand-off gets it.
        model.viewModelScope.launch(Dispatchers.Main) {
            if (answered === decided) planHandOff?.let { session.commentary(it.first, text) }
        }
    }

    // Until report() reads the end of each message, so a silence check between the commit and report() cannot close the talk. Only the
    // ids that report() reads: a repeated delegation id replaces its entry, and its first message would never reach done.
    /** Fix 3 of the next-step job: a person turn that nothing answered gets the line [NOT_HEARD], unless a command answered it. */
    override fun unanswered() {
        if (personTurn?.acted == true) return
        // A host line goes with no mark, as the hand-off of an empty request sends it.
        session.thinking(NOT_HEARD)
    }

    override fun handOffRunning() = working || handOffs.values.any { it !in done } || typed.keys.any { it !in done }

    override fun searching() = (handOffs.values + typed.keys).any { it !in done && message(it)?.searchStatus == "searching" }
    fun clearApproval() { approval = null }

    override fun appended(eventId: String) { approval?.takeIf { it.proposal == eventId }?.acknowledged = true }

    // shortcut: the window opens at the first output end after the acknowledgment (rule 3), which can be the tail of an earlier
    // line or early after a late transcript delta. Add a transcript-based end if the live check (6.3) shows an early window.
    override fun outputEnded(endMs: Long) {
        // The spoken pair persists at each reply end, and a reply with no sentence end starts the follow call here (decisions 19 and 20).
        personTurn?.let { turn -> turn.pair?.let { follow(turn); model.persistSpokenPair(it) } }
        // The last sentence of a segment of the store walk ended: its step waits, asks, or the walk ends (A6, A7).
        val segmentEnd = store?.takeIf { narrator.saysLast && narrator.scene == it.key && !it.paused }
        narrator.replyEnded()
        segmentEnd?.let(::segmentEnded)
        storeAnswered()
        // A reply end inside a walk is a gap between two sentences, so it opens no approval window (decision 17).
        if (narrator.walking) return
        approval?.takeIf { it.acknowledged && it.window == null }?.let { it.window = ApprovalWindow(it.plan.id, it.plan.revision, endMs) }
    }

    /** A stop of the reply on the phone ends a walk, as speech does, so no offer or scene waits on it. Its scene stays for a resume (Alpha 55). */
    override fun replyStopped(cause: String?): Boolean {
        // The line of the last step is part of the walk too, so the name alone in it pauses the line (the longer telling of 2026-12-04).
        pauseStore()
        stoppedWalk = narrator.scene?.takeIf { narrator.walking || narrator.saysLast }
        narrator.stop(when (cause) { "name" -> WalkStop.NAME; "word" -> WalkStop.STOP_WORD; "tap" -> WalkStop.STRIP; else -> WalkStop.AWAY })
        return stoppedWalk != null
    }

    /** The stopped reply goes on: the cut sentence sounds again, and the stopped walk goes on from the shown step to the last one (Alpha 55). */
    override fun replyResumed(cut: List<String>) {
        store?.takeIf { it.paused && !it.done && stoppedWalk == it.key }?.let { walk -> stoppedWalk = null; resumeStore(walk, cut); return }
        val toolId = stoppedWalk?.takeIf { it == stageToolId }
        stoppedWalk = null
        // A stop before the press of a step keeps the sentences of its line in the cut, so no sentence of that line is sent twice.
        rest(toolId ?: return)?.takeIf { line -> SileroText.sentences(line, words = false).none { it in cut } }?.let { session.thinking(LiveProtocol.MARK + it) }
    }

    // The end of the mode also stops each narration call that a stored scene waits on (plan "one scene", decision 6).
    override fun ended(status: String, settingsRequired: Boolean) {
        store?.hold?.cancel(); store = null; lessonWork = null
        narrator.stop(WalkStop.END)
        closeTurn()
        inputAnswers.clear(); outputPieces.clear(); follows.clear(); changedFrom.clear(); changeWalk = null; moving = null
        resolvePassed(null)
        waiting?.let { passed = it; resolvePassed(null) }
        dropDue(); waiting = null; hintOn = null
        handOffOffers.values.forEach { it.ideas?.cancel() }; handOffOffers.clear()
        storeOfferConsent = null
        results.clear(); pause = 0; refusedTurn = false; lastHadOffer = false; lastQuestion = false
        viewChanged(null)
        sceneItem = null; sceneItemText = null; sceneItemCreate = null
        watch?.cancel(); watch = null; capture = null; stageToolId = null
        openJob?.cancel(); openJob = null; opening = null
        model.tools.stopNarrations()
        model.tools.narrationEnded = null
        sceneWaits = null
        model.talkEnded()
    }

    /** The walk of the latest answer of the Content Store (A5 to A8), from its start until the next one or the end of the mode. */
    private var store by mutableStateOf<StoreWalk?>(null)
    /** The message whose lesson the agent of the phone makes now: its work card shows until the walk begins. */
    private var lessonWork by mutableStateOf<String?>(null)
    private var storeOfferConsent: ShellViewModel.VoiceConsent? = null
    /** The person turn when the walk asked its question (A6): the answer is a later turn. */
    private var storeAskTurn: PersonTurn? = null

    /** A5: the walk of the answer [walk] begins when its message completes (report). A walk before it ends here. */
    fun storeStarted(walk: StoreWalk, consent: ShellViewModel.VoiceConsent?) {
        store?.hold?.cancel()
        store = walk
        storeOfferConsent = consent
    }

    /** The walk takes the offer decision until it ends (A7), unless a speech paused it. */
    private fun storeBusy() = store?.let { !it.done && !it.paused } == true

    /**
     * The walk is not at its end and its view is on the stage, also while a question paused it: no answer gets an offer of a model idea then.
     * A walk that another screen replaced is left, so the offers of the talk come back.
     */
    private fun storeOpen() = storeBusy() || store?.let { it.begun && !it.done && model.stageToolId in it.views.values } == true

    /**
     * The walk at its end with its view still on the stage (or with no view): the continue command gets the next lesson or the done line, so the
     * hand-off waits for its answer.
     */
    private fun storeEnded() = store?.takeIf { it.done && if (it.views.isEmpty()) model.stageToolId == it.endStage else model.stageToolId in it.views.values }

    /** A speech or a hand-off paused the walk: the continue command goes on with it. */
    private fun storePaused() = store?.let { it.paused && !it.done } == true

    /** The walk begins: segment 1, whose first sentence [say] sends on the hand-off or as a host text. */
    private fun beginStore(say: (String) -> Unit) {
        val walk = store ?: return
        lessonWork = null
        walk.begun = true
        narrator.stop(WalkStop.ANSWER)
        sceneWaits = null
        syncSceneItem()
        segment(walk, walk.start, say)
    }

    /** The agent of the phone makes the lesson of [messageId]: the voice says [line] now, and the work card shows until the message completes. */
    fun lessonMaking(messageId: String, line: String) {
        lessonWork = messageId
        val delegation = handOffs.entries.firstOrNull { it.value == messageId }?.key
        if (delegation != null) session.commentary(delegation, spoken(LiveProtocol.MARK, line))
        else if (messageId in typed) session.thinking(spoken(LiveProtocol.MARK, line))
    }

    /** The follow answer [messageId] of a taken lesson has no lesson: the voice says [line]. The answer of a hand-off is said by [report]. */
    fun lessonLost(messageId: String, line: String) {
        if (follows.remove(messageId) != null) session.thinking(spoken(LiveProtocol.MARK, line))
    }

    /** The last shown item of [walk] when the voice told it, else 0: the person passed it, or the voice cannot say it. */
    private fun told(walk: StoreWalk) = walk.shown.takeIf { it > 0 && it != walk.skipped && session.sayable(walk.item(it).sentence) } ?: 0

    /**
     * The narrator tells the items from [from] to the end of their segment ([StoreWalk.segmentEnd]): the item that waits or asks, or the last
     * item. The steps of the narrator are the item numbers, so each fire shows the view of its item ([showStore]).
     */
    private fun segment(walk: StoreWalk, from: Int, say: (String) -> Unit) {
        if (from > walk.items.size) return finishStore(walk)
        walk.paused = false; walk.segment = from; walk.at = from
        val end = walk.segmentEnd(from)
        // A sentence that the voice cannot say (an English card for the Russian voice) would end the walk: its item shows with no sentence.
        // The narrator reads each sentence when its item is due, so a retell batch that came during the segment is said from its own item on.
        val narration = SceneNarration(true, object : AbstractMap<Int, String>() {
            override fun get(key: Int): String? = if (key !in 1..end) null else walk.item(key).sentence.takeIf(session::sayable)
            override val entries: Set<Map.Entry<Int, String>>
                get() = (1..end).mapNotNullTo(LinkedHashSet()) { k -> get(k)?.let { java.util.AbstractMap.SimpleImmutableEntry(k, it) } }
        }, null)
        val first = narrator.rest(walk.key, (1..end).map(Int::toString), narration, from - 1)
            ?: return Unit.also { android.util.Log.w("AlphyStore", "the walk has no sayable sentence at $from") }
        say(spoken(LiveProtocol.MARK, first))
    }

    /** The item [index] of [walk] is told now: the stage shows the view of its step, and a step with an action presses it. Always true. */
    private suspend fun showStore(walk: StoreWalk, index: Int): Boolean {
        model.storeStep(walk, index, told(walk))
        walk.shown = index; walk.at = index
        walk.note { record -> record.copy(steps = (walk.start..index).count { walk.item(it).step != null }) }
        // A5: the view of the step, or the first view of a subject that starts here (its title and picture change with the subject).
        val view = walk.viewAt(index) ?: return true
        val toolId = walk.views[view] ?: try {
            model.openStoreView(walk.pack, view, walk.language, walk.conversationId) { store === walk }.id.also { walk.views[view] = it }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            android.util.Log.w("AlphyStore", "$view: view ${(failure as? com.alpha.assistant.store.StoreFailure)?.kind ?: failure.javaClass.simpleName}")
            return true
        }
        if (store !== walk) return true
        if (view !in walk.record.views) walk.note { it.copy(views = it.views + view) }
        stageToolId = toolId
        val show = walk.item(index).step?.show ?: return true
        val action = show.action ?: return true
        val control = withTimeoutOrNull(STEP_PRESS_MS) {
            var found: ShownControl? = null
            while (found == null) {
                found = model.tools.tools.find { it.id == toolId }?.let { ShownScreen.of(it) }?.controls?.find { it.actionId == action }
                if (found == null) delay(RETRY_MS)
            }
            found
        }
        if (control == null) android.util.Log.w("AlphyStore", "${show.view}: no control $action") else press(toolId, control, "narrator")
        return true
    }

    /** The last sentence of a segment ended (A6): its step waits for its state field, asks its question, or the walk ends. */
    private fun segmentEnded(walk: StoreWalk) {
        val k = walk.shown.takeIf { it == walk.segmentEnd(walk.segment) && walk.ended != walk.segment } ?: return
        walk.ended = walk.segment
        val field = walk.waits(k)
        val ask = walk.item(k).step?.ask
        when {
            field != null -> walk.hold = model.viewModelScope.launch {
                val toolId = walk.item(k).step?.show?.view?.let(walk.views::get)
                val met = withTimeoutOrNull(WAIT_MS) { while (!waitMet(toolId, field)) delay(WAIT_POLL_MS); true } == true
                if (store !== walk) return@launch
                walk.hold = null
                walk.note { it.copy(waits = it.waits + "$k:${if (met) "state" else "timeout"}") }
                segment(walk, k + 1) { session.thinking(it) }
            }
            ask != null -> {
                walk.asking = k
                storeAskTurn = personTurn
                session.thinking(spoken(LiveProtocol.MARK, ask.text))
                // A bet with no answer goes on by itself: a small child can stay silent.
                if (walk.made != null) walk.hold = model.viewModelScope.launch {
                    delay(BET_WAIT_MS)
                    while (session.speaksNow || session.userSpeaking) delay(WAIT_POLL_MS)
                    if (store !== walk || walk.asking != k) return@launch
                    walk.asking = null; walk.hold = null
                    betAnswered(walk, k, "") { session.thinking(it) }
                }
            }
            else -> segment(walk, k + 1) { session.thinking(it) }
        }
    }

    /**
     * The press of the last item of a segment can end after the reply of its sentence (a view that loads): the segment ends when its walk
     * ends at its last step and the voice is silent. Else the reply end of that sentence ends it ([outputEnded]).
     */
    private fun storeWalkEnded() {
        val walk = store?.takeIf { narrator.scene == it.key && !it.paused && !it.done } ?: return
        if (WalkLog.last?.end == WalkStop.LAST && !session.speaksNow) segmentEnded(walk)
    }

    /** The state field [field] of the app [toolId] is true (A6). A test sets [waitProbe] for a stage with no scene. */
    private fun waitMet(toolId: String?, field: String): Boolean = waitProbe?.invoke(toolId, field)
        ?: (toolId?.let { id -> model.tools.tools.find { it.id == id } }?.let { runCatching { JSONObject(it.state).optBoolean(field) }.getOrNull() } == true)

    /** A6: a voice-only answer to the question of the walk: the record keeps it, with no grade, and the walk goes on. */
    private fun storeAnswered() {
        val walk = store ?: return
        val k = walk.asking ?: return
        val turn = personTurn?.takeIf { it !== storeAskTurn && it.words.isNotBlank() && !it.handOff } ?: return
        walk.asking = null
        walk.note { it.copy(answers = it.answers + turn.words.toString().trim()) }
        betAnswered(walk, k, turn.words.toString()) { session.thinking(it) }
    }

    /**
     * The walk goes on after the question of the item [k]. For the bet of a made lesson, the reply of the option that [words] name comes first, and
     * for words that name no option the reply of the right one.
     */
    private fun betAnswered(walk: StoreWalk, k: Int, words: String, say: (String) -> Unit) {
        walk.hold?.cancel(); walk.hold = null
        val reply = walk.made?.bet?.let { (it.chosen(words) ?: it.right).reply }
        segment(walk, k + 1) { next -> say(if (reply == null) next else spoken(LiveProtocol.MARK, reply + " " + next.removePrefix(LiveProtocol.MARK))) }
    }

    /** The item of the store walk that is told now, and the count of its items, for the step controls. Null with no walk that runs. */
    val storeStep: Pair<Int, Int>? get() = store?.takeIf { it.begun && !it.done }?.let { it.at to it.items.size }

    /** A press of a step control: the present sentence stops, and the walk tells the item [by] steps away. After the last item the walk ends. */
    fun moveStore(by: Int) {
        val walk = store?.takeIf { it.begun && !it.done } ?: return
        // The stop of the reply ends the segment of the narrator. The pause keeps that end from starting the next segment.
        walk.paused = true
        session.dropReply()
        moveStoreTo(walk, walk.at + by) { session.thinking(it) }
    }

    /** The walk goes on at the item [target], at its first item at the least. A question, a wait, and a stop of the walk end here. */
    private fun moveStoreTo(walk: StoreWalk, target: Int, say: (String) -> Unit) {
        narrator.stop(WalkStop.COMMAND)
        walk.hold?.cancel(); walk.hold = null
        walk.asking = null; walk.pendingWait = null; walk.ended = 0
        stoppedWalk = null
        val from = maxOf(walk.start, target)
        // A passed item was not told.
        if (from > walk.at) walk.skipped = walk.shown else walk.shown = from - 1
        segment(walk, from, say)
    }

    /** A6: the answer to the question of the walk came with the hand-off [id]: the record keeps it, and the walk goes on. True when it took it. */
    private fun storeAnswer(id: String, words: String): Boolean {
        val walk = store ?: return false
        val k = walk.asking ?: return false
        walk.asking = null
        walk.note { it.copy(answers = it.answers + words.trim()) }
        betAnswered(walk, k, words) { session.commentary(id, it) }
        return true
    }

    /**
     * A speech, a hand-off, or a stop of the reply pauses the walk that tells or waits (A8): the continue command goes on at the shown item, or
     * after the item of a stopped wait. A question that waits for its answer does not pause.
     */
    private fun pauseStore() {
        val walk = store?.takeIf { it.begun && !it.done && !it.paused && it.asking == null } ?: return
        val hold = walk.hold
        if (hold != null) {
            hold.cancel(); walk.hold = null
            walk.pendingWait = walk.shown
            walk.resumeAt = walk.shown + 1
        } else if (narrator.scene == walk.key && (narrator.walking || narrator.saysLast)) walk.resumeAt = maxOf(walk.start, walk.shown)
        else return
        walk.paused = true
        android.util.Log.i("AlphyStore", "walk paused at ${walk.shown}, resume at ${walk.resumeAt}, wait ${walk.pendingWait}")
    }

    /** The continue command goes on with a paused walk at the same item (A8): the voice says its sentence. True when it took the turn. */
    private fun storeContinue(turn: PersonTurn, handOff: String?, words: String): Boolean {
        val command = turn.pieces.lastOrNull()?.let(inputAnswers::get)?.answers?.find { it.name == LiveProtocol.USER_COMMAND }
        if (command == null || command.choice !in setOf("continue", "next", "back", "repeat") || command.confidence < COMMAND_MIN) return false
        if (command.choice == "back" || command.choice == "repeat") {
            // A command that names another step, and a walk that ended, keep the present path.
            val walk = store?.takeIf { it.paused && !it.done } ?: return false
            turn.command = true
            val say = answer(turn, handOff, words)
            moveStoreTo(walk, if (command.choice == "back") walk.at - 1 else walk.at) { say(it, it.removePrefix(LiveProtocol.MARK)) }
            return true
        }
        // After the end of the walk, with its view still on the stage, the command starts the next lesson of the course. With no next lesson, the
        // voice says so with no routing call.
        storeEnded()?.let { walk ->
            turn.command = true
            walk.offered?.let { passed = null; return take(turn, Offer(listOf(it), it.sentence), it, handOff, words) }
            StoreWalk.doneLine(walk.language).let { answer(turn, handOff, words)(spoken(LiveProtocol.MARK, it), it) }
            return true
        }
        val walk = store?.takeIf { it.paused && !it.done } ?: return false
        turn.command = true
        walk.pendingWait?.let { k -> walk.pendingWait = null; walk.note { it.copy(waits = it.waits + "$k:${command.choice}") } }
        val say = answer(turn, handOff, words)
        // next goes on after the shown item, and continue at the item of the pause (the same step after a question).
        if (command.choice == "next" && walk.resumeAt <= walk.shown) walk.skipped = walk.shown
        val from = if (command.choice == "next") maxOf(walk.resumeAt, walk.shown + 1) else walk.resumeAt
        segment(walk, from) { say(it, it.removePrefix(LiveProtocol.MARK)) }
        return true
    }

    /**
     * The stopped store walk goes on after «Продолжай» (Alpha 55 for a store walk): the cut sentence sounds again, so a cut item goes on with the
     * item after it, or with its question or wait at the end of its segment.
     */
    private fun resumeStore(walk: StoreWalk, cut: List<String>) {
        val k = walk.resumeAt
        walk.paused = false
        val said = SileroText.sentences(walk.item(k).sentence, words = false).any { it in cut }
        when {
            !said -> segment(walk, k) { session.thinking(it) }
            k == walk.segmentEnd(walk.segment) -> segmentEnded(walk)
            else -> segment(walk, k + 1) { session.thinking(it) }
        }
    }

    /**
     * The walk ended (A7): the voice says the done line, and the links of its told subjects are the options of its next step. With no linked
     * subject in the pack there is no offer, so no model idea opens a screen that the store did not give. A lesson of a course offers the next
     * lesson, with no decision call that could drop it, and the last lesson ends the course.
     */
    private fun finishStore(walk: StoreWalk) {
        walk.done = true
        walk.endStage = model.stageToolId
        syncSceneItem()
        val lesson = walk.series?.lesson
        val links = if (lesson != null) emptyList() else walk.linkOptions()
        val next = walk.nextLesson().takeIf { lesson != null || links.isEmpty() && !refusedTurn && pause == 0 }
        val line = if (lesson != null && next == null) StoreWalk.courseDoneLine(walk.series.course.title, walk.language)
            else listOfNotNull(StoreWalk.doneLine(walk.language), next?.sentence).joinToString(" ")
        session.thinking(spoken(LiveProtocol.MARK, line))
        model.endAnswerWith(walk.messageId, line)
        // A lesson of the trail gets its star, and the trail shows again with no offer (knowledge map plan, R12).
        val trail = model.storeDone(walk, told(walk))
        // The offer of the walk is its own: a question in the middle of the walk replaced the offer of its message, and no idea call is read.
        dropDue()
        lastHadOffer = false
        if (next != null) { walk.offered = next; offered(listOf(next), next.sentence); return }
        val consent = storeOfferConsent?.takeIf(model::hasVoiceConsent)
        if (!trail && consent != null && links.isNotEmpty() && !refusedTurn && pause == 0) due = Due(walk.messageId, walk.record.question, consent,
            kotlinx.coroutines.CompletableDeferred(emptyList())).also { it.visible = true; it.links = links }
        sendDue()
    }

    /** Sends the mini-app progress and the result of each tracked message once (spec 5.5.5 to 5.5.8, 5.7.2), and puts the app of each complete one on the stage. */
    private fun report() {
        val planReady = string(R.string.agent_plan_ready)
        for ((delegation, id) in handOffs) {
            val message = changed(id) ?: continue
            // O3: the answer of a screen was said at its start, and each other answer goes out in this pass. A failure drops the offer. A screen
            // is visible after its scene came (below), so the walk of a new stepped scene holds the decision call (D2).
            if (message.status == "complete") { if (id !in screens) answerVisible(id, answerSaidNow = true) }
            else if (message.status !in unfinishedStatuses && due?.messageId == id) dropDue()
            // The person needs a full silence time to see the screen, and a screen that the voice announced at its start sends no text.
            if (message.status == "complete") message.toolId?.let { open(it, message.toolRevision); stageToolId = it; session.countSilence() }
            // An answer with no screen of its own keeps the shown scene (the owner's decision of 2026-12-04, "keep shown", Alpha 52, K1). A
            // generated picture is a new view: it takes the old scene off, so the picture stands in its place and not above it (the owner's
            // phone, 2026-12-02). A later completed hand-off takes a waiting plan card off the stage, and the hand-off of the plan keeps it.
            if (message.status == "complete" && message.toolId == null && message.attachments.any { it.mime == GeneratedImage.ATTACHMENT }) stageToolId = null
            if (message.status == "complete" && message.text != planReady) planLeaves()
            // A5: the answer of the Content Store is told by its walk: the first stored sentence goes on the hand-off.
            if (message.status == "complete" && store?.takeIf { it.messageId == id && !it.begun } != null) {
                beginStore { session.commentary(delegation, it) }
                continue
            }
            val full = message.status !in unfinishedStatuses && fulls.remove(id)
            // The voice said the answer of a screen at its start. A stop or a failure still goes on to the failure text.
            if (id in screens) {
                if (message.status == "generating") continue
                screens -= id
                // A new scene of this screen can walk its steps or say its narration line (plan "one scene", decision 14).
                if (message.status == "complete") {
                    message.toolId?.takeIf { message.toolRevision == 1 }?.let(::sceneCame)
                    answerVisible(id, answerSaidNow = false)
                    continue
                }
            }
            // The words of a change never come before its screen. A stop or a failure still goes on to the failure text.
            if (id in changes) {
                if (message.status == "generating") continue
                changes -= id
                val before = changedFrom.remove(id).orEmpty()
                if (message.status == "complete") {
                    session.commentary(delegation, if (message.text in ALREADY_SHOWN.values) message.text else spoken(LiveProtocol.MARK, message.text))
                    // C4, W7: a change that gives new steps or narration lines walks the scene from step 1, once the list of tools holds its revision.
                    message.toolId?.let { changeWalk = Triple(it, message.toolRevision ?: 0, before); changeWalks() }
                    continue
                }
            }
            // The chat agent sets the plan in the same main-thread pass as this notice, so the plan is the one of this hand-off.
            if (message.status == "complete" && message.text == planReady) {
                planHandOff = model.agent.plan?.let { delegation to it.id }
                continue
            }
            session.commentary(delegation, when {
                message.status == "generating" -> MINI_APP_STARTED
                full && message.status == "error" -> fullFailed(message.errorCode)
                message.status != "complete" -> FAILED + message.error.take(MAX - FAILED.length)
                message.refinementChoices.isNotEmpty() -> onScreen(null, refinement = true)
                message.text == PRESS_MISSING || message.text == PRESS_FAILED -> message.text
                else -> spoken(LiveProtocol.MARK, message.text)
            })
        }
        // A follow screen shows its scene with no words. When the voice only promised an answer, the scene speaks as a new scene (C5).
        for ((id, answered) in follows.entries.toList()) {
            // A lesson of a course can have no view: its message is then complete again before the flow shows its generating status.
            val walks = store?.takeIf { it.messageId == id && !it.begun } != null
            val message = (if (walks) message(id) else changed(id))?.takeIf { it.status == "complete" && (it.toolId != null || walks) } ?: continue
            follows -= id
            message.toolId?.let { stageToolId = it }
            session.countSilence()
            // A7: a taken offer of a link tells its subject by the walk.
            if (walks) { beginStore { session.thinking(it) }; answerVisible(id, answerSaidNow = false); continue }
            if (!answered && message.toolRevision == 1) sceneCame(checkNotNull(message.toolId))
            answerVisible(id, answerSaidNow = false)
        }
        for ((id, text) in typed) {
            val message = changed(id)?.takeIf { it.status == "complete" } ?: continue
            message.toolId?.let { stageToolId = it }
            if (store?.takeIf { it.messageId == id && !it.begun } != null) { beginStore { session.thinking(it) }; continue }
            // A typed plan has no hand-off, so GPT-Live neither reads nor approves it.
            if (message.text == planReady) planHandOff = null
            if (message.provenance == com.alpha.assistant.data.MessageProvenance.MEMORY_DERIVED) continue
            // The typed words go before the mark, so the voice says only the reply (Task 15 probed this form).
            session.thinking(spoken("Пользователь написал: ${LiveProtocol.spoken(text, TYPED_MAX)} ${LiveProtocol.MARK}", message.text))
        }
        reportPlan()
        sendDue()
    }

    /** Sends each state of the hand-off plan once, and keeps voice approval on its spoken REVIEW revision (spec 5.5.8, 5.5.10). */
    private fun reportPlan() {
        val (delegation, planId) = planHandOff ?: return
        val plan = model.agent.plan?.takeIf { it.id == planId }
        // Any other revision or phase closes the voice approval of the spoken one (rules 6 and 8).
        if (plan != approval?.plan) approval = null
        if (plan == null || !planStates.add(Triple(plan.id, plan.revision, plan.phase))) return
        val voiceProposal = plan.takeIf { it.phase == AgentPhase.REVIEW && voiceApproval && model.agent.correction == null }?.let(::proposal)
        val text = when (plan.phase) {
            AgentPhase.REVIEW -> voiceProposal ?: onScreen(plan.phase)
            in SCREEN_PHASES -> onScreen(plan.phase)
            AgentPhase.COMPLETED -> string(plan.completionMessage)
            // Errors can contain a private device result. Keep the details on the plan card.
            AgentPhase.FAILED -> string(if (plan.lastOutcome == "unknownOutcome") R.string.agent_step_unknown else R.string.res_action_failure)
            AgentPhase.STOPPED -> string(R.string.res_action_stop)
            else -> return
        }
        val event = session.commentary(delegation, text)
        if (voiceProposal != null) approval = Approval(plan, event)
    }

    /** The full step list of the plan card (rule 2, ruling R16), or null when it does not fit in one append. */
    private fun proposal(plan: AgentPlan): String? {
        // The voice provider has the spoken instruction, never permission to read back private device data.
        if (plan.steps.any { it.command.function == "memory.read" || it.command.function == "memory.write" &&
                it.command.args().has("match") || it.command.function.startsWith("calendar.") &&
                it.command.function !in setOf("calendar.open", "calendar.createOwned") }) return null
        // A step holds its own commas, so «; » separates the steps. The list is not cut here.
        val list = LiveProtocol.spoken(plan.steps.joinToString("; ", transform = ::spokenStep), Int.MAX_VALUE)
        // A shorter list would let a «да» run steps that the user did not hear, so only a tap can approve it (review I1).
        return string(R.string.res_action_propose, list).takeIf { it.length <= MAX }
    }

    /** One step as the plan card shows it: the label, the «before» and «after» texts, and the non-reversible note. */
    private fun spokenStep(step: AgentStep): String {
        val target = step.target ?: return ""
        val parts = listOfNotNull(target.label,
            target.before.takeIf { it.isNotEmpty() }?.let { string(R.string.agent_before, it) },
            target.after.takeIf { it.isNotEmpty() }?.let { string(R.string.agent_after, it) },
            string(R.string.agent_non_reversible).takeIf { step.irreversible })
        return parts.joinToString(", ") { it.trimEnd('.') }
    }

    /** The reason group of a failed full generation, by the code that its message keeps, and the hint (ruling FX-5). */
    private fun fullFailed(code: String) = when {
        code in NO_ANSWER_CODES || code.startsWith("http_") -> FULL_NO_ANSWER
        code in TOO_BIG_CODES -> FULL_TOO_BIG
        else -> FULL_NOT_BUILT
    } + FULL_HINT

    /** The message when it enters `generating` or ends, once for each run. A deleted message ends without a result. */
    private fun changed(id: String): Message? {
        val message = message(id)
        if (message == null || message.status !in unfinishedStatuses) return message.takeIf { done.add(id) }
        // A refinement choice or a retry runs the same message again, and its new result goes to the same delegation (ruling R14).
        if (done.remove(id)) progressed -= id
        return message.takeIf { it.status == "generating" && progressed.add(id) }
    }

    private fun message(id: String) = model.snapshot.conversations.firstNotNullOfOrNull { c -> c.messages.find { it.id == id } }

    /** [prefix] and the speakable [reply] within the limit of one append (spec 5.5.5). */
    private fun spoken(prefix: String, reply: String) = prefix + LiveProtocol.spoken(reply, (if (session is PhoneVoiceEngine) PHONE_MAX else MAX) - prefix.length)

    private fun onScreen(phase: AgentPhase?, refinement: Boolean = false) = onScreenLine(model.getApplication(), phase, refinement)

    private fun string(id: Int, vararg args: Any): String =
        model.getApplication<Application>().let { if (args.isEmpty()) it.getString(id) else it.getString(id, *args) }

    internal companion object {
        const val MAX = 1200
        /**
         * C1: the limit of the engine on the phone, which has no limit of GPT-Live: the steps of a small child (up to 1,500 characters) after a
         * direct answer, so nothing that the rules of telling permit is cut.
         */
        const val PHONE_MAX = 2_400
        /** The typed text of a thinking append. The rest of the limit is for the reply. */
        const val TYPED_MAX = 400
        // Each host line holds no text of Alphy, so it goes with no mark (plan of 2026-11-22, decisions 7 and 8).
        const val NOT_HEARD = "Не удалось расслышать. Повтори, пожалуйста."
        const val BUSY = "Подожди немного: предыдущий ответ ещё готовится."
        const val MINI_APP_STARTED = "Готовлю приложение."
        /** A spoken press named no single control of the shown screen, so nothing ran. */
        const val PRESS_MISSING = "На экране нет такой кнопки."
        /** A spoken press named a control, but no stage ran its tap, so nothing changed. */
        const val PRESS_FAILED = "Нажать не получилось."
        /** The change call found that the screen already shows the request (stage 7b, R2), by the language of the screen. */
        val ALREADY_SHOWN = mapOf("ru" to "На экране это уже есть.", "en" to "This is already on the screen.")
        /** Russian for a Russian screen, else English: the host lines have no other language. */
        fun alreadyShown(language: String?) = ALREADY_SHOWN.getValue(if (language?.substringBefore('-') == "ru") "ru" else "en")
        /** The time for the stage to run or refuse a press. A loaded phone can need some frames, and the voice waits only on a failure. */
        const val PRESS_WAIT_MS = 2_000L
        /** The longest wait of a spoken press of a task for the commit of its state in the list of tools (stage B, B4). */
        const val FEEDBACK_WAIT_MS = 1_500L
        /** The longest time of a step press that waits for the ready stage, and the time between two tries (stage 7, fix list 2, H2). */
        const val STEP_PRESS_MS = 4_000L
        const val RETRY_MS = 100L
        /** A6: the longest wait of a step for its state field, and the time between two reads of it. */
        const val WAIT_MS = 60_000L
        const val WAIT_POLL_MS = 200L
        /** The wait for the answer to the bet of a made lesson, from the start of its question. */
        const val BET_WAIT_MS = 25_000L
        /** A test seam of A6: whether the state field of an app is true, for a stage that runs no scene. Null reads the state of the app. */
        @androidx.annotation.VisibleForTesting @Volatile var waitProbe: ((String?, String) -> Boolean)? = null
        /** An own press names the next change of its control within this time (decision 10). */
        const val EXPECT_MS = 5_000L
        /** Changes of one control by tap less than this apart are one action (decision 10). */
        const val TAP_MERGE_MS = 1_000L
        /** The full generation of a screen that the fast path did not give starts (ruling FX-4). */
        const val FULL_WAIT = "Готовлю экран другим способом."
        /** The reason groups of a failed full generation, each with [FULL_HINT] after it (ruling FX-5). */
        const val FULL_NO_ANSWER = "Экран не собран: сервис ИИ не ответил."
        const val FULL_TOO_BIG = "Экран не собран: это не помещается на один экран."
        const val FULL_NOT_BUILT = "Экран не собран: построить его не получилось."
        const val FULL_HINT = " Скажи всё одной фразой."
        /** The failure codes of a provider that did not answer. An http_<status> code is a provider that refused the call. */
        val NO_ANSWER_CODES = setOf("provider", "auth", "quota", "rate_limit", "unavailable", "network", "empty_response", "incomplete",
            "pre_headers_io", "pre_headers_timeout", "stream_io", "stream_timeout", "stream_invalid", "widget_generation")
        /** The failure codes of a request or a reply that does not fit a limit. */
        val TOO_BIG_CODES = setOf("widget_size", "widget_response_size", "response_size", "response_length", "tool_limit")
        /** The thresholds of the classifier rules K3 to K6 (plan "one scene"). */
        const val COMMAND_MIN = LiveProtocol.COMMAND_MIN
        /** E2: the least confidence of the answer photos that starts the photo search before the routing reply. */
        const val PHOTOS_MIN = 0.75
        /**
         * F3: an answer to a hint of more words than this goes to the routing step (Implementation choice: «а зачем ей столько глаз?» and
         * «давай посмотрим поближе» still take the hint).
         */
        const val ACCEPT_WORDS = 6
        /**
         * The least confidence of accept (fix list 3) and, since Alpha 46, of refuse of the offer question while a hint waits. In the paid
         * checks of Alpha 46 (108 answers to hints of 12 subjects, 36 with this text), no other phrase and no refusal got accept at 0.5 or
         * more, and no follow and no other phrase got refuse at all. With this text, 3 taken follows came at 0.52 to 0.53, and refuse at 0.5
         * recorded the same 10 of 12 refusals as at 0.6: the lower limit is shown as harmless, not as a gain.
         */
        const val ACCEPT_MIN = 0.5
        /** I2: a taken option with no ready view waits this long for its hand-off before it sends its request with no hand-off. */
        const val TAKE_WAIT_MS = 2_000L
        /** D3: the answers with no offer after two refused or passed offers in a row. */
        const val PAUSE_TURNS = 3
        /** O3: the longest wait of an offer for the voice to start the answer of its pass. */
        const val OFFER_SPEECH_WAIT_MS = 4_000L
        /** The step of the check whether the voice still says the answer, while the idea call runs. */
        const val SPEECH_POLL_MS = 100L
        const val GO_TO_STEP_MIN = 0.6
        const val QUESTION_MIN = 0.8
        const val WALK_MIN = 0.5
        const val FREE_MIN = 0.6
        /** K3: the end of a phrase with no hand-off, and the wait for the answer of the newest piece at a hand-off. */
        const val PHRASE_END_MS = 1_000L
        /** V2: the latest start of the follow call after the voice began its reply. */
        const val FOLLOW_START_MS = 2_500L
        const val HAND_OFF_WAIT_MS = 300L
        val COMMANDS = setOf("next", "continue", "back", "repeat", "go_to")
        /** The answer of «back» at the first step (K3). */
        const val FIRST_STEP = "Это первый шаг."
        /** The longest subject of the work card (decision 21). */
        const val WORK_SUBJECT_MAX = 48
        /** K6: the one switch of the move by a free answer. */
        @Volatile var FREE_ANSWER_MOVES = true
        /** K8: a failed start with triggers keeps the classifier off for the rest of the app run. */
        @Volatile var classifierOffForApp = false
        private const val SENTENCE_ENDS = ".!?…"
        const val FAILED = "Не получилось: "
        /** The plan card needs a tap or a system dialog in these phases (rule 9). */
        val SCREEN_PHASES =
            setOf(AgentPhase.NEEDS_PERMISSION, AgentPhase.NEEDS_SELECTION, AgentPhase.UNAVAILABLE, AgentPhase.WAITING_FOR_CAMERA)

        /**
         * The line of a card that waits for a tap, with the label of its button (plan of 2026-11-22, decision 8): a refinement choice,
         * or the plan card in [phase]. Only REVIEW names the execute button. Each other phase, and no plan, names no button.
         */
        fun onScreenLine(context: Context, phase: AgentPhase?, refinement: Boolean = false): String {
            fun press(label: Int) = context.getString(R.string.res_action_button, context.getString(label))
            return when {
                refinement -> context.getString(R.string.res_action_change)
                phase == AgentPhase.NEEDS_PERMISSION -> press(R.string.agent_permission_allow)
                phase == AgentPhase.WAITING_FOR_CAMERA -> press(R.string.agent_continue_camera)
                phase == AgentPhase.NEEDS_SELECTION -> context.getString(R.string.res_action_choose)
                phase == AgentPhase.REVIEW -> context.getString(R.string.res_action_review, context.getString(R.string.agent_execute))
                else -> context.getString(R.string.res_action_details)
            }
        }
    }
}
