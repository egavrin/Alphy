package com.alpha.assistant.ui

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.SingleCall
import com.alpha.assistant.memory.CardKind
import com.alpha.assistant.memory.agree
import com.alpha.assistant.memory.agentGoals
import com.alpha.assistant.memory.personalAreas
import com.alpha.assistant.memory.suggestionBook
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.voice.DecisionSource
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveTransport
import com.alpha.assistant.voice.ModelParts
import com.alpha.assistant.voice.OkHttpLiveTransport
import com.alpha.assistant.voice.SileroVoice
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.WavFeeder
import com.alpha.assistant.voice.wavSamples
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The paid check of a spoken goal: an adult says each mockup sentence of `assets/talk/reader.json` in its own talk, and the real shell, voice
 * engine, chat model, and talk reader must make the expected goal with no tap. A sentence with two possible days must give the question about
 * the day. Only the microphone and the loudspeaker are fakes. `run.py live-check` starts one engine per run, and `goals.json` has each row.
 */
class LiveSpokenGoalTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    @Test fun phone() = check("phone", VoiceEngineKind.PHONE)

    @Test fun live() = check("live", VoiceEngineKind.GPT_LIVE)

    private fun check(name: String, engine: VoiceEngineKind) = liveCheck("LiveSpokenGoalTest#$name",
        missing = { account -> "The voice mode needs OpenAI.".takeIf { account.provider != AiProvider.OPENAI } }, model = { it.liveChatModel() }) { account, model ->
        val runId = checkNotNull(InstrumentationRegistry.getArguments().getString("liveRunId"))
        val file = File(checkNotNull(instrumentation.targetContext.getExternalFilesDir(null)), "live-check/$runId/goals.json")
        val cases = JSONObject(instrumentation.context.assets.open("talk/reader.json").bufferedReader().use { it.readText() }).getJSONArray("mockups")
        val rows = JSONArray()
        val count = HashMap<String, Int>()
        // `--extra spokenPart=0` or `1` runs each second sentence on its own device.
        val part = InstrumentationRegistry.getArguments().getString("spokenPart")?.toInt()
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val language = if (case.getString("text").any { it in 'а'..'я' }) "ru" else "en"
            val recording = "goal-$language-${count.merge(language, 1, Int::plus)}"
            if (part != null && i % 2 != part) continue
            rows.put(runCatching { talk(case, recording, engine, account, checkNotNull(model)) }
                .getOrElse { JSONObject().put("text", case.getString("text")).put("fault", "${it.javaClass.simpleName}: ${it.message}") })
            file.writeText(rows.toString(2))
        }
        assertTrue("A record holds the key.", account.key !in file.readText())
        val failed = List(rows.length()) { rows.getJSONObject(it) }.filter { it.getString("fault").isNotEmpty() }
        assertTrue(failed.joinToString("\n") { "${it.getString("text")}: ${it.getString("fault")}" }, failed.isEmpty())
        "${rows.length()} spoken goals"
    }

    private fun talk(case: JSONObject, recording: String, engine: VoiceEngineKind, account: AiAccount, model: String): JSONObject {
        val fixture = ShellFixture("live-spoken")
        val robot = ShellRobot("live-spoken")
        val audio = if (engine == VoiceEngineKind.PHONE) FakeLiveAudio(realTime = true, rate = SileroVoice.SAMPLE_RATE) else FakeLiveAudio(realTime = true)
        val calls = AtomicInteger()
        // The answers of the reader, so that a lost goal shows its cause.
        val answers = CopyOnWriteArrayList<String>()
        val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { model },
            onHttpCall = { if (calls.incrementAndGet() > CAP) throw CloudFailure("probe_cap", "The talk used its calls.") })
        val chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) =
                cloud.respond(account.key, request, session, emit)
            override suspend fun single(key: String, call: SingleCall, session: CloudSession) =
                runCatching { cloud.single(account.key, call, session) }.also { answers += (it.getOrNull() ?: "${it.exceptionOrNull()}") }.getOrThrow()
        }
        val socket = OkHttpLiveTransport()
        val transport = LiveTransport { url, _, listener -> socket.connect(url, account.key, listener) }
        VoiceSettings(fixture.context, fixture.voiceStore).apply { this.engine = engine; listener = Listener.ADULT }
        fixture.install(chat = chat, liveVoice = fixture.liveVoice(transport, audio, Endpoints.PRODUCTION),
            phoneVoice = PhoneVoiceSetup({ audio }, { ModelParts(fixture.context, it) }, DecisionSource { null }))
        val feeder = WavFeeder(audio)
        try {
            return fixture.launch().use { scenario ->
                val shell = checkNotNull(fixture.model)
                robot.waitUntil { !shell.loading && shell.memoryPage.recipient != null && shell.memoryPage.suggestions.ready }
                val store = shell.memoryStore
                for (area in personalAreas) store.agree(area, checkNotNull(shell.memoryPage.recipient), false, System.currentTimeMillis())
                if (engine == VoiceEngineKind.PHONE) robot.startPhone(scenario, shell, audio)
                else scenario.onActivity { shell.startLiveVoice(voiceApproval = false) }
                robot.waitUntil(60_000) { shell.liveVoice.phase == LivePhase.LISTENING }
                feeder.start()
                SystemClock.sleep(500)
                feeder.say(wavSamples(instrumentation.context.assets.open("voice/$recording.wav").use { it.readBytes() }))
                robot.waitUntil(30_000) { feeder.idle }
                val end = SystemClock.uptimeMillis()
                fun done() = store.agentGoals().isNotEmpty() || store.suggestionBook().pending.isNotEmpty()
                runCatching { robot.waitUntil(90_000) { done() } }
                val ms = SystemClock.uptimeMillis() - end
                scenario.onActivity { shell.endLiveVoice() }
                // The turn of a talk can also be read at its end.
                if (!done()) runCatching { robot.waitUntil(30_000) { done() } }
                robot.waitUntil(120_000) { shell.activeRequestMessageId == null }
                val goals = store.agentGoals()
                val cards = store.suggestionBook().pending
                val heard = shell.snapshot.selected?.messages.orEmpty().filter { it.role == "user" }.map { it.text }
                JSONObject().put("text", case.getString("text")).put("recording", recording).put("heard", JSONArray(heard)).put("ms", ms).put("calls", calls.get())
                    .put("reader", JSONArray(answers))
                    .put("goals", JSONArray(goals.map { "${it.fact.details.area} ${it.day} ${it.fact.text}" }))
                    .put("cards", JSONArray(cards.map { "${it.kind} ${it.area} ${it.item?.date} ${it.item?.otherDate} ${it.text}" }))
                    .put("fault", fault(case, goals.map { Triple(it.fact.details.area.name, it.day?.toString(), it.fact.text) },
                        cards.map { listOf(it.kind.name, it.area.name, it.item?.date.toString(), it.item?.otherDate.toString()) }))
            }
        } finally {
            feeder.stop()
            fixture.removeWithMemory()
        }
    }

    /** The dates of the set count from its own day, so this check compares the area, and that a day is there when the set has one. */
    private fun fault(case: JSONObject, goals: List<Triple<String, String?, String>>, cards: List<List<String>>): String {
        val areas = case.getJSONArray("areas").let { all -> List(all.length(), all::getString) }
        if (case.optBoolean("both")) {
            val card = cards.singleOrNull() ?: return "${cards.size} questions, ${goals.size} goals"
            return if (card[0] == CardKind.DATE.name && card[1] in areas && card[2] != card[3] && card[3] != "null" && goals.isEmpty()) "" else "card $card"
        }
        val goal = goals.singleOrNull() ?: return "${goals.size} goals, ${cards.size} questions"
        val dates = case.getJSONArray("dates")
        return when {
            cards.isNotEmpty() -> "also a question"
            goal.first !in areas -> "area ${goal.first}"
            goal.second != null && dates.length() == 1 && dates.isNull(0) -> "day ${goal.second}"
            else -> ""
        }
    }

    private companion object { const val CAP = 25 }
}
