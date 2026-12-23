package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.*
import com.alpha.assistant.data.Draft
import com.alpha.assistant.memory.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Real Android input, a bundled model, isolated encrypted stores and captured loopback HTTP. */
class MemorySuggestionsJourneyTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val fixture = ShellFixture("suggestions")
    private val robot = ShellRobot("suggestions")
    private val model get() = checkNotNull(fixture.model)
    private val db get() = "${fixture.store.databaseName}-memory.db"
    private val ru = InstrumentationRegistry.getArguments().getString("sampleLanguage") == "ru"
    private fun label(en: String, rus: String) = if (ru) rus else en
    private val menu get() = label("Remember from chat", "Память из чата")
    private val review get() = label("Review", "Проверить")
    private val receipt get() = robot.text(R.string.talk_receipt_saved, spanish)
    private val undo get() = label("Undo", "Отменить сохранение")
    private val ask get() = label("Remember this?", "Запомнить это?")
    private val spanish get() = label("I started learning Spanish and want to study three times a week.",
        "Я начал изучать испанский и хочу заниматься три раза в неделю.")
    private val project get() = label("We decided to use two reviews for the Harbor project.",
        "Мы решили проводить две проверки в проекте «Маяк».")
    private val answer get() = label("Would you like a weekly plan?", "Составить план на неделю?")
    private val count = AtomicInteger()

    @After fun cleanup() {
        fixture.remove()
        fixture.context.deleteDatabase(db)
        fixture.context.deleteSharedPreferences("private-settings-$db")
    }

    private fun click(id: Int) = robot.click(robot.text(id))
    private fun openSettings() {
        click(R.string.res_memory)
        click(R.string.vault_options)
        click(R.string.vault_preferences)
        robot.click(menu)
        robot.waitUntil { model.memoryPage.panel == MemoryPanel.REMEMBER && !model.memoryPage.busy }
        robot.waitFor(menu)
    }
    private fun switch(id: Int, on: Boolean) {
        robot.switch(robot.text(id), on)
        robot.waitUntil { !model.memoryPage.busy && !model.memoryPage.suggestions.busy }
    }
    private fun install(server: LoopbackServer) {
        fixture.install(chat = CloudChatProvider(fixture.keys, fixture.models, fixture.exa, Endpoints { server.url }))
    }
    /** The routing call and the answer of each turn, and the reader beside them, which finds [fact]. */
    private fun server(fact: String? = spanish, area: MemoryArea = MemoryArea.LEARNING, reading: () -> Unit = {}) = LoopbackServer(
        reader = { input, out -> reading(); out.responsesText(readerAnswer(input, listOfNotNull(fact?.let { readerItem(it, ItemKind.FACT, area) }))) },
    ) { _, out ->
        if (count.incrementAndGet() % 2 == 0) out.responsesText(answer)
        else out.responsesCall("call_ordinary", "submit_chat_decision",
            JSONObject(chatDecision("answer", "I can help.")).put("image", "").toString())
    }
    /** The model calls of the chat and of the reader. No request offers the old tool. */
    private fun assertCalls(server: LoopbackServer, chat: Int, reader: Int) {
        assertEquals(chat to reader, server.requests.size to server.reads.size)
        assertTrue((server.requests + server.reads).none { "propose_memory" in it.body })
    }
    private fun send(scenario: ActivityScenario<*>, text: String) {
        robot.edit(robot.text(R.string.composer_label), text)
        robot.hideKeyboard(scenario)
        click(R.string.composer_send)
        robot.waitFor(answer)
    }
    private fun facts() = model.memoryStore.list()

    /** One switch, one choice for all areas, and an area is closed by its own switch. */
    @Test fun oneSwitchAndOneChoiceSetAllAreasAndEachAreaCanBeClosed() {
        fixture.install(saveKey = false)
        fixture.launch().use {
            openSettings()
            fun rules() = model.memoryStore.suggestionBook().rules
            assertTrue(robot.toggle(robot.text(R.string.suggest_switch)).isChecked)
            assertTrue(robot.toggle(robot.text(R.string.suggest_review_mode)).isChecked)
            robot.captureStep("seven-areas")
            switch(R.string.suggest_auto, true)
            assertEquals(personalAreas.associateWith { RememberMode.AUTOMATIC }, personalAreas.associateWith(rules()::mode))
            switch(MemoryArea.WORK.label, false)
            assertEquals(RememberMode.MANUAL, rules().mode(MemoryArea.WORK))
            switch(R.string.suggest_review_mode, true)
            assertEquals("A closed area stays closed.", RememberMode.MANUAL, rules().mode(MemoryArea.WORK))
            assertEquals(RememberMode.SUGGEST, rules().mode(MemoryArea.LEARNING))
            robot.captureStep("one-closed-area")
            switch(R.string.suggest_switch, false)
            assertFalse(rules().local || rules().cloud)
            assertNull(robot.find(robot.text(R.string.suggest_auto)))
            switch(R.string.suggest_switch, true)
            assertTrue(rules().local && rules().cloud)
            assertEquals(RememberMode.MANUAL, rules().mode(MemoryArea.WORK))
            assertTrue(facts().isEmpty())
            assertTrue(model.memoryStore.cloudRules().areas.isEmpty())
        }
    }

    @Test fun theReaderOffersOneReviewWithoutSavingOrUploadingTheVault() {
        val secret = "PRIVATE_CEDAR_NOT_IN_CHAT"
        MemoryStore(fixture.context,db).use { it.saveExplicitFact(secret) }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                send(scenario, spanish)
                robot.waitUntil(30_000) { robot.find(ask) != null }
                robot.captureStep("chat-suggestion")
                assertEquals(listOf(secret), facts().map { it.text })
                val pending = model.memoryStore.suggestionBook().pending.single().proposal
                assertFalse(pending.device)
                assertEquals(AiProvider.OPENAI,pending.provider)
                assertCalls(server, 2, 1)
                assertTrue((server.requests + server.reads).none { it.body.contains(secret) || it.body.contains("search_memory") })
                robot.click(review)
                robot.waitFor(spanish)
                robot.captureStep("review-suggestion")
                scenario.recreate()
                robot.waitFor(spanish)
                click(R.string.memory_save)
                robot.waitUntil { facts().size == 2 }
                val record = facts().single { it.text == spanish }
                assertEquals(MemoryArea.LEARNING, record.details.area)
                assertFalse(record.cloudEligible)
                assertNull(record.details.commitment)
                assertTrue(record.details.confirmed)
                assertCalls(server, 2, 1)
                robot.captureStep("saved-after-review")
            }
        }
    }

    @Test fun localModelCanOfferAfterAnOrdinaryAnswerAndDismissWithoutWriting() {
        MemoryStore(fixture.context,db).use { it.changeSuggestions(RememberRules(cloud = false)) }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                send(scenario, spanish)
                robot.waitUntil(30_000) { robot.find(ask) != null }
                robot.captureStep("on-device-suggestion")
                robot.click(label("Dismiss", "Отклонить"))
                robot.waitGone(ask)
                assertTrue(facts().isEmpty())
                assertCalls(server, 2, 0)
            }
        }
    }

    @Test fun automaticAppliesOnlyToLearningAndUndoForgetsTheSavedFact() {
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                openSettings()
                switch(R.string.suggest_auto, true)
                for (area in personalAreas - MemoryArea.LEARNING) switch(area.label, false)
                click(R.string.res_assistant)
                send(scenario, spanish)
                robot.waitUntil(30_000) { robot.find(receipt) != null }
                robot.captureStep("automatic-notice")
                val fact = facts().single()
                assertEquals(spanish, fact.text)
                assertEquals(MemoryArea.LEARNING, fact.details.area)
                assertEquals(MemorySource.TALK, fact.source)
                assertFalse(fact.cloudEligible)
                assertFalse(fact.reviewable)
                click(R.string.talk_undo)
                robot.waitUntil { facts().isEmpty() }
                robot.waitGone(receipt)
                robot.captureStep("after-undo")
                assertCalls(server, 2, 1)
            }
        }
    }

    @Test fun aPrivateLocalInputNeedsNoAccountAndStartsOnlyOnRequest() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            click(R.string.vault_options)
            click(R.string.vault_preferences)
            robot.waitFor(menu)
            robot.reveal(robot.text(R.string.memset_developer))
            click(R.string.memset_developer)
            val start = robot.text(R.string.suggest_trial_open)
            robot.reveal(start)
            robot.click(start)
            robot.edit(label("Your text", "Ваш текст"), spanish)
            robot.hideKeyboard(scenario)
            robot.captureStep("offline-input")
            robot.click(label("Find suggestions", "Найти предложения"))
            val pending = robot.text(R.string.suggest_pending)
            robot.waitUntil(30_000) { robot.find(pending) != null }
            assertTrue(facts().isEmpty())
            robot.reveal(review)
            robot.click(review)
            robot.waitFor(spanish)
            robot.captureStep("offline-review")
            click(R.string.memory_save)
            robot.waitUntil { facts().size == 1 }
            assertEquals(MemoryArea.LEARNING, facts().single().details.area)
            assertTrue(fixture.store.load().conversations.isEmpty())
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun cloudAloneCanOfferAnEditableNoteWithAUserSelectedArea() {
        server().use { server ->
            install(server)
            MemoryStore(fixture.context,db).use { it.changeSuggestions(RememberRules(local = false)) }
            fixture.launch().use { scenario ->
                send(scenario,spanish)
                robot.waitFor(ask)
                robot.captureStep("cloud-only")
                val pending = model.memoryStore.suggestionBook().pending.single()
                assertFalse(pending.proposal.device)
                assertEquals(AiProvider.OPENAI,pending.proposal.provider)
                robot.click(review)
                val updated = label("I want to study Spanish on Thursdays.","Я хочу заниматься испанским по четвергам.")
                robot.edit(robot.text(R.string.suggest_reviewed_note),updated)
                robot.hideKeyboard(scenario)
                click(MemoryArea.LEARNING.label)
                robot.reveal(robot.text(MemoryArea.ME.label),null)
                click(MemoryArea.ME.label)
                robot.captureStep("edited-review")
                click(R.string.memory_save)
                robot.waitUntil { facts().size == 1 }
                val record = facts().single()
                assertEquals(updated,record.text)
                assertEquals(MemoryArea.ME,record.details.area)
                assertTrue(record.details.confirmed)
                assertFalse(record.cloudEligible)
                assertTrue(model.memoryStore.suggestionBook().pending.isEmpty())
                assertCalls(server, 2, 1)
                assertTrue((server.requests + server.reads).none { it.body.contains(updated) })
            }
        }
    }

    /** Without the help with goals no reader runs, so the phone looks for facts, and the page says who does it. */
    @Test fun theGoalSwitchStopsTheReaderAndThePhoneStillWorks() {
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                model.memoryStore.setGoalsEnabled(false)
                openSettings()
                robot.waitFor(robot.text(R.string.suggest_by_phone))
                click(R.string.res_assistant)
                send(scenario,spanish)
                robot.waitUntil(30_000) { robot.find(ask) != null }
                val pending = model.memoryStore.suggestionBook().pending.single()
                assertTrue(pending.proposal.device)
                assertNull(pending.proposal.provider)
                assertTrue(facts().isEmpty())
                scenario.onActivity { model.deleteConversation(checkNotNull(model.snapshot.selectedId)) }
                robot.waitUntil { model.memoryStore.suggestionBook().pending.isEmpty() }
                assertCalls(server, 2, 0)
            }
        }
    }

    @Test fun theSwitchOffStopsTheReaderAndThePhone() {
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                openSettings()
                robot.waitFor(robot.text(R.string.suggest_by_service, "OpenAI"))
                switch(R.string.suggest_switch, false)
                click(R.string.res_assistant)
                send(scenario,spanish)
                robot.awaitFrames(120)
                assertNull(robot.find(ask))
                assertTrue(model.memoryStore.suggestionBook().pending.isEmpty() && facts().isEmpty())
                assertCalls(server, 2, 0)
            }
        }
    }

    @Test fun aPossibleCorrectionAlwaysNeedsReviewAndReplacesTheSameRecord() {
        val old = label("I live in Helsinki.","Я живу в Хельсинки.")
        val latest = label("I now live in Madrid.","Теперь я живу в Мадриде.")
        val area = MemoryArea.LIFE
        val first = MemoryStore(fixture.context,db).use { store ->
            val rules = store.changeSuggestions(RememberRules(modes = mapOf(area to RememberMode.AUTOMATIC))).rules
            store.receiveSuggestions(rules.version,"previous",old,listOf(MemoryProposal(old,area))) { true }
            store.list().single()
        }
        server(latest,area).use { server ->
            install(server)
            fixture.launch().use { scenario ->
                send(scenario,latest)
                robot.waitUntil(30_000) { robot.find(ask) != null }
                assertEquals(listOf(first),facts())
                robot.click(review)
                robot.waitFor(old)
                robot.captureStep("correction-review")
                click(R.string.memory_save)
                robot.waitUntil { facts().single().text == latest }
                assertEquals(first.id,facts().single().id)
                assertEquals(first.revision+1,facts().single().revision)
                val journal = model.memoryStore.suggestionBook()
                assertTrue(journal.pending.isEmpty() && journal.recent.isEmpty())
                assertTrue((server.requests + server.reads).none { it.body.contains(old) })
            }
        }
    }

    @Test fun recentAutomaticSaveCanBeUndoneAfterClosingTheApp() {
        MemoryStore(fixture.context,db).use { store ->
            val area = MemoryArea.LEARNING
            val rules = store.changeSuggestions(RememberRules(modes = mapOf(area to RememberMode.AUTOMATIC))).rules
            store.receiveSuggestions(rules.version,"previous",spanish,listOf(MemoryProposal(spanish,area))) { true }
        }
        fixture.install(saveKey = false)
        fixture.launch().use {
            openSettings()
            robot.reveal(undo)
            robot.captureStep("automatic-history")
            robot.click(undo)
            robot.waitUntil { facts().isEmpty() }
            assertTrue(model.memoryStore.suggestionBook().recent.isEmpty())
        }
    }

    @Test fun turningOnTemporaryModeDuringDeliveryDropsTheProposal() = delayed { model.memoryPage.changeTemporary(true) }
    @Test fun leavingTheAppDuringTheReaderKeepsTheItemWithUndo() = delayed(kept = true) { model.leaveMemorySession() }
    @Test fun changingTheCredentialDuringDeliveryDropsTheProposal() = delayed {
        check(fixture.keys.save("different-synthetic-profile",AiProvider.OPENAI).isSuccess)
    }
    @Test fun switchingToManualDuringDeliveryDropsTheProposal() = delayed {
        val state = model.memoryPage.suggestions
        state.configure(state.book.rules.copy(modes = mapOf(MemoryArea.LEARNING to RememberMode.MANUAL)))
    }

    private fun delayed(kept: Boolean = false, interrupt: () -> Unit) {
        MemoryStore(fixture.context,db).use { store ->
            store.changeSuggestions(RememberRules(local = false,modes = mapOf(MemoryArea.LEARNING to RememberMode.AUTOMATIC)))
        }
        val awaitingReply = java.util.concurrent.CountDownLatch(1)
        val resume = java.util.concurrent.CountDownLatch(1)
        server {
            awaitingReply.countDown()
            check(resume.await(15,java.util.concurrent.TimeUnit.SECONDS))
        }.use { server ->
            install(server)
            fixture.launch().use { scenario ->
                robot.edit(robot.text(R.string.composer_label),spanish)
                robot.hideKeyboard(scenario)
                click(R.string.composer_send)
                try {
                    assertTrue(awaitingReply.await(15,java.util.concurrent.TimeUnit.SECONDS))
                    scenario.onActivity { interrupt() }
                } finally { resume.countDown() }
                robot.waitUntil { model.activeRequestMessageId == null && !model.memoryPage.suggestions.busy }
                android.os.SystemClock.sleep(1_000)
                // Another account can also stop the answer of the chat.
                assertEquals(1, server.reads.size)
                assertTrue(model.memoryStore.suggestionBook().pending.isEmpty())
                assertEquals(if (kept) listOf(spanish) else emptyList<String>(), facts().map { it.text })
                assertEquals(facts().size, model.memoryStore.suggestionBook().recent.size)
                assertNull(robot.find(ask))
            }
        }
    }

    @Test fun manualModeKeepsTheItemsOfTheAreaOut() {
        MemoryStore(fixture.context,db).use { store ->
            store.changeSuggestions(RememberRules(modes = mapOf(MemoryArea.LEARNING to RememberMode.MANUAL)))
        }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                send(scenario,spanish)
                robot.waitUntil { model.activeRequestMessageId == null && server.reads.size == 1 }
                android.os.SystemClock.sleep(1_000)
                assertCalls(server, 2, 1)
                assertTrue(model.memoryStore.suggestionBook().pending.isEmpty() && facts().isEmpty())
                assertNull(robot.find(ask))
            }
        }
    }

    @Test fun retryAfterAFailedAnswerReadsTheWordsOneTime() {
        MemoryStore(fixture.context,db).use { store ->
            store.changeSuggestions(RememberRules(local = false,modes = mapOf(MemoryArea.LEARNING to RememberMode.AUTOMATIC)))
        }
        LoopbackServer({ input, out -> out.responsesText(readerAnswer(input, listOf(readerItem(spanish, ItemKind.FACT, MemoryArea.LEARNING)))) }) { _, out ->
            when (count.incrementAndGet()) {
                2 -> out.jsonResponse(JSONObject(),400)
                1, 3 -> out.responsesCall("call_$count","submit_chat_decision",
                    JSONObject(chatDecision("answer","I can help.")).put("image","").toString())
                else -> out.responsesText(answer)
            }
        }.use { server ->
            install(server)
            fixture.launch().use { scenario ->
                robot.edit(robot.text(R.string.composer_label),spanish)
                robot.hideKeyboard(scenario)
                click(R.string.composer_send)
                robot.waitUntil { count.get() == 2 && model.activeRequestMessageId == null }
                robot.waitUntil { facts().singleOrNull()?.text == spanish }
                val failed = checkNotNull(model.snapshot.selected).messages.last()
                assertEquals("error",failed.status)
                scenario.onActivity { model.retry(failed.id) }
                robot.waitFor(answer)
                assertCalls(server, 4, 1)
                assertEquals(spanish,facts().single().text)
            }
        }
    }

    @Test fun aNewAutomaticSaveShowsUndoBeforeAnOlderPendingDraft() {
        val firstAnswer = label("That decision is clear.","Решение понятно.")
        MemoryStore(fixture.context,db).use { store ->
            store.changeSuggestions(RememberRules(local = false,
                modes = mapOf(MemoryArea.LEARNING to RememberMode.AUTOMATIC)))
        }
        val items = listOf(readerItem(project, ItemKind.FACT, MemoryArea.WORK), readerItem(spanish, ItemKind.FACT, MemoryArea.LEARNING))
        LoopbackServer({ input, out -> out.responsesText(readerAnswer(input, items)) }) { _, out ->
            when (count.incrementAndGet()) {
                1, 3 -> out.responsesCall("call_$count","submit_chat_decision",
                    JSONObject(chatDecision("answer","I can help.")).put("image","").toString())
                2 -> out.responsesText(firstAnswer)
                else -> out.responsesText(answer)
            }
        }.use { server ->
            install(server)
            fixture.launch().use { scenario ->
                robot.edit(robot.text(R.string.composer_label),project)
                robot.hideKeyboard(scenario)
                click(R.string.composer_send)
                robot.waitFor(firstAnswer)
                robot.waitFor(ask)
                assertEquals(project,model.memoryStore.suggestionBook().pending.single().text)
                send(scenario,spanish)
                robot.waitUntil { facts().singleOrNull()?.text == spanish }
                robot.waitFor(receipt)
                click(R.string.talk_undo)
                robot.waitFor(ask)
                assertTrue(facts().isEmpty())
                assertEquals(project,model.memoryStore.suggestionBook().pending.single().text)
                assertCalls(server, 4, 2)
            }
        }
    }
}
