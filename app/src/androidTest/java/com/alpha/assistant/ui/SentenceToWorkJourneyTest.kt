package com.alpha.assistant.ui

import android.Manifest
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.memory.*
import com.alpha.assistant.next.InterestProfile
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.Listener
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.util.UUID

/**
 * From one sentence to a ready result, in the real shell with a scripted provider. The journeys that start with a sentence need the talk
 * reader and the real answer of a card. The others put their card on the screen themselves.
 */
class SentenceToWorkJourneyTest {
    private val fixture = ShellFixture("sentence-to-work")
    private val robot = ShellRobot("sentence-to-work")
    private val socket = FakeLiveTransport()
    private val voice = ScriptedLiveVoice(socket, robot)
    private val reader = ReadingProvider(fixture.provider)
    private val model get() = checkNotNull(fixture.model)
    private val store get() = model.memoryStore
    private val area = MemoryArea.HEALTH
    private val sentence = "Хочу две недели следить за сном"
    private val goalText = "Следить за сном"
    private val ask = NextIdeas.ask
    private val vectors = InterestProfile.vectors

    @Before fun permit() {
        NextIdeas.ask = { _, _, _ -> null }
        InterestProfile.vectors = { _, texts -> texts.map { floatArrayOf(1f, 0f) } }
        // Without it, the first agreement opens the question of Android over the app.
        robot.instrumentation.uiAutomation.grantRuntimePermission(fixture.context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    @After fun remove() {
        NextIdeas.ask = ask
        InterestProfile.vectors = vectors
        fixture.awaitInterests()
        fixture.remove()
        for (part in listOf("memory", "agent", "courses", "interests")) fixture.context.deleteDatabase("${fixture.store.databaseName}-$part.db")
        fixture.context.deleteSharedPreferences("private-settings-${fixture.store.databaseName}-memory.db")
    }

    private fun shell(test: (ActivityScenario<CloudTestActivity>) -> Unit) {
        fixture.install(chat = reader, liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        fixture.launch().use { scenario ->
            robot.waitUntil { !model.loading && model.accountProvider != null && model.memoryPage.suggestions.ready }
            store.connectedAccount = { model.memoryPage.recipient }
            scenario.onActivity { model.memoryPage.refresh() }
            robot.waitUntil { model.memoryPage.facts != null }
            test(scenario)
        }
    }

    private fun say(text: String) {
        val before = fixture.provider.calls
        robot.edit(robot.text(R.string.composer_label), text)
        robot.click(robot.text(R.string.composer_send))
        robot.waitUntil { fixture.provider.calls > before && model.activeRequestMessageId == null }
        robot.waitUntil { reader.reads.isNotEmpty() }
    }

    private fun card(scenario: ActivityScenario<CloudTestActivity>): SuggestionEntry {
        val item = TalkItem(ItemKind.GOAL, area, goalText, goalText, "u", LocalDate.now().plusDays(14), null, null, stated = true, target = null, quiet = false, alsoReads = emptySet())
        return SuggestionEntry(UUID.randomUUID().toString(), model.snapshot.selectedId, System.currentTimeMillis(), MemoryProposal(goalText, area, model.accountProvider, false),
            kind = CardKind.AGREEMENT, item = item).also { card ->
            scenario.onActivity { model.memoryPage.suggestions.show(SuggestionBook(pending = listOf(card))) }
        }
    }

    private fun agreed() = store.cloudRules().areas.filterValues { it.mode == CloudMode.PROACTIVE }.keys

    /** The background job of [goal] ends while the app is away, and the owner comes back. */
    private fun finishWork(scenario: ActivityScenario<CloudTestActivity>, title: String) {
        scenario.moveToState(Lifecycle.State.CREATED)
        GoalSeed(store, checkNotNull(model.memoryPage.recipient)).run {
            complete(store.agentGoals().single(), result(ResultKind.SCREEN, title), System.currentTimeMillis() + 3 * 60_000)
        }
        scenario.moveToState(Lifecycle.State.RESUMED)
    }

    private fun startVoice(scenario: ActivityScenario<CloudTestActivity>) {
        robot.allowMicrophone(scenario)
        val starts = socket.types().count { it == "session.start" }
        scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
        robot.waitUntil { socket.types().count { it == "session.start" } == starts + 1 }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
    }

    @Test fun oneSentenceAndOneTapGiveAReadyResult() = shell { scenario ->
        reader.items = listOf(readerItem(sentence, area = area, text = goalText))
        say(sentence)
        robot.waitFor(robot.text(R.string.talk_allow_ask))
        assertTrue(store.agentGoals().isEmpty())
        robot.click(robot.text(R.string.talk_allow, areaName()))
        robot.waitUntil { store.agentGoals().singleOrNull()?.fact?.text == goalText }
        assertEquals(setOf(area), agreed())
        robot.waitFor(robot.text(R.string.talk_undo))
        finishWork(scenario, "Дневник сна")
        robot.waitFor("Дневник сна")
        robot.click(robot.text(R.string.goalwork_open))
        robot.waitFor("Спросить про анализы")
        robot.waitUntil { store.agentGoals().single().opened }
    }

    @Test fun aSecondSentenceOfTheAreaNeedsNoTap() = shell {
        store.agree(area, checkNotNull(model.memoryPage.recipient), false, System.currentTimeMillis())
        reader.items = listOf(readerItem("Хочу пить больше воды", area = area, text = "Пить больше воды"))
        say("Хочу пить больше воды")
        robot.waitUntil { store.agentGoals().singleOrNull()?.fact?.text == "Пить больше воды" }
        robot.waitFor(robot.text(R.string.talk_receipt_goal, "Пить больше воды"))
        assertNull(robot.find(robot.text(R.string.talk_allow_ask)))
    }

    @Test fun undoRemovesTheGoalBeforeARequest() = shell {
        store.agree(area, checkNotNull(model.memoryPage.recipient), false, System.currentTimeMillis())
        reader.items = listOf(readerItem(sentence, area = area, text = goalText))
        say(sentence)
        robot.waitUntil { store.agentGoals().size == 1 }
        robot.click(robot.text(R.string.talk_undo))
        robot.waitUntil { store.agentGoals().isEmpty() }
        assertNull(runBlocking { store.reserveRun(System.currentTimeMillis() + MemoryAgenda.HOUR) })
        assertTrue(store.runRecords().isEmpty())
        assertEquals("The reader is the one request.", 1, reader.reads.size)
    }

    @Test fun chooseAreasShowsSevenSwitches() = shell { scenario ->
        fixtureChat(scenario)
        card(scenario)
        robot.reveal(robot.text(R.string.talk_choose), forward = null)
        robot.click(robot.text(R.string.talk_choose))
        robot.waitFor(robot.text(R.string.talk_areas_title))
        scenario.onActivity { activity ->
            val switches = robot.nodes(activity, merged = true).count {
                it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.Role) { null } == androidx.compose.ui.semantics.Role.Switch
            }
            assertEquals(7, switches)
        }
        for (one in listOf(MemoryArea.ME, MemoryArea.HEALTH, MemoryArea.PEOPLE, MemoryArea.LEARNING, MemoryArea.WORK, MemoryArea.FINANCES, MemoryArea.LIFE))
            robot.waitFor(robot.text(one.label))
        robot.click(robot.text(MemoryArea.WORK.label))
        robot.waitFor(robot.instrumentation.targetContext.resources.getQuantityString(R.plurals.talk_allow_count, 2, 2))
        robot.back()
        robot.waitGone(robot.text(R.string.talk_areas_title))
        assertTrue("No agreement without the button.", agreed().isEmpty())
    }

    @Test fun savedRecordsStayOffAndShowTheirNumber() = shell { scenario ->
        repeat(3) { store.writeTalk("Synthetic health note $it", MemoryArea.HEALTH) }
        store.writeTalk("Synthetic work note", MemoryArea.WORK)
        scenario.onActivity { model.memoryPage.refresh() }
        robot.waitUntil { model.memoryPage.facts?.size == 4 }
        fixtureChat(scenario)
        card(scenario)
        val label = robot.text(R.string.talk_allow_saved, 3)
        robot.reveal(label, forward = null)
        val row = generateSequence(robot.waitFor(label)) { it.parent }.first { it.isCheckable }
        assertEquals(android.view.accessibility.AccessibilityNodeInfo.CHECKED_STATE_FALSE, row.checked)
    }

    @Test fun theFirstCardSaysWhatUndoCannotTakeBack() = shell { scenario ->
        fixtureChat(scenario)
        card(scenario)
        robot.waitFor(robot.text(R.string.talk_allow_data, robot.text(area.label), "OpenAI"))
    }

    @Test fun theVoiceMentionsTheCardOnceAndASpokenYesGivesNoAgreement() = shell { scenario ->
        startVoice(scenario)
        voice.say("Хочу лучше спать", "d1")
        voice.hear("Fixture response.")
        val card = card(scenario)
        robot.waitFor(robot.text(R.string.talk_allow_ask))
        val mention = robot.text(R.string.talk_voice_allow)
        robot.waitUntil(20_000) { voice.said().any { mention in it } }
        voice.say("Да", "d2")
        voice.hear("Fixture response.")
        // The same card again, for example after the voice was silent.
        scenario.onActivity { model.memoryPage.suggestions.show(SuggestionBook()) }
        scenario.onActivity { model.memoryPage.suggestions.show(SuggestionBook(pending = listOf(card))) }
        voice.say("Расскажи дальше", "d3")
        voice.hear("Fixture response.")
        robot.awaitFrames(60)
        assertEquals(1, voice.said().count { mention in it })
        assertTrue(agreed().isEmpty())
        assertTrue(store.agentGoals().isEmpty())
    }

    /** A child can speak in the talk and can tap its screen, so this question waits for its end. */
    @Test fun theQuestionWhoseWordsWaitsForTheEndOfTheTalk() = shell { scenario ->
        val settings = model.voice.settings
        val listener = settings.listener
        settings.listener = Listener.CHILD_7_10
        try {
            reader.items = listOf(readerItem(sentence, area = area, text = goalText))
            startVoice(scenario)
            voice.say(sentence, "d1")
            voice.hear("Fixture response.")
            robot.waitUntil { model.memoryPage.suggestions.inChat(model.snapshot.selectedId)?.kind == CardKind.IS_IT_YOU }
            voice.say("Расскажи дальше", "d2")
            voice.hear("Fixture response.")
            robot.awaitFrames(60)
            assertNull(robot.find(robot.text(R.string.talk_you)))
            assertFalse(voice.said().any { robot.text(R.string.talk_voice_question) in it })
            scenario.onActivity { model.endLiveVoice() }
            robot.waitFor(robot.text(R.string.talk_you))
            assertTrue(store.list().isEmpty())
        } finally { settings.listener = listener }
    }

    @Test fun theNextTalkMentionsAnUnopenedResultOnce() = shell { scenario ->
        GoalSeed(store, checkNotNull(model.memoryPage.recipient)).run {
            agree(area)
            complete(goal(goalText, area), result(ResultKind.SCREEN, "Дневник сна"))
        }
        val news = robot.text(R.string.talk_voice_ready)
        startVoice(scenario)
        voice.say("Почему небо синее", "d1")
        voice.hear("Fixture response.")
        robot.waitUntil(20_000) { voice.said().any { news in it } }
        assertFalse("The voice says no private text.", voice.said().any { "Дневник сна" in it || goalText in it })
        scenario.onActivity { model.endLiveVoice() }
        robot.waitUntil { !model.liveVoice.active }
        startVoice(scenario)
        voice.say("А трава", "e1")
        voice.hear("Fixture response.")
        robot.awaitFrames(60)
        assertEquals(1, voice.said().count { news in it })
    }

    @Test fun newGoalIsInTheMemoryMenuOnly() = shell { scenario ->
        store.setGoalsEnabled(true)
        scenario.recreate()
        robot.waitFor(robot.text(R.string.composer_label))
        robot.awaitFrames(30)
        assertNull(robot.find(robot.text(R.string.goal_new)))
        robot.click(robot.text(R.string.res_memory))
        robot.click(robot.text(R.string.vault_options))
        robot.click(robot.text(R.string.goal_new))
        robot.waitFor(robot.text(R.string.goal_private))
    }

    private fun areaName() = fixture.context.resources.let { it.getString(R.string.talk_allow, "\u0000") }.let {
        // The button has the area in the genitive, so the test reads the label from the screen.
        val (before, after) = it.split("\u0000")
        robot.waitUntil { robot.texts().any { text -> text.startsWith(before) && text.endsWith(after) } }
        robot.texts().first { text -> text.startsWith(before) && text.endsWith(after) }.removePrefix(before).removeSuffix(after)
    }

    private fun fixtureChat(scenario: ActivityScenario<CloudTestActivity>) {
        robot.edit(robot.text(R.string.composer_label), "Почему я плохо сплю")
        robot.click(robot.text(R.string.composer_send))
        robot.waitUntil { model.snapshot.selectedId != null && fixture.provider.calls > 0 && model.activeRequestMessageId == null }
        robot.waitFor("Fixture response")
    }
}
