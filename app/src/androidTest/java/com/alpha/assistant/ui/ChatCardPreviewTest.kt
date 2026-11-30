package com.alpha.assistant.ui

import android.graphics.Rect
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.tools.CHAT_CARD_TAG
import com.alpha.assistant.tools.CHAT_PANEL_TAG
import com.alpha.assistant.tools.CHAT_STAGE_TAG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The card of an app in a chat (docs/superpowers/specs/2026-11-30-style-system-design.md, C1 to C4): one block of a title row, a stage, a
 * step control, and one text. The drawing fills the stage, the preview cuts no part, and a list shows each item as a card.
 */
class ChatCardPreviewTest {
    private val robot = ShellRobot("chat-card-preview")
    private val density = InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density

    @Test fun aSceneCardIsOneBlockWithAStageThatItsDrawingFills() = inChat("chat/steps.plan", "Last quarter") { scenario ->
        val card = robot.composedBounds(scenario, CHAT_CARD_TAG).first
        val stage = robot.composedBounds(scenario, CHAT_STAGE_TAG).first
        // C1: the stage stands at the padding of the card. A frame of a second card around it would move it in.
        near(card.left + px(16), stage.left, "the left side of the stage")
        near(card.right - px(16), stage.right, "the right side of the stage")
        // C2: a stage of 4 to 3 on a phone and of 2 to 1 on a wide card, and the drawing takes its whole height.
        near(stage.width() / if (stage.width() < px(520)) 4f / 3f else 2f, stage.height().toFloat(), "the height of the stage")
        val drawing = checkNotNull(robot.composedBoundsIn(scenario, CHAT_STAGE_TAG) { SemanticsProperties.ContentDescription in it }) { "no drawing" }
        near(stage.height().toFloat(), drawing.height().toFloat(), "the height of the drawing")
        // The title row with the Open chip stands over the stage.
        val open = checkNotNull(robot.composedBoundsIn(scenario, CHAT_CARD_TAG, robot.hasText(robot.text(R.string.tool_open))))
        assertTrue("Open $open over the stage $stage", open.bottom <= stage.top)
        // C3: the step control and the one text are whole in the card.
        robot.waitUntil { robot.composedTextIn(scenario, CHAT_CARD_TAG, CAPTION) }
        assertWhole(scenario, listOf("New moon", "First quarter", "Full moon", "Last quarter", CAPTION))
    }

    @Test fun aSliderCardShowsItsStageAndOneTextAndOpensForItsControls() = inChat("chat/predict.plan", "Что меняет разгон?") { scenario ->
        val stage = robot.composedBounds(scenario, CHAT_STAGE_TAG).first
        val drawing = checkNotNull(robot.composedBoundsIn(scenario, CHAT_STAGE_TAG) { SemanticsProperties.ContentDescription in it })
        near(stage.height().toFloat(), drawing.height().toFloat(), "the height of the drawing")
        // C3: one text stands under the stage, the caption before the task. The slider, the answers, and the run button show only on the
        // opened screen.
        assertEquals(listOf("Сила та же. Сначала ответь, потом проверь в опыте."), texts(scenario).filter { it.second.top >= stage.bottom }.map { it.first })
        for (hidden in listOf("Масса", "Увеличится", "Уменьшится", "Не изменится", "Проверить в опыте"))
            assertFalse("$hidden in the card", robot.composedTextIn(scenario, CHAT_CARD_TAG, hidden))
        assertWhole(scenario, emptyList())
    }

    @Test fun aTableCardShowsWholeRowsAndTheCountOfTheOthers() = inChat("chat/table.plan", "Земля") { scenario ->
        // C3: three whole rows and one line with the count of the rows that the preview leaves out.
        val more = robot.text(R.string.tool_rows_more, 3)
        robot.waitUntil { robot.composedTextIn(scenario, CHAT_CARD_TAG, more) }
        for (hidden in listOf("Марс", "Церера", "Юпитер")) assertFalse("$hidden in the card", robot.composedTextIn(scenario, CHAT_CARD_TAG, hidden))
        assertWhole(scenario, listOf("Меркурий", "Венера", "Земля", more, "Год растёт с орбитой"))
        assertTrue("one panel", robot.composedBoundsOrNull(scenario, CHAT_PANEL_TAG) != null)
    }

    @Test fun aListCardShowsEachItemAsACard() = inChat("chat/items.plan", "Вакуоль") { scenario ->
        // C4: each of the six items is whole. The cards stand in rows of near-equal counts by the width of the control.
        val labels = listOf("Ядро", "Митохондрия", "Мембрана", "Рибосома", "Хлоропласт", "Вакуоль")
        assertWhole(scenario, labels)
        val panel = robot.composedBounds(scenario, CHAT_PANEL_TAG).first
        val inner = panel.width() / density - 32
        val fit = ((inner + 8) / 96).toInt().coerceIn(1, labels.size)
        val rows = (labels.size + fit - 1) / fit
        val columns = (labels.size + rows - 1) / rows
        // A new row starts where a label stands at least 24 dp lower than the label before it.
        val tops = texts(scenario).filter { it.first in labels }.map { it.second.top }.sorted()
        val shown = 1 + tops.zipWithNext().count { (above, below) -> below - above >= px(24) }
        assertEquals("rows of the cards in $inner dp", (labels.size + columns - 1) / columns, shown)
    }

    @Test fun aRowOfATextAndButtonsKeepsTheWordsOfTheText() = inChat("appfile/free.plan", "Walk") { scenario ->
        // Stage 1 report: a checkbox, a text, and two buttons in one row gave the text one letter on each line on a phone.
        for (word in listOf("Walk", "Read", "Hike")) {
            val at = checkNotNull(robot.composedBoundsIn(scenario, CHAT_CARD_TAG, robot.hasText(word))) { word }
            assertTrue("$word is $at", at.height() < px(40))
        }
    }

    /** The texts in the chat card with their bounds in the window, not clipped by a scroll container or by the screen. */
    private fun texts(scenario: ActivityScenario<*>): List<Pair<String, Rect>> {
        val found = mutableListOf<Pair<String, Rect>>()
        scenario.onActivity { activity ->
            fun visit(node: SemanticsNode) {
                node.config.getOrNull(SemanticsProperties.Text)?.forEach { text ->
                    val at = node.positionInWindow
                    found += text.text.trimEnd() to Rect(at.x.roundToInt(), at.y.roundToInt(), (at.x + node.size.width).roundToInt(), (at.y + node.size.height).roundToInt())
                }
                node.children.forEach(::visit)
            }
            robot.nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == CHAT_CARD_TAG }.forEach(::visit)
        }
        return found
    }

    /** Each text of [shown] is in the card, and no text of the card goes past its sides (C3: the preview cuts no part). */
    private fun assertWhole(scenario: ActivityScenario<*>, shown: List<String>) {
        val card = robot.composedBounds(scenario, CHAT_CARD_TAG).first
        val all = texts(scenario)
        for (text in shown) assertTrue("$text is not in the card: ${all.map { it.first }}", all.any { it.first == text })
        for ((text, at) in all) assertTrue("$text at $at goes past the card $card",
            at.left >= card.left - 1 && at.right <= card.right + 1 && at.top >= card.top - 1 && at.bottom <= card.bottom + 1)
    }

    private fun px(dp: Int) = (dp * density).roundToInt()
    private fun near(expected: Number, actual: Number, what: String) =
        assertTrue("$what: expected $expected, was $actual", abs(expected.toFloat() - actual.toFloat()) <= 2f)

    /** The chat with the card of the app of the test asset [plan], after [label] shows in it. */
    private fun inChat(plan: String, label: String, block: (ActivityScenario<*>) -> Unit) = chatWithAppCard("chat-card-preview", robot.testAsset(plan), robot) { scenario ->
        robot.waitUntil { robot.composedTextIn(scenario, CHAT_CARD_TAG, label) }
        robot.awaitFrames(10)
        block(scenario)
    }

    private companion object {
        const val CAPTION = "The Moon stands between the Earth and the Sun, so its lit side looks away from us."
    }
}
