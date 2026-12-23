package com.alpha.assistant.ui

import android.content.Context
import android.content.IntentFilter
import android.provider.Settings
import android.view.View
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiAccount
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudFailure
import com.alpha.assistant.cloud.CloudGenerationStage
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.KeyCheck
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.ToolController
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.agent.GenerationSettings
import com.alpha.assistant.tools.appfile.plan
import com.alpha.assistant.tools.withNoStoredPlanStep
import com.alpha.assistant.tools.withPlanStep
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class SettingsConsentWorkflowTest {
    private val fixture = ShellFixture("settings-consent")
    private val robot = ShellRobot("settings-consent")
    @After fun remove() = fixture.remove()

    private fun send(text: String) {
        robot.edit(robot.text(R.string.composer_label), text)
        robot.click(robot.text(R.string.composer_send))
    }
    private fun openSettings(scenario: ActivityScenario<*>, section: Int? = R.string.settings_ai) {
        robot.openDrawer(scenario)
        robot.click(robot.text(R.string.settings))
        robot.awaitDrawerClosed(scenario)
        robot.waitUntil { robot.composed(scenario, "settings-pane") }
        if (section != null) robot.click(robot.text(section))
    }
    /** The key guide of a device with no key. The guide comes with the status «missing»: a scroll during the key check went past its later place. */
    private fun openGuide(scenario: ActivityScenario<*>) {
        openSettings(scenario)
        robot.waitFor(robot.text(R.string.key_missing))
        robot.reveal(robot.text(R.string.key_help))
    }
    private fun typeKey(value: String) {
        // A second key starts below the field, so the search goes both ways.
        robot.reveal(robot.text(R.string.key_label), forward = null)
        robot.enter(robot.text(R.string.key_label), value)
        // The provider field comes with the typed key. Before it shows, the panel can be too short to scroll.
        robot.waitFor(robot.text(R.string.key_provider))
    }
    private fun pressSave() {
        robot.reveal(robot.text(R.string.consent_and_save))
        robot.click(robot.text(R.string.consent_and_save))
    }
    // A password field shows dots, so a check compares the field text with its text before the entry.
    private fun keyText() = robot.field(robot.text(R.string.key_label)).text?.toString()
    // The text node is not the switch, so the state comes from the checkable ancestor.
    private fun switchShown(label: String) = generateSequence(robot.find(label)) { it.parent }.firstOrNull { it.isCheckable }?.isChecked
    // The text node is not the button, so the state comes from the clickable ancestor.
    private fun saveEnabled(): Boolean =
        generateSequence(robot.reveal(robot.text(R.string.consent_and_save), forward = null)) { it.parent }.firstOrNull { it.isClickable }?.isEnabled == true
    private fun chooseProvider(name: String) {
        robot.reveal(robot.text(R.string.key_provider), forward = null)
        robot.assertTarget(robot.text(R.string.key_provider))
        robot.click(robot.text(R.string.key_provider))
        robot.click(name)
        robot.selected(name)
    }
    private fun saveKey(value: String = OPENAI_KEY) {
        typeKey(value)
        pressSave()
        robot.waitFor(robot.text(R.string.key_ready))
    }
    /** Gives [result] for each key check and counts the checks. */
    private fun answerChecks(result: KeyCheck): AtomicInteger = AtomicInteger().also { count ->
        fixture.keyCheck = { count.incrementAndGet(); result }
    }
    /** Starts a mini-app generation and returns the tool controller. */
    private fun startGeneration(): ToolController {
        val tools = fixture.model!!.tools
        robot.waitUntil {
            var started = false
            // run() ignores a call while the controller is busy, so check and start in one main-thread step.
            robot.instrumentation.runOnMainSync { if (!tools.busy) { tools.generate("Счётчик", null, null, emptyList()); started = true } }
            started
        }
        return tools
    }

    @Test fun theScreenshotReviewIsOffUntilTheUserTurnsItOn() {
        val settings = GenerationSettings(fixture.context)
        val before = settings.screenshotReview
        try {
            settings.screenshotReview = false
            fixture.install()
            fixture.launch().use { scenario ->
                openSettings(scenario)
                val label = robot.text(R.string.settings_screenshot_review)
                robot.reveal(label)
                // The hint stands under the row, so it can stay under the edge of the view after the reveal of the row.
                robot.reveal(robot.text(R.string.settings_screenshot_review_hint))
                // The switch row shows the stored value. A click acts on the shown value, so each check waits for both.
                robot.waitUntil { switchShown(label) == false }
                robot.click(label)
                robot.waitUntil { settings.screenshotReview && switchShown(label) == true }
                robot.click(label)
                robot.waitUntil { !settings.screenshotReview && switchShown(label) == false }
            }
        } finally { settings.screenshotReview = before }
    }

    // The plan step is measured only for OpenAI, so with no stored value it is on for OpenAI alone.
    @Test fun thePlanStepIsOnByDefaultOnlyForOpenAi() = withNoStoredPlanStep(fixture.context) {
        val settings = GenerationSettings(fixture.context)
        for (provider in AiProvider.entries) assertEquals(provider.name, provider == AiProvider.OPENAI, settings.planStep(provider))
        withPlanStep(fixture.context, AiProvider.OPENAI, false) { assertFalse(settings.planStep(AiProvider.OPENAI)) }
    }

    // Failure case: withPlanStep wrote back a stored value where it found none, so each later run lost the default of the provider.
    @Test fun withPlanStepLeavesNoStoredEntryWhereItFoundNone() = withNoStoredPlanStep(fixture.context) {
        withPlanStep(fixture.context, AiProvider.OPENAI, false) { assertFalse(GenerationSettings(fixture.context).planStep(AiProvider.OPENAI)) }
        // The store of GenerationSettings. A stored true and no entry both give planStep true, so the check reads the entry.
        val prefs = fixture.context.getSharedPreferences("alpha_generation", Context.MODE_PRIVATE)
        assertFalse(prefs.all.toString(), prefs.contains("plan_step_${AiProvider.OPENAI.id}"))
    }

    // Failure case: the owner cannot stop the plan step on the phone, or the row shows for a provider that has no plan step.
    @Test fun thePlanStepRowTurnsThePlanCallOffAndOn() = withNoStoredPlanStep(fixture.context) {
        val stages = CopyOnWriteArrayList<CloudGenerationStage>()
        val plans = AgentScriptProvider(plan("calc"))
        fixture.provider.createApp = true
        fixture.install(chat = object : ChatProvider {
            override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
                request.generationStage?.let { stages += it }
                // The plan call gets a plan of the kit. The chat decision and the loop get the replies of the fixture.
                if (request.generationStage == CloudGenerationStage.APP_FILE) plans.respond(key, request, session, emit)
                else fixture.provider.respond(key, request, session, emit)
            }
        })
        val settings = GenerationSettings(fixture.context)
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            fun create() {
                stages.clear()
                val before = model.snapshot.selected?.messages?.size ?: 0
                send("Split a restaurant bill with a tip")
                robot.waitUntil(60_000) { model.activeConversationId == null && !model.tools.busy &&
                    model.snapshot.selected?.messages.orEmpty().let { it.size > before && it.last().status in setOf("complete", "error") } }
                assertEquals("complete", model.snapshot.selected?.messages?.last()?.status)
            }
            val label = robot.text(R.string.settings_plan_step)
            fun pressRow(on: Boolean) {
                openSettings(scenario)
                robot.reveal(label)
                robot.waitFor(robot.text(R.string.settings_plan_step_hint))
                robot.waitUntil { switchShown(label) == !on }
                robot.click(label)
                robot.waitUntil { settings.planStep(AiProvider.OPENAI) == on && switchShown(label) == on }
            }
            create()
            assertEquals(listOf(CloudGenerationStage.APP_FILE), stages.toList())
            pressRow(on = false)
            robot.back()
            robot.back()
            create()
            assertTrue(stages.toList().toString(), stages.isNotEmpty() && CloudGenerationStage.APP_FILE !in stages)
            pressRow(on = true)
            // OpenRouter offers the same model family, and the plan step stays measured only for OpenAI.
            saveKey(OPENROUTER_KEY)
            robot.waitUntil { fixture.keys.account().getOrNull()?.provider == AiProvider.OPENROUTER }
            robot.waitUntil { !robot.composedText(scenario, label) }
        }
    }

    @Test fun keyEntryRecordsConsentAndEnablesCloud() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            send("Before key")
            // The key error shows the retry action without a long press.
            robot.waitFor(robot.text(R.string.chat_message_retry))
            robot.click(robot.text(R.string.open_settings))
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.waitFor(robot.text(R.string.key_missing))
            typeKey(OPENAI_KEY)
            robot.waitFor(robot.text(R.string.consent_short, "OpenAI"))
            robot.reveal(robot.text(R.string.ai_disclosure, "OpenAI"))
            robot.click(robot.text(R.string.ai_disclosure, "OpenAI"))
            robot.waitFor(robot.consent("OpenAI"))
            // GPT-Live hears the microphone, so the OpenAI consent names the recording.
            robot.reveal(robot.text(R.string.consent_voice_input))
            robot.reveal(robot.text(R.string.consent_and_save), forward = null)
            pressSave()
            // A polite live region lets TalkBack announce the new key status. The status line merges its icon and text, so its node is the parent of the text node.
            assertEquals(View.ACCESSIBILITY_LIVE_REGION_POLITE, robot.waitFor(robot.text(R.string.key_ready)).parent?.liveRegion)
            assertTrue(fixture.keys.consented())
            assertEquals(AiAccount(AiProvider.OPENAI, OPENAI_KEY), fixture.keys.account().getOrThrow())
            assertEquals(0, fixture.provider.calls)
            // Back goes to the list of Settings, then to the chat that opened the page.
            robot.back()
            robot.waitUntil { robot.composed(scenario, "settings-menu") }
            robot.back()
            robot.click(robot.text(R.string.chat_message_retry))
            robot.waitFor("Fixture response")
            assertEquals(1, fixture.provider.calls)
            assertEquals("Before key", fixture.provider.lastRequest?.turns?.lastOrNull { it.role == "user" }?.text)
        }
    }

    @Test fun rejectedKeyOpensSettings() {
        fixture.install()
        fixture.provider.failure = CloudFailure("auth", "Fixture rejected key", "OpenAI")
        fixture.launch().use { scenario ->
            send("Rejected key")
            // The text of the code names the provider (spec 13.1), never the message of the failure.
            robot.waitFor(robot.text(R.string.failure_auth, "OpenAI"))
            robot.click(robot.text(R.string.open_settings))
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.waitFor(robot.text(R.string.key_ready))
        }
    }

    @Test fun offlineChatErrorNamesTheAccountProvider() {
        fixture.install()
        fixture.provider.failure = java.io.IOException("Fixture network down")
        fixture.launch().use {
            send("Offline question")
            robot.waitFor(robot.text(R.string.chat_offline, "OpenAI"))
            assertTrue(robot.texts().none { "DeepSeek" in it })
        }
    }

    /** Stage S1 (plan of 2026-12-01): a failed search in a Russian chat shows the Russian text of its code, not the English message. */
    @Test fun failedSearchShowsTheTextOfItsCode() {
        fixture.install()
        fixture.provider.failure = CloudFailure("search_no_usable_results", "Search returned no usable sources. Retry the search or ask without web sources.")
        fixture.launch().use { scenario ->
            send("Найди счёт вчерашнего матча")
            robot.waitFor(robot.text(R.string.failure_search_empty))
            assertTrue(robot.composedText(scenario, robot.text(R.string.failure_search_empty)))
            assertTrue(robot.texts().none { "Search returned" in it })
        }
    }

    // Failure case: a plain question gets a reply that Alphy cannot read, and the error speaks of a proposed action that nobody proposed.
    @Test fun anUnreadableAnswerNamesTheAnswer() {
        fixture.install()
        fixture.provider.failure = CloudFailure("tool_invalid", "Fixture unreadable reply")
        fixture.launch().use {
            send("Почему небо голубое?")
            robot.waitFor("Не удалось прочитать ответ. Попробуйте ещё раз.")
            assertTrue(robot.texts().none { "действие" in it })
        }
    }

    /** The field, the consent, and the button stand in one view at 411 × 891 dp, before and after the key is typed. The services below are folded. */
    @Test fun theKeyIsSavedWithoutAScroll() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.waitFor(robot.text(R.string.key_missing))
            val density = fixture.context.resources.displayMetrics.density
            fun inView(label: String) {
                robot.waitFor(label)
                val bottom = robot.bounds(label).bottom / density
                assertTrue("$label ends at $bottom dp", bottom <= 891 - 24)
            }
            val save = robot.text(R.string.consent_and_save)
            for (id in listOf(R.string.key_label, R.string.consent_and_save)) inView(robot.text(id))
            inView(robot.text(R.string.consent_short, robot.text(R.string.settings_ai)))
            typeKey(OPENAI_KEY)
            inView(robot.text(R.string.key_provider))
            inView(robot.text(R.string.consent_short, "OpenAI"))
            inView(save)
            assertFalse(robot.composedText(scenario, robot.text(R.string.exa_key_consent)))
            robot.click(save)
            robot.waitFor(robot.text(R.string.key_ready))
        }
    }

    // Failure case: the search has a ✓ with no Exa key, although each search needs that key.
    @Test fun theSearchIsReadyOnlyWithItsKey() {
        fixture.install()
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.waitUntil { robot.composedText(scenario, robot.text(R.string.ai_feature_search_key)) }
            check(fixture.exa.saveSearchKey("exa-test-only").isSuccess)
            runBlocking { checkNotNull(fixture.model).exaKey.refresh() }
            robot.waitUntil { !robot.composedText(scenario, robot.text(R.string.ai_feature_search_key)) }
        }
    }

    @Test fun deleteKeyStopsCloudUntilNewConsent() {
        fixture.install()
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.waitFor(robot.text(R.string.key_ready))
            robot.reveal(robot.text(R.string.ai_disclosure, "OpenAI"))
            robot.click(robot.text(R.string.ai_disclosure, "OpenAI"))
            // The text opens under the visible title. A scroll before it composes would pass it.
            robot.waitFor(robot.consent("OpenAI"))
            robot.reveal(robot.text(R.string.key_delete))
            robot.click(robot.text(R.string.key_delete))
            robot.assertScreenshotShows(robot.text(R.string.key_delete_text))
            robot.click(robot.text(R.string.delete))
            robot.waitFor(robot.text(R.string.key_missing))
            assertNull(fixture.keys.read().getOrThrow())
            assertFalse(fixture.keys.consented())
            robot.back()
            robot.back()
            send("Without key")
            robot.waitFor(robot.text(R.string.cloud_key_missing))
            assertEquals(0, fixture.provider.calls)
            robot.click(robot.text(R.string.open_settings))
            saveKey()
            robot.back()
            robot.back()
            send("With key again")
            robot.waitFor("Fixture response")
        }
    }

    @Test fun deleteKeyStopsRunningRequest() {
        fixture.provider.gate = CompletableDeferred()
        fixture.install()
        fixture.launch().use { scenario ->
            send("Long request")
            robot.waitUntil { fixture.provider.calls == 1 }
            openSettings(scenario)
            robot.waitFor(robot.text(R.string.key_ready))
            robot.reveal(robot.text(R.string.key_delete), forward = null)
            robot.click(robot.text(R.string.key_delete))
            robot.click(robot.text(R.string.delete))
            robot.waitFor(robot.text(R.string.key_missing))
            fixture.provider.gate!!.complete(Unit)
            robot.waitUntil { fixture.model!!.snapshot.selected?.messages?.lastOrNull()?.status == "cancelled" }
            robot.instrumentation.waitForIdleSync()
            assertNull(fixture.model!!.snapshot.selected?.messages?.find { it.text == "Fixture response" })
            assertEquals(1, fixture.provider.calls)
        }
    }

    // Failure case: a mini-app generation keeps the key in memory, so it runs to its end after «Удалить ключ».
    // With the plan step of the OpenAI account off, the held call is the first call of the agent loop.
    @Test fun deleteKeyStopsRunningGeneration() = deleteKeyStopsTheHeldCall(planStep = false, CloudGenerationStage.AGENT)

    // With the plan step on, the held call is the plan call of a new app.
    @Test fun deleteKeyStopsRunningPlanCall() = deleteKeyStopsTheHeldCall(planStep = true, CloudGenerationStage.APP_FILE)

    /** Holds the first call of a new app, of the stage [held], deletes the key, and expects no later call and no saved candidate. */
    private fun deleteKeyStopsTheHeldCall(planStep: Boolean, held: CloudGenerationStage): Unit = withPlanStep(fixture.context, AiProvider.OPENAI, planStep) {
        fixture.provider.gate = CompletableDeferred()
        fixture.install()
        fixture.launch().use { scenario ->
            robot.waitFor(robot.text(R.string.desktop_prompt))
            val tools = startGeneration()
            robot.waitUntil { fixture.provider.calls == 1 }
            assertEquals(held, fixture.provider.lastRequest?.generationStage)
            openSettings(scenario)
            robot.waitFor(robot.text(R.string.key_ready))
            robot.reveal(robot.text(R.string.key_delete), forward = null)
            robot.click(robot.text(R.string.key_delete))
            // A plan call ends at its first-text limit, and the loop then calls. Only a call after the delete is a failure of the delete.
            assertEquals(1, fixture.provider.calls)
            robot.click(robot.text(R.string.delete))
            robot.waitFor(robot.text(R.string.key_missing))
            fixture.provider.gate!!.complete(Unit)
            robot.waitUntil { !tools.busy }
            robot.instrumentation.waitForIdleSync()
            assertEquals(fixture.provider.lastRequest?.generationStage.toString(), 1, fixture.provider.calls)
            // The draft row exists before the provider call, so the check is that no generated candidate reached the store.
            ToolStore(fixture.context, "${fixture.name}.db-tools.db").use { store ->
                assertTrue(store.tools().isEmpty())
                assertTrue(store.drafts().none { it.candidate != null })
            }
        }
    }

    // Failure case: the chat card offers «Открыть настройки» for an error that the key cannot fix.
    @Test fun networkErrorOffersNoSettings() {
        fixture.install()
        fixture.store.saveConversation(Conversation("network", "Network chat", 1L, 2L, messages = listOf(
            Message("network-u", "user", "Network question", 1L, "sent"),
            Message("network-a", "assistant", "", 2L, "error", error = "Fixture network failure", errorCode = "network"))))
        fixture.store.seedOpenChat("network")
        fixture.launch().use { scenario ->
            robot.waitFor("Fixture network failure")
            assertFalse(robot.composedText(scenario, robot.text(R.string.open_settings)))
        }
    }

    // Failure case: a recreation keeps a typed key that the user did not save.
    @Test fun typedKeyDoesNotSurviveRecreation() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.reveal(robot.text(R.string.key_label), forward = null)
            val empty = keyText()
            robot.enter(robot.text(R.string.key_label), OPENAI_KEY)
            robot.waitUntil { keyText() != empty }
            scenario.recreate()
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.reveal(robot.text(R.string.key_label), forward = null)
            robot.waitUntil { keyText() == empty }
        }
    }

    // Failure case: the 40-character cut of the name keeps half of an emoji.
    @Test fun longNameKeepsWholeCharacters() {
        fixture.install()
        fixture.launch().use { scenario ->
            openSettings(scenario, section = null)
            robot.reveal(robot.text(R.string.settings_name_label))
            val letters = "а".repeat(39)
            robot.enter(robot.text(R.string.settings_name_label), letters + "\uD83D\uDE00")
            robot.waitUntil { fixture.store.load().userName == letters }
        }
    }

    @Test fun assistantLinkOpensSystemSettings() {
        fixture.install()
        val monitor = robot.instrumentation.addMonitor(IntentFilter(Settings.ACTION_VOICE_INPUT_SETTINGS), null, true)
        try {
            fixture.launch().use { scenario ->
                openSettings(scenario, section = null)
                robot.reveal(robot.text(R.string.assistant_title))
                robot.reveal(robot.text(R.string.assistant_pick_hint))
                robot.reveal(robot.text(R.string.assistant_open))
                robot.click(robot.text(R.string.assistant_open))
                robot.waitUntil { monitor.hits == 1 }
            }
        } finally { robot.instrumentation.removeMonitor(monitor) }
    }

    @Test fun nameSurvivesRecreation() {
        fixture.install()
        fixture.launch().use { scenario ->
            openSettings(scenario, section = null)
            robot.reveal(robot.text(R.string.settings_name_label))
            robot.edit(robot.text(R.string.settings_name_label), "Евгений")
            robot.waitUntil { fixture.store.load().userName == "Евгений" }
            scenario.recreate()
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.reveal(robot.text(R.string.settings_name_label))
            robot.waitUntil { robot.field(robot.text(R.string.settings_name_label)).text?.toString() == "Евгений" }
            robot.back()
            robot.waitUntil { !robot.composed(scenario, "settings-pane") }
            robot.openDrawer(scenario)
            robot.waitFor("Евгений")
        }
    }

    @Test fun detectsProviderAndShowsCapabilities() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey("sk-ant-api03-abc")
            robot.selected("Anthropic")
            robot.reveal(robot.text(R.string.ai_feature_images_unavailable, "Anthropic"))
            // The phone recognizes the speech for every provider, so no recording leaves the phone.
            robot.reveal(robot.text(R.string.capability_voice_input_phone))
            robot.reveal(robot.text(R.string.ai_disclosure, "Anthropic"), forward = null)
            robot.click(robot.text(R.string.ai_disclosure, "Anthropic"))
            robot.waitUntil { robot.composedText(scenario, robot.consent("Anthropic")) }
            assertFalse(robot.composedText(scenario, robot.text(R.string.consent_voice_input)))
            robot.reveal(robot.text(R.string.ai_feature_vision_detail))
            assertNull(robot.find(robot.text(R.string.image_enable)))
            assertNull(fixture.keys.account().getOrThrow())
        }
    }

    @Test fun unknownPrefixNeedsProviderChoice() {
        val checks = answerChecks(KeyCheck.ACCEPTED)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey("abc123")
            robot.reveal(robot.text(R.string.key_provider_choose))
            assertFalse(saveEnabled())
            chooseProvider("DeepSeek")
            robot.waitUntil { saveEnabled() }
            pressSave()
            robot.waitFor(robot.text(R.string.key_ready))
            assertEquals(1, checks.get())
            assertEquals(AiAccount(AiProvider.DEEPSEEK, "abc123"), fixture.keys.account().getOrThrow())
        }
    }

    @Test fun rejectedKeyIsNotSaved() {
        answerChecks(KeyCheck.REJECTED)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey(OPENAI_KEY)
            pressSave()
            robot.reveal(robot.text(R.string.key_rejected, "OpenAI"), forward = null)
            // A failed check keeps the message under the button in view, so the status line is above it.
            robot.reveal(robot.text(R.string.key_missing), forward = false)
            assertNull(fixture.keys.account().getOrThrow())
        }
    }

    // Failure case: the next key edit replaces the provider that the user chose, so the key goes to the detected one (spec 6.4).
    @Test fun manualChoiceSurvivesKeyEdit() {
        val providers = java.util.concurrent.CopyOnWriteArrayList<AiProvider>()
        fixture.keyCheck = { providers += it.provider; KeyCheck.ACCEPTED }
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey("sk-abc")
            robot.selected("OpenAI")
            chooseProvider("DeepSeek")
            val before = keyText()
            typeKey("sk-abcd")
            // The field shows one more dot after the edit, so the provider below it is the state after the edit.
            robot.waitUntil { keyText() != before }
            robot.selected("DeepSeek")
            pressSave()
            robot.waitFor(robot.text(R.string.key_ready))
            assertEquals(listOf(AiProvider.DEEPSEEK), providers.toList())
            assertEquals(AiProvider.DEEPSEEK, fixture.keys.account().getOrThrow()?.provider)
        }
    }

    // Failure case: a check without network loses the typed key or saves a key that nobody checked.
    @Test fun offlineCheckKeepsTypedKey() = assertFailedCheckKeepsKey { KeyCheck.UNREACHABLE }

    // Failure case: an exception in the check stops the app, or its text, which can hold the key, shows on screen.
    @Test fun failingCheckKeepsTypedKey() = assertFailedCheckKeepsKey { throw IllegalStateException(CHECK_FAILURE) }

    private fun assertFailedCheckKeepsKey(check: suspend (AiAccount) -> KeyCheck) {
        fixture.keyCheck = check
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            robot.reveal(robot.text(R.string.key_label), forward = null)
            val empty = keyText()
            typeKey(OPENAI_KEY)
            robot.waitUntil { keyText() != empty }
            pressSave()
            robot.reveal(robot.text(R.string.key_unreachable), forward = null)
            robot.reveal(robot.text(R.string.key_label), forward = null)
            robot.waitUntil { keyText() != empty }
            assertNull(fixture.keys.account().getOrThrow())
            assertFalse(fixture.keys.consented())
            assertNull(robot.find(CHECK_FAILURE))
        }
    }

    @Test fun limitedKeyIsSavedWithNotice() {
        answerChecks(KeyCheck.LIMITED)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            saveKey()
            robot.reveal(robot.text(R.string.key_limited), forward = null)
            assertEquals(AiAccount(AiProvider.OPENAI, OPENAI_KEY), fixture.keys.account().getOrThrow())
        }
    }

    @Test fun noCreditKeyIsSavedWithNotice() {
        answerChecks(KeyCheck.NO_CREDIT)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            saveKey(DEEPSEEK_KEY)
            robot.reveal(robot.text(R.string.key_no_credit, "DeepSeek"), forward = null)
            assertEquals(AiAccount(AiProvider.DEEPSEEK, DEEPSEEK_KEY), fixture.keys.account().getOrThrow())
        }
    }

    @Test fun adminKeyBlockedBeforeCheck() {
        val checks = answerChecks(KeyCheck.ACCEPTED)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey("sk-ant-admin01-x")
            robot.selected("Anthropic")
            pressSave()
            robot.reveal(robot.text(R.string.key_admin), forward = null)
            typeKey("sk-ant-api03-ключ")
            pressSave()
            robot.reveal(robot.text(R.string.key_format), forward = null)
            assertEquals(0, checks.get())
            assertNull(fixture.keys.account().getOrThrow())
        }
    }

    // Failure case: a manual choice sends an Anthropic admin key to a different provider (spec 6.5).
    @Test fun adminKeyBlockedForChosenProvider() {
        val checks = answerChecks(KeyCheck.ACCEPTED)
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openSettings(scenario)
            typeKey("sk-ant-admin01-x")
            chooseProvider("OpenAI")
            pressSave()
            robot.reveal(robot.text(R.string.key_admin), forward = null)
            assertEquals(0, checks.get())
            assertNull(fixture.keys.account().getOrThrow())
        }
    }

    @Test fun replacingProviderKeepsConversations() {
        fixture.install(saveKey = false)
        fixture.seedChat("kept", "Kept chat", "Kept message")
        fixture.launch().use { scenario ->
            openSettings(scenario)
            saveKey()
            val first = fixture.keys.consentIdentity()
            assertNotNull(first)
            saveKey(OPENROUTER_KEY)
            robot.waitUntil { fixture.keys.account().getOrNull()?.provider == AiProvider.OPENROUTER }
            assertNotEquals(first, fixture.keys.consentIdentity())
            assertTrue(fixture.keys.consented())
            // The OpenRouter consent adds the routing line.
            // The account changes before the save ends, and the end of the save closes the consent of the typed key, so the tap
            // waits for that end. The open consent can start above the view, so its reveal looks both ways (stage 3, X2).
            robot.waitUntil { !fixture.model!!.keyBusy }
            robot.instrumentation.waitForIdleSync()
            robot.reveal(robot.text(R.string.ai_disclosure, "OpenRouter"), forward = null)
            robot.click(robot.text(R.string.ai_disclosure, "OpenRouter"))
            robot.reveal(robot.text(R.string.consent_openrouter), forward = null)
            assertTrue(fixture.model!!.snapshot.conversations.any { it.id == "kept" })
            assertTrue(fixture.store.load().conversations.any { it.id == "kept" })
        }
    }

    @Test fun guideListsProvidersByCapability() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openGuide(scenario)
            for (p in listOf(AiProvider.OPENROUTER, AiProvider.OPENAI, AiProvider.DEEPSEEK, AiProvider.ANTHROPIC))
                assertTrue(robot.composedLink(scenario, p.displayName, p.profile.keyPage))
            // Each row is the touch target of its link (decision 5), and its gap text stays a separate text.
            fun row(gap: String) {
                robot.reveal(gap)
                robot.assertTarget(gap)
            }
            row(robot.text(R.string.key_guide_all))
            // DeepSeek and Anthropic share one gap text, so the text next to each link is checked in the row order.
            row(robot.text(R.string.key_guide_without_one, robot.text(R.string.key_guide_images)))
            val texts = robot.texts()
            for (p in listOf(AiProvider.OPENROUTER, AiProvider.OPENAI, AiProvider.DEEPSEEK, AiProvider.ANTHROPIC)) {
                val expected = keyGuideGaps(p.profile).firstOrNull()?.let { robot.text(R.string.key_guide_without_one, robot.text(it)) }
                    ?: robot.text(R.string.key_guide_all)
                val link = texts.indexOfFirst { it.startsWith(p.displayName) && it.contains("—") }
                assertTrue("$p in $texts", link >= 0)
                assertEquals(p.name, expected, texts[link + 1])
            }
        }
    }

    @Test fun guideHiddenOnceKeySaved() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            openGuide(scenario)
            saveKey(OPENROUTER_KEY)
            robot.waitUntil { !robot.composedText(scenario, robot.text(R.string.key_help)) }
            robot.reveal(robot.text(R.string.key_delete))
            robot.click(robot.text(R.string.key_delete))
            robot.click(robot.text(R.string.delete))
            robot.waitFor(robot.text(R.string.key_missing))
            robot.reveal(robot.text(R.string.key_help))
        }
    }

    // The image switch moved from «Изображения» into «Что доступно» (spec 14.1).
    @Test fun imageSwitchFollowsTheAccount() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            val settings = checkNotNull(fixture.model).imageGeneration.settings
            openSettings(scenario)
            saveKey(OPENROUTER_KEY)
            robot.reveal(robot.text(R.string.ai_feature_images_paid), forward = null)
            robot.reveal(robot.text(R.string.image_enable), forward = null)
            robot.assertTarget(robot.text(R.string.image_enable))
            robot.click(robot.text(R.string.image_enable))
            robot.waitUntil { settings.enabled }
        }
    }

    private companion object {
        // Fake keys. Each prefix selects one provider (spec 6.3).
        const val OPENAI_KEY = "sk-proj-alpha-test-only"
        const val OPENROUTER_KEY = "sk-or-v1-alpha-test-only"
        val DEEPSEEK_KEY = fakeDeepSeekKey()
        const val CHECK_FAILURE = "Fixture key check failure"
    }
}
