package com.alpha.assistant.voice

import android.Manifest
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/**
 * The playback of [AndroidLiveAudio] on the device that runs the test, an emulator included (review C1). The session writes only
 * Alphy's voiced audio, so a short chunk must play at once: on a new track, after an underrun, and after a flush.
 */
class AndroidLiveAudioTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val audio = AndroidLiveAudio(context)

    @Before fun open() {
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.RECORD_AUDIO)
        assertTrue("Audio focus was denied.", audio.open({ }, { }))
    }

    @After fun close() = audio.close()

    /** Control: 6 s of voice fills the 5 s buffer, so the playback starts with any start threshold. The head must move. */
    @Test fun playbackHeadMoves() {
        val writer = thread(isDaemon = true) { repeat(60) { audio.play(voice(CHUNK)) } }
        writer.join(10_000)
        // A head that never moves keeps the last write blocked. The flush ends it.
        if (writer.isAlive) audio.flushPlayback()
        assertFalse("The playback head did not move, so this device cannot show the start threshold.", writer.isAlive)
        played("6 s of voice", 10_000)
    }

    @Test fun shortChunksPlayAtOnce() {
        write("A 100 ms chunk on a new track")
        played("A 100 ms chunk on a new track", 1_000)
        SystemClock.sleep(1_000)
        write("A 100 ms chunk after an underrun")
        played("A 100 ms chunk after an underrun", 1_000)
        audio.flushPlayback()
        write("A 100 ms chunk after a flush")
        played("A 100 ms chunk after a flush", 1_000)
    }

    @Test fun playbackMeterFollowsTheFramesAtTheSpeaker() {
        val quiet = ShortArray(4 * CHUNK)
        val first = voice(5 * CHUNK)
        val second = voice(5 * CHUNK).also { samples ->
            for (index in samples.indices) samples[index] = (samples[index] * 2).toShort()
        }
        audio.play(quiet + first + quiet + second)
        assertTrue(audio.playbackActive)
        assertSilentMeter()

        await("first tone") { audio.playbackAudible }
        val firstLevel = audio.playbackLevel
        assertTrue(firstLevel > 0f)
        audio.pausePlayback()
        assertSilentMeter()
        SystemClock.sleep(100)
        assertSilentMeter()
        audio.resumePlayback()
        await("resumed tone") { audio.playbackAudible }
        await("silence between tones") { !audio.playbackAudible }
        assertTrue(audio.playbackActive)
        assertSilentMeter()
        await("second tone") { audio.playbackAudible }
        assertTrue(audio.playbackLevel > firstLevel)
        assertTrue(audio.playbackLevel <= 1f)

        audio.flushPlayback()
        assertSilentMeter()
        audio.play(first)
        await("tone after flush") { audio.playbackAudible }
        played("tone after flush", 1_000)
        await("meter at the end of playback") { !audio.playbackAudible }
        assertSilentMeter()
    }

    @Test fun captureMeterReportsWhenTheRecorderIsAvailable() {
        assertTrue(audio.captureActive)
        audio.setCaptureMuted(true)
        assertFalse(audio.captureActive)
        audio.setCaptureMuted(false)
        assertTrue(audio.captureActive)
        audio.close()
        assertFalse(audio.captureActive)
    }

    private fun assertSilentMeter() {
        assertFalse(audio.playbackAudible)
        assertEquals(0f, audio.playbackLevel, 0f)
    }

    private fun await(what: String, condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 2_000
        while (!condition()) {
            if (SystemClock.uptimeMillis() > deadline) fail("Timed out waiting for $what.")
            SystemClock.sleep(10)
        }
    }

    /**
     * Plan "one scene", Task 30: the played frames never go down, stay at or below the written frames, reach them when the chunks have
     * played, and count the frames that a flush dropped.
     */
    @Test fun playedFramesIsMonotonicAndBehindTheWrites() {
        var given = 0L
        val samples = mutableListOf<Long>()
        val writer = thread(isDaemon = true) { repeat(20) { audio.play(voice(CHUNK)); synchronized(samples) { given += CHUNK } } }
        while (writer.isAlive) {
            // The count of this test grows after each write returns, so the write in flight can add one chunk.
            synchronized(samples) { samples += audio.playedFrames(); assertTrue("played ${samples.last()} of $given", samples.last() <= given + CHUNK) }
            SystemClock.sleep(20)
        }
        played("2 s of voice", 5_000)
        samples += audio.playedFrames()
        assertTrue("the played frames went down: $samples", samples.zipWithNext().all { (a, b) -> b >= a })
        assertTrue("played ${samples.last()} of $given", samples.last() in given - CHUNK..given)
        // A flush in the middle of 3 s of voice counts the dropped frames as played.
        val more = thread(isDaemon = true) { repeat(30) { audio.play(voice(CHUNK)) } }
        SystemClock.sleep(500)
        audio.flushPlayback()
        more.join(10_000)
        audio.flushPlayback()
        assertEquals(given + 30L * CHUNK, audio.playedFrames())
    }

    /** Writes one chunk. A write that the track did not take counts nothing, so the playback must be active after it. */
    private fun write(what: String) {
        audio.play(voice(CHUNK))
        assertTrue("$what was not written.", audio.playbackActive)
    }

    private fun played(what: String, timeoutMs: Long) {
        val deadline = SystemClock.uptimeMillis() + timeoutMs
        while (audio.playbackActive) {
            if (SystemClock.uptimeMillis() > deadline) fail("$what did not play within $timeoutMs ms.")
            SystemClock.sleep(10)
        }
    }

    /** A 400 Hz tone at about -12 dBFS. */
    private fun voice(samples: Int) = ShortArray(samples) { (8_000 * sin(2 * PI * 400 * it / LIVE_RATE)).toInt().toShort() }

    private companion object {
        const val CHUNK = LIVE_RATE / 10
    }
}
