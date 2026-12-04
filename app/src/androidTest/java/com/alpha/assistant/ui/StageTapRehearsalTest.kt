package com.alpha.assistant.ui

import android.os.SystemClock
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import com.alpha.assistant.tools.SceneNarration
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.ui.LiveStageRig.Companion.ANSWER_REQUEST
import com.alpha.assistant.ui.LiveStageRig.Companion.stepped
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.concurrent.thread

/**
 * A tap, a press, and a walk on a stepped scene in the voice mode (plan "one scene", Tasks 29, 31, and 32, decisions 10, 11, and 14 to 17).
 * The real shell, kit, stage, bridge, and session run with a scripted chat and a scripted voice: the test plays the transcript pieces and
 * the audio of the voice. Each scene is [STEPPED] with [SAYS] as its narration.
 */
class StageTapRehearsalTest {
    private val rig = LiveStageRig("stage-tap")
    private val fixture = rig.fixture
    private val robot = rig.robot
    private val socket = rig.socket
    private val audio = rig.audio
    private val shell = rig.shell
    /** The clock of a dialogue that a test watches with, closed after the test. */
    private var clock: DialogueRecorder? = null
    @After fun remove() { clock?.close(); rig.remove() }

    @Test fun aTapOnAStepWhileSilentSaysItsSentence() = live { model, talk ->
        val scene = scene(model)
        val calls = listOf(talk.calls.size, talk.routed.size)
        robot.click(NAIL)
        robot.waitUntil { rig.thinkings().size == 2 }
        assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[1]), rig.thinkings())
        // A tap stops the walk (decision 11), and the chat gets no call.
        assertFalse(model.liveWalking)
        assertEquals(calls, listOf(talk.calls.size, talk.routed.size))
        // Review focus 5: the voice still says say1, which the stop skipped. The stage keeps the tapped step, and the speaker plays none of
        // it. The tapped sentence then plays in full.
        rig.speak(SAYS[0], marker = 7, atMs = 3_000)
        SystemClock.sleep(REPLY_END_MS)
        rig.speak(SAYS[1], marker = 8, atMs = 5_000)
        robot.waitUntil { played(8) }
        assertFalse("the speaker played the skipped say1", played(7))
        assertEquals(NAIL, shipSubject(shell.stored(model, scene.id)))
        assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[1]), rig.thinkings())
    }

    @Test fun aTapWhileTheVoiceSpeaksSaysNothing() = live { model, talk ->
        val scene = scene(model)
        val voice = thread {
            socket.emit(outputDelta("Сейчас покажу, почему так.", 2_000, 2_600))
            repeat(60) { socket.emit(outputAudio(5, CHUNK_100)); SystemClock.sleep(100) }
        }
        robot.waitUntil { model.liveVoice.speaksNow }
        robot.click(NAIL)
        robot.waitUntil { shipSubject(shell.stored(model, scene.id)) == NAIL }
        during(2_000) { assertEquals(listOf(MARK + SAYS[0]), rig.thinkings()) }
        assertFalse(model.liveWalking)
        voice.join()
        ask(talk, ANSWER_REQUEST, "d2", 10_000)
        assertEquals(listOf("tap:$STEP_CONTROL:$NAIL"), actionsOf(talk, ANSWER_REQUEST)?.takeLast(1))
    }

    /** A tap on a choice says nothing, a scene with one sentence says it once, and a later revision of the scene says nothing. */
    @Test fun aTapOnAChoiceSaysNothing() = live(StreamTalk(listOf(Streamed(halves(SAID), gapMs = 30), Streamed(listOf("$SHIP_S4\n"), gapMs = 0)))) { model, _ ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        val scene = shell.shown(model)
        robot.waitUntil(30_000) { rig.thinkings().isNotEmpty() }
        assertEquals(listOf(MARK + ONE_SAY), rig.thinkings())
        assertFalse(model.liveWalking)
        robot.click(NAIL)
        robot.waitUntil { shipSubject(shell.stored(model, scene.id)) == NAIL }
        during(1_500) { assertEquals(listOf(MARK + ONE_SAY), rig.thinkings()) }
        val count = shell.messages(model).size
        socket.say(TemplateTalk.CHANGE_REQUEST, "d2", 3_000)
        shell.waitForTheAnswer(model, count)
        robot.waitUntil { shell.stored(model, scene.id).revision == scene.revision + 1 }
        during(1_500) { assertEquals(listOf(MARK + ONE_SAY), rig.thinkings()) }
    }

    /**
     * Speech stops the walk, «Дальше» presses the next step and says its sentence, and each action names who did it. The words of «Дальше»
     * are the speech that stops the walk: words with no output after them join the next request of the transcript.
     */
    @Test fun eachHostPressHasItsWho() = live(StreamTalk(listOf(stepped(), stepped()))) { model, talk ->
        val scene = scene(model)
        ask(talk, NEXT_REQUEST, "d2", 2_000)
        assertFalse(model.liveWalking)
        // The voice press ran, so the commentary is the sentence of the step and not PRESS_FAILED.
        robot.waitUntil(30_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        stays(model, scene, NAIL)
        assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
        ask(talk, ANSWER_REQUEST, "d3", 8_000)
        assertEquals(listOf("voice:$STEP_CONTROL:$NAIL"), actionsOf(talk, ANSWER_REQUEST))
        // A new scene on the stage starts with no action.
        socket.say(SCREEN_REQUEST, "d4", 11_000)
        robot.waitUntil(60_000) { model.stageToolId.let { it != null && it != scene.id } && !model.tools.busy }
        ask(talk, OTHER_REQUEST, "d5", 14_000)
        assertEquals(emptyList<String>(), actionsOf(talk, OTHER_REQUEST))
    }

    /**
     * Fix list item 1: «Дальше» while the voice says sentence 2, before its sync fire. The walk stops, its fire never comes, and the stage
     * goes to step 2 by the voice press only.
     */
    @Test fun aNextInTheMiddleOfASentenceGoesToTheNextStep() = live { model, talk ->
        val scene = scene(model)
        rig.speak(SAYS[0], marker = 1, atMs = 2_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        socket.emit(outputDelta(SAYS[1].take(12), 4_000, 4_300))
        ask(talk, NEXT_REQUEST, "d2", 4_400)
        robot.waitUntil(30_000) { "d2" to MARK + SAYS[1] in socket.commentary() }
        stays(model, scene, NAIL)
        assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[1]), rig.thinkings())
        ask(talk, ANSWER_REQUEST, "d3", 8_000)
        assertEquals(listOf("voice:$STEP_CONTROL:$NAIL"), actionsOf(talk, ANSWER_REQUEST))
    }

    /**
     * Fix list item 1: «Дальше» right after the sync fire of sentence 2. The narrator pressed step 2, and the voice press goes to step 3. No
     * press of the walk comes after the stop.
     */
    @Test fun aNextRightAfterASyncFireGoesToTheNextStep() = live { model, talk ->
        val scene = scene(model)
        rig.speak(SAYS[0], marker = 1, atMs = 2_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        rig.speak(SAYS[1], marker = 2, atMs = 4_000)
        robot.waitUntil { rig.thinkings().size == 3 }
        ask(talk, NEXT_REQUEST, "d2", 5_000)
        robot.waitUntil(30_000) { "d2" to MARK + SAYS[2] in socket.commentary() }
        stays(model, scene, STEPS[2])
        assertEquals(SAYS.map { MARK + it }, rig.thinkings())
        ask(talk, ANSWER_REQUEST, "d3", 8_000)
        assertEquals(listOf("narrator:$STEP_CONTROL:$NAIL", "voice:$STEP_CONTROL:${STEPS[2]}"), actionsOf(talk, ANSWER_REQUEST))
    }

    /**
     * Fix list item 4: after a change of the stepped scene that changes say2, a tap on step 2 says the changed sentence. W7: the change of a
     * narration line walks the changed scene from step 1 first, and the tap stops that walk.
     */
    @Test fun aTapAfterAChangeSaysTheChangedSentence() =
        live(StreamTalk(listOf(stepped(), Streamed(listOf("$SHIP_S4\n", "say2 = \"$CHANGED_SAY\"\n"), gapMs = 0)))) { model, _ ->
            val scene = scene(model)
            val count = shell.messages(model).size
            socket.say(TemplateTalk.CHANGE_REQUEST, "d2", 2_000)
            shell.waitForTheAnswer(model, count)
            robot.waitUntil { shell.stored(model, scene.id).revision == scene.revision + 1 }
            assertEquals(CHANGED_SAY, SceneNarration.of(appFileOf(shell.stored(model, scene.id))).sentence(2))
            robot.waitUntil { rig.thinkings().size == 2 && model.liveWalking && shipSubject(shell.stored(model, scene.id)) == STEPS[0] }
            robot.click(NAIL)
            robot.waitUntil { rig.thinkings().size == 3 }
            assertEquals(WalkStop.TAP, WalkLog.last?.end)
            assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[0], MARK + CHANGED_SAY), rig.thinkings())
        }

    /**
     * The walk of a new scene with the voice: the stage shows its answer step during the opener, and each sentence moves the stage to its
     * step when its start plays. Between two sentences, the strip keeps the speaking status and the mode stays on (decision 17).
     */
    @Test fun theWalkGoesFromTheFirstStepToTheLast() = live { model, talk ->
        val scene = scene(model)
        // Walk fix: the clock of a live dialogue records each move of the step with its who.
        val recorder = DialogueRecorder().also { clock = it; it.watch(model) }
        assertEquals(STEPS[0], shipSubject(scene))
        rig.speak("Сейчас покажу, почему корабль плавает.", marker = 1, atMs = 2_000)
        during(1_500) { assertEquals(STEPS[0], shipSubject(shell.stored(model, scene.id))); assertEquals(1, rig.thinkings().size) }
        // Step 1 is the answer step, which the stage already shows.
        rig.speak(SAYS[0], marker = 2, atMs = 4_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
        val listening = fixture.context.getString(com.alpha.assistant.R.string.live_voice_listening)
        val speaking = fixture.context.getString(com.alpha.assistant.R.string.live_voice_speaking)
        during(1_000) {
            assertTrue(model.liveWalking)
            assertNotEquals(LivePhase.IDLE, model.liveVoice.phase)
            assertTrue("the strip lost the speaking status", shows(speaking) && !shows(listening))
        }
        rig.speak(SAYS[1], marker = 3, atMs = 6_000)
        robot.waitUntil { rig.thinkings().size == 3 }
        assertEquals(NAIL, shipSubject(shell.stored(model, scene.id)))
        rig.speak(SAYS[2], marker = 4, atMs = 8_000)
        robot.waitUntil { shipSubject(shell.stored(model, scene.id)) == STEPS[2] }
        robot.waitUntil { !model.liveWalking }
        assertEquals(SAYS.map { MARK + it }, rig.thinkings())
        // Review focus 1: the presses of the walk are the narrator's, so they do not stop it, and no action is a tap.
        ask(talk, ANSWER_REQUEST, "d2", 11_000)
        assertEquals(listOf("narrator:$STEP_CONTROL:$NAIL", "narrator:$STEP_CONTROL:${STEPS[2]}"), actionsOf(talk, ANSWER_REQUEST))
        robot.waitUntil { recorder.marks().count { it.name == DialogueRecorder.STAGE_STEP } == 2 }
        assertEquals(listOf("2/3 narrator", "3/3 narrator"), recorder.marks().filter { it.name == DialogueRecorder.STAGE_STEP }.map { it.detail })
    }

    /**
     * Walk fix (live record live-2-uxHeart, step 1): the first piece of say1 comes while the reply of the opener is open, the reply ends by
     * its silent audio, and the rest of say1 comes with a reply start, before its audio. The walk goes on: say2 goes out, and its step moves.
     */
    @Test fun aReplyEndInsideASentenceStillMovesTheStage() = live { model, _ ->
        val scene = scene(model)
        rig.speak("Сейчас покажу, почему корабль плавает.", marker = 1, atMs = 2_000)
        socket.emit(outputDelta(" " + SAYS[0].take(4), 2_600, 2_700))
        robot.waitUntil { model.liveVoice.phase == LivePhase.SPEAKING }
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
        socket.emit(outputDelta(SAYS[0].drop(4), 2_700, 3_300))
        socket.emit(outputAudio(2, VOICED_600))
        robot.waitUntil { rig.thinkings().size == 2 }
        assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[1]), rig.thinkings())
        assertTrue(model.liveWalking)
        rig.speak(SAYS[1], marker = 3, atMs = 4_000)
        robot.waitUntil { rig.thinkings().size == 3 }
        stays(model, scene, NAIL)
    }

    /**
     * Walk fix, the order of the first red run: all of say1 comes in the open reply of the opener, and its audio follows the opener audio
     * with no quiet run, so its fire comes from the fallback frame. say2 goes out, and the next sentence moves its step.
     */
    @Test fun aSentenceInTheReplyOfTheOpenerMovesTheStage() = live { model, _ ->
        val scene = scene(model)
        rig.speak("Сейчас покажу, почему корабль плавает.", marker = 1, atMs = 2_000)
        socket.emit(outputDelta(" " + SAYS[0].take(4), 2_600, 2_700))
        socket.emit(outputDelta(SAYS[0].drop(4), 2_700, 3_300))
        socket.emit(outputAudio(2, VOICED_600))
        robot.waitUntil { rig.thinkings().size == 2 }
        rig.speak(SAYS[1], marker = 3, atMs = 4_000)
        robot.waitUntil { rig.thinkings().size == 3 }
        stays(model, scene, NAIL)
    }

    /** A new hand-off stops the walk. «Продолжай» presses the continue control of the line and walks from the present step to the last. */
    @Test fun continueWalksTheRest() = live { model, talk ->
        val scene = scene(model)
        ask(talk, ANSWER_REQUEST, "d2", 2_000)
        assertFalse(model.liveWalking)
        robot.waitUntil(30_000) { "d2" to "${MARK}Fixture response." in socket.commentary() }
        ask(talk, CONTINUE_REQUEST, "d3", 5_000)
        val line = JSONObject(checkNotNull(talk.routed.last().shownScreen).removePrefix(ShownScreen.PREFIX))
        assertTrue(line.toString(), CONTINUE_LABEL in line.getJSONArray("controls").let { controls -> List(controls.length()) { controls.getString(it) } })
        // The host says the sentence of step 2 for the press, and the walk goes on from it.
        robot.waitUntil(30_000) { "d3" to MARK + SAYS[1] in socket.commentary() }
        assertTrue(model.liveWalking)
        rig.speak(SAYS[1], marker = 2, atMs = 8_000)
        robot.waitUntil { rig.thinkings().size == 2 }
        assertEquals(NAIL, shipSubject(shell.stored(model, scene.id)))
        rig.speak(SAYS[2], marker = 3, atMs = 10_000)
        robot.waitUntil { shipSubject(shell.stored(model, scene.id)) == STEPS[2] }
        robot.waitUntil { !model.liveWalking }
        assertEquals(listOf(MARK + SAYS[0], MARK + SAYS[2]), rig.thinkings())
    }

    /**
     * Stage B, B4 and X2: the feedback of a task is its caption. A tap on the check button at once after the task came, with the right count,
     * shows the right text, and the voice gets it after the mark. A spoken press says the caption that it changed as the answer of its
     * hand-off, and sends no thinking. A press that leaves the caption gives the routing text.
     */
    @Test fun aTaskSaysTheCaptionThatAPressChanged() = live(StreamTalk(listOf(Streamed(halves(TASK), gapMs = 30)))) { model, talk ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        val task = shell.shown(model)
        robot.click(TASK_CHECK)
        robot.waitUntil { rig.thinkings().size == 2 }
        // The scene says its narration line (the hint) once, and the tap says the right text.
        assertEquals(listOf(MARK + TASK_HINT, MARK + TASK_RIGHT), rig.thinkings())
        assertTrue(stageTexts(robot).toString(), TASK_RIGHT in stageTexts(robot))
        ask(talk, MORE_REQUEST, "d2", 3_000)
        robot.waitUntil(30_000) { "d2" to MARK + TASK_HINT in socket.commentary() }
        ask(talk, CHECK_REQUEST, "d3", 6_000)
        robot.waitUntil(30_000) { "d3" to MARK + TASK_WRONG in socket.commentary() }
        assertTrue(stageTexts(robot).toString(), TASK_WRONG in stageTexts(robot))
        ask(talk, CHECK_REQUEST, "d4", 9_000)
        robot.waitUntil(30_000) { "d4" to "${MARK}Готово." in socket.commentary() }
        assertEquals(2, rig.thinkings().size)
        assertEquals(task.revision, shell.stored(model, task.id).revision)
    }

    /** Fix round 1, R4: a feedback that comes while the voice speaks waits for its end, and then the voice gets it, as the screen still shows it. */
    @Test fun aFeedbackWhileTheVoiceSpeaksComesWhenItStops() = live(StreamTalk(listOf(Streamed(halves(TASK), gapMs = 30)))) { model, _ ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        shell.shown(model)
        robot.waitUntil(30_000) { rig.thinkings() == listOf(MARK + TASK_HINT) }
        val voice = thread {
            socket.emit(outputDelta("Сейчас посмотрим.", 2_000, 2_600))
            repeat(30) { socket.emit(outputAudio(5, CHUNK_100)); SystemClock.sleep(100) }
        }
        robot.waitUntil { model.liveVoice.speaksNow }
        robot.click(TASK_CHECK)
        robot.waitUntil { TASK_RIGHT in stageTexts(robot) }
        while (voice.isAlive) { assertEquals(listOf(MARK + TASK_HINT), rig.thinkings()); SystemClock.sleep(50) }
        robot.waitUntil(10_000) { rig.thinkings().size == 2 }
        assertEquals(listOf(MARK + TASK_HINT, MARK + TASK_RIGHT), rig.thinkings())
    }

    /**
     * Fix round 1, R3 (B3): the verdict of predict comes when its run ends. A tap on the answer and on the run button sends no caption to the
     * voice while the run goes, and the end of the run gives the verdict after the mark.
     */
    @Test fun theVerdictOfAPredictTaskComesWhenItsRunEnds() = live(StreamTalk(listOf(Streamed(halves(PREDICT), gapMs = 30)))) { model, _ ->
        socket.say(SCREEN_REQUEST, "d1", 100)
        shell.shown(model)
        robot.waitUntil(30_000) { rig.thinkings() == listOf(MARK + PREDICT_HINT) }
        robot.click(PREDICT_RIGHT_ANSWER)
        robot.waitUntil { pressable(PREDICT_RUN) }
        robot.click(PREDICT_RUN)
        val start = SystemClock.uptimeMillis()
        robot.waitUntil(15_000) { rig.thinkings().size == 2 }
        val waited = SystemClock.uptimeMillis() - start
        assertEquals(listOf(MARK + PREDICT_HINT, MARK + PREDICT_RIGHT), rig.thinkings())
        assertTrue("the verdict came $waited ms after the press of a run of 3 s", waited >= 2_500)
        assertTrue(stageTexts(robot).toString(), PREDICT_RIGHT in stageTexts(robot))
    }

    /** True when the stage has an enabled node with a click action that holds [text]. */
    private fun pressable(text: String) = readStage(robot) { nodes ->
        nodes.any { node -> robot.hasText(text)(node.config) && generateSequence(node) { it.parent }.any {
            androidx.compose.ui.semantics.SemanticsActions.OnClick in it.config && androidx.compose.ui.semantics.SemanticsProperties.Disabled !in it.config } }
    }

    private fun live(talk: StreamTalk = StreamTalk(listOf(stepped())), test: (ShellViewModel, StreamTalk) -> Unit) =
        rig.live(talk) { model, _, _ -> test(model, talk) }

    /** The spoken screen request on an empty stage: the stored scene, after its walk started with the append of say1. */
    private fun scene(model: ShellViewModel): ToolRecord {
        val scene = rig.steppedScene(model)
        assertEquals(listOf(MARK + SAYS[0]), rig.thinkings())
        assertTrue(model.liveWalking)
        return scene
    }

    /** The person says [text] as hand-off [id], and the routing call of it came. */
    private fun ask(talk: StreamTalk, text: String, id: String, atMs: Long) {
        val before = talk.routed.count { it.decisionContext?.originalUserTurn?.text == text }
        socket.say(text, id, atMs)
        robot.waitUntil(30_000) { talk.routed.count { it.decisionContext?.originalUserTurn?.text == text } == before + 1 }
    }

    /** The actions of the shown-screen line of the last routing call of [text], each as who:control:value. */
    private fun actionsOf(talk: StreamTalk, text: String): List<String>? {
        val line = talk.routed.last { it.decisionContext?.originalUserTurn?.text == text }.shownScreen ?: return null
        val actions = JSONObject(line.removePrefix(ShownScreen.PREFIX)).optJSONArray("actions") ?: return emptyList()
        return List(actions.length()) { actions.getJSONObject(it).let { action -> "${action.getString("who")}:${action.getString("control")}:${action.get("value")}" } }
    }

    /**
     * The stored step of [scene] becomes [step] and stays it for 1.5 s: the stage commits a press, and the list of tools reloads after the
     * store changes, so a read right after the commentary can still see the step before.
     */
    private fun stays(model: ShellViewModel, scene: ToolRecord, step: String) {
        robot.waitUntil { shipSubject(shell.stored(model, scene.id)) == step }
        during(1_500) { assertEquals(step, shipSubject(shell.stored(model, scene.id))) }
    }

    private fun played(marker: Int) = audio.played.any { it.firstOrNull() == (marker * 1_000).toShort() }

    /** True when a node of the resumed activity shows [text], read on the main thread now. */
    private fun shows(text: String): Boolean {
        var shown = false
        robot.instrumentation.runOnMainSync {
            val activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED).firstOrNull()
            shown = activity?.let(robot::nodes).orEmpty().any { robot.hasText(text)(it.config) }
        }
        return shown
    }

    private companion object {
        const val OTHER_REQUEST = "Который час"
        const val ONE_SAY = "Полый корабль вытесняет много воды и поэтому плавает."
        /** The say2 of the change of [STEPPED] in the test of fix list item 4. */
        const val CHANGED_SAY = "$NAIL тяжелее воды, которую он вытесняет."
        /** [TALKING], whose control is a choice, with one narration line. */
        val SAID get() = TALKING + "\nsay = \"$ONE_SAY\""
        const val VOICED_600 = LIVE_RATE * 6 / 10
        const val CHUNK_100 = LIVE_RATE / 10
        /** The reply gap of the default timing of the session, with a margin. */
        const val REPLY_END_MS = 1_300L
        /** A collect task (stage B) whose start count is its target, so a check at once is right. Its hint is its narration line. */
        const val TASK_RIGHT = "Верно! Здесь три камешка."
        const val TASK_WRONG = "Пока не три. Посчитай ещё раз."
        const val TASK_HINT = "Собери три камешка и нажми «Проверить»."
        const val TASK_CHECK = "Проверить"
        const val TASK = "collect(\"Собери 3\", lang=\"ru\", palette=\"green\")\ntarget = target(3, 3)\n" +
            "check = check(\"$TASK_RIGHT\", \"$TASK_WRONG\")\nsay = \"$TASK_HINT\"\n"
        /** A predict task (stage B) whose run takes 3 s, so the end of the run comes well after the press. */
        const val PREDICT_HINT = "Сначала ответь, потом проверь в опыте."
        const val PREDICT_RIGHT = "Верно: тяжёлая тележка разгоняется слабее."
        const val PREDICT_RIGHT_ANSWER = "Уменьшится"
        const val PREDICT_RUN = "Проверить в опыте"
        val PREDICT = """
            predict("Что меняет разгон?", lang="ru", palette="indigo")
            control = slider("Масса", 1, 4, 1, 2)
            ask = ask("Как изменится разгон?", ["Увеличится", "$PREDICT_RIGHT_ANSWER"], "$PREDICT_RIGHT_ANSWER", "$PREDICT_RIGHT", "Нет: тяжёлая тележка разгоняется слабее.")
            run = run("$PREDICT_RUN", 0, 160, 3)
            s1 = rect(30 + ${'$'}/t, 160, 80, 36, "accent", 8)
            s2 = rect(40 + ${'$'}/t, 160 - 16 * ${'$'}/v, 34, 16 * ${'$'}/v, "wood", 3)
            say = "$PREDICT_HINT"
        """.trimIndent() + "\n"
    }
}
