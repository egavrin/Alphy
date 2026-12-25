package com.alpha.assistant.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The check of a retell answer: each step keeps a text, its own retold one or the stored one (null here), and the required points of the call. */
class RetellCoverageTest {
    private fun told(answer: String, count: Int = 3) = StoreCalls.retold(answer, count)

    @Test fun aWholeAnswerGivesEachText() = assertEquals(listOf("Раз.", "Два.", "Три."), told("""{"steps":["Раз."," Два. ","Три."]}"""))

    @Test fun anEmptyOrLongTextFallsBackAlone() {
        assertEquals(listOf("Раз.", null, "Три."), told("""{"steps":["Раз."," ","Три."]}"""))
        assertEquals(listOf(null, "Два.", null), told("""{"steps":["${"а".repeat(401)}","Два.",7]}"""))
    }

    /** With a step less or more, no text has a sure step, so each step keeps its stored text. */
    @Test fun aDroppedStepFallsBackForTheBatch() {
        assertNull(told("""{"steps":["Раз.","Три."]}"""))
        assertNull(told("""{"steps":["Раз.","Два.","Три.","Ещё."]}"""))
        assertNull(told("""{"steps":["","",""]}"""))
        assertNull(told("no json"))
    }

    @Test fun theRequiredPointsStandAfterTheSteps() {
        val input = StoreCalls.retellInput(listOf("Раз.", "Два."), must = listOf("", "Two\nis two"))
        assertEquals("STEPS:\n1. Раз.\n2. Два.\nMUST:\n2. Two is two", input)
        assertTrue("MUST" in StoreCalls.retellInstructions(2, "", "ru", must = true))
    }

    @Test fun withNoPointsTheCallHasNoBlock() {
        assertEquals("STEPS:\n1. Раз.", StoreCalls.retellInput(listOf("Раз."), must = listOf("")))
        assertFalse("MUST" in StoreCalls.retellInstructions(1, "", "ru"))
    }
}
