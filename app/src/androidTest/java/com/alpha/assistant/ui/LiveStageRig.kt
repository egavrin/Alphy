package com.alpha.assistant.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_RATE
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.voice.outputDelta
import org.junit.Assert.assertEquals
import java.io.File

/**
 * The rig of the rehearsal tests of the voice stage (block 2 plan, V6): the real shell with a fake GPT-Live socket and fake audio, and the
 * helpers that the rehearsal and stage tests of the voice mode share. [name] names the shell fixture.
 */
internal class LiveStageRig(name: String) {
    val fixture = ShellFixture(name)
    val robot = ShellRobot(name)
    val socket = FakeLiveTransport()
    val audio = FakeLiveAudio()
    val shell = TemplateShell(fixture, robot, socket)

    fun remove() = shell.remove()

    /** Runs [test] in the voice mode with the scripted provider [talk]. The test gets the trace phases of the shell. */
    fun live(talk: StreamTalk, test: (ShellViewModel, StreamTalk, List<String>) -> Unit) =
        shell.live(talk, audio = audio) { _, model, phases -> test(model, talk, phases) }

    /** The spoken screen request on an empty stage: the stored scene, after the first sentence of its walk went out as thinking. */
    fun steppedScene(model: ShellViewModel): ToolRecord {
        socket.say(SCREEN_REQUEST, "d1", 100)
        val scene = shell.shown(model)
        robot.waitUntil(30_000) { thinkings().isNotEmpty() }
        return scene
    }

    /** The voice says [text] in one transcript piece with 600 ms of voiced audio of [marker]. */
    fun speak(text: String, marker: Int, atMs: Long) {
        socket.emit(outputDelta(text, atMs, atMs + 600))
        socket.emit(outputAudio(marker, LIVE_RATE * 6 / 10))
    }

    /** The count of the routing calls of the spoken request [text]. */
    fun routedOf(talk: StreamTalk, text: String) = talk.routed.count { it.decisionContext?.originalUserTurn?.text == text }

    /** The text of each thinking append, in order. */
    fun thinkings() = socket.thinking().map { it.second }

    /** The voice mode with the template reply [text], each line as two quick deltas, after the spoken screen request: [test] gets the title. */
    fun template(text: String, test: (ActivityScenario<CloudTestActivity>, ShellViewModel, String) -> Unit) {
        val title = checkNotNull(Regex("^\\w+\\(\"([^\"]+)\"").find(text)).groupValues[1]
        shell.live(StreamTalk(listOf(Streamed(halves(text), gapMs = 30))), audio = audio) { scenario, model, _ ->
            socket.say(SCREEN_REQUEST, "d1", 100)
            test(scenario, model, title)
        }
    }

    /**
     * The id of the app on the stage after its narration lines were saved, and after the live app replaced the last preview: the controls of
     * a preview are off, and a tap of them reaches no app.
     */
    fun shownApp(model: ShellViewModel): String = shell.shown(model).id.also { id ->
        shell.finalFile(model, id)
        robot.waitUntil(30_000) { model.tools.stagePreviews.current == null && !model.tools.busy }
    }

    /** The voice walk of [says]: each sentence goes out as thinking in order, the voice says it, and [moved] waits for the step after it. */
    fun walk(says: List<String>, moved: (Int) -> Unit) {
        says.forEachIndexed { index, say ->
            robot.waitUntil(10_000) { thinkings().size == index + 1 }
            assertEquals(MARK + say, thinkings()[index])
            speak(say, marker = index + 1, atMs = 2_000L + index * 1_000)
            moved(index)
        }
        assertEquals(says.map { MARK + it }, thinkings())
    }

    /** With `-e lookShots true`, the picture of the screen now as look/<name>-<theme>-<size>.png in the external files directory of the app. */
    fun lookShot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("lookShots") != "true") return
        robot.awaitFrames(30)
        val configuration = fixture.context.resources.configuration
        val theme = if ((configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"
        val size = if (configuration.smallestScreenWidthDp < 600) "phone" else "fold"
        val out = File(fixture.context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val shot = checkNotNull(robot.automation.takeScreenshot())
        try { File(out, "$name-$theme-$size.png").outputStream().use { check(shot.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { shot.recycle() }
    }

    companion object {
        const val ANSWER_REQUEST = "Какая погода"
        /** [TALKING], whose control is a choice, with one narration line. */
        val SAID get() = TALKING + "\nsay = \"Полый корабль вытесняет много воды и поэтому плавает.\""

        /** A new stepped scene with its narration, each line as two quick deltas. */
        fun stepped() = Streamed(halves(STEPPED) + halves(NARRATION_LINES.joinToString("\n")), gapMs = 30)
    }
}
