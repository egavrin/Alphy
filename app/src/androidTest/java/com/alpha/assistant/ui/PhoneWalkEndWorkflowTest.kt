package com.alpha.assistant.ui

import android.os.SystemClock
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.withPlanStep
import com.alpha.assistant.ui.TemplateTalk.Companion.CHANGE_REQUEST
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.TalkState
import com.alpha.assistant.voice.answer
import com.alpha.assistant.voice.localRecord
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * Each end of a walk on the engine on the phone (the owner's phone of Alpha 54 and 55: a new screen told step 1 and then nothing). The shell,
 * the bridge, the stage, and the engine are real; the audio, the recognizer, the voice, the chat, and the decisions are scripted, and a test
 * seam of the controller makes the stage as slow as a loaded phone. No test reaches a paid service.
 */
class PhoneWalkEndWorkflowTest {
    private val fixture = ShellFixture("phone-walk-end")
    private val robot = ShellRobot("phone-walk-end")
    private val audio = phoneAudio()
    private val log = ArrayList<String>()

    @Before fun clean() { LiveVoiceBridge.classifierOffForApp = false; WalkLog.last = null; ToolController.beforeInteract = null }
    @After fun remove() { ToolController.beforeInteract = null; fixture.remove() }

    /** W3, W4: the stage commits the press of step 2 after 6 s, past the 5 s expect window. The press counts as the walk's own, and the walk ends at the last step. */
    @Test fun aSlowPressIsTheWalksOwnAndTheWalkReachesTheEnd() = walk("slow-press") { model, parts, step, _ ->
        ToolController.beforeInteract = { ToolController.beforeInteract = null; delay(SLOW_MS) }
        val at = SystemClock.uptimeMillis()
        robot.waitUntil(40_000) { WalkLog.last?.end != null }
        log += "slow press of $SLOW_MS ms: walk end ${WalkLog.last} after ${SystemClock.uptimeMillis() - at} ms, step ${step()}, spoken ${parts.spoken}"
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
        robot.waitUntil(10_000) { step() == STEPS.last() && !model.liveWalking }
        assertEquals(SAYS, parts.spoken.filter { it in SAYS })
        assertTrue(walkLines().toString(), walkLines().any { "walk end reason=last step=3/3" in it })
    }

    /** W1, W2: the press of step 2 never shows. After the retry the walk ends with its line, nothing walks, and the voice is quiet. */
    @Test fun aPressThatNeverShowsEndsTheWalkCleanly() {
        val gate = CompletableDeferred<Unit>()
        try {
            walk("never-shows") { model, parts, step, _ ->
                ToolController.beforeInteract = { ToolController.beforeInteract = null; gate.await() }
                val at = SystemClock.uptimeMillis()
                robot.waitUntil(20_000) { !model.liveWalking }
                val ms = SystemClock.uptimeMillis() - at
                robot.waitUntil(10_000) { model.phone.state != TalkState.SPEAK && model.phone.state != TalkState.THINK }
                log += "never shows: walking=false after $ms ms, walk ${WalkLog.last}, state ${model.phone.state}, step ${step()}, spoken ${parts.spoken}"
                val run = checkNotNull(WalkLog.last)
                assertEquals(WalkStop.PRESS, run.end)
                assertEquals(2, run.failed)
                assertTrue("waited ${run.waitedMs} ms", run.waitedMs >= 2 * LiveVoiceBridge.STEP_PRESS_MS)
                assertEquals(STEPS.first(), step())
                assertTrue(walkLines().toString(), walkLines().any { "walk end reason=press step=1/3" in it })
            }
        } finally { gate.complete(Unit) }
    }

    /** W5: the scene of the walk leaves the stage during step 1. The walk ends at once with the reason stage. */
    @Test fun aStageChangeEndsTheWalkAtOnce() = walk("stage-change") { model, _, _, scene ->
        scenario { model.tools.archive(scene()) }
        val at = SystemClock.uptimeMillis()
        robot.waitUntil(2_000) { !model.liveWalking }
        log += "stage change: walking=false after ${SystemClock.uptimeMillis() - at} ms, walk ${WalkLog.last}"
        assertEquals(WalkStop.STAGE, WalkLog.last?.end)
    }

    /** W7: a refine that gives new narration lines walks the changed scene from step 1 to the last step. */
    @Test fun aRefineWithNewLinesWalksFromTheFirstStep() = walk("refine-new", talk = StreamTalk(listOf(LiveStageRig.stepped(),
        Streamed(NEW_SAYS.mapIndexed { index, say -> "say${index + 1} = \"$say\"\n" }, gapMs = 0)))) { model, parts, step, _ ->
        walkedToEnd(model, parts, step)
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, CHANGE_REQUEST)
        robot.waitUntil(60_000) { parts.spoken.containsAll(NEW_SAYS) && step() == STEPS.last() && !model.liveWalking }
        log += "refine with new lines: walk ${WalkLog.last}, spoken ${parts.spoken}"
        assertEquals(NEW_SAYS, parts.spoken.filter { it in NEW_SAYS })
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
    }

    /** W7: a refine that only moves the scene to another step does not walk. */
    @Test fun aRefineThatOnlyMovesAStepDoesNotWalk() = walk("refine-move", talk = StreamTalk(listOf(LiveStageRig.stepped(),
        Streamed(listOf("control = steps(\"$STEP_CONTROL\", [${STEPS.joinToString(", ") { "\"$it\"" }}], \"$NAIL\")\n"), gapMs = 0)))) { model, parts, step, _ ->
        walkedToEnd(model, parts, step)
        val before = parts.spoken.size
        val walk = WalkLog.last
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, CHANGE_REQUEST)
        robot.waitUntil(60_000) { parts.spoken.size > before && model.phone.state == TalkState.FOLLOW }
        SystemClock.sleep(3_000)
        log += "refine that moves a step: walk ${WalkLog.last}, walking=${model.liveWalking}, spoken ${parts.spoken.drop(before)}"
        assertFalse(model.liveWalking)
        assertTrue(parts.spoken.drop(before).none { it in SAYS })
        assertEquals(walk, WalkLog.last)
    }

    /** W8: «Покажи ещё раз» after the walk ended at its last step plays the whole walk again from step 1. */
    @Test fun repeatAfterAFinishedWalkPlaysEachStepAgain() = walk("repeat", decisions = ScriptedDecisions(answers = { questions ->
        listOf(answer(LiveProtocol.USER_COMMAND, if (questions.words == AGAIN) "repeat" else "none", 0.9),
            answer(LiveProtocol.USER_STEP, "none", 0.9), answer(LiveProtocol.USER_VIEW, "none", 0.9))
    })) { model, parts, step, _ ->
        walkedToEnd(model, parts, step)
        val before = parts.spoken.size
        SystemClock.sleep(AFTER_REPLY_MS)
        audio.say(parts, AGAIN)
        robot.waitUntil(40_000) { parts.spoken.drop(before).count { it in SAYS } == SAYS.size && step() == STEPS.last() && !model.liveWalking }
        log += "repeat after the walk: spoken ${parts.spoken.drop(before)}, walk ${WalkLog.last}"
        assertEquals(SAYS, parts.spoken.drop(before).filter { it in SAYS })
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
    }

    /**
     * P0 (the owner's Alpha 57 walk on the open foldable): a state report of the step control that no person made, here a set by the app
     * during step 1, does not end the walk as a tap. The walk reaches its last step, and the block counts the report.
     */
    @Test fun aStateReportWithNoGestureDoesNotEndTheWalk() = walk("no-gesture") { model, _, _, scene ->
        scenario {
            val record = scene()
            val control = checkNotNull(com.alpha.assistant.tools.ShownScreen.of(record)).controls.first { it.label == "$STEP_CONTROL: ${STEPS[2]}" }
            model.tools.interact(record, control.actionId, control.value)
        }
        robot.waitUntil(40_000) { WalkLog.last?.end != null }
        log += "state report with no gesture: walk ${WalkLog.last}"
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
        assertTrue("${WalkLog.last}", (WalkLog.last?.unmarked ?: 0) >= 1)
    }

    /** P0: the whole walk of a new screen in a wide window, as the open foldable has, with no touch, reaches its last step. */
    @Test fun aWalkInAWideWindowWithNoTouchReachesTheEnd() = walk("wide", wide = true) { _, _, _, _ ->
        robot.waitUntil(40_000) { WalkLog.last?.end != null }
        log += "wide window: walk ${WalkLog.last}"
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
    }

    /** P0: a resize of the window during step 1, as a fold or an unfold makes, does not end the walk. */
    @Test fun aResizeDuringAWalkDoesNotEndIt() = walk("resize") { _, _, _, _ ->
        try {
            robot.shell("wm size $WIDE_SIZE")
            robot.shell("wm density $WIDE_DENSITY")
            robot.waitUntil(40_000) { WalkLog.last?.end != null }
        } finally { robot.shell("wm size reset"); robot.shell("wm density reset") }
        log += "resize: walk ${WalkLog.last}"
        assertEquals(WalkStop.LAST, WalkLog.last?.end)
    }

    /** P0.2: a real tap on a step during the walk still ends it as a tap. */
    @Test fun aRealTapEndsTheWalk() = walk("real-tap") { _, _, _, _ ->
        robot.click(STEPS[2])
        robot.waitUntil(10_000) { WalkLog.last?.end != null }
        log += "real tap: walk ${WalkLog.last}, lines ${walkLines()}"
        assertEquals(WalkStop.TAP, WalkLog.last?.end)
        assertEquals("касание: $STEP_CONTROL → ${STEPS[2]}", WalkLog.last?.cause)
        assertEquals(1, WalkLog.last?.sounded)
        assertTrue(walkLines().toString(), walkLines().any { "walk end reason=tap" in it && "cause=gesture control=step" in it })
    }

    private var activity: androidx.test.core.app.ActivityScenario<com.alpha.assistant.CloudTestActivity>? = null
    private fun scenario(block: () -> Unit) { checkNotNull(activity).onActivity { block() } }

    /** The `walk` lines of the log of this run of the app. */
    private fun walkLines() = robot.shell("logcat -d -s AlphyVoice:I").lines().filter { " walk " in it }

    private fun walkedToEnd(model: ShellViewModel, parts: ScriptedParts, step: () -> String?) =
        robot.waitUntil(40_000) { parts.spoken.containsAll(SAYS) && step() == STEPS.last() && !model.liveWalking && model.phone.state == TalkState.FOLLOW }

    /** The spoken screen request, then [act] 0.8 s into the sound of the step 1 sentence. [act] gets the shown step and the record of the scene. */
    private fun walk(name: String, talk: StreamTalk = StreamTalk(listOf(LiveStageRig.stepped())), decisions: ScriptedDecisions = noCommand(), wide: Boolean = false,
        act: (ShellViewModel, ScriptedParts, () -> String?, () -> com.alpha.assistant.tools.ToolRecord) -> Unit) {
        val parts = ScriptedParts(sentenceMs = 2_500, pieceMs = 100)
        val shell = TemplateShell(fixture, robot, FakeLiveTransport())
        robot.shell("logcat -c")
        if (wide) { robot.shell("wm size $WIDE_SIZE"); robot.shell("wm density $WIDE_DENSITY") }
        try {
            withPlanStep(fixture.context, AiProvider.OPENAI, true) {
                fixture.install(chat = talk, phoneVoice = phoneSetup(audio, parts, decisions))
                fixture.launch().use { scenario ->
                    activity = scenario
                    val model = checkNotNull(fixture.model)
                    robot.startPhone(scenario, model, audio)
                    audio.say(parts, "Алфи.")
                    robot.waitUntil { model.phone.state == TalkState.LISTEN }
                    audio.say(parts, SCREEN_REQUEST)
                    val scene = shell.shown(model)
                    robot.waitUntil(30_000) { model.liveWalking && SAYS[0] in model.phone.speech }
                    SystemClock.sleep(800)
                    act(model, parts, { shipSubject(shell.stored(model, scene.id)) }, { shell.stored(model, scene.id) })
                    scenario.onActivity { model.endLiveVoice() }
                }
            }
        } finally {
            if (wide) { robot.shell("wm size reset"); robot.shell("wm density reset") }
            localRecord("walk-end-$name", log + walkLines())
        }
    }

    private companion object {
        /** Longer than the 5 s expect window of a press and than one 4 s wait of a step, shorter than the wait with its one retry. */
        const val SLOW_MS = 6_000L
        const val AFTER_REPLY_MS = 600L
        /** A wide window like the inner screen of a foldable (2268 x 2440 px at 420 dpi). */
        const val WIDE_SIZE = "2268x2440"
        const val WIDE_DENSITY = 420
        const val AGAIN = "Покажи ещё раз."
        val NEW_SAYS = listOf("Корабль пустой внутри, поэтому он лёгкий.", "$NAIL тяжёлый для своего размера и тонет.", "Лодка пустая внутри и держится на воде.")
    }
}
