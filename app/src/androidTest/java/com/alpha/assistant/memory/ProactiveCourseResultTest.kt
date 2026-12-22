package com.alpha.assistant.memory

import android.app.NotificationManager
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.store.MyMap
import java.io.File
import java.security.MessageDigest
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only a disposable UI run can seed these two courses. A read phase never calls the job or opens the UI. */
@SeparateDeviceSet("offline emulator and explicit proactiveCourse phase")
class ProactiveCourseResultTest {
    private val app = InstrumentationRegistry.getInstrumentation().targetContext
    private val marker = File(app.noBackupFilesDir, "qa-course-identity")
    private val title = "Groups of three"
    private val outline = "Outline without a lesson"

    @Test fun checkOnDevice() {
        val arg = InstrumentationRegistry.getArguments().getString("proactiveCourse")
        assumeTrue(arg != null)
        val phase = checkNotNull(arg)
        require(Build.FINGERPRINT.contains("sdk_gphone") && app.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(app.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        CourseStore(app).use { courses ->
            if (phase == "seed") {
                require(courses.courses().isEmpty() && !marker.exists())
                courses.practiceFixture(outline, outlineOnly = true)
                courses.practiceFixture(title)
                return
            }
            val course = courses.courses().single { it.setup.topic == title }
            val other = courses.courses().single { it.setup.topic == outline }
            assertNull(courses.slide(other.id, "divisible"))
            assertTrue(courses.answers(other.id).isEmpty())
            assertTrue(MyMap(File(app.filesDir, "alpha.db-my-map")).stars().isEmpty())
            MemoryStore(app).use { store ->
                require(store.goalsEnabled() && store.spaces().single().id == SELF)
                // Inspect the encrypted row before any projection can reconcile state.
                val rows = store.read {
                    db.rawQuery("SELECT id,payload FROM memory_goals", null).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                val id = cursor.getString(0)
                                add(JSONObject(keys.open("goal:$id", cursor.getBlob(1)).decodeToString()))
                            }
                        }
                    }
                }
                val state = rows.single { it.getString("courseId") == course.id }
                val history = state.getJSONArray("receipts")
                val ready = List(history.length()) { history.getJSONObject(it) }.filter { it.getString("event") == "ready" }
                if (phase == "waiting") {
                    assertTrue(ready.isEmpty())
                    assertFalse(course.progress.isComplete)
                    assertFalse(state.has("artifact"))
                    assertNull(store.nextGoalDelay())
                    return
                }
                require(phase in setOf("prepared", "replay", "finished", "outline"))
                assertTrue(course.progress.isComplete)
                val attempts = courses.answers(course.id)
                assertEquals(listOf(false, false, true), attempts.map { it.correct })
                assertEquals(1, ready.size)
                val result = ready.single()
                assertEquals("COURSE", result.getString("capability"))
                assertEquals("COURSE_COMPLETION", result.getString("trigger"))
                assertEquals(SELF, result.getString("owner"))
                assertEquals("EXPLICIT_COURSE_GOAL", result.getString("approval"))
                assertEquals("READY", result.getString("status"))
                assertEquals(2, state.getInt("mistakes"))
                // These bytes must already form a playable exercise, before an app projection or UI call.
                val saved = checkNotNull(CoursePractice.read(state)).steps.single()
                assertEquals("Which number is a multiple of three?", saved.question)
                assertEquals(listOf("Ten", "Twelve", "Fourteen"), saved.choices)
                assertEquals("Twelve", saved.answer)
                assertEquals("Count in groups of three.", saved.hint)
                assertEquals("Four groups of three make twelve.", saved.explanation)
                assertTrue(saved.source.contains(title))
                assertEquals(state.getString("hash"), result.getString("hash"))
                assertEquals(course.id, result.getString("courseId"))
                assertEquals(course.outlineRevision, result.getLong("outlineRevision"))
                assertEquals(course.revision, result.getLong("courseRevision"))
                assertEquals(state.getLong("revision"), result.getLong("revision"))
                val artifact = result.getString("artifact")
                assertEquals(artifact, state.getString("artifact"))
                val digest = MessageDigest.getInstance("SHA-256").digest(artifact.toByteArray()).joinToString("") { "%02x".format(it) }
                if (phase == "prepared") {
                    require(!marker.exists())
                    marker.writeText(digest)
                } else assertEquals(marker.readText(), digest)
                val views = store.goalViews()
                val practice = views.single { it.fact.text.contains("CourseZ47291") }
                assertEquals(artifact, practice.artifact)
                val question = checkNotNull(practice.lesson).steps.single()
                assertEquals("Twelve", question.answer)
                assertEquals(3, question.choices.size)
                assertEquals(if (phase in listOf("finished", "outline")) GoalStatus.DONE else GoalStatus.READY, practice.status)
                if (phase == "outline") {
                    val pending = rows.single { it.getString("courseId") == other.id }
                    assertFalse(pending.has("artifact"))
                    assertNotEquals("READY", pending.getString("status"))
                    assertEquals(2, views.size)
                    assertNull(views.single { it.fact.id != practice.fact.id }.lesson)
                    assertNull(store.nextGoalDelay())
                    check(marker.delete())
                }
                assertTrue(app.getSystemService(NotificationManager::class.java).activeNotifications.isEmpty())
                assertTrue(MyMap(File(app.filesDir, "alpha.db-my-map")).stars().isEmpty())
                println("Phase=$phase result=$digest ready=1 attempts=3 mapStars=0")
            }
        }
    }
}
