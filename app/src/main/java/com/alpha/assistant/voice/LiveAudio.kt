package com.alpha.assistant.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

/** 16 kHz mono PCM16 in both directions (spec 5.3 and 5.4). */
internal const val LIVE_RATE = 16000
/** 20 ms of samples: the size of one capture block. */
internal const val LIVE_BLOCK = 320
/**
 * An output audio chunk above this RMS is voiced. GPT-Live streams near-silent chunks between replies (ruling R24). The live check
 * (spec 6.3) split its output stream into voiced and silent runs with this level.
 */
internal const val LIVE_VOICED_RMS = 0.01

/** The root mean square of PCM16 [samples], 0 to 1. */
internal fun rms(samples: ShortArray, from: Int = 0, to: Int = samples.size): Double {
    var sum = 0.0
    for (index in from until to) { val value = samples[index] / 32768.0; sum += value * value }
    return if (from == to) 0.0 else sqrt(sum / (to - from))
}

/**
 * The `Build.MODEL` values whose loudspeaker echo check passed (spec 6.4). Voice approval (spec 5.5.10) works only on these models.
 * It stays empty until both halves of the check have passed on a real phone.
 */
internal val VOICE_APPROVAL_MODELS: Set<String> = emptySet()

/** The audio path of the live voice mode (spec 5.4). */
internal interface LiveAudio {
    /** Starts capture and playback. Returns false when audio focus is denied. [onCapture] runs on the capture thread, once for each 20 ms block. */
    fun open(onCapture: (ShortArray) -> Unit, onFocusLost: () -> Unit): Boolean
    /** A muted capture is stopped, so the microphone is free. */
    fun setCaptureMuted(muted: Boolean)
    /** Queues [samples] for playback. It blocks while the playback buffer (5 s) is full, so call it from a playback thread. */
    fun play(samples: ShortArray)
    /** Drops the queued audio at once. It also ends a blocked [play] and a pause. */
    fun flushPlayback()
    /** Stops the speaker at once and keeps the queued audio. A [play] keeps its samples until [resumePlayback] or a flush. */
    fun pausePlayback()
    /** Plays the audio that [pausePlayback] kept, from where the speaker stopped. */
    fun resumePlayback()
    /** The playback buffer still holds audio that the speaker has not played. */
    val playbackActive: Boolean
    /** The level of audio at the playback head, 0 to 1. */
    val playbackLevel: Float
    val playbackAudible: Boolean get() = playbackLevel > 0f
    val captureActive: Boolean
    /** The level of the last captured block, 0 to 1. */
    val level: Float
    /**
     * The frames that the speaker played since [open] (plan "one scene", decision 12). It never goes down and stays at or below the written
     * frames. A flush counts the frames that it dropped as played.
     */
    fun playedFrames(): Long
    fun close()
}

/**
 * The platform implementation. The caller holds the microphone permission. [playRate]: the sample rate of [play], [LIVE_RATE] for GPT-Live
 * and the rate of the Silero voice for the engine on the phone. The capture is always [LIVE_RATE].
 */
@SuppressLint("MissingPermission")
internal class AndroidLiveAudio(context: Context, private val playRate: Int = LIVE_RATE) : LiveAudio {
    private val audioManager = context.getSystemService(AudioManager::class.java)
    private val lock = Any()
    private val written = AtomicLong()
    private val meterHandler = Handler(Looper.getMainLooper())
    private val windowFrames = playRate * METER_MS.toInt() / 1000
    private class PlaybackLevels(val start: Long, var frames: Int, val levels: FloatArray) {
        val end: Long get() = start + frames
    }
    // Store levels in playback-head coordinates. The meter holds no PCM.
    private val playbackLevels = ArrayDeque<PlaybackLevels>()
    private var playbackFocused = false
    override var playbackLevel by mutableFloatStateOf(0f); private set
    override var captureActive by mutableStateOf(false); private set
    private val meter = object : Runnable {
        override fun run() {
            synchronized(written) {
                meterHandler.removeCallbacks(this)
                val output = track ?: return
                if (paused || !playbackFocused) return
                val position = head(output)
                while (playbackLevels.firstOrNull()?.let { position >= it.end } == true) playbackLevels.removeFirst()
                val chunk = playbackLevels.firstOrNull()
                playbackLevel = if (chunk != null && position > chunk.start) {
                    chunk.levels[((position - 1 - chunk.start) / windowFrames).toInt()]
                } else 0f
                if (chunk != null) meterHandler.postDelayed(this, METER_MS)
            }
        }
    }
    private var focus: AudioFocusRequest? = null
    private var previousMode = AudioManager.MODE_NORMAL
    private var record: AudioRecord? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    @Volatile private var track: AudioTrack? = null
    // Bumped by each flush, so frames of a write that the flush cut short are not counted.
    private var generation = 0
    // The frames given to play() since open, the frames that the flushes counted as played, and the head at the last flush (playedFrames).
    private var given = 0L
    private var flushedBase = 0L
    private var flushHead = 0L
    private var thread: Thread? = null
    private var opened = false
    private var routed = false
    @Volatile private var muted = false
    @Volatile private var paused = false
    @Volatile private var running = false
    @Volatile override var level = 0f; private set
    /** The start threshold in frames that the playback track accepted. A device can clamp the requested [LIVE_BLOCK]. */
    @Volatile var startThresholdFrames = 0; private set

    override fun open(onCapture: (ShortArray) -> Unit, onFocusLost: () -> Unit): Boolean = synchronized(lock) {
        check(!opened) { "The live audio is open." }
        opened = true
        try {
            val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attributes(AudioAttributes.USAGE_VOICE_COMMUNICATION))
                .setOnAudioFocusChangeListener {
                    if (it != AudioManager.AUDIOFOCUS_GAIN) {
                        synchronized(written) {
                            playbackFocused = false
                            stopMeter()
                        }
                        captureActive = false
                        onFocusLost()
                    }
                }.build()
            if (audioManager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) { release(); return false }
            focus = request
            synchronized(written) { playbackFocused = true }
            previousMode = audioManager.mode
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            routed = true
            routeToSpeaker()
            val newTrack = AudioTrack.Builder()
                .setAudioAttributes(attributes(AudioAttributes.USAGE_VOICE_COMMUNICATION))
                .setAudioFormat(format(AudioFormat.CHANNEL_OUT_MONO, playRate))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(playRate * 2 * 5).build()
            track = newTrack
            check(newTrack.state == AudioTrack.STATE_INITIALIZED) { "Playback initialization failed" }
            // The default start threshold is the 5 s buffer, so a short reply would wait for later audio (review C1).
            startThresholdFrames = newTrack.setStartThresholdInFrames(LIVE_BLOCK)
            newTrack.play()
            val minimum = AudioRecord.getMinBufferSize(LIVE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            check(minimum > 0) { "PCM16 microphone is unsupported" }
            val newRecord = AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(format(AudioFormat.CHANNEL_IN_MONO, LIVE_RATE)).setBufferSizeInBytes(maxOf(minimum, LIVE_BLOCK * 2 * 8)).build()
            record = newRecord
            check(newRecord.state == AudioRecord.STATE_INITIALIZED) { "Microphone initialization failed" }
            if (AcousticEchoCanceler.isAvailable()) echoCanceler = AcousticEchoCanceler.create(newRecord.audioSessionId)?.also { it.enabled = true }
            if (NoiseSuppressor.isAvailable()) noiseSuppressor = NoiseSuppressor.create(newRecord.audioSessionId)?.also { it.enabled = true }
            running = true
            if (!muted) startRecording(newRecord)
            thread = Thread({ captureLoop(newRecord, onCapture) }, "live-audio-capture").also { it.start() }
            true
        } catch (failure: Throwable) { release(); throw failure }
    }

    override fun setCaptureMuted(muted: Boolean) = synchronized(lock) {
        this.muted = muted
        val input = record ?: return@synchronized
        if (muted) {
            captureActive = false
            runCatching { input.stop() }
            level = 0f
        } else startRecording(input)
    }

    override fun play(samples: ShortArray) {
        if (samples.isEmpty()) return
        val output = track ?: return
        // shortcut: a write that a flush cuts short counts its whole chunk as given, as the session counts it; the difference is one chunk.
        val stamp = synchronized(written) {
            if (track !== output) return
            given += samples.size
            generation
        }
        val levels = FloatArray((samples.size - 1) / windowFrames + 1) { window ->
            val start = window * windowFrames
            val level = rms(samples, start, minOf(start + windowFrames, samples.size))
            if (level > LIVE_VOICED_RMS) level.toFloat() else 0f
        }
        val chunk = synchronized(written) {
            if (generation != stamp) return
            PlaybackLevels(written.get(), samples.size, levels).also {
                playbackLevels.addLast(it)
                scheduleMeter()
            }
        }
        var offset = 0
        while (offset < samples.size) {
            // A pause cuts a blocked write short and keeps the buffer, so the rest of the chunk waits for the resume. A flush drops it.
            while (paused && synchronized(written) { generation } == stamp) Thread.sleep(PAUSE_POLL_MS)
            if (synchronized(written) { generation } != stamp) return
            // Publish accepted frames before a long utterance fills the track and blocks the next write.
            val count = output.write(samples, offset, minOf(samples.size - offset, playRate / 10), AudioTrack.WRITE_BLOCKING)
            if (count < 0 || count == 0 && !paused) {
                synchronized(written) { chunk.frames = offset }
                return
            }
            synchronized(written) { if (generation == stamp) written.addAndGet(count.toLong()) }
            offset += count
        }
    }

    override fun pausePlayback() {
        val output = track ?: return
        synchronized(written) {
            paused = true
            stopMeter()
            output.pause()
        }
    }

    override fun resumePlayback() {
        val output = track ?: return
        synchronized(written) {
            if (paused) {
                paused = false
                output.play()
                scheduleMeter()
            }
        }
    }

    override fun flushPlayback() {
        val output = track ?: return
        synchronized(written) {
            generation++
            paused = false
            playbackLevels.clear()
            stopMeter()
            output.pause()
            output.flush()
            output.play()
            // The platform resets the head position to zero at a flush. The new count of written frames starts at the head, so it
            // also holds on a device that keeps counting.
            written.set(head(output))
            flushedBase = given
            flushHead = head(output)
        }
    }

    override fun playedFrames(): Long = synchronized(written) {
        val output = track ?: return@synchronized flushedBase
        minOf(given, flushedBase + maxOf(0L, head(output) - flushHead))
    }

    override val playbackActive: Boolean
        get() = track?.let { written.get() > head(it) } ?: false  // one read of track: release() can null it

    override fun close() = synchronized(lock) { release() }

    private fun scheduleMeter() {
        if (playbackFocused && !paused && playbackLevels.isNotEmpty() && !meterHandler.hasCallbacks(meter)) meterHandler.post(meter)
    }

    private fun stopMeter() {
        meterHandler.removeCallbacks(meter)
        playbackLevel = 0f
    }

    /** Frees everything that [open] acquired. It is safe after a partial [open] and after a close. */
    private fun release() {
        running = false
        captureActive = false
        val output = synchronized(written) {
            generation++
            paused = false
            playbackFocused = false
            playbackLevels.clear()
            stopMeter()
            given = 0; flushedBase = 0; flushHead = 0
            written.set(0)
            track.also { track = null }
        }
        record?.let { runCatching { it.stop() } }
        thread?.let { if (it !== Thread.currentThread()) runCatching { it.join(500) } }
        thread = null
        echoCanceler?.release(); echoCanceler = null
        noiseSuppressor?.release(); noiseSuppressor = null
        record?.release(); record = null
        output?.let { runCatching { it.stop() }; it.release() }
        level = 0f
        if (routed) {
            audioManager.clearCommunicationDevice()
            audioManager.mode = previousMode
            routed = false
        }
        focus?.let { audioManager.abandonAudioFocusRequest(it) }; focus = null
        opened = false
    }

    private fun startRecording(input: AudioRecord) {
        input.startRecording()
        check(input.recordingState == AudioRecord.RECORDSTATE_RECORDING) { "Microphone recording failed" }
        captureActive = true
    }

    private fun captureLoop(input: AudioRecord, onCapture: (ShortArray) -> Unit) {
        while (running) {
            if (muted) { Thread.sleep(20); continue }
            val block = ShortArray(LIVE_BLOCK)
            val count = input.read(block, 0, block.size, AudioRecord.READ_BLOCKING)
            // A stop for mute or close ends the read with 0 or an error. The loop then checks its flags.
            if (count != block.size) { Thread.sleep(5); continue }
            level = (rms(block).toFloat() * 12f).coerceIn(0f, 1f)
            onCapture(block)
        }
    }

    /** The communication mode routes to the earpiece by default, so without a headset the built-in speaker is selected. */
    private fun routeToSpeaker() {
        val devices = audioManager.availableCommunicationDevices
        if (devices.any { it.type in HEADSETS }) return
        devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }?.let { audioManager.setCommunicationDevice(it) }
    }

    private fun head(output: AudioTrack) = output.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    private fun attributes(usage: Int) = AudioAttributes.Builder().setUsage(usage)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build()

    private fun format(channels: Int, rate: Int) = AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
        .setSampleRate(rate).setChannelMask(channels).build()

    private companion object {
        const val METER_MS = 25L
        const val PAUSE_POLL_MS = 10L
        val HEADSETS = setOf(AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_HEARING_AID)
    }
}
