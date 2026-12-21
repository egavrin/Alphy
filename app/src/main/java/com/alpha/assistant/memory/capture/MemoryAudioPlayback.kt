package com.alpha.assistant.memory.capture

import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.SystemClock
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.alpha.assistant.R
import com.alpha.assistant.ui.AlphaButton
import com.alpha.assistant.ui.AlphaStyle
import com.alpha.assistant.voice.SAMPLE_RATE
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class PlaybackPhase { Idle, Starting, Playing, Stopping, Failed }

private val playbackAttributes = AudioAttributes.Builder()
    .setUsage(AudioAttributes.USAGE_MEDIA)
    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
    .build()

/** Play a decrypted Memory recording from memory. Do not retain bytes after the caller removes this control. */
@Composable
internal fun MemoryAudioPlayback(bytes: ByteArray, modifier: Modifier = Modifier) = key(bytes) {
    val context = LocalContext.current
    val owner = LocalLifecycleOwner.current
    val scope = rememberCoroutineScope()
    var phase by remember { mutableStateOf(PlaybackPhase.Idle) }
    var work by remember { mutableStateOf<Job?>(null) }

    fun stop() {
        if (phase == PlaybackPhase.Starting || phase == PlaybackPhase.Playing) {
            phase = PlaybackPhase.Stopping
            work?.cancel()
        }
    }

    LifecycleResumeEffect(bytes, lifecycleOwner = owner) { onPauseOrDispose { stop() } }

    fun play() {
        if (work?.isActive == true || !owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        phase = PlaybackPhase.Starting
        work = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val playback = coroutineContext.job
            val manager = context.getSystemService(AudioManager::class.java)
            val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(playbackAttributes)
                .setOnAudioFocusChangeListener { change -> if (change < 0 && work === playback) stop() }
                .build()
            var granted = false
            try {
                granted = manager?.requestAudioFocus(focus) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
                check(granted) { "Audio focus unavailable" }
                playMemoryWav(bytes) { phase = PlaybackPhase.Playing }
                phase = PlaybackPhase.Idle
            } catch (cancel: CancellationException) {
                phase = PlaybackPhase.Idle
                throw cancel
            } catch (_: Exception) {
                phase = PlaybackPhase.Failed
            } finally {
                if (granted) manager?.abandonAudioFocusRequest(focus)
            }
        }
    }

    val label = when (phase) {
        PlaybackPhase.Idle, PlaybackPhase.Failed -> R.string.memory_capture_play
        PlaybackPhase.Starting, PlaybackPhase.Playing -> R.string.memory_capture_stop_playback
        PlaybackPhase.Stopping -> R.string.memory_capture_stopping_playback
    }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        AlphaButton(
            onClick = {
                if (phase == PlaybackPhase.Idle || phase == PlaybackPhase.Failed) play() else stop()
            },
            enabled = phase != PlaybackPhase.Stopping,
            outlined = true,
        ) { Text(stringResource(label)) }
        if (phase == PlaybackPhase.Failed) {
            Text(
                stringResource(R.string.memory_capture_play_failed),
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error,
                style = AlphaStyle.small,
            )
        }
    }
}

private suspend fun playMemoryWav(bytes: ByteArray, onPlaying: () -> Unit) = withContext(Dispatchers.IO) {
    val samples = decodeMemoryWav(bytes)
    val format = AudioFormat.Builder()
        .setSampleRate(SAMPLE_RATE)
        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .build()
    val track = AudioTrack.Builder().setAudioAttributes(playbackAttributes).setAudioFormat(format)
        .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.size * 2).build()
    try {
        check(track.state != AudioTrack.STATE_UNINITIALIZED) { "Playback initialization failed" }
        check(track.write(samples, 0, samples.size) == samples.size) { "Playback buffer write failed" }
        ensureActive()
        track.play()
        check(track.playState == AudioTrack.PLAYSTATE_PLAYING) { "Playback failed to start" }
        withContext(Dispatchers.Main.immediate) { onPlaying() }
        val deadline = SystemClock.elapsedRealtime() + samples.size * 1000L / SAMPLE_RATE + 2000L
        while (track.playbackHeadPosition < samples.size) {
            check(SystemClock.elapsedRealtime() < deadline) { "Playback timed out" }
            delay(20)
        }
    } finally {
        try {
            if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
        } finally {
            track.release()
        }
    }
}
