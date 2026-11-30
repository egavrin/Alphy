package com.alpha.assistant.ui

import android.content.res.Configuration
import android.content.res.Resources
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.voice.FakeLiveTransport
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File

/**
 * The look sheets of the stage "one style" (docs/superpowers/specs/2026-11-30-one-style-design.md, section 7): each template file of the test
 * assets folder style is the scripted template reply of a spoken screen request. The stage shows it in the light and in the dark theme with
 * the real content base, and each picture goes to look/style-<file>-<theme>-<size>-<tag>.png in the external files directory of the app, where
 * size is phone below 600 dp of the smallest width and fold above, and tag is `-e styleTag` (before or after). With no `-e styleTag` the test
 * is skipped, so the full suite stays green. The job pulls the pictures with adb and looks at each one. With `-e stylePlans true` the plans are
 * the files of style-plans in the external files directory, which adb puts there: so any template reply of a model shows in the real stage.
 */
class StageStyleLookTest {
    private val robot = ShellRobot("stage-style-look")

    @Test fun eachStylePlanGivesItsPictureInBothThemes() {
        val tag = InstrumentationRegistry.getArguments().getString("styleTag")
        assumeTrue("no -e styleTag", tag != null)
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val assets = instrumentation.context.assets
        val out = File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val plans = if (InstrumentationRegistry.getArguments().getString("stylePlans") != null)
            checkNotNull(File(context.getExternalFilesDir(null), "style-plans").listFiles { file -> file.name.endsWith(".plan") }).sorted().map { it.name to it.readText() }
        else checkNotNull(assets.list("style")).filter { it.endsWith(".plan") }.sorted().map { name -> name to assets.open("style/$name").bufferedReader().use { it.readText() } }
        val size = if (context.resources.configuration.smallestScreenWidthDp < 600) "phone" else "fold"
        val night = checkNotNull(Regex("""Night mode: (\S+)""").find(robot.shell("cmd uimode night"))).groupValues[1]
        try {
            for ((theme, mode) in listOf("light" to Configuration.UI_MODE_NIGHT_NO, "dark" to Configuration.UI_MODE_NIGHT_YES)) {
                robot.shell("cmd uimode night ${if (mode == Configuration.UI_MODE_NIGHT_YES) "yes" else "no"}")
                robot.waitUntil { (Resources.getSystem().configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == mode }
                for ((name, text) in plans) picture(text, File(out, "style-${name.removeSuffix(".plan")}-$theme-$size-$tag.png"))
            }
        } finally { robot.shell("cmd uimode night $night") }
    }

    /** The stage with the template file [text] after its narration call ended, saved as a picture in [target]. */
    private fun picture(text: String, target: File) {
        val shell = TemplateShell(ShellFixture("stage-style-look"), robot, FakeLiveTransport())
        try {
            shell.live(TemplateTalk(AgentScriptProvider(text))) { _, model, _ ->
                shell.finalFile(model, shell.screen(model).id)
                robot.awaitFrames(30)
                robot.saveScreen(target)
            }
        } finally { shell.remove() }
    }
}
