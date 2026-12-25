package com.alpha.assistant.store

import java.io.File
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.put

/**
 * The progress of the courses of the Content Store in one file of the folder [dir] of [MyMap], by the id of the course. It never leaves the
 * phone. The store makes a course from its present pages, so a lesson is done by its subjects, and a place has the ids of its subject and step.
 */
internal class CourseProgress(dir: File) {
    /** The step where lesson [n] stopped. */
    data class Place(val n: Int, val subject: String, val step: String)
    data class Done(val n: Int, val subjects: List<String>)
    /** The lessons [done], the [place] of an interrupted lesson, and the required points that the voice [told], each as [point]. */
    data class State(val done: List<Done> = emptyList(), val place: Place? = null, val told: Set<String> = emptySet())

    private val file = File(dir, "courses.json")

    @Synchronized fun of(course: String): State = (readJson(file) as? JsonObject)?.get(course)?.let(::state) ?: State()

    /** The step of [place] shows now, and the voice told the point [told] before it. */
    fun shown(course: String, place: Place, told: String?) = change(course) { it.copy(place = place, told = it.told + setOfNotNull(told)) }

    /** The voice told [lesson] to its end, with [told] as its last point. */
    fun finish(course: String, lesson: StoreCourse.Lesson, told: String?) = change(course) { state ->
        State(state.done.filter { it.n != lesson.n } + Done(lesson.n, lesson.subjects), null, state.told + setOfNotNull(told))
    }

    /** The first lesson of [course] that is not done, or null. The subjects [now] count as told. */
    fun undone(course: StoreCourse, now: Set<String> = emptySet()): StoreCourse.Lesson? {
        val told = of(course.id).done.flatMapTo(HashSet(now)) { it.subjects }
        return course.lessons.find { !told.containsAll(it.subjects) }
    }

    /** The lesson that a request for [course] plays: the interrupted one, else the first that is not done, else the first of a done course. */
    fun lesson(course: StoreCourse): StoreCourse.Lesson = of(course.id).place?.let { place -> course.lessons.find { place.subject in it.subjects } }
        ?: undone(course) ?: course.lessons.first()

    @Synchronized private fun change(course: String, next: (State) -> State) {
        val all = readJson(file) as? JsonObject ?: JsonObject(emptyMap())
        writeJson(file, JsonObject(all + (course to json(next(of(course))))))
    }

    private fun json(state: State) = buildJsonObject {
        put("done", JsonArray(state.done.map { done -> buildJsonObject { put("n", done.n); put("subjects", strings(done.subjects)) } }))
        put("place", state.place?.let { buildJsonObject { put("n", it.n); put("subject", it.subject); put("step", it.step) } } ?: JsonNull)
        put("told", strings(state.told))
    }

    private fun state(value: JsonElement): State? = try {
        val root = value as JsonObject
        State(root.list("done").map { (it as JsonObject).let { done -> Done(done.int("n"), done.list("subjects").map { id -> (id as JsonPrimitive).content }) } },
            (root["place"] as? JsonObject)?.let { Place(it.int("n"), it.string("subject"), it.string("step")) },
            root.list("told").mapTo(LinkedHashSet()) { (it as JsonPrimitive).content })
    } catch (_: Exception) { null }

    private fun strings(values: Collection<String>) = JsonArray(values.map(::JsonPrimitive))
    private fun JsonObject.list(name: String) = getValue(name) as JsonArray
    private fun JsonObject.int(name: String) = (getValue(name) as JsonPrimitive).int
    private fun JsonObject.string(name: String) = (getValue(name) as JsonPrimitive).content

    companion object {
        /** The key of the required point of [step] of [subject]. */
        fun point(subject: String, step: String) = "$subject/$step"
    }
}
