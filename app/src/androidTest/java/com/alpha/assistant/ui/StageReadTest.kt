package com.alpha.assistant.ui

import android.graphics.Rect
import android.graphics.RectF
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.tools.SceneStep
import com.alpha.assistant.tools.ShownScreen
import com.alpha.assistant.tools.surfaceTextBoxes
import com.alpha.assistant.tools.appfile.plan as appFilePlan
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.roundToInt

/**
 * The template read on the stage of the voice mode, with the pictures of the shipped base: the units of a word or a sentence of any script in
 * tiles under a picture, a real finger on a tile, and the walk of the units with the voice. The controller runs the class at the phone size, and
 * the layout tests of read-1, read-3, and read-33 at the fold size too. With `-e lookShots true`, each layout test saves the screen with the
 * second unit lit to look/<fixture>-<theme>-<size>.png in the external files directory of the app, for the look sheets.
 */
class StageReadTest {
    private val rig = LiveStageRig("stage-read")
    private val robot = rig.robot
    private val shell = rig.shell
    private lateinit var scenario: ActivityScenario<CloudTestActivity>

    @Before fun base() = ContentBase.use(null)

    @After fun remove() = rig.remove()

    /**
     * The layout of each fixture: the drawing lies inside the large picture card, the empty bands of the card on each axis are under 32% of it
     * in sum, and each unit text and each small line, measured as the host draws it, lies inside its tile.
     */
    @Test fun aLetterWithAPicture() = layout("read-1")

    @Test fun threeSyllablesWithAnAccent() = layout("read-3")

    @Test fun threeSyllablesWithNoPicture() = layout("read-3-bare")

    @Test fun sixLettersInOneRow() = layout("read-6")

    @Test fun twelveLettersInTwoRows() = layout("read-12")

    @Test fun anAlphabetWithKinds() = layout("read-33")

    @Test fun anAlphabetUnderAPicture() = layout("read-33-picture")

    @Test fun chipsOfTwoKindsWithALegend() = layout("read-chips")

    @Test fun joinedSounds() = layout("read-join")

    @Test fun chineseWithPinyin() = layout("read-over")

    @Test fun arabicFromRightToLeft() = layout("read-rtl")

    @Test fun japaneseWithReadings() = layout("read-ja")

    @Test fun hebrewFromRightToLeft() = layout("read-he")

    @Test fun devanagari() = layout("read-hi")

    @Test fun thai() = layout("read-th")

    @Test fun korean() = layout("read-ko")

    /** A real finger on a tile lights its unit as its step does: the last tile, then the tile right before it, then the first tile. */
    @Test fun aFingerOnATileLightsItsUnit() = taps("read-3", listOf(2, 1, 0))

    /** In a row from right to left, the tile at the left is the last unit, and a finger on it lights that unit. */
    @Test fun aFingerOnATileOfARightToLeftRowLightsItsUnit() = taps("read-rtl", listOf(2, 1))

    /** The walk of three syllables: each sentence that the voice says moves the walk to the next unit. */
    @Test fun aVoiceWalkLightsEachUnitInTurn() = walk("read-3")

    /** The walk of joined sounds ends with the step of the whole word. */
    @Test fun aVoiceWalkOfJoinedSoundsEndsWithTheWholeWord() = walk("read-join")

    private fun layout(fixture: String) = live(fixture) { model, title ->
        val id = rig.shownApp(model)
        val units = units(lines(model, id))
        robot.waitUntil(30_000) { stagePicture(robot) != null && stageCanvas(robot, title) != null }
        robot.awaitFrames(30)
        val card = checkNotNull(stagePicture(robot))
        val drawn = checkNotNull(stageCanvas(robot, title))
        val found = "$fixture: drawing $drawn, card $card"
        assertTrue("$found: the drawing lies inside the card", drawn.left >= card.left - 1 && drawn.right <= card.right + 1 && drawn.top >= card.top - 1 && drawn.bottom <= card.bottom + 1)
        val vertical = drawn.top - card.top + card.bottom - drawn.bottom
        val horizontal = drawn.left - card.left + card.right - drawn.right
        assertTrue("$found: the empty bands of $vertical px are 32% or more of ${card.height()} px", vertical < BAND * card.height())
        assertTrue("$found: the empty bands of $horizontal px are 32% or more of ${card.width()} px", horizontal < BAND * card.width())
        for ((text, box, tile) in textBoxes(lines(model, id), units))
            assertTrue("$fixture: the text $text $box lies inside its tile $tile", box.left >= tile.left - 0.5f && box.right <= tile.right + 0.5f && box.top >= tile.top - 0.5f && box.bottom <= tile.bottom + 0.5f)
        if (units.size > 1) {
            finger(window(title, units[1].box))
            robot.waitUntil { lit(model, id) == units[1].value }
        }
        rig.lookShot(fixture)
    }

    private fun taps(fixture: String, order: List<Int>) = live(fixture) { model, title ->
        val id = rig.shownApp(model)
        val units = units(lines(model, id))
        robot.waitUntil(30_000) { stageCanvas(robot, title) != null }
        for (index in order) {
            finger(window(title, units[index].box))
            robot.waitUntil { ShownScreen.of(shell.stored(model, id))?.step == SceneStep(index + 1, units.size, units[index].text) }
        }
    }

    private fun walk(fixture: String) {
        val text = appFilePlan("template/$fixture")
        val says = Regex("""^say\d+ = "([^"]+)"""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }.toList()
        val labels = Regex("""^u\d+ = unit\("([^"]*)"""", RegexOption.MULTILINE).findAll(text).map { it.groupValues[1] }.toList() +
            listOfNotNull(Regex("""^whole = "([^"]+)"""", RegexOption.MULTILINE).find(text)?.groupValues?.get(1))
        rig.live(StreamTalk(listOf(Streamed(halves(text), gapMs = 30)))) { model, _, _ ->
            val scene = rig.steppedScene(model)
            rig.walk(says) { index -> robot.waitUntil(10_000) { ShownScreen.of(shell.stored(model, scene.id))?.step == SceneStep(index + 1, labels.size, labels[index]) } }
        }
    }

    /** One unit of the screen: its value, its text, and its tile in units of the drawing. */
    private data class Tile(val value: String, val text: String, val box: RectF)

    /** The voice mode with the template reply of the fixture [name]: [test] gets the model and the title. */
    private fun live(name: String, test: (ShellViewModel, String) -> Unit) = rig.template(appFilePlan("template/$name")) { scenario, model, title ->
        this.scenario = scenario
        test(model, title)
    }

    /** The lines of the app file of the stored app [id]: the expansion of its template file. */
    private fun lines(model: ShellViewModel, id: String): String {
        val spec = JSONObject(shell.stored(model, id).spec)
        return JSONObject(spec.getString("source").substringAfterLast("\nreturn handle(input, ").removeSuffix(");")).getString("lines")
    }

    /** The list of the line $/units := [...] of the app file: each unit with its text, its small line, and its tile. */
    private fun list(lines: String) = JSONArray(checkNotNull(lines.lineSequence().firstOrNull { it.startsWith(UNITS) }) { "no line $UNITS in: ${lines.take(400)}" }.removePrefix("\$/units := "))

    /** The units of the app file in their order. */
    private fun units(lines: String): List<Tile> {
        val list = list(lines)
        return List(list.length()) { index ->
            val unit = list.getJSONObject(index)
            val (x, y, w, h) = listOf("x", "y", "w", "h").map { unit.getDouble(it).toFloat() }
            Tile(unit.getString("value"), unit.getString("t"), RectF(x, y, x + w, y + h))
        }
    }

    /**
     * The box of each unit text and each small line as the host measures it (surfaceTextBoxes), with its tile. The text shapes of the list
     * $/units give the offset in the tile and the size of the text ($t) and of the small line ($o).
     */
    private fun textBoxes(lines: String, units: List<Tile>): List<Triple<String, RectF, RectF>> {
        val line = checkNotNull(lines.lineSequence().firstOrNull { "taps=\$/units" in it }) { "no drawing line" }
        val shapes = Regex(Regex.escape("each(\$/units, text(\$x + \$w / 2, \$y + ") + """([\d.]+), \$(\w+), """).findAll(line).associate { match ->
            val shape = line.substring(match.range.last, line.indexOf("))", match.range.last))
            match.groupValues[2] to (match.groupValues[1].toFloat() to shape.substringAfterLast(", ").toFloat())
        }
        val list = list(lines)
        return units.flatMapIndexed { index, unit ->
            listOf("t", "o").mapNotNull { field -> shapes[field]?.let { place -> list.getJSONObject(index).optString(field).takeIf { it.isNotEmpty() }?.let { it to place } } }
                .map { (text, place) ->
                    val command = JSONObject().put("type", "text").put("x", unit.box.centerX().toDouble()).put("y", (unit.box.top + place.first).toDouble())
                        .put("size", place.second.toDouble()).put("text", text).put("align", "center").put("baseline", "middle")
                    Triple(text, surfaceTextBoxes(JSONArray().put(command)).single(), unit.box)
                }
        }
    }

    /** The value of the lit unit in the stored state of the app [id]: the one value of the state that names a unit or the step whole. */
    private fun lit(model: ShellViewModel, id: String): String? {
        val state = JSONObject(shell.stored(model, id).state)
        return state.keys().asSequence().map { state.opt(it) }.filterIsInstance<String>().firstOrNull { LIT.matches(it) }
    }

    /** The window rectangle of the tile [box] (units of the drawing) on the drawn canvas of [title]. */
    private fun window(title: String, box: RectF): Rect {
        val canvas = checkNotNull(stageCanvas(robot, title)) { "$title: the drawing canvas is missing" }
        // The canvas keeps the ratio of the drawing, so one scale maps both axes.
        val scale = canvas.width() / WIDTH
        return Rect((canvas.left + box.left * scale).roundToInt(), (canvas.top + box.top * scale).roundToInt(),
            (canvas.left + box.right * scale).roundToInt(), (canvas.top + box.bottom * scale).roundToInt())
    }

    /** One real finger tap on the center of the window rectangle [at]: the stage reports its touch to the voice talk, which a semantics click does not. */
    private fun finger(at: Rect) = robot.hold(scenario, at) {}

    private companion object {
        /** The width of the drawing of read (kit/templates/read.plan): its height depends on the stepper. */
        const val WIDTH = 330f
        /**
         * The bound of the empty bands of the card on each axis, as a part of the card. On 2026-11-29 the drawing rectangle left 26.7% to
         * 29.6% (from the card bounds at the phone and the fold size), and the tiles left 27.4% to 31.0% (evidence/content/c2/scripts/bands.py).
         * The card height changed by 21 px from one run to another, so the bound keeps room over 30%.
         */
        const val BAND = 0.32f
        const val UNITS = "\$/units := ["
        val LIT = Regex("^(?:u\\d+|whole)$")
    }
}
