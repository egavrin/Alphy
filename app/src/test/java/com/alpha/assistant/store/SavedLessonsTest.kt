package com.alpha.assistant.store

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The made lessons of the phone, kept over a restart of the app. */
class SavedLessonsTest {
    private val dir: File = Files.createTempDirectory("lessons").toFile()
    private val plan = checkNotNull(LessonPlan.parse(LessonFixtures.lesson))
    private fun saved(id: String, at: Long) = SavedLessons.Lesson(id, at, "Сделай урок про ласточек", "ru", listOf("a", "b"), plan)

    @Test fun aLessonComesBackAfterARestart() {
        SavedLessons(dir).add(saved("a", 1))
        SavedLessons(dir).add(saved("b", 2))
        assertEquals(listOf("b", "a"), SavedLessons(dir).all().map { it.id })
        assertEquals(saved("a", 1), SavedLessons(dir).all().find { it.id == "a" })
        assertNull(SavedLessons(dir).all().find { it.id == "c" })
    }

    @Test fun theOldestLessonLeavesAtTheLimit() {
        val lessons = SavedLessons(dir)
        repeat(SavedLessons.MAX + 1) { lessons.add(saved("n$it", it.toLong())) }
        assertEquals(SavedLessons.MAX, lessons.all().size)
        assertNull(lessons.all().find { it.id == "n0" })
    }

    @Test fun aFileOfAnotherFormGivesNoLesson() {
        File(dir, "lessons.json").writeText("""[{"id":1}]""")
        assertEquals(emptyList<SavedLessons.Lesson>(), SavedLessons(dir).all())
    }
}
