package com.alpha.assistant.tools

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaDataSource
import android.media.MediaPlayer
import android.util.Log
import androidx.compose.runtime.staticCompositionLocalOf
import com.alpha.assistant.semantic.ContentBase

/**
 * The gate of a sound on the stage of a voice talk (content base plan, C2.1). It gets the length of a sound in ms before the sound starts and
 * returns true when a voice talk is on: the talk then sends silence until the sound ends, because in the live test each sound stopped Alphy's
 * voice. Null outside the stage.
 */
internal val LocalSoundGate = staticCompositionLocalOf<((Long) -> Boolean)?> { null }

/**
 * Plays the sound entries of the content base from the sound buttons of a screen (content base plan, C2.2). One sound plays at a time: a new play
 * stops the one before, and so does [stop]. The player asks for no audio focus, because a loss of focus ends the voice talk (LiveAudio). In a voice
 * talk it plays with the usage of the voice, so both have one volume and one route.
 */
internal class ContentSound(private val context: Context) {
    private var player: MediaPlayer? = null

    /** Plays the sound entry [id]. A name that is no sound entry, or a file that the base cannot open, plays nothing. */
    fun play(id: String, gate: ((Long) -> Boolean)?) {
        val base = ContentBase.get(context)
        val entry = base.entry(id)?.takeIf { it.optString("kind") == "sound" } ?: return
        val bytes = base.filePath(id)?.let(base::open)?.use { it.readBytes() } ?: return
        stop()
        val voice = gate?.invoke((entry.optDouble("seconds", 0.0) * 1000).toLong()) == true
        player = MediaPlayer().apply {
            setAudioAttributes(AudioAttributes.Builder().setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .setUsage(if (voice) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA).build())
            setDataSource(Bytes(bytes))
            setOnPreparedListener { it.start(); started?.invoke(id, voice) }
            setOnCompletionListener { if (player === it) stop() }
            setOnErrorListener { failed, what, extra ->
                Log.w(TAG, "$id: error $what $extra")
                if (player === failed) stop()
                true
            }
            prepareAsync()
        }
    }

    fun stop() {
        player?.release()
        player = null
    }

    /** The bytes of a sound file: the base gives a stream, and a file of the test assets has no file descriptor. */
    private class Bytes(private val bytes: ByteArray) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
            if (position >= bytes.size) return -1
            val count = minOf(size.toLong(), bytes.size - position).toInt()
            System.arraycopy(bytes, position.toInt(), buffer, offset, count)
            return count
        }
        override fun getSize() = bytes.size.toLong()
        override fun close() = Unit
    }

    companion object {
        private const val TAG = "AlphySound"
        /** A device test sees each sound that starts: its id, and true when a voice talk got its gate. */
        @androidx.annotation.VisibleForTesting @Volatile internal var started: ((String, Boolean) -> Unit)? = null
    }
}
