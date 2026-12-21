package com.alpha.assistant.ui

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import com.alpha.assistant.R
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.outputAudio
import com.alpha.assistant.memory.MemoryKind
import com.alpha.assistant.memory.MemoryStore
import com.alpha.assistant.memory.original
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Separate runs use a fresh emulator with the real picker, network, permission and Fold settings. */
@SeparateDeviceSet("dedicated API 36 Fold emulator with the default Android document picker")
class ResonanceDeviceWorkflowTest {
    private val fixture = ShellFixture("resonance-device")
    private val robot = ShellRobot("resonance-device")
    private val context = fixture.context
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val composer get() = robot.text(R.string.composer_label)
    private val russian get() = context.resources.configuration.locales[0].language == "ru"
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun waitFor(id: Int) = robot.waitFor(robot.text(id))
    @After fun remove() {
        fixture.remove()
        context.deleteDatabase(database)
    }

    @Test fun shareNothingWhenTheMicrophoneAndNetworkAreUnavailable() {
        assertEquals(PackageManager.PERMISSION_DENIED, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO))
        fixture.install(saveKey = false)
        val note = "Office hours\nTuesday at four."
        MemoryStore(context, database).use { it.saveExplicitFact(note) }
        fixture.launch().use { scenario ->
            waitFor(R.string.res_offline)
            click(R.string.composer_voice)
            waitFor(R.string.voice_mic_permission)
            waitFor(R.string.voice_android_settings)
            assertNull("Android refuses a new prompt after a permanent denial", robot.find(robot.text(R.string.voice_mic_allow)))
            robot.assertTarget(composer)
            robot.captureStep("permission-offline")
            robot.edit(composer, "Keep this draft offline")
            robot.hideKeyboard(scenario)
            click(R.string.res_memory)
            robot.edit(robot.text(R.string.res_search_memory), "Tuesday")
            robot.click("Office hours")
            robot.waitFor("Tuesday at four.")
            robot.captureStep("offline-record")
            click(R.string.res_ask_record)
            robot.edit(composer, "When are office hours?")
            click(R.string.composer_send)
            waitFor(R.string.res_local_source)
            robot.waitFor("Tuesday at four.")
            robot.captureStep("offline-answer")
            assertEquals(0, fixture.provider.calls)
            click(R.string.res_local_cancel)
            robot.waitGone(robot.text(R.string.res_local_cancel))
            assertEquals("Keep this draft offline", checkNotNull(fixture.model).snapshot.draft.text)
            robot.captureStep("offline-draft")
            assertEquals("Keep this draft offline", robot.field(composer).text.toString())
            scenario.recreate()
            robot.waitFor(robot.text(R.string.res_offline))
            assertEquals("Keep this draft offline", robot.field(composer).text.toString())
        }
    }

    private fun display(state: Int) {
        robot.shell("cmd device_state state $state")
        val size = if (state == 0) "1080x2424" else "2076x2152"
        robot.waitUntil(20_000) {
            robot.shell("cmd device_state print-state").trim() == state.toString() && size in robot.shell("wm size")
        }
        // Closing the cover can turn the display off and pause the activity.
        robot.shell("input keyevent KEYCODE_WAKEUP")
        robot.shell("wm dismiss-keyguard")
    }

    @Test fun unfoldWhileSpeakingThenInterruptAndReturnToTheSameChat() {
        check(robot.shell("getprop ro.kernel.qemu").trim() == "1")
        check(robot.shell("cmd device_state print-state").trim() == "0")
        val audio = FakeLiveAudio()
        val socket = FakeLiveTransport()
        fixture.seedChat("lesson", "Moon phases", "Can we explore the Moon?", selected = true)
        fixture.install(liveVoice = fixture.liveVoice(socket, audio))
        fixture.launch().use { scenario ->
            robot.allowMicrophone(scenario)
            robot.waitFor("Can we explore the Moon?")
            val model = checkNotNull(fixture.model)
            click(R.string.live_voice)
            robot.waitUntil { socket.types().count { it == "session.start" } == 1 }
            socket.emit(LIVE_STARTED)
            waitFor(R.string.live_voice_listening)
            audio.playbackActive = true
            socket.emit(outputAudio(1))
            scenario.onActivity { audio.playbackLevel = .12f }
            waitFor(R.string.live_voice_speaking)
            val flushes = audio.flushes.get()
            robot.captureStep("voice-cover")
            try {
                display(2)
                waitFor(R.string.live_voice_speaking)
                robot.captureStep("voice-expanded")
                assertTrue(model.liveVoice.active)
                assertEquals(0, socket.closes.get())
                assertEquals(flushes, audio.flushes.get())
                click(R.string.res_voice_interrupt)
                waitFor(R.string.live_voice_listening)
                assertTrue(audio.flushes.get() > flushes)
                assertFalse(model.liveVoice.playbackAudible)
                click(R.string.res_type)
                robot.edit(composer, "Show me the next phase.")
                click(R.string.live_voice_end)
                robot.waitFor("Can we explore the Moon?")
                assertEquals("Show me the next phase.", robot.field(composer).text.toString())
                robot.captureStep("voice-expanded-text")
            } finally { display(0) }
            robot.waitFor("Can we explore the Moon?")
            assertEquals("lesson", model.snapshot.selectedId)
            assertEquals("Show me the next phase.", robot.field(composer).text.toString())
        }
    }

    @Test fun foldAndUnfoldKeepTheSelectionAndUnsentText() {
        check(robot.shell("getprop ro.kernel.qemu").trim() == "1")
        check(robot.shell("cmd device_state print-state").trim() == "0")
        fixture.install()
        val draft = "Tell me about the next session"
        MemoryStore(context, database).use { it.saveExplicitFact("Workshop plan\nDoors open at ten.") }
        fixture.launch().use { scenario ->
            fun change(state: Int) {
                display(state)
                robot.waitUntil(20_000) {
                    robot.find(robot.text(R.string.res_workspace)) != null &&
                        (robot.composedBoundsOrNull(scenario, "home-rail") != null) == (state == 2)
                }
            }
            robot.edit(composer, draft)
            robot.hideKeyboard(scenario)
            click(R.string.res_memory)
            robot.click("Workshop plan")
            robot.waitFor("Doors open at ten.")
            robot.captureStep("fold-cover")
            try {
                change(2)
                robot.waitFor("Doors open at ten.")
                robot.captureStep("fold-expanded")
                click(R.string.res_assistant)
                assertEquals(draft, robot.field(composer).text.toString())
                robot.captureStep("fold-draft")
            } finally { change(0) }
            assertEquals(draft, robot.field(composer).text.toString())
            assertEquals(0, fixture.provider.calls)
            robot.captureStep("fold-return")
        }
    }

    @Test fun navigateAConversationAndReopenItsSource() {
        val subject = if (russian) "Встреча в библиотеке" else "Library workshop"
        val body = if (russian) "В субботу в 10 утра. Вход со стороны сада. Возьмите карандаш и блокнот." else
            "Saturday at 10 AM. Enter through the garden gate. Bring a pencil and a notebook."
        val question = if (russian) "Что взять в библиотеку в субботу?" else "What should I bring to the library on Saturday?"
        val response = if (russian) "Для набросков подойдут блокнот и мягкий карандаш. Ещё можно взять ластик." else
            "For a sketching workshop, a notebook and a soft pencil are a good start. You might also bring an eraser."
        val chat = FixtureProvider(response)
        MemoryStore(context, database).use { store ->
            store.saveExplicitFact(if (russian) "Как я учусь\nСначала покажи пример." else
                "Learning preferences\nShow me a worked example first.", MemoryKind.PREFERENCE)
            store.saveExplicitFact(if (russian) "Ежегодный осмотр\nВопросы для врача записаны в блокноте." else
                "Annual health check\nI wrote my questions for the doctor in my notebook.", MemoryKind.HEALTH)
            store.saveExplicitFact("$subject\n$body")
        }
        fixture.install(chat = chat)
        fixture.launch().use { scenario ->
            waitFor(R.string.desktop_prompt)
            robot.captureStep("welcome")
            robot.edit(composer, question)
            click(R.string.composer_send)
            robot.waitFor(response)
            robot.hideKeyboard(scenario)
            robot.captureStep("assistant")
            click(R.string.res_memory)
            robot.waitFor(subject)
            robot.captureStep("records")
            robot.click(subject)
            robot.waitFor(body)
            robot.captureStep("source")
            click(R.string.res_ask_record)
            robot.edit(composer, question)
            click(R.string.composer_send)
            waitFor(R.string.res_local_source)
            robot.waitFor(body)
            robot.captureStep("local-answer")
            click(R.string.res_local_source)
            robot.waitFor(body)
            click(R.string.res_workspace)
            waitFor(R.string.desktop_grid_title)
            robot.captureStep("saved")
            click(R.string.res_assistant)
            robot.waitFor(response)
            assertEquals(1, chat.calls)
        }
    }

    @Test fun paperclipToAndroidPickerToSearchAndRemoval() {
        val resolver = context.contentResolver
        val name = "Workshop.pdf"
        val source = checkNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            robot.instrumentation.context.assets.open("memory/Workshop.pdf").use { input ->
                checkNotNull(resolver.openOutputStream(source)).use { output -> input.copyTo(output) }
            }
            check(resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null) == 1)
            fixture.install(saveKey = false)
            fixture.launch().use { scenario ->
                waitFor(R.string.composer_label)
                click(R.string.composer_add_context)
                robot.reveal(robot.text(R.string.res_import_doc))
                robot.captureStep("attach-document")
                click(R.string.res_import_doc)
                robot.waitUntil(20_000) { robot.find(name) != null }
                robot.click(name)
                waitFor(R.string.res_import_review)
                waitFor(R.string.res_file_preview)
                assertTrue(robot.field(robot.text(R.string.res_document_summary)).text.contains("workshop"))
                robot.captureStep("review-document")
                robot.reveal(robot.text(R.string.memory_save))
                click(R.string.memory_save)
                waitFor(R.string.res_import_success)
                robot.waitFor(name)
                val page = checkNotNull(fixture.model).memoryPage
                val record = checkNotNull(page.facts?.single())
                val file = checkNotNull(record.attachment)
                assertEquals(2, file.pages.size)
                MemoryStore(context, database).use { reopened ->
                    val original = robot.instrumentation.context.assets.open("memory/Workshop.pdf").use { it.readBytes() }
                    assertArrayEquals(original, reopened.original(record))
                }
                val document = Uri.parse(file.uri)
                assertTrue(resolver.persistedUriPermissions.any { it.uri == document && it.isReadPermission })
                checkNotNull(resolver.openInputStream(document)).use { input ->
                    assertArrayEquals(robot.instrumentation.context.assets.open("memory/Workshop.pdf").use { it.readBytes() }, input.readBytes())
                }
                scenario.recreate()
                waitFor(R.string.res_ask_record)
                robot.captureStep("saved-document")
                click(R.string.res_ask_record)
                robot.edit(composer, "When is the second session?")
                click(R.string.composer_send)
                waitFor(R.string.res_local_source)
                robot.waitUntil { robot.texts().any { "The second session starts after lunch." in it } }
                robot.captureStep("document-answer")
                click(R.string.res_local_source)
                waitFor(R.string.res_ask_record)
                assertEquals(2, page.selectedPage)
                robot.reveal(context.getString(R.string.vault_page, 2))
                robot.waitUntil { robot.texts().any { "The second session starts after lunch." in it } }
                robot.captureStep("linked-document-page")
                if (robot.find(robot.text(R.string.res_memory_back)) != null) click(R.string.res_memory_back)
                robot.edit(robot.text(R.string.res_search_memory), "lunch")
                robot.click(name)
                robot.reveal(robot.text(R.string.res_read_full))
                click(R.string.res_read_full)
                robot.waitUntil { robot.texts().any { "The second session starts after lunch." in it } }
                robot.reveal(robot.text(R.string.memory_delete))
                click(R.string.memory_delete)
                waitFor(R.string.memory_delete_title)
                click(R.string.memory_delete)
                waitFor(R.string.memory_empty)
                assertFalse(resolver.persistedUriPermissions.any { it.uri == document })
                assertEquals(0, fixture.provider.calls)
            }
        } finally { resolver.delete(source, null, null) }
    }
}
