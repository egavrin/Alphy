package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.LiveVoice
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.next.InterestProfile
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.Listener
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.VoiceSettings
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/**
 * The telling plan of 2026-12-02 (T1 and T2): the choice «Кто слушает» in «Голос» with four values, the child of 7 to 10 by default. The choice
 * survives a restart, and the next session start of the voice mode and the idea call of the next step get the rules of telling of that listener.
 */
class ListenerChoiceTest {
    private val fixture = ShellFixture("listener-choice")
    private val robot = ShellRobot("listener-choice")
    private val ask = NextIdeas.ask
    private val ideaCalls = CopyOnWriteArrayList<CloudRequest>()
    private val settings get() = VoiceSettings(fixture.context, fixture.voiceStore)
    private fun telling(listener: Listener) = AppFilePrompt.load(fixture.context).telling(listener.key)

    private val vectors = InterestProfile.vectors

    // The idea call reads the base, the search, and the profile: the test base and fixed vectors keep it fast (as OfferRehearsalTest).
    @Before fun script() {
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        InterestProfile.vectors = { _, texts -> texts.map { floatArrayOf(1f, 0f) } }
        NextIdeas.ask = { _, request, _ -> ideaCalls += request; null }
    }

    @After fun remove() {
        try {
            fixture.model?.interests?.let { profile -> runBlocking { withTimeoutOrNull(10_000) { profile.idle() } } }
            fixture.remove()
            fixture.context.deleteDatabase("${fixture.store.databaseName}-interests.db")
        } finally {
            NextIdeas.ask = ask
            InterestProfile.vectors = vectors
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    /**
     * One launch, a restart of the app for the store: with [choose], «Взрослый» is chosen in «Голос». Gives the instructions of the first
     * `session.start` of the voice mode and the system text of one idea call.
     */
    private fun launched(choose: Boolean): Pair<String, String> {
        ideaCalls.clear()
        val socket = FakeLiveTransport()
        fixture.install(liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            if (choose) {
                robot.openDrawer(scenario)
                robot.click(robot.text(R.string.settings))
                robot.awaitDrawerClosed(scenario)
                robot.waitUntil { robot.composed(scenario, "settings-pane") }
                robot.click(robot.text(R.string.settings_voice))
                listOf(R.string.listener, R.string.listener_child_4_6, R.string.listener_child_7_10, R.string.listener_teen).forEach { robot.reveal(robot.text(it)) }
                val adult = robot.text(R.string.listener_adult)
                robot.reveal(adult)
                robot.click(adult)
                robot.waitUntil { settings.listener == Listener.ADULT }
            }
            scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil { socket.sentOf("session.start").isNotEmpty() }
            val instructions = socket.sentOf("session.start").first().getJSONObject("session").getString("instructions")
            lateinit var ideas: Deferred<*>
            scenario.onActivity { ideas = model.startIdeas("Почему небо голубое?", null, false, 0L) }
            runBlocking { ideas.await() }
            return instructions to ideaCalls.single().systemInstructions
        }
    }

    /** T1 and T2: the default listener, then «Взрослый», which the store keeps after a restart and the next session start takes. */
    @Test fun theChosenListenerReachesTheVoiceAndTheIdeaCall() {
        assertEquals(Listener.CHILD_7_10, settings.listener)
        val (instructions, ideas) = launched(choose = false)
        assertEquals(LiveProtocol.instructions(LiveVoice.FEMALE, telling(Listener.CHILD_7_10)), instructions)
        assertTrue(ideas, telling(Listener.CHILD_7_10) in ideas)
        val (chosen, chosenIdeas) = launched(choose = true)
        assertEquals(Listener.ADULT, settings.listener)
        assertTrue(chosenIdeas, telling(Listener.ADULT) in chosenIdeas)
        assertEquals(LiveProtocol.instructions(LiveVoice.FEMALE, telling(Listener.ADULT)), chosen)
        val (restarted, _) = launched(choose = false)
        assertEquals(Listener.ADULT, settings.listener)
        assertEquals(LiveProtocol.instructions(LiveVoice.FEMALE, telling(Listener.ADULT)), restarted)
    }
}
