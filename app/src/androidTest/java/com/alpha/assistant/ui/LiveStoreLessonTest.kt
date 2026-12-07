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
 * loopback, with pictures only); `storeLines`, base64url of UTF-8 lines (the first is the request; each later line is said after [QUIET_MS]
 * of quiet, such as the answer to a question of the walk, «Продолжай» at a wait, or «Давай» to an offer); `storeListener`, a [Listener] name (the runner reads `listener` itself).
 * It writes store-record.json and lesson.json to live-check/<run id>, and it stops at [CAP] HTTP calls of the chat model. The idea call and
 * the next-step decision use their own client with the saved account key, and [CAP] does not count them.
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
        val audio = phoneAudio()
        val parts = ScriptedParts(charMs = CHAR_MS)
        val calls = AtomicInteger()
        val directory = File(checkNotNull(fixture.context.getExternalFilesDir(null)), "live-check/" + arguments.getString("liveRunId"))
        val said = JSONArray()
        try {
            VoiceSettings(fixture.context, fixture.voiceStore).apply {
                listenWay = ListenWay.ALWAYS
                appListening = false
                listener = arguments.getString("storeListener")?.let(Listener::valueOf) ?: Listener.CHILD_7_10
                storeAddress = arguments.getString("storeAddress") ?: checkNotNull(fake).base
            }
            val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) },
                onHttpCall = { if (calls.incrementAndGet() > CAP) throw CloudFailure("probe_cap", "The lesson used its chat calls.") })
            val chat = object : ChatProvider {
                override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) =
                    cloud.respond(account.key, request, session, emit)
            }
            val decisions = checkNotNull(ModelSpec.read(fixture.context)) { "The app has no local decision model." }
                .let { PhoneDecisions(LocalDecisions(fixture.context, it)) }
            // The idea call and the next-step decision read the saved key, so the account key is saved in place of the test marker.
            fixture.install(saveKey = false, chat = chat, phoneVoice = PhoneVoiceSetup({ audio }, { parts }, decisions, PhoneTiming()))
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
            "${said.length()} lines, ${parts.spoken.size} spoken sentences, ${StoreLog.all().size} store records, chat calls ${calls.get()} of $CAP"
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
        const val LONGEST_WAIT_MS = 180_000L
        const val CAP = 40
        /** The fake store answers the title of a linked subject (a taken offer) with that subject alone. */
        val TITLES = mapOf("Арочный мост" to StoreFixtures.ARCH, "Вантовый мост" to StoreFixtures.CABLE, "Настил моста" to StoreFixtures.DECK)
        /** The lines of the fake store: a lesson of two subjects, continue at the wait of the arch, the taken offer, and continue at the wait of the deck. */
        val LINES = listOf("Научи меня по шагам, как держатся арочный и вантовый мосты", "Продолжай", "Давай", "Продолжай")
    }
}
