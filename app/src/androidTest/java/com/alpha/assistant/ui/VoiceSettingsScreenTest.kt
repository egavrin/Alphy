package com.alpha.assistant.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.LiveVoice
import androidx.lifecycle.viewModelScope
import com.alpha.assistant.voice.DecisionModel
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.ListenWay
import com.alpha.assistant.voice.SileroSpeaker
import com.alpha.assistant.voice.VoiceEngineKind
import com.alpha.assistant.voice.VoiceSettings
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlinx.coroutines.launch
import java.io.File

/**
 * The screen «Настройки» → «Голос» that the owner approved on 2026-12-03 (T1, T2, T4): the rows in order for each engine, the defaults of a new
 * install, one voice choice for both engines, and the block «Проверка». The texts are literal, as the owner approved them.
 */
class VoiceSettingsScreenTest {
    private val fixture = ShellFixture("voice-screen", freshVoice = true)
    private val robot = ShellRobot("voice-screen")
    private val night = robot.shell("cmd uimode night").let { Regex("""Night mode: (\S+)""").find(it)?.groupValues?.get(1) ?: "auto" }

    @After fun remove() {
        robot.shell("cmd uimode night $night")
        fixture.remove()
    }

    private val common = listOf("Голосовой режим", PHONE, GPT_LIVE)
    private val speakers = listOf("Голос ассистента", "Женский", "Мужской")
    /** «Кто слушает» is one drop-down row (Alpha 51, R5): its label and the chosen value. The other values are in its menu. */
    private val listeners = listOf("Кто слушает", "Взрослый")
    private val phoneRows = common + robot.text(R.string.res_voice_phone) + speakers + listOf("Прослушать", "Звучание голоса", "Silero · без интернета") + listeners + listOf("Когда слушать", "По слову «Альфи»", "Всегда",
        "Слушать «Альфи» на экране чата", MODEL, PHONE_DECISIONS, "Проверка")
    private val gptLiveRows = common + robot.text(R.string.res_voice_gpt) + speakers + listeners + "Проверка"
    private val removed = listOf("Источник голоса", "Распознавание речи", "Читать ответы вслух", "Непрерывный голосовой сеанс", "Голос Силеро",
        "Голосовой движок", "Начать непрерывный сеанс", "Проба распознавания")

    /** The texts of the detail column after the title «Голос», in the order of the semantics tree. */
    private fun rows(scenario: ActivityScenario<*>): List<String> {
        val texts = ArrayList<String>()
        scenario.onActivity { activity ->
            fun visit(node: SemanticsNode) {
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { texts += it.text.trimEnd() }
                node.children.forEach(::visit)
                // The value of a read-only field comes after its label.
                node.config.getOrNull(SemanticsProperties.EditableText)?.let { texts += it.text.trimEnd() }
            }
            robot.nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" }.forEach(::visit)
        }
        return texts.dropWhile { it != "Голос" }.drop(1)
    }

    /** The checked state of the merged row whose text is [label]. */
    private fun checked(scenario: ActivityScenario<*>, label: String): Boolean {
        var on: Boolean? = null
        scenario.onActivity { activity ->
            val node = robot.nodes(activity, merged = true).first { node -> node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true }
            on = node.config.getOrNull(SemanticsProperties.Selected) ?: (node.config.getOrNull(SemanticsProperties.ToggleableState) == ToggleableState.On)
        }
        return checkNotNull(on)
    }

    /** The scroll range of the detail column in pixels, and the size of the window in dp. */
    private fun scrollRange(scenario: ActivityScenario<*>): String {
        var line = ""
        scenario.onActivity { activity ->
            val range = robot.nodes(activity).firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                ?.takeIf { _ -> generateSequence(it) { node -> node.parent }.any { p -> p.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" } } }
            val metrics = activity.resources.configuration
            line = "window ${metrics.screenWidthDp} x ${metrics.screenHeightDp} dp, density ${activity.resources.displayMetrics.density}, " +
                "scroll max ${range?.maxValue?.invoke() ?: 0f} px"
        }
        return line
    }

    /** The largest scroll value of the detail column in pixels. */
    private fun scrollMax(scenario: ActivityScenario<*>): Float {
        var max = 0f
        scenario.onActivity { activity ->
            max = robot.nodes(activity).firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                ?.takeIf { _ -> generateSequence(it) { node -> node.parent }.any { p -> p.config.getOrNull(SemanticsProperties.TestTag) == "settings-detail" } } }
                ?.maxValue?.invoke() ?: 0f
        }
        return max
    }

    /**
     * Alpha 51, R5: «Кто слушает» is one row with its label and the chosen value. A tap opens the menu of the four values, and a choice changes
     * the stored listener and the row. The row is a drop-down list for a screen reader, with the chosen value as its state. The screen of the
     * phone engine needs less scroll than with four rows ([SCROLL_BEFORE_PX], measured on the same emulator before the change).
     */
    @Test fun theListenerChoiceIsOneDropDownRow() {
        robot.shell("cmd uimode night no")
        fixture.install()
        val lines = ArrayList<String>()
        try {
            fixture.launch().use { scenario ->
                openVoice(scenario)
                robot.waitUntil { rows(scenario).contains("Проверка") }
                robot.awaitFrames(30)
                robot.saveScreen(evidence("listener-closed.png"))
                val scroll = scrollMax(scenario)
                lines += "Phone: ${scrollRange(scenario)}"
                lines += "Rows: ${rows(scenario)}"
                val values = listOf("Ребёнок 4–6 лет", "Ребёнок 7–10 лет", "Подросток", "Взрослый")
                assertEquals(listOf("Взрослый"), rows(scenario).filter { it in values })
                assertTrue("scroll $scroll px, before $SCROLL_BEFORE_PX px", scroll < SCROLL_BEFORE_PX)
                fun field(read: (androidx.compose.ui.semantics.SemanticsConfiguration) -> Any?): Any? {
                    var result: Any? = null
                    scenario.onActivity { activity ->
                        result = robot.nodes(activity).firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Кто слушает") == true }
                            ?.config?.let(read)
                    }
                    return result
                }
                assertEquals(androidx.compose.ui.semantics.Role.DropdownList, field { it.getOrNull(SemanticsProperties.Role) })
                assertEquals("Взрослый", field { it.getOrNull(SemanticsProperties.StateDescription) })
                robot.reveal("Кто слушает")
                robot.click("Кто слушает")
                robot.waitFor("Ребёнок 7–10 лет")
                robot.awaitFrames(20)
                robot.saveScreen(evidence("listener-open.png"))
                robot.click("Ребёнок 7–10 лет")
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).listener == com.alpha.assistant.voice.Listener.CHILD_7_10 }
                robot.waitUntil { rows(scenario).filter { it in values } == listOf("Ребёнок 7–10 лет") }
                assertEquals("Ребёнок 7–10 лет", field { it.getOrNull(SemanticsProperties.StateDescription) })
                lines += "Chosen: Ребёнок 7–10 лет"
            }
        } finally { evidence("listener.txt").writeText(lines.joinToString("\n", postfix = "\n")) }
    }

    private fun openVoice(scenario: ActivityScenario<CloudTestActivity>) {
        val model = checkNotNull(fixture.model)
        robot.waitUntil { !model.loading }
        robot.openDrawer(scenario)
        robot.click(robot.text(R.string.settings))
        robot.awaitDrawerClosed(scenario)
        robot.waitUntil { robot.composed(scenario, "settings-pane") }
        robot.click(robot.text(R.string.settings_voice))
        robot.waitFor("Голосовой режим")
    }

    private fun evidence(name: String) = File(fixture.context.getExternalFilesDir(null), "voice-settings").apply { mkdirs() }.let { File(it, name) }

    /** T1 and T2: the rows of each engine, the defaults of a new install, and the pictures in the light theme. */
    @Test fun rowsOfEachEngineAndDefaults() {
        robot.shell("cmd uimode night no")
        fixture.install()
        val lines = ArrayList<String>()
        fixture.launch().use { scenario ->
            openVoice(scenario)
            robot.waitUntil { rows(scenario).size == phoneRows.size }
            lines += "Phone rows: ${rows(scenario)}"
            assertEquals(phoneRows, rows(scenario))
            for (label in listOf(PHONE, "Женский", "По слову «Альфи»")) assertTrue(label, checked(scenario, label))
            assertFalse(checked(scenario, "Слушать «Альфи» на экране чата"))
            val stored = VoiceSettings(fixture.context, fixture.voiceStore)
            assertEquals(VoiceEngineKind.PHONE, stored.engine)
            assertEquals(LiveVoice.FEMALE, stored.liveVoice)
            assertEquals(ListenWay.NAME, stored.listenWay)
            assertFalse(stored.appListening)
            robot.awaitFrames(30)
            robot.saveScreen(evidence("voice-screen.png"))
            lines += "Phone: ${scrollRange(scenario)}"
            robot.click(GPT_LIVE)
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.GPT_LIVE }
            robot.waitUntil { rows(scenario).size == gptLiveRows.size }
            lines += "GPT-Live rows: ${rows(scenario)}"
            assertEquals(gptLiveRows, rows(scenario))
            robot.awaitFrames(30)
            robot.saveScreen(evidence("voice-screen-gpt-live.png"))
            lines += "GPT-Live: ${scrollRange(scenario)}"
            for (gone in removed) assertFalse(gone, robot.composedText(scenario, gone))
        }
        evidence("rows.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /** T2: «Мужской» is one stored choice, and GPT-Live starts with its male voice. */
    @Test fun maleVoiceStartsGptLiveMale() {
        val socket = FakeLiveTransport()
        fixture.install(liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        fixture.launch().use { scenario ->
            openVoice(scenario)
            robot.reveal("Мужской")
            robot.click("Мужской")
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).liveVoice == LiveVoice.MALE }
            robot.click(GPT_LIVE)
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.GPT_LIVE }
            val model = checkNotNull(fixture.model)
            scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil { socket.sentOf("session.start").isNotEmpty() }
            val voice = socket.sentOf("session.start").first().getJSONObject("session").getJSONObject("audio").getJSONObject("output").getString("voice")
            assertEquals("flitz", voice)
            scenario.onActivity { model.endLiveVoice() }
        }
    }

    /** T2: «Мужской» makes the engine on the phone speak with the Silero speaker EUGENE, and «Женский» with XENIA. */
    @Test fun maleVoiceMakesThePhoneSpeakEugene() {
        val parts = ScriptedParts()
        val audio = phoneAudio()
        fixture.install(chat = ReplyProvider { "Привет." }, phoneVoice = phoneSetup(audio, parts))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            // The listening for the name would take the same scripted parts, so it goes off first.
            scenario.onActivity { model.chooseAppListening(false) }
            // The default «Женский» first, then «Мужской» chosen on the screen.
            for ((label, speaker) in listOf("Женский" to SileroSpeaker.XENIA, "Мужской" to SileroSpeaker.EUGENE)) {
                if (speaker == SileroSpeaker.EUGENE) {
                    openVoice(scenario)
                    robot.reveal(label)
                    robot.click(label)
                    robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).liveVoice == LiveVoice.MALE }
                }
                parts.speakers.clear()
                robot.startPhone(scenario, model, audio)
                audio.say(parts, "Привет.")
                robot.waitUntil { parts.speakers.isNotEmpty() }
                assertEquals(label, setOf(speaker), parts.speakers.toSet())
                scenario.onActivity { model.endLiveVoice() }
                robot.waitUntil { parts.closes.get() == parts.opens.get() }
            }
        }
    }

    /** T4: «Проверка» is closed at first. Open, it shows the recognition sample and the timing lines of the voice sample. */
    @Test fun checkBlockOpensWithSamples() {
        val assets = robot.instrumentation.context.assets
        val file = "voice/explain-heart.wav"
        val expected = org.json.JSONObject(assets.open("gigaam/parity.json").bufferedReader().use { it.readText() }).getJSONArray("items")
            .let { a -> List(a.length()) { a.getJSONObject(it) } }.first { it.getString("file") == file }.getString("text")
        fixture.install(microphone = com.alpha.assistant.voice.pacedMicrophone(com.alpha.assistant.voice.wavSamples(assets.open(file).use { it.readBytes() })))
        val lines = ArrayList<String>()
        fixture.launch().use { scenario ->
            robot.allowMicrophone(scenario)
            openVoice(scenario)
            assertFalse(robot.composedText(scenario, "Проба распознавания"))
            assertFalse(robot.composedText(scenario, "Записать фразу"))
            robot.reveal("Прослушать")
            robot.click("Прослушать")
            robot.reveal("Проверка")
            robot.click("Проверка")
            robot.reveal("Проба распознавания")
            robot.reveal("Записать фразу")
            robot.click("Записать фразу")
            robot.waitUntil(120_000) { "Текст: $expected" in rows(scenario) }
            val sentence = Regex("""^Предложение \d+: первый звук \d+ мс, всё предложение \d+ мс, длина звука \d+ мс$""")
            val load = Regex("""^Загрузка голоса: \d+ мс$""")
            robot.waitUntil(60_000) {
                val texts = rows(scenario)
                texts.any(sentence::matches) && texts.any(load::matches)
            }
            lines += rows(scenario)
        }
        evidence("check-block.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /**
     * Alpha 53, D4: «Решения фраз» is inside the closed block «Проверка», after the other check tools, only with the engine on the phone. It
     * shows the version of the shipped model, the source in use, and the median time, and no proof: no states, no counts, no reset.
     */
    @Test fun decisionsBlockIsInsideTheCheck() {
        robot.shell("cmd uimode night no")
        fixture.install()
        val lines = ArrayList<String>()
        fixture.launch().use { scenario ->
            openVoice(scenario)
            assertFalse(robot.composedText(scenario, DECISIONS))
            robot.reveal("Проверка")
            robot.click("Проверка")
            robot.reveal("Нажмите «Прослушать», и здесь появится время голоса.")
            robot.awaitFrames(30)
            robot.saveScreen(evidence("check-open.png"))
            robot.reveal(DECISIONS)
            robot.waitUntil { DECISIONS in rows(scenario) }
            val texts = rows(scenario)
            lines += "Phone, «Проверка» open: $texts"
            lines += "Phone: ${scrollRange(scenario)}"
            assertTrue("after the voice sample", texts.indexOf(DECISIONS) > texts.indexOf("Нажмите «Прослушать», и здесь появится время голоса."))
            // Alpha 54, S4: plain words first, and the model id only on the last line as its version.
            assertEquals(listOf(DECISIONS, "Команды понимает: телефон", "Время решения: замеров ещё нет.",
                "Версия модели: d9r9-r9-a-lines-q4-2026-12-04"), texts.dropWhile { it != DECISIONS })
            for (gone in listOf("Решения на телефоне", "Решать на телефоне", "Начать проверку заново")) assertFalse(gone, robot.composedText(scenario, gone))
            robot.awaitFrames(30)
            robot.saveScreen(evidence("check-decisions.png"))
            robot.reveal(GPT_LIVE, forward = false)
            robot.click(GPT_LIVE)
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.GPT_LIVE }
            robot.waitUntil { DECISIONS !in rows(scenario) }
            lines += "GPT-Live, «Проверка» open: ${rows(scenario)}"
        }
        evidence("decisions-block.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /**
     * W6: «Последний проход по шагам» in «Проверка» tells, with no cable, when the last walk of this app run started, its steps, the last step
     * that sounded and the last step that it showed, why it ended and what ended it, and the changes with no touch, in plain words (P0 of Alpha 58). It stands before «Решения фраз».
     */
    @Test fun walkBlockTellsHowTheLastWalkEnded() {
        robot.shell("cmd uimode night no")
        fixture.install()
        val started = 1_764_850_000_000L
        val lines = ArrayList<String>()
        try {
            fixture.launch().use { scenario ->
                openVoice(scenario)
                scenario.onActivity { WalkLog.last = WalkRun(started, steps = 5, step = 1, end = WalkStop.PRESS, failed = 2, waitedMs = 8_200, unmarked = 1, sounded = 2) }
                robot.reveal("Проверка")
                robot.click("Проверка")
                robot.reveal(WALK)
                robot.waitUntil { WALK in rows(scenario) }
                val texts = rows(scenario)
                lines += "Phone, «Проверка» open: $texts"
                val time = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.ROOT).format(java.util.Date(started))
                assertEquals(listOf(WALK, "Начало: $time", "Шагов: 5. Прозвучал шаг 2, показан шаг 1", "Конец: шаг 2 не открылся за 8 с",
                    "Изменений экрана без касания: 1"),
                    texts.dropWhile { it != WALK }.takeWhile { it != DECISIONS })
                assertTrue("before the decisions", texts.indexOf(WALK) < texts.indexOf(DECISIONS))
                robot.awaitFrames(30)
                robot.saveScreen(evidence("check-walk.png"))
                scenario.onActivity { WalkLog.last = WalkRun(started, steps = 5, step = 5, end = WalkStop.LAST) }
                robot.waitUntil { "Конец: дошёл до конца" in rows(scenario) }
                scenario.onActivity { WalkLog.last = WalkRun(started, steps = 5, step = 2, end = WalkStop.TAP, cause = "касание: Шаги → 3") }
                robot.waitUntil { "Конец: остановлен вашим касанием экрана" in rows(scenario) && "Что остановило: касание: Шаги → 3" in rows(scenario) }
                scenario.onActivity { WalkLog.last = WalkRun(started, steps = 5, step = 2) }
                robot.waitUntil { "Конец: ещё идёт" in rows(scenario) }
                scenario.onActivity { WalkLog.last = null }
                robot.waitUntil { "Проходов по шагам ещё не было." in rows(scenario) }
                lines += "Phone, no walk: ${rows(scenario).dropWhile { it != WALK }.takeWhile { it != DECISIONS }}"
            }
        } finally { WalkLog.last = null }
        evidence("walk-block.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    /**
     * A1, A9: «Проверка» holds the empty field «Адрес хранилища» with its hint and the block of the last store answer, before the block of the
     * last walk. An earlier test of this run can leave a store record, so the block shows a record or its empty line.
     */
    @Test fun theCheckHoldsTheStoreAddressAndTheLastStoreAnswer() {
        robot.shell("cmd uimode night no")
        fixture.install()
        fixture.launch().use { scenario ->
            openVoice(scenario)
            robot.reveal("Проверка")
            robot.click("Проверка")
            robot.reveal("Последний ответ из хранилища")
            robot.waitUntil { "Последний ответ из хранилища" in rows(scenario) }
            val texts = rows(scenario)
            val field = texts.indexOf("Адрес хранилища")
            assertEquals(listOf("Адрес хранилища", "Например, http://192.168.1.20:4747. Пусто — без хранилища.", "Последний ответ из хранилища"),
                texts.drop(field).filter { it.isNotEmpty() }.take(3))
            assertTrue(texts.toString(), field >= 0 && texts.indexOf("Последний ответ из хранилища") < texts.indexOf(WALK))
            assertEquals("", VoiceSettings(fixture.context, fixture.voiceStore).storeAddress)
        }
    }

    /**
     * Alpha 53, D3 and D5 d, e, g. «Модель решений» is one drop-down row for the engine on the phone, «На телефоне» on a fresh install and after
     * an update from the stored preferences of Alpha 52 (also with its switch «Решать на телефоне» off). With no Typesafe key, «Jev» is
     * disabled in the menu with its reason. «OpenAI» (the account is OpenAI) is chosen and stored. With the key saved, «Jev» is chosen; with the
     * key deleted, the row shows «На телефоне» and the reason, and the stored choice stays «Jev». GPT-Live has no row.
     */
    @Test fun theDecisionModelRow() {
        robot.shell("cmd uimode night no")
        val lines = ArrayList<String>()
        assertEquals("fresh install", DecisionModel.PHONE, VoiceSettings(fixture.context, fixture.voiceStore).decisionModel)
        fixture.context.getSharedPreferences(fixture.voiceStore, android.content.Context.MODE_PRIVATE).edit().putString("engine", "PHONE")
            .putString("listener", "CHILD_7_10").putString("live_voice", "FEMALE").putString("listen_way", "NAME").putBoolean("app_listening", true).commit()
        val proof = fixture.context.getSharedPreferences(ALPHA_52_PROOF, android.content.Context.MODE_PRIVATE)
        val kept = proof.all.toMap()
        proof.edit().putBoolean("on", false).putString("d3r3-r3a-l14-labels-drop25-q4-2026-12-03/user_command/state", "CLOUD")
            .putInt("d3r3-r3a-l14-labels-drop25-q4-2026-12-03/user_command/compared", 300).commit()
        try {
            assertEquals("update from Alpha 52", DecisionModel.PHONE, VoiceSettings(fixture.context, fixture.voiceStore).decisionModel)
            lines += "Default: fresh install and Alpha 52 preferences (switch off) give PHONE"
            fixture.install()
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                openVoice(scenario)
                robot.waitUntil { rows(scenario).contains(MODEL) }
                robot.awaitFrames(30)
                robot.saveScreen(evidence("voice-screen-decisions.png"))
                lines += "Rows: ${rows(scenario)}"
                lines += "Phone: ${scrollRange(scenario)}"
                fun field(read: (androidx.compose.ui.semantics.SemanticsConfiguration) -> Any?): Any? {
                    var result: Any? = null
                    scenario.onActivity { activity ->
                        result = robot.nodes(activity).firstOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(MODEL) == true }
                            ?.config?.let(read)
                    }
                    return result
                }
                assertEquals(androidx.compose.ui.semantics.Role.DropdownList, field { it.getOrNull(SemanticsProperties.Role) })
                assertEquals(PHONE_DECISIONS, field { it.getOrNull(SemanticsProperties.StateDescription) })
                fun enabled(label: String) = generateSequence(robot.waitFor(label)) { it.parent }.take(3).all { it.isEnabled }
                robot.reveal(MODEL)
                robot.click(MODEL)
                assertFalse("Jev with no key", enabled(JEV_MISSING))
                assertTrue(enabled(OPENAI))
                robot.awaitFrames(20)
                robot.saveScreen(evidence("decision-menu.png"))
                robot.click(OPENAI)
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).decisionModel == DecisionModel.OPENAI }
                robot.waitUntil { field { it.getOrNull(SemanticsProperties.StateDescription) } == OPENAI }
                lines += "Menu: «$JEV_MISSING» disabled, «OpenAI» chosen and stored"
                check(fixture.typesafe.saveSearchKey("ts-test-only").isSuccess)
                scenario.onActivity { model.viewModelScope.launch { model.typesafeKey.refresh() } }
                robot.waitUntil { model.typesafeKey.saved == true }
                robot.click(MODEL)
                robot.click(JEV)
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).decisionModel == DecisionModel.JEV }
                robot.waitUntil { field { it.getOrNull(SemanticsProperties.StateDescription) } == JEV }
                scenario.onActivity { model.typesafeKey.clear() }
                robot.waitUntil { field { it.getOrNull(SemanticsProperties.StateDescription) } == PHONE_DECISIONS }
                robot.waitUntil { robot.composedText(scenario, FALLBACK) }
                assertEquals(DecisionModel.JEV, VoiceSettings(fixture.context, fixture.voiceStore).decisionModel)
                robot.awaitFrames(30)
                robot.saveScreen(evidence("decision-fallback.png"))
                lines += "Jev with the key, then the key deleted: the row shows «На телефоне» and «$FALLBACK»; Jev stays stored"
                robot.reveal(GPT_LIVE, forward = false)
                robot.click(GPT_LIVE)
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.GPT_LIVE }
                robot.waitUntil { MODEL !in rows(scenario) }
                lines += "GPT-Live: no row"
            }
        } finally {
            proof.edit().clear().apply { kept.forEach { (k, v) -> when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is String -> putString(k, v) } } }.commit()
            evidence("decision-row.txt").writeText(lines.joinToString("\n", postfix = "\n"))
        }
    }

    private companion object {
        const val DECISIONS = "Решения фраз"
        const val WALK = "Последний проход по шагам"
        /** Alpha 54, S4: the row and its values in plain words. */
        const val MODEL = "Кто понимает команды"
        const val PHONE_DECISIONS = "Телефон · без интернета"
        const val JEV = "Jev · облако"
        const val OPENAI = "OpenAI · облако"
        const val JEV_MISSING = "Jev · нужен ключ в «Сервис ИИ»"
        const val FALLBACK = "Jev недоступен: команды понимает телефон."
        /** The preference file of the proof of Alpha 52, which Alpha 53 no longer reads. */
        const val ALPHA_52_PROOF = "alpha_local_decisions"
        const val PHONE = "Распознавание на телефоне"
        const val GPT_LIVE = "GPT-Live · другие языки, платно"
        /** The scroll range of the screen of the phone engine with four listener rows (red run of Alpha 51 on emulator-5594). */
        const val SCROLL_BEFORE_PX = 198f
    }
}
