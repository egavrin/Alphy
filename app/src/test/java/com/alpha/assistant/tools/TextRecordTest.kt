package com.alpha.assistant.tools

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The bars and the rules of the one text check (docs/superpowers/specs/2026-12-01-text-check-design.md). */
class TextRecordTest {
    /** R3: the table that kit/test/neat.test.js reads too holds NEAT, so the kit check and the host check keep one rule. */
    @Test fun theMarginAndTheContrastAreThoseOfTheKit() {
        val shared = File("../kit/test/fixtures/text-check.json").readText()
        fun value(name: String) = checkNotNull(Regex(""""$name":\s*(\d+)""").find(shared)).groupValues[1].toInt()
        assertEquals(listOf(value("margin"), value("contrast")), listOf(TEXT_MARGIN, TEXT_CONTRAST))
    }

    @Test fun aLineEndsInsideAWordOnlyBetweenTwoLettersOrDigits() {
        assertTrue(breaksInWord("Электрокардиограф", 9))
        assertTrue(breaksInWord("ViT-B16", 5))
        assertFalse(breaksInWord("Наземная ветровая", 9))
        assertFalse(breaksInWord("ViT-B/16", 4))
        assertFalse(breaksInWord("Солнце", 6))
        // A web address is no word: a line of a phone breaks a long one anywhere, as a browser does.
        assertFalse(breaksInWord("[1] https://unlabeled.dev/charts/moores-law · [2]", 30))
    }

    @Test fun twoInkBoxesCollideOnlyPastTheMarginInBothDirections() {
        val a = Rect(0f, 0f, 100f, 20f)
        assertTrue(inkOverlap(a, Rect(95f, 5f, 200f, 25f), 2f))
        assertFalse(inkOverlap(a, Rect(99f, 5f, 200f, 25f), 2f))
        assertFalse(inkOverlap(a, Rect(50f, 19f, 200f, 40f), 2f))
    }
}
