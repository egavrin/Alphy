package com.alpha.assistant.courses

import android.database.sqlite.SQLiteDatabase
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.data.Source
import com.alpha.assistant.tools.LessonToolPreview
import com.alpha.assistant.tools.ToolPreview
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

// Exercise missing hosts, one request per reach, provider failure, cancellation, and a stale outline.
@RunWith(AndroidJUnit4::class)
class CoursePlayerGenerationUiWorkflowTest {
    private val robot = ShellRobot("course-player-generation")

    @Test fun generatesOnlyTheReachedSlideAndReopensItFromStorage() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime {
            entered.complete(Unit)
            release.await()
        }
        withPlayer(runtime) { store, saved ->
            openPlayer()
            waitFor(R.string.course_generation_waiting)
            robot.waitUntil { entered.isCompleted }
            assertEquals(listOf(CourseSlideGenerationRequest(saved.id, saved.revision, "explanation")), runtime.requests)
            assertFalse(robot.text(R.string.course_generation_retry) in robot.texts())
            assertNull(store.slide(saved.id, "future"))
            val otherPlayer = CoursePresentation(store, CourseController(store, runtime.generation))
            val pending = otherPlayer.player(saved.id) as CoursePage.Unavailable
            val duplicate = runBlocking {
                otherPlayer.generate(pending, CourseSlideGenerationHost { error("Unexpected concurrent host call.") }, retry = true)
            }.page as CoursePage.Unavailable
            assertEquals(CourseSlideIssue.GENERATION_BUSY, duplicate.issue)
            release.complete(Unit)
            robot.waitFor(generatedText)
            robot.back()
            waitFor(R.string.course_outline)
            click(R.string.course_resume)
            robot.waitFor(generatedText)
            assertEquals(1, runtime.requests.size)
            assertNull(store.slide(saved.id, "future"))
        }
    }

    @Test fun preparesOneSuccessorAndOpensItLocallyOnNext() {
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime { attempt -> if (attempt == 2) release.await() }
        withPlayer(runtime, prefetch = true) { store, saved ->
            openPlayer()
            robot.waitFor(generatedText)
            waitFor(R.string.course_next_preparing)
            robot.waitUntil { runtime.preparations.size == 1 }
            assertNull(robot.find(robot.text(R.string.course_next)))
            assertSavedWork(store, saved)
            assertNull(store.slide(saved.id, "future"))
            robot.diagnostics.capture("next-preparing-on-current-slide")

            release.complete(Unit)
            waitFor(R.string.course_next)
            robot.waitFor(generatedText)
            assertNull(store.slide(saved.id, "future"))
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("""CREATE TRIGGER fixture_reject_progress BEFORE UPDATE OF completed_slides ON courses
                    BEGIN SELECT RAISE(ABORT, 'Fixture save failure'); END""")
                click(R.string.course_next)
                waitFor(R.string.course_save_failed)
                robot.waitFor(generatedText)
                assertSavedWork(store, saved)
                assertNull(store.slide(saved.id, "future"))
                db.execSQL("DROP TRIGGER fixture_reject_progress")
            }
            click(R.string.course_next)
            robot.waitFor(generatedFuture)
            assertEquals("future", store.course(saved.id)?.progress?.currentSlideId)
            assertEquals(1, runtime.preparations.size)
            assertTrue(store.slide(saved.id, "future") != null)
            robot.diagnostics.capture("next-opened-locally")

            robot.back()
            waitFor(R.string.course_outline)
            click(R.string.course_resume)
            robot.waitFor(generatedFuture)
            click(R.string.course_finish)
            waitFor(R.string.course_complete)
            assertEquals(1, runtime.requests.size)
            assertEquals(1, runtime.preparations.size)
        }
    }

    @Test fun topBarHoldsThePositionsAndTheSlideStartsRightBelowIt() {
        withPlayer(Runtime {}) { _, _ ->
            openPlayer()
            val content = robot.bounds(generatedText)
            val back = robot.bounds(robot.text(R.string.course_back_to_outline))
            val slide = robot.bounds(robot.text(R.string.course_slide_position, 2, 3))
            val lesson = robot.assertTarget(robot.text(R.string.course_lesson_position, 1, 1))
            robot.diagnostics.capture("compact-top-bar")
            // The title has the first row of the bar, and both positions share the second row.
            assertTrue("The slide position must be right below the title: $slide / $back", slide.top >= back.bottom && slide.bottom <= lesson.bottom)
            assertTrue("The lesson position must be right below the title: $lesson / $back", lesson.top - back.bottom in 0..1)
            val gap = (content.top - lesson.bottom) / InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.density
            assertTrue("The slide must start right below the top bar, but the gap is $gap dp", gap <= 24f)
        }
    }

    @Test fun theLessonHeaderShowsTheWholeTitleAndFullTargets() = withPlayer(Runtime {}) { _, _ ->
        openPlayer()
        robot.waitFor(generatedText)
        val back = robot.assertTarget(robot.text(R.string.course_back_to_outline))
        robot.assertTarget(robot.text(R.string.course_slide_previous))
        robot.assertTarget(robot.text(R.string.course_lesson_position, 1, 1))
        robot.assertTarget(robot.text(R.string.course_tutor_open))
        val title = robot.bounds("Compare fractions")
        assertTrue("The title stands beside the back arrow: $title / $back", title.top < back.bottom && title.bottom > back.top)
        assertTrue("The title has the width of the window: $title",
            title.width() > InstrumentationRegistry.getInstrumentation().targetContext.resources.displayMetrics.widthPixels * 0.6f)
    }

    @Test fun backAndForwardReviewEarlierSlidesWithoutNewWork() {
        val runtime = Runtime {}
        withPlayer(runtime, prefetch = true) { store, saved ->
            val previous = robot.text(R.string.course_slide_previous)
            openPlayer()
            robot.waitFor(generatedText)
            waitFor(R.string.course_next)
            val reached = checkNotNull(store.course(saved.id))

            click(R.string.course_slide_previous)
            robot.waitFor("Saved practice")
            robot.waitFor(robot.text(R.string.course_slide_position, 1, 3))
            waitFor(R.string.course_answer_correct)
            // The label is a child of the button node. The first slide has no earlier slide.
            robot.waitUntil { generateSequence(robot.find(previous)) { it.parent }.firstOrNull { it.isClickable }?.isEnabled == false }
            robot.diagnostics.capture("review-first-slide")

            click(R.string.course_next)
            robot.waitFor(generatedText)
            robot.waitFor(robot.text(R.string.course_slide_position, 2, 3))

            // The lesson list opens the first slide of a reached lesson.
            robot.click(robot.text(R.string.course_lesson_position, 1, 1))
            robot.click("1. Compare fractions")
            robot.waitFor("Saved practice")
            click(R.string.course_next)
            robot.waitFor(generatedText)

            assertEquals(reached, store.course(saved.id))
            assertEquals(1, runtime.requests.size)
            assertEquals(1, runtime.preparations.size)
            click(R.string.course_next)
            robot.waitFor(generatedFuture)
            assertEquals("future", store.course(saved.id)?.progress?.currentSlideId)
        }
    }

    @Test fun leavingWhilePreparingCancelsTheDraftAndResumeStartsAReplacement() {
        val canceled = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime { attempt ->
            if (attempt == 2) try {
                release.await()
            } finally {
                canceled.complete(Unit)
            }
        }
        withPlayer(runtime, prefetch = true) { store, saved ->
            openPlayer()
            waitFor(R.string.course_next_preparing)
            robot.waitUntil { runtime.prompts.size == 2 }
            robot.back()
            waitFor(R.string.course_outline)
            robot.waitUntil { canceled.isCompleted }
            assertSavedWork(store, saved)
            assertNull(store.slide(saved.id, "future"))

            click(R.string.course_resume)
            waitFor(R.string.course_next)
            assertEquals(2, runtime.preparations.size)
            assertEquals(1, runtime.requests.size)
            click(R.string.course_next)
            robot.waitFor(generatedFuture)
        }
    }

    @Test fun exerciseStartsTheNextSlideBeforeTheAnswerAndKeepsItAfterTheCorrectOne() {
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime { attempt -> if (attempt == 1) release.await() }
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.CHOICE) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            robot.waitFor("Whole")
            robot.waitUntil { runtime.prompts.size == 1 }
            assertEquals(1, runtime.preparations.size)
            assertFalse(runtime.prompts.single().contains("\"correct\""))
            assertNull(robot.find(robot.text(R.string.course_next)))
            assertNull(robot.find(robot.text(R.string.course_next_preparing)))

            robot.click("Half")
            waitFor(R.string.course_answer_correct)
            waitFor(R.string.course_next_preparing)
            release.complete(Unit)
            waitFor(R.string.course_next)
            assertEquals(1, runtime.preparations.size)
            assertEquals(1, runtime.prompts.size)
            assertNull(store.slide(saved.id, "explanation"))
            click(R.string.course_next)
            robot.waitFor(generatedText)
            assertTrue(store.slide(saved.id, "explanation") != null)
            assertTrue(runtime.requests.isEmpty())
            assertEquals(listOf(true), store.answers(saved.id).map { it.correct })
        }
    }

    @Test fun aWrongAnswerStartsThePreparationAgainWithTheError() {
        val hold = CompletableDeferred<Unit>()
        val canceled = CompletableDeferred<Unit>()
        val runtime = Runtime { attempt ->
            if (attempt == 1) try {
                hold.await()
            } finally {
                canceled.complete(Unit)
            }
        }
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.CHOICE) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            robot.waitUntil { runtime.prompts.size == 1 }
            robot.click("Whole")
            waitFor(R.string.course_answer_wrong)
            robot.waitUntil { canceled.isCompleted && runtime.prompts.size == 2 }
            assertEquals(2, runtime.preparations.size)
            assertTrue(runtime.prompts.last().contains("\"correct\":false"))
            assertFalse(runtime.prompts.last().contains("\"correct\":true"))
            assertNull(store.slide(saved.id, "explanation"))

            robot.click("Half")
            waitFor(R.string.course_answer_correct)
            waitFor(R.string.course_next)
            assertEquals(2, runtime.preparations.size)
            click(R.string.course_next)
            robot.waitFor(generatedText)
            assertTrue(runtime.requests.isEmpty())
        }
    }

    @Test fun aPreparationThatFailsBeforeTheAnswerGetsOneNewAttemptOnTheCorrectAnswer() {
        val runtime = Runtime { attempt -> if (attempt == 1) error("Private preparation failure") }
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.CHOICE) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            robot.waitFor("Whole")
            robot.waitUntil { runtime.finished.get() == 1 }
            // The failure is not shown before the answer. Give the player a few frames to record it.
            robot.awaitFrames(10)
            assertNull(robot.find(robot.text(R.string.course_next_failed)))

            robot.click("Half")
            waitFor(R.string.course_answer_correct)
            waitFor(R.string.course_next)
            assertNull(robot.find(robot.text(R.string.course_next_failed)))
            assertEquals(2, runtime.preparations.size)
            click(R.string.course_next)
            robot.waitFor(generatedText)
            assertTrue(runtime.requests.isEmpty())
        }
    }

    @Test fun correctFeedbackStaysVisibleDuringPreparationAndRetry() {
        val release = CompletableDeferred<Unit>()
        // The first preparation starts when the slide opens. The wrong answer starts the second one.
        val runtime = Runtime { attempt ->
            if (attempt == 2) {
                release.await()
                error("Private preparation failure")
            }
        }
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.FILL_IN) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            val answer = robot.text(R.string.course_answer_label)
            robot.edit(answer, "whole")
            robot.reveal(robot.text(R.string.course_check))
            click(R.string.course_check)
            robot.reveal(robot.text(R.string.course_answer_wrong))
            robot.waitUntil { runtime.prompts.size == 2 }
            assertEquals(2, runtime.preparations.size)

            robot.reveal(answer, forward = false)
            robot.edit(answer, "half")
            robot.reveal(robot.text(R.string.course_check))
            click(R.string.course_check)
            robot.reveal(robot.text(R.string.course_answer_correct))
            waitFor(R.string.course_next_preparing)
            val progress = checkNotNull(store.course(saved.id)).progress
            assertEquals("explanation", progress.currentSlideId)
            release.complete(Unit)
            waitFor(R.string.course_next_failed)
            robot.reveal(robot.text(R.string.course_answer_correct))
            assertNull(store.slide(saved.id, "explanation"))

            click(R.string.course_generation_retry)
            click(R.string.course_next)
            robot.waitFor(generatedText)
            assertEquals(progress, store.course(saved.id)?.progress)
            assertEquals(listOf(false, true), store.answers(saved.id).map { it.correct })
            assertFalse(runtime.prompts.first().contains("\"correct\""))
            assertTrue(runtime.prompts[1].contains("\"correct\":false"))
            assertFalse(runtime.prompts[1].contains("\"correct\":true"))
            // The retry after the correct answer knows both answers. The opened slide then prepares its own next slide.
            assertTrue(runtime.prompts[2].contains("\"correct\":false"))
            assertTrue(runtime.prompts[2].contains("\"correct\":true"))
            assertTrue(runtime.requests.isEmpty())
        }
    }

    @Test fun choiceTapSavesOneAttemptAndKeepsFeedbackUntilNext() {
        val release = CompletableDeferred<Unit>()
        val retry = CompletableDeferred<Unit>()
        // The first preparation starts when the slide opens. The wrong answer starts the second one.
        val runtime = Runtime { attempt ->
            when (attempt) {
                2 -> {
                    release.await()
                    error("Fixture preparation failure")
                }
                3 -> retry.await()
            }
        }
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.CHOICE) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            robot.click("Whole")
            waitFor(R.string.course_answer_wrong)
            assertNull(robot.find(robot.text(R.string.course_check)))
            assertEquals(saved.progress, store.course(saved.id)?.progress)
            assertEquals(listOf(CourseAnswer.Choice("whole")), store.answers(saved.id).map { it.answer })
            robot.waitUntil { runtime.prompts.size == 2 }
            assertEquals(2, runtime.preparations.size)

            val option = generateSequence(robot.waitFor("Half")) { it.parent }.first { it.isClickable }
            assertEquals("android.widget.Button", option.className.toString())
            robot.click("Half")
            val feedback = robot.waitFor(robot.text(R.string.course_answer_correct))
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, feedback.liveRegion)
            waitFor(R.string.course_next_preparing)
            val committed = checkNotNull(store.course(saved.id))
            assertEquals("explanation", committed.progress.currentSlideId)
            assertEquals(1, committed.progress.completedSlides)
            assertNull(robot.find(robot.text(R.string.course_next)))
            assertTrue(option.refresh())
            assertFalse(option.isEnabled)
            assertFalse(option.performAction(AccessibilityNodeInfo.ACTION_CLICK))
            assertEquals(listOf(false, true), store.answers(saved.id).map { it.correct })
            robot.diagnostics.capture("choice-feedback-during-preparation")

            release.complete(Unit)
            waitFor(R.string.course_next_failed)
            waitFor(R.string.course_answer_correct)
            assertNull(store.slide(saved.id, "explanation"))
            click(R.string.course_generation_retry)
            waitFor(R.string.course_next_preparing)
            waitFor(R.string.course_answer_correct)
            assertEquals(committed, store.course(saved.id))

            retry.complete(Unit)
            waitFor(R.string.course_next)
            waitFor(R.string.course_answer_correct)
            click(R.string.course_next)
            robot.waitFor(generatedText)
            assertEquals(committed.progress, store.course(saved.id)?.progress)
            assertEquals(listOf(CourseAnswer.Choice("whole"), CourseAnswer.Choice("half")), store.answers(saved.id).map { it.answer })
        }
    }

    @Test fun choiceShowsOnlyTheAcceptedAnswerFeedback() {
        val hint = "Look for one of the two equal parts."
        val explanation = "A half is one of two equal parts."
        val runtime = Runtime {}
        withPlayer(runtime, prefetch = true, startAtPractice = CourseSlideKind.CHOICE,
            practiceFeedback = hint to explanation) { store, saved ->
            robot.click("Fractions")
            click(R.string.course_open)
            val practice = robot.text(R.string.course_slide_position, 1, 3)
            robot.waitFor("Whole")
            assertNull(robot.find(hint))
            assertNull(robot.find(explanation))
            robot.click("Whole")
            waitFor(R.string.course_answer_wrong)
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, robot.waitFor(hint).liveRegion)
            assertNull(robot.find(explanation))
            assertEquals(saved.progress, store.course(saved.id)?.progress)
            assertNull(robot.find(robot.text(R.string.course_next)))

            robot.click("Half")
            waitFor(R.string.course_answer_correct)
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, robot.waitFor(explanation).liveRegion)
            assertNull(robot.find(hint))
            waitFor(R.string.course_next)
            robot.waitFor(practice)
            assertEquals(listOf(false, true), store.answers(saved.id).map { it.correct })
            robot.diagnostics.capture("choice-explanation-before-next")
            click(R.string.course_next)
            robot.waitFor(generatedText)
        }
    }

    @Test fun firstChoicePrecedesSecondaryLessonDetailsAtTheInitialPosition() {
        withPlayer(Runtime {}, startAtPractice = CourseSlideKind.CHOICE, practiceSources = listOf(
            CourseSourceReference("Fixture practice source", "https://example.org/practice"),
        )) { _, _ ->
            robot.click("Fractions")
            click(R.string.course_open)
            val question = robot.bounds("Name the part.")
            val firstChoice = robot.bounds("Whole")
            val source = robot.bounds("Fixture practice source")
            robot.diagnostics.capture("initial-choice-and-source")
            assertTrue("The question must appear above the first choice", question.bottom <= firstChoice.top)
            assertTrue("The first choice must appear before the source", firstChoice.bottom <= source.top)
        }
    }

    @Test fun outlineEditInvalidatesAReadyDraftBeforeNextCanSaveIt() {
        val runtime = Runtime {}
        withPlayer(runtime, prefetch = true) { store, saved ->
            openPlayer()
            waitFor(R.string.course_next)
            val current = checkNotNull(store.course(saved.id))
            val lesson = current.outline.lessons.single()
            val replacement = CourseSlidePlan("replacement", CourseSlideKind.SUMMARY, "Review the revised topic")
            val edited = store.editOutline(current.id, current.revision,
                CourseOutline(listOf(lesson.copy(slides = lesson.slides.dropLast(1) + replacement))))
            click(R.string.course_next)
            waitFor(R.string.course_next_changed)
            robot.waitFor(generatedText)
            assertNull(store.slide(saved.id, "future"))
            assertEquals(edited, store.course(saved.id))
            assertEquals(1, runtime.preparations.size)
            assertNull(robot.find(robot.text(R.string.course_generation_waiting)))
        }
    }

    @Test fun failureKeepsTheGoalAndSavedAnswersUntilAnExplicitRetry() {
        val runtime = Runtime { attempt -> if (attempt == 1) error("Private generation failure") }
        withPlayer(runtime) { store, saved ->
            openPlayer()
            waitFor(R.string.course_slide_generation_failed)
            robot.waitFor(goal)
            assertFalse(robot.texts().any { it.contains("Private generation failure") })
            assertEquals(1, runtime.requests.size)
            assertSavedWork(store, saved)
            assertNull(store.slide(saved.id, "explanation"))
            click(R.string.course_generation_retry)
            robot.waitFor(generatedText)
            assertEquals(2, runtime.requests.size)
            assertSavedWork(store, saved)
        }
    }

    @Test fun invalidSlideShowsRebuildAndReplacesIt() {
        val runtime = Runtime {}
        withPlayer(runtime) { store, saved ->
            saveInvalidSlide(store, saved)
            openPlayer()
            waitFor(R.string.course_slide_invalid)
            robot.waitFor(goal)
            assertTrue(runtime.requests.isEmpty())
            click(R.string.course_slide_rebuild)
            robot.waitFor(generatedText)
            assertEquals(1, runtime.requests.size)
            assertSavedWork(store, saved)
        }
    }

    @Test fun aFailedRebuildShowsTheFailureAndKeepsTheOldSlide() {
        val runtime = Runtime { attempt -> if (attempt == 1) error("Private rebuild failure") }
        withPlayer(runtime) { store, saved ->
            saveInvalidSlide(store, saved)
            val old = store.slide(saved.id, "explanation")
            openPlayer()
            click(R.string.course_slide_rebuild)
            waitFor(R.string.course_slide_generation_failed)
            assertFalse(robot.texts().any { it.contains("Private rebuild failure") })
            assertEquals(old, store.slide(saved.id, "explanation"))
            click(R.string.course_generation_retry)
            robot.waitFor(generatedText)
            assertEquals(2, runtime.requests.size)
        }
    }

    // The store rejects a new slide in place of an answered one, so the player must not offer it.
    @Test fun anAnsweredInvalidSlideOffersNoRebuild() {
        val runtime = Runtime {}
        withPlayer(runtime, startAtPractice = CourseSlideKind.CHOICE) { store, saved ->
            val content = checkNotNull(store.slide(saved.id, "practice")).content
            store.commitAnswer(saved.id, CourseAnswerSubmission("wrong", saved.revision, "practice",
                CourseAnswer.Choice("whole"), false, content.stateJson))
            val unknownKey = JSONObject(content.definitionJson).put("composition", JSONObject())
            SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.execSQL("UPDATE slides SET definition=? WHERE course_id=? AND slide_id=?",
                    arrayOf(unknownKey.toString(), saved.id, "practice"))
            }
            robot.click("Fractions")
            click(R.string.course_open)
            waitFor(R.string.course_slide_invalid_answered)
            waitFor(R.string.course_reload)
            assertNull(robot.find(robot.text(R.string.course_slide_rebuild)))
            assertTrue(runtime.requests.isEmpty())
        }
    }

    // Alpha 12 and earlier saved scene slides as host parts with a generated fill. The fixture is one such slide, as that code wrote it.
    @Test fun oldMixedSceneSlideOffersRebuild() {
        val runtime = Runtime {}
        withPlayer(runtime) { store, saved ->
            val mixed = JSONObject(InstrumentationRegistry.getInstrumentation().context.assets
                .open("legacy/mixed-lesson-slide.json").bufferedReader().use { it.readText() })
            saveOldSlide(store, saved, listOf("definition", "ui", "state").associateWith { mixed.getJSONObject(it).toString() })
            openPlayer()
            waitFor(R.string.course_slide_invalid)
            waitFor(R.string.course_slide_rebuild)
            assertTrue(runtime.requests.isEmpty())
        }
    }

    @Test fun cancelAndBackLeaveThePendingSlideForExplicitRetry() {
        val activeAttempt = AtomicInteger()
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime { attempt ->
            activeAttempt.set(attempt)
            release.await()
        }
        withPlayer(runtime) { store, saved ->
            openPlayer()
            waitFor(R.string.course_generation_waiting)
            robot.waitUntil { activeAttempt.get() == 1 }
            click(R.string.course_generation_cancel)
            waitFor(R.string.course_generation_interrupted)
            robot.waitFor(goal)
            robot.waitUntil { store.course(saved.id)?.generationFailure == CourseGenerationFailure.INTERRUPTED }
            assertNull(store.slide(saved.id, "explanation"))
            assertSavedWork(store, saved)
            robot.back()
            waitFor(R.string.course_outline)
            click(R.string.course_resume)
            waitFor(R.string.course_generation_interrupted)
            assertEquals(1, runtime.requests.size)
            click(R.string.course_generation_retry)
            robot.waitUntil { activeAttempt.get() == 2 }
            robot.back()
            waitFor(R.string.course_outline)
            robot.waitUntil { store.course(saved.id)?.generationFailure == CourseGenerationFailure.INTERRUPTED }
            assertNull(store.slide(saved.id, "explanation"))
            click(R.string.course_resume)
            waitFor(R.string.course_generation_interrupted)
            assertEquals(2, runtime.requests.size)
            release.complete(Unit)
            click(R.string.course_generation_retry)
            robot.waitFor(generatedText)
            assertEquals(3, runtime.requests.size)
        }
    }

    @Test fun aLateResultCannotReplaceTheEditedReachedSlide() {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val runtime = Runtime {
            entered.complete(Unit)
            release.await()
        }
        withPlayer(runtime) { store, saved ->
            openPlayer()
            robot.waitUntil { entered.isCompleted }
            val pending = checkNotNull(store.course(saved.id))
            val lesson = pending.outline.lessons.single()
            val replacement = CourseSlidePlan("replacement", CourseSlideKind.EXPLANATION, "Explain the revised goal")
            store.editOutline(saved.id, pending.revision, CourseOutline(listOf(lesson.copy(
                slides = listOf(lesson.slides.first(), replacement, lesson.slides.last()),
            ))))
            release.complete(Unit)
            waitFor(R.string.course_reloaded)
            robot.waitFor(replacement.goal)
            assertEquals(1, runtime.requests.size)
            assertNull(store.slide(saved.id, "explanation"))
            assertNull(store.slide(saved.id, replacement.id))
            assertEquals(saved.progress.completedSlides, store.course(saved.id)?.progress?.completedSlides)
            click(R.string.course_generation_retry)
            robot.waitFor(generatedText)
            assertEquals(listOf("explanation", "replacement"), runtime.requests.map { it.slideId })
        }
    }

    @Test fun missingHostExplainsUnavailabilityAndKeepsTheCoursePosition() {
        val runtime = Runtime {}
        withPlayer(runtime, provideHost = false) { store, saved ->
            openPlayer()
            waitFor(R.string.course_generation_unavailable)
            robot.waitFor(goal)
            assertEquals(emptyList<CourseSlideGenerationRequest>(), runtime.requests)
            assertEquals(saved, store.course(saved.id))
        }
    }

    private fun openPlayer() {
        robot.click("Fractions")
        click(R.string.course_resume)
    }

    @Test fun sourcedPreparationUsesTheVisibleQueryAndOpensTheSavedSources() {
        val runtime = Runtime {}
        withPlayer(runtime, search = { listOf(Source("Fixture source", "https://example.org/fractions")) }) { store, saved ->
            requestSources()
            robot.waitFor(generatedText)
            robot.waitFor("Fixture source")
            assertEquals(listOf(CourseSlideGenerationRequest(saved.id, saved.revision, "explanation") to sourceQuery),
                runtime.sourceRequests)
            assertTrue(runtime.requests.isEmpty())
            assertEquals(listOf(CourseSourceReference("Fixture source", "https://example.org/fractions")),
                store.slide(saved.id, "explanation")?.content?.sources)
            assertSavedWork(store, saved)
            robot.back()
            waitFor(R.string.course_outline)
            assertFalse(robot.text(R.string.course_sourced_open) in robot.texts())
        }
    }

    @Test fun searchProblemsKeepTheQueryAndOnlyExplicitContinueStartsPlainPreparation() {
        val runtime = Runtime {}
        val calls = AtomicInteger()
        withPlayer(runtime, search = {
            when (calls.incrementAndGet()) {
                1 -> throw CloudFailure("search_unavailable", "Private unavailable detail")
                2 -> emptyList()
                else -> throw CloudFailure("network", "Private network detail")
            }
        }) { store, saved ->
            requestSources()
            for (message in listOf(R.string.course_sourced_unavailable, R.string.course_sourced_empty, R.string.course_sourced_failed)) {
                waitFor(message)
                assertEquals(sourceQuery, robot.field(robot.text(R.string.course_sourced_query)).text.toString())
                assertFalse(robot.texts().any { it.contains("Private") })
                assertTrue(runtime.requests.isEmpty())
                assertEquals(saved, store.course(saved.id))
                if (message != R.string.course_sourced_failed) click(R.string.course_sourced_submit)
            }
            click(R.string.course_sourced_continue)
            robot.waitFor(generatedText)
            assertEquals(3, runtime.sourceRequests.size)
            assertEquals(listOf("explanation"), runtime.requests.map { it.slideId })
            assertEquals(emptyList<CourseSourceReference>(), store.slide(saved.id, "explanation")?.content?.sources)
        }
    }

    @Test fun staleSearchDoesNotPrepareTheOldReachedSlide() {
        val runtime = Runtime {}
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        withPlayer(runtime, search = {
            entered.complete(Unit)
            release.await()
            listOf(Source("Fixture source", "https://example.org/fractions"))
        }) { store, saved ->
            requestSources()
            robot.waitUntil { entered.isCompleted }
            val lesson = saved.outline.lessons.single()
            val replacement = CourseSlidePlan("replacement", CourseSlideKind.EXPLANATION, "Explain the revised goal")
            val current = store.editOutline(saved.id, saved.revision, CourseOutline(listOf(lesson.copy(
                slides = listOf(lesson.slides.first(), replacement, lesson.slides.last()),
            ))))
            release.complete(Unit)
            waitFor(R.string.course_sourced_stale)
            assertEquals(current, store.course(saved.id))
            assertNull(store.slide(saved.id, "explanation"))
            assertNull(store.slide(saved.id, replacement.id))
            assertTrue(runtime.requests.isEmpty())
        }
    }

    @Test fun cancelingSearchLeavesTheOutlineAndRegularResumeStillPreparesAutomatically() {
        val runtime = Runtime {}
        val entered = CompletableDeferred<Unit>()
        val canceled = CompletableDeferred<Unit>()
        val release = CompletableDeferred<List<Source>>()
        withPlayer(runtime, search = {
            try {
                entered.complete(Unit)
                release.await()
            } finally {
                canceled.complete(Unit)
            }
        }) { store, saved ->
            requestSources()
            robot.waitUntil { entered.isCompleted }
            click(R.string.course_sourced_cancel)
            robot.waitUntil { canceled.isCompleted }
            waitFor(R.string.course_outline)
            assertEquals(saved, store.course(saved.id))
            assertNull(store.slide(saved.id, "explanation"))
            click(R.string.course_resume)
            robot.waitFor(generatedText)
            assertEquals(listOf("explanation"), runtime.requests.map { it.slideId })
            assertEquals(1, runtime.sourceRequests.size)
        }
    }

    private fun requestSources() {
        robot.click("Fractions")
        click(R.string.course_sourced_open)
        robot.edit(robot.text(R.string.course_sourced_query), sourceQuery)
        click(R.string.course_sourced_submit)
    }

    private fun click(id: Int) = robot.click(robot.text(id))
    private fun waitFor(id: Int) = robot.waitFor(robot.text(id))

    private fun assertSavedWork(store: CourseStore, original: CourseSnapshot) {
        assertEquals(original.progress, store.course(original.id)?.progress)
        assertEquals(listOf("wrong", "correct"), store.answers(original.id).map { it.operationId })
        assertTrue(store.slide(original.id, "practice") != null)
    }

    /** Saves the explanation slide, then overwrites [columns] of its row as an earlier version wrote them. */
    private fun File.saveInvalidSlide(store: CourseStore, saved: CourseSnapshot) = saveOldSlide(store, saved,
        mapOf("definition" to JSONObject(fixtureSpec("Old explanation").json).put("composition", JSONObject()).toString()))

    private fun File.saveOldSlide(store: CourseStore, saved: CourseSnapshot, columns: Map<String, String>) {
        val old = fixtureSpec("Old explanation")
        store.commitGeneration(store.beginGeneration(saved.id, saved.revision, "explanation"),
            CourseSlideContent(old.json, old.ui.toString(), old.initialState))
        SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
            db.execSQL("UPDATE slides SET ${columns.keys.joinToString { "$it=?" }} WHERE course_id=? AND slide_id=?",
                arrayOf(*columns.values.toTypedArray(), saved.id, "explanation"))
        }
    }

    private fun withPlayer(
        runtime: Runtime,
        provideHost: Boolean = true,
        search: (suspend (String) -> List<Source>)? = null,
        prefetch: Boolean = false,
        startAtPractice: CourseSlideKind? = null,
        practiceSources: List<CourseSourceReference> = emptyList(),
        practiceFeedback: Pair<String, String>? = null,
        run: File.(CourseStore, CourseSnapshot) -> Unit,
    ) {
        val fixture = ShellFixture("course-player-generation")
        val database = "${fixture.name}-course-fixture.db"
        try {
            fixture.install(saveKey = false)
            CourseStore(fixture.context, database).use { store ->
                val saved = seed(store, startAtPractice, practiceSources, practiceFeedback)
                val controller = CourseController(store, runtime.generation)
                val host = CourseSlideGenerationHost { request ->
                    runtime.requests += request
                    controller.generate(request.courseId, request.expectedRevision, request.slideId, "fixture", CloudSession())
                }
                val sourcedHost = search?.let { lookup ->
                    CourseSourcedSlideGenerationHost { request, query ->
                        runtime.sourceRequests += request to query
                        val sources = lookup(query)
                        if (sources.isEmpty()) throw CloudFailure("search_empty", "Private empty detail")
                        controller.generate(request.courseId, request.expectedRevision, request.slideId, "fixture", CloudSession(), sources)
                    }
                }
                fixture.launch().use { scenario ->
                    scenario.onActivity { activity ->
                        activity.setContent {
                            MaterialTheme {
                                CourseLibraryScreen(
                                    store, controller, onExit = {}, generation = host.takeIf { provideHost },
                                    sourcedGeneration = sourcedHost,
                                    nextGeneration = if (prefetch) CourseNextGenerationHost { request ->
                                        runtime.preparations += request
                                        try {
                                            controller.prepareNext(request, "fixture", CloudSession())
                                        } finally {
                                            runtime.finished.incrementAndGet()
                                        }
                                    } else null,
                                )
                            }
                        }
                    }
                    run(fixture.context.getDatabasePath(database), store, saved)
                    assertEquals(0, fixture.provider.calls)
                }
            }
        } finally {
            fixture.remove()
            fixture.context.deleteDatabase(database)
        }
    }

    private fun seed(
        store: CourseStore, startAtPractice: CourseSlideKind?, practiceSources: List<CourseSourceReference>,
        practiceFeedback: Pair<String, String>?,
    ): CourseSnapshot {
        val kind = startAtPractice ?: CourseSlideKind.FILL_IN
        val course = store.create(CourseSetup("Fractions", "Beginner", "Compare fractions"),
            CourseOutline(listOf(CourseLessonPlan("lesson", "Compare fractions", listOf(
                CourseSlidePlan("practice", kind, "Name the part"),
                CourseSlidePlan("explanation", CourseSlideKind.EXPLANATION, goal),
                CourseSlidePlan("future", CourseSlideKind.SUMMARY, "Review the result"),
            )))))
        val practice = if (kind == CourseSlideKind.CHOICE) JSONObject(
            """{"kind":"CHOICE","question":"Name the part.","options":[{"id":"whole","label":"Whole"},
                {"id":"half","label":"Half"}],"correct":"half"}""",
        ) else JSONObject().put("kind", "FILL_IN").put("question", "Name the part.")
            .put("accepted", JSONArray(listOf("half")))
        practiceFeedback?.let { (hint, explanation) ->
            practice.put("wrongHint", hint).put("correctFeedback", explanation)
        }
        val spec = fixtureSpec("Saved practice", practice)
        var saved = store.commitGeneration(store.beginGeneration(course.id, course.revision, "practice"),
            CourseSlideContent(spec.json, spec.ui.toString(), spec.initialState, sources = practiceSources))
        if (startAtPractice != null) return saved
        saved = store.commitAnswer(course.id, CourseAnswerSubmission("wrong", saved.revision, "practice",
            CourseAnswer.FillIn("whole"), false, spec.initialState))
        return store.commitAnswer(course.id, CourseAnswerSubmission("correct", saved.revision, "practice",
            CourseAnswer.FillIn("half"), true, spec.initialState))
    }

    private class Runtime(beforeResult: suspend (Int) -> Unit) {
        val requests = CopyOnWriteArrayList<CourseSlideGenerationRequest>()
        val preparations = CopyOnWriteArrayList<CourseNextRequest>()
        val prompts = CopyOnWriteArrayList<String>()
        val sourceRequests = CopyOnWriteArrayList<Pair<CourseSlideGenerationRequest, String>>()
        /** The preparation calls that returned or failed. */
        val finished = AtomicInteger()
        private val calls = AtomicInteger()
        val generation = CourseGeneration(
            generateTool = { _, input, _, _, policy, _ ->
                prompts += input.prompt
                beforeResult(calls.incrementAndGet())
                val target = JSONObject(input.prompt.substringAfter("\nCourse and reached slide:\n")
                    .substringBefore("\nEarlier answers in order, including errors:\n"))
                val spec = fixtureSpec(if (target.getInt("reachedSlideNumber") == 3) generatedFuture else generatedText)
                policy.validateDefinition(spec.json)
                policy.validateResult(JSONObject().put("ui", spec.ui).put("state", JSONObject(spec.initialState)).toString())
                LessonToolPreview(ToolPreview(spec, spec.initialState, spec.ui.toString()), input.sources.keys.toList())
            },
        )
    }

    companion object {
        private const val goal = "Explain the fraction"
        private const val generatedText = "Generated course explanation"
        private const val generatedFuture = "Generated course summary"
        private const val sourceQuery = "Examples of comparing fractions"

        private fun fixtureSpec(text: String, exercise: JSONObject? = null): ToolSpec {
            val raw = JSONObject(
                """{"formatVersion":3,"title":"Fixture","description":"","capabilities":[],"stateSchema":{"value":"string"},
                    "initialState":{"value":"a"},"source":"return {state:input.state};"}""")
                .put("ui", JSONObject().put("type", "text").put("text", text))
            if (exercise != null) {
                raw.getJSONObject("stateSchema").put(EXERCISE_FIELD, "string")
                raw.getJSONObject("initialState").put(EXERCISE_FIELD, exercise.toString())
            }
            return ToolSpec.parse(raw.toString())
        }
    }
}
