package com.alpha.assistant.ui

import android.graphics.Rect
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.tools.appfile.plan
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import kotlinx.coroutines.CompletableDeferred
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.roundToInt

class StageGamesTest {
    private val rig = LiveStageRig("stage-games")
    private val robot = rig.robot

    @After fun remove() = rig.remove()

    @Test fun aQuizRetriesAndEnds() = play("game-pick-1-en")

    @Test fun aSortKeepsPicturesInTheirGroups() = play("game-sort-1-en")

    @Test fun anOrderKeepsPicturesInTheirNumberedPlaces() = play("game-order-1-en")

    @Test fun theLookOfAGame() {
        val fixture = InstrumentationRegistry.getArguments().getString("gameLook") ?: "game-pairs-2-ru"
        play(fixture)
    }

    @Test fun aGameReplacesAnExplainerAfterRouting() = routedGame(previewFirst = true)

    @Test fun aGameCancelsAnExplainerBeforeItsFirstFrame() = routedGame(previewFirst = false)

    @Test fun theChoicePanelAcceptsAccessibilityAndVoicePresses() {
        val text = plan("template/game-sort-1-en")
        val talk = StreamTalk(listOf(Streamed(halves(text), gapMs = 30)))
        val pressRequest = "Put the carrot with the vegetables."
        val provider = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                if (request.chatDecision && request.decisionContext?.originalUserTurn?.text == pressRequest) {
                    emit(CloudEvent.RoundComplete(chatDecision("press", "Vegetables.", "Vegetables"), false))
                } else talk.respond(key, request, session, emit)
            }
        }
        rig.shell.live(provider, audio = rig.audio) { _, model, _ ->
            rig.socket.say(SCREEN_REQUEST, "d1", 100)
            val id = rig.shownApp(model)
            fun state() = JSONObject(rig.shell.stored(model, id).state)
            fun controls() = checkNotNull(ShownScreen.of(rig.shell.stored(model, id))).controls.map { it.label }

            assertEquals(listOf("Your answer"), controls())
            assertTrue(robot.find("Carrot") == null)
            robot.click("Your answer")
            robot.waitUntil { "Carrot" in controls() }
            assertFalse("Your answer" in controls())
            assertFalse("Vegetables" in controls())
            assertFalse("—" in controls())
            robot.click("Carrot")
            robot.waitUntil { state().optString("event") == "pick" && "Vegetables" in controls() }
            rig.socket.say(pressRequest, "d2", 2_000)
            robot.waitUntil { state().optString("event") == "right" && !model.tools.busy }
            robot.waitFor("Well done!")
            assertEquals(2, state().getInt("tries"))
            assertEquals("", state().getString("selection"))
            assertEquals(1, talk.calls.size)
        }
    }

    private fun routedGame(previewFirst: Boolean) {
        val prompts = AppFilePrompt.load(rig.fixture.context)
        val explainer = shipTemplate()
        val game = plan("template/game-sort-1-en")
        val explainerTitle = explainer.substringAfter('"').substringBefore('"')
        val ordinaryParts = halves(explainer)
        val route = CompletableDeferred<Unit>()
        val ordinaryEnd = CompletableDeferred<Unit>()
        val gameStart = CompletableDeferred<Unit>()
        val ordinary = Streamed(ordinaryParts, gapMs = 35,
            gateAt = if (previewFirst) ordinaryParts.lastIndex else 0, gate = ordinaryEnd)
        val games = StreamTalk(listOf(ordinary, Streamed(halves(game), gapMs = 35, gateAt = 0, gate = gameStart),
            Streamed(listOf("same()\n"), gapMs = 0),
            Streamed(listOf("A drawing of the game.\n"), gapMs = 0), Streamed(listOf("A drawing of the game.\n"), gapMs = 0)))
        val userRequest = "Let me sort these pictures into groups."
        val provider = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                if (!request.chatDecision) return games.respond(key, request, session, emit)
                val reply = if (request.decisionContext?.originalUserTurn?.text == userRequest) {
                    route.await()
                    JSONObject(chatDecision("screen", "Sort the pictures.", "Sort the pictures into groups.")).put("family", "game")
                } else if (request.decisionContext?.originalUserTurn?.text == "Show this game as a table.") {
                    JSONObject(chatDecision("refine", "Here is the table.", "Create a table.")).put("family", "data")
                } else JSONObject(chatDecision("refine", "Keep this game.", "Keep the same game."))
                emit(CloudEvent.RoundComplete(reply.toString(), false))
            }
        }
        rig.shell.live(provider, audio = rig.audio) { _, model, phases ->
            try {
                rig.socket.say(userRequest, "d1", 100)
                robot.waitUntil(30_000) { games.calls.isNotEmpty() }
                if (previewFirst) robot.waitUntil(30_000) { stageHasText(robot, explainerTitle) }
                else assertFalse(stageHasText(robot, explainerTitle))
                assertEquals(prompts.template, games.calls.first().systemInstructions)
                route.complete(Unit)
                robot.waitUntil(30_000) { ordinary.cancelled && games.calls.size == 2 && model.tools.stagePreviews.current == null }
                ordinaryEnd.complete(Unit)
                assertFalse(stageHasText(robot, explainerTitle))
                val gamePrompt = games.calls.last().systemInstructions
                assertEquals(prompts.templateGame, gamePrompt)
                assertTrue("early plan was canceled", "early_plan_canceled" in phases)
                gameStart.complete(Unit)

                val id = rig.shownApp(model)
                assertEquals(game, appFileOf(rig.shell.stored(model, id)))
                val revision = rig.shell.stored(model, id).revision
                rig.socket.say("Keep the same game.", "d2", 2_000)
                robot.waitUntil(30_000) { "template_outcome:same" in phases || "plan_outcome:fallback:same" in phases ||
                    games.calls.size == 3 && rig.shell.messages(model).lastOrNull()?.status == "complete" }
                assertEquals(gamePrompt, games.calls.last().systemInstructions)
                assertEquals(id, model.stageToolId)
                assertEquals(revision, rig.shell.stored(model, id).revision)
                if (previewFirst) {
                    rig.socket.say("Show this game as a table.", "d3", 4_000)
                    robot.waitUntil(30_000) { games.calls.drop(3).any { it.generationStage == CloudGenerationStage.APP_FILE } }
                    val conversion = games.calls.drop(3)
                    assertEquals(prompts.templateData, conversion.first().systemInstructions)
                    assertTrue(conversion.none { it.systemInstructions == gamePrompt })
                }
            } finally {
                route.complete(Unit)
                ordinaryEnd.complete(Unit)
                gameStart.complete(Unit)
            }
        }
    }

    private fun play(fixture: String) {
        val text = plan("template/$fixture")
        val pieces = PIC.findAll(text).map { it.destructured.toList() }.toList()
        rig.template(text) { scenario, model, title ->
            val id = rig.shownApp(model)
            robot.waitUntil(30_000) { stagePicture(robot) != null && stageCanvas(robot, title) != null }
            val canvas = checkNotNull(stageCanvas(robot, title))
            val card = checkNotNull(stagePicture(robot))
            assertTrue("$fixture: the drawing $canvas fits in $card", card.contains(canvas))
            val record = rig.shell.stored(model, id)
            val spec = JSONObject(record.spec)
            val surface = spec.getJSONArray("surfaces").getJSONObject(0)
            fun state() = JSONObject(rig.shell.stored(model, id).state)
            fun bounds(key: String): Rect {
                val current = checkNotNull(stageCanvas(robot, title))
                val hit = regions(spec, surface, current).getValue(key)
                assertTrue("$fixture: $key is on the canvas", current.contains(hit))
                return hit
            }
            fun finger(key: String, event: String, attempts: Int) {
                robot.awaitFrames(2)
                val hit = bounds(key)
                robot.hold(scenario, hit) {}
                try {
                    robot.waitUntil {
                        val now = state()
                        now.optInt("tries") == attempts && now.optString("event") == event && !model.tools.busy
                    }
                } catch (failure: AssertionError) {
                    throw AssertionError("$fixture: $key at $hit should give $event at $attempts, state ${state()}, error ${model.tools.error}", failure)
                }
            }
            fun shot(step: String) = rig.lookShot("$fixture-$step")

            val onlyEnd = InstrumentationRegistry.getArguments().getString("gameLookEnd") == "true"
            if (!onlyEnd) shot("start")
            if (text.startsWith("quiz")) {
                val right = checkNotNull(ANSWER.find(text)).groupValues[1]
                val wrong = pieces.first { (_, label) -> label != right }.first()
                finger(wrong, "wrong", 1)
                if (!onlyEnd) shot("wrong")
                finger(pieces.first { (_, label) -> label == right }.first(), "done", 2)
                if (!onlyEnd) shot("right")
                shot("end")
                robot.hold(scenario, bounds(wrong)) {}
                robot.waitUntil { !model.tools.busy }
                assertEquals(2, state().getInt("tries"))
            } else {
                fun target(key: String) = if (key.all(Char::isDigit)) "n$key" else key
                val (first, _, to) = pieces.first()
                val pieceKeys = pieces.map { it.first() }.toSet()
                val wrong = regions(spec, surface, canvas).keys.first { it != target(to) && it !in pieceKeys }
                finger(first, "pick", 1)
                finger(wrong, "wrong", 2)
                assertEquals("", state().getString("selection"))
                if (!onlyEnd) shot("wrong")
                pieces.forEachIndexed { i, (key, _, place) ->
                    finger(key, "pick", 3 + i * 2)
                    finger(target(place), if (i == pieces.lastIndex) "done" else "right", 4 + i * 2)
                    if (i == 0 && !onlyEnd) shot("right")
                }
                shot("end")
                assertEquals(pieces.size, state().getString("kept").split('|').count(String::isNotEmpty))
            }
            assertTrue("$fixture: ${model.tools.error}", model.tools.error == null)
        }
    }

    private fun regions(spec: JSONObject, surface: JSONObject, canvas: Rect): Map<String, Rect> {
        val source = spec.getString("source").substringAfterLast("\nreturn handle(input, ").removeSuffix(");")
        val drawing = JSONObject(source).getString("lines").lineSequence().first { "taps=" in it }
        val sx = canvas.width() / surface.getDouble("width")
        val sy = canvas.height() / surface.getDouble("height")
        return REGION.findAll(drawing).associate { match ->
            val (left, top, right, bottom) = match.groupValues.drop(1).take(4).map(String::toDouble)
            val label = JSONObject("{\"label\":${match.groupValues[5]}}").getString("label")
            label to Rect((canvas.left + left * sx).roundToInt(), (canvas.top + top * sy).roundToInt(),
                (canvas.left + (left + right) * sx).roundToInt(), (canvas.top + (top + bottom) * sy).roundToInt())
        }
    }

    private companion object {
        val PIC = Regex("""^(i\d) = picture\("[^"]+", "([^"]+)"(?:, "?([^")]+)"?)?\)""", RegexOption.MULTILINE)
        val ANSWER = Regex("""^answer = answer\("([^"]+)"""", RegexOption.MULTILINE)
        const val NUMBER = """(\d+(?:\.\d+)?)"""
        val REGION = Regex("""\{x:\s*$NUMBER,\s*y:\s*$NUMBER,\s*w:\s*$NUMBER,\s*h:\s*$NUMBER,\s*value:\s*("(?:[^"\\]|\\.)*")""")
    }
}
