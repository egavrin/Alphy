package com.alpha.assistant.ui

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.ui.DataTalk.Companion.DATA_REQUEST
import com.alpha.assistant.voice.FakeLiveTransport
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The pictures of the data forms (stage 5 look): each file of the folder look-plans in the external files directory of the app is the
 * scripted data reply of a spoken data request. The stage shows it in the light and in the dark theme, and each picture goes to
 * look/<file>-<theme>-<size>.png in that directory, where size is phone below 600 dp of the smallest width and fold above. With no folder
 * the test is skipped, so the full suite stays green. The controller pushes the files with adb before the run and looks at each picture.
 */
class StageDataLookTest {
    private val robot = ShellRobot("stage-data-look")

    @Test fun eachDataFormGivesItsPictureInBothThemes() {
        val files = robot.pushedPlans("look-plans")
        assumeTrue("no files in look-plans", files.isNotEmpty())
        robot.lookPictures { _, target -> for (file in files) picture(file.readText(), target(file.nameWithoutExtension)) }
    }

    /** The stage with the data form [text] after its narration call ended, saved as a picture in [target]. */
    private fun picture(text: String, target: File) {
        val fixture = ShellFixture("stage-data-look")
        val socket = FakeLiveTransport()
        val shell = TemplateShell(fixture, robot, socket)
        try {
            shell.live(DataTalk(AgentScriptProvider(text))) { _, model, _ ->
                socket.say(DATA_REQUEST, "d1", 100)
                shell.finalFile(model, shell.shown(model).id)
                robot.awaitFrames(30)
                robot.saveScreen(target)
            }
        } finally { shell.remove() }
    }
}
