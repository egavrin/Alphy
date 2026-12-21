package com.alpha.assistant.memory.capture

import com.alpha.assistant.voice.PcmSource
import com.alpha.assistant.voice.PcmStream
import com.alpha.assistant.voice.SAMPLE_RATE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Capture can stop, lose the microphone, or be canceled as the microphone opens or reads.
 * The retained WAV must preserve samples, stay bounded, and reject damaged data before playback or transcription.
 */
class MemoryAudioCaptureTest {
    @Test
    fun stopKeepsSamplesAndReleasesMicrophone() = runBlocking {
        val expected = shortArrayOf(0, -8192, Short.MIN_VALUE, Short.MAX_VALUE)
        val stream = SyntheticStream { buffer ->
            expected.copyInto(buffer)
            expected.size
        }
        val capture = MemoryPcmCapture(PcmSource { stream })
        val wav = checkNotNull(capture.record { capture.stop() })

        assertEquals(44 + expected.size * 2, wav.size)
        assertEquals("RIFF", wav.decodeToString(0, 4))
        assertEquals("WAVE", wav.decodeToString(8, 12))
        assertArrayEquals(expected, decodeMemoryWav(wav))
        assertEquals(1, stream.closes)
    }

    @Test
    fun cancellationDuringOpenDiscardsAndClosesMicrophone() = runBlocking {
        val stream = SyntheticStream { error("Canceled recording must not read") }
        lateinit var capture: MemoryPcmCapture
        capture = MemoryPcmCapture(PcmSource {
            capture.cancel()
            stream
        })

        assertNull(capture.record { error("Canceled recording must not publish readiness") })
        assertEquals(1, stream.closes)
    }

    @Test
    fun interruptionAfterStopDiscardsPendingAudio() = runBlocking {
        val stream = SyntheticStream { 1 }
        val capture = MemoryPcmCapture(PcmSource { stream })

        assertNull(capture.record {
            capture.stop()
            capture.cancel()
        })
        assertEquals(1, stream.closes)
    }

    @Test
    fun failedReadReleasesMicrophoneWithoutProducingAudio() {
        val stream = SyntheticStream { -6 }
        val capture = MemoryPcmCapture(PcmSource { stream })

        assertThrows(IllegalStateException::class.java) {
            runBlocking { capture.record { error("Failed recording must not publish readiness") } }
        }
        assertEquals(1, stream.closes)
    }

    @Test
    fun captureStopsAtSixtySecondsAndRejectsTruncatedWav(): Unit = runBlocking {
        val stream = SyntheticStream { it.size }
        val capture = MemoryPcmCapture(PcmSource { stream })
        var notifications = 0

        val wav = checkNotNull(capture.record { notifications++ })
        assertEquals(1, notifications)
        assertEquals(1, stream.closes)
        assertEquals(60 * SAMPLE_RATE, decodeMemoryWav(wav).size)
        assertThrows(IllegalArgumentException::class.java) { decodeMemoryWav(wav.copyOf(wav.size - 2)) }
    }

    private class SyntheticStream(private val next: (ShortArray) -> Int) : PcmStream {
        var closes = 0
            private set

        override fun read(buffer: ShortArray): Int = next(buffer)

        override fun close() {
            closes++
        }
    }
}
