package com.alpha.assistant.next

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
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.tools.three.ThreeSceneWebView
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.ShellViewModel
import com.alpha.assistant.ui.TemplateShell
import com.alpha.assistant.ui.unfinishedStatuses
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid checks of the next step (next-step plan, checks): the decision call on 20 situations, the idea call on 15 talks, the classifier on
 * 12 words after a hint (F3), and one scripted walk with the real models. Each method is one run of `run.py live-check`. Each records and
 * does not judge: the controller reads the counts. The records hold no key.
 */
class LiveNextStepCheckTest {
    private val directory: File get() = File(checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)),
        "live-check/" + InstrumentationRegistry.getArguments().getString("liveRunId"))
    private val calls = AtomicInteger()

    /** D1: 10 situations where one step fits and 10 where none fits, one Decisions call each, through the product input and questions. */
    @Test fun decisions() = liveCheck("LiveNextStepCheckTest#decisions", missing = ::openAiOnly, model = { ViewDecider.MODEL }) { account, _ ->
        val rows = JSONArray()
        var right = 0
        for (situation in SITUATIONS) {
            if (calls.get() >= DECISION_CAP) break
            val lines = situation.lines.mapIndexed { index, (topic, sentence) -> NextStepDecider.Line("c${index + 1}", topic, sentence) }
            val ids = lines.map { it.id }
            val input = NextStepDecider.input(situation.words, situation.stage, situation.rhythm, lines)
            calls.incrementAndGet()
            val answers = runBlocking { ViewDecider.answers(account.key, input, NextStepDecider.questions(ids), CloudSession()) }
            val picks = NextStepDecider.picks(answers, ids)
            val want = situation.fits?.let { "c${it + 1}" }
            val ok = picks.firstOrNull() == want
            if (ok) right++
            rows.put(JSONObject().put("words", situation.words).put("want", want ?: "none").put("picks", JSONArray(picks)).put("right", ok)
                .put("answers", answers?.let(::JSONArray) ?: JSONObject.NULL))
        }
        save("decisions.json", JSONObject().put("decisionsCalls", calls.get()).put("right", right).put("rows", rows))
        "right $right of ${rows.length()}, decisions calls ${calls.get()}"
    }

    /**
     * I1, C3, F1: 15 talks through the product request of the idea call, 5 of them on topics with no entry. Some talks have a profile, so
     * their request holds interest lines and liked topics from the search of the base. One request each, as the app sends it at the end of the
     * turn of the person (fix list 1): no answer text, on the fast tier. `ideas.md` lists each idea with the entry that its words name and the
     * entry that it keeps after the closeness check (fix list 4). `ideas.json` has the median time and the share of the talks whose ideas are
     * ready within [READY_MS].
     */
    @Test fun ideas() = liveCheck("LiveNextStepCheckTest#ideas", missing = ::openAiOnly, model = { it.liveChatModel() }) { account, _ ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        ThreeSceneWebView.testFloor = "133.0.0.0"
        try {
            val search = LibrarySearch.get(context).also { runBlocking { it.warm() } }
            val base = ContentBase.get(context)
            val rows = JSONArray()
            val text = StringBuilder("# Ideas of the paid idea check\n")
            fun language(question: String) = if (question.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.CYRILLIC }) "ru" else "en"
            // The liked topics of each talk come first: a check whose profiles find no liked entry would show no liked sentence, so it stops before a call.
            val likedOf = TALKS.map { talk ->
                val interest = talk.likes?.let { runBlocking { search.found(it, scenes = true) }.views.take(2).map { view -> view.id } }.orEmpty()
                NextCandidates.liked(base, interest, language(talk.question), null, emptySet(), emptySet(), 2)
            }
            check(likedOf.count { it.isNotEmpty() } >= 3) { "Only ${likedOf.count { it.isNotEmpty() }} talks have liked topics." }
            var failure: String? = null
            for ((index, talk) in TALKS.withIndex()) {
                if (calls.get() >= IDEA_CAP) break
                if (RERUN.isNotEmpty() && index + 1 !in RERUN) continue
                val liked = likedOf[index]
                val request = NextIdeas.request(listOf(CloudTurn("user", talk.question)), talk.stage, talk.lines, liked.map { it.second })
                calls.incrementAndGet()
                val started = SystemClock.elapsedRealtime()
                val answer = try { runBlocking { NextIdeas.ask(account.key, request, CloudSession(priority = true)) } }
                    catch (error: Exception) { failure = (error as? CloudFailure)?.code ?: error.javaClass.simpleName; null }
                val ms = SystemClock.elapsedRealtime() - started
                if (answer == null) { failure = failure ?: "no answer"; rows.put(JSONObject().put("question", talk.question).put("failure", failure)); break }
                val ideas = NextIdeas.parse(answer, liked = liked.size)
                val raw = runCatching { JSONObject(answer).getJSONArray("ideas").length() }.getOrDefault(0)
                val named = runBlocking { search.found(talk.question, scenes = true) }.views.take(NextCandidates.NEAR_VIEWS).map { it.id }
                text.append("\n## ${index + 1}. ${talk.question}\n\nStage: ${talk.stage ?: "none"}. Profile: ${talk.lines.joinToString(" | ").ifEmpty { "empty" }}. ")
                    .append("Liked: ${liked.joinToString(" | ") { "${it.first}: ${it.second}" }.ifEmpty { "none" }}. ")
                    .append("Entries that the question names: ${named.joinToString().ifEmpty { "none" }}. Kept ${ideas.size} of $raw, $ms ms.\n\n")
                val rowIdeas = JSONArray()
                for (idea in ideas) {
                    val named = liked.getOrNull(idea.liked - 1)?.first ?: runBlocking { search.found("${idea.topic}. ${idea.request}", scenes = true) }.views.firstOrNull()?.id
                    val line = named?.let { NextCandidates.text(base.entry(it)?.opt("line"), language(talk.question)) }
                    val closeness = line?.let { runBlocking { NextCandidates.closeness(context, "${idea.sentence} ${idea.request}", it) } }
                    val entry = runBlocking { NextCandidates.bind(context, base, search, idea, liked.getOrNull(idea.liked - 1)?.first, language(talk.question)) }
                    val bound = when { named == null -> "no entry"; entry == null -> "$named dropped at %.2f".format(closeness ?: 0.0); else -> "$entry kept at %.2f".format(closeness) }
                    text.append("- ${idea.topic} (${if (idea.liked > 0) "liked ${idea.liked}" else "own"}, $bound): «${idea.sentence}» Request: «${idea.request}»\n")
                    rowIdeas.put(JSONObject().put("topic", idea.topic).put("sentence", idea.sentence).put("request", idea.request)
                        .put("liked", idea.liked).put("named", named ?: JSONObject.NULL).put("closeness", closeness ?: JSONObject.NULL)
                        .put("entry", entry ?: JSONObject.NULL).put("question", NextIdeas.isQuestion(idea.sentence)))
                }
                rows.put(JSONObject().put("question", talk.question).put("noEntryTopic", talk.noEntry).put("liked", JSONArray(liked.map { it.second }))
                    .put("named", JSONArray(named)).put("raw", raw).put("ms", ms).put("ideas", rowIdeas).put("answer", answer))
            }
            val times = (0 until rows.length()).mapNotNull { rows.getJSONObject(it).optLong("ms").takeIf { ms -> ms > 0 } }.sorted()
            val median = times.getOrNull(times.size / 2) ?: 0L
            val ready = times.count { it <= READY_MS }
            val likedOffered = likedOf.sumOf { it.size }
            val likedUsed = (0 until rows.length()).sumOf { index ->
                rows.getJSONObject(index).optJSONArray("ideas")?.let { list -> (0 until list.length()).count { list.getJSONObject(it).optInt("liked") > 0 } } ?: 0
            }
            text.append("\nMedian $median ms. Ready within $READY_MS ms: $ready of ${times.size}. Liked topics used: $likedUsed of $likedOffered.\n")
            save("ideas.md", text.toString())
            save("ideas.json", JSONObject().put("requests", calls.get()).put("failure", failure ?: JSONObject.NULL).put("medianMs", median)
                .put("readyWithin", READY_MS).put("ready", ready).put("likedOffered", likedOffered).put("likedUsed", likedUsed).put("rows", rows))
            check(failure == null) { "The idea call failed: $failure" }
            "talks ${rows.length()}, requests ${calls.get()}, median $median ms, ready $ready, liked used $likedUsed of $likedOffered"
        } finally {
            ThreeSceneWebView.testFloor = null
        }
    }

    /**
     * F3 and Alpha 46, B1: after each of the [HINTS] of six subjects, 2 phrases that follow it, 2 about another thing, and 2 that refuse it: 36
     * phrases that no prompt example has, one Decisions call each with the triggers of the waiting hint. The offer answer is the question
     * [LiveProtocol.USER_OFFER], or the command question of the triggers before Alpha 46. Accept counts from [ACCEPT_MIN] (fix list 3), and a
     * phrase of more than [ACCEPT_WORDS] words takes no hint, as in the bridge. `taken` counts each kind that the bridge would take.
     */
    @Test fun hintWords() = liveCheck("LiveNextStepCheckTest#hintWords", missing = ::openAiOnly, model = { ViewDecider.MODEL }) { account, _ ->
        hintCheck(account, HINTS)
    }

    /**
     * Alpha 46, B1: the check of [hintWords] on [FRESH_HINTS], six other subjects. Its two paid runs measured offer texts that took fewer
     * follows on [HINTS] and were removed. With the shipped text, only its follows ran ([followsFresh]).
     */
    @Test fun hintWordsFresh() = liveCheck("LiveNextStepCheckTest#hintWordsFresh", missing = ::openAiOnly, model = { ViewDecider.MODEL }) { account, _ ->
        hintCheck(account, FRESH_HINTS)
    }

    /**
     * Alpha 46, B1, round 2: 8 lone short yeses, each after a hint of [HINTS] or [FRESH_HINTS]. Each must be taken at once. A text that
     * framed the offer as a yes-or-no question took 1 of 8 with no end marks, and was removed. The shipped text took 5 of 8 with end marks
     * (round 3): «Давай.», «Угу.», and «Ок.» pass. This check is open.
     */
    @Test fun loneYes() = liveCheck("LiveNextStepCheckTest#loneYes", missing = ::openAiOnly, model = { ViewDecider.MODEL }) { account, _ ->
        hintCheck(account, LONE_YES)
    }

    /** Alpha 46, B1, round 3: the 12 follows of [FRESH_HINTS] alone. The shipped text took 9 of 12. */
    @Test fun followsFresh() = liveCheck("LiveNextStepCheckTest#followsFresh", missing = ::openAiOnly, model = { ViewDecider.MODEL }) { account, _ ->
        hintCheck(account, FRESH_HINTS.map { hint -> Hint(hint.subject, hint.text, hint.phrases.filter { it.second == FOLLOW }) })
    }

    private fun hintCheck(account: AiAccount, hints: List<Hint>): String {
        val rows = JSONArray()
        val taken = HashMap<String, Int>()
        val refused = HashMap<String, Int>()
        val stepped = HashMap<String, Int>()
        var right = 0
        for (hint in hints) {
            val questions = LiveProtocol.triggers(hint.text).getJSONObject(0).getJSONObject("decisions").getJSONArray("questions")
            for ((words, want) in hint.phrases) {
                if (calls.get() >= HINT_CAP) break
                calls.incrementAndGet()
                val answers = runBlocking { ViewDecider.answers(account.key, words, questions, CloudSession()) }
                fun of(name: String) = answers?.find { it.optString("name") == name }
                val offer = of(LiveProtocol.USER_OFFER) ?: of(LiveProtocol.USER_COMMAND)
                val confidence = offer?.optDouble("confidence", 0.0) ?: 0.0
                val short = words.split(' ', ',', '.', '!', '?').count { word -> word.any(Char::isLetterOrDigit) } <= ACCEPT_WORDS
                // On a stepped scene, a step command wins over the offer in the bridge (Alpha 46, B), and an offer often follows a walk.
                val step = of(LiveProtocol.USER_COMMAND)?.takeIf { it.optDouble("confidence", 0.0) >= COMMAND_MIN }?.optString("choice") in STEP_COMMANDS
                val got = when {
                    step -> STEP
                    offer?.optString("choice") == LiveProtocol.ACCEPT && confidence >= ACCEPT_MIN && short -> FOLLOW
                    offer?.optString("choice") == LiveProtocol.REFUSE && confidence >= ACCEPT_MIN -> REFUSE
                    else -> PASS
                }
                if (got == want) right++
                if (got == FOLLOW) taken.merge(want, 1, Int::plus)
                if (got == STEP) stepped.merge(want, 1, Int::plus)
                if (got == REFUSE) refused.merge(want, 1, Int::plus)
                rows.put(JSONObject().put("subject", hint.subject).put("words", words).put("want", want).put("got", got).put("right", got == want)
                    .put("answers", answers?.let(::JSONArray) ?: JSONObject.NULL))
            }
        }
        fun counts(map: Map<String, Int>) = JSONObject().apply { listOf(FOLLOW, PASS, REFUSE).forEach { put(it, map[it] ?: 0) } }
        save("hint-words.json", JSONObject().put("decisionsCalls", calls.get()).put("right", right).put("taken", counts(taken))
            .put("refused", counts(refused)).put("steps", counts(stepped)).put("rows", rows))
        return "right $right of ${rows.length()}, taken ${counts(taken)}, refused ${counts(refused)}, steps ${counts(stepped)}, decisions calls ${calls.get()}"
    }

    /**
     * The scripted walk with the real models (no voice cost): a question on a topic with no entry on the hand-off, its offer of two, a pick, a
     * question that the voice answers alone (F4: the answer of the pick has no offer), its offer of one, a refusal, and a pause. The voice is
     * scripted: it plays the audio of each text for the time of [speechMs]. `walk.json` holds the time from the end of each answer to its offer
     * sentence, and `walk.log` each call. At most [WALK_CAP] model requests and [WALK_DECISIONS] Decisions calls.
     */
    @Test fun walk() = liveCheck("LiveNextStepCheckTest#walk", missing = ::openAiOnly, model = { it.liveChatModel() }) { account, model ->
        // The plan step, and so the kind screen, runs only with the first chat model of the provider.
        check(model == AiProvider.OPENAI.profile.chatModels.first()) { "The walk needs the first chat model." }
        modelCap = WALK_CAP
        decisionCap = WALK_DECISIONS
        ThreeSceneWebView.testFloor = "133.0.0.0"
        val ask = NextIdeas.ask
        val decide = NextStepDecider.decide
        val direct = ViewDecider.decide
        NextIdeas.ask = { _, request, session -> counted("IDEAS") { ask(account.key, request, session) }.also { note("  IDEAS ${it?.take(600)}") } }
        // The walk needs an offer of two and then an offer of one: the first decision gets a second pick and the second keeps one. The paid
        // decision check measures the picks of the model, and walk.log keeps them.
        val decided = AtomicInteger()
        NextStepDecider.decide = { _, input, ids, session ->
            counted("DECISION", decision = true) { decide(account.key, input, ids, session) }?.let { picks ->
                note("  PICKS of the model $picks")
                when (decided.incrementAndGet()) { 1 -> (picks + ids).distinct().take(2); 2 -> (picks + ids).distinct().take(1); else -> picks }
            }
        }
        ViewDecider.decide = { _, words, views, session -> counted("DIRECT $words", decision = true) { direct(account.key, words, views, session) } }
        val socket = FakeLiveTransport()
        val robot = ShellRobot("next-walk")
        val shell = TemplateShell(ShellFixture("next-walk"), robot, socket)
        val rows = JSONArray()
        try {
            val microphone = FakeLiveAudio(realTime = true)
            shell.live(logged(account, checkNotNull(model)), audio = microphone) { _, shellModel, _ ->
                val voice = Voice(socket, microphone, shellModel)
                /**
                 * A question and its offer: the time from the end of the spoken answer to the offer sentence. With [reply], the voice answers
                 * alone, else the question goes on the hand-off [id].
                 */
                fun question(step: String, words: String, id: String, reply: String? = null) {
                    val phrase = SystemClock.elapsedRealtime()
                    val end = if (reply != null) voice.voiceOnly(words, reply) else { voice.say(words, id); voice.spoken(id) }
                    voice.finished()
                    val offered = waitFor(30_000) { voice.speakNew(); voice.acceptOn() }
                    val offerAt = SystemClock.elapsedRealtime()
                    rows.put(JSONObject().put("step", step).put("words", words)
                        .put("answerStartMs", voice.saidAt[id]?.takeIf { reply == null }?.let { it - phrase } ?: JSONObject.NULL)
                        .put("offerAfterAnswerEndMs", if (offered && end != null) offerAt - end else JSONObject.NULL).put("two", offered && voice.pickOn())
                        .put("offer", if (offered) voice.lastOffer() else JSONObject.NULL)
                        .put("stage", shellModel.stageToolId ?: JSONObject.NULL).put("calls", calls.get()).put("decisionCalls", decisionCalls.get()))
                }
                // 1. A question on a topic with no entry, and its offer.
                question("question1", FIRST_QUESTION, "d1")
                if (!voice.acceptOn()) return@live
                // 2. The pick, after the voice said the offer: the first option of an offer of two by name, else the yes to the one option.
                waitFor(speechMs(voice.lastOffer()) + 500) { voice.speakNew(); false }
                val two = voice.pickOn()
                val shown = shellModel.stageToolId
                val pickAt = if (two) voice.say("Давай первое", "d2", classified(LiveProtocol.USER_PICK, "1", 0.9))
                    else voice.say("Давай", "d2", classified(LiveProtocol.USER_OFFER, LiveProtocol.ACCEPT, 0.9))
                val opened = waitFor(90_000) { voice.speakNew(); shellModel.stageToolId != shown && shellModel.stageToolId != null }
                voice.finished()
                rows.put(JSONObject().put("step", "pick").put("two", two).put("opened", opened).put("ms", SystemClock.elapsedRealtime() - pickAt)
                    .put("stage", shellModel.stageToolId ?: JSONObject.NULL).put("offerAfter", voice.acceptOn()).put("calls", calls.get()))
                waitFor(5_000) { voice.speakNew(); false }
                // 3. A question between the pick and the next offer (F4), and its offer.
                question("question2", SECOND_QUESTION, "d3", SECOND_ANSWER)
                if (!voice.acceptOn()) return@live
                // 4. A refusal after the voice said the offer: the routing step answers, and the answer ends with no offer (F4).
                waitFor(speechMs(voice.lastOffer()) + 500) { voice.speakNew(); false }
                voice.say("Не надо", "d4", classified(LiveProtocol.USER_OFFER, LiveProtocol.REFUSE, 0.9))
                voice.spoken("d4")
                voice.finished()
                waitFor(8_000) { voice.speakNew(); voice.acceptOn() }
                rows.put(JSONObject().put("step", "refusal").put("offerAfter", voice.acceptOn())
                    .put("answer", socket.commentary().lastOrNull { it.first == "d4" }?.second ?: JSONObject.NULL).put("calls", calls.get()))
                // 5. A pause: nothing more goes to the voice.
                val sent = socket.thinking().size + socket.commentary().size
                waitFor(10_000) { voice.speakNew(); false }
                rows.put(JSONObject().put("step", "pause").put("newTexts", socket.thinking().size + socket.commentary().size - sent))
            }
        } finally {
            NextIdeas.ask = ask
            NextStepDecider.decide = decide
            ViewDecider.decide = direct
            ThreeSceneWebView.testFloor = null
            shell.remove()
            save("walk.json", JSONObject().put("rows", rows).put("calls", calls.get()).put("decisionCalls", decisionCalls.get())
                .put("thinking", JSONArray(socket.thinking().map { it.second }))
                .put("commentary", JSONArray(socket.commentary().map { "${it.first}: ${it.second}" })))
        }
        "rows ${rows.length()}, calls ${calls.get()} of $WALK_CAP, decisions ${decisionCalls.get()} of $WALK_DECISIONS"
    }

    /**
     * Fix list 3: a question about the hinted thing that the classifier misses, with the real routing step. The idea call and the decision
     * are scripted: one idea about the ready screen of animal body coverings, picked with no call. The first question goes to the real
     * routing step, and the question about the coverings gets no classifier answer. Expected: the hinted view or a screen about it opens, and
     * the profile records TAKEN for the entry. At most [FALLBACK_CAP] model requests and [FALLBACK_DECISIONS] Decisions calls.
     */
    @Test fun fallback() = liveCheck("LiveNextStepCheckTest#fallback", missing = ::openAiOnly, model = { it.liveChatModel() }) { account, model ->
        check(model == AiProvider.OPENAI.profile.chatModels.first()) { "The check needs the first chat model." }
        modelCap = FALLBACK_CAP
        decisionCap = FALLBACK_DECISIONS
        val ask = NextIdeas.ask
        val decide = NextStepDecider.decide
        val direct = ViewDecider.decide
        val ideas = AtomicInteger()
        NextIdeas.ask = { _, _, _ -> if (ideas.incrementAndGet() == 1) COVERS_IDEAS else """{"ideas": []}""" }
        NextStepDecider.decide = { _, _, ids, _ -> ids.take(1) }
        ViewDecider.decide = { _, words, views, session -> counted("DIRECT $words", decision = true) { direct(account.key, words, views, session) } }
        val socket = FakeLiveTransport()
        val robot = ShellRobot("next-fallback")
        val shell = TemplateShell(ShellFixture("next-fallback"), robot, socket)
        val result = JSONObject()
        try {
            val microphone = FakeLiveAudio(realTime = true)
            shell.live(logged(account, checkNotNull(model)), audio = microphone) { _, shellModel, _ ->
                val voice = Voice(socket, microphone, shellModel)
                voice.say(FIRST_QUESTION, "d1")
                voice.spoken("d1")
                voice.finished()
                val offered = waitFor(30_000) { voice.speakNew(); voice.acceptOn() }
                result.put("offer", if (offered) voice.lastOffer() else JSONObject.NULL)
                if (!offered) return@live
                waitFor(speechMs(voice.lastOffer()) + 500) { voice.speakNew(); false }
                val shown = shellModel.stageToolId
                // The classifier gives no answer for this turn: the turn passes the hint, and the routing step lists its ready view.
                voice.say(COVERS_QUESTION, "d2")
                voice.spoken("d2")
                voice.finished()
                waitFor(10_000) { voice.speakNew(); false }
                val stage = shellModel.stageToolId?.let { id -> shellModel.tools.tools.find { it.id == id } }
                val events = runBlocking { shellModel.interests.events(renew = false) }
                result.put("stageChanged", shellModel.stageToolId != shown).put("stage", stage?.let { com.alpha.assistant.tools.ShownScreen.of(it)?.title } ?: JSONObject.NULL)
                    .put("entry", shellModel.viewEntry(shellModel.stageToolId) ?: JSONObject.NULL)
                    .put("answer", socket.commentary().lastOrNull { it.first == "d2" }?.second ?: JSONObject.NULL)
                    .put("events", JSONArray(events.filter { it.kind != EventKind.QUESTION }.map { "${it.kind} ${it.ref} ${it.text}" }))
                    .put("taken", events.any { it.kind == EventKind.TAKEN && it.ref == COVERS_ENTRY })
            }
        } finally {
            NextIdeas.ask = ask
            NextStepDecider.decide = decide
            ViewDecider.decide = direct
            shell.remove()
            save("fallback.json", result.put("calls", calls.get()).put("decisionCalls", decisionCalls.get())
                .put("thinking", JSONArray(socket.thinking().map { it.second }))
                .put("commentary", JSONArray(socket.commentary().map { "${it.first}: ${it.second}" })))
        }
        "taken ${result.optBoolean("taken")}, stage ${result.opt("stage")}, calls ${calls.get()}, decisions ${decisionCalls.get()}"
    }

    /**
     * The scripted voice of a check with the real models: the person says words on the hand-off, and the voice says each new text of the host
     * for the time of [speechMs], so a walk through steps goes on and an offer waits for silence.
     */
    private inner class Voice(private val socket: FakeLiveTransport, private val microphone: FakeLiveAudio, private val model: ShellViewModel) {
        var at = 100L
        private var commentaries = 0
        private var thoughts = 0
        val saidAt = HashMap<String, Long>()
        private val saidEnd = HashMap<String, Long>()

        private fun triggers() = socket.sentOf("session.update").lastOrNull()?.getJSONObject("session")?.getJSONArray("triggers")?.toString().orEmpty()
        fun acceptOn() = "\"${LiveProtocol.USER_OFFER}\"" in triggers()
        fun pickOn() = LiveProtocol.USER_PICK in triggers()
        fun lastOffer() = socket.thinking().lastOrNull { it.second.startsWith(LiveProtocol.MARK) }?.second.orEmpty()

        /** The person says [words] with the classifier [answers], and the voice hands it over as [id]. Gives the uptime of the phrase end. */
        fun say(words: String, id: String, vararg answers: Triple<String, String, Double>): Long {
            note("SAY $id: $words")
            socket.emit(inputDelta(words, at, at + 500, "p$id"))
            if (answers.isNotEmpty()) socket.emit(liveDecision("p$id", true, *answers))
            val end = SystemClock.elapsedRealtime()
            socket.emit(liveDelegation(id, at + 600))
            at += 2_000
            return end
        }

        /** Plays [ms] of voiced audio in chunks of one second. */
        private fun audio(ms: Long) {
            var left = ms
            while (left > 0) { val chunk = minOf(left, 1_000L); socket.emit(outputAudio(1, (LIVE_RATE * chunk / 1_000).toInt())); left -= chunk }
        }

        private fun speak(text: String): Long {
            val words = text.removePrefix(LiveProtocol.MARK)
            val ms = speechMs(words)
            socket.emit(outputDelta(words.take(200), at, at + ms))
            audio(ms)
            at += ms + 500
            return ms
        }

        fun speakNew() {
            // The microphone sends a quiet block at each look, as on a phone, so the session sees the end of the playback.
            microphone.capture(ShortArray(LIVE_RATE / 50))
            val said = socket.commentary()
            while (commentaries < said.size) {
                val (id, text) = said[commentaries++]
                val now = SystemClock.elapsedRealtime()
                val ms = if (text.isNotBlank()) speak(text) else 0L
                if (saidAt.putIfAbsent(id, now) == null) saidEnd[id] = now + ms
            }
            val thought = socket.thinking()
            while (thoughts < thought.size) { val text = thought[thoughts++].second; if (text.isNotBlank()) speak(text) }
        }

        fun finished() = waitFor(90_000) { speakNew(); model.snapshot.selected?.messages?.lastOrNull()?.status !in unfinishedStatuses }

        /** The answer of the hand-off [id] reaches the voice, which says it. Gives the uptime when its speech ends, or null. */
        fun spoken(id: String): Long? {
            if (!waitFor(90_000) { speakNew(); id in saidAt }) return null
            return checkNotNull(saidEnd[id])
        }

        /** A question that the voice answers alone with [reply]. Gives the uptime when the reply ends. */
        fun voiceOnly(words: String, reply: String): Long {
            note("VOICE ONLY: $words")
            val ms = speechMs(reply)
            socket.emit(inputDelta(words, at, at + 500))
            socket.emit(outputDelta(reply, at + 700, at + 700 + ms))
            audio(ms)
            at += ms + 1_500
            return SystemClock.elapsedRealtime() + ms
        }
    }

    /** The model requests and the Decisions calls of a check, and the caps of the method that runs. */
    private val decisionCalls = AtomicInteger()
    private var modelCap = WALK_CAP
    private var decisionCap = WALK_DECISIONS

    /** One paid call of a walk: it counts, refuses each call over its cap, and writes its time to `walk.log`. */
    private suspend fun <T> counted(name: String, decision: Boolean = false, call: suspend () -> T): T? {
        val over = if (decision) decisionCalls.incrementAndGet() > decisionCap else calls.incrementAndGet() > modelCap
        if (over) { note("$name REFUSED: cap"); return null }
        val started = SystemClock.elapsedRealtime()
        return try { call().also { note("$name ${SystemClock.elapsedRealtime() - started} ms") } }
        catch (failure: Exception) { note("$name FAILURE ${failure::class.simpleName}"); throw failure }
    }

    /** The real chat of [account], which counts each HTTP call, refuses each over the model cap, and writes each routing reply to `walk.log`. */
    private fun logged(account: AiAccount, model: String): ChatProvider {
        val cloud = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { model },
            onHttpCall = { if (calls.incrementAndGet() > modelCap) throw CloudFailure("walk_cap", "The walk used its calls.") })
        return object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                check(key == MARKER)
                val started = SystemClock.elapsedRealtime()
                note("CALL stage=${request.generationStage} decision=${request.chatDecision} follow=${request.follow} views=${request.views.map { it.id }} " +
                    "last=${request.turns.lastOrNull()?.text?.take(120)?.replace('\n', ' ')}")
                try {
                    cloud.respond(account.key, request, session) { event ->
                        if (event is CloudEvent.RoundComplete && request.chatDecision) note("  REPLY ${event.text.take(800).replace('\n', ' ')}")
                        emit(event)
                    }
                    note("  END ${SystemClock.elapsedRealtime() - started} ms")
                } catch (failure: Throwable) {
                    note("  FAILURE ${failure::class.simpleName} ${(failure as? CloudFailure)?.code}")
                    throw failure
                }
            }
        }
    }

    private fun openAiOnly(account: AiAccount) = "The check uses OpenAI.".takeIf { account.provider != AiProvider.OPENAI }

    private fun waitFor(ms: Long, condition: () -> Boolean): Boolean {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) { if (condition()) return true; SystemClock.sleep(20) }
        return false
    }

    private fun save(name: String, value: Any) = File(directory, name).writeText(if (value is JSONObject) value.toString(2) else value.toString())

    private fun note(line: String) = synchronized(this) { File(directory, "walk.log").appendText(line + "\n") }

    /** A hint of the next step on [subject] and the phrases after it, each with the answer that it wants. */
    private class Hint(val subject: String, val text: String, val phrases: List<Pair<String, String>>)

    private class Situation(val words: String, val stage: String?, val lines: List<Pair<String, String>>, val fits: Int?, val rhythm: List<String> = emptyList())

    private class Talk(val question: String, val answer: String, val stage: String?, val lines: List<String> = emptyList(), val likes: String? = null,
        val noEntry: Boolean = false)

    private companion object {
        /** The key that [ShellFixture.install] saves. */
        const val MARKER = "alpha-test-only"
        const val DECISION_CAP = 60
        const val IDEA_CAP = 30
        /**
         * The talks of a partial rerun by number, or all with an empty list. Run ideas-3 used 4, 5, 10, 14, and 15: the talks whose ideas of
         * run ideas-2 said the usual answer again (the answer of each [Talk] is that reference, and the request does not send it).
         */
        val RERUN = emptyList<Int>()
        const val HINT_CAP = 40
        /** Fix list 2: 30 model requests and 10 Decisions calls for the walk and the fallback together. */
        const val WALK_CAP = 22
        const val WALK_DECISIONS = 7
        const val FALLBACK_CAP = 8
        const val FALLBACK_DECISIONS = 2
        const val COMMAND_MIN = 0.6
        /** The accept and refuse minimum while a hint waits (fix list 3, Alpha 46), and the longest phrase that takes a hint, as in the bridge. */
        const val ACCEPT_MIN = 0.5
        const val ACCEPT_WORDS = 6
        /** The time in which the ideas must be ready: an answer of 4 s and the wait of 3 s after it (fix list 1). */
        const val READY_MS = 7_000L
        const val SPEECH_MS = 2_000L
        /** The time of the scripted voice for each character: GPT-Live says about 15 characters of Russian in a second. */
        const val CHAR_MS = 65L
        /** The time that the scripted voice takes to say [text], at least [SPEECH_MS]. */
        fun speechMs(text: String) = maxOf(SPEECH_MS, text.length * CHAR_MS)
        const val FOLLOW = "follow"
        const val PASS = "pass"
        const val REFUSE = "refuse"
        /** A phrase that the command question hears as a step command, which the bridge prefers on a stepped scene. */
        const val STEP = "step"
        val STEP_COMMANDS = setOf("next", "continue", "back", "repeat", "go_to")
        const val FIRST_QUESTION = "Почему у зебры полоски?"
        const val SECOND_QUESTION = "А как устроен глаз?"
        const val SECOND_ANSWER = "Свет проходит через хрусталик и падает на сетчатку, а мозг собирает из этого картинку."
        const val HINT = "Кстати, у пчелы целых пять глаз, и их можно разглядеть поближе."
        /** The fallback (fix list 3): one idea about a ready screen of the base, and a question about it that names no hint word. */
        const val COVERS_ENTRY = "world.animals.body_covers"
        val COVERS_IDEAS = JSONObject().put("ideas", JSONArray().put(JSONObject().put("topic", "покровы животных")
            .put("sentence", "Кстати, у одних животных шерсть, у других перья или чешуя, и их можно сравнить.")
            .put("request", "Покажи, какими бывают покровы животных").put("liked", 0))).toString()
        const val COVERS_QUESTION = "А чем перья отличаются от чешуи?"

        /**
         * Fix list 3: phrases that no prompt example and no earlier check has. The first set (evidence hint-words-3) and this second set
         * (hint-words-4, with an instruction that named the kinds of the misses, then removed) each got 6 of 12: most short reactions and
         * put-offs are none, and the routing step then answers them.
         */
        val HINT_WORDS = listOf("Да, было бы здорово" to FOLLOW, "Ой, хочу!" to FOLLOW, "Мне любопытно" to FOLLOW, "А что видит каждый глаз?" to FOLLOW,
            "А как пчёлы зимуют?" to PASS, "Покажи вулкан" to PASS, "Расскажи сказку" to PASS, "Какой сегодня день?" to PASS,
            "В другой раз" to REFUSE, "Скучно" to REFUSE, "Давай не будем" to REFUSE, "Я пас" to REFUSE)

        /**
         * Alpha 46, B1: six hints of different subjects, each with 2 phrases that follow it (a short yes or a question about the hinted thing),
         * 2 about another thing (another part of the same subject, or a new topic), and 2 that refuse it. No phrase is an example of a prompt.
         */
        val HINTS = listOf(
            Hint("вулкан", "Кстати, внутри вулкана есть огромная камера с магмой, и её можно рассмотреть в разрезе.", listOf(
                "О, давай посмотрим" to FOLLOW, "А магма там очень горячая?" to FOLLOW,
                "А какой вулкан самый высокий?" to PASS, "Расскажи анекдот" to PASS,
                "Нет, спасибо" to REFUSE, "Это мне неинтересно" to REFUSE)),
            Hint("Луна", "Кстати, на Луне до сих пор видны следы астронавтов, и можно показать, как они выглядят.", listOf(
                "Ага, покажи" to FOLLOW, "А почему они не стёрлись?" to FOLLOW,
                "А сколько лететь до Марса?" to PASS, "Какая завтра погода?" to PASS,
                "Не сейчас" to REFUSE, "Давай лучше без этого" to REFUSE)),
            Hint("осьминог", "Кстати, у осьминога три сердца, и можно посмотреть, как они работают.", listOf(
                "Вау, хочу посмотреть" to FOLLOW, "Зачем ему столько сердец?" to FOLLOW,
                "А осьминоги умные?" to PASS, "Включи музыку" to PASS,
                "Неа" to REFUSE, "Мне про сердца скучно" to REFUSE)),
            Hint("поезд", "Кстати, у скоростного поезда особый нос, и можно посмотреть, как он режет воздух.", listOf(
                "Конечно!" to FOLLOW, "Покажи этот нос поближе" to FOLLOW,
                "А как поезд поворачивает на рельсах?" to PASS, "Почему самолёты летают?" to PASS,
                "Пропустим" to REFUSE, "Я устал, давай закончим" to REFUSE)),
            Hint("радуга", "Кстати, радугу можно увидеть даже в брызгах садового шланга, и это можно показать.", listOf(
                "Да, хочу!" to FOLLOW, "А какой цвет там первый?" to FOLLOW,
                "А почему трава зелёная?" to PASS, "Сколько будет семь на восемь?" to PASS,
                "Я это уже знаю" to REFUSE, "Мне это не нужно" to REFUSE)),
            Hint("пирамиды", "Кстати, пирамиды строили из огромных блоков, и можно посмотреть, как их поднимали.", listOf(
                "Интересно, давай" to FOLLOW, "А сколько весил один блок?" to FOLLOW,
                "А кто такой фараон?" to PASS, "Поставь будильник на семь" to PASS,
                "Не хочется" to REFUSE, "Потом как-нибудь" to REFUSE)),
        )

        /**
         * A lone short yes after each of 8 hints: the hints of [HINTS] and two of [FRESH_HINTS]. Each has a capital letter and an end mark, as
         * the input transcripts of GPT-Live write it.
         */
        val LONE_YES by lazy {
            listOf("Да.", "Ага.", "Давай.", "Хочу!", "Да, покажи.", "Yes.", "Угу.", "Ок.").zip(HINTS + FRESH_HINTS.take(2)) { word, hint ->
                Hint(hint.subject, hint.text, listOf(word to FOLLOW))
            }
        }

        /** Six other subjects for [hintWordsFresh], in the form of [HINTS]. */
        val FRESH_HINTS = listOf(
            Hint("кит", "Кстати, синий кит длиннее двух автобусов, и можно сравнить их рядом.", listOf(
                "Ой, давай сравним" to FOLLOW, "Насколько он длиннее автобуса?" to FOLLOW,
                "А акулы спят?" to PASS, "Сколько сейчас времени?" to PASS,
                "Не надо, спасибо" to REFUSE, "Скучновато" to REFUSE)),
            Hint("молния", "Кстати, молния горячее поверхности Солнца, и можно показать, как она бьёт в громоотвод.", listOf(
                "Покажи!" to FOLLOW, "А громоотвод правда спасает?" to FOLLOW,
                "А почему гром слышно позже?" to PASS, "Расскажи сказку" to PASS,
                "Нет, я боюсь молний" to REFUSE, "Как-нибудь в другой раз" to REFUSE)),
            Hint("муравьи", "Кстати, муравьи строят под землёй целые города, и можно заглянуть внутрь муравейника.", listOf(
                "Давай заглянем" to FOLLOW, "А где там живёт королева?" to FOLLOW,
                "А пауки тоже насекомые?" to PASS, "Поставь таймер на пять минут" to PASS,
                "Не люблю муравьёв" to REFUSE, "Хватит на сегодня" to REFUSE)),
            Hint("Сатурн", "Кстати, кольца Сатурна состоят из кусочков льда, и их можно рассмотреть вблизи.", listOf(
                "Хочу вблизи" to FOLLOW, "А какого размера эти льдинки?" to FOLLOW,
                "А на Марсе есть вода?" to PASS, "Как у тебя дела?" to PASS,
                "Не, давай не будем" to REFUSE, "Про кольца я уже знаю" to REFUSE)),
            Hint("часы", "Кстати, внутри механических часов крутятся десятки шестерёнок, и можно посмотреть, как они цепляются.", listOf(
                "Да, давай посмотрим" to FOLLOW, "А какая шестерёнка главная?" to FOLLOW,
                "А кто придумал календарь?" to PASS, "Включи свет" to PASS,
                "Это мне ни к чему" to REFUSE, "Не, мне лень" to REFUSE)),
            Hint("снежинка", "Кстати, у каждой снежинки шесть лучей, и можно посмотреть, как она растёт в облаке.", listOf(
                "Супер, показывай" to FOLLOW, "А почему именно шесть?" to FOLLOW,
                "А почему зимой холодно?" to PASS, "Сколько ног у паука?" to PASS,
                "Ой, нет" to REFUSE, "Не хочу про снег" to REFUSE)),
        )

        private val MATH = "дроби" to "Кстати, половину пиццы можно записать числом, и это легко показать."
        private val VOLCANO = "вулкан" to "А вулкан внутри устроен как труба с огнём, и это можно разглядеть."
        private val ROCKET = "ракета" to "Кстати, ракета летит, отталкивая газ назад, и это можно показать."
        private val PENGUIN = "пингвины" to "А пингвины ныряют глубже ста метров, и это можно увидеть."
        private val ALPHABET = "буквы алфавита" to "Кстати, в русском алфавите тридцать три буквы, и их можно разложить."

        val SITUATIONS = listOf(
            Situation("А почему у жирафа такая длинная шея?", "Жираф",
                listOf(VOLCANO, "сердце жирафа" to "Кстати, сердце жирафа весит больше десяти килограммов, и его можно показать.", MATH), 1),
            Situation("Как летают самолёты?", "Крыло самолёта",
                listOf(ALPHABET, PENGUIN, "полёт птицы" to "Птицы держатся в воздухе тем же крылом, и это можно сравнить."), 2),
            Situation("Почему Луна меняет форму?", "Фазы Луны",
                listOf("солнечное затмение" to "А иногда Луна закрывает само Солнце, и это можно показать.", MATH, PENGUIN), 0),
            Situation("Из чего состоит вода?", "Молекула воды",
                listOf(ROCKET, "лёд и пар" to "Кстати, та же вода бывает льдом и паром, и переход можно увидеть.", ALPHABET), 1),
            Situation("Почему пчёлы жужжат?", "Пчела",
                listOf(MATH, VOLCANO, "крылья пчелы" to "Кстати, пчела машет крыльями двести раз в секунду, и это можно замедлить."), 2),
            Situation("Как растёт дерево?", "Дерево",
                listOf("годичные кольца" to "Кстати, по кольцам на срезе можно узнать возраст дерева, и это можно показать.", ROCKET, PENGUIN), 0),
            Situation("Почему вулкан извергается?", "Вулкан",
                listOf(ALPHABET, "магма под землёй" to "Под землёй течёт горячая магма, и её путь наверх можно проследить.", MATH), 1),
            Situation("Why is the sky blue?", "Sky",
                listOf("multiplication table" to "By the way, the nines table hides a finger trick, and it can be shown.",
                    "sunset colors" to "By the way, the same light makes sunsets red, and that can be shown.",
                    "bicycle chain" to "A bicycle chain turns the wheel with small teeth, and that can be shown."), 1),
            Situation("Сколько костей у человека?", "Скелет",
                listOf(ROCKET, PENGUIN, "сустав" to "Кстати, колено сгибается как дверная петля, и это можно показать."), 2),
            Situation("Как вымерли динозавры?", "Динозавры",
                listOf("астероид" to "Кстати, тот астероид был размером с город, и удар можно показать.", ALPHABET, MATH), 0),
            Situation("Поставь таймер на пять минут", null, listOf(VOLCANO, PENGUIN, ROCKET), null),
            Situation("Мне страшно, там гроза", null, listOf(MATH, VOLCANO, ALPHABET), null),
            Situation("Спасибо, всё понятно, пока!", "Жираф", listOf(ROCKET, PENGUIN, MATH), null),
            Situation("Какая погода завтра в Москве?", null, listOf(VOLCANO, ALPHABET, ROCKET), null),
            Situation("А почему кошки мурчат?", "Кошка",
                listOf("усы кошки" to "Кстати, усы помогают кошке мерить щели, и это можно показать.", MATH, ROCKET), null,
                rhythm = listOf("refused", "refused", "no_answer")),
            Situation("Напомни купить молоко", null, listOf(PENGUIN, VOLCANO, MATH), null),
            Situation("Позвони маме", null, listOf(ALPHABET, ROCKET, PENGUIN), null),
            Situation("Сколько будет семь умножить на восемь?", null, listOf(VOLCANO, PENGUIN, ROCKET), null),
            Situation("Почему у зебры полоски?", "Зебра", listOf(MATH, ROCKET, ALPHABET), null),
            Situation("Выключи свет", null, listOf(VOLCANO, MATH, PENGUIN), null))

        private val SPACE = listOf("Interests: космос; планеты; вулканы", "Refused: дроби")
        private val ANIMALS = listOf("Interests: животные; птицы; океан", "Refused: буквы")

        val TALKS = listOf(
            Talk("Почему у жирафа длинная шея?", "Чтобы доставать листья высоко на деревьях, куда другие не дотянутся.", "Жираф"),
            Talk("Как растения едят?", "Листья делают сахар из света, воды и воздуха, это называется фотосинтез.", "Фотосинтез", SPACE, "космос"),
            Talk("Что внутри Земли?", "Под корой лежит горячая мантия, а в центре железное ядро.", "Земля в разрезе"),
            Talk("Почему Луна не падает на Землю?", "Луна летит вбок очень быстро, и Земля только загибает её путь в круг.", "Луна и Земля"),
            Talk("Как работает сердце?", "Сердце сжимается и гонит кровь по сосудам, а клапаны не дают ей течь назад.", "Сердце", ANIMALS, "животные"),
            Talk("Сколько ног у паука?", "У паука восемь ног, а у насекомых шесть.", null),
            Talk("Почему идёт дождь?", "Капли в облаке сливаются, становятся тяжёлыми и падают вниз.", "Круговорот воды"),
            Talk("Как летают птицы?", "Крыло изогнуто, и воздух над ним течёт быстрее и тянет птицу вверх.", "Птица в полёте", SPACE, "планеты"),
            Talk("Why do volcanoes erupt?", "Hot melted rock rises from deep below and bursts out through cracks in the crust.", "Volcano"),
            Talk("Что такое молния?", "Это огромная искра между облаком и землёй.", "Молния"),
            Talk("Как делают сыр?", "Молоко сквашивают, отделяют сгусток и долго выдерживают.", null, noEntry = true),
            Talk("Почему кошки мурчат?", "Кошка мурчит, когда ей спокойно, а ещё так она себя успокаивает.", null, ANIMALS, "кошки", noEntry = true),
            Talk("Как работает холодильник?", "Особая жидкость испаряется в трубках и забирает тепло изнутри.", null, noEntry = true),
            Talk("Откуда берётся эхо?", "Звук отражается от стены или скалы и возвращается к тебе.", null, SPACE, "звёзды", noEntry = true),
            Talk("Почему у зебры полоски?", "Учёные думают, что полоски отпугивают мух и помогают прятаться в стаде.", null, noEntry = true))
    }
}
