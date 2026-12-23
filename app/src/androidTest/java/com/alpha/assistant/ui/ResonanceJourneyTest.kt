package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.memory.MemoryArea
import com.alpha.assistant.memory.MemoryDetails
import com.alpha.assistant.memory.MemoryStore
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Only synthetic inputs. Cloud responses and delays come from ShellFixture. */
class ResonanceJourneyTest {
    private val fixture = ShellFixture("resonance-journeys")
    private val robot = ShellRobot("resonance-journeys")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun waitFor(id: Int) = robot.waitFor(robot.text(id))
    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
    }

    @Test fun noKeyRequiredToExploreAndKeepADraft() {
        fixture.install(saveKey = false, onboarding = true)
        fixture.launch().use { scenario ->
            waitFor(R.string.composer_label)
            waitFor(R.string.res_connect)
            robot.captureStep("first-launch")
            val menu = generateSequence(robot.waitFor(robot.text(R.string.menu))) { it.parent }.first { it.isClickable }
            assertTrue("Menu must name its action. Found " + menu.actionList.map { it.label }, menu.actionList.any {
                it.id == android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK &&
                    it.label?.toString() == robot.text(R.string.res_history)
            })
            robot.openSettings(scenario, R.string.res_privacy)
            waitFor(R.string.res_privacy_missing)
            robot.reveal(robot.text(R.string.res_device_scope))
            robot.captureStep("privacy")
            robot.back()
            robot.back()
            robot.edit(robot.text(R.string.composer_label), "Keep this thought")
            if (robot.find(robot.text(R.string.res_workspace)) == null) robot.back()
            click(R.string.res_workspace)
            waitFor(R.string.desktop_grid_title)
            waitFor(R.string.desktop_empty)
            robot.captureStep("workspace")
            click(R.string.res_memory)
            waitFor(R.string.memory_empty)
            scenario.recreate()
            waitFor(R.string.memory_empty)
            click(R.string.res_assistant)
            assertEquals("Keep this thought", robot.field(robot.text(R.string.composer_label)).text.toString())
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun aCancelledTurnCanContinueInTheSameConversation() {
        fixture.install()
        fixture.provider.gate = CompletableDeferred()
        fixture.launch().use {
            val composer = robot.text(R.string.composer_label)
            robot.edit(composer, "Help me plan the afternoon.")
            click(R.string.composer_send)
            robot.waitUntil { fixture.provider.calls == 1 }
            waitFor(R.string.composer_stop)
            robot.captureStep("preparing")
            click(R.string.composer_stop)
            robot.waitUntil { fixture.model?.activeConversationId == null }
            fixture.provider.gate?.complete(Unit)
            robot.edit(composer, "Find a quiet hour.")
            click(R.string.composer_send)
            robot.waitFor("Fixture response")
            robot.waitFor("Help me plan the afternoon.")
            assertEquals(1, fixture.model?.snapshot?.conversations?.size)
            assertEquals(1, fixture.model?.snapshot?.selected?.messages?.count { it.status == "cancelled" })
            robot.captureStep("conversation")
        }
    }

    @Test fun localMemoryQuestionShowsItsSourceAndNeverCallsAProvider() {
        val fact = "The garden gate opens at noon."
        MemoryStore(fixture.context, database).use { it.saveExplicitFact(fact) }
        fixture.install()
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            robot.waitFor(fact)
            robot.edit(robot.text(R.string.res_search_memory), "garden")
            robot.click(fact)
            waitFor(R.string.res_ask_record)
            robot.captureStep("memory-detail")
            click(R.string.res_ask_record)
            robot.edit(robot.text(R.string.composer_label), "Who painted the ceiling?")
            click(R.string.composer_send)
            waitFor(R.string.res_local_empty)
            assertNull(robot.find(robot.text(R.string.res_local_source)))
            val question = "When does the garden gate open?"
            robot.edit(robot.text(R.string.composer_label), question)
            click(R.string.composer_send)
            robot.waitFor(fact)
            waitFor(R.string.res_local_source)
            scenario.recreate()
            robot.waitFor(fact)
            assertEquals(0, fixture.provider.calls)
            assertFalse(fixture.store.load().toString().contains(fact))
            assertFalse(fixture.store.load().toString().contains(question))
            robot.captureStep("grounded-answer")
            click(R.string.res_local_source)
            click(R.string.memory_delete)
            waitFor(R.string.memory_delete_title)
            click(R.string.memory_delete)
            waitFor(R.string.memory_empty)
            click(R.string.res_assistant)
            assertNull(robot.find(fact))
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun aQuestionFromTheMemoryHomeSearchesEachArea() {
        val fact = "The Harbor project uses the north dock."
        MemoryStore(fixture.context, database).use { it.saveExplicitFact(fact, details = MemoryDetails(MemoryArea.WORK, confirmed = true)) }
        fixture.install()
        fixture.launch().use {
            click(R.string.res_memory)
            robot.reveal(robot.text(R.string.res_try_local))
            click(R.string.res_try_local)
            robot.edit(robot.text(R.string.composer_label), "Which dock does the Harbor project use?")
            click(R.string.composer_send)
            waitFor(R.string.res_local_source)
            robot.waitFor(fact)
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun reviewingOneReplyRequiresTheCurrentDraftAndASeparateSend() {
        val fact = "On Fridays I study at the public library."
        MemoryStore(fixture.context, database).use { it.saveExplicitFact(fact) }
        fixture.install()
        fixture.launch().use { scenario ->
            val field = robot.text(R.string.composer_label)
            robot.edit(field, fact)
            robot.hideKeyboard(scenario)
            fun review() {
                click(R.string.composer_add_context)
                robot.reveal(robot.text(R.string.res_review_memory))
                click(R.string.res_review_memory)
                robot.waitUntil(30_000) { robot.find(robot.text(R.string.res_review_send)) != null }
                robot.waitFor(robot.text(R.string.res_review_service, "OpenAI"))
                robot.waitFor(fact)
                assertEquals(0, fixture.provider.calls)
            }
            review()
            robot.captureStep("sharing-review")
            click(R.string.cancel)
            robot.waitGone(robot.text(R.string.res_review_send))
            assertEquals(fact, robot.field(field).text.toString())
            review()
            click(R.string.res_review_send)
            robot.waitFor("Fixture response")
            assertEquals(1, fixture.provider.calls)
            assertFalse(checkNotNull(fixture.provider.lastRequest).search)
            assertEquals(1, fixture.model?.snapshot?.selected?.messages?.count { it.memoryIds.isNotEmpty() })
        }
    }

    @Test fun documentReviewKeepsItsSourceThroughEditExportAndDelete() {
        val content = "Library workshop\nDoors open at 10 AM.\nBring a pencil."
        val context = fixture.context
        val directory = java.io.File(context.filesDir, "shared-images").apply { mkdirs() }
        val file = java.io.File.createTempFile("workshop", ".txt", directory).apply { writeText(content) }
        val exported = java.io.File.createTempFile("export", ".txt", directory)
        fun uri(target: java.io.File) = androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.chat-camera", target)
        fixture.install(saveKey = false)
        try {
            fixture.launch().use { scenario ->
                click(R.string.res_memory)
                waitFor(R.string.memory_empty)
                val page = checkNotNull(fixture.model).memoryPage
                scenario.onActivity { page.importDocument(uri(file)) }
                waitFor(R.string.res_import_review)
                assertEquals(0, page.facts?.size)
                robot.edit(robot.text(R.string.res_document_summary), "Library workshop")
                scenario.recreate()
                waitFor(R.string.res_import_review)
                robot.reveal(robot.text(R.string.memory_save))
                click(R.string.memory_save)
                robot.waitUntil { page.facts?.singleOrNull()?.attachment?.text == content && !page.busy }
                val record = page.facts!!.single()
                assertEquals("Library workshop", record.text)
                assertEquals(file.name, record.attachment?.name)
                waitFor(R.string.res_ask_record)
                robot.captureStep("document")
                click(R.string.memory_edit)
                robot.edit(robot.text(R.string.res_document_summary), "Library class")
                robot.reveal(robot.text(R.string.memory_save))
                click(R.string.memory_save)
                robot.waitUntil { page.facts?.singleOrNull()?.revision == 2L && !page.busy }
                val edited = page.facts!!.single()
                assertEquals("Library class", edited.text)
                assertEquals(content, edited.attachment?.text)
                scenario.onActivity { page.export(edited, uri(exported)) }
                waitFor(R.string.res_export_done)
                org.junit.Assert.assertTrue(exported.readText().contains(content))
                org.junit.Assert.assertTrue(exported.readText().contains("Library class"))
                assertEquals(0, fixture.provider.calls)
                robot.reveal(robot.text(R.string.memory_delete))
                click(R.string.memory_delete)
                waitFor(R.string.memory_delete_title)
                click(R.string.memory_delete)
                waitFor(R.string.memory_empty)
                assertEquals(content, file.readText())
                assertEquals(0, MemoryStore(context, database).use { it.list().size })
            }
        } finally {
            file.delete()
            exported.delete()
        }
    }
}
