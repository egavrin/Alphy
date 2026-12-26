package com.alpha.assistant.courses

import android.graphics.Rect
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.inspector.WindowInspector
import androidx.compose.ui.platform.ViewRootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import com.alpha.assistant.R
import com.alpha.assistant.ui.SavedCourseShellWorkflowTest
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.ShellViewModel
import java.io.File
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The look of the player of a course of the store (evidence/alphy-ui/lesson-look-target/v3/SPEC.md). Each test opens a saved, whole course from the page
 * of the lessons. It needs no model and no store. Each walk writes its pictures and bounds.json to course-look/ in the external files directory.
 */
class CoursePlayerLookWorkflowTest {
    private val robot = ShellRobot("course-look")
    private var model: ShellViewModel? = null
    private val directory = File(checkNotNull(robot.instrumentation.targetContext.getExternalFilesDir(null)), "course-look")

    @Test fun theSlotsStayOnAPhone() = slots("phone", "1080x2400", 420)
    @Test fun theSlotsStayOnAFold() = slots("fold", "2480x2248", 520)
    @Test fun theSlotsStayWithLargeText() = slots("phone-large-text", "1080x2400", 420, font = 2f)

    /** The walk goes over a drawn slide, a question with no picture, a long line, the end of a lesson, and a slide with no picture. */
    private fun slots(name: String, size: String, density: Int, font: Float = 1f) = screen(size, density, font) {
        walk {
            val bounds = JSONArray()
            val places = mutableSetOf<List<Rect>>()
            val arrows = mutableSetOf<Rect>()
            val icons = mutableSetOf<List<Rect>>()
            fun look(number: Int, words: String, lessonSlides: Int, next: String, enabled: Boolean = true, part: String = "") {
                robot.waitFor(robot.text(R.string.course_slide_position, number, STEPS))
                robot.waitUntil(30_000) { find(words)?.isVisibleToUser == true }
                drawn()
                val slots = listOf("course_stage", "course_words").map(::tagged)
                val move = listOf(robot.bounds(robot.text(R.string.course_slide_previous)), place(next))
                // At the end of a lesson the way on is a pill with the name of what comes, in the place of the control.
                places += slots + move.take(1)
                if (next == robot.text(R.string.course_next)) arrows += move.last()
                icons += listOf(R.string.course_voice_off, R.string.course_sources, R.string.course_lessons, R.string.course_tutor_open).map { robot.bounds(robot.text(it)) }
                assertEquals("the segments are the slides of this lesson", lessonSlides, nodes("course_segment").size)
                assertEquals("Next on slide $number", enabled, button(next).isEnabled)
                assertTrue("the line of slide $number is whole", nodes("course_words").flatMap(::layouts).none { it.hasVisualOverflow })
                assertFits(slots + move)
                val answers = nodes("course_control").flatMap(::layouts)
                assertTrue("the answers have one text size", answers.map { it.layoutInput.style.fontSize }.toSet().size <= 1)
                if (font == 1f) assertTrue("the answers have one line", answers.all { it.lineCount == 1 })
                val screen = screenBounds()
                assertEquals("the picture has the whole width", screen.width(), slots[0].width())
                if (name == "fold") assertTrue("the picture ${slots[0]} fills $screen", slots[0].height() >= screen.height() * 0.85)
                assertTrue("the arrow is small: ${move[0]}", move[0].width() < screen.width() / 4)
                assertQuiet()
                bounds.put(JSONObject().put("slide", number).put("slots", JSONArray((slots + move).map { it.flattenToString() })))
                picture("$name-$number$part")
            }
            val next = robot.text(R.string.course_next)
            // The voice does not hold the way on.
            robot.waitUntil(30_000) { checkNotNull(model).slideVoice.speaking && button(next).isEnabled }
            look(1, SHORT, 3, next)
            assertNull("no source on the stage", robot.find(SOURCE))
            robot.click(next)
            look(2, QUESTION, 3, next, enabled = false, part = "-before")
            // The question has no picture of its own, so the picture of the slide before stays.
            assertNull("the symbols do not lie beside a picture", robot.find(SIGNS))
            robot.click(WRONG)
            robot.waitFor(HINT)
            picture("$name-2-wrong")
            assertFalse(button(next).isEnabled)
            robot.click(RIGHT)
            look(2, PRAISE, 3, next, part = "-right")
            robot.click(next)
            val lessonEnd = robot.text(R.string.course_next_lesson, 2)
            look(3, LONG, 3, lessonEnd)
            // The pill comes after the voice. The button is the arrow before that.
            robot.waitUntil(30_000) { nodes("course_control").flatMap(::layouts).any { it.layoutInput.text.text == lessonEnd } }
            picture("$name-3-end")
            robot.click(lessonEnd)
            look(4, SHORT, 2, next)
            robot.click(next)
            look(5, END, 2, robot.text(R.string.course_finish))
            File(directory, "$name-bounds.json").writeText(bounds.toString(2))
            assertEquals("each slot has one place: $places", 1, places.size)
            assertEquals("the arrow has one place: $arrows", 1, arrows.size)
            assertEquals("each icon has one place: $icons", 1, icons.size)
        }
    }

    /** The sources of a slide are one touch away, and the slide with none keeps the place of the icon. */
    @Test fun theSourcesOpenFromTheBar() = walk {
        drawn()
        assertNull(robot.find(SOURCE))
        robot.click(robot.text(R.string.course_sources))
        robot.waitFor(SOURCE)
        picture("sources")
        robot.back()
        robot.waitGone(SOURCE)
        robot.waitFor(SHORT)
    }

    /** A question that opens a lesson has no earlier picture: its symbols are large and in the middle of the plate. */
    @Test fun aQuestionWithNoPictureShowsItsSymbolsLarge() = walk(listOf(listOf(question(last = "Её выпили"), scene("two", SHORT)))) {
        robot.waitFor(QUESTION)
        robot.waitUntil { find(SIGNS)?.isVisibleToUser == true }
        val plate = tagged("course_stage")
        val signs = robot.bounds(SIGNS)
        assertTrue("$signs in $plate", plate.contains(signs) && signs.height() > plate.height() / 5)
        assertTrue("the middle of $plate: $signs", kotlin.math.abs(plate.centerX() - signs.centerX()) <= 2 && kotlin.math.abs(plate.centerY() - signs.centerY()) <= 2)
        assertTrue("one answer has no symbol, so none has one", RIGHT.substringAfter(' ') in robot.texts())
        picture("question-symbols")
    }

    /** The control of a drawing is a small pill on the picture, and a touch of it goes to the drawing. */
    @Test fun theControlOfADrawingIsAPill() = screen("2480x2248", 520) {
        walk(listOf(listOf(scene("one", SHORT, button = AGAIN), scene("two", SHORT)))) {
            drawn()
            val control = place(AGAIN)
            val stage = tagged("course_stage")
            assertTrue("$control on $stage", stage.contains(control) && control.width() < stage.width() / 2)
            assertTrue("the control $control is above the words", control.bottom <= tagged("course_words").top)
            picture("example")
            robot.click(AGAIN)
            robot.waitFor(PRESSED)
            assertTrue(button(robot.text(R.string.course_next)).isEnabled)
        }
    }

    /** A typed answer and a long text are pages that scroll between the bar and Next. */
    @Test fun aLongTextScrollsAndNextStays() = screen("1080x2400", 420) {
        val text = List(24) { "Абзац ${it + 1}. Холодный воздух удерживает меньше водяного пара." }
        val page = JSONObject().put("type", "column").put("children", JSONArray(text.map { JSONObject().put("type", "text").put("text", it) }))
        walk(listOf(listOf(slide("page", CourseSlideKind.EXPLANATION, page), typed()))) {
            robot.waitFor(text.first())
            val next = robot.text(R.string.course_next)
            val place = place(next)
            assertNull(robot.find(SOURCE))
            assertFits(listOf(place))
            picture("long-text")
            robot.reveal(text.last())
            assertTrue("the text ends above Next", robot.bounds(text.last()).bottom <= place.top)
            assertEquals(place, place(next))
            robot.click(next)
            robot.waitFor(robot.text(R.string.course_check))
            val finish = robot.text(R.string.course_finish)
            assertFits(listOf(place(finish)))
            assertFalse(button(finish).isEnabled)
            assertQuiet()
            picture("typed-answer")
            robot.edit(robot.text(R.string.course_answer_label), "пар")
            robot.click(robot.text(R.string.course_check))
            robot.waitUntil { button(finish).isEnabled }
        }
    }

    private fun screen(size: String, density: Int, font: Float = 1f, test: () -> Unit) {
        val context = robot.instrumentation.targetContext
        val before = context.resources.configuration.fontScale
        try {
            robot.shell("wm size $size"); robot.shell("wm density $density"); robot.shell("settings put system font_scale $font")
            robot.waitUntil { context.resources.configuration.fontScale == font }
            test()
        } finally {
            robot.shell("settings put system font_scale $before"); robot.shell("wm size reset"); robot.shell("wm density reset")
        }
    }

    private fun walk(lessons: List<List<Made>> = COURSE, test: () -> Unit) {
        val fixture = ShellFixture("course-look")
        val database = SavedCourseShellWorkflowTest.databaseName(fixture)
        try {
            directory.mkdirs()
            CourseStore(fixture.context, database).use { store ->
                val course = store.create(CourseSetup(TOPIC, "4–6", TOPIC), CourseOutline(lessons.mapIndexed { at, slides ->
                    CourseLessonPlan("lesson$at", "Урок воды ${at + 1}", slides.map { CourseSlidePlan("$at-${it.id}", it.kind, "Цель", listOf("fixture.water#s1")) }, SUMMARY)
                }))
                lessons.forEachIndexed { at, slides -> slides.forEach { assertTrue(store.savePrepared(course.id, course.outlineRevision, "$at-${it.id}", it.content)) } }
            }
            fixture.install(saveKey = false)
            fixture.launch().use { scenario ->
                robot.openDrawer(scenario)
                robot.click(robot.text(R.string.course_learning))
                robot.awaitDrawerClosed(scenario)
                robot.click(TOPIC)
                robot.waitFor(robot.text(R.string.course_begin))
                assertTrue("the plan has one line for each lesson", SUMMARY in robot.texts())
                picture("card-ready")
                model = fixture.model
                robot.click(robot.text(R.string.course_begin))
                test()
            }
            assertEquals("the player calls no model", 0, fixture.provider.calls)
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase(database)
        }
    }

    private fun find(label: String) = robot.find(label)
    private fun screenBounds() = Rect().also { robot.diagnostics.freshRoot()!!.getBoundsInScreen(it) }
    /** A picture with no running move of a page or a sheet. */
    private fun picture(name: String) { SystemClock.sleep(700); robot.saveScreen(File(directory, "$name.png")) }
    private fun drawn() = robot.waitUntil(60_000) { robot.texts().any { it.startsWith(CANVAS) } }

    /** The label can be a child of the button node. */
    private fun button(label: String) = generateSequence(robot.waitFor(label)) { it.parent }.first { it.className == "android.widget.Button" || it.isClickable }
    private fun place(label: String) = Rect().also { button(label).getBoundsInScreen(it) }

    private fun assertQuiet() {
        val texts = robot.texts()
        for (id in listOf(R.string.course_next_preparing, R.string.course_next_unavailable, R.string.course_generation_waiting, R.string.res_opening_lesson, R.string.course_slide_missing))
            assertFalse(robot.text(id), robot.text(id) in texts)
    }

    private fun assertFits(slots: List<Rect>) {
        val screen = screenBounds()
        for (slot in slots) assertTrue("$slot in $screen", screen.contains(slot))
    }

    /** The nodes with [tag]. The player is a dialog, so its window is not the window of the activity. */
    private fun nodes(tag: String): List<SemanticsNode> {
        val result = mutableListOf<SemanticsNode>()
        robot.instrumentation.runOnMainSync {
            fun visit(view: View) {
                (view as? ViewRootForTest)?.let { root ->
                    result += root.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).filter { it.config.getOrNull(SemanticsProperties.TestTag) == tag }
                }
                (view as? ViewGroup)?.let { group -> repeat(group.childCount) { visit(group.getChildAt(it)) } }
            }
            WindowInspector.getGlobalWindowViews().forEach(::visit)
        }
        return result
    }

    /** The whole place of the node with [tag] in its window. The window of the player covers the screen. */
    private fun tagged(tag: String): Rect {
        val node = nodes(tag).single()
        val at = node.positionInWindow
        return Rect(at.x.roundToInt(), at.y.roundToInt(), (at.x + node.size.width).roundToInt(), (at.y + node.size.height).roundToInt())
    }

    private fun layouts(node: SemanticsNode): List<TextLayoutResult> {
        val result = mutableListOf<TextLayoutResult>()
        robot.instrumentation.runOnMainSync {
            fun visit(part: SemanticsNode) {
                part.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(result)
                part.children.forEach(::visit)
            }
            visit(node)
        }
        return result
    }

    private class Made(val id: String, val kind: CourseSlideKind, val content: CourseSlideContent)

    private companion object {
        const val TOPIC = "Куда девается вода из лужи"
        const val CANVAS = "Лужа."
        const val SOURCE = "https://example.org/water"
        const val SUMMARY = "Почему лужа стала меньше"
        const val SHORT = "Лужа высохла."
        const val LONG = "Капли появились снаружи холодного стаканчика."
        const val END = "Вода вернулась дождём."
        const val QUESTION = "Куда ушла вода?"
        const val SIGNS = "💧 ☀️"
        const val RIGHT = "🌬️ В воздух"
        const val WRONG = "🌱 В землю"
        const val HINT = "Под лужей сухой камень."
        const val PRAISE = "Да! Вода ушла в воздух."
        const val STEPS = 5
        const val AGAIN = "Ещё раз"
        const val PRESSED = "Солнце греет снова."

        fun slide(id: String, kind: CourseSlideKind, ui: JSONObject, exercise: JSONObject? = null, surfaces: JSONArray? = null, sources: Boolean = true): Made {
            val state = JSONObject().put("at", 0).put("words", SHORT)
            val schema = JSONObject().put("at", "number").put("words", "string")
            exercise?.let { state.put(EXERCISE_FIELD, it.toString()); schema.put(EXERCISE_FIELD, "string") }
            val narration = JSONObject().put("text", "Посмотри на лужу. Солнце греет её весь день, и воды становится меньше.")
            if (exercise != null) narration.put("correct", PRAISE).put("wrong", HINT)
            state.put(NARRATION_FIELD, narration.toString()); schema.put(NARRATION_FIELD, "string")
            val definition = JSONObject().put("formatVersion", 3).put("title", "Лужа").put("description", "").put("capabilities", JSONArray())
                .put("stateSchema", schema).put("initialState", state).put("ui", ui).put("source", if (surfaces != null) draw(if (id == "three") GLASS else PUDDLE) else "return {state:input.state};")
            surfaces?.let { definition.put("surfaces", it) }
            return Made(id, kind, CourseSlideContent(definition.toString(), ui.toString(), state.toString(),
                if (sources) listOf(CourseSourceReference("Вода", SOURCE)) else emptyList()))
        }

        const val YARD = "{type:'rect',x:0,y:0,width:800,height:600,color:'#141B33'},{type:'rect',x:0,y:400,width:800,height:200,color:'#1E2748'},"
        const val PUDDLE = "{type:'circle',x:650,y:120,radius:56,color:'#FFC857'},{type:'roundRect',x:140,y:404,width:500,height:150,radius:75,color:'#F2F1F6'}," +
            "{type:'roundRect',x:150,y:412,width:480,height:134,radius:67,color:'#1E2748'},{type:'roundRect',x:240,y:440,width:300,height:80,radius:40,color:'#4DA3FF'}"
        const val GLASS = "{type:'rect',x:300,y:140,width:200,height:320,color:'#F2F1F6'},{type:'rect',x:312,y:140,width:176,height:308,color:'#28497B'}," +
            "{type:'rect',x:312,y:220,width:176,height:228,color:'#4DA3FF'},{type:'circle',x:284,y:300,radius:12,color:'#F2F1F6'},{type:'circle',x:522,y:260,radius:12,color:'#F2F1F6'}," +
            "{type:'circle',x:516,y:380,radius:14,color:'#F2F1F6'}"
        fun draw(shapes: String) = "if(input.event.type==='action') input.state.words='$PRESSED'; return {state:input.state,surfaces:{scene:{commands:[$YARD$shapes]}}};"

        fun scene(id: String, words: String, sources: Boolean = true, button: String? = null) = slide(id, if (button == null) CourseSlideKind.EXPLANATION else CourseSlideKind.EXAMPLE,
            JSONObject().put("type", "column").put("children", JSONArray()
                .put(JSONObject().put("type", "text").put("style", JSONObject().put("emphasis", "headline")).apply { if (button == null) put("text", words) else put("text", "").put("bind", "words") })
                .put(JSONObject().put("type", "canvas").put("surfaces", JSONArray().put("scene")).put("text", "Лужа"))
                .apply { if (button != null) put(JSONObject().put("type", "button").put("text", button).put("action", "again")) }),
            surfaces = JSONArray().put(JSONObject().put("id", "scene").put("width", 800).put("height", 600)), sources = sources)

        fun question(last: String = "✨ Её выпили") = slide("question", CourseSlideKind.CHOICE, JSONObject().put("type", "text").put("text", SIGNS), JSONObject().put("kind", "CHOICE").put("question", QUESTION)
            .put("options", JSONArray().put(JSONObject().put("id", "air").put("label", RIGHT)).put(JSONObject().put("id", "ground").put("label", WRONG))
                .put(JSONObject().put("id", "gone").put("label", last)))
            .put("correct", "air").put("wrongHint", HINT).put("correctFeedback", PRAISE), sources = false)

        fun typed() = slide("typed", CourseSlideKind.FILL_IN, JSONObject().put("type", "text").put("text", "Вспомни слово."),
            JSONObject().put("kind", "FILL_IN").put("question", "Чем стала вода?").put("accepted", JSONArray().put("пар")))

        /** The last slide is a summary with no picture of its own. */
        val COURSE = listOf(listOf(scene("one", SHORT), question(), scene("three", LONG)),
            listOf(scene("four", SHORT, sources = false), slide("five", CourseSlideKind.SUMMARY, JSONObject().put("type", "text").put("text", END))))
    }
}
