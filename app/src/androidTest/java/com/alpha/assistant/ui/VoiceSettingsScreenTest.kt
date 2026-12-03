package com.alpha.assistant.ui

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.state.ToggleableState
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.LiveVoice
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

    private val common = listOf("Голосовой режим", PHONE, GPT_LIVE, "Голос ассистента", "Женский", "Мужской")
    /** «Кто слушает» is one drop-down row (Alpha 51, R5): its label and the chosen value. The other values are in its menu. */
    private val listeners = listOf("Кто слушает", "Ребёнок 7–10 лет")
    private val phoneRows = common + "Прослушать" + listeners + listOf("Когда слушать", "По слову «Альфи»", "Всегда",
        "Слушать «Альфи» на экране чата", "Проверка")
    private val gptLiveRows = common + listeners + "Проверка"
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
                assertEquals(listOf("Ребёнок 7–10 лет"), rows(scenario).filter { it in values })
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
                assertEquals("Ребёнок 7–10 лет", field { it.getOrNull(SemanticsProperties.StateDescription) })
                robot.reveal("Кто слушает")
                robot.click("Кто слушает")
                robot.waitFor("Взрослый")
                robot.awaitFrames(20)
                robot.saveScreen(evidence("listener-open.png"))
                robot.click("Взрослый")
                robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).listener == com.alpha.assistant.voice.Listener.ADULT }
                robot.waitUntil { rows(scenario).filter { it in values } == listOf("Взрослый") }
                assertEquals("Взрослый", field { it.getOrNull(SemanticsProperties.StateDescription) })
                lines += "Chosen: Взрослый"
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
            for (label in listOf(PHONE, "Женский", "По слову «Альфи»", "Слушать «Альфи» на экране чата")) assertTrue(label, checked(scenario, label))
            val stored = VoiceSettings(fixture.context, fixture.voiceStore)
            assertEquals(VoiceEngineKind.PHONE, stored.engine)
            assertEquals(LiveVoice.FEMALE, stored.liveVoice)
            assertEquals(ListenWay.NAME, stored.listenWay)
            assertTrue(stored.appListening)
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
     * «Решения на телефоне» is inside the closed block «Проверка», after the other check tools, only with the engine on the phone. It lists
     * the questions that the phone may answer, with the real model.json: no «Поиск фото».
     */
    @Test fun decisionsBlockIsInsideTheCheck() {
        fixture.install()
        val lines = ArrayList<String>()
        fixture.launch().use { scenario ->
            openVoice(scenario)
            assertFalse(robot.composedText(scenario, DECISIONS))
            robot.reveal("Проверка")
            robot.click("Проверка")
            robot.reveal(DECISIONS)
            robot.waitUntil { DECISIONS in rows(scenario) }
            val texts = rows(scenario)
            lines += "Phone, «Проверка» open: $texts"
            assertTrue("after the voice sample", texts.indexOf(DECISIONS) > texts.indexOf("Нажмите «Прослушать», и здесь появится время голоса."))
            assertEquals(listOf("Команды шагов", "Номер шага", "Ответ на подсказку"),
                texts.filter { it.matches(Regex("^[^:]+: (проверка|на телефоне|в облаке)\\. Сравнено \\d+, совпало \\d+\\.$")) }.map { it.substringBefore(":") })
            assertFalse(texts.any { it.startsWith("Поиск фото") })
            robot.reveal(GPT_LIVE, forward = false)
            robot.click(GPT_LIVE)
            robot.waitUntil { VoiceSettings(fixture.context, fixture.voiceStore).engine == VoiceEngineKind.GPT_LIVE }
            robot.waitUntil { DECISIONS !in rows(scenario) }
            lines += "GPT-Live, «Проверка» open: ${rows(scenario)}"
        }
        evidence("decisions-block.txt").writeText(lines.joinToString("\n", postfix = "\n"))
    }

    private companion object {
        const val DECISIONS = "Решения на телефоне"
        const val PHONE = "На телефоне · русский и английский"
        const val GPT_LIVE = "GPT-Live · другие языки, платно"
        /** The scroll range of the screen of the phone engine with four listener rows (red run of Alpha 51 on emulator-5594). */
        const val SCROLL_BEFORE_PX = 198f
    }
}
