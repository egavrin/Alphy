package com.alpha.assistant.ui

import android.graphics.Bitmap
import androidx.lifecycle.Lifecycle
import com.alpha.assistant.data.ScreenContext
import com.alpha.assistant.surfaces.AssistantCapture
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

class MemoryPrivacyJourneyTest {
    private val fixture = ShellFixture("privacy-controls")
    private val robot = ShellRobot("privacy-controls")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val page get() = checkNotNull(fixture.model).memoryPage
    private fun click(id: Int) = robot.click(robot.text(id))
    /** Both ways: the first scroll can pass the row while the page still opens. */
    private fun reveal(id: Int) = robot.reveal(robot.text(id), forward = null)
    private fun wait(id: Int) = robot.waitFor(robot.text(id))

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    @Test fun privateWindowRefusesAssistantRecaptureAndShieldFollowsTheScreen() {
        fixture.install(saveKey = false)
        val image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
        try {
            fixture.launch().use { scenario ->
                click(R.string.res_memory)
                wait(R.string.memory_empty)
                assertFalse(robot.secure(scenario))
                var id = ""
                scenario.onActivity { id = AssistantCapture.begin() }
                try {
                    click(R.string.vault_options)
                    click(R.string.vault_preferences)
                    reveal(R.string.vault_shield)
                    click(R.string.vault_shield)
                    robot.waitUntil { robot.secure(scenario) }
                    scenario.recreate()
                    wait(R.string.vault_preferences)
                    robot.waitUntil { robot.secure(scenario) }
                    robot.back()
                    click(R.string.res_assistant)
                    wait(R.string.composer_label)
                    robot.waitUntil { !robot.secure(scenario) }
                    scenario.onActivity {
                        AssistantCapture.updateScreen(id, ScreenContext(visibleText = "SYNTHETIC_OFFLINE_NOTE"))
                        AssistantCapture.updateScreenshot(id, image)
                    }
                    val result = checkNotNull(AssistantCapture.current)
                    assertTrue(result.screenDiscarded && result.screenshotDiscarded && result.pageDiscarded)
                    assertNull(result.screen)
                    assertNull(result.screenshot)
                } finally { scenario.onActivity { AssistantCapture.release(id) } }
                click(R.string.res_memory)
                wait(R.string.memory_empty)
                robot.waitUntil { robot.secure(scenario) }
                click(R.string.vault_options)
                click(R.string.vault_preferences)
                reveal(R.string.vault_shield)
                click(R.string.vault_shield)
                robot.waitUntil { !robot.secure(scenario) }
                assertEquals(0, fixture.provider.calls)
            }
        } finally { image.recycle() }
    }

    @Test fun oneReplySharesOnlyTheCheckedNote() {
        val first = "The field journal needs waterproof ink."
        val second = "The field journal has a red cover."
        val selected = MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(second)
            store.saveExplicitFact("The field journal contains sensitive notes.", MemoryKind.HEALTH)
            store.saveExplicitFact(first, MemoryKind.PREFERENCE)
        }
        fixture.install()
        fixture.launch().use { scenario ->
            robot.edit(robot.text(R.string.composer_label), "field journal")
            robot.hideKeyboard(scenario)
            click(R.string.composer_add_context)
            reveal(R.string.res_review_memory)
            click(R.string.res_review_memory)
            robot.waitFor(second)
            robot.waitFor(first)
            assertNull(robot.find("The field journal contains sensitive notes."))
            robot.click(second)
            robot.captureStep("one-of-two")
            click(R.string.res_review_send)
            robot.waitFor("Fixture response")
            assertEquals(1, fixture.provider.calls)
            val reply = checkNotNull(fixture.model).snapshot.selected!!.messages.single { it.memoryIds.isNotEmpty() }
            assertEquals(listOf(selected.id), reply.memoryIds)
            assertEquals(listOf(selected.revision), reply.memoryRevisions)
        }
    }

    @Test fun expiringAReviewedPreferenceRetiresItsReplyWhileChatIsVisible() {
        val fact = "On field trips I prefer a pocket journal."
        val expires = System.currentTimeMillis() + 16_000
        MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(fact, details = MemoryDetails(MemoryArea.ME, RecordType.PREFERENCE,
                validUntil = expires, disclosure = Disclosure.REVIEW_EACH_TIME))
        }
        fixture.install()
        fixture.launch().use { scenario ->
            robot.edit(robot.text(R.string.composer_label), "field trips")
            robot.hideKeyboard(scenario)
            click(R.string.composer_add_context)
            reveal(R.string.res_review_memory)
            click(R.string.res_review_memory)
            robot.waitFor(fact)
            click(R.string.res_review_send)
            robot.waitFor("Fixture response")
            val model = checkNotNull(fixture.model)
            assertTrue(System.currentTimeMillis() < expires)
            assertTrue(model.snapshot.selected!!.messages.last().memoryIds.isNotEmpty())
            robot.waitUntil(20_000) { model.snapshot.selected?.messages?.lastOrNull()?.errorCode == "memory_removed" }
            assertTrue(model.snapshot.selected!!.messages.last().text.isEmpty())
            assertFalse(robot.texts().any { "Fixture response" in it })
            val chatId = model.snapshot.selected!!.id
            robot.waitUntil {
                val persisted = fixture.store.load().conversations.single { it.id == chatId }.messages.last()
                persisted.errorCode == "memory_removed" && persisted.text.isEmpty() && persisted.memoryIds.isEmpty()
            }
            assertEquals(1, fixture.provider.calls)
            assertEquals(fact, page.store.list().single().text)
        }
    }

    @Test fun unexpiredAnswerLeavesThePrivateComposerWhenItsSourceExpires() {
        val text = "The field journal has a soft cover."
        val expires = System.currentTimeMillis() + 12_000
        MemoryStore(fixture.context, database).use {
            it.saveExplicitFact(text, details = MemoryDetails(MemoryArea.ME, validUntil = expires))
        }
        fixture.install(saveKey = false)
        fixture.launch().use {
            click(R.string.res_memory)
            robot.click(text)
            click(R.string.res_ask_record)
            robot.edit(robot.text(R.string.composer_label), "field journal")
            click(R.string.composer_send)
            wait(R.string.res_local_source)
            assertTrue(System.currentTimeMillis() < expires)
            robot.waitUntil(15_000) { page.question?.passages?.isEmpty() == true }
            wait(R.string.res_local_changed)
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.store.load().conversations.isEmpty())
        }
    }

    @Test fun optionalServerHasASeparateBlankComposerAndDisconnectsOnStop() {
        val fact = "I prefer a folding map"
        MemoryStore(fixture.context, database).use { it.saveExplicitFact(fact, MemoryKind.PREFERENCE) }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            robot.edit(robot.text(R.string.composer_label), "Do not copy this chat draft")
            robot.hideKeyboard(scenario)
            click(R.string.res_memory)
            wait(R.string.vault_options)
            click(R.string.vault_options)
            click(R.string.vault_preferences)
            wait(R.string.suggest_title)
            reveal(R.string.memset_developer)
            click(R.string.memset_developer)
            reveal(R.string.vault_home_setup)
            click(R.string.vault_home_setup)
            robot.edit(robot.text(R.string.vault_home_address), "http://127.0.0.1")
            robot.edit(robot.text(R.string.vault_home_id), "small:local")
            reveal(R.string.vault_home_enable)
            click(R.string.vault_home_enable)
            wait(R.string.vault_home_bad)
            assertNull(page.homeModel)
            robot.edit(robot.text(R.string.vault_home_address), "https://127.0.0.1:8443")
            reveal(R.string.vault_home_enable)
            click(R.string.vault_home_enable)
            robot.waitUntil { page.homeModel != null }
            // With an open keyboard, the first Back only closes it.
            robot.hideKeyboard(scenario)
            robot.back()
            robot.back()
            robot.edit(robot.text(R.string.res_search_memory), "folding")
            robot.hideKeyboard(scenario)
            robot.click(fact)
            reveal(R.string.vault_home_ask)
            click(R.string.vault_home_ask)
            wait(R.string.vault_home_confirm)
            assertTrue(robot.field(robot.text(R.string.vault_home_question)).text.toString().isBlank())
            robot.edit(robot.text(R.string.vault_home_question), "What should I take?")
            reveal(R.string.cancel)
            robot.captureStep("home-consent")
            click(R.string.cancel)
            assertEquals(0, fixture.provider.calls)
            scenario.moveToState(Lifecycle.State.CREATED)
            robot.waitUntil { page.homeModel == null }
            scenario.moveToState(Lifecycle.State.RESUMED)
            wait(R.string.res_ask_record)
            assertNull(robot.find(robot.text(R.string.vault_home_ask)))
            click(R.string.res_assistant)
            assertEquals("Do not copy this chat draft", robot.field(robot.text(R.string.composer_label)).text.toString())
        }
    }
}
