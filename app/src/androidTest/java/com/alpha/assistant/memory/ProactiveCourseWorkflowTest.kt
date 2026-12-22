package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.courses.*
import com.alpha.assistant.store.MyMap
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only the existing course and its cached question are seeded. The real player grades all attempts. */
internal fun CourseStore.practiceFixture(topic: String, outlineOnly: Boolean = false): CourseSnapshot {
    val plan = CourseSlidePlan("divisible", CourseSlideKind.CHOICE, "Check a multiple of three")
    val initial = create(CourseSetup(topic, "Beginner", "Use multiplication"),
        CourseOutline(listOf(CourseLessonPlan("math", "Multiplication", listOf(plan)))))
    if (outlineOnly) return initial
    val question = """{"kind":"CHOICE","question":"Which number is a multiple of three?","options":[
        {"id":"ten","label":"Ten"},{"id":"twelve","label":"Twelve"},{"id":"fourteen","label":"Fourteen"}],
        "wrongHint":"Count in groups of three.","correctFeedback":"Four groups of three make twelve.","correct":"twelve"}"""
    val state = JSONObject().put(EXERCISE_FIELD, question)
    val ui = """{"type":"text","text":"Use equal groups to check your answer."}"""
    val definition = JSONObject("""{"formatVersion":3,"title":"Small groups","description":"",
        "capabilities":[],"ui":$ui,"source":"return {state:input.state};"}""")
        .put("stateSchema", JSONObject().put(EXERCISE_FIELD, "string")).put("initialState", state)
    return commitGeneration(beginGeneration(initial.id, initial.revision, plan.id),
        CourseSlideContent(definition.toString(), ui, state.toString()))
}

class ProactiveCourseWorkflowTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "practice-" + UUID.randomUUID()
    private val courses = "$prefix-courses.db"
    private val memory = "$prefix-memory.db"
    private val directory = File(app.filesDir, "$prefix-my-map")
    private val requests = AtomicInteger()
    private val goal = "Prepare local practice when I finish. CourseZ47291"

    private fun <T> open(block: MemoryStore.() -> T) = MemoryStore(app, memory).use(block)
    private fun player(store: CourseStore) = CoursePresentation(store, CourseController(store,
        CourseGeneration(generateTool = { _, _, _, _, _, _ ->
            requests.incrementAndGet()
            error("Unexpected provider call")
        })))

    @After fun close() {
        app.deleteDatabase(courses)
        app.deleteDatabase(memory)
        app.deleteSharedPreferences("private-settings-$memory")
        directory.deleteRecursively()
        assertEquals(0, requests.get())
    }

    private fun approve(course: CourseSnapshot) = open {
        setGoalsEnabled(true)
        val choice = CourseRef(course.id, course.outlineRevision)
        repeat(2) { saveGoal(goal, GoalCapability.COURSE, course = choice) }
        val view = goalViews().single()
        assertFalse(view.fact.cloudEligible || view.fact.reviewable)
        assertEquals(GoalCapability.COURSE, view.capability)
        assertEquals(SELF, view.fact.details.space)
        assertEquals(MemoryArea.LEARNING, view.fact.details.area)
        assertEquals(GoalStatus.PENDING, view.status)
        assertNull(view.artifact)
        assertNull(nextGoalDelay())
        view
    }

    private fun CoursePresentation.answer(courseId: String, option: String): CoursePage.Slide = runBlocking {
        val page = player(courseId) as CoursePage.Slide
        val update = submit(page, UUID.randomUUID().toString(), CourseAnswer.Choice(option))
        (update as CoursePlayerUpdate.Open).page as CoursePage.Slide
    }

    @Test fun durableAnswerBeforeFinishPreparesOnePracticeAndNoMapStar() {
        CourseStore(app, courses).use { store ->
            val linked = store.practiceFixture("Linked practice")
            val other = store.practiceFixture("Different course")
            val waiting = approve(linked)
            val player = player(store)
            player.answer(other.id, "twelve")
            repeat(2) {
                player.answer(linked.id, "ten")
                open {
                    prepareGoals()
                    assertEquals(waiting.token, goalViews().single().token)
                    assertNull(nextGoalDelay())
                }
            }
            val feedback = player.answer(linked.id, "twelve")
            assertEquals(true, feedback.feedback?.correct)
            assertTrue(feedback.course.progress.isComplete)
            val ready = open {
                prepareGoals()
                val view = goalViews().single()
                assertEquals(GoalStatus.READY, view.status)
                assertNotNull(view.artifact)
                val question = checkNotNull(view.lesson).steps.single()
                assertEquals("Which number is a multiple of three?", question.question)
                assertEquals(listOf("Ten", "Twelve", "Fourteen"), question.choices)
                assertEquals("Twelve", question.answer)
                assertTrue(question.source.contains("Linked practice"))
                view
            }
            assertTrue((player.next(feedback) as CoursePlayerUpdate.Open).page is CoursePage.Complete)
            open {
                prepareGoals()
                val same = goalViews().single()
                assertEquals(ready.token, same.token)
                changeGoal(same, GoalAction.ANSWER, "Ten")
                assertTrue(runCatching { changeGoal(same, GoalAction.NEXT) }.isFailure)
            }
            open {
                val retry = goalViews().single()
                assertFalse(retry.correct)
                assertEquals(ready.artifact, retry.artifact)
                assertEquals("Count in groups of three.", retry.feedback)
                changeGoal(retry, GoalAction.ANSWER, "Twelve")
                val right = goalViews().single()
                assertTrue(right.correct)
                changeGoal(right, GoalAction.NEXT)
                assertTrue(runCatching { changeGoal(right, GoalAction.NEXT) }.isFailure)
                prepareGoals()
                val completed = goalViews().single()
                assertEquals(GoalStatus.DONE, completed.status)
                assertNotNull(completed.completedAt)
                assertEquals(ready.artifact, completed.artifact)
                assertNull(nextGoalDelay())
            }
            assertEquals(listOf(false, false, true), store.answers(linked.id).map { it.correct })
        }
        assertTrue(MyMap(directory).stars().isEmpty())
    }

    @Test fun anOutlineAloneOrWrongOwnerCannotProvideAReadyExercise() {
        CourseStore(app, courses).use { store ->
            val outline = store.practiceFixture("Outline only", outlineOnly = true)
            approve(outline)
            open {
                repeat(2) { prepareGoals() }
                val current = goalViews().single()
                assertNull(current.lesson)
                assertNull(current.artifact)
                assertNull(nextGoalDelay())
                assertNotEquals(GoalStatus.READY, current.status)
                allowPersonalActions(false)
                assertTrue(goalViews().isEmpty())
                assertTrue(runCatching { saveGoal(goal, GoalCapability.COURSE,
                    course = CourseRef(outline.id, outline.outlineRevision)) }.isFailure)
            }
            val other = "unlinked-$prefix-memory.db"
            try {
                MemoryStore(app, other).use { isolated ->
                    isolated.setGoalsEnabled(true)
                    assertTrue(runCatching { isolated.saveGoal(goal, GoalCapability.COURSE,
                        course = CourseRef(outline.id, outline.outlineRevision)) }.isFailure)
                    assertTrue(isolated.goalViews().isEmpty())
                }
            } finally {
                app.deleteDatabase(other)
                app.deleteDatabase("unlinked-$prefix-courses.db")
                app.deleteSharedPreferences("private-settings-$other")
            }
        }
    }

    @Test fun pausingBeforeTheAnswerAndChangingTheOutlineBothWithdrawAuthority() {
        CourseStore(app, courses).use { store ->
            val linked = store.practiceFixture("Revised course")
            val waiting = approve(linked)
            open { changeGoal(waiting, GoalAction.PAUSE) }
            val correct = player(store).answer(linked.id, "twelve")
            open {
                prepareGoals()
                val paused = goalViews().single()
                assertEquals(GoalStatus.PAUSED, paused.status)
                assertNull(paused.lesson)
                changeGoal(paused, GoalAction.RESUME)
            }
            val delay = open { checkNotNull(nextGoalDelay()) }
            require(delay <= 20_000)
            Thread.sleep(delay + 100)
            val old = open {
                prepareGoals()
                goalViews().single().also { assertEquals(GoalStatus.READY, it.status) }
            }
            val extra = CourseLessonPlan("new", "More", listOf(CourseSlidePlan("more", CourseSlideKind.CHOICE, "Next")))
            store.editOutline(linked.id, correct.course.revision, CourseOutline(correct.course.outline.lessons + extra))
            open {
                assertTrue(runCatching { changeGoal(old, GoalAction.ANSWER, "Twelve") }.isFailure)
                val stale = goalViews().single()
                assertNull(stale.lesson)
                assertNull(stale.artifact)
                assertNotEquals(GoalStatus.READY, stale.status)
                prepareGoals()
                assertNull(nextGoalDelay())
            }
        }
    }

    @Test fun restartBeforeAChangedOutlineWakeWithdrawsThePendingLink() {
        CourseStore(app, courses).use { store ->
            val linked = store.practiceFixture("Linked outline", outlineOnly = true)
            approve(linked)
            val added = CourseLessonPlan("next", "Next", listOf(CourseSlidePlan("nextq", CourseSlideKind.CHOICE, "Another")))
            store.editOutline(linked.id, linked.revision, CourseOutline(linked.outline.lessons + added))
        }
        // A restart reconciles the due time before a goal view has opened.
        open {
            assertTrue(checkNotNull(nextGoalDelay()) <= 2_000)
            prepareGoals()
            assertNull(nextGoalDelay())
            val obsolete = goalViews().single()
            assertEquals(GoalStatus.BLOCKED, obsolete.status)
            assertNull(obsolete.artifact)
            assertNull(obsolete.lesson)
            assertNull(obsolete.courseTitle)
            assertTrue(runCatching { changeGoal(obsolete, GoalAction.RESUME) }.isFailure)
            assertNull(nextGoalDelay())
        }
    }
}
