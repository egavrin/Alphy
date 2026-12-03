package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.ui.LiveStageRig.Companion.SAID
import com.alpha.assistant.ui.LiveStageRig.Companion.stepped
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LiveProtocol.SPOKEN_STEP
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.liveItemCreated
import com.alpha.assistant.voice.outputDelta
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The classifier of plan "one scene", part K (design 9.5), and C4: the real shell, kit, stage, bridge, and session with a scripted chat, a
 * scripted voice, and scripted `decision.event` messages. Each scene is [STEPPED] with [SAYS] as its narration.
 */
class ClassifierRehearsalTest {
    private val rig = LiveStageRig("stage-classifier")
    private val robot = rig.robot
    private val socket = rig.socket
    private val shell = rig.shell
    @After fun remove() { LiveVoiceBridge.FREE_ANSWER_MOVES = true; rig.remove() }

    /** K3: next, go_to, back, and repeat move the step and say its sentence with no routing call. The chat keeps the words and the sentence. */
    @Test fun spokenCommandsMoveTheStepWithNoRoutingCall() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        command(NEXT_REQUEST, "p1", "d2", 2_000, classified(USER_COMMAND, "next", 0.9), classified(USER_STEP, "none", 0.5))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        command(GO_TO, "p2", "d3", 4_000, classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.7))
        robot.waitUntil(10_000) { "d3" to MARK + SAYS[2] in socket.commentary() }
        shows(model, scene, STEPS[2])
        command(BACK, "p3", "d4", 6_000, classified(USER_COMMAND, "back", 0.8))
        robot.waitUntil(10_000) { "d4" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        command(REPEAT, "p4", "d5", 8_000, classified(USER_COMMAND, "repeat", 0.8))
        robot.waitUntil(10_000) { "d5" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        assertEquals(routed, talk.routed.size)
        robot.waitUntil { shell.messages(model).size >= 10 }
        assertEquals(listOf("user" to NEXT_REQUEST, "assistant" to SAYS[1], "user" to GO_TO, "assistant" to SAYS[2], "user" to BACK,
            "assistant" to SAYS[1], "user" to REPEAT, "assistant" to SAYS[1]), shell.messages(model).takeLast(8).map { it.role to it.text })
    }

    /**
     * Block 2 plan, V1: a continue command walks the rest of the steps as the routing press does, and starts no routing call. The first
     * sentence of the walk goes on the hand-off, and the chat keeps the words of the person with that sentence.
     */
    @Test fun aContinueCommandWalksTheRestWithNoRoutingCall() = live { model, talk ->
        scene(model)
        val routed = talk.routed.size
        command(CONTINUE_REQUEST, "p1", "d2", 2_000, classified(USER_COMMAND, "continue", 0.9), classified(USER_STEP, "none", 0.5))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        assertTrue(model.liveWalking)
        during(1_000) { assertEquals(routed, talk.routed.size) }
        assertEquals(listOf("user" to CONTINUE_REQUEST, "assistant" to SAYS[1]), shell.messages(model).takeLast(2).map { it.role to it.text })
    }

    /** K3: back at the first step answers «Это первый шаг.» and moves nothing. */
    @Test fun backAtTheFirstStepSaysSo() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        command(BACK, "p1", "d2", 2_000, classified(USER_COMMAND, "back", 0.9))
        robot.waitUntil(10_000) { "d2" to LiveVoiceBridge.FIRST_STEP in socket.commentary() }
        shows(model, scene, STEPS[0])
        assertEquals(routed, talk.routed.size)
    }

    /** K3: a command below 0.6 goes to the routing call. */
    @Test fun aWeakCommandGoesToTheRoutingCall() = live { model, talk ->
        scene(model)
        command(NEXT_REQUEST, "p1", "d2", 2_000, classified(USER_COMMAND, "next", 0.55))
        robot.waitUntil(10_000) { rig.routedOf(talk, NEXT_REQUEST) == 1 }
    }

    /** K3 after the live check of stage 5: «Дальше» came at 0.61 to 0.83, so a command at 0.61 moves the step with no routing call (L3). */
    @Test fun aCommandAtTheLowestLiveConfidenceMovesTheStep() = live { model, talk ->
        scene(model)
        val routed = talk.routed.size
        command(NEXT_REQUEST, "p1", "d2", 2_000, classified(USER_COMMAND, "next", 0.61))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        assertEquals(routed, talk.routed.size)
    }

    /** K3: only the answer of the last piece counts. A middle piece says back at 0.83, and the last piece says none: nothing moves. */
    @Test fun onlyTheLastPieceCounts() = live { model, talk ->
        val scene = scene(model)
        socket.emit(inputDelta("Назад, ", 2_000, 2_300, "p1"))
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "back", 0.83)))
        socket.emit(inputDelta("нет, расскажи про гвоздь", 2_300, 2_900, "p2"))
        socket.emit(liveDecision("p2", true, classified(USER_COMMAND, "none", 0.9), classified(USER_STEP, "none", 0.6)))
        socket.emit(liveDelegation("d2", 3_000))
        robot.waitUntil(10_000) { talk.routed.any { it.decisionContext?.originalUserTurn?.text?.contains("гвоздь") == true } }
        shows(model, scene, STEPS[0])
    }

    /** K3: with no hand-off, a command acts 1000 ms after the last piece. A later hand-off of that turn gets an empty append and no routing call. */
    @Test fun aCommandWithNoHandOffActsAtThePhraseEnd() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        socket.emit(inputDelta(NEXT_REQUEST, 2_000, 2_500, "p1"))
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(5_000) { "" to MARK + SAYS[1] in socket.thinking() }
        shows(model, scene, NAIL)
        socket.emit(liveDelegation("d2", 4_000))
        robot.waitUntil { "d2" to "" in socket.thinking() }
        during(1_000) { assertEquals(routed, talk.routed.size) }
        assertEquals(listOf("user" to NEXT_REQUEST, "assistant" to SAYS[1]), shell.messages(model).takeLast(2).map { it.role to it.text })
    }

    /**
     * K3 over the voice (live check of Alpha 20): the caption pieces of the person come between pieces of the voice. They are one turn:
     * one command acts, and the chat keeps the whole phrase of the person.
     */
    @Test fun aCommandSpokenOverTheVoiceIsOneTurn() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        socket.emit(outputDelta("Смотри ", 2_000, 2_300, "o1"))
        socket.emit(inputDelta("Давай ", 2_100, 2_400, "p1"))
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "none", 0.6)))
        socket.emit(outputDelta("на ", 2_300, 2_600, "o2"))
        socket.emit(inputDelta("дальше", 2_500, 2_900, "p2"))
        socket.emit(liveDecision("p2", true, classified(USER_COMMAND, "next", 0.9)))
        socket.emit(outputDelta("экран.", 2_600, 3_000, "o3"))
        robot.waitUntil(5_000) { "" to MARK + SAYS[1] in socket.thinking() }
        shows(model, scene, NAIL)
        assertEquals(routed, talk.routed.size)
        assertEquals(listOf("user" to "Давай дальше", "assistant" to SAYS[1]), shell.messages(model).takeLast(2).map { it.role to it.text })
        assertTrue(shell.messages(model).none { it.spoken })
    }

    /** K3: at a hand-off, the answer of the last piece may come up to 300 ms late. An answer after 400 ms leaves the turn to the routing call. */
    @Test fun theAnswerOfTheLastPieceMayComeLate() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        socket.emit(inputDelta(NEXT_REQUEST, 2_000, 2_500, "p1"))
        socket.emit(liveDelegation("d2", 2_600))
        SystemClock.sleep(200)
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        assertEquals(routed, talk.routed.size)
        socket.emit(inputDelta(NEXT_REQUEST, 5_000, 5_500, "p2"))
        socket.emit(liveDelegation("d3", 5_600))
        SystemClock.sleep(400)
        socket.emit(liveDecision("p2", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(10_000) { rig.routedOf(talk, NEXT_REQUEST) == 1 }
    }

    /**
     * K3: a hand-off stops the 1000 ms phrase timer. The hand-off comes 800 ms after the last piece and its answer 250 ms later: the command
     * acts with one answer on that hand-off, and no sentence goes out as thinking.
     */
    @Test fun aHandOffStopsThePhraseTimer() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        socket.emit(inputDelta(NEXT_REQUEST, 2_000, 2_500, "p1"))
        SystemClock.sleep(800)
        socket.emit(liveDelegation("d2", 2_600))
        SystemClock.sleep(250)
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        during(1_000) { assertEquals(1, socket.commentary().count { it.first == "d2" }) }
        assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
        assertEquals(routed, talk.routed.size)
    }

    /** K3: a caption piece that comes after the end of a phrase starts a new person turn, so its hand-off gets a routing call, not an empty append. */
    @Test fun aPieceAfterThePhraseEndStartsANewTurn() = live { model, talk ->
        scene(model)
        val routed = talk.routed.size
        socket.emit(inputDelta(NEXT_REQUEST, 2_000, 2_500, "p1"))
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(5_000) { "" to MARK + SAYS[1] in socket.thinking() }
        SystemClock.sleep(100)
        socket.emit(inputDelta(" а почему гвоздь тонет", 3_600, 4_100, "p2"))
        socket.emit(liveDecision("p2", true, classified(USER_COMMAND, "none", 0.9), classified(USER_STEP, "none", 0.6)))
        socket.emit(liveDelegation("d2", 4_200))
        robot.waitUntil(10_000) { talk.routed.size == routed + 1 }
        assertTrue(socket.thinking().none { it.first == "d2" })
    }

    /** K3: a command turn where the voice already said a waiting line starts no follow call and saves no spoken pair. */
    @Test fun aCommandTurnWithAWaitingLineStartsNoFollowCall() = live { model, talk ->
        scene(model)
        socket.emit(inputDelta(NEXT_REQUEST, 2_000, 2_500, "p1"))
        socket.emit(outputDelta("Сейчас.", 2_600, 2_900))
        socket.emit(liveDecision("p1", true, classified(USER_COMMAND, "next", 0.9)))
        robot.waitUntil(5_000) { "" to MARK + SAYS[1] in socket.thinking() }
        during(1_500) { assertTrue(talk.follows.isEmpty()) }
        assertTrue(shell.messages(model).none { it.spoken })
        assertEquals(listOf("user" to NEXT_REQUEST, "assistant" to SAYS[1]), shell.messages(model).takeLast(2).map { it.role to it.text })
    }

    /**
     * K4: a question about step 3 while step 1 shows moves the picture to step 3, says nothing, and goes on to the routing call. A first
     * piece that names step 2 at 0.88 with a last piece that names none moves nothing.
     */
    @Test fun aQuestionAboutAStepMovesThePicture() = live { model, talk ->
        val scene = scene(model)
        val routed = talk.routed.size
        command("А почему лодка плавает?", "p1", "d2", 2_000, classified(USER_COMMAND, "none", 0.9), classified(USER_STEP, "3", 0.85))
        robot.waitUntil(10_000) { talk.routed.size == routed + 1 }
        shows(model, scene, STEPS[2])
        assertTrue(socket.thinking().none { it.second == MARK + SAYS[2] })
        socket.emit(inputDelta("Про гвоздь ", 5_000, 5_300, "p2"))
        socket.emit(liveDecision("p2", true, classified(USER_COMMAND, "none", 0.9), classified(USER_STEP, "2", 0.88)))
        socket.emit(inputDelta("я уже знаю, а что ещё бывает?", 5_300, 5_900, "p3"))
        socket.emit(liveDecision("p3", true, classified(USER_COMMAND, "none", 0.9), classified(USER_STEP, "none", 0.9)))
        socket.emit(liveDelegation("d3", 6_000))
        robot.waitUntil(10_000) { talk.routed.size == routed + 2 }
        shows(model, scene, STEPS[2])
    }

    /** K5: in a walk, the voice starts the next sentence with changed words, and the classifier names its step: the step moves, and the next sentence goes out. */
    @Test fun aChangedWalkSentenceMovesByTheClassifier() = live { model, _ ->
        val scene = scene(model)
        rig.speak(SAYS[0], marker = 1, atMs = 2_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        socket.emit(outputDelta("Железный гвоздь весь сплошной, поэтому тонет.", 4_000, 4_600, "o2"))
        socket.emit(liveDecision("o2", false, classified(SPOKEN_STEP, "2", 0.6)))
        robot.waitUntil { rig.thinkings().size == 3 }
        assertEquals(SAYS.map { MARK + it }, rig.thinkings())
        shows(model, scene, NAIL)
    }

    /** K5: in a walk, an answer for an earlier step or for a step two ahead moves nothing. */
    @Test fun aWalkIgnoresOtherSteps() = live { model, _ ->
        val scene = scene(model)
        rig.speak(SAYS[0], marker = 1, atMs = 2_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        socket.emit(outputDelta("Сначала вспомним.", 4_000, 4_400, "o2"))
        socket.emit(liveDecision("o2", false, classified(SPOKEN_STEP, "1", 0.9)))
        socket.emit(outputDelta(" А потом посмотрим.", 4_400, 4_800, "o3"))
        socket.emit(liveDecision("o3", false, classified(SPOKEN_STEP, "3", 0.9)))
        during(1_000) { assertEquals(2, rig.thinkings().size); assertEquals(STEPS[0], shipSubject(shell.stored(model, scene.id))) }
    }

    /** K6: a reply to a host text moves nothing. A free answer of the voice that names an earlier step moves the picture back. */
    @Test fun aFreeAnswerMovesThePictureBack() = live { model, _ ->
        val scene = scene(model)
        command(NEXT_REQUEST, "p1", "d2", 2_000, classified(USER_COMMAND, "next", 0.9))
        robot.waitUntil(10_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        shows(model, scene, NAIL)
        socket.emit(outputDelta(SAYS[1], 3_000, 3_600, "o1"))
        socket.emit(liveDecision("o1", false, classified(SPOKEN_STEP, "1", 0.9)))
        during(800) { assertEquals(NAIL, shipSubject(shell.stored(model, scene.id))) }
        socket.emit(inputDelta("Расскажи про корабль", 6_000, 6_500, "p2"))
        socket.emit(outputDelta("Корабль внутри полый.", 6_700, 7_200, "o2"))
        socket.emit(liveDecision("o2", false, classified(SPOKEN_STEP, "1", 0.7)))
        shows(model, scene, STEPS[0])
    }

    /** K6 has one switch: with it off, a free answer moves nothing. */
    @Test fun withTheSwitchOffAFreeAnswerMovesNothing() = live { model, _ ->
        LiveVoiceBridge.FREE_ANSWER_MOVES = false
        val scene = scene(model)
        socket.emit(inputDelta("Расскажи про гвоздь", 2_000, 2_500, "p1"))
        socket.emit(outputDelta("Гвоздь сплошной.", 2_700, 3_200, "o1"))
        socket.emit(liveDecision("o1", false, classified(SPOKEN_STEP, "2", 0.9)))
        during(1_000) { assertEquals(STEPS[0], shipSubject(shell.stored(model, scene.id))) }
    }

    /** K7: after a classifier move, the follow call of that turn makes no new screen. */
    @Test fun noFollowScreenAfterAClassifierMove() = live { model, talk ->
        talk.follow = CloudEvent.Follow("screen", "Небо", "", answered = true)
        val scene = scene(model)
        val calls = talk.calls.size
        socket.emit(inputDelta("Расскажи про гвоздь", 2_000, 2_500, "p1"))
        socket.emit(outputDelta("Гвоздь сплошной.", 2_700, 3_200, "o1"))
        socket.emit(liveDecision("o1", false, classified(SPOKEN_STEP, "2", 0.7)))
        shows(model, scene, NAIL)
        robot.waitUntil(5_000) { talk.follows.size == 1 }
        during(1_500) { assertEquals(scene.id, model.stageToolId); assertEquals(calls, talk.calls.size) }
    }

    /** K2: the scene item holds the title and each step with its sentence and no present step. Another scene deletes the old item first. */
    @Test fun theSceneItemHoldsTheStepsAndANewSceneReplacesIt() =
        live(StreamTalk(listOf(stepped(), Streamed(halves(STEPPED) + halves(OTHER_LINES.joinToString("\n")), gapMs = 30)))) { model, _ ->
            val scene = scene(model)
            val (create, text) = socket.itemCreates().single()
            assertEquals("На экране сцена «$SHIP_TITLE». Шаги сцены:\n" + STEPS.indices.joinToString("\n") { "${it + 1}. ${STEPS[it]}: ${SAYS[it]}" }, text)
            socket.emit(liveItemCreated(create, "item_1"))
            socket.say(SCREEN_REQUEST, "d2", 3_000)
            robot.waitUntil(60_000) { model.stageToolId.let { it != null && it != scene.id } && !model.tools.busy }
            robot.waitUntil(30_000) { socket.itemCreates().size == 2 }
            val items = socket.sent.map(::JSONObject).filter { it.getString("type").startsWith("decision.item.") }
            assertEquals(listOf("decision.item.create", "decision.item.delete", "decision.item.create"), items.map { it.getString("type") })
            assertEquals("item_1", items[1].getString("item_id"))
            assertTrue(socket.itemCreates()[1].second.contains(OTHER_SAYS[0]))
        }

    /** Block 2 plan, D10: a data form after a stepped scene deletes the scene item and sends none, because a data form has no steps. */
    @Test fun aDataFormAfterASteppedSceneDeletesTheSceneItem() =
        live(StreamTalk(listOf(stepped(), Streamed(halves(PLANETS_TABLE), gapMs = 30)))) { model, _ ->
            val scene = scene(model)
            val (create, _) = socket.itemCreates().single()
            socket.emit(liveItemCreated(create, "item_1"))
            socket.say(SCREEN_REQUEST, "d2", 3_000)
            robot.waitUntil(60_000) { model.stageToolId.let { it != null && it != scene.id } && !model.tools.busy }
            fun items() = socket.sent.map(::JSONObject).filter { it.getString("type").startsWith("decision.item.") }
            robot.waitUntil(30_000) { items().size == 2 }
            during(1_000) { assertEquals(listOf("decision.item.create", "decision.item.delete"), items().map { it.getString("type") }) }
            assertEquals("item_1", items()[1].getString("item_id"))
            assertTrue(appFileOf(shell.stored(model, checkNotNull(model.stageToolId))).orEmpty().startsWith("table("))
        }

    /** K2: with no stepped scene on the stage, the host sends no scene item, and a command goes to the routing call. */
    @Test fun withNoSteppedSceneAnswersAreIgnored() = live(StreamTalk(listOf(Streamed(halves(SAID), gapMs = 30)))) { model, talk ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        shell.shown(model)
        robot.waitUntil(30_000) { rig.thinkings().isNotEmpty() }
        command(SOME_NEXT, "p1", "d2", 3_000, classified(USER_COMMAND, "next", 0.95))
        robot.waitUntil(10_000) { rig.routedOf(talk, SOME_NEXT) == 1 }
        assertTrue(socket.itemCreates().isEmpty())
    }

    /** C4: a change that turns a scene with no steps into a stepped scene walks from step 1, with no extra sentence of the change. */
    @Test fun aChangeIntoAStepsSceneWalksFromTheFirstStep() =
        live(StreamTalk(listOf(Streamed(halves(TALKING), gapMs = 30), Streamed(listOf("$STEPS_CONTROL\n") + NARRATION_LINES.map { "$it\n" }, gapMs = 0)))) { model, _ ->
            socket.say(SCREEN_REQUEST, "d1", 100)
            val scene = shell.shown(model)
            assertTrue(rig.thinkings().isEmpty())
            val count = shell.messages(model).size
            socket.say(TemplateTalk.CHANGE_REQUEST, "d2", 2_000)
            shell.waitForTheAnswer(model, count)
            robot.waitUntil(30_000) { rig.thinkings().isNotEmpty() }
            assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
            assertTrue(model.liveWalking)
            assertEquals(STEPS[0], shipSubject(shell.stored(model, scene.id)))
        }

    /**
     * Alpha 51, R1 (scenario test of 2026-12-03, fault 3): an items screen with a steps control walks as the other step screens do. Its walk
     * shows step 1 with the sentence of step 1, and next, go_to, and back move the shown item. No press fails.
     */
    @Test fun anItemsSceneWalksFromTheFirstStepAndMovesByCommands() =
        live(StreamTalk(listOf(Streamed(halves(ITEMS) + halves(ITEM_LINES.joinToString("\n")), gapMs = 30)))) { model, _ ->
            val scene = rig.steppedScene(model)
            fun shown() = ShownScreen.of(shell.stored(model, scene.id))?.step?.label
            assertEquals(MARK + ITEM_SAYS[0], rig.thinkings().first())
            robot.waitUntil(30_000) { socket.itemCreates().isNotEmpty() }
            // Alpha 51, F6: the stored answer is the last item (kit decision 3), and a screen that the voice walks opens on step 1 before the
            // voice says a word.
            robot.waitUntil(3_000) { shown() == ITEM_LABELS[0] }
            rig.speak(ITEM_SAYS[0], marker = 1, atMs = 2_000)
            robot.waitUntil(10_000) { rig.thinkings().size == 2 }
            assertEquals(ITEM_LABELS[0], shown())
            // The walk goes on by itself only after the voice says the sentence, so the person moves the steps here.
            command(NEXT_REQUEST, "p1", "d2", 4_000, classified(USER_COMMAND, "next", 0.9), classified(USER_STEP, "none", 0.5))
            robot.waitUntil(10_000) { shown() == ITEM_LABELS[1] }
            command(GO_TO, "p2", "d3", 6_000, classified(USER_COMMAND, "go_to", 0.9), classified(USER_STEP, "3", 0.7))
            robot.waitUntil(10_000) { shown() == ITEM_LABELS[2] }
            command(BACK, "p3", "d4", 8_000, classified(USER_COMMAND, "back", 0.8))
            robot.waitUntil(10_000) { shown() == ITEM_LABELS[1] }
            robot.waitUntil(10_000) { "d4" to MARK + ITEM_SAYS[1] in socket.commentary() }
            val texts = socket.commentary().map { it.second } + rig.thinkings()
            assertTrue(texts.toString(), texts.none { LiveVoiceBridge.PRESS_FAILED in it })
        }

    /**
     * Alpha 51, F6 (live check of 2026-12-03, pictures 05 and 06): a scene that the voice walks opens on its first step, not on the stored
     * answer (the last step) until the voice says the first sentence. No transcript piece comes in this test.
     */
    @Test fun aWalkedSceneOpensOnItsFirstStep() = live(StreamTalk(listOf(Streamed(halves(STEPPED.replace("], \"Корабль\")", "], \"Лодка\")")) +
        halves(NARRATION_LINES.joinToString("\n")), gapMs = 30)))) { model, _ ->
        val scene = rig.steppedScene(model)
        robot.waitUntil(3_000) { shipSubject(shell.stored(model, scene.id)) == STEPS[0] }
        during(1_000) { assertEquals(STEPS[0], shipSubject(shell.stored(model, scene.id))) }
        assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
    }

    /**
     * Alpha 52, K1 (the owner's decision of 2026-12-04, "keep shown"): a searched answer with no screen of its own keeps the shown scene on the
     * stage. The walk of the scene stops at the new turn, and «Дальше» after the answer still moves the step of the shown scene.
     */
    @Test fun aSearchedAnswerKeepsTheShownScene() = shell.live(SearchedAnswer(StreamTalk(listOf(stepped()))), audio = rig.audio) { _, model, _ ->
        val scene = scene(model)
        socket.say(SEARCH_REQUEST, "d2", 3_000)
        robot.waitUntil(30_000) { "d2" to MARK + FOUND in socket.commentary() }
        assertFalse(model.liveWalking)
        robot.waitUntil { model.liveWorkCard == null }
        during(1_500) { assertEquals(scene.id, model.stageToolId) }
        robot.saveScreen(picture("keep-shown.png"))
        val step = shipSubject(shell.stored(model, scene.id))
        socket.say(NEXT_REQUEST, "d3", 6_000)
        robot.waitUntil(10_000) { shipSubject(shell.stored(model, scene.id)) == STEPS[STEPS.indexOf(step) + 1] }
        assertEquals(scene.id, model.stageToolId)
    }

    /**
     * Alpha 52, K3 (live check of 2026-12-03, picture 05): a drawn stepped scene whose stored answer is its last step shows step 1 in each
     * frame that shows it: no frame of the stage holds the stored answer before the press of step 1.
     */
    @Test fun aWalkedPictureShowsStepOneInItsFirstFrame() = live(StreamTalk(listOf(Streamed(halves(STEPPED.replace("], \"Корабль\")", "], \"Лодка\")")) +
        halves(NARRATION_LINES.joinToString("\n")), gapMs = 30)))) { model, _ ->
        val frames = java.util.concurrent.CopyOnWriteArrayList<String>()
        val recording = java.util.concurrent.atomic.AtomicBoolean(true)
        val callback = object : android.view.Choreographer.FrameCallback {
            override fun doFrame(frameTimeNanos: Long) {
                if (!recording.get()) return
                val preview = model.tools.stagePreviews.current
                val tool = model.stageToolId?.let { id -> model.tools.tools.find { it.id == id } }
                when {
                    preview != null -> frames += "preview " + stateSubject(preview.frame.state)
                    tool != null && model.liveOpening != tool.id -> frames += "scene " + stateSubject(tool.state)
                }
                android.view.Choreographer.getInstance().postFrameCallback(this)
            }
        }
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().runOnMainSync {
            android.view.Choreographer.getInstance().postFrameCallback(callback)
        }
        val scene = rig.steppedScene(model)
        robot.waitUntil(3_000) { shipSubject(shell.stored(model, scene.id)) == STEPS[0] }
        robot.awaitFrames(10)
        recording.set(false)
        robot.saveScreen(picture("first-frame-step-1.png"))
        picture("first-frame-step-1.txt").writeText(frames.joinToString("\n", postfix = "\n"))
        assertTrue(frames.toString(), frames.any { it.startsWith("scene ") })
        assertTrue(frames.distinct().toString(), frames.all { it.endsWith(" " + STEPS[0]) || it.endsWith(" -") })
    }

    /** A file of the pictures of Alpha 52 in the files of the app. */
    private fun picture(name: String) = java.io.File(checkNotNull(rig.fixture.context.getExternalFilesDir(null)), "alpha-52").apply { mkdirs() }.let { java.io.File(it, name) }

    /** The single text value of a stored or previewed state, such as the subject of the ship scene, else "-". */
    private fun stateSubject(state: String) = runCatching { JSONObject(state).let { json ->
        json.keys().asSequence().map { json.get(it) }.filterIsInstance<String>().single() } }.getOrDefault("-")

    /** A routing call of [SEARCH_REQUEST] reports a search, then a found source and a spoken answer with no screen. Each other call goes to [inner]. */
    private class SearchedAnswer(private val inner: StreamTalk) : com.alpha.assistant.cloud.ChatProvider {
        override suspend fun respond(key: String, request: com.alpha.assistant.cloud.CloudRequest, session: com.alpha.assistant.cloud.CloudSession,
            emit: suspend (CloudEvent) -> Unit) {
            if (request.follow || request.generationStage != null || request.decisionContext?.originalUserTurn?.text != SEARCH_REQUEST)
                return inner.respond(key, request, session, emit)
            emit(CloudEvent.Search("searching", emptyList()))
            kotlinx.coroutines.delay(500)
            emit(CloudEvent.Search("found", listOf(TemplateTalk.FRESH_SOURCE)))
            emit(CloudEvent.RoundComplete(chatDecision("answer", FOUND), false))
        }
    }

    private fun live(talk: StreamTalk = StreamTalk(listOf(stepped())), test: (ShellViewModel, StreamTalk) -> Unit) =
        rig.live(talk) { model, _, _ -> test(model, talk) }

    /** The spoken screen request on an empty stage: the stored scene, after its walk started and its scene item went to the classifier. */
    private fun scene(model: ShellViewModel): ToolRecord {
        val scene = rig.steppedScene(model)
        robot.waitUntil(30_000) { socket.itemCreates().isNotEmpty() }
        assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
        return scene
    }

    /** The person says [text] as the piece [piece], the classifier answers it with [answers], and GPT-Live hands it over as [id]. */
    private fun command(text: String, piece: String, id: String, atMs: Long, vararg answers: Triple<String, String, Double>) {
        socket.emit(inputDelta(text, atMs, atMs + 500, piece))
        socket.emit(liveDecision(piece, true, *answers))
        socket.emit(liveDelegation(id, atMs + 600))
    }

    /** The stored step of [scene] becomes [step] and stays it for 500 ms. */
    private fun shows(model: ShellViewModel, scene: ToolRecord, step: String) {
        robot.waitUntil(10_000) { shipSubject(shell.stored(model, scene.id)) == step }
        during(500) { assertEquals(step, shipSubject(shell.stored(model, scene.id))) }
    }

    private companion object {
        const val GO_TO = "Покажи лодку"
        const val SEARCH_REQUEST = "Найди свежие новости о кораблях"
        const val FOUND = "Корабли выдерживают шторм."
        const val BACK = "Назад"
        const val REPEAT = "Повтори"
        const val SOME_NEXT = "Следующий"
        /** An items screen with a steps control and no answer, so its start is the last item (kit/README.md, section "Template files"). */
        val ITEM_LABELS = listOf("Ядро", "Митохондрия", "Оболочка")
        val ITEM_SAYS = listOf("Ядро хранит ДНК клетки.", "Митохондрия даёт клетке энергию.", "Оболочка пропускает в клетку нужное.")
        val ITEMS = listOf("items(\"Части клетки\", lang=\"ru\", palette=\"green\")", "control = steps(\"Часть\")",
            "i1 = item(\"Ядро\", \"ДНК\", \"Ядро хранит ДНК клетки.\")", "i2 = item(\"Митохондрия\", \"энергия\", \"Митохондрия даёт клетке энергию.\")",
            "i3 = item(\"Оболочка\", \"граница\", \"Оболочка пропускает в клетку нужное.\")").joinToString("\n")
        val ITEM_LINES = ITEM_SAYS.mapIndexed { index, say -> "say${index + 1} = \"$say\"" }
        const val STEPS_CONTROL ="control = steps(\"$STEP_CONTROL\", [\"Корабль\", \"$NAIL\", \"Лодка\"], \"Корабль\")"
        val OTHER_SAYS = listOf("Корабль лёгкий для своего размера.", "$NAIL тяжёлый для своего размера.", "Лодка лёгкая и плавает.")
        val OTHER_LINES = OTHER_SAYS.mapIndexed { index, say -> "say${index + 1} = \"$say\"" }
        /** A table of the data family with its narration line (block 2 plan, D3). */
        val PLANETS_TABLE = listOf("table(\"Планеты\", lang=\"ru\")", "control = mark(\"Марс\")", "head = head([\"Планета\", \"Год, дней\"])",
            "r1 = row(\"Земля\", [365])", "r2 = row(\"Марс\", [687])", "card = card(\"Год Марса длиннее\", \"Марс идёт вокруг Солнца почти два земных года.\")",
            "say = \"Смотри: год Марса почти вдвое длиннее земного.\"").joinToString("\n")
    }
}
