package com.alpha.assistant.ui

import android.app.Activity
import android.content.res.Resources
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.memory.*
import com.alpha.assistant.tools.TextRecord
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/** The journal of the talk gives its cards through [SuggestionState.inChat]. A test puts one card there without the reader. */
internal fun SuggestionState.show(book: SuggestionBook) =
    SuggestionState::class.java.getDeclaredMethod("setBook", SuggestionBook::class.java).run { isAccessible = true; invoke(this@show, book) }

/**
 * The cards of the talk and the page of a goal, at 360 dp and at the width of the Fold, light and dark, with font scale 1.0 and 1.5. In each
 * picture no text is cut or on another text, and each control has 48 dp and a label. The pictures go to look/ in the external files directory.
 */
class TalkCardsLookTest {
    private val fixture = ShellFixture("talk-cards-look")
    private val robot = ShellRobot("talk-cards-look")
    private val socket = FakeLiveTransport()
    private val faults = ArrayList<String>()
    private var keeper: MemoryStore? = null

    @After fun remove() {
        TextRecord.on = false
        TextRecord.clear()
        keeper?.close()
        fixture.removeWithMemory()
    }

    private val area = MemoryArea.HEALTH
    private fun entry(kind: CardKind, text: String, item: ItemKind, date: LocalDate? = null, other: LocalDate? = null, record: MemoryFact? = null) =
        SuggestionEntry(UUID.randomUUID().toString(), CHAT, System.currentTimeMillis(), MemoryProposal(text, area, AiProvider.OPENAI, false), record = record,
            kind = kind, item = TalkItem(item, area, text, text, "u", date, other, null, stated = true, target = null, quiet = false, alsoReads = emptySet()))

    @Test fun eachCardOfTheTalk() {
        val friday = LocalDate.now().with(java.time.temporal.TemporalAdjusters.next(java.time.DayOfWeek.FRIDAY))
        install()
        inEachVariant { scenario, model, file ->
            val store = model.memoryStore
            if (store.list().isEmpty()) {
                repeat(12) { store.writeTalk("Synthetic note $it", area) }
                scenario.onActivity { model.memoryPage.refresh() }
                robot.waitUntil { model.memoryPage.facts?.size == 12 }
            }
            robot.awaitFrames(10)
            fun show(name: String, card: SuggestionEntry, label: String) {
                scenario.onActivity {
                    val receipt = card.record != null
                    model.memoryPage.suggestions.show(SuggestionBook(pending = listOf(card).filterNot { receipt }, recent = listOf(card).filter { receipt }))
                }
                robot.waitUntil { robot.composedText(scenario, label) }
                picture(scenario, file(name), "chat-content")
            }
            val agreement = entry(CardKind.AGREEMENT, "Следить за сном", ItemKind.GOAL, LocalDate.now().plusDays(14))
            show("card-1-agreement", agreement, robot.text(R.string.talk_allow_saved, 12))
            robot.reveal(robot.text(R.string.talk_choose), forward = null)
            robot.click(robot.text(R.string.talk_choose))
            robot.waitFor(robot.text(R.string.talk_areas_title))
            picture(scenario, file("card-2-areas"), "talk_areas")
            robot.back()
            robot.waitGone(robot.text(R.string.talk_areas_title))
            show("card-3-receipt", entry(CardKind.SUGGESTION, "Подготовить бриф к визиту", ItemKind.GOAL, record = store.list().first()), robot.text(R.string.talk_undo))
            show("card-4-date", entry(CardKind.DATE, "Визит к врачу", ItemKind.EVENT, friday, friday.plusWeeks(1)), robot.text(R.string.talk_day_drop))
            show("card-5-you", entry(CardKind.IS_IT_YOU, "Следить за сном", ItemKind.GOAL, LocalDate.now().plusDays(14)), robot.text(R.string.talk_you))
            scenario.onActivity {
                model.memoryPage.suggestions.show(SuggestionBook())
                model.talkGuess = CHAT to entry(CardKind.GUESS, "Вы ходите на плавание по вторникам", ItemKind.FACT)
            }
            robot.waitUntil { robot.composedText(scenario, robot.text(R.string.talk_guess)) }
            picture(scenario, file("card-6-guess"), "chat-content")
        }
    }

    @Test fun theAgreementCardInTheVoiceMode() {
        install()
        inEachVariant { scenario, model, file ->
            robot.allowMicrophone(scenario)
            val starts = socket.types().count { it == "session.start" }
            robot.click(robot.text(R.string.live_voice))
            robot.waitUntil { socket.types().count { it == "session.start" } > starts }
            socket.emit(LIVE_STARTED)
            robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
            scenario.onActivity { model.memoryPage.suggestions.show(SuggestionBook(pending = listOf(entry(CardKind.AGREEMENT, "Следить за сном", ItemKind.GOAL, LocalDate.now().plusDays(14))))) }
            robot.waitFor(robot.text(R.string.talk_allow_ask))
            picture(scenario, file("card-7-voice"), "live_voice_layer")
            scenario.onActivity { model.endLiveVoice() }
        }
    }

    private fun GoalSeed.ready(visit: LocalDate) =
        goal("Готовиться к экзамену по испанскому", MemoryArea.LEARNING, visit, LocalTime.of(9, 30)).also {
            val notes = List(5) { n -> record("Тема $n для повторения", MemoryArea.LEARNING) }
            complete(it, result(ResultKind.SCREEN, "План повторения на две недели", "Темы идут от трудных к лёгким.", notes,
                next = "Проверить слова за неделю", afterDate = "Спросить, как прошёл экзамен"))
        }

    @Test fun theGoalPageInEachState() {
        val visit = LocalDate.now().plusDays(24)
        val goals = LinkedHashMap<String, AgentGoal>()
        install()
        inEachVariant { scenario, model, file ->
            if (goals.isEmpty()) GoalSeed(keeper(), checkNotNull(model.memoryPage.recipient)).run {
                agree(*personalAreas.toTypedArray())
                val sleep = List(3) { record("Плохо спал после кофе, ночь ${it + 1}", MemoryArea.HEALTH) }
                val brief = goal("Подготовиться к визиту к врачу", MemoryArea.HEALTH, visit)
                complete(brief, result(ResultKind.SCREEN, "Бриф к визиту", "Собраны записи о сне.", sleep))
                store.answerGoal(brief.fact.id, "Сплю по шесть часов", System.currentTimeMillis())
                complete(brief, result(ResultKind.QUESTION, "Вопрос о сне", question = "Как вы спали в понедельник и вторник?", sources = sleep,
                    next = "Дополнить бриф", afterDate = "Спросить, как прошёл визит"), System.currentTimeMillis())
                goals["question"] = brief
                goals["ready"] = ready(visit)
                goals["next"] = goal("Следить за графиком смен", MemoryArea.WORK).also {
                    complete(it, result(ResultKind.SCREEN, "Смены на неделю", "График изменился во вторник."))
                    open(it)
                }
                goals["waiting"] = goal("Собрать документы на вычет", MemoryArea.FINANCES).also { fail(it, RunFailure.NOT_SENT) }
                goals["finished"] = goal("Записать маму к стоматологу", MemoryArea.PEOPLE).also { store.finishGoal(it.fact.id, System.currentTimeMillis()) }
                goals["paused"] = goal("Купить билеты в театр", MemoryArea.LIFE).also { store.pauseGoal(it.fact.id, System.currentTimeMillis()) }
                goals["preparing"] = goal("Бегать три раза в неделю", MemoryArea.ME).also { reserve(it) }
            }
            // A wide window opens the result of the goal, so the next variant needs a new one.
            GoalSeed(keeper(), checkNotNull(model.memoryPage.recipient)).run {
                val old = now(goals.getValue("ready"))
                if (old.opened) { store.finishGoal(old.fact.id, System.currentTimeMillis()); goals["ready"] = ready(visit) }
            }
            val states = mapOf("question" to GoalState.WAITING, "ready" to GoalState.READY, "next" to GoalState.NEXT, "waiting" to GoalState.WAITING,
                "finished" to GoalState.FINISHED, "paused" to GoalState.PAUSED, "preparing" to GoalState.PREPARING)
            for ((name, goal) in goals) {
                open(scenario, model, goal)
                scenario.onActivity { assertEquals(name, states[name], desk(it).agent?.state.takeUnless { _ -> name == "ready" } ?: GoalState.READY) }
                picture(scenario, file("goal-$name"), "agent_goal", whole = true)
            }
            // The result page. On a wide window it stands beside the goal.
            open(scenario, model, goals.getValue("next"))
            scenario.onActivity { desk(it).run { read(model, checkNotNull(agent?.result)) } }
            robot.waitUntil { robot.composedText(scenario, "Сказать врачу") }
            picture(scenario, file("goal-result"), "agent_goal", whole = true)
        }
    }

    @Test fun theGoalPageSaysWhatStopsTheWork() {
        val goals = LinkedHashMap<String, Pair<AgentGoal, Int>>()
        install()
        inEachVariant(scales = listOf(1f)) { scenario, model, file ->
            if (goals.isEmpty()) GoalSeed(keeper(), checkNotNull(model.memoryPage.recipient)).run {
                agree(MemoryArea.HEALTH, MemoryArea.WORK, MemoryArea.PEOPLE, MemoryArea.LEARNING, MemoryArea.FINANCES, MemoryArea.LIFE)
                val now = System.currentTimeMillis()
                goals["retry"] = goal("Собрать документы на вычет", MemoryArea.FINANCES).also { fail(it, RunFailure.UNKNOWN) } to R.string.goalwork_wait_retry
                goals["after"] = goal("Подготовиться к визиту к врачу", MemoryArea.HEALTH, LocalDate.now().minusDays(1)) to R.string.goalwork_after
                goals["date"] = goal("Подготовить речь к юбилею", MemoryArea.PEOPLE, LocalDate.now().plusDays(20)).also {
                    val done = complete(it, result(ResultKind.SCREEN, "План речи"))
                    store.closeResult(it.fact.id, checkNotNull(done.result).id, now)
                } to R.string.goalwork_next_timed
                goals["agreement"] = goal("Купить билеты в театр", MemoryArea.LIFE).also {
                    store.changeCloudRule(store.cloudRules().version, MemoryArea.LIFE, null, CloudRule.device, account)
                } to R.string.talk_allow_ask
                goals["active"] = goal("Следить за графиком смен", MemoryArea.WORK) to R.string.goalwork_active
                // The other requests of this day.
                val busy = goal("Учить слова", MemoryArea.LEARNING)
                goals["limit"] = goals.getValue("active").first to R.string.goalwork_wait_limit
                store.pauseGoal(goals.getValue("active").first.fact.id, now)
                repeat(18) { store.answerGoal(busy.fact.id, "Ещё раз $it", now); complete(busy, result(ResultKind.SCREEN, "Слова $it"), now) }
                store.resumeGoal(goals.getValue("active").first.fact.id, now)
                goals.remove("active")
            }
            for ((name, stop) in goals) {
                open(scenario, model, stop.first)
                robot.waitUntil { robot.composedText(scenario, robot.text(stop.second)) }
                picture(scenario, file("stop-$name"), "agent_goal")
            }
        }
    }

    @Test fun aPreparedMiniAppInRussian() = miniApps("ru-RU", listOf(1f, 1.5f))
    @Test fun aPreparedMiniAppInEnglish() = miniApps("en-US", listOf(1f))

    /** The two prepared mini-apps on their pages, and the list of the results in Workspace. */
    private fun miniApps(locale: String, scales: List<Float>) {
        val goals = LinkedHashMap<String, AgentGoal>()
        install()
        inEachVariant(scales, locale) { scenario, model, file ->
            val tools = { ToolStore(fixture.context, "${fixture.store.databaseName}-tools.db") }
            if (goals.isEmpty()) GoalSeed(keeper().also { it.openTools = tools }, checkNotNull(model.memoryPage.recipient)).run {
                agree(MemoryArea.WORK)
                goals["budget"] = goal("Compare the candidate solutions with the memory budget", MemoryArea.WORK).also { app(it, "Candidates and the memory budget", "agent-memory-budget") }
                goals["defects"] = goal("Разобраться, почему модель пропускает дефекты", MemoryArea.WORK).also { app(it, "Разбор пропущенных дефектов", "agent-missed-defects") }
            }
            val language = locale.substringBefore('-')
            for ((name, goal) in goals) {
                scenario.onActivity { desk(it).showAgent(model, goal.fact.id, result = true) }
                robot.waitUntil { robot.composedText(scenario, if (name == "budget") "Candidates that fit" else "Соберите") }
                picture(scenario, file("app-$language-$name"), "agent_goal", whole = true)
            }
            // A narrow window has the goal under its result.
            repeat(2) { if (robot.find(robot.text(R.string.res_workspace)) == null) { robot.back(); robot.awaitFrames(30) } }
            robot.click(robot.text(R.string.res_workspace))
            robot.waitFor(robot.text(R.string.goalwork_list))
            picture(scenario, file("app-$language-workspace"), "work_list")
        }
    }

    @Test fun theWorkInRussian() = work("ru-RU", listOf("Следить за сном четырнадцать дней и каждое утро записывать, во сколько я лёг, сколько раз проснулся и что пил вечером",
        "Чекап", "Какие лекарства вы принимаете?", "Расчёт отпуска", "Сравнить два варианта работы", "План повторения на две недели", "Записать маму к стоматологу"))

    @Test fun theWorkInEnglish() = work("en-US", listOf("Follow my sleep for fourteen days and write down each morning when I went to bed, how many times I woke up, and what I drank",
        "Checkup", "Which medicines do you take?", "Holiday budget", "Compare two job offers", "Revision plan for two weeks", "Book a dentist for my mother"))

    /** The list of the work and the page of a goal: while it runs, after a failure, and after a stop. «Остановить» works in each variant. */
    private fun work(locale: String, texts: List<String>) {
        lateinit var running: AgentGoal
        lateinit var failed: AgentGoal
        var seeded = false
        val language = locale.substringBefore('-')
        // The list names its cut of a long title only while the record is on.
        TextRecord.on = true
        install()
        inEachVariant(listOf(1f, 1.5f, 2f), locale) { scenario, model, file ->
            val store = keeper ?: keeper()
            val seed = GoalSeed(store, checkNotNull(model.memoryPage.recipient))
            if (!seeded) seed.run {
                seeded = true
                agree(*personalAreas.toTypedArray())
                complete(goal(texts[1], MemoryArea.ME, LocalDate.now().plusDays(24)), result(ResultKind.QUESTION, "Synthetic", question = texts[2]))
                complete(goal("Synthetic budget", MemoryArea.FINANCES), result(ResultKind.SCREEN, texts[3]))
                failed = goal(texts[4], MemoryArea.WORK).also { fail(it, RunFailure.UNKNOWN, RunStep.BUILD) }
                goal("Synthetic exam", MemoryArea.LEARNING).also { complete(it, result(ResultKind.SCREEN, texts[5])); open(it) }
                fail(goal(texts[6], MemoryArea.PEOPLE), RunFailure.NOT_SENT, RunStep.DECIDE)
                repeat(3) { record("Synthetic night $it", MemoryArea.HEALTH) }
                // The goal with a date is always the next one, also when the goal without a network is due again.
                running = goal(texts[0], MemoryArea.HEALTH, LocalDate.now().plusDays(14))
            }
            val again = seed.now(running).fault != null
            if (again) store.resumeGoal(running.fact.id, System.currentTimeMillis())
            fun list(name: String, state: Int) {
                robot.waitUntil { robot.composedTextIn(scenario, "work_list", robot.text(state)) }
                picture(scenario, file("work-$language-$name"), "work_list", whole = true)
            }
            seed.run {
                fun page(name: String, goal: AgentGoal) {
                    open(scenario, model, goal)
                    picture(scenario, file("work-$language-$name"), "agent_goal", whole = true)
                }
                fun run(block: () -> Unit) = if (again) running(running, RunStep.BUILD, 2, System.currentTimeMillis()) { block() }
                    else running(running, RunStep.BUILD, 2) { block() }
                run {
                    scenario.onActivity { desk(it).refresh(model) }
                    robot.click(robot.text(R.string.res_workspace))
                    list("list", R.string.agent_stop)
                    page("running", running)
                    val stop = robot.text(R.string.agent_stop)
                    robot.reveal(stop, forward = null)
                    robot.click(stop)
                    robot.waitUntil { robot.composedText(scenario, robot.text(R.string.goalwork_stopped_note)) }
                }
                assertEquals(RunFault(RunFailure.STOPPED, RunStep.BUILD), now(running).fault)
                page("stopped", running)
                page("failed", failed)
                robot.back()
                list("list-stopped", R.string.goalwork_state_stopped)
            }
        }
    }

    private fun install() {
        fixture.store.saveConversation(Conversation(CHAT, "Сон", 1L, 1L, messages = listOf(
            Message("u", "user", "Хочу две недели следить за сном. Плохо сплю после кофе.", 1L, "sent"),
            Message("a", "assistant", "Кофеин держится в крови до десяти часов. Попробуйте пить последнюю чашку до полудня и сравните ночи.", 2L, "complete"))))
        fixture.store.seedOpenChat(CHAT)
        fixture.install(liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
    }

    /** A run lives as long as the store that reserved it, so one store stays open for all variants. */
    private fun keeper() = MemoryStore(fixture.context, "${fixture.store.databaseName}-memory.db").also { keeper = it }

    private fun desk(activity: CloudTestActivity) = ViewModelProvider(activity)[GoalDesk::class.java]

    private fun open(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel, goal: AgentGoal) {
        scenario.onActivity { desk(it).showAgent(model, goal.fact.id) }
        robot.waitUntil {
            var shown = false
            scenario.onActivity { shown = desk(it).run { page?.id == goal.fact.id && !busy } }
            shown && robot.composedText(scenario, goal.fact.text)
        }
    }

    /** Runs [block] in a new shell for each width, font scale, and theme, and then gives the device its settings of before. */
    private fun inEachVariant(scales: List<Float> = listOf(1f, 1.5f), locale: String = "ru-RU",
        block: (ActivityScenario<CloudTestActivity>, ShellViewModel, (String) -> File) -> Unit) {
        val size = Regex("""Override size: (\S+)""").find(robot.shell("wm size"))?.groupValues?.get(1)
        val scale = robot.shell("settings get system font_scale")
        val language = robot.shell("cmd locale get-app-locales ${fixture.context.packageName}").substringAfter('[').substringBefore(']')
        fun system() = Resources.getSystem().configuration
        try {
            robot.shell("cmd locale set-app-locales ${fixture.context.packageName} --locales $locale")
            robot.waitUntil { robot.text(R.string.talk_no) == if (locale == "ru-RU") "Нет" else "No" }
            for (width in listOf(360 to 780, 864 to 930)) {
                val density = system().densityDpi / 160f
                robot.shell("wm size ${(width.first * density).roundToInt()}x${(width.second * density).roundToInt()}")
                robot.waitUntil { system().screenWidthDp == width.first }
                for (font in scales) {
                    robot.shell("settings put system font_scale $font")
                    robot.waitUntil { system().fontScale == font }
                    robot.lookPictures("${(font * 10).roundToInt()}") { _, file ->
                        fixture.launch().use { scenario ->
                            val model = checkNotNull(fixture.model)
                            robot.waitUntil { !model.loading && model.accountProvider != null && model.memoryPage.suggestions.ready }
                            scenario.onActivity { model.memoryPage.refresh() }
                            robot.waitUntil { model.memoryPage.facts != null }
                            scenario.onActivity { if (!model.memoryPage.reminders) model.memoryPage.changeReminders(true) }
                            model.memoryStore.connectedAccount = { model.memoryPage.recipient }
                            block(scenario, model, file)
                        }
                    }
                }
            }
        } finally {
            robot.shell("cmd locale set-app-locales ${fixture.context.packageName} --locales $language")
            robot.shell(if (scale.toFloatOrNull() == null) "settings delete system font_scale" else "settings put system font_scale $scale")
            robot.shell("wm size ${size ?: "reset"}")
        }
        assertEquals("", faults.joinToString("\n"))
    }

    /** Checks and saves the screen. With [whole], the page also scrolls to its end. */
    private fun picture(scenario: ActivityScenario<CloudTestActivity>, target: File, root: String, whole: Boolean = false) {
        // The edge of the scroll area can cut a control that was whole in the picture before.
        val whole48 = HashSet<String>()
        for (part in 1..5) {
            robot.awaitFrames(30)
            scenario.onActivity { activity ->
                // The placeholder of the answer ends with its own ellipsis.
                TextCheck.read(robot, activity, root).faults.filter { it.text != activity.getString(R.string.goalwork_answer) }.mapTo(faults) { "${target.name} $part: $it" }
                controls(activity, root, whole48).mapTo(faults) { "${target.name} $part: $it" }
            }
            robot.saveScreen(if (part == 1) target else File(target.parentFile, "${target.nameWithoutExtension}-$part.png"))
            if (!whole || !robot.scrollForward()) return
        }
    }

    /** The visible controls under [root] that are smaller than 48 dp or have no label. */
    private fun controls(activity: Activity, root: String, whole: MutableSet<String>): List<String> {
        val least = 48 * activity.resources.displayMetrics.density - 1
        val top = robot.nodes(activity, merged = true).firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == root } ?: return listOf("no $root")
        fun all(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::all)
        return all(top).filter { SemanticsActions.OnClick in it.config && it.boundsInWindow.height > 0 }.mapNotNull { node ->
            val label = node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() + node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
                listOfNotNull(node.config.getOrNull(SemanticsProperties.EditableText)?.text)
            val touch = node.touchBoundsInRoot
            val width = max(node.size.width.toFloat(), touch.width)
            val height = max(node.size.height.toFloat(), touch.height)
            when {
                label.none { it.isNotBlank() } -> "no label at ${node.boundsInWindow}"
                width >= least && height >= least -> null.also { whole += "$label" }
                "$label" in whole -> null
                else -> "small $width x $height: $label"
            }
        }
    }

    private companion object { const val CHAT = "talk-cards-chat" }
}
