package com.alpha.assistant.ui

import android.Manifest
import android.app.KeyguardManager
import android.content.*
import android.content.pm.PackageManager
import android.os.PowerManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alpha.assistant.capabilities.appDetails
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.LiveVoice
import com.alpha.assistant.surfaces.AssistCapture
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LocalSpeechInput
import com.alpha.assistant.voice.SileroRun
import com.alpha.assistant.voice.sileroSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.alpha.assistant.voice.VoiceSession
import com.alpha.assistant.voice.ListenWay
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.testTag
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.LocalRun
import com.alpha.assistant.voice.silero
import com.alpha.assistant.voice.DecisionModel
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.PhoneVoice

@Composable fun VoiceVisibility(voice: VoiceSession) {
    val context = LocalContext.current
    val owner = context as? ComponentActivity
    val locked = stringResource(R.string.voice_screen_locked)
    DisposableEffect(owner, voice) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) voice.stop()
            if (event == Lifecycle.Event.ON_RESUME) voice.clearGrantedPermission()
        }
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) { voice.stop(locked) }
        }
        owner?.lifecycle?.addObserver(observer)
        context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
        onDispose { owner?.lifecycle?.removeObserver(observer); context.unregisterReceiver(receiver); voice.stop() }
    }
}

@Composable internal fun rememberVoiceStart(
    model: ShellViewModel,
    destination: ComposerState? = null,
    assistantInvocation: String? = null,
    displayedCapture: AssistCapture? = null,
): () -> Unit {
    val visibleCapture by rememberUpdatedState(displayedCapture)
    return rememberMicrophoneStart(model, listOf(destination, assistantInvocation), { model.composerContextKey(destination) },
        start = { model.startComposerVoice(destination, assistantInvocation, visibleCapture) },
        denied = { model.denyVoicePermission(destination) })
}

/** The voice mode start (spec 5.1.5, 5.11.2). A refusal shows [MicrophonePermissionGuidance] of the chat composer. */
@Composable internal fun rememberLiveVoiceStart(
    model: ShellViewModel,
    assistantInvocation: String? = null,
    capture: AssistCapture? = null,
    firstSpeech: Boolean = false,
): () -> Unit {
    val current by rememberUpdatedState(capture)
    val owner = androidx.activity.compose.LocalActivity.current?.javaClass
    // The voice mode does not use the draft, so any draft keeps a pending start.
    return rememberMicrophoneStart(model, listOf(assistantInvocation, firstSpeech), { "" },
        start = { model.startLiveVoice(assistantInvocation, current, firstSpeech, owner = owner) },
        denied = { model.denyVoicePermission(null, voiceMode = true) })
}

/**
 * Asks for the microphone, then runs [start] when Alphy is resumed on an interactive, unlocked screen. A start or a refusal applies
 * only while [origin] gives the same non-null value as at the tap. [keys] reset a pending start.
 */
@Composable private fun rememberMicrophoneStart(model: ShellViewModel, keys: List<Any?>, origin: () -> String?,
    start: () -> Unit, denied: () -> Unit): () -> Unit {
    val context = LocalContext.current
    val owner = androidx.activity.compose.LocalActivity.current as? ComponentActivity
    var tapped by remember(keys) { mutableStateOf<String?>(null) }
    var pending by remember(keys) { mutableStateOf(false) }
    val currentOrigin by rememberUpdatedState(origin)
    val currentStart by rememberUpdatedState(start)
    val currentDenied by rememberUpdatedState(denied)
    fun startIfVisible() {
        val power = context.getSystemService(PowerManager::class.java)
        val keyguard = context.getSystemService(KeyguardManager::class.java)
        if (pending && power.isInteractive && !keyguard.isDeviceLocked && owner?.lifecycle?.currentState?.isAtLeast(Lifecycle.State.RESUMED) == true) {
            pending = false
            if (tapped != null && tapped == currentOrigin()) currentStart()
        }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { allowed ->
        if (allowed) { pending = true; startIfVisible() }
        else {
            pending = false
            if (tapped != null && tapped == currentOrigin()) currentDenied()
        }
    }
    DisposableEffect(owner, model, keys) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) startIfVisible() }
        owner?.lifecycle?.addObserver(observer)
        onDispose { pending = false; tapped = null; owner?.lifecycle?.removeObserver(observer) }
    }
    return {
        tapped = currentOrigin()
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            pending = true
            startIfVisible()
        } else if (tapped != null) {
            model.expectAlphyScreen()
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}

@Composable internal fun MicrophonePermissionGuidance(voice: VoiceSession, retry: () -> Unit) {
    val context = LocalContext.current
    Text(stringResource(R.string.voice_mic_permission), style = MaterialTheme.typography.bodySmall)
    val activity = androidx.activity.compose.LocalActivity.current
    val canPrompt = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED ||
        activity?.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) == true
    FlowRow {
        if (canPrompt) TextButton(onClick = retry) { Text(stringResource(R.string.voice_mic_allow)) }
        TextButton(onClick = {
            runCatching { context.startActivity(appDetails(context)) }
                .onFailure { voice.permissionDenied() }
        }) { Text(stringResource(R.string.voice_android_settings)) }
    }
}

@Composable internal fun InlineVoiceRecorder(model: ShellViewModel) {
    val voice = model.voice
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    val recording = voice.phase == "listening"
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (voice.partial.isNotBlank()) Text(voice.partial, Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
            maxLines = 3, style = MaterialTheme.typography.bodyLarge)
        val levelLabel = stringResource(R.string.voice_level)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundAction(Glyph.Close, stringResource(R.string.voice_cancel), { voice.stop() })
            if (!recording) {
                Text(stringResource(R.string.voice_transcribing), Modifier.weight(1f).then(PoliteLiveRegion),
                    color = color, style = MaterialTheme.typography.bodySmall)
                Resonance(Modifier.padding(end = 12.dp).size(28.dp), ResonanceState.Working)
            } else {
                Resonance(Modifier.size(30.dp).semantics {
                    contentDescription = levelLabel
                    progressBarRangeInfo = ProgressBarRangeInfo(voice.levels.lastOrNull() ?: 0f, 0f..1f)
                }, ResonanceState.Listening) { voice.levels.lastOrNull() ?: 0f }
                Text(stringResource(R.string.live_voice_mic_on), Modifier.weight(1f), color = color, style = AlphaStyle.small)
                RoundAction(Glyph.Stop, stringResource(R.string.voice_finish), voice::finishRecording)
                RoundAction(Glyph.Send, stringResource(R.string.voice_send), model::sendVoice, primary = true)
            }
        }
    }
}

/**
 * «Настройки» → «Голос» (the screen that the owner approved on 2026-12-03): «Голосовой режим», «Голос ассистента» with «Прослушать» for the
 * engine on the phone, «Кто слушает», «Когда слушать» with its switch and «Модель решений» for the engine on the phone, and the closed block
 * «Проверка» (with «Решения фраз» last for the engine on the phone). The next start of the voice mode takes each choice.
 */
@Composable
internal fun VoiceSettingsScreen(model: ShellViewModel) {
    val settings = model.voice.settings
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val phone = model.voiceEngineKind == VoiceEngineKind.PHONE
    val engines = mapOf(VoiceEngineKind.PHONE to stringResource(R.string.voice_engine_phone),
        VoiceEngineKind.GPT_LIVE to stringResource(R.string.voice_engine_gpt_live))
    SettingsChoice(R.string.voice_engine, engines.keys.toList(), model.voiceEngineKind, engines::getValue, model::chooseVoiceEngine)
    Text(voiceProcessing(model), style = AlphaStyle.small, color = MaterialTheme.colorScheme.onSurfaceVariant)
    // «Прослушать» keeps its last run here, so «Проверка» shows its timing lines.
    var sample by remember { mutableStateOf<SileroRun?>(null) }
    var playing by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var voice by remember(settings) { mutableStateOf(settings.liveVoice) }
    val female = stringResource(R.string.voice_mode_voice_female)
    val male = stringResource(R.string.voice_mode_voice_male)
    val sampleText = stringResource(R.string.voice_silero_sample_text)
    @Composable fun Voices() = SettingsChoice(R.string.voice_mode_voice, LiveVoice.entries, voice, { if (it.male) male else female }) {
        settings.liveVoice = it
        voice = it
    }
    @Composable fun Listen(modifier: Modifier) = AlphaButton(onClick = {
        playing = true; failed = false
        scope.launch {
            try {
                if (model.phoneVoiceInUse == PhoneVoice.ELEVENLABS) failed = !model.playElevenSample(sampleText)
                else sample = sileroSample(context, sampleText, voice.silero)
            }
            catch (stop: CancellationException) { throw stop }
            catch (_: Exception) { failed = true }
            finally { playing = false }
        }
    }, modifier, enabled = !playing, outlined = true) { Text(stringResource(R.string.voice_silero_listen)) }
    // Beside the button, a large font has no room for a whole word.
    if (LocalDensity.current.fontScale >= 1.3f) {
        Voices()
        if (phone) Listen(Modifier.fillMaxWidth())
    } else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.weight(1f)) { Voices() }
        if (phone) Listen(Modifier.padding(top = 32.dp))
    }
    if (phone && playing) Text(stringResource(R.string.voice_silero_playing), Modifier.then(PoliteLiveRegion))
    if (phone && failed) Text(stringResource(if (model.phoneVoiceInUse == PhoneVoice.ELEVENLABS) R.string.phone_voice_eleven_failed
        else R.string.voice_silero_failed), Modifier.then(PoliteLiveRegion))
    if (phone) PhoneVoiceChoice(model)
    ListenerChoice(model)
    if (phone) {
        var way by remember(settings) { mutableStateOf(settings.listenWay) }
        val ways = listOf(R.string.voice_listen_name, R.string.voice_listen_always).map { stringResource(it) }
        SettingsChoice(R.string.voice_listen_way, ListenWay.entries, way, { ways[it.ordinal] }) { settings.listenWay = it; way = it }
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(model.appListeningOn, role = Role.Switch) { model.chooseAppListening(it) },
            horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.voice_app_listening), Modifier.weight(1f))
            Switch(model.appListeningOn, onCheckedChange = null)
        }
        // GPT-Live has its own decisions on its server (the triggers of its session), so the row is only for the engine on the phone.
        DecisionModelChoice(model)
    }
    SettingsDisclosure(R.string.voice_check) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            RecognitionSample(model)
            if (phone) {
                Text(stringResource(R.string.voice_silero_sample), style = MaterialTheme.typography.titleSmall)
                val run = sample
                if (run == null) Text(stringResource(R.string.voice_silero_hint))
                else Column(Modifier.then(PoliteLiveRegion)) {
                    run.sentences.forEachIndexed { index, timing ->
                        Text(stringResource(R.string.voice_silero_result, index + 1, timing.firstSoundMs, timing.wholeMs, timing.audioMs))
                    }
                    Text(stringResource(R.string.voice_silero_load, run.loadMs))
                }
            }
            // A1, A9: the store is a check of the lessons from the Content Store, so its address and its last record stand in «Проверка».
            StoreAddressField(model)
            StoreBlock()
            WalkBlock()
            if (phone) DecisionsBlock(model)
        }
    }
}

/**
 * «Проба распознавания»: «Записать фразу» records one phrase to its end and shows the text and the measures. The models load at the
 * first press and stay until the block leaves the screen.
 */
@Composable
private fun RecognitionSample(model: ShellViewModel) {
    val context = LocalContext.current
    val voice = model.voice
    val scope = rememberCoroutineScope()
    val input = remember(voice) { LocalSpeechInput(context.applicationContext, voice.microphone) }
    DisposableEffect(input) { onDispose { input.cancel() } }
    var recording by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf<Pair<String, LocalRun>?>(null) }
    var failure by remember { mutableStateOf<Int?>(null) }
    val start = rememberMicrophoneStart(model, listOf(input), { "" }, denied = { model.denyVoicePermission(null) }, start = {
        recording = true; result = null; failure = null
        scope.launch {
            try {
                val text = input.capture(false, {}, {})
                val run = input.lastRun
                if (text == null || run == null) failure = R.string.voice_local_none else result = text to run
            }
            catch (stop: CancellationException) { throw stop }
            catch (_: Exception) { failure = R.string.voice_local_failed }
            finally { recording = false }
        }
    })
    Text(stringResource(R.string.voice_local_sample), style = MaterialTheme.typography.titleSmall)
    AlphaButton(onClick = start, enabled = !recording) { Text(stringResource(R.string.voice_local_record)) }
    if (recording) Text(stringResource(R.string.voice_local_recording), Modifier.then(PoliteLiveRegion))
    failure?.let { Text(stringResource(it), Modifier.then(PoliteLiveRegion)) }
    result?.let { (text, run) ->
        Column(Modifier.then(PoliteLiveRegion)) {
            Text(stringResource(R.string.voice_local_text, text))
            Text(stringResource(R.string.voice_local_end_to_text, run.endToTextMs))
            Text(stringResource(R.string.voice_local_pause, run.pauseMs))
            Text(stringResource(R.string.voice_local_decode, run.decodeMs))
            Text(stringResource(R.string.voice_local_audio, run.audioMs))
            Text(stringResource(R.string.voice_local_load, run.loadMs))
        }
    }
}

/** The short name of each source of the decisions: in the fallback line and in «Решения фраз». */
/** Describe only the services selected and usable for the next turn. */
@Composable internal fun voiceProcessing(model: ShellViewModel): String {
    if (model.accountProvider != AiProvider.OPENAI) return stringResource(R.string.res_voice_missing)
    if (model.voiceEngineKind == VoiceEngineKind.GPT_LIVE) return stringResource(R.string.res_voice_gpt)
    return listOfNotNull(
        stringResource(R.string.res_voice_phone),
        if (model.decisionModelInUse == DecisionModel.PHONE) null else stringResource(R.string.res_voice_decisions,
            stringResource(sourceNames.getValue(model.decisionModelInUse))),
        if (model.phoneVoiceInUse == PhoneVoice.ELEVENLABS) stringResource(R.string.res_voice_eleven) else null,
    ).joinToString(" ")
}

private val sourceNames = mapOf(DecisionModel.PHONE to R.string.decision_source_phone, DecisionModel.JEV to R.string.decision_source_jev,
    DecisionModel.OPENAI to R.string.decision_source_openai)

/**
 * «Звучание голоса»: ElevenLabs with a saved key, or Silero. «Голос ассистента» chooses the female or the male voice of both, and its
 * «Прослушать» plays the one in use. With no key the row shows Silero, which the voice mode then uses.
 */
@Composable
private fun PhoneVoiceChoice(model: ShellViewModel) {
    val keyed = model.elevenKey.saved == true
    val names = mapOf(PhoneVoice.ELEVENLABS to stringResource(if (keyed) R.string.phone_voice_eleven else R.string.phone_voice_eleven_missing),
        PhoneVoice.SILERO to stringResource(R.string.phone_voice_silero))
    MenuChoice(stringResource(R.string.phone_voice), names.keys.toList(), model.phoneVoiceInUse, names::getValue, enabled = true, tag = "phone-voice",
        supporting = stringResource(R.string.phone_voice_eleven_note).takeIf { model.phoneVoiceInUse == PhoneVoice.ELEVENLABS },
        usable = { it == PhoneVoice.SILERO || keyed }, select = model::choosePhoneVoice)
}

/**
 * «Кто понимает команды» (Alpha 53, plain words in Alpha 54): one drop-down row of «Телефон · без интернета», «Jev · облако», and
 * «OpenAI · облако». A value whose key is missing is disabled with its reason. A stored value that became unavailable shows the phone, which
 * the voice mode then uses, and the reason below the row.
 */
@Composable
private fun DecisionModelChoice(model: ShellViewModel) {
    val names = mapOf(DecisionModel.PHONE to stringResource(R.string.decision_model_phone), DecisionModel.JEV to stringResource(R.string.decision_model_jev),
        DecisionModel.OPENAI to stringResource(R.string.decision_model_openai))
    val missing = mapOf(DecisionModel.JEV to stringResource(R.string.decision_model_jev_missing),
        DecisionModel.OPENAI to stringResource(R.string.decision_model_openai_missing))
    val inUse = model.decisionModelInUse
    MenuChoice(stringResource(R.string.decision_model), DecisionModel.entries, inUse,
        { if (model.decisionModelUsable(it)) names.getValue(it) else missing.getValue(it) }, enabled = true, tag = "decision-model",
        supporting = stringResource(R.string.decision_model_fallback, stringResource(sourceNames.getValue(model.decisionModel))).takeIf { inUse != model.decisionModel },
        usable = model::decisionModelUsable, select = model::chooseDecisionModel)
}

/**
 * «Решения фраз» (Alpha 53, D4): the source that the voice mode uses (or takes at its next start), the median time of a phrase of that source
 * in this run of the app, and last, small and muted, the version of the local model (Alpha 54). The values are read when the block shows.
 */
@Composable
private fun DecisionsBlock(model: ShellViewModel) {
    Text(stringResource(R.string.decisions_check), style = MaterialTheme.typography.titleSmall)
    Column(Modifier.then(PoliteLiveRegion)) {
        Text(stringResource(R.string.decisions_check_source, stringResource(sourceNames.getValue(model.decisions.inUse ?: model.decisionModelInUse))))
        Text(model.decisions.medianMs?.let { stringResource(R.string.decisions_check_time, it) } ?: stringResource(R.string.decisions_check_no_time))
        model.phoneModelVersion?.let {
            Text(stringResource(R.string.decisions_check_model, it), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/**
 * «Последний проход по шагам» (W6): the last walk of this run of the app, so the owner sees with no cable when it started, its steps, the last
 * step that sounded and the last step that it showed, why it ended and what ended it, and the changes of the screen that no touch made (P0). It follows the look of «Решения фраз».
 */
@Composable
private fun WalkBlock() {
    Text(stringResource(R.string.walk_check), style = MaterialTheme.typography.titleSmall)
    val run = WalkLog.last ?: return Text(stringResource(R.string.walk_check_none), Modifier.then(PoliteLiveRegion))
    Column(Modifier.then(PoliteLiveRegion)) {
        Text(stringResource(R.string.walk_check_start, java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(run.startedAt))))
        Text(stringResource(R.string.walk_check_steps, run.steps, run.sounded, run.step))
        val end = when (run.end) {
            null -> stringResource(R.string.walk_end_running)
            WalkStop.PRESS -> stringResource(R.string.walk_end_press, run.failed, (run.waitedMs / 1000).toInt())
            else -> stringResource(walkEnds.getValue(run.end))
        }
        Text(stringResource(R.string.walk_check_end, end))
        run.cause?.let { Text(stringResource(R.string.walk_check_cause, it)) }
        Text(stringResource(R.string.walk_check_unmarked, run.unmarked))
    }
}

/**
 * «Адрес хранилища» (A1): the base URL of the Content Store. The field keeps what the person types, and an address that the store rule refuses
 * says why under the field. The next spoken request takes it.
 */
@Composable
private fun StoreAddressField(model: ShellViewModel) {
    val settings = model.voice.settings
    var text by remember(settings) { mutableStateOf(settings.storeAddress) }
    val label = stringResource(R.string.store_address)
    val wrong = text.isNotBlank() && com.alpha.assistant.store.StoreAddress.base(text) == null
    AlphaField(value = text, onValueChange = { text = it; settings.storeAddress = it }, label = { Text(label) }, singleLine = true, isError = wrong,
        supportingText = { Text(stringResource(if (wrong) R.string.store_address_invalid else R.string.store_address_hint)) },
        modifier = Modifier.fillMaxWidth().testTag("store_address").semantics { contentDescription = label })
}

/** «Последний ответ из хранилища» (A9): the last record of a store answer or a lesson, in the look of «Последний проход по шагам». */
@Composable
private fun StoreBlock() {
    Text(stringResource(R.string.store_check), style = MaterialTheme.typography.titleSmall)
    val record = com.alpha.assistant.store.StoreLog.last ?: return Text(stringResource(R.string.store_check_none), Modifier.then(PoliteLiveRegion))
    fun list(items: List<String>) = items.joinToString(", ").ifEmpty { "—" }
    fun ms(value: Long?) = value?.toString() ?: "—"
    Column(Modifier.then(PoliteLiveRegion).testTag("store_check")) {
        val mode = stringResource(if (record.mode == "lesson") R.string.store_mode_lesson else R.string.store_mode_live)
        Text(stringResource(R.string.store_check_head, java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(record.at)),
            mode, record.question))
        Text(stringResource(R.string.store_check_subjects, list(record.subjects)))
        Text(stringResource(R.string.store_check_steps, record.steps, list(record.views)))
        Text(stringResource(R.string.store_check_links, list(record.links)))
        Text(stringResource(R.string.store_check_cards, list(record.cards.map { (id, link) -> if (link.isEmpty()) id else "$id ($link)" })))
        Text(stringResource(R.string.store_check_dropped, record.dropped.total))
        if (record.mode == "lesson") Text(stringResource(R.string.store_check_route, record.routeCalls, record.routeFaults))
        Text(stringResource(R.string.store_check_waits, list(record.waits)))
        Text(stringResource(R.string.store_check_answers, list(record.answers)))
        Text(stringResource(R.string.store_check_times, ms(record.packMs), ms(record.viewMs), ms(record.wordMs)))
        Text(stringResource(R.string.store_check_calls, ms(record.routingMs), list(record.routeMs.map(Long::toString)), list(record.retellMs.map(Long::toString))))
    }
}

/** The plain words of each end of a walk but a failed press, which names its step and its wait. */
private val walkEnds = mapOf(WalkStop.LAST to R.string.walk_end_last, WalkStop.SPEECH to R.string.walk_end_speech,
    WalkStop.STOP_WORD to R.string.walk_end_stop_word, WalkStop.NAME to R.string.walk_end_name, WalkStop.STRIP to R.string.walk_end_strip,
    WalkStop.AWAY to R.string.walk_end_away, WalkStop.TAP to R.string.walk_end_tap, WalkStop.COMMAND to R.string.walk_end_command,
    WalkStop.ANSWER to R.string.walk_end_answer, WalkStop.STAGE to R.string.walk_end_stage, WalkStop.NO_TEXT to R.string.walk_end_no_text,
    WalkStop.UNSAYABLE to R.string.walk_end_unsayable, WalkStop.ERROR to R.string.walk_end_error, WalkStop.END to R.string.walk_end_end)

/**
 * The listening for the name «Альфи» in the app (E16): only while the chat is on the screen, the activity is resumed with the microphone
 * permission, the voice mode and the voice input are closed, and the engine on the phone and its switch are on. The mark shows while it
 * listens. A failed start does not start again until the screen leaves.
 */
@Composable
internal fun AppKeyWordListening(model: ShellViewModel, chatVisible: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val resumed by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val listener = model.appKeyWord
    val requested = chatVisible && resumed.isAtLeast(Lifecycle.State.RESUMED) && granted && !model.liveVoice.active && !model.voice.active &&
        model.voiceEngineKind == VoiceEngineKind.PHONE && model.appListeningOn && model.accountProvider == AiProvider.OPENAI
    val on = requested && !listener.failed
    LaunchedEffect(on, listener.listening) { if (on && !listener.listening) listener.start(model.viewModelScope) else if (!on) listener.stop() }
    DisposableEffect(listener) { onDispose { listener.forget() } }
    if (!requested || !listener.listening && !listener.failed) return
    Surface(modifier.padding(horizontal = 12.dp, vertical = 4.dp).testTag("app_keyword_mark"), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AlphaIcon(if (listener.failed) Glyph.MicOff else Glyph.Mic, Modifier.size(18.dp))
            Text(stringResource(if (listener.failed) R.string.res_wake_failed else R.string.voice_app_listening_mark),
                Modifier.weight(1f, fill = false).then(PoliteLiveRegion), style = AlphaStyle.small)
            if (listener.failed) TextButton(listener::forget) { Text(stringResource(R.string.retry)) }
            TextButton({ model.chooseAppListening(false) }) { Text(stringResource(R.string.res_stop_wake)) }
        }
    }
}

/** «Кто слушает» (the telling plan of 2026-12-02, T1): the next start of the voice mode and each later request take it. */
@Composable
private fun ListenerChoice(model: ShellViewModel) {
    val settings = model.voice.settings
    var chosen by remember(settings) { mutableStateOf(settings.listener) }
    val labels = listOf(R.string.listener_child_4_6, R.string.listener_child_7_10, R.string.listener_teen, R.string.listener_adult).map { stringResource(it) }
    // One drop-down row in place of four radio rows, so the screen needs less scroll (Alpha 51, R5).
    MenuChoice(stringResource(R.string.listener), Listener.entries, chosen, { labels[it.ordinal] }, enabled = true, tag = "listener") {
        settings.listener = it
        chosen = it
    }
}

/** The status of the last recording of the composer microphone. */
@Composable internal fun VoiceStatus(voice: VoiceSession) {
    if (voice.status.isNotBlank()) StatusLine(Glyph.Mic, MaterialTheme.colorScheme.onSurfaceVariant, voice.status, PoliteLiveRegion)
}
