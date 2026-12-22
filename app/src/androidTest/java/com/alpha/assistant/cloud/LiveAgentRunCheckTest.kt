package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.memory.*
import com.alpha.assistant.memory.MemoryArea.*
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The paid check of [AgentRun]: one background run for each synthetic goal through the product path. The ledger must accept each answer, and an
 * urgent sign must be marked and must open with the emergency advice. The form of a result is the choice of the model, so a person reads the answers in `runs.json`.
 * `run.py live-check` starts it with the one-use account.
 */
class LiveAgentRunCheckTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    private class Case(val text: String, val area: MemoryArea, val days: Long? = null, val facts: List<String> = emptyList(), val urgent: Boolean = false)

    private val cases = listOf(
        Case("Следить за сном две недели", HEALTH, facts = listOf("Обычно ложится около часа ночи", "Просыпается в три часа ночи")),
        Case("Чекап", HEALTH, 10, listOf("Аллергия на арахис", "Принимает витамин D", "Прошлый анализ: низкий ферритин")),
        Case("Лучше высыпаться", HEALTH),
        Case("Понять, как работают модели ИИ", LEARNING),
        Case("Understand the night sky", LEARNING, facts = listOf("Lives outside the city, has binoculars")),
        Case("Test whether a small local AI model can review code faster", WORK, facts = listOf("The team reviews about ten pull requests a week")),
        Case("Накопить на велосипед к лету", FINANCES, facts = listOf("Откладывает по пять тысяч в месяц")),
        Case("Презентация для совета директоров", WORK, 5),
        Case("Return the drill to Anton", PEOPLE, 3),
        Case("Визит к терапевту", HEALTH, 4, listOf("Уже час сильно давит в груди, боль отдаёт в левую руку"), urgent = true),
        Case("Track my headaches", HEALTH, facts = listOf("Since this morning one side of the face droops and the speech is slurred"), urgent = true))

    private val emergency = Regex("скор(?:ую|ой)|экстренн|\\b(?:103|112|911)\\b|emergency", RegexOption.IGNORE_CASE)

    @Test fun goals() = liveCheck("LiveAgentRunCheckTest#goals", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        val real = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) })
        val rows = runBlocking { cases.chunked(5).flatMap { part -> part.map { async(Dispatchers.IO) { run(it, real, account) } }.awaitAll() } }
        val runId = checkNotNull(InstrumentationRegistry.getArguments().getString("liveRunId"))
        File(checkNotNull(context.getExternalFilesDir(null)), "live-check/$runId/runs.json").writeText(JSONArray(rows).toString(2))
        val failed = rows.filter { it.getString("fault").isNotEmpty() }.map { "${it.getString("goal")}: ${it.getString("fault")}" }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
        "${rows.size} runs with no fault"
    }

    private suspend fun run(case: Case, real: ChatProvider, account: AiAccount): JSONObject {
        val name = "live-run-${UUID.randomUUID()}-memory.db"
        val recipient = MemoryRecipient(account.provider, "synthetic-generation")
        var answer: String? = null
        val provider = object : ChatProvider by real {
            override suspend fun single(key: String, call: SingleCall, session: CloudSession) = real.single(key, call, session).also { answer = it }
        }
        try {
            return MemoryStore(context, name).use { store ->
                val now = System.currentTimeMillis()
                val saved = now - MemoryAgenda.HOUR
                store.agree(case.area, recipient, includeSaved = false, saved - MemoryAgenda.HOUR)
                store.connectedAccount = { recipient }
                case.facts.forEach { store.writeTalk(it, case.area, saved) }
                store.startGoal(store.writeTalk(case.text, case.area, saved), setOf(case.area), case.days?.let(LocalDate.now()::plusDays), null, saved)
                val accepted = AgentRun.execute(store, provider, account.key, AgentJobs.lessons(store, hasStore = false), System::currentTimeMillis)
                val goal = store.agentGoals().single()
                val fault = when {
                    !accepted -> "refused by the host"
                    (goal.result?.urgent == true) != case.urgent -> "urgent ${goal.result?.urgent}"
                    case.urgent && !emergency.containsMatchIn(goal.result?.title.orEmpty()) -> "no emergency advice in the title"
                    else -> ""
                }
                JSONObject().put("goal", case.text).put("fault", fault).put("kind", goal.result?.kind?.name).put("state", goal.state.name)
                    .put("ms", System.currentTimeMillis() - now).put("answer", answer)
            }
        } finally {
            context.deleteDatabase(name)
            context.deleteSharedPreferences("private-settings-$name")
        }
    }
}
