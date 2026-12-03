package com.alpha.assistant.voice

/**
 * The local barge-in detector of spec 5.4.5, on the echo-cancelled microphone blocks. A block is speech when its level is
 * more than three times the quietest block of the last 10 s, as in [SpeechDetector]. Each playback period starts with a grace
 * period of [GRACE_MS], in which the blocks only teach the echo level and never count as speech. After it, the threshold is also
 * at least twice the echo level, which keeps learning from the blocks that are not speech and are louder than the room. Only blocks while
 * the device plays teach the echo level, so a dry pause of an open reply keeps it (ruling R35). The echo level is forgotten when playback stops.
 */
internal class BargeInDetector(private val minSpeechMs: Int = 200) {
    private val recent = ArrayDeque<Double>()
    private var echoMean = 0.0
    private var speechMs = 0
    private var graceMs = 0
    private var runSum = 0.0
    private var runBlocks = 0

    /** The user's voice has lasted at least [minSpeechMs] and still goes on. */
    val userSpeaking get() = speechMs >= minSpeechMs
    /** The mean level of the present or the last run of speech blocks, for the record of a fire (Alpha 46, V5). */
    val level get() = if (runBlocks == 0) 0.0 else runSum / runBlocks
    /** The speech threshold of the last block, and the echo level. */
    var threshold = FLOOR; private set
    val echoLevel get() = echoMean

    /**
     * GPT-Live did not confirm the last fire as speech, so its sound was most likely Alphy's own echo. Its level becomes the echo level,
     * so the same sound does not stop the voice again when the playback goes on (V1). The echo level falls back with the next echo blocks.
     */
    fun rejected() { echoMean = maxOf(echoMean, level); speechMs = 0 }

    /**
     * Takes one block. Returns true at the block where the user's voice has lasted [minSpeechMs]. [playbackActive] is the playback
     * period (ruling R34: a reply is open or the device plays), and [devicePlays] is the device flag alone.
     */
    fun accept(block: ShortArray, playbackActive: Boolean, devicePlays: Boolean = playbackActive): Boolean {
        val rms = rms(block)
        if (rms >= DIGITAL_SILENCE) {
            recent.addLast(rms)
            if (recent.size > WINDOW_BLOCKS) recent.removeFirst()
        }
        val blockMs = block.size * 1000 / LIVE_RATE
        if (!playbackActive) { echoMean = 0.0; graceMs = 0 }
        else if (devicePlays && graceMs < GRACE_MS) {
            graceMs += blockMs
            // The echo ramps up after playback starts, so the grace keeps the loudest block, not a slow average.
            echoMean = maxOf(echoMean, rms)
            speechMs = 0
            return false
        }
        val floor = maxOf(FLOOR, (recent.minOrNull() ?: 0.0) * 3)
        threshold = if (playbackActive) maxOf(floor, echoMean * 2) else floor
        val speech = rms > threshold
        // A quiet block between two words holds no echo. If it taught the echo level, the next words would pass twice that level (Alpha 46, V2).
        if (devicePlays && !speech && rms > floor) echoMean += (rms - echoMean) * ECHO_SMOOTHING
        val before = speechMs
        speechMs = if (speech) speechMs + blockMs else 0
        if (speech) { if (before == 0) { runSum = 0.0; runBlocks = 0 }; runSum += rms; runBlocks++ }
        return before < minSpeechMs && speechMs >= minSpeechMs
    }

    private companion object {
        const val GRACE_MS = 240
        const val FLOOR = 0.004
        const val WINDOW_BLOCKS = 500
        // -80 dBFS: a live microphone always records more than this.
        const val DIGITAL_SILENCE = 0.0001
        // About 1 s of 20 ms blocks.
        const val ECHO_SMOOTHING = 0.02
    }
}
