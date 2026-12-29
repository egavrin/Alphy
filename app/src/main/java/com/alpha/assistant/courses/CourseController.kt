package com.alpha.assistant.courses

import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.data.Source
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.tools.ToolGenerationService
import com.alpha.assistant.tools.agent.TouchCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/** Course operations never register slides as mini-apps. */
internal class CourseController(
    private val store: CourseStore,
    private val generation: CourseGeneration,
    private val material: CourseMaterial? = null,
    private val writer: LessonWriter? = null,
    private val sounds: SlideSounds? = null,
) {
    constructor(store: CourseStore, tools: ToolGenerationService, material: CourseMaterial? = null, ages: () -> IntRange? = { null }) :
        this(store, CourseGeneration(tools, ages), material)

    private val interactions = Mutex()

    fun sceneHost(page: CoursePage.Slide) = generation.sceneHost(store, page)

    fun exercise(courseId: String, expectedRevision: Long, slideId: String): CourseExercisePrompt? {
        val (_, step) = reached(courseId, expectedRevision, slideId)
        val slide = generated(courseId, slideId)
        return CourseExercise.read(parseCourseSpec(slide.content, step.slide.kind), step.slide.kind)?.prompt
    }

    /** Reopening an existing slide returns the saved revision without a provider request. */
    suspend fun generate(
        courseId: String,
        expectedRevision: Long,
        slideId: String,
        key: String,
        session: CloudSession,
        trustedSearchResults: List<Source> = emptyList(),
    ): CourseSnapshot {
        val (course, step) = reached(courseId, expectedRevision, slideId)
        val saved = store.slide(courseId, slideId)
        val loads = saved != null && runCatching { checkSavedSlide(step, saved.content) }.isSuccess
        if (loads) return reached(courseId, expectedRevision, slideId).first
        // The slides of a store course are made whole, by its preparation.
        if (step.slide.sources.isNotEmpty()) courseFailure(CourseWorkflowError.UNAVAILABLE)
        checkActive(session)
        val input = generation.input(store, course, course.progress.completedSlides, trustedSearchResults)
        checkActive(session)
        val operation = store.beginGeneration(courseId, expectedRevision, slideId, replace = saved != null)
        val content = try {
            generation.generate(key, input, session, artifactId(courseId, step.slide.id), step.slide.kind).also {
                checkActive(session)
            }
        } catch (cancel: CancellationException) {
            failIfCurrent(operation, CourseGenerationFailure.INTERRUPTED)
            throw cancel
        } catch (failure: CourseWorkflowException) {
            val reason = if (failure.reason == CourseWorkflowError.UNAVAILABLE) CourseGenerationFailure.UNAVAILABLE
                else CourseGenerationFailure.INVALID_OUTPUT
            failIfCurrent(operation, reason)
            throw failure
        }
        return store.commitGeneration(operation, content).also { sounds?.make(courseId, step, content) }
    }

    suspend fun prepareNext(request: CourseNextRequest, key: String, session: CloudSession): CourseSlideContent {
        val course = store.courseFor(request)
        val target = course.nextTarget(request.visibleSlideId, prepare = true) ?: reject(CourseRejection.SLIDE_NOT_REACHED)
        checkActive(session)
        val step = target.step
        if (step.slide.sources.isNotEmpty()) courseFailure(CourseWorkflowError.UNAVAILABLE)
        val input = generation.input(store, course, target.index, emptyList())
        store.courseFor(request)
        return generation.generate(key, input, session, artifactId(course.id, step.slide.id), step.slide.kind).also {
            checkActive(session)
            store.courseFor(request)
            sounds?.make(course.id, step, it)
        }
    }

    /**
     * The text of the lesson [lessonId], written whole before its pictures. [scene] is the one that the lesson before fixed, or empty. A slide that is
     * done keeps its narration, and the writer goes on from it. [written] are the texts of lessons that are written and have no slides yet.
     */
    suspend fun script(course: CourseSnapshot, lessonId: String, scene: String, written: Map<String, LessonScript>, key: String, session: CloudSession): Pair<LessonScript, JSONArray> =
        checkNotNull(writer).write(task(course, lessonId, scene, written), key, session)

    /** The text of the lesson [lessonId] with the slides of [faults] told again, and what the program finds wrong there now. */
    suspend fun repair(course: CourseSnapshot, lessonId: String, scene: String, written: Map<String, LessonScript>, faults: List<String>, key: String, session: CloudSession): Pair<LessonScript, List<String>> =
        checkNotNull(writer).repair(task(course, lessonId, scene, written), written.getValue(lessonId), faults, key, session)

    /** [script] with the place of its pictures. [before] is the place of the lesson before. */
    suspend fun sheeted(script: LessonScript, before: JSONObject?, key: String, session: CloudSession) = LessonScript(script.scene, script.slides, checkNotNull(writer).sheet(script, before, generation.now, key, session))

    private suspend fun task(course: CourseSnapshot, lessonId: String, scene: String, written: Map<String, LessonScript>): LessonTask {
        val steps = course.outline.steps()
        val lessons = course.outline.lessons
        val at = lessons.indexOfFirst { it.id == lessonId }
        val slides = lessons[at].slides
        val language = StoreCalls.scriptLanguage("${course.setup.topic} ${course.setup.goal}")
        val narrations = steps.associate { it.slide.id to narration(course.id, it.slide) }
        fun told(slide: CourseSlidePlan) = narrations[slide.id]?.let { listOfNotNull(it.text, it.after, it.correct).joinToString(" ") }
        val before = lessons.take(at).flatMap { lesson -> lesson.slides.mapIndexedNotNull { index, slide -> told(slide) ?: written[lesson.id]?.slides?.get(index)?.narration?.let { listOfNotNull(it.text, it.after, it.correct).joinToString(" ") } } }
        val facts = slides.flatMap { slide -> if (slide.own) listOf("${CourseMaterial.OWN_LABEL} ${slide.goal}") else sources(course, slide).map { it.summary } }.distinct().joinToString("\n")
        val pictures = slides.map { slide -> slide.visual?.views.orEmpty().takeIf { slide.visual?.route == CourseVisualRoute.STORE }?.singleOrNull()?.line }
        val context = JSONObject().put("request", course.setup.goal).put("course", JSONArray(lessons.map { JSONObject().put("title", it.title).put("summary", it.summary) }))
            .put("lesson", at + 1).put("title", lessons[at].title)
            .put("before", JSONObject().put("told", JSONArray(before.takeLast(BEFORE))).put("scene", scene))
            .put("plan", JSONArray(slides.mapIndexed { index, slide ->
                JSONObject().put("slide", index + 1).put("kind", slide.kind.name).put("goal", slide.goal).put("idea for the picture", slide.visual?.drawing)
                    .put("ready", pictures[index]).put("already told", told(slide))
            })).put("later", JSONArray(lessons.drop(at + 1).flatMap { it.slides }.filter { it.kind.requiresAnswer }.map { JSONObject().put("question", it.goal).put("answers", it.visual?.drawing) }))
            .put("facts", facts)
        val said = lessons.take(at).flatMap { it.slides }.mapNotNullTo(HashSet()) { slide -> store.slide(course.id, slide.id)?.let { LessonWriter.letters(words(it.content)) } }
        for (lesson in lessons.take(at)) written[lesson.id]?.slides?.mapTo(said) { LessonWriter.letters(it.words) }
        return LessonTask(context, slides.map { it.kind }, slides.indices.map { slides[it].kind.allowsScene && pictures[it] == null }, said, language)
    }

    /** The slide at [index] of a store course: its words are in [script], and its picture is painted when the store has none. */
    suspend fun prepare(course: CourseSnapshot, index: Int, script: LessonScript, key: String, session: CloudSession, again: CourseGeneration.Again? = null): CourseSlideContent {
        val steps = course.outline.steps()
        val slide = steps[index].slide
        val first = steps.indexOfFirst { it.lessonId == steps[index].lessonId }
        // The pictures just before, and the first one of the course: the place, the people, and the things come from them.
        val painted = steps.take(index).filter { it.slide.kind.allowsScene }.mapNotNull { step -> store.slide(course.id, step.slide.id)?.let { parseCourseSpec(it.content, step.slide.kind) } }.filter { it.surfaces.isNotEmpty() }
        val earlier = (painted.take(1) + painted.takeLast(EARLIER)).distinctBy { it.json }.map { earlierSource(LessonSheet.into(JSONObject(it.json).getString("source"), JSONObject())) }
        val picture = slide.visual?.let { material?.picture(it) } ?: CoursePicture(CourseVisual.DRAWN)
        checkActive(session)
        val sheet = script.sheet ?: LessonSheet.OPEN
        val at = script.slides.take(index - first).count { it.picture.isNotEmpty() }
        return generation.paint(key, CourseGeneration.Easel(script.slides[index - first], script.scene, LessonSheet.forPainter(sheet, at), LessonSheet.state(sheet, at), index + 1, picture, earlier, again),
            session, artifactId(course.id, slide.id), slide.kind, sources(course, slide).map { CourseSourceReference(it.title, it.url) })
    }

    /** What the host finds when it does what the learner does on the slide [index]. */
    suspend fun touch(course: CourseSnapshot, index: Int, content: CourseSlideContent): TouchCheck.Result {
        val steps = course.outline.steps()
        // The player keeps the last picture of the lesson behind a slide that has none.
        val behind = steps.take(index).lastOrNull { it.lessonId == steps[index].lessonId && it.slide.kind.allowsScene }
            ?.let { step -> store.slide(course.id, step.slide.id)?.let { parseCourseSpec(it.content, step.slide.kind) } }?.takeIf { it.surfaces.isNotEmpty() }
        return generation.touch(content, steps[index].slide.kind, behind)
    }

    suspend fun touchFaults(script: SlideScript, image: String, key: String, session: CloudSession) = generation.touchFaults(script, image, key, session)

    private fun narration(courseId: String, slide: CourseSlidePlan): CourseNarration? =
        store.slide(courseId, slide.id)?.let { runCatching { CourseNarration.read(parseCourseSpec(it.content, slide.kind), slide.kind) }.getOrNull() }

    private fun words(content: CourseSlideContent) = StageParts(JSONObject(content.uiJson), JSONObject(content.stateJson)).words

    /** The store material of a slide. A slide that names its steps is never made without them. */
    private suspend fun sources(course: CourseSnapshot, slide: CourseSlidePlan): List<Source> =
        material?.sources(course.setup, slide) ?: courseFailure(CourseWorkflowError.UNAVAILABLE)

    /** The player supplies an answer and a request ID. The saved definition supplies the grade. */
    suspend fun submitAnswer(
        courseId: String, expectedRevision: Long, slideId: String, operationId: String, answer: CourseAnswer,
    ): CourseSnapshot = interactions.withLock {
        val (_, step) = reached(courseId, expectedRevision, slideId)
        if (store.answerAttempts(courseId).any { it.operationId == operationId }) reject(CourseRejection.DUPLICATE_ANSWER)
        if (step.slide.kind != answer.kind) reject(CourseRejection.ANSWER_TYPE_MISMATCH)
        validateCourseOutput(CourseWorkflowError.INVALID_ANSWER) { courseText(operationId, 128, "Answer operation ID") }

        val submitted = if (answer is CourseAnswer.Order) answer.copy(optionIds = answer.optionIds.toList()) else answer
        val slide = generated(courseId, slideId)
        val spec = parseCourseSpec(slide.content)
        val exercise = checkNotNull(CourseExercise.read(spec, step.slide.kind))
        val correct = exercise.grade(submitted)
        val (ui, state) = checkedCourseUi(spec, slide.content.uiJson, slide.content.stateJson, exercise)
        currentCoroutineContext().ensureActive()
        store.commitAnswer(courseId, CourseAnswerSubmission(
            operationId = operationId,
            expectedRevision = expectedRevision,
            slideId = slideId,
            answer = submitted,
            correct = correct,
            resultingStateJson = slide.content.stateJson,
            resultingUiJson = null,
        ))
    }

    fun advance(courseId: String, expectedRevision: Long, slideId: String): CourseSnapshot {
        val (_, step) = reached(courseId, expectedRevision, slideId)
        if (step.slide.kind.requiresAnswer) reject(CourseRejection.ANSWER_REQUIRED)
        val slide = generated(courseId, slideId)
        val spec = parseCourseSpec(slide.content, step.slide.kind)
        CourseExercise.read(spec, step.slide.kind)
        checkedCourseUi(spec, slide.content.uiJson, slide.content.stateJson, null, step.slide.kind)
        return store.advance(courseId, expectedRevision, slideId)
    }

    private fun reached(courseId: String, expectedRevision: Long, slideId: String): Pair<CourseSnapshot, CourseStep> {
        val course = store.courseAt(courseId, expectedRevision)
        if (course.progress.currentSlideId != slideId) reject(CourseRejection.SLIDE_NOT_REACHED)
        return course to course.outline.steps()[course.progress.completedSlides]
    }

    private fun generated(courseId: String, slideId: String): CourseSlide =
        store.slide(courseId, slideId) ?: reject(CourseRejection.SLIDE_NOT_GENERATED)

    private fun failIfCurrent(operation: CourseGenerationOperation, failure: CourseGenerationFailure) {
        try {
            store.failGeneration(operation, failure)
        } catch (stale: CourseStoreException) {
            if (stale.reason != CourseRejection.STALE_GENERATION) throw stale
        }
    }

    private suspend fun checkActive(session: CloudSession) {
        currentCoroutineContext().ensureActive()
        try {
            session.check()
        } catch (_: CloudFailure) {
            throw CancellationException(CourseGenerationFailure.INTERRUPTED.name)
        }
    }

    private fun reject(reason: CourseRejection): Nothing = throw CourseStoreException(reason)

    private fun artifactId(courseId: String, slideId: String): String =
        UUID.nameUUIDFromBytes("$courseId\n$slideId".toByteArray(Charsets.UTF_8)).toString()

    private companion object {
        /** The narrations of the lessons before that the writer of a lesson gets, the last ones. */
        const val BEFORE = 12
        /** The pictures before that a painter gets beside the first one: a thing of two pictures ago keeps its shape. */
        const val EARLIER = 4
    }
}
