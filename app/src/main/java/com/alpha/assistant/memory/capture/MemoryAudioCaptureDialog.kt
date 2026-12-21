package com.alpha.assistant.memory.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class RecordingPhase { Idle, Starting, Recording, Finishing, Delivered }

/** The caller takes ownership of the audio bytes and removes the dialog after either callback. */
@Composable
internal fun MemoryAudioCaptureDialog(
    onDismiss: () -> Unit,
    onCaptured: (mimeType: String, bytes: ByteArray) -> Unit,
) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val deliver by rememberUpdatedState(onCaptured)
    val scope = rememberCoroutineScope()
    var permitted by remember { mutableStateOf(context.hasCapturePermission(Manifest.permission.RECORD_AUDIO)) }
    var requestingPermission by remember { mutableStateOf(false) }
    var phase by remember { mutableStateOf(RecordingPhase.Idle) }
    var notice by remember { mutableStateOf(R.string.memory_capture_audio_intro) }
    var active by remember { mutableStateOf<MemoryPcmCapture?>(null) }
    var recordingJob by remember { mutableStateOf<Job?>(null) }

    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        requestingPermission = false
        permitted = granted && context.hasCapturePermission(Manifest.permission.RECORD_AUDIO)
        notice = if (permitted) R.string.memory_capture_audio_intro else R.string.memory_capture_audio_permission
    }

    fun stop(recording: MemoryPcmCapture) {
        phase = RecordingPhase.Finishing
        recording.stop()
    }

    fun discard() {
        val recording = active ?: return
        active = null
        recording.cancel()
        recordingJob?.cancel()
        phase = RecordingPhase.Idle
    }

    fun dismiss() {
        discard()
        onDismiss()
    }

    LifecycleResumeEffect(Unit, lifecycleOwner = owner) {
        permitted = context.hasCapturePermission(Manifest.permission.RECORD_AUDIO)
        onPauseOrDispose {
            if (active != null) {
                notice = R.string.memory_capture_audio_interrupted
                discard()
            }
        }
    }

    fun start() {
        if (phase != RecordingPhase.Idle || requestingPermission ||
            !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        ) return
        permitted = context.hasCapturePermission(Manifest.permission.RECORD_AUDIO)
        if (!permitted) {
            requestingPermission = true
            permission.launch(Manifest.permission.RECORD_AUDIO)
            return
        }

        val recording = MemoryPcmCapture()
        active = recording
        phase = RecordingPhase.Starting
        recordingJob = scope.launch {
            val limit = launch {
                delay(MEMORY_RECORDING_SECONDS * 1000L)
                if (active === recording) stop(recording)
            }
            try {
                val result = try {
                    val bytes = withContext(Dispatchers.IO) {
                        recording.record {
                            withContext(Dispatchers.Main.immediate) {
                                if (active === recording && phase == RecordingPhase.Starting) {
                                    phase = RecordingPhase.Recording
                                }
                            }
                        }
                    }
                    Result.success(bytes)
                } catch (cancel: CancellationException) {
                    throw cancel
                } catch (failure: Exception) {
                    Result.failure(failure)
                }
                if (active !== recording) return@launch
                active = null
                permitted = context.hasCapturePermission(Manifest.permission.RECORD_AUDIO)
                val bytes = result.getOrNull()
                if (permitted && bytes != null && owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    phase = RecordingPhase.Delivered
                    deliver(MEMORY_AUDIO_MIME, bytes)
                } else {
                    phase = RecordingPhase.Idle
                    notice = when {
                        !permitted -> R.string.memory_capture_audio_permission
                        result.isFailure -> R.string.memory_capture_audio_failed
                        bytes == null -> R.string.memory_capture_audio_empty
                        else -> R.string.memory_capture_audio_interrupted
                    }
                }
            } finally {
                limit.cancel()
            }
        }
    }

    val status = when (phase) {
        RecordingPhase.Idle -> notice
        RecordingPhase.Starting -> R.string.memory_capture_audio_starting
        RecordingPhase.Recording -> R.string.memory_capture_audio_recording
        RecordingPhase.Finishing, RecordingPhase.Delivered -> R.string.memory_capture_audio_finishing
    }
    AlertDialog(
        onDismissRequest = ::dismiss,
        title = { Text(stringResource(R.string.memory_capture_audio_title), style = AlphaStyle.heading) },
        text = {
            val message = if (status == R.string.memory_capture_audio_intro) stringResource(status, MEMORY_RECORDING_SECONDS)
                else stringResource(status)
            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite }, style = AlphaStyle.body)
        },
        confirmButton = {
            when (phase) {
                RecordingPhase.Idle -> AlphaButton(onClick = ::start, enabled = !requestingPermission) {
                    Text(stringResource(if (permitted) R.string.memory_capture_audio_start else R.string.memory_capture_audio_allow))
                }
                RecordingPhase.Recording -> AlphaButton(onClick = { active?.let(::stop) }) {
                    Text(stringResource(R.string.memory_capture_audio_keep))
                }
                else -> Unit
            }
        },
        dismissButton = { TextButton(onClick = ::dismiss) { Text(stringResource(R.string.memory_cancel)) } },
    )
}

internal fun Context.hasCapturePermission(permission: String): Boolean =
    checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
