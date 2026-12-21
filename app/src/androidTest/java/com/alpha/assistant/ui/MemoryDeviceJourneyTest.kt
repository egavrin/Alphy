package com.alpha.assistant.ui

import android.Manifest
import android.content.ContentValues
import android.os.Environment
import android.provider.MediaStore
import android.content.pm.PackageManager
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.memory.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only a disposable, offline emulator with its emulated camera and synthetic gRPC microphone. */
@SeparateDeviceSet("dedicated emulator with synthetic microphone input and camera scene")
class MemoryDeviceJourneyTest {
    private val fixture = ShellFixture("local-media")
    private val robot = ShellRobot("local-media")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val page get() = checkNotNull(fixture.model).memoryPage
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun wait(id: Int) = robot.waitFor(robot.text(id))
    private fun reveal(id: Int) = robot.reveal(robot.text(id), forward = null)
    private fun tap(id: Int) { reveal(id); click(id) }
    private val dir get() = File(fixture.context.getExternalFilesDir(null), "resonance")

    private fun requireEmulated(permission: String) {
        check(robot.shell("getprop ro.kernel.qemu").trim() == "1")
        check(robot.shell("settings get global airplane_mode_on").trim() == "1")
        check(fixture.context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED)
        fixture.install(saveKey = false)
    }

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteSharedPreferences("private-settings-$database")
        File(dir, "input.sent").delete()
    }

    /** Control for microphone transport variation. The harness supplies a known synthetic mono WAV. */
    @Test fun savedSpeechReopensWithTheSameSourceAndStep() {
        requireEmulated(Manifest.permission.RECORD_AUDIO)
        check(InstrumentationRegistry.getArguments().getString("syntheticMicrophone") == "true")
        val audio = File(dir, "synthetic-goal.wav").readBytes()
        assertEquals("cbd25089e789346c895fde39b8e0f7326b254175a0439a2412ba35c9cdcd1b56",
            java.security.MessageDigest.getInstance("SHA-256").digest(audio).joinToString("") { "%02x".format(it) })
        repeat(3) {
            val name = "voice-source-${java.util.UUID.randomUUID()}.db"
            try {
                val pending = MemoryStore(fixture.context, name).use { store ->
                    store.capture("Synthetic goal", "audio/wav", audio, MemoryAccess())
                }
                val processed = MemoryStore(fixture.context, name).use { store ->
                    val saved = store.list().single()
                    assertEquals(pending, saved)
                    assertArrayEquals(audio, store.original(saved))
                    kotlinx.coroutines.runBlocking { store.processSource(saved, classify = true) }
                }
                MemoryStore(fixture.context, name).use { store ->
                    val saved = store.list().single()
                    assertEquals(processed, saved)
                    assertEquals(Processing.READY, saved.details.processing)
                    assertEquals(RecordType.GOAL, saved.details.type)
                    assertTrue(saved.details.inferred)
                    assertTrue(saved.details.steps.single().label.contains("берег", ignoreCase = true))
                    assertNull(saved.details.commitment)
                    assertArrayEquals(audio, store.original(saved))
                    val recalled = kotlinx.coroutines.runBlocking {
                        store.recall("What is my goal?", MemoryAccess(), semantic = false)
                    }
                    assertEquals(saved.id, recalled.single().record.id)
                    store.delete(saved.id, saved.revision)
                    assertTrue(store.list().isEmpty())
                }
            } finally { fixture.context.deleteDatabase(name) }
        }
    }

    @Test fun cancelRecordTranscribePlayAndRecall() {
        requireEmulated(Manifest.permission.RECORD_AUDIO)
        check(InstrumentationRegistry.getArguments().getString("syntheticMicrophone") == "true")
        fixture.launch().use { scenario ->
            click(R.string.composer_add_context)
            click(R.string.vault_save_local)
            click(R.string.memory_capture_audio_title)
            click(R.string.memory_capture_audio_start)
            wait(R.string.memory_capture_audio_recording)
            click(R.string.memory_cancel)
            wait(R.string.memory_empty)
            assertTrue(page.facts!!.isEmpty())
            click(R.string.vault_options)
            click(R.string.vault_preferences)
            click(R.string.vault_group)
            robot.waitUntil { page.grouping }
            robot.back()
            click(R.string.res_list_menu)
            click(R.string.memory_capture_audio_title)
            click(R.string.memory_capture_audio_start)
            wait(R.string.memory_capture_audio_recording)
            robot.captureStep("voice-ready")
            robot.waitUntil(25_000) { File(dir, "input.sent").exists() }
            click(R.string.memory_capture_audio_keep)
            robot.waitUntil(30_000) { page.facts?.singleOrNull()?.details?.processing?.let { it != Processing.PENDING } == true }
            val row = page.facts!!.single()
            robot.captureStep("voice-saved")
            assertEquals(Processing.READY, row.details.processing)
            assertTrue("The synthetic goal was not transcribed", row.text.contains("цель", true) && row.text.contains("рисова", true))
            assertEquals(RecordType.GOAL, row.details.type)
            assertTrue(row.details.inferred)
            assertNull(row.details.commitment)
            assertEquals(Origin.RECORDING, row.details.origin)
            assertEquals("audio/wav", row.attachment?.mime)
            val original = checkNotNull(fixture.model).memoryStore.original(row)
            assertTrue(original.size > 32000)
            robot.reveal(robot.text(R.string.memory_capture_play))
            click(R.string.memory_capture_play)
            wait(R.string.memory_capture_stop_playback)
            robot.captureStep("voice-playback")
            click(R.string.memory_capture_stop_playback)
            wait(R.string.memory_capture_play)
            assertNull(robot.find(robot.text(R.string.memory_capture_play_failed)))
            scenario.recreate()
            wait(R.string.res_ask_record)
            click(R.string.res_ask_record)
            robot.edit(robot.text(R.string.composer_label), "What is my goal?")
            click(R.string.composer_send)
            wait(R.string.res_local_source)
            robot.captureStep("voice-recall")
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.store.load().conversations.isEmpty())
        }
        MemoryStore(fixture.context, database).use { store ->
            assertEquals(RecordType.GOAL, store.list().single().details.type)
        }
    }

    /** One offline day. Only the earlier project and decision are pre-existing, dated fixtures. */
    @Test fun spokenGoalDocumentProjectAndTrip() {
        requireEmulated(Manifest.permission.RECORD_AUDIO)
        check(InstrumentationRegistry.getArguments().getString("syntheticMicrophone") == "true")
        val key = java.util.UUID.randomUUID().toString()
        val project = "Shoreline atlas"
        val decision = "Use offline tiles for the atlas"
        val trip = "Pack the atlas for the coastal train trip"
        val before = System.currentTimeMillis() - 46 * MemoryAgenda.DAY
        val source = MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(project, details = MemoryDetails(MemoryArea.WORK, RecordType.PROJECT,
                entityId = key, observedAt = before - MemoryAgenda.DAY))
            store.saveExplicitFact(decision, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION,
                entityId = key, observedAt = before))
        }
        val resolver = fixture.context.contentResolver
        val name = "Coastal workshop.pdf"
        val uri = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        val bytes = robot.instrumentation.context.assets.open("memory/Workshop.pdf").use { it.readBytes() }
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { it.write(bytes) }
            check(resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
            fixture.launch().use { scenario ->
                fun home() {
                    if (page.selectedId != null) {
                        robot.back()
                        robot.waitUntil { page.selectedId == null }
                    }
                    if (page.area != null) {
                        robot.back()
                        robot.waitUntil { page.area == null }
                    }
                    reveal(R.string.res_your_memory)
                }
                click(R.string.res_memory)
                click(R.string.vault_options)
                click(R.string.vault_preferences)
                tap(R.string.vault_group)
                robot.waitUntil { page.grouping }
                robot.back()
                tap(R.string.res_list_menu)
                click(R.string.memory_capture_audio_title)
                click(R.string.memory_capture_audio_start)
                wait(R.string.memory_capture_audio_recording)
                robot.captureStep("voice-ready")
                robot.waitUntil(25_000) { File(dir, "input.sent").exists() }
                click(R.string.memory_capture_audio_keep)
                robot.waitUntil(40_000) { page.facts?.any { it.details.origin == Origin.RECORDING &&
                    it.details.processing != Processing.PENDING } == true && !page.busy }
                val voice = page.facts!!.single { it.details.origin == Origin.RECORDING }
                robot.captureStep("story-goal")
                assertEquals(Processing.READY, voice.details.processing)
                assertEquals(RecordType.GOAL, voice.details.type)
                assertTrue(voice.details.inferred && voice.details.steps.size == 1)
                assertNull(voice.details.commitment)
                tap(R.string.memory_edit)
                tap(R.string.vault_confirmed)
                tap(R.string.memory_save)
                robot.waitUntil { page.facts?.any { it.id == voice.id && it.details.confirmed } == true && !page.busy }
                assertFalse(page.facts!!.single { it.id == voice.id }.details.inferred)
                home()

                tap(R.string.res_list_menu)
                click(R.string.res_import_short)
                robot.waitUntil(20_000) { robot.find(name) != null }
                robot.click(name)
                robot.waitUntil(35_000) { page.facts?.any { it.attachment?.name == name &&
                    it.details.processing == Processing.READY } == true }
                val file = page.facts!!.single { it.attachment?.name == name }
                assertArrayEquals(bytes, page.store.original(file))
                assertEquals(2, file.attachment?.pages?.size)
                robot.captureStep("story-document")
                tap(R.string.res_ask_record)
                robot.edit(robot.text(R.string.composer_label), "When is the second session?")
                click(R.string.composer_send)
                wait(R.string.res_local_source)
                assertEquals(2, page.question!!.passages.first().page)
                click(R.string.res_local_source)
                wait(R.string.res_ask_record)
                assertEquals(2, page.selectedPage)
                robot.captureStep("story-page")
                home()
                scenario.recreate()

                tap(R.string.vault_work)
                robot.reveal(project, forward = null)
                robot.click(project)
                tap(R.string.res_ask_record)
                tap(R.string.vault_link_search)
                robot.edit(robot.text(R.string.composer_label), "Какое решение приняли для atlas?")
                click(R.string.composer_send)
                wait(R.string.res_local_source)
                val result = page.question!!.passages.first()
                assertEquals(source.id, result.record.id)
                assertEquals(before, result.record.details.observedAt)
                assertTrue(result.passage.contains(decision))
                val cited = page.question!!.passages
                assertTrue(cited.all { it.record.details.entityId == key })
                val originDate = java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM,
                    fixture.context.resources.configuration.locales[0]).format(java.util.Date(before))
                robot.waitUntil { robot.texts().any { originDate in it } }
                if (cited.size > 1) {
                    assertNull(robot.find(robot.text(R.string.res_local_record)))
                    robot.waitFor(robot.text(R.string.vault_source_count, cited.size))
                }
                robot.captureStep("story-decision")
                click(R.string.res_local_source)
                wait(R.string.res_ask_record)
                assertEquals(source.id, page.selectedId)
                home()

                tap(R.string.vault_life)
                tap(R.string.res_list_menu)
                click(R.string.vault_event)
                robot.edit(robot.text(R.string.memory_text), trip)
                robot.hideKeyboard(scenario)
                tap(R.string.vault_set_due)
                repeat(2) { robot.click(fixture.context.getString(android.R.string.ok)) }
                robot.waitUntil { page.draft?.due != null }
                tap(R.string.memory_save)
                robot.waitUntil { !page.busy && page.facts?.any { it.text == trip } == true }
                val planned = page.facts!!.single { it.text == trip }
                assertEquals(MemoryArea.LIFE, planned.details.area)
                assertTrue(planned.details.confirmed)
                assertNotNull(planned.details.commitment?.dueAt)
                home()
                tap(R.string.vault_coming)
                robot.waitFor(trip)
                robot.captureStep("story-plan")
                tap(R.string.vault_snooze)
                robot.waitUntil { page.facts?.any { it.id == planned.id && it.details.commitment?.nextCheck != null } == true }
                robot.captureStep("story-snoozed")
                assertTrue(MemoryAgenda.due(page.facts!!, System.currentTimeMillis(), java.time.ZoneId.systemDefault()).isEmpty())
                assertEquals(0, fixture.provider.calls)
                assertTrue(fixture.store.load().conversations.isEmpty())
            }
            MemoryStore(fixture.context, database).use { store ->
                val all = store.list()
                assertEquals(5, all.size)
                assertArrayEquals(bytes, store.original(all.single { it.attachment?.name == name }))
                assertTrue(store.original(all.single { it.details.origin == Origin.RECORDING }).size > 32000)
                assertNotNull(all.single { it.text == trip }.details.commitment?.nextCheck)
            }
        } finally { resolver.delete(uri, null, null) }
    }

    @Test fun cameraCancellationAndDurableOriginal() {
        requireEmulated(Manifest.permission.CAMERA)
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            wait(R.string.memory_empty)
            fun open() {
                click(R.string.res_list_menu)
                click(R.string.memory_capture_camera_title)
                wait(R.string.camera_shutter)
            }
            open()
            click(R.string.cancel)
            wait(R.string.memory_empty)
            assertTrue(page.facts!!.isEmpty())
            open()
            click(R.string.camera_shutter)
            wait(R.string.tool_camera_keep)
            robot.captureStep("camera-review")
            click(R.string.tool_camera_keep)
            robot.waitUntil(45_000) { page.facts?.singleOrNull()?.details?.processing?.let { it != Processing.PENDING } == true }
            val row = page.facts!!.single()
            assertEquals(Origin.CAMERA, row.details.origin)
            assertTrue(row.hasOriginal)
            val bytes = page.store.original(row)
            assertTrue(bytes.size > 100 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte())
            scenario.recreate()
            robot.waitFor(row.title)
            robot.captureStep("camera-saved")
            assertEquals(0, fixture.provider.calls)
            assertTrue(row.details.processing == Processing.READY && row.details.inferred ||
                row.details.processing == Processing.UNAVAILABLE && row.attachment!!.text.isEmpty())
            click(R.string.memory_delete)
            wait(R.string.memory_delete_title)
            click(R.string.memory_delete)
            wait(R.string.memory_empty)
            assertThrows(MemoryStoreException::class.java) { page.store.original(row) }
        }
    }
}
