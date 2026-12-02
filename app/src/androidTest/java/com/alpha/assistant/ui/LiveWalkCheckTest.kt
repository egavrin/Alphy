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
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.tools.three.ThreeSceneWebView
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol.ACCEPT
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.LiveTransport
import com.alpha.assistant.voice.OkHttpLiveTransport
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid walk of the voice job of 2026-12-02 (stage V brief, checks): the fixture path [SKY_WALK] of four ready screens on the test base,
 * with a direct request, an offer, «да», one spoken action, and «дальше». The test emulators run no 3D scene, so each stop is a ready screen.
 * [scriptedWalk] gives the caption pieces, the classifier answers, and the hand-offs itself (no voice cost) and sends the routing calls and
 * the direct calls to the real models. Its `walk.json` holds the three times: the end of the phrase to the visible view, «да» to the visible
 * view, and «дальше» to the visible view. [realVoiceWalk] says the same walk with recorded speech to the real GPT-Live. Each method is one
 * run of `run.py live-check`. The logs hold no key.
 */
class LiveWalkCheckTest {
    private val robot = ShellRobot("live-walk")
    private val directory: File get() = File(checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)),
        "live-check/" + InstrumentationRegistry.getArguments().getString("liveRunId"))
    private val chatCalls = AtomicInteger()
    private val directCalls = AtomicInteger()
    private val followsDone = AtomicInteger()

    @Test fun scriptedWalk() = paid("scriptedWalk", SCRIPTED_CAP) { account, model ->
        val socket = FakeLiveTransport()
        val shell = TemplateShell(ShellFixture("live-walk"), robot, socket)
        val rows = JSONArray()
        var at = 100L
        /** The person says [text] as the piece [piece], the classifier answers it with [answers], and the voice hands it over as [id]. */
        fun say(text: String, piece: String, id: String, vararg answers: Triple<String, String, Double>): Long {
            note("SAY $id: $text ${answers.joinToString { "${it.first}=${it.second}@${it.third}" }}")
            socket.emit(inputDelta(text, at, at + 500, piece))
            if (answers.isNotEmpty()) socket.emit(liveDecision(piece, true, *answers))
            val end = SystemClock.elapsedRealtime()
            socket.emit(liveDelegation(id, at + 600))
            at += 2_000
            return end
        }
        fun acceptOn() = socket.sentOf("session.update").lastOrNull()?.getJSONObject("session")?.getJSONArray("triggers")
            ?.toString()?.contains("\"$ACCEPT\"") == true
        try {
            shell.live(logged(account, model, SCRIPTED_CAP)) { _, shellModel, _ ->
                // 1. A direct request on an empty stage.
                val direct = say(KITE, "p1", "d1")
                val kite = visibleNew(shellModel, null, 60_000)
                rows.put(row("direct", KITE, direct, kite, shellModel))
                waitFor(60_000) { shell.messages(shellModel).lastOrNull()?.status !in unfinishedStatuses }
                // 2. A question about the shown stop: the routing step lists the next stop with its bridge sentence and may offer it.
                var thoughts = socket.thinking().size
                say(WHY, "p2", "d2")
                var offered = waitFor(60_000) { acceptOn() }
                if (!offered) {
                    thoughts = socket.thinking().size
                    say(MORE, "p2b", "d2b")
                    offered = waitFor(60_000) { acceptOn() }
                }
                val offer = socket.thinking().drop(thoughts).lastOrNull { it.second.startsWith(MARK) }?.second
                rows.put(JSONObject().put("step", "offer").put("offered", offered).put("text", offer ?: JSONObject.NULL))
                if (!offered) return@live
                // 3. «Да»: the fast yes opens the offered view with no routing call.
                val shownBefore = shellModel.stageToolId
                val yes = say("Да", "p3", "d3", classified(USER_COMMAND, ACCEPT, 0.9))
                val view = visibleNew(shellModel, shownBefore, 30_000)
                rows.put(row("yes", "Да", yes, view, shellModel))
                // 4. One spoken action: the last step of the stepped screen. It ends the walk, so the held offer of the next stop goes out.
                val action = say(STEP, "p4", "d4", classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.8))
                val said = waitFor(10_000) { socket.commentary().any { it.first == "d4" } }
                waitFor(10_000) { acceptOn() }
                rows.put(JSONObject().put("step", "action").put("words", STEP).put("commentary", said)
                    .put("ms", if (said) SystemClock.elapsedRealtime() - action else JSONObject.NULL)
                    .put("text", socket.commentary().lastOrNull { it.first == "d4" }?.second ?: JSONObject.NULL))
                // 5. «Дальше» while the offer of the next stop waits.
                val stopBefore = shellModel.stageToolId
                val next = say("Дальше", "p5", "d5", classified(USER_COMMAND, "next", 0.9))
                val stop = visibleNew(shellModel, stopBefore, 30_000)
                rows.put(row("next", "Дальше", next, stop, shellModel))
                waitFor(5_000) { false }
            }
        } finally {
            shell.remove()
            File(directory, "walk.json").writeText(JSONObject().put("rows", rows).put("chatCalls", chatCalls.get())
                .put("directCalls", directCalls.get()).put("thinking", JSONArray(socket.thinking().map { it.second }))
                .put("commentary", JSONArray(socket.commentary().map { "${it.first}: ${it.second}" })).toString(2))
        }
        "rows ${rows.length()}"
    }

    /**
     * The paid walk of the views job (checks of part 1): the path `space.paths.galaxy_to_leaf` of the real base, with its 3D scenes listed as on
     * a phone that runs them. A direct open of a stop gets no offer (paths design 6.2: the views list the next stop when a stop shows). So the
     * walk is: the Milky Way request, a question that the voice answers alone (the fault of Alpha 42: the follow call must keep the stop, and
     * the host offers the next stop), «да», a second such question (the offer keeps waiting), and «дальше» with the answer of the wording
     * check (none at 0.47), which the routing step judges. Its `walk.json` holds the stop of each step and the times.
     */
    @Test fun galaxyWalk() = paid("galaxyWalk", SCRIPTED_CAP, ::useRealBase) { account, model ->
        val socket = FakeLiveTransport()
        val shell = TemplateShell(ShellFixture("live-walk"), robot, socket)
        val rows = JSONArray()
        var at = 100L
        fun say(text: String, piece: String, id: String, vararg answers: Triple<String, String, Double>): Long {
            note("SAY $id: $text ${answers.joinToString { "${it.first}=${it.second}@${it.third}" }}")
            socket.emit(inputDelta(text, at, at + 500, piece))
            if (answers.isNotEmpty()) socket.emit(liveDecision(piece, true, *answers))
            val end = SystemClock.elapsedRealtime()
            socket.emit(liveDelegation(id, at + 600))
            at += 2_000
            return end
        }
        fun updates() = socket.sentOf("session.update").size
        fun acceptOn() = socket.sentOf("session.update").lastOrNull()?.getJSONObject("session")?.getJSONArray("triggers")
            ?.toString()?.contains("\"$ACCEPT\"") == true
        fun offerText() = socket.thinking().lastOrNull { it.second.startsWith(MARK) }?.second
        try {
            shell.live(logged(account, model, SCRIPTED_CAP)) { _, shellModel, _ ->
                fun finished() = waitFor(60_000) { shell.messages(shellModel).lastOrNull()?.status !in unfinishedStatuses }
                fun stop() = shellModel.stopEntry(shellModel.stageToolId) ?: JSONObject.NULL
                /** A question that the voice answers alone: the follow call keeps the stop (O8, O9), and an offer of the next stop waits after it. */
                fun question(step: String, words: String, reply: String) {
                    val shown = shellModel.stageToolId
                    val follows = followsDone.get()
                    note("VOICE ONLY: $words")
                    val asked = SystemClock.elapsedRealtime()
                    socket.emit(inputDelta(words, at, at + 500))
                    socket.emit(outputDelta(reply, at + 700, at + 1_200))
                    socket.emit(outputAudio(1, LIVE_RATE * 6 / 10))
                    at += 2_000
                    val followed = waitFor(60_000) { followsDone.get() > follows }
                    val followMs = SystemClock.elapsedRealtime() - asked
                    val offered = waitFor(10_000) { acceptOn() }
                    val offerMs = SystemClock.elapsedRealtime() - asked
                    waitFor(2_000) { false }
                    rows.put(JSONObject().put("step", step).put("words", words).put("follow", followed)
                        .put("followMs", if (followed) followMs else JSONObject.NULL).put("offerMs", if (offered) offerMs else JSONObject.NULL)
                        .put("sameStop", shellModel.stageToolId == shown).put("stop", stop()).put("offerWaits", acceptOn())
                        .put("text", offerText() ?: JSONObject.NULL))
                }
                // 1. The direct request of the first stop.
                val direct = say(GALAXY, "p1", "d1")
                val galaxy = visibleNew(shellModel, null, 60_000)
                finished()
                rows.put(row("direct", GALAXY, direct, galaxy, shellModel).put("stop", stop()).put("offerWaits", acceptOn()))
                // 2. A question about the galaxy that the voice answers alone: the stop stays, and the host offers the Solar System.
                question("question1", GALAXY_HOW_MANY, GALAXY_HOW_MANY_ANSWER)
                if (!acceptOn()) return@live
                // 3. «Да»: the fast yes opens the next stop, and the host offers the stop after it.
                val before = shellModel.stageToolId
                val sent = updates()
                val yes = say("Да", "p3", "d3", classified(USER_COMMAND, ACCEPT, 0.9))
                val solar = visibleNew(shellModel, before, 30_000)
                finished()
                val reoffered = waitFor(30_000) { updates() >= sent + 2 && acceptOn() }
                rows.put(row("yes", "Да", yes, solar, shellModel).put("stop", stop()).put("offerWaits", reoffered).put("text", offerText() ?: JSONObject.NULL))
                // 4. A second question that the voice answers alone: the offer that waits stays.
                question("question2", GALAXY_WHY, GALAXY_WHY_ANSWER)
                // 5. «Дальше» while the offer of the next stop waits, with the answer of the wording check: the routing step judges.
                val next = say("Дальше", "p5", "d5", classified(USER_COMMAND, "none", 0.47))
                val earth = visibleNew(shellModel, shellModel.stageToolId, 60_000)
                finished()
                rows.put(row("next", "Дальше", next, earth, shellModel).put("stop", stop()))
                waitFor(5_000) { false }
            }
        } finally {
            shell.remove()
            File(directory, "walk.json").writeText(JSONObject().put("rows", rows).put("chatCalls", chatCalls.get())
                .put("directCalls", directCalls.get()).put("thinking", JSONArray(socket.thinking().map { it.second }))
                .put("commentary", JSONArray(socket.commentary().map { "${it.first}: ${it.second}" })).toString(2))
        }
        "rows ${rows.length()}"
    }

    /** The same walk with recorded speech and the real GPT-Live (one talk with the real voice). */
    @Test fun realVoiceWalk() = paid("realVoiceWalk", VOICE_CAP) { account, model ->
        voiceTalk(account, model, "walk", listOf(KITE, WHY, "Да.", STEP, "Дальше."))
    }

    /**
     * The galaxy walk of [galaxyWalk] with recorded speech and the real GPT-Live: the one talk with the real voice of the views job. The voice
     * answers the two questions alone or hands them off: `walk.log` holds each follow call.
     */
    @Test fun realVoiceGalaxy() = paid("realVoiceGalaxy", VOICE_CAP, ::useRealBase) { account, model ->
        voiceTalk(account, model, "galaxy", listOf(GALAXY, GALAXY_HOW_MANY, "Да.", GALAXY_WHY, "Дальше."))
    }

    /** One talk with the real voice: the recorded phrase `<name>-<n>` for each of [lines]. */
    private fun voiceTalk(account: AiAccount, model: String, name: String, lines: List<String>): String {
        val socket = OkHttpLiveTransport()
        val transport = LiveTransport { url, key, listener -> check(key == MARKER); socket.connect(url, account.key, listener) }
        val steps = lines.mapIndexed { index, words -> probe("$name-${index + 1}", words) }
        return try {
            val report = DialogueRun(Dialogue(name, steps, maxCalls = VOICE_CAP, voiceCapMs = VOICE_CAP_MS), directory, "live", "dialogue.json")
                .run(transport, logged(account, model, VOICE_CAP), Endpoints.PRODUCTION)
            "${report.getJSONArray("steps").length()} steps, ${report.opt("voiceSeconds")} voice seconds"
        } finally {
            val leaked = directory.listFiles().orEmpty().filter { it.isFile && it.extension in setOf("json", "log") }
                .filter { account.key in it.readText() }.map { it.name }
            if (leaked.isNotEmpty()) throw AssertionError("A record holds the key: $leaked")
        }
    }

    /** The walk base, the real direct call with the run key, and the counts of the calls around [run]. */
    private fun paid(method: String, cap: Int, base: () -> Unit = ::useWalkBase, run: (AiAccount, String) -> String) =
        liveCheck("LiveWalkCheckTest#$method", missing = { account -> "The walk uses OpenAI.".takeIf { account.provider != AiProvider.OPENAI } },
            model = { it.liveChatModel() }) { account, model ->
            // The plan step, and so the kind screen, runs only with the first chat model of the provider.
            check(model == AiProvider.OPENAI.profile.chatModels.first()) { "The walk needs the first chat model." }
            check(directory.isDirectory || directory.mkdirs())
            val decide = ViewDecider.decide
            base()
            ViewDecider.decide = { _, words, views, session ->
                if (chatCalls.get() + directCalls.incrementAndGet() > cap) null
                else try { decide(account.key, words, views, session).also { note("DIRECT $words -> $it") } }
                catch (failure: Exception) { note("DIRECT $words FAILURE ${failure::class.simpleName}"); throw failure }
            }
            try { run(account, checkNotNull(model)) + ", chat calls ${chatCalls.get()}, direct calls ${directCalls.get()} of $cap" }
            finally {
                note("CALLS chat=${chatCalls.get()} direct=${directCalls.get()}")
                ViewDecider.decide = decide
                ContentBase.use(null)
                LibrarySearch.use(null)
                ThreeSceneWebView.testFloor = null
            }
        }

    /** The base of the app, with its 3D scenes: the test emulators have WebView 133, and the scenes run there. */
    private fun useRealBase() { ThreeSceneWebView.testFloor = "133.0.0.0" }

    /** The test base with [SKY_WALK], and the word search of it. No stored scene: the emulator runs none. */
    private fun useWalkBase() {
        val test = testContentBase()
        val catalog = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open("content/catalog.json")
            .use { it.readBytes().decodeToString() })
        catalog.getJSONArray("entries").put(JSONObject(SKY_WALK))
        val base = ContentBase(catalog.toString()) { path -> checkNotNull(test.open(path)) { path } }
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { false }))
    }

    /** The real chat of [account], which counts each HTTP call, refuses each over [cap], and writes each routing reply to `walk.log`. */
    private fun logged(account: AiAccount, model: String, cap: Int): ChatProvider {
        val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { model },
            onHttpCall = { if (chatCalls.incrementAndGet() + directCalls.get() > cap) throw CloudFailure("walk_cap", "The walk used its calls.") })
        return object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                check(key == MARKER)
                val started = SystemClock.elapsedRealtime()
                if (request.follow) note("FOLLOW CALL")
                note("CALL stage=${request.generationStage} decision=${request.chatDecision} follow=${request.follow} views=${request.views.map { it.id }} " +
                    "offered=${request.offered} waiting=${request.waitingOffer} last=${request.turns.lastOrNull()?.text?.take(120)?.replace('\n', ' ')}")
                try {
                    cloud.respond(account.key, request, session) { event ->
                        if (event is CloudEvent.RoundComplete && request.chatDecision) note("  REPLY ${event.text.take(800).replace('\n', ' ')}")
                        emit(event)
                    }
                    note("  END ${SystemClock.elapsedRealtime() - started} ms")
                    if (request.follow) followsDone.incrementAndGet()
                } catch (failure: Throwable) {
                    note("  FAILURE ${failure::class.simpleName} ${(failure as? CloudFailure)?.code}")
                    throw failure
                }
            }
        }
    }

    /** A row of a step that opens a view: the time from the end of [words] to the first visible new stage app, and the head of its app file. */
    private fun row(step: String, words: String, end: Long, shown: Pair<Long, String?>?, model: ShellViewModel) = JSONObject().put("step", step)
        .put("words", words).put("ms", shown?.let { it.first - end } ?: JSONObject.NULL).put("head", shown?.second ?: JSONObject.NULL)
        .put("routingCalls", chatCalls.get()).put("stage", model.stageToolId ?: JSONObject.NULL)

    /** The time when the stage first shows an app other than [before] with its app file, and the first line of that file, or null. */
    private fun visibleNew(model: ShellViewModel, before: String?, ms: Long): Pair<Long, String?>? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            val id = model.stageToolId
            val record = id?.takeIf { it != before }?.let { shown -> model.tools.tools.find { it.id == shown } }
            if (record != null) return SystemClock.elapsedRealtime() to appFileOf(record)?.lineSequence()?.firstOrNull()
            SystemClock.sleep(20)
        }
        return null
    }

    private fun waitFor(ms: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) { if (condition()) return true; SystemClock.sleep(50) }
        return false
    }

    private fun note(line: String) = synchronized(this) { check(directory.isDirectory || directory.mkdirs()); File(directory, "walk.log").appendText(line + "\n") }

    private companion object {
        /** The key that [ShellFixture.install] saves. */
        const val MARKER = "alpha-test-only"
        const val SCRIPTED_CAP = 40
        const val VOICE_CAP = 45
        const val VOICE_CAP_MS = 300_000L
        const val KITE = "Покажи, как ветер поднимает змея."
        const val WHY = "А почему змей не падает?"
        const val MORE = "А что ещё можно посмотреть?"
        const val STEP = "Покажи третий шаг."
        const val GALAXY = "Покажи Млечный Путь."
        const val GALAXY_HOW_MANY = "А сколько в ней звёзд?"
        const val GALAXY_HOW_MANY_ANSWER = "Очень много: сотни миллиардов, и наше Солнце — одна из них."
        const val GALAXY_WHY = "А почему планеты не падают на Солнце?"
        const val GALAXY_WHY_ANSWER = "Они быстро летят вбок, и Солнце только загибает их путь в круг."

        /** A path of four ready screens of the test base (paths design 6.1), written for this check only. */
        val SKY_WALK = """
            {"id": "test.paths.sky_walk", "kind": "path", "names": {"ru": ["прогулка по небу"], "en": ["walk across the sky"]},
             "line": {"ru": "Змей, Солнце, части суток и фазы Луны", "en": "A kite, the Sun, the parts of the day, and the Moon phases"},
             "words": {"ru": ["небо"], "en": ["sky"]}, "topics": ["test.paths"], "ages": [4, 9],
             "source": {"made": "written", "credit": "", "link": ""},
             "stops": [
              {"id": "kite", "entry": "test.screens.kite_wind", "domain": "physics",
               "bridge": {"ru": "Хочешь проследить путь Солнца по небу?", "en": "Do you want to follow the Sun across the sky?"}},
              {"id": "sky", "entry": "test.screens.sky_steps", "domain": "astronomy",
               "bridge": {"ru": "Хочешь посмотреть, как меняется небо от утра до ночи?", "en": "Do you want to see how the sky changes from morning to night?"}},
              {"id": "day", "entry": "space.sky.day_parts", "domain": "astronomy",
               "bridge": {"ru": "Хочешь посмотреть, как меняется Луна?", "en": "Do you want to see how the Moon changes?"}},
              {"id": "moon", "entry": "space.sky.moon_phases", "domain": "astronomy"}]}
        """.trimIndent()
    }
}
