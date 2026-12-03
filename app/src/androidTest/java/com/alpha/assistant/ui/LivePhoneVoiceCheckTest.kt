package com.alpha.assistant.ui

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudSearchProvider
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.voice.ClassifierAnswer
import com.alpha.assistant.voice.CloudDecisions
import com.alpha.assistant.voice.DecisionSource
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.ModelParts
import com.alpha.assistant.voice.PhoneParts
import com.alpha.assistant.voice.PhoneTiming
import com.alpha.assistant.voice.PhraseQuestions
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSettings
import com.alpha.assistant.voice.WavFeeder
import com.alpha.assistant.voice.wavSamples
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

/**
 * The paid live check of the voice engine on the phone (split voice design): real GigaAM, Silero VAD, and Silero voice, the real chat
 * model of the OpenAI account, real Jev decisions, and the Exa key for photos. Only the microphone is scripted: recordings in real time.
 * The loudspeaker is the fake. `run.py live-check` starts one talk per run. The phrases and the recordings are data outside Git, pushed to
 * `files/split-voice-live/` of the app (`tools/voice/live/make_audio.py, with the phrases of tools/voice/live/talks.json`). Each run writes `talk-<id>.json` and a screenshot of
 * each answer to `live-check/<run id>/`. A suite run skips it.
 */
class LivePhoneVoiceCheckTest {
    @Test fun nature() = talk("nature")

    @Test fun body() = talk("body")

    @Test fun technology() = talk("technology")

    @Test fun space() = talk("space")

    @Test fun everyday() = talk("everyday")

    /** Only the ask step of the talk nature, a request for web photos, with the later screenshots of its photo screen. */
    @Test fun naturePhotos() = talk("nature", askOnly = true)

    private fun talk(id: String, askOnly: Boolean = false) {
        val runId = InstrumentationRegistry.getArguments().getString("liveRunId")
        val files = checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null))
        var exa: String? = null
        var typesafe: String? = null
        liveCheck("LivePhoneVoiceCheckTest#$id", missing = { account -> "The voice mode needs OpenAI.".takeIf { account.provider != AiProvider.OPENAI } },
            model = { it.liveChatModel() }, exa = { exa = it }, typesafe = { typesafe = it }) { account, model ->
            val keys = listOf(account.key, checkNotNull(exa), checkNotNull(typesafe))
            val directory = File(files, "live-check/$runId")
            try {
                Talk(id, directory, File(files, "split-voice-live"), account.key, checkNotNull(model), checkNotNull(exa), checkNotNull(typesafe), askOnly).run()
            } finally {
                // The names only: a failure text never holds a key.
                val leaked = directory.listFiles().orEmpty().filter { it.isFile && it.extension == "json" }
                    .filter { file -> keys.any { it in file.readText() } }.map { it.name }
                if (leaked.isNotEmpty()) throw AssertionError("A record holds a key: $leaked")
            }
        }
    }

    /** One talk of `talks.json` (see the class note), with the caps of the check: [CHAT_CAP] chat calls and [JEV_CAP] Jev calls. */
    private class Talk(private val id: String, private val directory: File, private val data: File, private val key: String,
        private val model: String, private val exa: String, private val typesafe: String, private val askOnly: Boolean) {
        private val fixture = ShellFixture("live-phone-$id")
        private val robot = ShellRobot("live-phone-$id")
        private val audio = FakeLiveAudio(realTime = true, rate = 24_000)
        private val chatCalls = AtomicInteger()
        private val jevCalls = AtomicInteger()
        private val heard = CopyOnWriteArrayList<String>()
        private val jev = CopyOnWriteArrayList<JSONObject>()
        private val turns = JSONArray()
        private val talk: JSONObject
        private val commands: JSONObject
        private var shot = 0
        private var stopDone = false

        init {
            val all = JSONObject(File(data, "audio/talks.json").readText())
            val talks = all.getJSONArray("talks")
            talk = (0 until talks.length()).map { talks.getJSONObject(it) }.single { it.getString("id") == id }
            commands = all.getJSONObject("commands")
        }

        private val exaCalls = AtomicInteger()
        /** The photo searches: the count and the sites of the found pictures, with the time of each search. */
        private val searches = CopyOnWriteArrayList<JSONObject>()

        /** The real chat and the real web search (photos) of the account, as `LiveExaProbeTest` gives them. */
        private val chat = object : ChatProvider, CloudSearchProvider {
            val cloud = CloudChatProvider({ com.alpha.assistant.cloud.AiAccount(AiProvider.OPENAI, key) }, Endpoints.PRODUCTION, chatModel = { model },
                onExaCall = { check(exaCalls.incrementAndGet() <= EXA_CAP) { "Exa call cap $EXA_CAP reached" } }, exaKey = { exa })
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                check(key == MARKER)
                check(chatCalls.incrementAndGet() <= CHAT_CAP) { "Chat call cap $CHAT_CAP reached" }
                cloud.respond(this@Talk.key, request, session, emit)
            }
            override fun canSearchPictures() = cloud.canSearchPictures()
            override suspend fun search(key: String, query: String, session: CloudSession) = cloud.search(this@Talk.key, query, session)
            override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> {
                val started = SystemClock.uptimeMillis()
                val found = runCatching { cloud.pictures(this@Talk.key, request, session) }
                searches += JSONObject().put("request", request).put("ms", SystemClock.uptimeMillis() - started)
                    .put("found", found.getOrNull()?.size ?: -1).put("sites", JSONArray(found.getOrNull().orEmpty().map { it.site }))
                    .put("failure", found.exceptionOrNull()?.javaClass?.simpleName ?: JSONObject.NULL)
                return found.getOrThrow()
            }
        }

        private val decisions = object : DecisionSource {
            val cloud = CloudDecisions({ typesafe }, { null }, Endpoints.PRODUCTION)
            override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? {
                check(jevCalls.incrementAndGet() <= JEV_CAP) { "Jev call cap $JEV_CAP reached" }
                val started = SystemClock.uptimeMillis()
                val answers = cloud.decide(questions)
                jev += JSONObject().put("words", questions.words).put("scene", questions.scene != null).put("hint", questions.hint ?: JSONObject.NULL)
                    .put("ms", SystemClock.uptimeMillis() - started)
                    .put("answers", answers?.let { list -> JSONArray(list.map { JSONObject().put("name", it.name).put("choice", it.choice).put("confidence", it.confidence) }) } ?: "failed")
                return answers
            }
        }

        private fun parts(voice: Boolean): PhoneParts {
            val inner = ModelParts(fixture.context, null, voice)
            return object : PhoneParts by inner {
                override fun recognize(samples: ShortArray): String = inner.recognize(samples).also { heard += it }
            }
        }

        fun run(): String {
            VoiceSettings(fixture.context, fixture.voiceStore).apply {
                engine = VoiceEngineKind.PHONE
                listenWay = ListenWay.valueOf(talk.getString("way"))
                appListening = false
            }
            fixture.install(chat = chat, phoneVoice = PhoneVoiceSetup({ audio }, ::parts, decisions, PhoneTiming()))
            check(fixture.exa.saveSearchKey(exa).isSuccess)
            directory.mkdirs()
            try {
                fixture.launch().use { scenario ->
                    val shell = checkNotNull(fixture.model)
                    robot.startPhone(scenario, shell, audio)
                    robot.waitUntil(60_000) { shell.liveVoice.phase != LivePhase.CONNECTING }
                    val feeder = WavFeeder(audio)
                    feeder.start()
                    try { script(shell, feeder) } finally {
                        feeder.stop()
                        scenario.onActivity { shell.endLiveVoice() }
                        save(shell)
                    }
                }
            } finally { fixture.remove() }
            return "${turns.length()} turns, $chatCalls chat calls, $jevCalls Jev calls"
        }

        /** The steps of the owner's protocol: ask, follow, the steps, a stop with «Продолжай», a yes to an offer, and the late phrases. */
        private fun script(shell: ShellViewModel, feeder: WavFeeder) {
            step(shell, feeder, "ask")
            if (askOnly) return
            step(shell, feeder, "follow", tryStop = true)
            if (shell.phone.scene != null) {
                step(shell, feeder, "next")
                step(shell, feeder, "repeat")
            }
            if (shell.phone.hint != null) step(shell, feeder, "yes")
            SystemClock.sleep(9_000)
            step(shell, feeder, "late", expectTurn = talk.getString("way") == "ALWAYS")
            step(shell, feeder, "lateNamed", tryStop = !stopDone)
        }

        /** Says the phrase [role] of the talk, waits for its answer, and records the turn. */
        private fun step(shell: ShellViewModel, feeder: WavFeeder, role: String, expectTurn: Boolean = true, tryStop: Boolean = false) {
            val text = if (talk.has(role)) talk.getString(role) else if (role == "lateNamed") named(talk.getString("late")) else commands.getString(role)
            robot.shell("logcat -c")
            val users = userTexts(shell).size
            val heardFrom = heard.size
            val jevFrom = jev.size
            val chatFrom = chatCalls.get()
            val startedAt = SystemClock.uptimeMillis()
            val turn = JSONObject().put("role", role).put("spoken", text).put("stateBefore", shell.phone.state.name)
            feeder.say(samples("$id-$role"))
            robot.waitUntil(30_000) { feeder.idle }
            val stops = JSONArray()
            if (tryStop) stopAndContinue(shell, feeder, stops)
            val started = if (expectTurn) {
                runCatching { robot.waitUntil(20_000) { userTexts(shell).size > users } }.isSuccess
            } else { SystemClock.sleep(6_000); userTexts(shell).size > users }
            if (started) awaitAnswer(shell)
            val name = "$id-${++shot}-$role.png"
            robot.saveScreen(File(directory, name))
            // A photo screen fills its photos after the answer: two later screenshots show whether they arrive.
            val later = if (role == "ask") listOf(5, 15).map { seconds ->
                SystemClock.sleep(if (seconds == 5) 5_000L else 10_000L)
                "$id-$shot-$role-${seconds}s.png".also { robot.saveScreen(File(directory, it)) }
            } else emptyList()
            val photoLog = robot.shell("logcat -d -s AlphyPhotos:I").lines().filter { "AlphyPhotos" in it }.map { it.substringAfter("AlphyPhotos: ") }
            val lines = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { "AlphyVoice" in it }.map { it.substringAfter("AlphyVoice: ") }
            turns.put(turn.put("expectTurn", expectTurn).put("turnStarted", started)
                .put("recognized", JSONArray(heard.drop(heardFrom)))
                .put("userText", userTexts(shell).drop(users).firstOrNull() ?: JSONObject.NULL)
                .put("reply", shell.snapshot.selected?.messages.orEmpty().lastOrNull { it.role == "assistant" }?.text ?: JSONObject.NULL)
                .put("voiceLog", JSONArray(lines)).put("photoLog", JSONArray(photoLog)).put("laterScreenshots", JSONArray(later)).put("stops", stops)
                .put("jev", JSONArray(jev.drop(jevFrom))).put("chatCalls", chatCalls.get() - chatFrom)
                .put("stateAfter", shell.phone.state.name).put("scene", shell.phone.scene != null).put("hint", shell.phone.hint ?: JSONObject.NULL)
                .put("stage", JSONArray(robot.texts().take(40))).put("screenshot", name).put("ms", SystemClock.uptimeMillis() - startedAt))
            save(shell)
        }

        /** During the reply: the name alone stops it, then «Продолжай» plays the rest. */
        private fun stopAndContinue(shell: ShellViewModel, feeder: WavFeeder, stops: JSONArray) {
            val speaking = runCatching { robot.waitUntil(60_000) { shell.liveVoice.phase == LivePhase.SPEAKING } }.isSuccess
            if (!speaking) { stops.put("no reply sounded within 60 s"); return }
            SystemClock.sleep(1_500)
            if (shell.liveVoice.phase != LivePhase.SPEAKING) { stops.put("the reply ended within 1.5 s: no stop tried"); return }
            stopDone = true
            feeder.say(samples("$id-name"))
            val stopped = runCatching { robot.waitUntil(10_000) { shell.phone.state == TalkState.STOPPED } }.isSuccess
            stops.put("name: ${if (stopped) "STOPPED" else "not stopped, state ${shell.phone.state}"}")
            if (!stopped) return
            SystemClock.sleep(700)
            feeder.say(samples("$id-continue"))
            val resumed = runCatching { robot.waitUntil(10_000) { shell.liveVoice.phase == LivePhase.SPEAKING } }.isSuccess
            stops.put("continue: ${if (resumed) "SPEAKING again" else "no sound, state ${shell.phone.state}"}")
        }

        /** The answer is over: no hand-off runs, Alphy says nothing, and no turn thinks, for 1.5 s in a row. */
        private fun awaitAnswer(shell: ShellViewModel) {
            var quietSince = 0L
            robot.waitUntil(150_000) {
                val busy = shell.liveVoiceWorking || shell.liveVoice.speaksNow || shell.phone.state == TalkState.THINK
                val now = SystemClock.uptimeMillis()
                if (busy) quietSince = 0L else if (quietSince == 0L) quietSince = now
                quietSince != 0L && now - quietSince >= 1_500
            }
        }

        private fun userTexts(shell: ShellViewModel) = shell.snapshot.selected?.messages.orEmpty().filter { it.role == "user" }.map { it.text }

        private fun named(late: String) = "Алфи, " + late.replaceFirstChar { it.lowercase() }

        private fun samples(name: String) = wavSamples(File(data, "audio/$name.wav").readBytes())

        private fun save(shell: ShellViewModel) {
            val replies = shell.snapshot.selected?.messages.orEmpty().map { JSONObject().put("role", it.role).put("text", it.text) }
            File(directory, "talk-$id.json").writeText(JSONObject().put("talk", talk).put("chatCalls", chatCalls.get()).put("jevCalls", jevCalls.get()).put("exaCalls", exaCalls.get()).put("photoSearches", JSONArray(searches))
                .put("turns", turns).put("messages", JSONArray(replies)).toString(2))
        }

        companion object {
            const val MARKER = "alpha-test-only"
            const val CHAT_CAP = 30
            const val JEV_CAP = 60
            const val EXA_CAP = 10
        }
    }
}
