package com.alpha.assistant.ui

import android.Manifest
import android.app.KeyguardManager
import android.content.*
import android.content.pm.PackageManager
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.LiveVoice
import com.alpha.assistant.surfaces.AssistCapture
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LocalRun
import com.alpha.assistant.voice.LocalSpeechInput
import com.alpha.assistant.voice.Recognition
import com.alpha.assistant.voice.SileroRun
import com.alpha.assistant.voice.SileroSpeaker
import com.alpha.assistant.voice.SpeechSource
import com.alpha.assistant.voice.sileroSample
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import com.alpha.assistant.voice.VoiceSession
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.speechSources
import com.alpha.assistant.voice.ListenWay
import androidx.lifecycle.viewModelScope
import androidx.compose.ui.platform.testTag
import com.alpha.assistant.voice.VoiceEngineKind

@Composable fun VoiceVisibility(voice: VoiceSession) {
    val context = LocalContext.current
    val owner = context as? ComponentActivity
    val locked = stringResource(R.string.voice_screen_locked)
    DisposableEffect(owner, voice) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) voice.stop()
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
    oneShot: Boolean,
    destination: CourseComposerState? = null,
    assistantInvocation: String? = null,
    displayedCapture: AssistCapture? = null,
): () -> Unit {
    val visibleCapture by rememberUpdatedState(displayedCapture)
    return rememberMicrophoneStart(model, listOf(oneShot, destination, assistantInvocation), { model.composerContextKey(destination) },
        start = { model.startComposerVoice(oneShot, destination, assistantInvocation, visibleCapture) },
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
    Row {
        TextButton(onClick = retry) { Text(stringResource(R.string.voice_mic_allow)) }
        TextButton(onClick = {
            runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))) }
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
                CircularProgressIndicator(Modifier.padding(end = 12.dp).size(18.dp), strokeWidth = 2.dp)
            } else {
                Canvas(Modifier.weight(1f).height(40.dp).semantics {
                contentDescription = levelLabel
                progressBarRangeInfo = ProgressBarRangeInfo(voice.levels.lastOrNull() ?: 0f, 0f..1f)
                }) {
                    val spacing = size.width / 48
                    repeat(48) { index ->
                        val level = voice.levels.getOrNull(index - (48 - voice.levels.size)) ?: 0f
                        val height = 2.dp.toPx() + level * (size.height - 2.dp.toPx())
                        val x = spacing * (index + 0.5f)
                        drawLine(color, Offset(x, (size.height - height) / 2), Offset(x, (size.height + height) / 2), minOf(3.dp.toPx(), spacing * 0.6f), StrokeCap.Round)
                    }
                }
                RoundAction(Glyph.Stop, stringResource(R.string.voice_finish), voice::finishRecording)
                RoundAction(Glyph.Arrow, stringResource(R.string.voice_send), model::sendVoice, primary = true)
            }
        }
    }
}

/** [settings] opens «Сервис ИИ». */
@Composable fun VoiceControls(model: ShellViewModel, settings: () -> Unit, inSettings: Boolean = false) {
    val voice = model.voice
    val start = rememberVoiceStart(model, oneShot = false)
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 12.dp)) {
        Text(stringResource(R.string.voice_session), style = MaterialTheme.typography.titleMedium)
        Text(stringResource(R.string.voice_session_text))
        var recognition by remember(voice.settings) { mutableStateOf(voice.settings.recognition) }
        VoiceNote(model.accountProvider, recognition)
        if (inSettings) {
            ReadAloudSwitch(voice.settings)
            SpeechSourceChoice(voice.settings, model.accountProvider)
            EngineChoices(model)
            LiveVoiceChoice(voice.settings)
            ListenerChoice(voice.settings)
            RecognitionChoice(model, recognition) { voice.settings.recognition = it; recognition = it }
        }
        if (voice.permissionRequired) MicrophonePermissionGuidance(voice, start)
        else VoiceStatus(voice, settings)
        if (voice.partial.isNotBlank()) Text(voice.partial)
        if (voice.active) FilledTonalButton(onClick = { voice.stop() }) { Text(stringResource(R.string.voice_stop)) }
        else if (inSettings) Button(onClick = start, shape = MaterialTheme.shapes.small) { Text(stringResource(R.string.voice_start)) }
        else FilledTonalButton(onClick = start) { Text(stringResource(R.string.voice_start)) }
    }
}

/**
 * The microphone note names the path of the speech (spec 12A.8): GigaAM on the phone, or the way of the account. Without an account,
 * that way does not start, so no note shows.
 */
@Composable
private fun VoiceNote(provider: AiProvider?, recognition: Recognition) {
    if (recognition == Recognition.GIGAAM) { Text(stringResource(R.string.voice_note_local)); return }
    if (provider == null) return
    Text(if (provider.profile.transcription == null) stringResource(R.string.voice_note_phone)
        else stringResource(R.string.voice_note_cloud, provider.displayName))
}

/** «Читать ответы вслух» (spec 12.2). The row is the switch, so its text labels the switch. */
@Composable
private fun ReadAloudSwitch(settings: VoiceSettings) {
    var on by remember(settings) { mutableStateOf(settings.readAloud) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(on, role = Role.Switch) { on = it; settings.readAloud = it },
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.voice_read_aloud), Modifier.weight(1f))
        Switch(on, onCheckedChange = null)
    }
}

/**
 * «Источник голоса» (spec 12.2). «Облако» shows only when [provider] has cloud voice. Without it, «Телефон» shows, and the
 * stored choice stays. The choice asks for no consent: the consent of the account already names the reply text (spec 14.7).
 */
@Composable
private fun SpeechSourceChoice(settings: VoiceSettings, provider: AiProvider?) {
    var source by remember(settings, provider) { mutableStateOf(settings.sourceFor(provider)) }
    val labels = mapOf(SpeechSource.PHONE to R.string.voice_source_phone, SpeechSource.CLOUD to R.string.voice_source_cloud,
        SpeechSource.SILERO to R.string.voice_source_silero).mapValues { stringResource(it.value) }
    SettingsChoice(R.string.voice_source, speechSources(provider), source, labels::getValue) {
        settings.source = it
        source = it
    }
    if (source == SpeechSource.SILERO) SileroChoices(settings)
}

/** «Голос Силеро» and «Проба голоса»: «Прослушать» loads the model for this run, reads the text, and shows the measures of the phone. */
@Composable
private fun SileroChoices(settings: VoiceSettings) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var speaker by remember(settings) { mutableStateOf(settings.sileroSpeaker) }
    val names = listOf(R.string.voice_silero_aidar, R.string.voice_silero_baya, R.string.voice_silero_kseniya, R.string.voice_silero_eugene,
        R.string.voice_silero_xenia).map { stringResource(it) }
    SettingsChoice(R.string.voice_silero_speaker, SileroSpeaker.entries, speaker, { names[it.ordinal] }) {
        settings.sileroSpeaker = it
        speaker = it
    }
    val sampleText = stringResource(R.string.voice_silero_sample_text)
    var text by remember { mutableStateOf(sampleText) }
    var playing by remember { mutableStateOf(false) }
    var run by remember { mutableStateOf<SileroRun?>(null) }
    var failed by remember { mutableStateOf(false) }
    OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(stringResource(R.string.voice_silero_sample)) })
    Button(onClick = {
        playing = true; run = null; failed = false
        scope.launch {
            try { run = sileroSample(context, text, speaker) }
            catch (stop: CancellationException) { throw stop }
            catch (_: Exception) { failed = true }
            finally { playing = false }
        }
    }, enabled = !playing, shape = MaterialTheme.shapes.small) { Text(stringResource(R.string.voice_silero_listen)) }
    if (playing) Text(stringResource(R.string.voice_silero_playing), Modifier.then(PoliteLiveRegion))
    if (failed) Text(stringResource(R.string.voice_silero_failed), Modifier.then(PoliteLiveRegion))
    run?.let { result ->
        Column(Modifier.then(PoliteLiveRegion)) {
            result.sentences.forEachIndexed { index, timing ->
                Text(stringResource(R.string.voice_silero_result, index + 1, timing.firstSoundMs, timing.wholeMs, timing.audioMs))
            }
            Text(stringResource(R.string.voice_silero_load, result.loadMs))
        }
    }
}

/** «Распознавание речи»: the way of the account or GigaAM on the phone. With GigaAM, «Проба распознавания» shows under it. */
@Composable
private fun RecognitionChoice(model: ShellViewModel, chosen: Recognition, choose: (Recognition) -> Unit) {
    val labels = listOf(R.string.voice_recognition_default, R.string.voice_recognition_gigaam).map { stringResource(it) }
    SettingsChoice(R.string.voice_recognition, Recognition.entries, chosen, { labels[it.ordinal] }, choose)
    if (chosen == Recognition.GIGAAM) RecognitionSample(model)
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
    Button(onClick = start, enabled = !recording, shape = MaterialTheme.shapes.small) { Text(stringResource(R.string.voice_local_record)) }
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

/**
 * «Голосовой движок» (E2) with the note of its providers and limits (E13), and for the engine on the phone «Когда слушать» (E14) and the switch
 * «Слушать „Алфи“ в приложении» (E16). The next start of the voice mode takes them.
 */
@Composable
private fun EngineChoices(model: ShellViewModel) {
    val settings = model.voice.settings
    val labels = listOf(R.string.voice_engine_gpt_live, R.string.voice_engine_phone).map { stringResource(it) }
    SettingsChoice(R.string.voice_engine, VoiceEngineKind.entries, model.voiceEngineKind, { labels[it.ordinal] }, model::chooseVoiceEngine)
    if (model.voiceEngineKind != VoiceEngineKind.PHONE) return
    Text(stringResource(R.string.voice_engine_note), style = MaterialTheme.typography.bodySmall)
    var way by remember(settings) { mutableStateOf(settings.listenWay) }
    val ways = listOf(R.string.voice_listen_name, R.string.voice_listen_always).map { stringResource(it) }
    SettingsChoice(R.string.voice_listen_way, ListenWay.entries, way, { ways[it.ordinal] }) { settings.listenWay = it; way = it }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(model.appListeningOn, role = Role.Switch) { model.chooseAppListening(it) },
        verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.voice_app_listening), Modifier.weight(1f))
        Switch(model.appListeningOn, onCheckedChange = null)
    }
    Text(stringResource(R.string.voice_app_listening_note), style = MaterialTheme.typography.bodySmall)
}

/**
 * The listening for the name «Алфи» in the app (E16): only while the chat is on the screen, the activity is resumed with the microphone
 * permission, the voice mode and the voice input are closed, and the engine on the phone and its switch are on. The mark shows while it
 * listens. A failed start does not start again until the screen leaves.
 */
@Composable
internal fun AppKeyWordListening(model: ShellViewModel, chatVisible: Boolean, modifier: Modifier) {
    val context = LocalContext.current
    val resumed by androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle.currentStateFlow.collectAsState()
    val granted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    val listener = model.appKeyWord
    val on = chatVisible && resumed.isAtLeast(Lifecycle.State.RESUMED) && granted && !model.liveVoice.active && !model.voice.active &&
        model.voiceEngineKind == VoiceEngineKind.PHONE && model.appListeningOn && !listener.failed && model.accountProvider == AiProvider.OPENAI
    LaunchedEffect(on, listener.listening) { if (on && !listener.listening) listener.start(model.viewModelScope) else if (!on) listener.stop() }
    DisposableEffect(listener) { onDispose { listener.forget() } }
    if (!listener.listening) return
    Surface(modifier.padding(top = 6.dp).testTag("app_keyword_mark"), shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            AlphaIcon(Glyph.Mic, Modifier.size(16.dp))
            Text(stringResource(R.string.voice_app_listening_mark), style = MaterialTheme.typography.labelMedium)
        }
    }
}

/** «Голос ассистента» of the voice mode (views job, part 3): the next start of the mode takes it. */
@Composable
private fun LiveVoiceChoice(settings: VoiceSettings) {
    var chosen by remember(settings) { mutableStateOf(settings.liveVoice) }
    val female = stringResource(R.string.voice_mode_voice_female)
    val male = stringResource(R.string.voice_mode_voice_male)
    SettingsChoice(R.string.voice_mode_voice, LiveVoice.entries, chosen, { if (it.male) male else female }) {
        settings.liveVoice = it
        chosen = it
    }
}

/** «Кто слушает» (the telling plan of 2026-12-02, T1): the next start of the voice mode and each later request take it. */
@Composable
private fun ListenerChoice(settings: VoiceSettings) {
    var chosen by remember(settings) { mutableStateOf(settings.listener) }
    val labels = listOf(R.string.listener_child_4_6, R.string.listener_child_7_10, R.string.listener_teen, R.string.listener_adult).map { stringResource(it) }
    SettingsChoice(R.string.listener, Listener.entries, chosen, { labels[it.ordinal] }) {
        settings.listener = it
        chosen = it
    }
}

/**
 * The last reply was not read (spec 12.4): the status. Only for a missing Russian voice, also «Открыть настройки» for the
 * system speech settings when the phone has them.
 */
@Composable internal fun SpeechStatus(voice: VoiceSession) {
    if (voice.speechStatus.isBlank()) return
    val context = LocalContext.current
    StatusLine(Glyph.Mic, MaterialTheme.colorScheme.onSurfaceVariant, voice.speechStatus, PoliteLiveRegion)
    val speechSettings = remember(context) {
        Intent("com.android.settings.TTS_SETTINGS").takeIf { it.resolveActivity(context.packageManager) != null }
    }
    if (voice.speechVoiceMissing && speechSettings != null) TextButton(onClick = { runCatching { context.startActivity(speechSettings) } },
        Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.open_settings))
    }
}

/** The status of the last voice input and its fix: «Открыть настройки» (spec 12A.6) or «Скачать русский язык» (spec 12A.5). */
@Composable internal fun VoiceStatus(voice: VoiceSession, settings: () -> Unit) {
    if (voice.status.isNotBlank()) StatusLine(Glyph.Mic, MaterialTheme.colorScheme.onSurfaceVariant, voice.status, PoliteLiveRegion)
    SpeechStatus(voice)
    if (voice.settingsRequired) TextButton(onClick = settings, Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.open_settings)) }
    if (voice.downloadOffered) TextButton(onClick = voice::downloadLanguage, Modifier.heightIn(min = 48.dp)) {
        Text(stringResource(R.string.voice_phone_download))
    }
}
