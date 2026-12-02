package com.alpha.assistant.tools

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatDecisionContext
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.CloudTurn
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.sandbox.SandboxClient
import com.alpha.assistant.tools.agent.AppFileOutcome
import com.alpha.assistant.tools.appfile.AppFilePrompt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The paid check of the telling plan of 2026-12-02: 12 questions of different sciences for two listeners, a child of 4 to 6 and an adult. Each
 * case sends the routing step and the template call of a new spoken screen at the same time, as `ShellViewModel` starts them, through the
 * product path: `CloudChatProvider` with the routing request of a voice screen and the rules of telling of the listener, and
 * `ToolGenerationService.earlyPlan` with the template task of the listener, the real kit, and its one repair call. A routing decision that is no
 * screen stops the screen, as the app stops its early plan, and its answer step runs. The check records the texts and the times and does not
 * judge them: the controller reads them. Each case is also a line of `cases.jsonl` when it ends, so a stopped run keeps its cases.
 *
 * The cap of the plan is [CAP] model requests in all. A ledger file on the device counts each request of each method before it is sent, and a
 * request past the cap fails before it leaves the device. [first] runs the first question as a smoke run, and [rest] the other eleven. [repair]
 * runs four of them again after one repair of the prompt texts, under [REPAIR_CAP].
 */
class LiveTellingCheckTest {
    @Test fun first() = check(QUESTIONS.take(1), firstRun = true)

    @Test fun rest() = check(QUESTIONS.drop(1), firstRun = false)

    /** The rerun of four questions after the one repair of the rules of telling, under the cap of the check and the repair. */
    @Test fun repair() = check(QUESTIONS.filter { it in REPAIRED }, firstRun = false, cap = REPAIR_CAP)

    private fun check(questions: List<String>, firstRun: Boolean, cap: Int = CAP) = liveCheck("LiveTellingCheckTest",
        missing = { if (it.provider != AiProvider.OPENAI) "The voice mode runs on OpenAI only." else null }, model = { it.liveChatModel() }) { account, model ->
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val runId = checkNotNull(InstrumentationRegistry.getArguments().getString("liveRunId"))
        val root = File(checkNotNull(context.getExternalFilesDir(null)), "live-check")
        val ledger = File(root, LEDGER)
        // The rest run needs the ledger of the first run, so the cap counts both.
        assumeTrue("The ledger of the first run is missing.", firstRun || ledger.exists())
        val spent = AtomicInteger(if (ledger.exists()) ledger.readText().trim().toInt() else 0)
        val start = spent.get()
        val lines = File(root, "$runId/cases.jsonl")
        val prompt = AppFilePrompt.load(context)
        val provider = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) }, onHttpCall = {
            if (spent.incrementAndGet() > cap) { spent.decrementAndGet(); throw CloudFailure("paid_cap", "The paid check reached its cap.") }
            ledger.writeText(spent.get().toString())
        })
        ledger.writeText(spent.get().toString())
        val service = ToolGenerationService(provider, SandboxClient(context))
        val rows = JSONArray()
        for (question in questions) for (listener in LISTENERS) {
            val row = JSONObject().put("question", question).put("listener", listener)
            rows.put(row)
            if (spent.get() >= cap) { row.put("skipped", "cap"); continue }
            val before = spent.get()
            try {
                runCase(question, listener, prompt, provider, service, account.key, row)
            } catch (failure: Exception) {
                row.put("caseFailure", (failure as? CloudFailure)?.code ?: failure.javaClass.simpleName)
            } finally {
                row.put("calls", spent.get() - before)
                lines.appendText(row.toString() + "\n")
            }
        }
        JSONObject().put("httpCalls", spent.get() - start).put("ledger", spent.get()).put("cap", cap).put("rows", rows).toString()
    }

    /** One question for one listener: the routing step and the screen call at the same time. The [row] gets the texts, the outcome, and the times. */
    private fun runCase(question: String, listener: String, prompt: AppFilePrompt, provider: CloudChatProvider, service: ToolGenerationService,
        key: String, row: JSONObject) = runBlocking {
        val turn = CloudTurn("user", question)
        val instructions = ChatToolReply.instructions(available = true)
        val request = CloudRequest(listOf(turn), false, instructions, chatDecision = true, voiceScreen = true, spokenContext = emptyList(),
            telling = prompt.telling(listener), allowChatImage = true, allowDevicePlan = true, allowMemoryFact = true,
            decisionContext = ChatDecisionContext(turn, emptyList(), instructions, MessageProvenance.CLEAN))
        // The template task of the early plan: the request with no brief, the level of drawing of a spoken request, and the telling of the listener.
        val template = ChatToolReply.generationPrompt(question, "", "", emptyList(),
            host = AppFilePrompt.hostLines(prompt.pictureLevel(spoken = true), prompt.templateTelling(listener)))
        val plan = ChatToolReply.generationPrompt(question, "", "", emptyList(), host = prompt.dialogue)
        val started = SystemClock.elapsedRealtime()
        fun now() = SystemClock.elapsedRealtime() - started
        val phases = JSONArray()
        val firstPicture = AtomicLong(-1)
        val screenSession = CloudSession(priority = true)
        // The screen call and its narration run in their own scope, so a failure of one call never ends the case of the other.
        val outlive = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        try {
            val screen = outlive.async {
                service.earlyPlan(key, template, plan, screenSession, AppFileLimits(),
                    onPhase = { name, detail, _ -> synchronized(phases) { phases.put(name + detail?.let { ":$it" }.orEmpty()) } },
                    preview = { firstPicture.compareAndSet(-1, now()) }, outlive = outlive)
            }
            val events = mutableListOf<CloudEvent>()
            val failure = runCatching { withContext(Dispatchers.IO) { provider.respond(key, request, CloudSession(priority = true)) { events += it } } }.exceptionOrNull()
            row.put("routingMs", now())
            val decision = (events.lastOrNull { it is CloudEvent.RoundComplete } as? CloudEvent.RoundComplete)?.let {
                runCatching { ChatToolReply.decode(it.text, allowScreen = true) }.getOrNull()
            }
            row.put("kind", decision?.kind ?: JSONObject.NULL).put("text", decision?.text ?: JSONObject.NULL).put("brief", decision?.brief ?: JSONObject.NULL)
                .put("failure", (failure as? CloudFailure)?.code ?: failure?.javaClass?.simpleName ?: JSONObject.NULL)
            // The app stops the early plan of a request whose routing gives no screen.
            if (decision?.isScreen != true) { screenSession.cancel(); screen.cancel(); return@runBlocking }
            val outcome = runCatching { screen.await() }
            row.put("screenMs", now())
            when (val got = outcome.getOrNull()) {
                is AppFileOutcome.Clean -> {
                    val whole = got.narration?.let { runCatching { it.await() }.getOrNull() }
                    row.put("outcome", "clean").put("file", whole ?: got.appFile).put("narrated", got.narration != null && whole != null)
                }
                is AppFileOutcome.Outside -> row.put("outcome", "outside:${got.word}")
                is AppFileOutcome.Fallback -> row.put("outcome", "fallback:${got.reason}")
                null -> row.put("outcome", "failed:" + ((outcome.exceptionOrNull() as? CloudFailure)?.code ?: outcome.exceptionOrNull()?.javaClass?.simpleName))
            }
            row.put("fullMs", now()).put("firstPictureMs", firstPicture.get().takeIf { it >= 0 } ?: JSONObject.NULL)
        } finally {
            outlive.cancel()
            row.put("phases", synchronized(phases) { JSONArray(phases.toString()) })
        }
    }

    private companion object {
        /** The cap of the plan: 60 model requests for the check, counted over both methods. */
        const val CAP = 60
        /** The 49 requests that the check used, and the 20 of one repair of the prompt texts. */
        const val REPAIR_CAP = 69
        /** The questions whose texts showed a fault in the check: a term, a lost link, or a doubtful statement. */
        val REPAIRED = setOf("Почему небо голубое?", "Как дышит лист?", "Как самолёт держится в воздухе?", "Почему лёд плавает в воде?")
        const val LEDGER = "telling-calls.txt"
        val LISTENERS = listOf("child4", "adult")
        /** The six questions of the study of 2026-12-02 first, then six of other sciences. */
        val QUESTIONS = listOf("Почему небо голубое?", "Как дышит лист?", "Почему железо ржавеет?", "Зачем человеку нужен сон?",
            "Почему зимой рано темнеет?", "Как самолёт держится в воздухе?", "Почему лёд плавает в воде?", "Почему Луна меняет форму?",
            "Как появляются вулканы?", "Как сердце качает кровь?", "Почему мыло смывает грязь?", "Почему люки делают круглыми?")
    }
}
