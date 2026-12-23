package com.alpha.assistant.ui

import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.R
import com.alpha.assistant.cloud.*
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.memory.*
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/** Only synthetic records and an in-process device loopback server. Inspect the serialized provider requests. */
class CloudMemoryJourneyTest {
    @get:org.junit.Rule internal val recording = SyntheticRecording()
    private val fixture = ShellFixture("cloud-memory")
    private val robot = ShellRobot("cloud-memory")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val model get() = checkNotNull(fixture.model)
    private fun click(id: Int) = robot.click(robot.text(id))
    // Android applies the app locale when the activity starts. Seed records and the server before launch
    // using the same fixed scenario language as the question, independently of resource configuration.
    private val russian = androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("sampleLanguage") == "ru"
    private fun label(en: String, ru: String) = if (russian) ru else en
    private val access get() = robot.text(R.string.access_title)
    private val work get() = robot.text(MemoryArea.WORK.label)
    private val health get() = robot.text(MemoryArea.HEALTH.label)
    private val subject get() = label("Harbor project", "Маяк")
    private val question get() = label("What did we decide for the Harbor project?", "Что мы решили по проекту «Маяк»?")
    private val approved get() = label("Harbor project decision · use the north dock.", "Проект «Маяк» · встречаемся у северного причала.")
    private val denied get() = label("Harbor project · clinic follow-up on Friday.", "Проект «Маяк» · повторный приём в пятницу.")
    private val hidden get() = label("Harbor project · preliminary cost estimate.", "Проект «Маяк» · предварительная смета.")
    private val aside get() = label("Harbor project timing · meet at noon.", "Проект «Маяк» · встреча в полдень.")
    private val answer get() = label("We chose the north dock for the Harbor project.", "Для проекта «Маяк» мы выбрали северный причал.")
    private val requests = AtomicInteger()

    @After fun clean() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    private fun seed(): MemoryFact = MemoryStore(fixture.context, database).use { store ->
        store.saveExplicitFact(denied, MemoryKind.HEALTH)
        store.saveExplicitFact(hidden, details = MemoryDetails(MemoryArea.WORK, origin = Origin.EXTRACT, inferred = true))
        store.saveExplicitFact(approved, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, confirmed = true))
    }

    private fun server(query: String = subject) = LoopbackServer { _, out ->
        when (requests.incrementAndGet()) {
            1 -> out.responsesCall("call_memory", "search_memory", JSONObject().put("query", query).toString())
            2 -> out.responsesText(answer)
            else -> out.responsesCall("call_later", "submit_chat_decision",
                JSONObject(chatDecision("clarify", "Which project?")).put("image","").toString())
        }
    }

    private fun install(server: LoopbackServer) {
        fixture.install(chat = CloudChatProvider(fixture.keys, fixture.models, fixture.exa, Endpoints { server.url }))
    }

    /** Opens the whole memory, takes [choice] for each area, and closes Health. */
    private fun open(choice: Int = R.string.access_answers) {
        robot.openAccess()
        robot.waitUntil { robot.toggle(access).isEnabled }
        assertTrue(robot.toggle(access).performAction(android.view.accessibility.AccessibilityNodeInfo.ACTION_CLICK))
        click(R.string.access_confirm_button)
        robot.waitFor(robot.text(R.string.access_all, "OpenAI"))
        if (choice != R.string.access_answers) robot.switch(robot.text(choice), true)
        robot.switch(health, false)
        robot.waitUntil { !model.memoryPage.busy }
        robot.captureStep("access-open")
    }

    private fun send(scenario: ActivityScenario<*>) {
        // The open tab takes no tap.
        if (robot.find(robot.text(R.string.composer_label)) == null) click(R.string.res_assistant)
        robot.edit(robot.text(R.string.composer_label), question)
        robot.hideKeyboard(scenario)
        click(R.string.composer_send)
    }

    @Test fun areaConsentEnablesARealToolAndKeepsTheNextTurnClean() {
        val fact = seed()
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                open()
                scenario.recreate()
                robot.waitFor(robot.text(R.string.access_except, "OpenAI", health))
                send(scenario)
                robot.waitFor(answer)
                robot.captureStep("personalized")
                assertEquals(2, server.requests.size)
                val route = server.requests[0].body
                val result = server.requests[1].body
                assertTrue(route.contains("search_memory"))
                assertFalse(route.contains(approved))
                assertTrue(result.contains(approved))
                for (request in server.requests) {
                    assertFalse(request.body.contains(denied))
                    assertFalse(request.body.contains(hidden))
                    assertFalse(request.body.contains(fact.id))
                }
                val sent = model.snapshot.selected!!.messages
                assertEquals(listOf(fact.id), sent.last().memoryIds)
                assertEquals(listOf(fact.revision), sent.last().memoryRevisions)
                assertTrue(sent.takeLast(2).all { it.provenance == MessageProvenance.MEMORY_DERIVED })
                scenario.onActivity { model.editDraft(Draft("Where should we go?")); model.send() }
                robot.waitUntil { server.requests.size >= 3 }
                val later = server.requests[2].body
                assertFalse(later.contains(approved))
                assertFalse(later.contains(question))
                assertFalse(later.contains(answer))
            }
            assertTrue(server.failures.toString(), server.failures.isEmpty())
        }
    }

    @Test fun askOnceCanShareOneOfTwoMatchingRecords() {
        val fact = seed()
        MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(aside, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, confirmed = true))
        }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                open(R.string.access_ask_each)
                send(scenario)
                robot.waitFor(approved)
                robot.click(aside)
                val count = robot.text(R.string.cloud_selection_count, 1, 2)
                robot.waitFor(count)
                scenario.recreate()
                robot.waitFor(count)
                robot.captureStep("choose-excerpts")
                assertEquals(1, server.requests.size)
                click(R.string.res_review_send)
                robot.waitFor(answer)
                robot.captureStep("reviewed-answer")
                assertEquals(2, server.requests.size)
                assertTrue(server.requests.last().body.contains(approved))
                assertTrue(server.requests.none { it.body.contains(aside) || it.body.contains(denied) || it.body.contains(hidden) })
                assertEquals(listOf(fact.id), model.snapshot.selected!!.messages.last().memoryIds)
            }
        }
    }

    @Test fun oneRecordCanBePrivateInAnAutomaticArea() {
        val keep = seed()
        val excluded = MemoryStore(fixture.context, database).use { store ->
            store.saveExplicitFact(aside, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, confirmed = true))
        }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                open()
                click(R.string.res_memory_back)
                robot.reveal(work)
                robot.click(work)
                robot.reveal(aside, forward = null)
                robot.click(aside)
                click(R.string.access_record_menu)
                click(R.string.access_hide)
                robot.waitUntil { !model.memoryPage.busy && model.memoryPage.cloudRules.records[excluded.id]?.rule == CloudRule.device }
                robot.waitFor(robot.text(R.string.access_record_hidden))
                robot.captureStep("record-private")
                send(scenario)
                robot.waitFor(answer)
                assertTrue(server.requests.last().body.contains(approved))
                assertTrue(server.requests.none { it.body.contains(aside) })
                assertEquals(listOf(keep.id), model.snapshot.selected!!.messages.last().memoryIds)
            }
        }
    }

    @Test fun coldStartShowsTheRecipientAndPauseSuppressesTheTool() {
        seed()
        LoopbackServer { _, out ->
            out.responsesCall("call_plain", "submit_chat_decision",
                JSONObject(chatDecision("clarify", "Which project?")).put("image","").toString())
        }.use { server ->
            install(server)
            val recipient = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
            MemoryStore(fixture.context, database).use { store ->
                store.changeCloudRule(store.cloudRules().version, MemoryArea.WORK, null,
                    CloudRule(CloudMode.AUTOMATIC, recipient), recipient)
            }
            fixture.launch().use { scenario ->
                robot.waitFor(robot.text(R.string.access_only, "OpenAI", work))
                robot.edit(robot.text(R.string.composer_label), question)
                robot.hideKeyboard(scenario)
                robot.captureStep("before-send")
                click(R.string.cloud_pause)
                robot.waitFor(robot.text(R.string.access_paused))
                robot.captureStep("chat-paused")
                click(R.string.composer_send)
                robot.waitUntil { server.requests.isNotEmpty() && model.activeRequestMessageId == null }
                assertFalse(server.requests.first().body.contains("search_memory"))
                assertTrue(server.requests.none { it.body.contains(approved) })
                click(R.string.cloud_resume)
                robot.waitFor(robot.text(R.string.access_only, "OpenAI", work))
            }
        }
    }

    /** The rule of one record works in a closed area, and the answer from it goes away with the record. */
    @Test fun anOpenRecordInAClosedAreaReachesTheAnswer() {
        server().use { server ->
            install(server)
            val recipient = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
            val record = MemoryStore(fixture.context, database).use { store ->
                store.saveExplicitFact(approved, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, confirmed = true)).also {
                    store.changeCloudRule(store.cloudRules().version, MemoryArea.WORK, it, CloudRule(CloudMode.AUTOMATIC, recipient), recipient)
                }
            }
            fixture.launch().use { scenario ->
                robot.waitFor(robot.text(R.string.access_only, "OpenAI", robot.text(R.string.access_records)))
                assertNull(model.memoryPage.cloudRules.areas[MemoryArea.WORK])
                robot.captureStep("one-record")
                send(scenario)
                robot.waitFor(answer)
                assertEquals(2, server.requests.size)
                assertTrue(server.requests.last().body.contains(approved))
                robot.waitUntil { model.activeRequestMessageId == null }
                val chatId = checkNotNull(model.snapshot.selectedId)
                val reply = fixture.store.load().conversations.single { it.id == chatId }.messages.last()
                assertEquals("OpenAI", reply.memoryProvider)
                assertEquals(listOf(record.id), reply.memoryIds)
                assertEquals(MessageProvenance.MEMORY_DERIVED, reply.provenance)
                robot.click(robot.text(R.string.res_review_source, 1))
                robot.waitFor(approved)
                robot.waitUntil { model.memoryPage.selectedId == record.id }
                robot.captureStep("linked-source")
                robot.reveal(robot.text(R.string.memory_delete))
                click(R.string.memory_delete)
                robot.waitFor(robot.text(R.string.memory_delete_title))
                click(R.string.memory_delete)
                robot.waitUntil { !model.memoryPage.busy && model.memoryPage.facts?.isEmpty() == true }
                val removed = fixture.store.load().conversations.single { it.id == chatId }.messages.single { it.id == reply.id }
                assertEquals("memory_removed", removed.errorCode)
                assertTrue(removed.text.isEmpty() && removed.memoryIds.isEmpty())
                assertEquals(2, server.requests.size)
            }
        }
    }

    @Test fun anExpiringRecordClosesReviewWithoutSendingIt() {
        server().use { server ->
            install(server)
            val recipient = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
            val expires = System.currentTimeMillis() + 12_000
            MemoryStore(fixture.context, database).use { store ->
                store.saveExplicitFact(approved, details = MemoryDetails(
                    MemoryArea.WORK, RecordType.DECISION, confirmed = true, validUntil = expires,
                ))
                store.changeCloudRule(store.cloudRules().version, MemoryArea.WORK, null,
                    CloudRule(CloudMode.ASK), recipient)
            }
            fixture.launch().use { scenario ->
                robot.waitFor(robot.text(R.string.access_ask, "OpenAI"))
                scenario.onActivity { model.editDraft(Draft(question)); model.send() }
                robot.waitFor(approved)
                assertEquals(1, server.requests.size)
                robot.waitUntil(22_000) { model.memoryReview == null && model.activeRequestMessageId == null }
                robot.waitGone(approved)
                assertTrue(System.currentTimeMillis() >= expires)
                assertEquals(1, server.requests.size)
                assertFalse(server.requests.single().body.contains(approved))
            }
        }
    }

    @Test fun leavingTheAppDismissesReviewAndAWorkspaceCannotResumeIt() {
        seed()
        val other = MemoryStore(fixture.context, database).use { it.createSpace(SpaceKind.WORKSPACE, "Team archive") }
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                open(R.string.access_ask_each)
                send(scenario)
                robot.waitFor(approved)
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
                robot.waitUntil { model.memoryReview == null && model.activeRequestMessageId == null }
                scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
                scenario.onActivity { model.memoryPage.selectSpace(other) }
                robot.waitUntil { !model.memoryPage.busy && model.memoryPage.space.id == other.id }
                scenario.onActivity { model.editDraft(Draft(question)); model.send() }
                robot.waitUntil { server.requests.size >= 2 && model.activeRequestMessageId == null }
                assertFalse(server.requests[1].body.contains("search_memory"))
                assertTrue(server.requests.none { it.body.contains(approved) })
            }
        }
    }

    @Test fun phoneActionConsentAloneNeverMakesANewNoteAvailableToCloudChat() {
        fixture.install()
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            click(R.string.vault_me)
            click(R.string.memory_add)
            robot.edit(robot.text(R.string.memory_text), approved)
            robot.hideKeyboard(scenario)
            robot.reveal(robot.text(R.string.cloud_local_tools))
            click(R.string.cloud_local_tools)
            robot.reveal(robot.text(R.string.memory_save))
            click(R.string.memory_save)
            robot.waitFor(robot.text(R.string.res_ask_record))
            robot.waitUntil { !model.memoryPage.busy }
            val row = model.memoryPage.facts!!.single()
            assertTrue(row.reviewable)
            assertFalse(row.manualChatReview)
            assertEquals(CloudMode.DEVICE, model.memoryPage.cloudRules.rule(row).mode)
            click(R.string.res_assistant)
            scenario.onActivity { model.editDraft(Draft(question)); model.reviewMemory() }
            robot.waitFor(robot.text(R.string.res_review_empty))
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun permanentOffClearsAreaAndIndividualAccessEvenWhilePaused() {
        seed()
        fixture.install()
        val account = MemoryRecipient(AiProvider.OPENAI, checkNotNull(fixture.keys.consentIdentity()))
        MemoryStore(fixture.context, database).use { store ->
            val personal = store.saveExplicitFact("$subject preference")
            val health = store.list().single { it.kind == MemoryKind.HEALTH }
            assertTrue(personal.manualChatReview)
            store.changeCloudRule(store.cloudRules().version, MemoryArea.WORK, null, CloudRule(CloudMode.AUTOMATIC, account), account)
            store.changeCloudRule(store.cloudRules().version, MemoryArea.HEALTH, health, CloudRule(CloudMode.ASK), account)
        }
        fixture.launch().use { scenario ->
            click(R.string.cloud_pause)
            robot.openAccess()
            robot.waitFor(robot.text(R.string.access_paused))
            robot.captureStep("turn-off")
            robot.switch(access, false)
            robot.waitUntil { !model.memoryPage.busy && model.memoryPage.cloudRules.accessFor(account) == CloudMode.DEVICE }
            scenario.recreate()
            MemoryStore(fixture.context, database).use { store ->
                val book = store.cloudRules()
                assertEquals(7, book.areas.size)
                assertTrue(store.list().all { book.mode(it, account) == CloudMode.DEVICE })
                assertNull(store.cloudOffer(question, account, store.approvalGeneration))
                assertTrue(kotlinx.coroutines.runBlocking {
                    store.selectCloudRecords(question, account, tool = false).recordIds.isEmpty()
                })
            }
        }
    }

    @Test fun noKeyKeepsRecordsLocalAndAutomaticAccessDisabled() {
        seed()
        fixture.install(saveKey = false)
        fixture.launch().use {
            robot.openAccess()
            robot.waitFor(robot.text(R.string.access_no_key))
            robot.waitFor(robot.text(R.string.access_none))
            assertNull(model.memoryPage.recipient)
            robot.captureStep("no-account")
            assertFalse(robot.toggle(access).isEnabled || robot.toggle(access).isChecked)
            assertTrue(model.memoryPage.cloudRules.areas.isEmpty())
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun modelRequestWaitsForApprovalAndCanBeRefused() {
        seed()
        server().use { server ->
            install(server)
            fixture.launch().use { scenario ->
                open(R.string.access_ask_each)
                send(scenario)
                robot.waitFor(approved)
                robot.waitFor(robot.text(R.string.res_review_send))
                robot.captureStep("model-request")
                assertNull(robot.find(denied))
                assertEquals(1, server.requests.size)
                click(R.string.cancel)
                robot.waitGone(robot.text(R.string.res_review_send))
                robot.waitUntil { model.activeRequestMessageId == null }
                assertEquals(1, server.requests.size)
                assertFalse(server.requests.single().body.contains(approved))
            }
        }
    }
}
