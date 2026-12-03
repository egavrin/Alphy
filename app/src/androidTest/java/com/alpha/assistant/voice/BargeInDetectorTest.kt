package com.alpha.assistant.voice

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sqrt
import kotlin.random.Random

/** The local barge-in detector of spec 5.4.5 on synthetic blocks. A block has random signs and exactly the stated RMS. */
class BargeInDetectorTest {
    private val random = Random(7)

    private fun block(rms: Double) = random.pcmBlock(rms)

    @Test fun silenceNeverFires() {
        val detector = BargeInDetector()
        repeat(500) { assertFalse(detector.accept(block(0.002), playbackActive = false)) }
    }

    @Test fun speechFiresAfter200Ms() {
        val detector = BargeInDetector()
        repeat(50) { detector.accept(block(0.002), playbackActive = false) }
        repeat(9) { assertFalse("block ${it + 1}", detector.accept(block(0.1), playbackActive = false)) }
        assertTrue(detector.accept(block(0.1), playbackActive = false))
        assertTrue(detector.userSpeaking)
    }

    @Test fun residualEchoDoesNotFire() {
        val detector = BargeInDetector()
        repeat(250) { assertFalse(detector.accept(block(0.02), playbackActive = true)) }
        assertFalse(detector.userSpeaking)
    }

    @Test fun speechOverEchoFires() {
        val detector = BargeInDetector()
        repeat(50) { assertFalse(detector.accept(block(0.02), playbackActive = true)) }
        val fired = (1..10).any { detector.accept(block(0.15), playbackActive = true) }
        assertTrue(fired)
    }

    @Test fun echoAfterAQuietRoomDoesNotFireAndSpeechOverItDoes() {
        val detector = BargeInDetector()
        repeat(100) { assertFalse(detector.accept(block(0.002), playbackActive = false)) }
        repeat(250) { assertFalse(detector.accept(block(0.02), playbackActive = true)) }
        assertTrue((1..10).any { detector.accept(block(0.15), playbackActive = true) })
    }

    @Test fun echoLevelResetsAfterPlaybackStops() {
        val detector = BargeInDetector()
        repeat(100) { detector.accept(block(0.02), playbackActive = true) }
        repeat(50) { detector.accept(block(0.002), playbackActive = false) }
        // A quieter reply: a stale echo level of 0.02 would put the threshold at 0.04 and hide this speech.
        repeat(50) { assertFalse(detector.accept(block(0.005), playbackActive = true)) }
        assertTrue((1..10).any { detector.accept(block(0.03), playbackActive = true) })
    }

    /** Ruling R35: the device flag alone teaches the echo level, so a dry pause of an open reply keeps it. */
    @Test fun dryPauseKeepsTheEchoLevel() {
        val detector = BargeInDetector()
        repeat(100) { detector.accept(block(0.002), playbackActive = false) }
        repeat(100) { assertFalse(detector.accept(block(0.02), playbackActive = true, devicePlays = true)) }
        // 2 s of the open reply while the device is dry: the microphone hears the quiet room.
        repeat(100) { assertFalse(detector.accept(block(0.002), playbackActive = true, devicePlays = false)) }
        repeat(250) { assertFalse(detector.accept(block(0.02), playbackActive = true, devicePlays = true)) }
    }

    /** Ruling R36: the grace counts only while the device plays, so a reply that opens dry learns the echo of its first played block. */
    @Test fun graceCountsOnlyWhileTheDevicePlays() {
        val detector = BargeInDetector()
        repeat(100) { detector.accept(block(0.002), playbackActive = false) }
        // 400 ms of the open reply before the device plays, longer than the 240 ms grace.
        repeat(20) { assertFalse(detector.accept(block(0.002), playbackActive = true, devicePlays = false)) }
        repeat(250) { assertFalse(detector.accept(block(0.02), playbackActive = true, devicePlays = true)) }
    }

    @Test fun echoThatRampsUpDuringTheGraceDoesNotFire() {
        val detector = BargeInDetector()
        repeat(100) { assertFalse(detector.accept(block(0.002), playbackActive = false)) }
        repeat(5) { assertFalse(detector.accept(block(0.002), playbackActive = true)) }
        repeat(250) { assertFalse(detector.accept(block(0.02), playbackActive = true)) }
        assertTrue((1..10).any { detector.accept(block(0.15), playbackActive = true) })
    }

    /**
     * Suspect 2 of the Alpha 46 job (V2): the echo of a real reply (`voice/live-reply.wav`, 21 s) with its own short gaps between words and
     * one played pause of 800 ms, as the calm pace of Alpha 44 makes. The quiet played blocks of the gaps must not lower the echo level, or the
     * next words pass twice that level. Alpha 45 fired on this echo 6 s into the reply. Assumption: the echo after the echo canceller of a
     * phone follows the played level times [ECHO_GAIN]; no echo recording of a phone exists (the echo check of spec 6.4 never ran).
     */
    @Test fun theEchoOfARealReplyWithPausesDoesNotFire() {
        val detector = BargeInDetector()
        repeat(100) { detector.accept(block(ROOM), playbackActive = false) }
        val reply = envelope("live-reply")
        val echo = (reply.take(300) + List(40) { 0.0 } + reply.drop(300)).map { maxOf(ROOM, it * ECHO_GAIN) }
        echo.forEachIndexed { index, level -> assertFalse("a fire at ${index * 20} ms", detector.accept(block(level), playbackActive = true)) }
    }

    /**
     * V3: a person who speaks over that echo (`voice/live-proposal.wav` at its own level) still fires at the 10th block of the voice, 200 ms,
     * as in Alpha 45. A fire that GPT-Live does not confirm teaches the echo level ([BargeInDetector.rejected]).
     */
    @Test fun aPersonOverTheEchoOfAReplyFiresIn200Ms() {
        val reply = envelope("live-reply")
        val person = envelope("live-proposal").dropWhile { it < 0.03 }
        for (onset in listOf(150, 400, 600, 800)) {
            val detector = BargeInDetector()
            repeat(100) { detector.accept(block(ROOM), playbackActive = false) }
            val fired = reply.indices.first { index ->
                val echo = maxOf(ROOM, reply[index] * ECHO_GAIN)
                val voice = if (index >= onset) person.getOrElse(index - onset) { 0.0 } else 0.0
                detector.accept(block(sqrt(echo * echo + voice * voice)), playbackActive = true)
            }
            assertEquals("the blocks from the onset at ${onset * 20} ms to the fire", 9, fired - onset)
        }
    }

    /** An unconfirmed fire teaches its level as echo, so the same echo does not fire again when the playback goes on (V1). */
    @Test fun aRejectedFireRaisesTheEchoLevel() {
        val detector = BargeInDetector()
        repeat(100) { detector.accept(block(ROOM), playbackActive = false) }
        repeat(50) { detector.accept(block(0.02), playbackActive = true) }
        assertTrue((1..10).any { detector.accept(block(0.06), playbackActive = true) })
        val level = detector.level
        assertTrue("the limit ${detector.threshold} is under the level $level", detector.threshold < level)
        detector.rejected()
        repeat(5) { detector.accept(block(ROOM), playbackActive = true, devicePlays = false) }
        repeat(50) { assertFalse(detector.accept(block(0.06), playbackActive = true)) }
        assertTrue("the echo level ${detector.echoLevel}", detector.echoLevel >= 0.05)
    }

    /** The level of each 20 ms block of a WAV fixture of the test assets. */
    private fun envelope(name: String): List<Double> {
        val samples = wavSamples(InstrumentationRegistry.getInstrumentation().context.assets.open("voice/$name.wav").use { it.readBytes() })
        return (0 until samples.size / LIVE_BLOCK).map { rms(samples.copyOfRange(it * LIVE_BLOCK, (it + 1) * LIVE_BLOCK)) }
    }

    private companion object {
        const val ROOM = 0.002
        /** About -18 dB: the mean echo of the voiced blocks is 0.018, as the steady echo of 0.02 of the tests above. */
        const val ECHO_GAIN = 0.125
    }
}
