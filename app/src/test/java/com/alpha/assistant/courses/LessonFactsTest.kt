package com.alpha.assistant.courses

import org.junit.Assert.assertEquals
import org.junit.Test

class LessonFactsTest {
    /** The notes of a subject come once in the facts of a lesson. Each other line stays, also when it comes again. */
    @Test fun theNotesOfASubjectComeOnceInALesson() {
        val bridge = "${CourseMaterial.TELLING_LABEL} Summary: A bridge stands."
        val rope = "${CourseMaterial.TELLING_LABEL} Summary: A rope pulls."
        assertEquals("Lesson step: One.\n$bridge\nCard: a\nQuote: q\nLesson step: Two.\nCard: b\nQuote: q\nLesson step: Three.\n$rope",
            CourseMaterial.facts(listOf("Lesson step: One.\n$bridge\nCard: a\nQuote: q", "Lesson step: Two.\n$bridge\nCard: b\nQuote: q", "Lesson step: Three.\n$rope", "Lesson step: Three.\n$rope")))
    }
}
