package com.alpha.assistant.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The teaching notes of a subject of the pack: their parse, and their text for the retell call of each listener. The notes are about bridges. */
class TeachingNotesTest {
    private fun pack(teaching: String?) = StorePack.parse("""{"subjects":[{"id":"eng.bridges.arch","title":"Арка","line":"Арка держит мост.","score":0.7,"steps":[
        {"id":"s1","idea":"Idea.","text":"Text.","cards":[],"show":null,"ask":null,"wait":false}]${teaching?.let { ""","teaching":$it""" }.orEmpty()}}],
        "cards":[],"links":[],"views":[]}""").subjects.single()

    private val notes = """{"goal_by_age":{"3-4":{"text":"Goal 3-4.","cards":[]},"4-5":{"text":"Goal 4-5.","cards":[]},"5-7":{"text":"Goal\n5-7.","cards":[]},"later":{"text":"Goal later.","cards":[]}},
        "mistakes":[{"mistake":"Glue holds the stones.","do":"Show the push.","cards":["c1"]},
          {"mistake":"Rinses.","do":"Spit only.","contested":"One source says rinse, one says do not.","cards":[]}],
        "telling":{"note":"The stories are own writing.",
          "4-6":{"idea":"Idea 4-6.","comparison_or_story":"Story 4-6.","game":"Game 4-6.","song_idea":"Song 4-6.","questions":["Q1?","Q2?"],"cards":[]},
          "7-10":{"idea":"Idea 7-10.","comparison_or_story":"Story 7-10.","game":"Game 7-10.","song_idea":"Song 7-10.","questions":["Q3?"],"cards":[]}},
        "adult_note":[{"text":"Adult one.","cards":[]},{"text":"Adult two.","cards":["c2"]}]}"""

    @Test fun aSubjectWithNoNotesHasNone() = assertNull(pack(null).teaching)

    @Test fun theNotesAreRead() {
        val teaching = checkNotNull(pack(notes).teaching)
        assertEquals(listOf("3-4", "4-5", "5-7", "later"), teaching.goals.keys.toList())
        assertEquals(StorePack.Mistake("Rinses.", "Spit only.", "One source says rinse, one says do not."), teaching.mistakes[1])
        assertNull(teaching.mistakes[0].contested)
        // The note of the telling is a text beside its bands and no band.
        assertEquals("The stories are own writing.", teaching.tellingNote)
        assertEquals(setOf("4-6", "7-10"), teaching.telling.keys)
        assertEquals(StorePack.Telling("Idea 4-6.", "Story 4-6.", "Game 4-6.", "Song 4-6.", listOf("Q1?", "Q2?")), teaching.telling["4-6"])
        assertEquals(listOf("Adult one.", "Adult two."), teaching.adult)
    }

    @Test fun eachPartIsOptional() {
        val teaching = checkNotNull(pack("""{"mistakes":[{"mistake":"M.","do":"D.","cards":[]}]}""").teaching)
        assertEquals("Typical mistake: M. Do: D.", StoreCalls.notes(teaching, 4..6))
        assertEquals("", StoreCalls.notes(checkNotNull(pack("""{"adult_note":[{"text":"A.","cards":[]}]}""").teaching), 4..6))
    }

    /** Notes of another form give no notes, and the subject keeps its steps. */
    @Test fun badNotesNeverFailThePack() = listOf(""""text"""", "[]", """{"mistakes":"none"}""", """{"goal_by_age":{"4-6":"text"}}""",
        """{"telling":{"4-6":{"questions":[1]}}}""", """{"adult_note":[{"cards":[]}]}""").forEach { bad ->
        val subject = pack(bad)
        assertNull(bad, subject.teaching)
        assertEquals(bad, 1, subject.steps.size)
    }

    @Test fun aChildGetsTheGoalAndTheTellingOfItsAgesAndTheMistakes() {
        val teaching = checkNotNull(pack(notes).teaching)
        // No goal band is 4-6, so each band with one of the ages comes, and a key that is no band does not. A text is one line.
        assertEquals("""
            Goal at age 3-4: Goal 3-4.
            Goal at age 4-5: Goal 4-5.
            Goal at age 5-7: Goal 5-7.
            Idea for age 4-6: Idea 4-6.
            Comparison or story: Story 4-6.
            Game: Game 4-6.
            Song idea: Song 4-6.
            Questions: Q1? | Q2?
            About these ways to tell: The stories are own writing.
            Typical mistake: Glue holds the stones. Do: Show the push.
            Typical mistake: Rinses. Do: Spit only. Sources disagree: One source says rinse, one says do not.
        """.trimIndent(), StoreCalls.notes(teaching, 4..6))
        val older = StoreCalls.notes(teaching, 7..10)
        assertTrue(older, older.startsWith("Goal at age 5-7: Goal 5-7.\nIdea for age 7-10: Idea 7-10.\n"))
        assertFalse(older, "4-6" in older || "Adult" in older)
    }

    @Test fun aTeenAndAnAdultGetTheMistakesAndTheAdultNotes() {
        assertEquals("""
            Typical mistake: Glue holds the stones. Do: Show the push.
            Typical mistake: Rinses. Do: Spit only. Sources disagree: One source says rinse, one says do not.
            For the adult: Adult one.
            For the adult: Adult two.
        """.trimIndent(), StoreCalls.notes(checkNotNull(pack(notes).teaching), null))
    }

    @Test fun aCallWithNoNotesIsTheCallOfBefore() {
        val texts = listOf("One.", "Two.")
        assertEquals("STEPS:\n1. One.\n2. Two.", StoreCalls.retellInput(texts))
        assertEquals(StoreCalls.retellInput(texts), StoreCalls.retellInput(texts, listOf("", "")))
        val plain = StoreCalls.retellInstructions(2, "Rules.", "ru")
        assertFalse(plain, "NOTES" in plain)
        assertTrue(plain, plain.endsWith("Write no list marks and no markup.\nRules."))
    }

    /** Each run of steps of one subject gets one block with its step numbers, and the instructions get the rules of the notes. */
    @Test fun theNotesOfEachSubjectNameTheirSteps() {
        assertEquals("STEPS:\n1. A.\n2. B.\n3. C.\n4. D.\nNOTES for steps 1 to 2:\nN1\nNOTES for steps 4 to 4:\nN2",
            StoreCalls.retellInput(listOf("A.", "B.", "C.", "D."), listOf("N1", "N1", "", "N2")))
        val rules = StoreCalls.retellInstructions(4, "Rules.", "ru", notes = true)
        assertTrue(rules, "never text to read aloud" in rules && "not as the only right way" in rules && rules.endsWith("at most 400 characters.\nRules."))
    }
}
