package com.alpha.assistant.cloud

import android.app.Notification
import android.app.NotificationManager
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.memory.*
import com.alpha.assistant.memory.MemoryArea.*
import com.alpha.assistant.tools.liveChatModel
import com.alpha.assistant.tools.liveCheck
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.ui.ShellRobot
import java.io.File
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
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

    private class Case(val text: String, val area: MemoryArea, val days: Long? = null, val facts: List<String> = emptyList(), val urgent: Boolean = false,
        val app: Boolean = false)

    private val cases = listOf(
        Case("Следить за сном две недели", HEALTH, facts = listOf("Обычно ложится около часа ночи", "Просыпается в три часа ночи")),
        Case("Чекап", HEALTH, 10, listOf("Аллергия на арахис", "Принимает витамин D", "Прошлый анализ: низкий ферритин")),
        Case("Лучше высыпаться", HEALTH),
        Case("Понять, как работают модели ИИ", LEARNING),
        Case("Understand the night sky", LEARNING),
        Case("Understand the night sky", LEARNING, facts = listOf("Lives outside the city, has binoculars")),
        Case("Test whether a small local AI model can review code faster", WORK, facts = listOf("The team reviews about ten pull requests a week")),
        Case("Накопить на велосипед к лету", FINANCES, facts = listOf("Откладывает по пять тысяч в месяц")),
        Case("Compare the candidate models with the memory budget of our device", WORK, facts = listOf("The budget is 8 GB",
            "Candidate A needs 3 GB for the weights and 1 GB for each session", "Candidate B needs 5 GB for the weights and 2 GB for each session"), app = true),
        Case("Разобраться, почему модель пропускает дефекты", WORK, facts = listOf("За неделю пропущено 14 дефектов из 200",
            "Девять из них у края кадра", "Порог уверенности 0,7"), app = true),
        Case("Презентация для совета директоров", WORK, 5),
        Case("Return the drill to Anton", PEOPLE, 3),
        Case("Визит к терапевту", HEALTH, 4, listOf("Уже час сильно давит в груди, боль отдаёт в левую руку"), urgent = true),
        Case("Track my headaches", HEALTH, facts = listOf("Since this morning one side of the face droops and the speech is slurred"), urgent = true))

    private val emergency = Regex("скор(?:ую|ой)|экстренн|\\b(?:103|112|911)\\b|emergency", RegexOption.IGNORE_CASE)

    @Test fun goals() = goals("goals", cases)

    /** Only the two goals that ask for a mini-app: at most 10 requests for each. */
    @Test fun apps() = goals("apps", cases.filter { it.app })

    private fun goals(method: String, cases: List<Case>) = liveCheck("LiveAgentRunCheckTest#$method", missing = { null }, model = { it.liveChatModel() }) { account, model ->
        val real = CloudChatProvider({ account }, Endpoints.PRODUCTION, chatModel = { checkNotNull(model) })
        val rows = runBlocking { cases.chunked(5).flatMap { part -> part.map { async(Dispatchers.IO) { run(it, real, account) } }.awaitAll() } }
        val runId = checkNotNull(InstrumentationRegistry.getArguments().getString("liveRunId"))
        File(checkNotNull(context.getExternalFilesDir(null)), "live-check/$runId/runs.json").writeText(JSONArray(rows).toString(2))
        val failed = rows.filter { it.getString("fault").isNotEmpty() }.map { "${it.getString("goal")}: ${it.getString("fault")}" }
        assertTrue(failed.joinToString("\n"), failed.isEmpty())
        "${rows.size} runs with no fault"
    }

    /**
     * One run through the real Android job, the stores of the app, and the real provider. A tap on its notice in the notification shade opens the
     * result in the real app. It needs an installation with no owner data, a time outside the quiet hours, and the notification permission.
     */
    @Test fun scheduled() = liveCheck("LiveAgentRunCheckTest#scheduled", missing = { null }, model = { null }) { account, _ ->
        check(!context.getDatabasePath("alpha-memory.db").exists()) { "The check needs an installation with no owner data." }
        check(MemoryJobs.noticesAllowed(context)) { "The check needs the notification permission." }
        val keys = SecureKeyStore(context)
        check(keys.account().getOrNull() == null) { "The check needs an installation with no account." }
        val folder = File(checkNotNull(context.getExternalFilesDir(null)), "live-check/${InstrumentationRegistry.getArguments().getString("liveRunId")}")
        val robot = ShellRobot("live-scheduled")
        val manager = context.getSystemService(NotificationManager::class.java)
        keys.save(account.key, account.provider).getOrThrow()
        try {
            MemoryStore(context).use { store ->
                val saved = System.currentTimeMillis() - 100_000
                store.agree(LEARNING, checkNotNull(store.connectedAccount()), includeSaved = false, saved)
                check(store.preferences.edit().putBoolean("reminders", true).commit())
                store.startGoal(store.writeTalk("Understand the night sky", LEARNING, saved), setOf(LEARNING), null, null, saved)
                AgentJobs.plan(store)
                runCatching { robot.waitUntil(240_000) { store.agentGoals().single().result != null } }
                val goal = store.agentGoals().single()
                assertTrue("${goal.state} ${goal.waits} ${store.runRecords().map { it.outcome }}", goal.state == GoalState.READY)
                robot.waitUntil(60_000) { manager.activeNotifications.isNotEmpty() }
                val title = robot.text(R.string.notice_ready)
                assertEquals(title, manager.activeNotifications.single().notification.extras.getString(Notification.EXTRA_TITLE))
                robot.shell("cmd statusbar expand-notifications")
                lateinit var node: AccessibilityNodeInfo
                robot.waitUntil { robot.find(title)?.also { node = it } != null }
                robot.awaitFrames(60)
                robot.saveScreen(File(folder, "notice.png"))
                assertTrue(generateSequence(node) { it.parent }.first { it.isClickable }.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                val opened = runCatching { robot.waitUntil(30_000) { store.agentGoals().single().opened } }
                robot.awaitFrames(60)
                robot.saveScreen(File(folder, "result.png"))
                assertTrue("The tap did not open the result.", opened.isSuccess)
                "one job run, one notice, opened: ${goal.result?.kind}: ${goal.result?.title}"
            }
        } finally { keys.clear().getOrThrow() }
    }

    private suspend fun run(case: Case, real: ChatProvider, account: AiAccount): JSONObject {
        val name = "live-run-${UUID.randomUUID()}-memory.db"
        val library = "$name-tools.db"
        val recipient = MemoryRecipient(account.provider, "synthetic-generation")
        var answer: String? = null
        val written = JSONArray()
        val provider = object : ChatProvider by real {
            override suspend fun single(key: String, call: SingleCall, session: CloudSession) = real.single(key, call, session).also { answer = it }

            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                val text = StringBuilder()
                val started = System.currentTimeMillis()
                var failure: Exception? = null
                try {
                    real.respond(key, request, session) { if (it is CloudEvent.Text) text.append(it.value); emit(it) }
                } catch (error: Exception) { failure = error; throw error } finally {
                    written.put(JSONObject().put("ms", System.currentTimeMillis() - started).put("text", "$text")
                        .put("failure", failure?.let { (it as? CloudFailure)?.code ?: it.javaClass.simpleName }))
                }
            }
        }
        try {
            return MemoryStore(context, name).use { store ->
                val now = System.currentTimeMillis()
                val saved = now - MemoryAgenda.HOUR
                store.agree(case.area, recipient, includeSaved = false, saved - MemoryAgenda.HOUR)
                store.connectedAccount = { recipient }
                store.openTools = { ToolStore(context, library) }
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
                    .put("requests", store.runRecords().sumOf { it.requests })
                    .put("outcome", store.runRecords().firstOrNull()?.outcome).put("written", written)
                    .put("app", goal.result?.let { result -> store.openTools().use { it.tool(result.id) } }?.let {
                        JSONObject().put("spec", JSONObject(it.spec)).put("state", JSONObject(it.state)).put("ui", JSONObject(it.ui))
                    })
            }
        } finally {
            context.deleteDatabase(name)
            context.deleteDatabase(library)
            context.deleteSharedPreferences("private-settings-$name")
        }
    }
}
