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

    private val notes = """{"summary":[[{"text":"An arch pushes\nits stones together.","cards":["c1"]},{"text":"So it stands.","cards":["c1"]}],[{"text":"Old arches still stand.","cards":["c2"]}]],
        "goal_by_age":{"3-4":{"text":"Goal 3-4.","cards":[]},"4-5":{"text":"Goal 4-5.","cards":[]},"5-7":{"text":"Goal\n5-7.","cards":[]},"later":{"text":"Goal later.","cards":[]}},
        "mistakes":[{"mistake":"Glue holds the stones.","do":"Show the push.","cards":["c1"]},
          {"mistake":"Rinses.","do":"Spit only.","contested":"One source says rinse, one says do not.","cards":[]}],
        "telling":{"note":"The stories are own writing.",
          "4-6":{"idea":"Idea 4-6.","comparison_or_story":"Story 4-6.","game":"Game 4-6.","song_idea":"Song 4-6.","questions":["Q1?","Q2?"],"hook":"Hook 4-6.","show":"Show\n4-6.",
            "if_stuck":"Help 4-6.","order":["First.","Then."],"check":[{"ask":"Which stone?","expect":"The top one."},{"ask":"Why?","expect":"It pushes."}],"minutes":7.5,"cards":[]},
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
        assertEquals(StorePack.Telling("Idea 4-6.", "Story 4-6.", "Game 4-6.", "Song 4-6.", listOf("Q1?", "Q2?"), "Hook 4-6.", "Show\n4-6.", "Help 4-6.",
            listOf("First.", "Then."), listOf(StorePack.Check("Which stone?", "The top one."), StorePack.Check("Why?", "It pushes.")), 7.5), teaching.telling["4-6"])
        // A band with none of the later parts keeps the others.
        assertEquals(StorePack.Telling("Idea 7-10.", "Story 7-10.", "Game 7-10.", "Song 7-10.", listOf("Q3?"), null, null, null, emptyList(), emptyList(), null), teaching.telling["7-10"])
        assertEquals(listOf("An arch pushes\nits stones together. So it stands.", "Old arches still stand."), teaching.summary)
        assertEquals(listOf("Adult one.", "Adult two."), teaching.adult)
    }

    @Test fun eachPartIsOptional() {
        val teaching = checkNotNull(pack("""{"mistakes":[{"mistake":"M.","do":"D.","cards":[]}]}""").teaching)
        assertEquals("Typical mistake: M. Do: D.", StoreCalls.notes(teaching, 4..6))
        assertEquals("", StoreCalls.notes(checkNotNull(pack("""{"adult_note":[{"text":"A.","cards":[]}]}""").teaching), 4..6))
    }

    /** Notes of another form give no notes, and the subject keeps its steps. */
    @Test fun badNotesNeverFailThePack() = listOf(""""text"""", "[]", """{"mistakes":"none"}""", """{"goal_by_age":{"4-6":"text"}}""",
        """{"telling":{"4-6":{"questions":[1]}}}""", """{"adult_note":[{"cards":[]}]}""",
        """{"summary":"text"}""", """{"summary":[{"text":"no paragraph"}]}""", """{"telling":{"4-6":{"hook":["text"]}}}""", """{"telling":{"4-6":{"show":["text"]}}}""",
        """{"telling":{"4-6":{"if_stuck":1}}}""", """{"telling":{"4-6":{"order":"text"}}}""", """{"telling":{"4-6":{"check":[{"ask":"no expect"}]}}}""",
        """{"telling":{"4-6":{"minutes":"long"}}}""").forEach { bad ->
        val subject = pack(bad)
        assertNull(bad, subject.teaching)
        assertEquals(bad, 1, subject.steps.size)
    }

    @Test fun aChildGetsTheGoalAndTheTellingOfItsAgesAndTheMistakes() {
        val teaching = checkNotNull(pack(notes).teaching)
        // No goal band is 4-6, so each band with one of the ages comes, and a key that is no band does not. A text is one line.
        assertEquals("""
            Summary: An arch pushes its stones together. So it stands. Old arches still stand.
            Goal at age 3-4: Goal 3-4.
            Goal at age 4-5: Goal 4-5.
            Goal at age 5-7: Goal 5-7.
            Idea for age 4-6: Idea 4-6.
            Hook: Hook 4-6.
            Order of the telling: First. | Then.
            Comparison or story: Story 4-6.
            What to show: Show 4-6.
            Game: Game 4-6.
            Questions: Q1? | Q2?
            If the learner is stuck: Help 4-6.
            Check task: Which stone? Expect: The top one. | Why? Expect: It pushes.
            Song idea: Song 4-6.
            About these ways to tell: The stories are own writing.
            Typical mistake: Glue holds the stones. Do: Show the push.
            Typical mistake: Rinses. Do: Spit only. Sources disagree: One source says rinse, one says do not.
        """.trimIndent(), StoreCalls.notes(teaching, 4..6))
        val older = StoreCalls.notes(teaching, 7..10)
        assertTrue(older, "\nGoal at age 5-7: Goal 5-7.\nIdea for age 7-10: Idea 7-10.\nComparison or story: Story 7-10.\n" in older)
        assertFalse(older, "4-6" in older || "Adult" in older)
    }

    @Test fun aTeenAndAnAdultGetTheSummaryTheMistakesAndTheAdultNotes() {
        assertEquals("""
            Summary: An arch pushes its stones together. So it stands. Old arches still stand.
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
        assertTrue(rules, "never text to read aloud" in rules && "not as the only right way" in rules && "The summary" in rules && "A check task" in rules && rules.endsWith("at most 400 characters.\nRules."))
    }
}
