package com.alpha.assistant.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.ContentSound
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import com.alpha.assistant.ui.TemplateTalk.Companion.SCREEN_REQUEST
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.roundToInt

/**
 * Job C2 of the content base plan: the template set and the sound buttons on the stage of the voice mode, with the test base of the kit
 * (kit/test/fixtures/content). The fish names the sound of bubbles, the house a doorbell, and the lighthouse a foghorn. The kite, the
 * sunflower, and the pictures of the shipped base have no sound. The controller runs the class at the phone size and the layout test at the
 * fold size too. With `-e lookShots true`, the layout tests and the show test save each state to look/<fixture>-<option>-<theme>-<size>.png
 * in the external files directory of the app, for the look sheets.
 * A finger tap on a tile selects its picture.
 */
class StageSetTest {
    private val rig = LiveStageRig("stage-set")
    private val robot = rig.robot
    private val socket = rig.socket
    private val shell = rig.shell
    private val context get() = rig.fixture.context
    private val plays = CopyOnWriteArrayList<Pair<String, Boolean>>()
    private lateinit var scenario: ActivityScenario<CloudTestActivity>

    @Before fun base() {
        ContentSound.started = { id, voice -> plays += id to voice }
    }

    @After fun remove() {
        ContentSound.started = null
        ContentBase.use(null)
        rig.remove()
    }

    /**
     * C2.3: a set of 2, 4, and 6 pictures. Its drawing lies inside the large picture card, and each empty band between the drawing and the card
     * edge is at most 30% of the card. Each option of the choice selects its picture, and the sound button is enabled only for a picture with a
     * sound. The set of 6 pictures has no sound, so it has no sound button.
     */
    @Test fun aSetOfTwoFillsTheCard() = set("set-2", listOf(true, false))

    @Test fun aSetOfThreeFillsTheCard() = set("set-3", listOf(true, true, false))

    @Test fun aSetOfFourFillsTheCard() = set("set-4", listOf(true, true, true, false), listen = "Listen")

    @Test fun aSetOfFiveFillsTheCard() = set("set-5", listOf(true, true, true, false, false), listen = "Listen")

    /** The test base has five pictures of things, so the set of 6 pictures takes farm animals of the shipped base. */
    @Test fun aSetOfSixFillsTheCard() = set("set-6", List(6) { false }, shipped = true)

    /** The same counts in the other language: English labels are short, and a Russian label of 14 characters gets a smaller size in its tile. */
    @Test fun aSetOfTwoInEnglishFillsTheCard() = set("set-2-en", listOf(true, false), listen = "Listen")

    @Test fun aSetOfFourInRussianFillsTheCard() = set("set-4-ru", listOf(true, true, true, false))

    @Test fun aSetOfSixInEnglishFillsTheCard() = set("set-6-en", List(6) { false }, shipped = true, listen = "Listen")

    /** The set of the fixture [fixture], with true in [sounds] for each picture that has a sound, in the order of its options, and the sound button [listen]. */
    private fun set(fixture: String, sounds: List<Boolean>, shipped: Boolean = false, listen: String = LISTEN) = live(fixture, shipped) { model, title, labels ->
            val app = shown(model)
            robot.waitUntil(30_000) { stagePicture(robot) != null && stageCanvas(robot, title) != null }
            robot.awaitFrames(30)
            val card = checkNotNull(stagePicture(robot))
            val drawn = checkNotNull(stageCanvas(robot, title))
            val found = "$fixture: drawing $drawn, card $card"
            assertTrue("$found: the drawing lies inside the card", drawn.left >= card.left - 1 && drawn.right <= card.right + 1 && drawn.top >= card.top - 1 && drawn.bottom <= card.bottom + 1)
            for ((band, side) in listOf((drawn.top - card.top) to card.height(), (card.bottom - drawn.bottom) to card.height(),
                    (drawn.left - card.left) to card.width(), (card.right - drawn.right) to card.width()))
                assertTrue("$found: an empty band of $band px is over 30% of $side px", band <= 0.3f * side + 1)
            assertEquals("$fixture: the sound button", sounds.any { it }, stageHasText(robot, listen))
            labels.forEachIndexed { index, (label, caption) ->
                if (index > 0) tap(label)
                // The caption is the text of the selected picture.
                try { robot.waitUntil { stageHasText(robot, caption) } }
                catch (failure: AssertionError) { throw AssertionError("$fixture $label: ${model.tools.error} ${shell.stored(model, app).state.take(300)}", failure) }
                if (sounds.any { it }) robot.waitUntil { pressable(listen) == sounds[index] }
                shot("$fixture-${index + 1}")
            }
    }

    /**
     * A real finger on the center of a tile selects its picture as its option does: the caption, the selected option, and the sound
     * button of the picture. The second tile comes directly after the first one.
     */
    @Test fun aFingerOnATileSelectsItsPicture() = live("set-4") { model, title, labels ->
        shown(model)
        robot.waitUntil(30_000) { stageCanvas(robot, title) != null }
        for (index in listOf(2, 3, 2)) {
            finger(tile(model, title, index))
            robot.waitUntil { stageHasText(robot, labels[index].second) && selected(labels[index].first) }
            robot.waitUntil { pressable("Listen") == (index != 3) }
        }
        tap("Listen")
        robot.waitUntil { plays.toList() == listOf(FOGHORN to true) }
    }

    /**
     * C2.2 and C2.1: in a set, a tap and a spoken press of the sound button play the sound of the selected picture in the voice talk, and for
     * the time of the sound GPT-Live gets zero samples. The button of a picture with no sound is disabled, and its spoken press plays nothing.
     */
    @Test fun aTapAndASpokenPressPlayTheSoundAndTheVoiceHearsNone() = live("set-2") { model, _, _ ->
        shown(model)
        robot.waitUntil(30_000) { pressable(LISTEN) }
        assertTrue("the microphone sound goes out before a sound", heard())
        tap(LISTEN)
        robot.waitUntil { plays.toList() == listOf(BUBBLES to true) }
        assertFalse("GPT-Live gets zero samples while the sound plays", heard())
        // The bubbles play for 0.9 s, and the gate stays closed 300 ms more.
        SystemClock.sleep(1_500)
        assertTrue("the microphone sound goes out after the sound", heard())
        val shown = checkNotNull(ShownScreen.of(shell.stored(model, checkNotNull(model.stageToolId))))
        assertTrue("the voice sees the sound button: ${shown.controls.map { it.label }}", shown.controls.any { it.label == LISTEN })
        spoken(model, "d2", 4_000)
        robot.waitUntil(30_000) { plays.size == 2 }
        assertEquals(listOf(BUBBLES to true, BUBBLES to true), plays.toList())
        tap("Подсолнух")
        robot.waitUntil { !pressable(LISTEN) && stageHasText(robot, LISTEN) }
        spoken(model, "d3", 8_000)
        SystemClock.sleep(500)
        assertEquals(2, plays.size)
    }

    /** C2.4: a show screen of a picture with a sound has the sound button under its source line and over its caption, and a tap plays it. */
    @Test fun aShowScreenOfAPictureWithASoundPlaysIt() = live("show-house") { model, _, _ ->
        shown(model)
        robot.waitUntil(30_000) { pressable(LISTEN) && stageBounds(robot, HOUSE_SOURCE) != null }
        val button = checkNotNull(pressBounds(LISTEN))
        val source = checkNotNull(stageBounds(robot, HOUSE_SOURCE))
        val caption = checkNotNull(stageBounds(robot, HOUSE_CAPTION))
        assertTrue("the button $button stands under the source $source and over the caption $caption", button.top >= source.bottom && caption.top >= button.bottom)
        shot("show-house")
        tap(LISTEN)
        robot.waitUntil { plays.toList() == listOf(DOORBELL to true) }
    }

    /**
     * Job C2, fix list 1, F1: a finger that lifts on the stage while a sound plays opened the gate 300 ms later, the rest of the sound reached
     * the capture, and the sound stopped Alphy's voice. A real finger taps a different option during the foghorn of 3 s: GPT-Live gets zero
     * samples until the end of the sound, and after the end and the tail the microphone sound goes out again.
     */
    @Test fun aFingerOnTheStageDoesNotCutTheGateOfASound() = live("set-4") { model, _, labels ->
        shown(model)
        tap(labels[2].first)
        robot.waitUntil { stageHasText(robot, labels[2].second) }
        robot.waitUntil(30_000) { pressable("Listen") }
        tap("Listen")
        robot.waitUntil { plays.toList() == listOf(FOGHORN to true) }
        // The controller refuses a press while the action of the press before it still runs (about 0.3 s), so the finger comes after it.
        robot.waitUntil { !model.tools.busy }
        val start = SystemClock.uptimeMillis()
        finger(checkNotNull(option(labels[0].first)))
        robot.waitUntil { stageHasText(robot, labels[0].second) }
        SystemClock.sleep(maxOf(0, start + 1_000 - SystemClock.uptimeMillis()))
        assertFalse("GPT-Live gets zero samples after the finger lifts while the sound plays", heard())
        // The foghorn plays for 3.0 s, and the gate stays closed 300 ms more.
        SystemClock.sleep(maxOf(0, start + 3_600 - SystemClock.uptimeMillis()))
        assertTrue("the microphone sound goes out after the sound", heard())
    }

    /** C2.4 in English: the show screen of the fish has its sound button with the English name. */
    @Test fun anEnglishShowScreenOfAPictureWithASoundHasItsButton() = live("show-fish") { model, _, _ ->
        shown(model)
        robot.waitUntil(30_000) { pressable("Listen") }
        shot("show-fish")
    }

    /**
     * The id of the app on the stage after its narration lines were saved, as other stage tests wait for it, and after the live app replaced the
     * last preview: the controls of a preview are off, and a tap of them reaches no app.
     */
    private fun shown(model: ShellViewModel): String = shell.shown(model).id.also { id ->
        shell.finalFile(model, id)
        robot.waitUntil(30_000) { model.tools.stagePreviews.current == null && !model.tools.busy }
    }

    /** The voice mode with the template reply of the fixture [name]: [test] gets the model, the title, and the label and the caption of each option. */
    private fun live(name: String, shipped: Boolean = false, test: (ShellViewModel, String, List<Pair<String, String>>) -> Unit) {
        ContentBase.use(if (shipped) null else testContentBase())
        val text = appFilePlan("template/$name")
        val title = checkNotNull(Regex("^\\w+\\(\"([^\"]+)\"").find(text)).groupValues[1]
        val labels = Regex("""^i\d = picture\("[^"]+", "([^"]+)", "([^"]+)"""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] to it.groupValues[2] }.toList()
        plays.clear()
        shell.live(StreamTalk(listOf(Streamed(halves(text), gapMs = 30))), audio = rig.audio) { scenario, model, _ ->
            this.scenario = scenario
            socket.say(SCREEN_REQUEST, "d1", 100)
            test(model, title, labels)
        }
    }

    /** The voice asks for the sound in the delegation [id], and the test waits for the answer. */
    private fun spoken(model: ShellViewModel, id: String, atMs: Long) {
        val count = shell.messages(model).size
        socket.say(LISTEN_REQUEST, id, atMs)
        shell.waitForTheAnswer(model, count)
    }

    /** True when the microphone block that the test captures now goes to GPT-Live with its sound, false for zero samples. */
    private fun heard() = socket.heard(rig.audio, robot)

    /** With `-e lookShots true`, the picture of the screen now as look/<name>-<theme>-<size>.png. */
    private fun shot(name: String) {
        if (InstrumentationRegistry.getArguments().getString("lookShots") != "true") return
        robot.awaitFrames(30)
        val theme = if ((context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES) "dark" else "light"
        val size = if (context.resources.configuration.smallestScreenWidthDp < 600) "phone" else "fold"
        val out = File(context.getExternalFilesDir(null), "look").apply { mkdirs() }
        val shot = checkNotNull(robot.automation.takeScreenshot())
        try { File(out, "$name-$theme-$size.png").outputStream().use { check(shot.compress(Bitmap.CompressFormat.PNG, 100, it)) } } finally { shot.recycle() }
    }

    /** One real finger tap on the center of the window rectangle [at]: the stage reports its touch to the voice talk, which a semantics click does not. */
    private fun finger(at: Rect) = robot.hold(scenario, at) {}

    /** The window rectangle of tile [index] of the set: its tap region (taps= of the drawing line in the stored source) on the drawn canvas. */
    private fun tile(model: ShellViewModel, title: String, index: Int): Rect {
        val spec = JSONObject(shell.stored(model, checkNotNull(model.stageToolId)).spec)
        val surface = spec.getJSONArray("surfaces").getJSONObject(0)
        val lines = JSONObject(spec.getString("source").substringAfterLast("\nreturn handle(input, ").removeSuffix(");")).getString("lines")
        val line = checkNotNull(lines.lineSequence().firstOrNull { "taps=" in it }) { "$title: no drawing line has taps=" }
        val number = """(\d+(?:\.\d+)?)"""
        val (x, y, w, h) = Regex("""\{x:\s*$number,\s*y:\s*$number,\s*w:\s*$number,\s*h:\s*$number,\s*value:""")
            .findAll(line).map { it.groupValues.drop(1).map(String::toDouble) }.toList()[index]
        val canvas = checkNotNull(stageCanvas(robot, title)) { "$title: the drawing canvas is missing" }
        val scaleX = canvas.width() / surface.getDouble("width")
        val scaleY = canvas.height() / surface.getDouble("height")
        return Rect((canvas.left + x * scaleX).roundToInt(), (canvas.top + y * scaleY).roundToInt(),
            (canvas.left + (x + w) * scaleX).roundToInt(), (canvas.top + (y + h) * scaleY).roundToInt())
    }

    /** A tap of the enabled control on the stage with the text or the accessible name [label]. */
    private fun tap(label: String) = robot.waitUntil(10_000) { readStage(robot) { nodes -> clickable(nodes, label)
        ?.takeIf { SemanticsProperties.Disabled !in it.config }?.let { checkNotNull(it.config[SemanticsActions.OnClick].action).invoke() } == true } }

    /** True when the stage has an enabled control with [label]. */
    private fun pressable(label: String) = readStage(robot) { nodes -> clickable(nodes, label)?.let { SemanticsProperties.Disabled !in it.config } == true }

    private fun pressBounds(label: String): Rect? = readStage(robot) { nodes -> clickable(nodes, label)?.bounds() }

    /** The option [label] of the choice, not the tile of the set with the same label. */
    private fun radio(nodes: List<SemanticsNode>, label: String) = nodes.filter { robot.hasText(label)(it.config) }.firstNotNullOfOrNull { node ->
        generateSequence(node) { it.parent }.firstOrNull { it.config.getOrNull(SemanticsProperties.Role) == Role.RadioButton } }

    /** The window bounds of the option [label] of the choice. */
    private fun option(label: String): Rect? = readStage(robot) { nodes -> radio(nodes, label)?.bounds() }

    private fun selected(label: String): Boolean = readStage(robot) { nodes -> radio(nodes, label)?.config?.getOrNull(SemanticsProperties.Selected) == true }

    private fun clickable(nodes: List<SemanticsNode>, label: String) =
        nodes.firstOrNull { it.description() == label || robot.hasText(label)(it.config) }?.let { node -> generateSequence(node) { it.parent }.firstOrNull { SemanticsActions.OnClick in it.config } }

    private companion object {
        const val LISTEN = "Послушать"
        const val BUBBLES = "test.sounds.bubbles"
        const val DOORBELL = "test.sounds.doorbell"
        const val FOGHORN = "test.sounds.foghorn"
        const val HOUSE_SOURCE = "Alphy test drawing · example.org"
        const val HOUSE_CAPTION = "Домик стоит на лугу. Красная крыша укрывает его от дождя."
    }
}
