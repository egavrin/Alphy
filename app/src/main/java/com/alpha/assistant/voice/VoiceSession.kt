package com.alpha.assistant.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.*
import androidx.compose.runtime.*
import com.alpha.assistant.R
import kotlinx.coroutines.*

/**
 * The microphone of the chat composer: one recording, then its text for review in the draft. GigaAM recognizes the speech on the phone
 * ([LocalSpeechInput]), so it needs no account. Review never opens the microphone or sends data.
 */
class VoiceSession internal constructor(
    private val context: Context,
    private val scope: CoroutineScope,
    private val transcript: (String) -> Unit,
    // No default, so no test reaches the app file by omission.
    internal val settings: VoiceSettings,
    /** The microphone of the recording and of «Проба распознавания». A test passes a scripted one. */
    internal val microphone: PcmSource = Microphone,
    /** The input of each recording. A test can pass a scripted one. */
    private val inputs: () -> SpeechInput = { LocalSpeechInput(context, microphone) },
) {
    var levels by mutableStateOf<List<Float>>(emptyList()); private set
    var hasAttempted by mutableStateOf(false); private set
    var permissionRequired by mutableStateOf(false); private set
    var active by mutableStateOf(false); private set
    var phase by mutableStateOf("idle"); private set
    var status by mutableStateOf(""); private set
    var partial by mutableStateOf(""); private set
    private var input: SpeechInput? = null
    private var job: Job? = null
    @Volatile private var generation = 0
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private var focus: AudioFocusRequest? = null
    fun permissionDenied() { hasAttempted = true; stop(context.getString(R.string.voice_mic_permission)); permissionRequired = true }
    /** A voice mode start with the microphone granted: the guidance and the status of an earlier denial are stale (ruling R19). */
    fun clearGrantedPermission() {
        if (permissionRequired && context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            permissionRequired = false
            stop()
        }
    }
    /** True from the tap until the session stops. */
    val running get() = active || job?.isActive == true
    fun start(busy: Boolean) {
        if (running) return
        hasAttempted = true
        if (busy) { status = context.getString(R.string.voice_draft_busy); return }
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) { permissionDenied(); return }
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ASSISTANT_SPEECH)
            .setOnAudioFocusChangeListener { if (it != AudioManager.AUDIOFOCUS_GAIN) scope.launch { stop(context.getString(R.string.voice_interrupted)) } }.build()
        if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { status = context.getString(R.string.voice_mic_busy); return }
        focus = request
        val token = ++generation
        val speech = inputs().also { input = it }
        permissionRequired = false
        levels = emptyList()
        partial = ""
        active = true
        phase = "listening"; status = context.getString(R.string.voice_listening)
        job = scope.launch {
            try { listen(token, speech) }
            catch (error: CancellationException) { throw error }
            catch (_: Throwable) { if (token == generation) stop(context.getString(R.string.voice_start_failed)) }
        }
    }
    private suspend fun listen(token: Int, speech: SpeechInput) {
        val text = speech.capture(true,
            onLevel = { level -> scope.launch { if (active && token == generation) levels = levels.takeLast(47) + level } },
            onRecognizing = { scope.launch { if (active && token == generation) recognizing() } })
        if (!active || token != generation) return
        if (text.isNullOrBlank()) { stop(context.getString(R.string.voice_not_recognized)); return }
        // Only the final text: no partial text shows while the user speaks (spec 12A.1).
        partial = text
        releaseFocus()
        phase = "review"; status = context.getString(R.string.voice_review)
        transcript(text)
    }
    private fun recognizing() {
        phase = "recognizing"
        status = context.getString(R.string.voice_recognizing_phone)
    }
    fun finishRecording() {
        if (!active || phase != "listening") return
        recognizing()
        input?.finish()
    }
    fun submitted() { if (active) stop() }
    fun stop(message: String = "") {
        generation++; active = false; phase = "idle"; status = message; hasAttempted = message.isNotBlank(); partial = ""; levels = emptyList()
        // The input ends its recording. The recording is not kept (spec 12A.7).
        input?.cancel(); input = null
        job?.cancel(); job = null
        releaseFocus()
    }
    private fun releaseFocus() { focus?.let { audioManager.abandonAudioFocusRequest(it) }; focus = null }
    fun close() = stop()
}
