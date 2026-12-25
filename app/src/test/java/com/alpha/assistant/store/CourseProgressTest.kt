package com.alpha.assistant.store

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The progress of the courses of the store: lessons done, the place of an interrupted lesson, and the told points, kept over a restart. */
class CourseProgressTest {
    private val dir: File = Files.createTempDirectory("courses").toFile()
    private fun progress() = CourseProgress(dir)

    private fun course(vararg lessons: List<String>) = StoreCourse("t@5", "t", "Тема", "ru",
        lessons.mapIndexed { index, subjects -> StoreCourse.Lesson(index + 1, "Урок ${index + 1}", subjects, emptyList()) })
    private val course = course(listOf("a", "b"), listOf("c"), listOf("d"))

    @Test fun aNewCourseStartsAtItsFirstLesson() {
        assertEquals(1, progress().lesson(course).n)
        assertNull(progress().of("t@5").place)
    }

    @Test fun anInterruptedLessonIsKeptWithItsSubjectAndStep() {
        progress().shown("t@5", CourseProgress.Place(1, "b", "s2"), "a/s1")
        progress().shown("t@5", CourseProgress.Place(1, "b", "s3"), "b/s2")
        val state = progress().of("t@5")
        assertEquals(CourseProgress.Place(1, "b", "s3"), state.place)
        assertEquals(setOf("a/s1", "b/s2"), state.told)
        assertEquals(1, progress().lesson(course).n)
        // Each course has its own progress.
        assertNull(progress().of("t@8").place)
    }

    @Test fun aDoneLessonGivesTheNextOneAndNoPlace() {
        progress().shown("t@5", CourseProgress.Place(1, "b", "s3"), null)
        progress().finish("t@5", course.lessons[0], "b/s3")
        assertNull(progress().of("t@5").place)
        assertEquals(listOf(CourseProgress.Done(1, listOf("a", "b"))), progress().of("t@5").done)
        assertEquals(setOf("b/s3"), progress().of("t@5").told)
        assertEquals(2, progress().lesson(course).n)
    }

    /** The store makes the course again when its pages change: a lesson is done by its subjects, and a place is found by its subject. */
    @Test fun aCourseWithNewLessonsKeepsItsProgress() {
        progress().finish("t@5", course.lessons[0], null)
        assertEquals(1, progress().lesson(course(listOf("n"), listOf("a"), listOf("b", "c"))).n)
        assertEquals(3, progress().lesson(course(listOf("b"), listOf("a"), listOf("n"))).n)
        progress().shown("t@5", CourseProgress.Place(2, "c", "s1"), null)
        assertEquals(1, progress().lesson(course(listOf("c"), listOf("n"))).n)
        // The subject of the place left the course: the first lesson that is not done starts.
        assertEquals(1, progress().lesson(course(listOf("n"), listOf("d"))).n)
    }

    @Test fun aFinishedCourseStartsAgain() {
        course.lessons.forEach { progress().finish("t@5", it, null) }
        assertNull(progress().undone(course))
        assertEquals(1, progress().lesson(course).n)
        progress().finish("t@5", course.lessons[0], null)
        assertEquals(3, progress().of("t@5").done.size)
    }

    @Test fun aSubjectThatWasToldNowIsNotOfferedAgain() {
        assertEquals(3, progress().undone(course(listOf("a"), listOf("a2", "a"), listOf("c")), setOf("a", "a2"))?.n)
    }

    @Test fun aBrokenFileReadsAsNoProgress() {
        File(dir, "courses.json").writeText("{broken")
        assertEquals(CourseProgress.State(), progress().of("t@5"))
        progress().finish("t@5", course.lessons[0], null)
        assertEquals(1, progress().of("t@5").done.size)
    }
}
