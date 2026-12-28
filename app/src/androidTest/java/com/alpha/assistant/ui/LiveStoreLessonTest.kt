package com.alpha.assistant.ui

import android.os.SystemClock
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreLog
import com.alpha.assistant.store.StoreRecord
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LocalDecisions
import com.alpha.assistant.voice.ModelSpec
import com.alpha.assistant.voice.PhoneDecisions
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * One lesson of the Content Store played for a screen record (tools/compose_acceptance/record-lesson.sh). The chat model is the real one of the
 * account, and the decisions come from the local model of the app. The engine on the phone has a scripted recognizer and a scripted voice that
 * sounds [CHAR_MS] for each character, so each step stays on the screen while the strip shows its words. No voice service is called.
 *
 * Arguments (`run.py live-check --extra KEY=VALUE`): `storeAddress`, the base of a real store (default: the fake store of the bridges on
 * loopback, with pictures only); `storeKey`, its access key (default: none); `storeLines`, base64url of UTF-8 lines (the first is the request; each later line is said after [QUIET_MS]
 * of quiet, such as the answer to a question of the walk, «Продолжай» at a wait, or «Давай» to an offer); `storeListener`, a [Listener] name (the runner reads `listener` itself).
 * A request to make a lesson («Сделай урок про …») needs `storeAddress` or it uses the fake store, and one line after it answers the bet.
 * It writes store-record.json, lesson.json, and with `storeVoice=real` speech.wav to live-check/<run id>, and it stops at `storeCap` ([CAP] by
 * default) HTTP calls of the chat model. The idea call and the next-step decision use their own client with the saved account key, and the cap
 * does not count them.
 */
class LiveStoreLessonTest {
    @Test fun lesson() = liveCheck("LiveStoreLessonTest", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        val arguments = InstrumentationRegistry.getArguments()
        val lines = arguments.getString("storeLines")?.let { String(Base64.decode(it, Base64.URL_SAFE or Base64.NO_WRAP)) }
            ?.lines()?.map(String::trim)?.filter(String::isNotEmpty) ?: LINES
        val fake = if (arguments.getString("storeAddress") == null) StoreFixtures.FakeStore(answer = { question ->
            TITLES[question]?.let { StoreFixtures.only(it, pictures = true) } ?: StoreFixtures.pack(pictures = true, archWait = true)
        }) else null
        val fixture = ShellFixture("live-store-lesson")
        val robot = ShellRobot("live-store-lesson")
        val directory = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "live-check/" + arguments.getString("liveRunId"))
        val cap = arguments.getString("storeCap")?.toInt() ?: CAP
        // `storeVoice=real`: the Silero voice of the phone says each sentence through the speaker. The recognizer stays scripted.
        val realVoice = arguments.getString("storeVoice") == "real"
        val audio = if (realVoice) FakeLiveAudio(realTime = true, rate = com.alpha.assistant.voice.SileroVoice.SAMPLE_RATE) else phoneAudio()
        val parts = ScriptedParts(charMs = CHAR_MS)
        val engineAudio: com.alpha.assistant.voice.LiveAudio = if (realVoice) SoundingAudio(audio, com.alpha.assistant.voice.SileroVoice.SAMPLE_RATE, directory) else audio
        val engineParts: com.alpha.assistant.voice.PhoneParts = if (realVoice) VoicedParts(parts, fixture.context) else parts
        val calls = AtomicInteger()
        val said = JSONArray()
        try {
            arguments.getString("storeKey")?.let { check(fixture.storeKeys.saveSearchKey(it).isSuccess) }
            VoiceSettings(fixture.context, fixture.voiceStore).apply {
                listenWay = ListenWay.ALWAYS
                appListening = false
                listener = arguments.getString("storeListener")?.let(Listener::valueOf) ?: Listener.CHILD_7_10
                storeAddress = arguments.getString("storeAddress") ?: checkNotNull(fake).base
            }
            val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) },
                onHttpCall = { if (calls.incrementAndGet() > cap) throw CloudFailure("probe_cap", "The lesson used its chat calls.") })
            val chat = object : ChatProvider {
                override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) =
                    cloud.respond(account.key, request, session, emit)
            }
            val decisions = checkNotNull(ModelSpec.read(fixture.context)) { "The app has no local decision model." }
                .let { PhoneDecisions(LocalDecisions(fixture.context, it)) }
            // The idea call and the next-step decision read the saved key, so the account key is saved in place of the test marker.
            fixture.install(saveKey = false, chat = chat, phoneVoice = PhoneVoiceSetup({ engineAudio }, { engineParts }, decisions, PhoneTiming()))
            check(fixture.keys.save(account.key, account.provider).isSuccess)
            fixture.launch().use { scenario ->
                val shell = checkNotNull(fixture.model)
                robot.startPhone(scenario, shell, audio)
                val start = SystemClock.uptimeMillis()
                try {
                    lines.forEachIndexed { index, line ->
                        if (index > 0) quiet(shell, QUIET_MS)
                        said.put(JSONObject().put("line", line).put("atMs", SystemClock.uptimeMillis() - start))
                        audio.say(parts, line, speechMs = (line.length * CHAR_MS).coerceIn(400, 4_000))
                    }
                    quiet(shell, END_QUIET_MS)
                } finally {
                    scenario.onActivity { shell.endLiveVoice() }
                    check(directory.isDirectory || directory.mkdirs())
                    File(directory, "store-record.json").writeText(JSONArray(StoreLog.all().map(StoreRecord::json)).toString(2))
                    File(directory, "lesson.json").writeText(JSONObject().put("said", said).put("httpCalls", calls.get())
                        .put("spoken", JSONArray(parts.spoken)).put("messages", JSONArray(shell.snapshot.selected?.messages.orEmpty()
                            .map { JSONObject().put("role", it.role).put("text", it.text) })).toString(2))
                }
            }
            "${said.length()} lines, ${parts.spoken.size} spoken sentences, ${StoreLog.all().size} store records, chat calls ${calls.get()} of $cap"
        } finally {
            fixture.remove()
            fake?.close()
        }
    }

    /** Waits until the voice and the work have been quiet for [ms] in a row, at most [LONGEST_WAIT_MS]: then the talk goes on anyway. */
    private fun quiet(shell: ShellViewModel, ms: Long) {
        val deadline = SystemClock.uptimeMillis() + LONGEST_WAIT_MS
        var since = SystemClock.uptimeMillis()
        while (SystemClock.uptimeMillis() < deadline) {
            val now = SystemClock.uptimeMillis()
            if (shell.liveVoiceWorking || shell.liveVoice.speaksNow || shell.phone.state == TalkState.THINK) since = now
            else if (now - since >= ms) return
            SystemClock.sleep(100)
        }
    }

    private companion object {
        /** The scripted voice sounds this long for each character, so a viewer can read the words of the strip. */
        const val CHAR_MS = 60
        const val QUIET_MS = 5_000L
        const val END_QUIET_MS = 8_000L
        /** The lesson agent can work for 150 s, and the part of a made lesson after its bet lasts up to 3 minutes. */
        const val LONGEST_WAIT_MS = 420_000L
        const val CAP = 40
        /** The fake store answers the title of a linked subject (a taken offer) with that subject alone. */
        val TITLES = mapOf("Арочный мост" to StoreFixtures.ARCH, "Вантовый мост" to StoreFixtures.CABLE, "Настил моста" to StoreFixtures.DECK)
        /** The lines of the fake store: a lesson of two subjects, continue at the wait of the arch, the taken offer, and continue at the wait of the deck. */
        val LINES = listOf("Научи меня по шагам, как держатся арочный и вантовый мосты", "Продолжай", "Давай", "Продолжай")
    }
}

/** The scripted audio with a real speaker: the clocks of the engine stay those of [inner], and an AudioTrack sounds the same samples. */
private class SoundingAudio(private val inner: FakeLiveAudio, rate: Int, directory: File) : com.alpha.assistant.voice.LiveAudio by inner {
    private val track = android.media.AudioTrack.Builder()
        .setAudioAttributes(android.media.AudioAttributes.Builder().setUsage(android.media.AudioAttributes.USAGE_MEDIA)
            .setContentType(android.media.AudioAttributes.CONTENT_TYPE_SPEECH).build())
        .setAudioFormat(android.media.AudioFormat.Builder().setEncoding(android.media.AudioFormat.ENCODING_PCM_16BIT).setSampleRate(rate)
            .setChannelMask(android.media.AudioFormat.CHANNEL_OUT_MONO).build())
        .setBufferSizeInBytes(rate * 2 * 5).setTransferMode(android.media.AudioTrack.MODE_STREAM).build().apply { play() }
    private val record = SpeechRecord(directory, rate)
    override fun play(samples: ShortArray) { inner.play(samples); record.play(samples); track.write(samples, 0, samples.size) }
    override fun flushPlayback() { inner.flushPlayback(); record.flush(); track.pause(); track.flush(); track.play() }
    override fun pausePlayback() { inner.pausePlayback(); record.pause(); track.pause() }
    override fun resumePlayback() { inner.resumePlayback(); record.resume(); track.play() }
    override fun close() { inner.close(); record.close(); track.release() }
}

/** The scripted recognizer with the Silero voice of the phone: [scripted] keeps each spoken sentence as before. */
internal class VoicedParts(private val scripted: ScriptedParts, context: android.content.Context, ears: Boolean = true) : com.alpha.assistant.voice.PhoneParts by scripted {
    private val real = com.alpha.assistant.voice.ModelParts(context, voice = true, ears = ears)
    override val voiceRate get() = real.voiceRate
    override fun open() { scripted.open(); real.open() }
    override fun speak(sentence: String, speaker: com.alpha.assistant.voice.SileroSpeaker, chunk: (ShortArray) -> Unit) {
        scripted.spoken += sentence
        real.speak(sentence, speaker, chunk)
    }
    override fun close() { scripted.close(); real.close() }
}

/**
 * What the speaker sounds, for the sound of the video: speech.wav with silence where nothing sounds, and speech.at with the epoch milliseconds of
 * its first sample. [play] runs on the playback worker, and the other calls run on the main thread.
 */
internal class SpeechRecord(private val directory: File, private val rate: Int) {
    private val start = SystemClock.uptimeMillis()
    private val file = run {
        check(directory.isDirectory || directory.mkdirs())
        File(directory, "speech.at").writeText(System.currentTimeMillis().toString())
        java.io.RandomAccessFile(File(directory, "speech.wav"), "rw").apply { setLength(HEADER) }
    }
    /** The samples that wait while the speaker is paused, or null while it runs. */
    private var held: ByteArray? = null
    private fun now() = HEADER + (SystemClock.uptimeMillis() - start) * rate / 1000 * 2
    private fun bytes(samples: ShortArray): ByteArray =
        java.nio.ByteBuffer.allocate(samples.size * 2).order(java.nio.ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(samples) }.array()
    /** [data] sounds after the samples that wait, or now. The gap reads as zeros, which are silence. */
    private fun append(data: ByteArray) { file.seek(maxOf(file.length(), now())); file.write(data) }
    private var closed = false
    @Synchronized fun play(samples: ShortArray) { if (closed) return; val data = bytes(samples); held?.let { held = it + data } ?: append(data) }
    @Synchronized fun flush() { if (closed) return; held = held?.let { ByteArray(0) }; if (file.length() > now()) file.setLength(now()) }
    @Synchronized fun pause() {
        if (closed || held != null) return
        val at = now()
        held = ByteArray((file.length() - at).coerceAtLeast(0).toInt()).also { file.seek(at); file.readFully(it); if (it.isNotEmpty()) file.setLength(at) }
    }
    @Synchronized fun resume() { if (!closed) held?.let { held = null; if (it.isNotEmpty()) append(it) } }
    @Synchronized fun close() {
        if (closed) return
        closed = true
        val size = (file.length() - HEADER).toInt()
        file.seek(0)
        file.write(java.nio.ByteBuffer.allocate(HEADER.toInt()).order(java.nio.ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + size)
            .put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
            .put("data".toByteArray()).putInt(size).array())
        file.close()
    }
    private companion object { const val HEADER = 44L }
}
