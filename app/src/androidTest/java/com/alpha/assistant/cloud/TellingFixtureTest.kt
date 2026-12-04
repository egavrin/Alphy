package com.alpha.assistant.cloud

import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * D4 of the talk fixes: the check of a spoken answer (TellingCheck) against the shared cases that the kit test of tellingFaults reads too
 * (kit/test/telling-fixture.test.js), so a rule that drifts in one checker fails a test.
 */
class TellingFixtureTest {
    @Test fun theSpokenCheckAgreesWithTheSharedCases() {
        val context = InstrumentationRegistry.getInstrumentation().context
        val cases = JSONObject(context.assets.open("telling/cases.json").use { it.readBytes().decodeToString() }).getJSONArray("cases")
        val wrong = (0 until cases.length()).map(cases::getJSONObject).mapNotNull { case ->
            val steps = case.getJSONArray("steps").let { array -> (0 until array.length()).map(array::getString) }
            val text = (listOf(case.getString("direct")) + steps).joinToString("\n\n")
            val got = TellingCheck.faults(text, TellingWalk.of(case.getJSONObject("walk"))).map(::kindOf).sorted()
            val expected = case.getJSONArray("faults").let { array -> (0 until array.length()).map(array::getString) }.sorted()
            if (got == expected) null else "${case.getString("name")}: expected $expected, got $got"
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private fun kindOf(fault: String) = "${fault.substringBefore(":")}: ${KINDS.firstOrNull { it.first in fault }?.second ?: fault}"

    private companion object {
        /** The kind of each fault message, by the words that only that fault says, as the kit test reads them. */
        val KINDS = listOf("has no question" to "no-question", "starts with a question" to "first-question", "listener gets at most one" to "more-questions",
            "is a question with no answer" to "last-question", "says no key thought again" to "no-repeat", "never fewer than" to "floor")
    }
}
