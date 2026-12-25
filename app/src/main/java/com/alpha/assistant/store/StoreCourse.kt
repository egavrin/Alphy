package com.alpha.assistant.store

import com.alpha.assistant.store.StorePack.Companion.list
import com.alpha.assistant.store.StorePack.Companion.string
import com.alpha.assistant.store.StorePack.Companion.text
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.int

/**
 * The answer of `POST /api/course` of the Content Store: the lessons of one theme for one age, in their order. [id] is stable for the same
 * topic and age, so the progress of the phone has it as its key ([CourseProgress]).
 */
internal data class StoreCourse(val id: String, val topic: String, val title: String, val lang: String, val lessons: List<Lesson>) {
    /** Lesson [n] tells its [subjects] in their order, and [must] are the points that it has to tell. */
    data class Lesson(val n: Int, val title: String, val subjects: List<String>, val must: List<Must>)
    data class Must(val subject: String, val step: String, val idea: String)

    fun lesson(n: Int) = lessons.find { it.n == n }
    fun after(n: Int) = lessons.find { it.n > n }

    companion object {
        /**
         * The course of [text], or null when the store has none for the theme. Throws for text of another form. The check keeps a subject only in
         * its first lesson, a lesson with a subject and a number after the lesson before it, and a point of a subject of its lesson.
         */
        fun parse(text: String): StoreCourse? {
            val root = Json.parseToJsonElement(text) as JsonObject
            val lessons = root.list("lessons").map { (it as JsonObject).let { one ->
                Lesson((one["n"] as JsonPrimitive).let { n -> if (n.isString) error("n") else n.int }, one.text("title"),
                    one.list("subjects").map { subject -> (subject as JsonPrimitive).string() },
                    one.list("must").map { must -> (must as JsonObject).let { Must(it.text("subject"), it.text("step"), it.text("idea")) } })
            } }
            val course = root["course"] as? JsonObject ?: return null
            val seen = HashSet<String>()
            var last = 0
            val kept = lessons.mapNotNull { lesson ->
                if (lesson.n <= last) return@mapNotNull null
                val subjects = lesson.subjects.filter(seen::add).ifEmpty { return@mapNotNull null }
                last = lesson.n
                lesson.copy(subjects = subjects, must = lesson.must.filter { it.subject in subjects })
            }
            return StoreCourse(course.text("id"), course.text("topic"), course.text("title"), course.text("lang"), kept).takeIf { kept.isNotEmpty() }
        }
    }
}
