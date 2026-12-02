package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSearchProvider
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.data.Source
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test

/**
 * The paid check of the Exa stage (plan R9, docs/superpowers/plans/2026-12-01-exa-search.md), with the real chat model and the real Exa.
 * Each method is one run of `run.py live-check`. The run counts the chat calls and the Exa calls, and stops each call over its cap. It writes
 * each call, event, search time, and failure to probe.log (a talk writes its own events.log), and the screens of each step, in
 * live-check/<run id>. Logs hold no key.
 */
class LiveExaProbeTest {
    private val robot = ShellRobot("live-exa-probe")
    private val directory: File get() = File(checkNotNull(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null)),
        "live-check/" + InstrumentationRegistry.getArguments().getString("liveRunId"))
    @Volatile private var exaKey: String? = null
    private val chatCalls = AtomicInteger()
    private val exaCalls = AtomicInteger()

    /** His chat of 1 December, typed word for word, and then his link. */
    @Test fun typedTalk() = typed("typedTalk", HIS_CHAT, chatCap = 40, exaCap = 25)

    /** The first four steps of his chat again: does «Поищи ещё» search (the routing call chose no search in typedTalk)? */
    @Test fun typedSearchAgain() = typed("typedSearchAgain", HIS_CHAT.take(4), chatCap = 25, exaCap = 10)

    /**
     * Exa review, owner direction: after his first two turns, which the store holds as the live check of 2026-12-01 gave them (typedSearchAgain,
     * live-2711c954e515), four requests for another search. The routing call decides with EARLIER_QUERIES, and each request must search with
     * a query that is not in that list.
     */
    @Test fun searchAgainReplay() = typed("searchAgainReplay", SEARCH_AGAIN, chatCap = 13, exaCap = 8, history = HIS_TURNS)

    /** After the same two turns, two follow-ups that need no search. */
    @Test fun searchAgainNegatives() = typed("searchAgainNegatives", listOf("Спасибо", "Объясни подробнее"), chatCap = 5, exaCap = 2, history = HIS_TURNS)

    /** A spoken «Поищи ещё» after the same two turns, through the scripted voice path. */
    @Test fun spokenSearchAgain() = spoken("spokenSearchAgain", listOf("Поищи ещё"), chatCap = 8, exaCap = 2, history = HIS_TURNS)

    private fun typed(method: String, lines: List<String>, chatCap: Int, exaCap: Int, history: List<Message> = emptyList()) =
        paid(method, chatCap, exaCap) { account, model ->
        val chat = logged(account, model, chatCap, exaCap)
        val fixture = ShellFixture("live-exa-typed")
        try {
            fixture.install(chat = chat)
            if (history.isNotEmpty()) {
                fixture.store.saveConversation(hisChat(history))
                fixture.store.seedOpenChat("his-chat")
            }
            fixture.launch().use {
                val shell = checkNotNull(fixture.model)
                robot.waitUntil { !shell.loading }
                val record = JSONArray()
                for ((index, question) in lines.withIndex()) {
                    note("QUESTION $index: $question")
                    val before = shell.snapshot.selected?.messages.orEmpty().size
                    robot.instrumentation.runOnMainSync { shell.editDraft(Draft(question)); shell.send(search = true) }
                    val ended = runCatching {
                        robot.waitUntil(240_000) {
                            val messages = shell.snapshot.selected?.messages.orEmpty()
                            messages.size >= before + 2 && messages.last().status !in unfinishedStatuses && !shell.tools.busy
                        }
                    }
                    robot.awaitFrames(40)
                    robot.saveScreen(File(directory, "typed-$index.png"))
                    val last = shell.snapshot.selected?.messages.orEmpty().lastOrNull()
                    val tool = last?.toolId?.let { id -> shell.tools.tools.firstOrNull { it.id == id } }
                    record.put(JSONObject().put("question", question).put("ended", ended.isSuccess).put("status", last?.status)
                        .put("errorCode", last?.errorCode).put("text", last?.text).put("queries", JSONArray(last?.searchQueries.orEmpty()))
                        .put("sources", JSONArray(last?.sources.orEmpty().map(Source::url)))
                        .put("appFile", tool?.let { ToolSpec.availablePersisted(it)?.appFile } ?: JSONObject.NULL))
                    File(directory, "chat.json").writeText(clean(record.toString(1), account))
                    // The dark copy recreates the activity, so it comes after the record, and its failure loses only the picture.
                    runCatching { robot.saveDarkScreen(File(directory, "typed-$index-dark.png")) }.onFailure { note("DARK FAILURE $index ${it.message}") }
                    if (!ended.isSuccess) break
                }
                "${record.length()} steps"
            }
        } finally { fixture.remove() }
    }

    /** The 15 questions of the review as spoken requests: a scripted voice gives the words, and the real chat model makes the screens. */
    @Test fun spokenQuestions() = spoken("spokenQuestions", QUESTIONS, chatCap = 84, exaCap = 100)

    /** Questions 12 to 15: a talk stops at a failed step, and the run of all 15 stopped at step 11. */
    @Test fun spokenQuestionsTail() = spoken("spokenQuestionsTail", QUESTIONS.drop(11), chatCap = 20, exaCap = 15)

    /**
     * The paid check of the photo card (docs/superpowers/plans/2026-12-01-photo-card.md): six spoken «Как выглядит …?» questions, each a screen
     * of the template photos (photo skip, R2). The report of each step has the time from the screen to its first photo (firstPhotoMs) and the
     * most photos of its card (photos). The Exa cap holds this check and spokenWhyHow at 30 Exa calls in all.
     */
    @Test fun spokenPhotos() = spoken("spokenPhotos", PHOTO_QUESTIONS, chatCap = 30, exaCap = 18)

    /** The release check of Alpha 38: spoken why and how questions, whose drawings explain and show no photo card (photo skip, R3). Each picture is looked at. */
    @Test fun spokenWhyHow() = spoken("spokenWhyHow", WHY_HOW_QUESTIONS, chatCap = 30, exaCap = 12)

    /**
     * The release check of Alpha 39: «Покажи …» of a real thing gets a screen of photos, a why or how screen asks Exa for no photo (each
     * PICTURES line of probe.log is one Exa photo call), and «Нарисуй» keeps the generated image.
     */
    @Test fun spokenShowRequests() = spoken("spokenShowRequests", SHOW_QUESTIONS, chatCap = 24, exaCap = 6)

    /** The first request of [spokenShowRequests] alone: its spoken sentence was Bulgarian, because the request was read as Bulgarian. */
    @Test fun spokenShowWombat() = spoken("spokenShowWombat", SHOW_QUESTIONS.take(1), chatCap = 3, exaCap = 1)

    /**
     * The owner's phone faults of Alpha 39 (2026-12-02): one photo only, a slow first photo, a card that went before its photo, and photos over
     * the weather chart before them. Each «Покажи …» step reports its photo count and the time to its first photo, and probe.log has each
     * Exa photo call. A why question makes no photo call.
     */
    @Test fun spokenPhoneFaults() = spoken("spokenPhoneFaults", PHONE_FAULT_QUESTIONS, chatCap = 30, exaCap = 8)

    /** The owner's fault D of Alpha 39: a request for photos while a weather chart is on the stage. Each frame shows the chart or the photos, never both. */
    @Test fun spokenChartThenPhotos() = spoken("spokenChartThenPhotos", listOf("Покажи график температуры в Москве на эту неделю", "Покажи вомбата"),
        chatCap = 12, exaCap = 4)

    /** The dated query of the scheduled agent with the real Exa: the count of dated results. */
    @Test fun datedAgent() = paid("datedAgent", chatCap = 6, exaCap = 3) { account, model ->
        val provider = cloud(account, model, 6, 3)
        val zone = java.time.ZoneId.of("Europe/Moscow")
        val target = System.currentTimeMillis()
        val result = runBlocking {
            com.alpha.assistant.automations.prepareAgentResult(provider, account.key,
                com.alpha.assistant.automations.AgentAutomation("Summarize yesterday's world news in three lines.", "probe-chat"), target, zone, CloudSession())
        }
        File(directory, "agent.json").writeText(clean(result.toString(1), account))
        "${result.optJSONArray("sources")?.length() ?: 0} dated sources"
    }

    private fun spoken(method: String, lines: List<String>, chatCap: Int, exaCap: Int, history: List<Message> = emptyList()) =
        paid(method, chatCap, exaCap) { account, model ->
        check(directory.isDirectory || directory.mkdirs())
        val dialogue = Dialogue("exa-voice", lines.mapIndexed { i, words -> probe("ux-data-${i % 5 + 1}", words) }, maxCalls = chatCap, adaptive = false)
        val report = DialogueRun(dialogue, directory, "probe", "dialogue.json", history = history.takeIf { it.isNotEmpty() }?.let(::hisChat))
            .run(com.alpha.assistant.voice.ScriptedLiveServer(lines), logged(account, model, chatCap, exaCap), Endpoints { "http://127.0.0.1:4000" })
        "${report.getJSONArray("steps").length()} steps"
    }

    private fun paid(method: String, chatCap: Int, exaCap: Int, run: (AiAccount, String) -> String) =
        liveCheck("LiveExaProbeTest#$method", missing = { account -> "The probe uses OpenAI.".takeIf { account.provider != AiProvider.OPENAI } },
            model = { it.liveChatModel() }, exa = { exaKey = it }) { account, model ->
            try { run(account, checkNotNull(model)) + ", chat calls ${chatCalls.get()} of $chatCap, Exa calls ${exaCalls.get()} of $exaCap" }
            finally { note("CALLS chat=${chatCalls.get()} exa=${exaCalls.get()}") }
        }

    private fun cloud(account: AiAccount, model: String, chatCap: Int, exaCap: Int) = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { model },
        onHttpCall = { if (chatCalls.incrementAndGet() > chatCap) throw CloudFailure("probe_cap", "The probe used its chat calls.") },
        onExaCall = { if (exaCalls.incrementAndGet() > exaCap) throw CloudFailure("probe_cap", "The probe used its Exa calls.") },
        exaKey = { exaKey })

    private fun hisChat(history: List<Message>) = Conversation("his-chat", "Подписки", 1, history.size.toLong(), messages = history)

    private fun note(line: String) = synchronized(this) { check(directory.isDirectory || directory.mkdirs()); File(directory, "probe.log").appendText(line + "\n") }
    private fun clean(text: String, account: AiAccount) = text.replace(account.key, "<key>").let { value -> exaKey?.let { value.replace(it, "<exa key>") } ?: value }

    /** The real chat and search of [account], which write each call, each event that is no text piece, each search time, and each failure. */
    private fun logged(account: AiAccount, model: String, chatCap: Int, exaCap: Int): ChatProvider {
        val cloud = cloud(account, model, chatCap, exaCap)
        fun log(line: String) = note(clean(line, account))
        return object : ChatProvider, CloudSearchProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                check(key == MARKER)
                val started = System.nanoTime()
                var searching = 0L
                log("call stage=${request.generationStage} decision=${request.chatDecision} search=${request.search} voiceScreen=${request.voiceScreen} " +
                    "turns=${request.turns.size} last=${request.turns.lastOrNull()?.text?.take(600)?.replace('\n', ' ')}")
                val text = StringBuilder()
                try {
                    cloud.respond(account.key, request, session) { event ->
                        when (event) {
                            is CloudEvent.Text -> text.append(event.value)
                            is CloudEvent.AnswerFragment -> Unit
                            is CloudEvent.Search -> {
                                if (event.status == "searching" && searching == 0L) searching = System.nanoTime()
                                if (event.done) { log("  SEARCH ${(System.nanoTime() - searching) / 1_000_000} ms"); searching = 0L }
                                log("  event Search status=${event.status} query=${event.query} sources=${event.sources.map { it.url }}")
                            }
                            else -> log("  event ${event.toString().take(1500).replace('\n', ' ')}")
                        }
                        emit(event)
                    }
                    if (text.isNotEmpty()) log("  text ${text.toString().take(2000).replace("\n", " / ")}")
                    log("  end ${(System.nanoTime() - started) / 1_000_000} ms")
                } catch (failure: Throwable) {
                    log("  FAILURE ${failure::class.simpleName} code=${(failure as? CloudFailure)?.code} ${failure.message?.take(400)?.replace('\n', ' ')}")
                    throw failure
                }
            }
            override fun canSearchPictures() = cloud.canSearchPictures()
            override suspend fun search(key: String, query: String, session: CloudSession): List<Source> = cloud.search(account.key, query, session)
            override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> {
                val started = System.nanoTime()
                return try {
                    cloud.pictures(account.key, request, session).also { found ->
                        log("PICTURES ${(System.nanoTime() - started) / 1_000_000} ms found=${found.size} ${found.map { it.site + " " + it.url.take(120) }}")
                    }
                } catch (failure: CloudFailure) { log("PICTURES FAILURE code=${failure.code}"); throw failure }
            }
        }
    }

    private companion object {
        /** The key that [ShellFixture.install] saves. */
        const val MARKER = "alpha-test-only"
        /** His typed chat of 1 December, word for word, then his link. */
        val HIS_CHAT = listOf(
            "Построй мне график зависимости от стоимости подписки на кодекса или антропик по отношению к стоимости токенов, если их оплачивать через API",
            "А есть всякие сайты, которые оценивают, сколько токенов даёт подписка. Эти данные давай включим сюда для оценки",
            "Поищи ещё", "Попробуй ещё раз", "https://wokey.ai/coding-plan-comparison")
        /** The 15 questions of the review (spec G3), as a person says them. */
        val QUESTIONS = listOf(
            "Как менялась концентрация CO2 в атмосфере с 1959 года? Покажи график",
            "Покажи график средней температуры Земли с 1925 года по данным NASA",
            "Сколько электричества потребляют дата-центры мира в 2024 году? Сравни со странами",
            "Как росла точность распознавания ImageNet по годам с 2012 года?",
            "Сколько параметров у языковых моделей по годам: GPT-2, GPT-3, PaLM, GPT-4, Llama?",
            "Покажи закон Мура: число транзисторов в процессорах с 1971 года",
            "Какая была инфляция в России в 2023 году?",
            "Какая была инфляция в России в 2020 году?",
            "Какая была инфляция в Казахстане в 2023 году?",
            "Сколько стоит API Anthropic Claude за миллион токенов?",
            "Сколько токенов API даёт подписка Codex и Claude Code в пересчёте на доллары?",
            "Show the Codex and Claude Code subscription limits as equivalent API cost per month",
            "Show the annual mean CO2 at Mauna Loa from 1959 to 2025",
            "Как пчёлы делают мёд?",
            "Почему луна меняет форму?")
        /** The questions of the paid check of the photo card. The base has a volcano picture, so that screen gets no card. */
        /** Why and how questions: the screen should explain with a drawing, and the photo card must not hide it. */
        val WHY_HOW_QUESTIONS = listOf("Почему корабль не тонет?", "Как устроен велосипед?", "Почему бывает радуга?", "Как устроен атом углерода?",
            "Как работает лифт?", "Почему небо голубое?")
        val PHOTO_QUESTIONS = listOf("Как выглядит вомбат?", "Как выглядит Эйфелева башня?", "Как выглядит гепард?", "Как выглядит коала?",
            "Как выглядит маяк?", "Как выглядит вулкан?")
        /** Alpha 39: three requests to see a real thing, two why and how questions, and a request to draw, last. */
        val SHOW_QUESTIONS = listOf("Покажи вомбата", "Покажи гепарда в прыжке", "Покажи Эйфелеву башню", "Почему корабль не тонет?",
            "Как устроен велосипед?", "Нарисуй вомбата")
        /** The owner's phone faults of Alpha 39: three requests to see a real thing, a weather chart and a photo request after it, and a why question. */
        val PHONE_FAULT_QUESTIONS = listOf("Покажи вомбата", "Покажи гепарда в прыжке", "Покажи Эйфелеву башню",
            "Какая погода будет в Москве на этой неделе? Покажи графиком", "Покажи коалу", "Почему небо голубое?")
        /** Requests for another search after a searched turn (Exa review, owner direction). */
        val SEARCH_AGAIN = listOf("Поищи ещё", "Попробуй ещё раз", "А другие сайты есть?", "Найди ещё источники")
        /** His first two turns with their answers, sources, and queries, as the live check of 2026-12-01 gave them (typedSearchAgain). */
        val HIS_TURNS = listOf(
            Message("h1", "user", HIS_CHAT[0], 1, "sent", search = true, provenance = MessageProvenance.CLEAN),
            Message("a1", "assistant", "Построю график сравнения расходов. Найденная цена API относится к устаревшей модели Codex; цены API Anthropic " +
                "в источниках нет, поэтому их можно будет ввести вручную.", 2, "complete", replyTo = "h1", search = true,
                sources = listOf("https://claude.com/pricing", "https://chatgpt.com/codex/pricing/", "https://chatgpt.com/pricing/").map { Source(it, it) },
                provenance = MessageProvenance.CLEAN, searchQueries = listOf(
                    "OpenAI ChatGPT Codex subscription pricing Plus Pro API GPT-5 Codex token pricing Anthropic Claude Pro Max subscription API Claude token pricing",
                    "OpenAI Codex ChatGPT plans \$20 \$200 usage limits credits GPT-5.3 Codex API input output cost per million Anthropic Claude Code Pro Max plans \$20 \$100 \$200 API Sonnet Opus token rates")),
            Message("h2", "user", HIS_CHAT[1], 3, "sent", search = true, provenance = MessageProvenance.CLEAN),
            Message("a2", "assistant", "Добавлю в оценку приблизительные данные по подпискам из исследования, с указанием источника и ограничений.",
                4, "complete", replyTo = "h2", search = true, provenance = MessageProvenance.CLEAN,
                sources = listOf("https://wokey.ai/claude-vs-codex-limits", "https://tokenusage.dev/publications/oct-26-claude-vs-codex-tokens",
                    "https://limithit.com/api-value").map { Source(it, it) },
                searchQueries = listOf("independent estimates actual tokens per subscription ChatGPT Codex Plus Pro Claude Code Pro Max usage limits measured API equivalent cost benchmark")))
    }
}
