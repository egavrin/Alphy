package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.EXA_TEST_KEY
import com.alpha.assistant.cloud.Endpoints
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.jsonResponse
import com.alpha.assistant.cloud.responsesCall
import com.alpha.assistant.cloud.responsesText
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.ToolGenerationTraceEvent
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.OWN_MARGIN_MS
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.weather.WeatherLocator
import com.alpha.assistant.weather.WeatherPlace
import kotlinx.coroutines.awaitCancellation
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Alpha 51, R3 and F1 to F3 (scenario test and live check of 2026-12-03): a spoken weather request shows its data on the stage. The real chat
 * provider runs the routing call, the search plan, the Exa search, and the grounded call on a loopback server, so the host rule of the weather
 * kinds runs as on the phone. The template calls answer from a script. The engine on the phone hears the request from a scripted recognizer.
 */
class VoiceWeatherScreenTest {
    private val fixture = ShellFixture("voice-weather")
    private val robot = ShellRobot("voice-weather")
    private val shell = TemplateShell(fixture, robot, FakeLiveTransport())
    private val audio = phoneAudio()
    private val ask = NextIdeas.ask

    @After fun remove() {
        NextIdeas.ask = ask
        shell.remove()
    }

    /**
     * F1: sources with a series (two days) give a line chart of the temperature in time. The data call has the rule of the time series, and
     * the grounded call has the rule that its sentence names no value (F2), so the voice says only the values of the screen.
     */
    @Test fun aForecastSeriesIsALineChart() = weather(CHART, "series") { file, talk, bodies ->
        assertTrue(file, file.startsWith("chart(\"$TITLE\""))
        assertTrue(file, "kind=\"line\"" in file && "-7" in file && "-5" in file)
        assertTrue(talk.calls.single().systemInstructions.contains(SERIES_RULE))
        assertTrue(bodies.any { "Ground the typed decision" in it && GROUNDED_RULE in it })
    }

    /** F1: one present value gives a short table of one row with the conditions, and no chart of one point. */
    @Test fun aPresentValueIsNoChart() = weather(NOW, "now") { file, _, _ ->
        assertTrue(file, file.startsWith("table(\"$TITLE\""))
        assertFalse(file, "chart(" in file)
    }

    /**
     * F3 and Alpha 52, L3 (live check: the dialog covered the screen, and the voice asked during it): a spoken weather request with no place
     * and no location permission opens no permission dialog. The request ends at once with the question of the voice for the city, and no
     * wait phrase sounds. The spoken city is a new turn that continues the request.
     */
    @Test fun aSpokenWeatherWithNoPlaceAsksAndHearsTheCity() {
        robot.shell("pm clear-permission-flags com.alpha.assistant android.permission.ACCESS_COARSE_LOCATION user-set user-fixed")
        val parts = ScriptedParts()
        val talk = PlaceTalk()
        val locator = object : WeatherLocator {
            override fun hasPermission() = false
            override suspend fun locate(): WeatherPlace = awaitCancellation()
        }
        val log = ArrayList<String>()
        try {
            fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts), weatherLocator = locator)
            fixture.launch().use { scenario ->
                val model = checkNotNull(fixture.model)
                robot.startPhone(scenario, model, audio)
                audio.say(parts, NO_PLACE)
                val endAt = SystemClock.uptimeMillis()
                // Alpha 52, L3: no permission dialog in the voice mode. The voice asks for the city only.
                robot.waitUntil(10_000) { assertEquals(null, model.weatherPermissionId); ASK in parts.spoken }
                log += "ask said ${SystemClock.uptimeMillis() - endAt} ms after the phrase end, no permission dialog"
                robot.waitUntil(10_000) { assertEquals(null, model.weatherPermissionId); model.phone.state == TalkState.FOLLOW }
                assertEquals(null, model.weatherPermissionId)
                assertTrue(audio.waitPhrases().toString(), audio.waitPhrases().isEmpty())
                // Speech that starts within the own-speech margin after the ask is no turn, so the person answers after it.
                SystemClock.sleep(OWN_MARGIN_MS + 200)
                audio.say(parts, CITY)
                // Alpha 52, K2: the city continues the weather request. Its routing call holds the request and the question of the voice.
                val app = shell.shown(model)
                log += "city screen shown ${SystemClock.uptimeMillis() - endAt} ms after the first phrase end"
                assertTrue(talk.asked.toString(), talk.asked == listOf(NO_PLACE, CITY))
                val turns = checkNotNull(talk.cityTurns).map { it.role to it.text }
                assertEquals(turns.toString(), listOf("user" to NO_PLACE, "assistant" to ASK), turns.dropLast(1))
                assertTrue(turns.toString(), turns.last().first == "user" && CITY in turns.last().second)
                assertTrue(checkNotNull(shell.finalFile(model, app.id)).startsWith("table(\"$CITY_TITLE\""))
                robot.awaitFrames(30)
                robot.saveScreen(File(fixture.context.getExternalFilesDir(null), "voice-weather").apply { mkdirs() }.let { File(it, "city-screen.png") })
                assertTrue(audio.waitPhrases().toString(), audio.waitPhrases().isEmpty())
                scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
                robot.waitUntil { parts.closes.get() == parts.opens.get() }
            }
        } finally {
            robot.shell("pm clear-permission-flags com.alpha.assistant android.permission.ACCESS_COARSE_LOCATION user-set user-fixed")
            File(fixture.context.getExternalFilesDir(null), "voice-weather").apply { mkdirs() }.let { File(it, "no-place.txt") }
                .writeText((log + "Spoken: ${parts.spoken}" + "Wait phrases: ${audio.waitPhrases()}").joinToString("\n", postfix = "\n"))
        }
    }

    /** The spoken [REQUEST] with the data call answered by [data]: [check] gets the stored file, the provider, and each server body. */
    private fun weather(data: String, picture: String, check: (String, WeatherTalk, List<String>) -> Unit) {
        NextIdeas.ask = { _, _, _ -> null }
        val bodies = CopyOnWriteArrayList<String>()
        LoopbackServer { raw, output ->
            bodies += raw.body
            when {
                raw.path == "/search" -> output.jsonResponse(JSONObject().put("results", JSONArray().put(JSONObject()
                    .put("title", SOURCE_TITLE).put("url", SOURCE_URL).put("highlights", JSONArray().put(SOURCE_TEXT)))))
                "Ground the typed decision" in raw.body -> output.responsesText(GROUNDED)
                "submit_chat_decision" in raw.body -> output.responsesCall("decision-0", "submit_chat_decision", ROUTING)
                "web_search" in raw.body -> output.responsesCall("call_search", "web_search", "{\"query\":\"погода Москва 3 декабря\"}")
                else -> output.responsesText(ANSWER)
            }
        }.use { server ->
            val parts = ScriptedParts()
            val talk = WeatherTalk(CloudChatProvider(fixture.keys, fixture.models, fixture.exa, Endpoints { server.url }), data)
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts))
                check(fixture.exa.saveSearchKey(EXA_TEST_KEY).isSuccess)
                fixture.launch().use { scenario ->
                    val model = checkNotNull(fixture.model)
                    val phases = CopyOnWriteArrayList<String>()
                    robot.waitUntil { !model.loading }
                    scenario.onActivity {
                        model.tools.generationTraceObserver = { event ->
                            if (event is ToolGenerationTraceEvent.Phase) phases += event.name + event.detail?.let { ":$it" }.orEmpty()
                        }
                    }
                    robot.startPhone(scenario, model, audio)
                    audio.say(parts, REQUEST)
                    val app = runCatching { shell.shown(model) }.getOrElse { failure ->
                        throw AssertionError("No screen: messages ${shell.messages(model).map { it.role + ": " + it.text }}, phases $phases", failure)
                    }
                    val file = checkNotNull(shell.finalFile(model, app.id))
                    assertFalse(phases.toString(), "data_rejected" in phases)
                    assertTrue(talk.calls.single().turns.single().text.contains(SOURCE_TEXT))
                    check(file, talk, bodies)
                    robot.waitUntil(30_000) { robot.composedText(scenario, TITLE) }
                    robot.awaitFrames(30)
                    robot.saveScreen(File(fixture.context.getExternalFilesDir(null), "voice-weather").apply { mkdirs() }.let { File(it, "weather-$picture.png") })
                    scenario.onActivity { model.chooseAppListening(false); model.endLiveVoice() }
                    robot.waitUntil { parts.closes.get() == parts.opens.get() }
                }
            }
            assertTrue(server.failures.toString(), server.failures.isEmpty())
            // The typed chat keeps the answer with no screen: only the spoken request gets the data screen (the routing call of a typed weather request
            // is the same, and its answer goes to the answer step, CloudWorkflowTest).
            assertTrue(bodies.any { "Ground the typed decision" in it })
        }
        SystemClock.sleep(100)
    }

    /**
     * The provider of the screen tests: the frame call during the search answers the first line of [data], the data call with the excerpts
     * answers [data], and each other template call (the early call) waits for its cancel. The follow call gives none.
     */
    private class WeatherTalk(private val cloud: ChatProvider, private val data: String) : ChatProvider {
        val calls = CopyOnWriteArrayList<CloudRequest>()
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (request.follow) return emit(CloudEvent.Follow("none", "", ""))
            if (request.generationStage != null) {
                val input = request.turns.last().text
                return when {
                    ChatToolReply.SEARCH_FRAME in input -> AgentScriptProvider(data.lines().first() + "\n").respond(key, request, session, emit)
                    "\nSource [1] excerpt: " in input -> { calls += request; AgentScriptProvider(data).respond(key, request, session, emit) }
                    else -> awaitCancellation()
                }
            }
            cloud.respond(key, request, session, emit)
        }
    }

    /**
     * The provider of the test with no place: the routing call of [NO_PLACE] asks the host for the place, as a local forecast does, and the
     * routing call of [CITY] answers in words. Each template call waits for its cancel, and the follow call gives none.
     */
    private class PlaceTalk : ChatProvider {
        val asked = CopyOnWriteArrayList<String>()
        /** The turns of the routing call of [CITY]. */
        @Volatile var cityTurns: List<com.alpha.assistant.cloud.CloudTurn>? = null
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            if (request.follow) return emit(CloudEvent.Follow("none", "", ""))
            if (request.generationStage != null) {
                if (CITY !in request.turns.last().text) awaitCancellation()
                return AgentScriptProvider(CITY_SCREEN).respond(key, request, session, emit)
            }
            val text = request.decisionContext?.originalUserTurn?.text ?: request.turns.last().text
            if (request.chatDecision) asked += text
            // The host gives no place at once, and the chat provider asks for the city with its text, as CloudProvider does (Alpha 52, L3).
            if (text == NO_PLACE) try { request.weatherLocation!!.invoke() } catch (failure: com.alpha.assistant.cloud.CloudFailure) {
                assertEquals("weather_location", failure.code)
                return emit(CloudEvent.RoundComplete(chatDecision("clarify", failure.message), false))
            }
            if (text == CITY) cityTurns = request.turns
            emit(CloudEvent.RoundComplete(if (text == CITY) JSONObject(chatDecision("screen", CITY_ANSWER, "The weather in Kazan now."))
                .put("show", true).toString() else chatDecision("answer", "Fixture response"), false))
        }
    }

    private companion object {
        const val REQUEST = "Какая погода в Москве?"
        const val TITLE = "Погода в Москве"
        const val SOURCE_TITLE = "Погода в Москве на 3 и 4 декабря"
        const val SOURCE_URL = "https://example.com/weather/moscow"
        const val SOURCE_TEXT = "Москва, прогноз на 3 и 4 декабря. 3 декабря: днём −3 °C, ночью −7 °C, облачно, слабый снег. " +
            "4 декабря: днём −1 °C, ночью −5 °C, пасмурно."
        /** The routing call answers with the weather kind and a required search, as the chat model does for a named place. */
        val ROUTING = JSONObject().put("kind", "weather_answer").put("text", "Смотрю прогноз для Москвы.").put("brief", "")
            .put("search", "required").put("show", false).put("family", "explain").toString()
        /** The grounded call of a spoken weather request gives the data screen with the sourced brief. */
        val GROUNDED = JSONObject().put("kind", "screen").put("text", "Вот прогноз для Москвы на два дня [1].")
            .put("brief", "The weather in Moscow on 3 and 4 December: day and night temperature [1].")
            .put("search", "required").put("show", false).put("family", "data").toString()
        /** The answer step, which a weather answer with no screen gets. */
        const val ANSWER = "В Москве 3 декабря днём −3 °C, облачно [1]."
        /** F1: the rule of the data call for a measure in time (kit/prompt.md, section "Template data"). */
        const val SERIES_RULE = "over the hours of a day or over days"
        /** F2: the rule of the grounded call of a spoken searched data screen (CloudProvider). */
        const val GROUNDED_RULE = "no number and no value of the sources"
        /** The forecast of two days and two times as a line chart: each number is in [SOURCE_TEXT], whose minus is U+2212 as on weather pages. */
        val CHART = listOf("chart(\"$TITLE\", lang=\"ru\", kind=\"line\")", "control = mark(\"3 дек, день\")",
            "p1 = point(\"3 дек, день\", -3)", "p2 = point(\"3 дек, ночь\", -7)", "p3 = point(\"4 дек, день\", -1)", "p4 = point(\"4 дек, ночь\", -5)",
            "card = card(\"Москва, °C\", \"Облачно, слабый снег.\")",
            "say = \"Смотри: в Москве облачно и холодно.\"").joinToString("\n", postfix = "\n")
        /** The present weather as a table of one row. */
        val NOW = listOf("table(\"$TITLE\", lang=\"ru\")", "head = head([\"Время\", \"Днём, °C\", \"Небо\"])",
            "r1 = row(\"3 декабря\", [-3, \"облачно\"])", "card = card(\"Москва, 3 декабря\", \"Облачно, слабый снег.\")",
            "say = \"Смотри: в Москве облачно и холодно.\"").joinToString("\n", postfix = "\n")
        /** F3: a request with no place, the city that the person says, and the answer of the city. */
        const val NO_PLACE = "Покажи погоду."
        const val CITY = "Казань."
        const val CITY_ANSWER = "В Казани минус пять."
        const val CITY_TITLE = "Погода в Казани"
        /** The weather screen of the city: the present weather as a table of one row. */
        val CITY_SCREEN = listOf("table(\"$CITY_TITLE\", lang=\"ru\")", "head = head([\"Время\", \"Сейчас, °C\", \"Небо\"])",
            "r1 = row(\"3 декабря\", [-5, \"облачно\"])", "card = card(\"Казань, 3 декабря\", \"Облачно.\")",
            "say = \"Смотри: в Казани облачно.\"").joinToString("\n", postfix = "\n")
        /** The sentence of the voice while the permission dialog waits (R.string.voice_weather_place). */
        const val ASK = "Назови город или разреши геопозицию в настройках."
    }
}
