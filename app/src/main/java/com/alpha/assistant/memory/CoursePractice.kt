package com.alpha.assistant.memory

import com.alpha.assistant.courses.CourseAnswer
import com.alpha.assistant.courses.CourseAnswerAttempt
import com.alpha.assistant.courses.CourseSlideContent
import com.alpha.assistant.courses.CourseSlideKind
import com.alpha.assistant.courses.CourseSnapshot
import com.alpha.assistant.courses.CourseStep
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.courses.checkSavedSlide
import com.alpha.assistant.courses.steps
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

internal data class CourseRef(val id: String, val outlineRevision: Long) {
    override fun toString() = "CourseRef"
}

/** Reads one saved course of the same owner. Every failure is closed and carries no course text. */
internal object CoursePractice {
    private class Practice(val slideId: String, val mistakes: Int, val hash: String, val content: JSONObject)

    fun current(store: MemoryStore, state: JSONObject) = source(store, state) != null

    /** Validate the original slide and attempts here. Only the job selects and builds practice. */
    fun source(store: MemoryStore, state: JSONObject): String? = withCourse(store, state) { courses, course ->
        if (state.has("hash")) {
            if (!course.progress.isComplete || course.revision != state.getLong("courseRevision")) return@withCourse null
            val id = state.getString("slideId")
            val content = courses.slide(course.id, id)?.content ?: return@withCourse null
            val attempts = courses.recentChoices(course.id).filter { it.slideId == id }
            if (fingerprint(course, id, content, attempts) != state.getString("hash")) return@withCourse null
        }
        course.setup.topic
    }

    fun finished(store: MemoryStore, state: JSONObject): Boolean =
        withCourse(store, state) { _, course -> course.progress.isComplete } == true

    fun prepare(store: MemoryStore, state: JSONObject): Boolean {
        val (revision, practice) = withCourse(store, state) { courses, course ->
            if (!course.progress.isComplete) null else select(courses, course)?.let { course.revision to it }
        } ?: return false
        state.put("courseRevision", revision).put("slideId", practice.slideId).put("mistakes", practice.mistakes)
            .put("hash", practice.hash).put("practice", practice.content)
        return true
    }

    fun read(state: JSONObject): GoalLessonPlan? = try {
        val saved = state.getJSONObject("practice")
        val choices = saved.getJSONArray("choices")
        val step = GoalLessonStep(saved.getString("text"), saved.getString("question"),
            List(choices.length()) { choices.getString(it) }, saved.getString("answer"), saved.getString("hint"),
            saved.getString("explanation"), saved.getString("source"))
        GoalLessonPlan(saved.getString("subject"), saved.getString("language"), state.getString("hash"),
            saved.getString("title"), listOf(step))
    } catch (_: JSONException) {
        null
    }

    private fun <T : Any> withCourse(store: MemoryStore, state: JSONObject,
        block: (CourseStore, CourseSnapshot) -> T?): T? = try {
        val name = store.name.takeIf { it.endsWith("-memory.db") }?.removeSuffix("-memory.db")?.plus("-courses.db")
        if (name == null || !store.app.getDatabasePath(name).isFile) null
        else CourseStore(store.app, name).use { courses ->
            val course = courses.course(state.getString("courseId"))
            if (course == null || course.outlineRevision != state.getLong("outlineRevision")) null
            else block(courses, course).takeIf { courses.course(course.id) == course }
        }
    } catch (_: Exception) {
        null
    }

    /** Most verified errors first. Ties keep the most recently answered slide. */
    private fun select(courses: CourseStore, course: CourseSnapshot): Practice? {
        val questions = course.outline.steps().filter { it.slide.kind == CourseSlideKind.CHOICE }.associateBy { it.slide.id }
        var best: Practice? = null
        for ((slideId, attempts) in courses.recentChoices(course.id).groupBy { it.slideId }) {
            val step = questions[slideId] ?: continue
            val found = try { candidate(courses, course, step, attempts) } catch (_: Exception) { null } ?: continue
            if (best == null || found.mistakes > best.mistakes) best = found
        }
        return best
    }

    private fun candidate(courses: CourseStore, course: CourseSnapshot, step: CourseStep,
        attempts: List<CourseAnswerAttempt>): Practice? {
        val content = courses.slide(course.id, step.slide.id)?.content ?: return null
        val exercise = checkSavedSlide(step, content).exercise ?: return null
        val prompt = exercise.prompt
        if (prompt.kind != CourseSlideKind.CHOICE || attempts.none { it.correct && exercise.grade(it.answer) }) return null
        val choices = prompt.options.map { it.label }
        val answer = prompt.options.singleOrNull { exercise.grade(CourseAnswer.Choice(it.id)) }?.label ?: return null
        if (choices.count { it == answer } != 1) return null
        val feedback = prompt.correctFeedback?.ifBlank { null }
        val wrong = prompt.wrongHint?.ifBlank { null }
        val saved = JSONObject()
            .put("subject", course.setup.topic)
            .put("title", step.lessonTitle)
            .put("text", course.setup.goal.ifBlank { step.lessonTitle })
            .put("question", prompt.question)
            .put("choices", JSONArray(choices))
            .put("answer", answer)
            .put("hint", wrong ?: step.lessonTitle)
            .put("explanation", feedback ?: wrong ?: answer)
            .put("source", "${course.setup.topic} · ${step.lessonTitle}")
        val hash = fingerprint(course, step.slide.id, content, attempts)
        saved.put("language", if (Locale.getDefault().language == "en") "en" else "ru")
        return Practice(step.slide.id, attempts.count { !it.correct && !exercise.grade(it.answer) }, hash, saved)
    }

    private fun fingerprint(course: CourseSnapshot, id: String, content: CourseSlideContent,
        attempts: List<CourseAnswerAttempt>): String {
        val evidence = JSONArray(listOf(course.id, course.outlineRevision, course.setup.topic, course.setup.goal,
            id, content.definitionJson, content.uiJson, content.stateJson))
        for (answer in attempts) evidence.put(JSONArray(listOf(answer.sequence,
            (answer.answer as CourseAnswer.Choice).optionId, answer.correct)))
        return MessageDigest.getInstance("SHA-256").digest(evidence.toString().toByteArray())
            .joinToString("") { "%02x".format(it) }
    }
}
