package com.alpha.assistant.ui

import android.os.SystemClock
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.courses.CourseLessonPlan
import com.alpha.assistant.courses.CourseOutline
import com.alpha.assistant.courses.CourseSetup
import com.alpha.assistant.courses.CourseSlideKind
import com.alpha.assistant.courses.CourseSlidePlan
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.memory.GoalCapability
import com.alpha.assistant.memory.GoalStatus
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.memory.SpaceKind
import com.alpha.assistant.memory.cloudEligible
import com.alpha.assistant.memory.saveGoal
import com.alpha.assistant.memory.goalViews
import com.alpha.assistant.memory.preferences
import com.alpha.assistant.memory.prepareGoals
import com.alpha.assistant.memory.setGoalDue
import com.alpha.assistant.memory.setGoalsEnabled
import com.alpha.assistant.voice.SAMPLE_RATE
import com.alpha.assistant.voice.pacedMicrophone
import com.alpha.assistant.voice.wavSamples
import java.time.LocalDate
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only the microphone samples are prerecorded. The recognition engine and scoped composer run on the device. */
class ProactiveComposerWorkflowTest {
    private val fixture = ShellFixture("goal-composer")
    private val robot = ShellRobot("goal-composer")
    private val database = fixture.store.databaseName + "-memory.db"
    private val courses = fixture.store.databaseName + "-courses.db"

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteDatabase(courses)
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    /** The menu of Memory has the private capture. The Assistant has no such button. */
    private fun newGoal() {
        robot.waitFor(robot.text(R.string.composer_label))
        assertNull(robot.find(robot.text(R.string.goal_new)))
        for (label in listOf(R.string.res_memory, R.string.vault_options, R.string.goal_new)) robot.click(robot.text(label))
    }

    @Test fun privateInputAndGoalCardsFollowTheOwnerAcrossSurfaces() {
        val secret = "Learn AI models. GoalScope528401"
        val pupil = MemoryStore(fixture.context, database).use { store ->
            store.setGoalsEnabled(true)
            store.saveGoal(secret)
            store.createSpace(SpaceKind.LEARNER, "Other test profile")
        }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            fun click(key: Int) = robot.click(robot.text(key))
            robot.waitFor(secret)
            val model = checkNotNull(fixture.model)
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            robot.edit(robot.text(R.string.goal_new), "Temporary draft. CancelScope491024")
            scenario.onActivity { model.memoryPage.changeTemporary(true) }
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            robot.waitGone(robot.text(R.string.goal_private))
            assertTrue(model.snapshot.draft.text.isEmpty())
            assertNull(robot.find(secret))
            assertNull(robot.find(robot.text(R.string.goal_new)))
            assertTrue(model.memoryStore.goalViews().isEmpty())
            scenario.onActivity { model.memoryPage.changeTemporary(false) }
            robot.waitFor(secret)
            click(R.string.res_memory)
            robot.reveal(robot.text(R.string.vault_learning), forward = null)
            click(R.string.vault_learning)
            robot.waitFor(robot.text(R.string.vault_spaces))
            click(R.string.vault_spaces)
            robot.click(pupil.label)
            robot.waitUntil { model.memoryPage.space.id == pupil.id && !model.memoryPage.busy }
            assertNull(robot.find(secret))
            assertNull(robot.find(robot.text(R.string.goal_list)))
            click(R.string.res_workspace)
            robot.waitUntil { robot.find(robot.text(R.string.res_workspace)) != null }
            assertNull(robot.find(secret))
            assertNull(robot.find(robot.text(R.string.goal_prepared)))
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            assertEquals(pupil.id, model.memoryPage.space.id)
            assertNull(robot.find(secret))
            assertNull(robot.find(robot.text(R.string.goal_new)))
            assertTrue(model.memoryStore.goalViews().isEmpty())
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun privateVisitAndWorkRequestsDoNotBorrowChatOrTheConnectedProvider() {
        val visit = "Save my questions for tomorrow. PrivateVisitB4109"
        val work = "Compare two local AI code review options. PlanP53842"
        val original = "A separate ordinary draft"
        MemoryStore(fixture.context, database).use { it.setGoalsEnabled(true) }
        fixture.install(saveKey = true)
        fixture.launch().use { scenario ->
            fun click(key: Int) = robot.click(robot.text(key))
            val model = checkNotNull(fixture.model)
            robot.waitFor(robot.text(R.string.composer_label))
            robot.edit(robot.text(R.string.composer_label), original)
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            click(R.string.visit_area)
            click(R.string.visit_tomorrow)
            robot.edit(robot.text(R.string.goal_new), visit)
            scenario.recreate()
            robot.waitFor(robot.text(R.string.goal_private))
            assertEquals(visit, robot.field(robot.text(R.string.goal_new)).text.toString())
            click(R.string.composer_send)
            robot.waitUntil { model.memoryStore.goalViews().size == 1 }
            val saved = model.memoryStore.goalViews().single()
            assertEquals(GoalCapability.VISIT, saved.capability)
            assertEquals(visit, saved.fact.text)
            assertEquals(original, model.snapshot.draft.text)
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            click(R.string.benchmark_area)
            robot.edit(robot.text(R.string.goal_new), work)
            click(R.string.composer_send)
            robot.waitUntil { model.memoryStore.goalViews().size == 2 }
            val plan = model.memoryStore.goalViews().single { it.capability == GoalCapability.BENCHMARK }
            assertEquals(work, plan.fact.text)
            assertNull(plan.day)
            assertNull(plan.health)
            assertEquals(original, model.snapshot.draft.text)
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.provider.follows.isEmpty())
            assertNull(fixture.provider.lastRequest)
            assertTrue(model.snapshot.conversations.flatMap { it.messages }.none {
                it.text.contains(visit) || it.text.contains(work)
            })
        }
    }
    @Test fun correctedWorkRecordRequiresAnExplicitEditBeforeItCanRunAgain() {
        val revised = "Compare two local note formats. RevisedScope712405"
        val corrected = MemoryStore(fixture.context, database).use { store ->
            store.setGoalsEnabled(true)
            store.saveGoal("Compare local code review options. OldScope395104", GoalCapability.BENCHMARK)
            store.setGoalDue(store.goalViews().single().fact.id)
            store.prepareGoals()
            val ready = store.goalViews().single()
            assertNotNull(ready.benchmark)
            store.edit(ready.fact.id, ready.fact.revision, revised)
        }
        fixture.install(saveKey = true)
        fixture.launch().use {
            fun click(key: Int) = robot.click(robot.text(key))
            robot.waitFor(revised)
            val model = checkNotNull(fixture.model)
            fun soleGoal() = model.memoryStore.goalViews().single()
            robot.waitFor(robot.text(R.string.goal_details))
            click(R.string.goal_details)
            robot.waitFor(robot.text(R.string.goal_controls))
            robot.waitFor(robot.text(R.string.goal_edit))
            robot.waitFor(robot.text(R.string.goal_stop))
            assertEquals(GoalStatus.BLOCKED, soleGoal().status)
            assertNull(soleGoal().benchmark)
            assertNull(robot.find(robot.text(R.string.benchmark_ui_retry)))
            assertNull(robot.find(robot.text(R.string.goal_resume)))
            click(R.string.goal_edit)
            robot.waitFor(robot.text(R.string.goal_private))
            assertEquals(revised, robot.field(robot.text(R.string.goal_new)).text.toString())
            assertEquals(GoalStatus.BLOCKED, soleGoal().status)
            click(R.string.composer_send)
            robot.waitUntil { soleGoal().status == GoalStatus.PENDING }
            val granted = soleGoal()
            assertEquals(corrected.id, granted.fact.id)
            assertEquals(corrected.revision + 1, granted.fact.revision)
            assertEquals(revised, granted.fact.text)
            assertNull(granted.benchmark)
            assertEquals(0, fixture.provider.calls)
            assertNull(fixture.provider.lastRequest)
        }
    }

    @Test fun openingAnExistingChatCourseEndsPrivateDictation() {
        val chat = "goal-chat"
        val title = "A stored outline"
        fixture.seedChat(chat, "Original chat", "Original message", selected = true)
        val slide = CourseSlidePlan("intro", CourseSlideKind.EXPLANATION, "View a worked example")
        CourseStore(fixture.context, courses).use {
            it.create(CourseSetup(title, "Beginner", "Read an example", chat),
                CourseOutline(listOf(CourseLessonPlan("lesson", "Saved lesson", listOf(slide)))))
        }
        MemoryStore(fixture.context, database).use {
            it.setGoalsEnabled(true)
            it.saveGoal("Learn AI models")
        }
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val samples = wavSamples(assets.open("voice/explain-atom.wav").use { it.readBytes() })
        fixture.install(saveKey = false, microphone = pacedMicrophone(samples))
        fixture.launch().use { scenario ->
            fun click(key: Int) = robot.click(robot.text(key))
            robot.waitFor("Original message")
            robot.allowMicrophone(scenario)
            val model = checkNotNull(fixture.model)
            click(R.string.goal_details)
            click(R.string.goal_edit)
            robot.waitFor(robot.text(R.string.goal_private))
            robot.edit(robot.text(R.string.goal_new), "Discard this draft. PrivateWord473912")
            robot.reveal(robot.text(R.string.shell_course_open_outline), forward = null)
            click(R.string.composer_voice)
            robot.waitUntil(30_000) { model.voice.phase == "listening" }
            click(R.string.shell_course_open_outline)
            robot.waitUntil { !model.voice.active }
            robot.waitGone(robot.text(R.string.goal_private))
            robot.waitFor("View a worked example")
            assertEquals("Learn AI models", model.memoryStore.goalViews().single().fact.text)
            assertTrue(model.snapshot.draft.text.isEmpty())
            assertEquals(listOf("Original message"), model.snapshot.selected?.messages?.map { it.text })
            assertEquals(0, fixture.provider.calls)
        }
    }

    private fun recordedSpeech(path: String): Pair<ShortArray, String> {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val samples = wavSamples(assets.open(path).use { it.readBytes() })
        val references = JSONObject(assets.open("gigaam/parity.json").bufferedReader().use { it.readText() })
            .getJSONArray("items")
        val item = (0 until references.length()).map(references::getJSONObject).single { it.getString("file") == path }
        return samples to item.getString("text")
    }

    private fun dictate(model: ShellViewModel, samples: ShortArray, expected: String) {
        robot.click(robot.text(R.string.composer_voice))
        robot.waitUntil(30_000) { model.voice.phase == "listening" }
        SystemClock.sleep(1_000 + samples.size * 1_000L / SAMPLE_RATE)
        robot.click(robot.text(R.string.voice_finish))
        robot.waitUntil(60_000) { robot.field(robot.text(R.string.goal_new)).text?.toString() == expected }
    }

    @Test fun anAcceptedSpokenNoteAppearsOnlyInTheAuthorizedVisit() {
        val (samples, expected) = recordedSpeech("voice/ask-fall-asleep.wav")
        MemoryStore(fixture.context, database).use { it.setGoalsEnabled(true) }
        fixture.install(saveKey = true, microphone = pacedMicrophone(samples))
        fixture.launch().use { scenario ->
            fun click(key: Int) = robot.click(robot.text(key))
            val model = checkNotNull(fixture.model)
            robot.allowMicrophone(scenario)
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            click(R.string.visit_area)
            val visit = LocalDate.now().plusDays(1)
            click(R.string.visit_tomorrow)
            dictate(model, samples, expected)
            assertTrue(model.memoryStore.goalViews().isEmpty())
            click(R.string.composer_send)
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            robot.waitUntil { model.memoryStore.goalViews().size == 1 }
            val saved = model.memoryStore.goalViews().single()
            assertEquals(GoalCapability.VISIT, saved.capability)
            assertEquals(visit, saved.day)
            assertEquals(expected, saved.fact.text)
            assertEquals(GoalStatus.PENDING, saved.status)
            assertTrue(saved.fact.details.privateHistory && !saved.fact.cloudEligible)

            // Exercise the worker on this fixture's private database while the activity is stopped.
            // Device journeys separately require an Android job after process death.
            scenario.moveToState(Lifecycle.State.CREATED)
            MemoryStore(fixture.context, database).use { store ->
                store.setGoalDue(saved.fact.id)
                store.prepareGoals()
                val brief = store.goalViews().single()
                assertEquals(saved.fact.id, brief.fact.id)
                assertEquals(GoalStatus.READY, brief.status)
                assertEquals(expected, brief.fact.text)
                assertNotNull(brief.artifact)
                val result = checkNotNull(brief.health)
                assertNull(result.document)
                assertEquals(2, result.questions.size)
            }
            scenario.moveToState(Lifecycle.State.RESUMED)
            robot.waitFor(robot.text(R.string.visit_open))
            click(R.string.visit_open)
            robot.waitFor(robot.text(R.string.visit_note))
            robot.waitFor(expected)
            assertTrue(model.snapshot.draft.text.isEmpty())
            assertTrue(model.snapshot.conversations.flatMap { it.messages }.none { it.text.contains(expected) })
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.provider.follows.isEmpty())
            assertNull(fixture.provider.lastRequest)
        }
    }

    @Test fun privateDictationCanBeCorrectedOrCancelledWithoutTouchingChat() {
        val (samples, expected) = recordedSpeech("voice/explain-atom.wav")
        val original = "Draft left in Assistant"
        val correction = "I want to understand how AI models work. OnlyHere789412"
        MemoryStore(fixture.context, database).use { store ->
            store.setGoalsEnabled(true)
            check(store.preferences.edit().putBoolean("screen-shield", true).commit())
        }
        // A connected test account makes accidental provider dispatch observable.
        fixture.install(saveKey = true, microphone = pacedMicrophone(samples))
        fixture.launch().use { scenario ->
            fun click(key: Int) = robot.click(robot.text(key))
            val model = checkNotNull(fixture.model)
            val field = robot.text(R.string.goal_new)
            robot.allowMicrophone(scenario)
            robot.waitFor(robot.text(R.string.composer_label))
            robot.edit(robot.text(R.string.composer_label), original)
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            robot.waitUntil { robot.secure(scenario) }
            dictate(model, samples, expected)
            assertEquals(original, model.snapshot.draft.text)
            scenario.recreate()
            robot.waitFor(robot.text(R.string.goal_private))
            robot.waitUntil { robot.secure(scenario) }
            assertEquals(expected, robot.field(field).text.toString())
            robot.reveal(robot.text(R.string.goal_cancel), forward = null)
            click(R.string.goal_cancel)
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            assertTrue(model.memoryStore.goalViews().isEmpty())
            assertEquals(original, model.snapshot.draft.text)
            newGoal()
            robot.waitFor(robot.text(R.string.goal_private))
            robot.edit(field, correction)
            click(R.string.composer_send)
            click(R.string.res_assistant)
            robot.waitFor(robot.text(R.string.composer_label))
            robot.waitUntil { model.memoryStore.goalViews().size == 1 }
            assertEquals(correction, model.memoryStore.goalViews().single().fact.text)
            assertEquals(original, model.snapshot.draft.text)
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.provider.follows.isEmpty())
            assertNull(fixture.provider.lastRequest)
            assertTrue(model.snapshot.conversations.flatMap { it.messages }.none {
                it.text.contains(expected) || it.text.contains(correction)
            })
            println("Voice input=GigaAM from paced PCM, provider calls=0, follow calls=0, saved goals=1")
        }
    }

    @Test fun anEmptyAssistantShowsOneProtectedResultWithoutSavingAnotherConversation() {
        val secret = "I want to understand how AI models work. PrivateHero843160"
        MemoryStore(fixture.context, database).use { store ->
            store.setGoalsEnabled(true)
            store.saveGoal(secret)
            check(store.preferences.edit().putBoolean("screen-shield", true).commit())
        }
        fixture.install(saveKey = false)
        val image = android.graphics.Bitmap.createBitmap(8, 8, android.graphics.Bitmap.Config.ARGB_8888)
        try {
            fixture.launch().use { scenario ->
                val host = com.alpha.assistant.surfaces.AssistantCapture
                val model = checkNotNull(fixture.model)
                robot.waitFor(secret)
                robot.waitUntil { robot.secure(scenario) }
                assertNull(robot.find(robot.text(R.string.desktop_prompt)))
                assertNull(robot.find(robot.text(R.string.res_connect)))
                assertTrue(model.snapshot.draft.text.isEmpty())
                assertTrue(model.snapshot.conversations.none { chat -> chat.messages.any { secret in it.text } })
                var token = ""
                scenario.onActivity { token = host.begin() }
                try {
                    scenario.onActivity {
                        host.updateScreen(token, com.alpha.assistant.data.ScreenContext(visibleText = secret))
                        host.updateScreenshot(token, image)
                    }
                    val blocked = checkNotNull(host.current)
                    assertTrue(blocked.screenDiscarded && blocked.screenshotDiscarded)
                    assertNull(blocked.screen)
                    assertNull(blocked.screenshot)
                } finally { scenario.onActivity { host.release(token) } }
                scenario.recreate()
                robot.waitFor(secret)
                robot.waitUntil { robot.secure(scenario) }
                newGoal()
                robot.waitFor(robot.text(R.string.goal_private))
                assertTrue(robot.secure(scenario))
                robot.edit(robot.text(R.string.goal_new), "Discard this private note. DraftC57219")
                robot.click(robot.text(R.string.goal_cancel))
                robot.waitGone(robot.text(R.string.goal_private))
                robot.click(robot.text(R.string.res_assistant))
                robot.waitFor(secret)
                robot.click(robot.text(R.string.res_memory))
                robot.waitFor(robot.text(R.string.goal_list))
                robot.click(robot.text(R.string.goal_list))
                // The record is also visible in Memory. Wait for the list before choosing it.
                robot.waitFor(robot.text(R.string.gp_summary))
                robot.waitFor(secret)
                robot.click(secret)
                // Opening a detail invalidates the list while it checks the current grant on IO.
                robot.waitFor(robot.text(R.string.goal_device))
                robot.waitFor(robot.text(R.string.goal_back))
                robot.reveal(robot.text(R.string.goal_controls))
                assertTrue(robot.secure(scenario))
                assertTrue(model.snapshot.draft.text.isEmpty())
                assertEquals(1, model.memoryStore.goalViews().size)
                assertEquals(0, fixture.provider.calls)
                assertTrue(fixture.provider.follows.isEmpty())
                assertNull(fixture.provider.lastRequest)
            }
        } finally { image.recycle() }
    }
}
