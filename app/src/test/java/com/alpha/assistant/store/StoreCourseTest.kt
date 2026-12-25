package com.alpha.assistant.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

/** The answer of `POST /api/course`: the parse of the contract and the check of its lessons. The ids are invented. */
class StoreCourseTest {
    private fun lesson(n: Int, subjects: String, must: String = "") =
        """{"n":$n,"title":"Урок $n","subjects":[$subjects],"seconds":130,"must":[$must]}"""

    private fun course(vararg lessons: String) = """{"course":{"id":"eng.bridges@5","topic":"eng.bridges","title":"Мосты","lang":"ru","age":5,"seconds":260},
        "lessons":[${lessons.joinToString(",")}]}"""

    @Test fun theContractParses() {
        val parsed = checkNotNull(StoreCourse.parse(course(lesson(1, "\"a\",\"b\"", """{"subject":"a","step":"s1","idea":"One"}"""), lesson(2, "\"c\""))))
        assertEquals(listOf("eng.bridges@5", "Мосты", "ru"), listOf(parsed.id, parsed.title, parsed.lang))
        assertEquals(StoreCourse.Lesson(1, "Урок 1", listOf("a", "b"), listOf(StoreCourse.Must("a", "s1", "One"))), parsed.lessons[0])
        assertEquals(2, parsed.after(1)?.n)
        assertNull(parsed.after(2))
    }

    @Test fun noFittingTopicIsNoCourse() {
        assertNull(StoreCourse.parse("""{"course":null,"lessons":[]}"""))
        assertNull(StoreCourse.parse(course()))
    }

    @Test fun anotherFormThrows() {
        assertThrows(Exception::class.java) { StoreCourse.parse("not json") }
        assertThrows(Exception::class.java) { StoreCourse.parse("""{"course":{"id":"x@5"},"lessons":[]}""") }
        assertThrows(Exception::class.java) { StoreCourse.parse(course("""{"n":"1","title":"","subjects":[],"must":[]}""")) }
    }

    /** A subject stays in its first lesson, a lesson with no subject or with a number out of order goes, and a point of a strange subject goes. */
    @Test fun theCheckDropsWhatBreaksTheContract() {
        val parsed = checkNotNull(StoreCourse.parse(course(lesson(1, "\"a\"", """{"subject":"z","step":"s1","idea":"Strange"}"""),
            lesson(2, "\"a\",\"b\""), lesson(3, "\"b\""), lesson(3, "\"c\""), lesson(2, "\"d\""), lesson(5, "\"e\""))))
        assertEquals(listOf(1 to listOf("a"), 2 to listOf("b"), 3 to listOf("c"), 5 to listOf("e")), parsed.lessons.map { it.n to it.subjects })
        assertEquals(emptyList<StoreCourse.Must>(), parsed.lessons[0].must)
        assertEquals(5, parsed.after(3)?.n)
    }
}
