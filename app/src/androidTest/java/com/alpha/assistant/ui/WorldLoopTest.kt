package com.alpha.assistant.ui

import android.Manifest
import android.graphics.Rect
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.cloud.NextStepDecider
import com.alpha.assistant.cloud.ViewDecider
import com.alpha.assistant.memory.*
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibraryEntry
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.testContentBase
import com.alpha.assistant.store.Land
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.StoreFixtures
import com.alpha.assistant.store.StoreFixtures.ARCH
import com.alpha.assistant.store.StoreFixtures.ARCH_STEPS
import com.alpha.assistant.voice.FakeLiveAudio
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LiveProtocol.MARK
import com.alpha.assistant.voice.LivePhase
import com.alpha.assistant.voice.VoiceSettings
import java.io.File
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestName

/**
 * The loop of the knowledge map (knowledge map plan, job 1) with a fake store on loopback, a scripted chat, and a scripted voice: the card of the
 * desk, the trail, the lesson of a stop, the star, and the trail again. The land of the loop has invented ids about bridges, whose lessons are the
 * picture packs of [StoreFixtures], because the test emulators run no 3D scene. The lands of the pictures are the fixtures of GET /api/land of
 * 2026-12-09. Pictures go to the external files directory of the app, folder knowledge-map.
 */
class WorldLoopTest {
    @get:Rule val name = TestName()
    private val fixture = ShellFixture("world")
    private val robot = ShellRobot("world")
    private val socket = FakeLiveTransport()
    private val voice = ScriptedLiveVoice(socket, robot)
    // The name of the arch finds another subject, so only a request of its id tells the arch.
    private val store = StoreFixtures.FakeStore(answer = { StoreFixtures.only(CABLE, pictures = true) }).also { fake ->
        fake.packs = { ids -> if (ids == listOf(LAND_ARCH)) StoreFixtures.only(ARCH, pictures = true) else null }
    }
    private val decideView = ViewDecider.decide
    private val ask = NextIdeas.ask
    private val decideNext = NextStepDecider.decide
    private val mapDir get() = File(fixture.context.filesDir, "${fixture.store.databaseName}-my-map")
    private val memoryName get() = "${fixture.store.databaseName}-memory.db"
    private val pictures get() = File(fixture.context.getExternalFilesDir(null), "knowledge-map").apply { mkdirs() }

    @Before fun base() {
        val base = testContentBase()
        ContentBase.use(base)
        LibrarySearch.use(LibrarySearch(base.entries.map(LibraryEntry::of), null, null, scenesRun = { true }))
        ViewDecider.decide = { _, _, _, _ -> null }
        NextIdeas.ask = { _, _, _ -> JSONObject().put("ideas", JSONArray()).toString() }
        NextStepDecider.decide = { _, _, ids, _ -> ids.take(1) }
        robot.instrumentation.uiAutomation.grantRuntimePermission(fixture.context.packageName, Manifest.permission.RECORD_AUDIO)
        mapDir.deleteRecursively()
        stock(BRIDGES)
        store.world = WORLD
    }

    /** The store holds [land], also as a part of the land of its area. */
    private fun stock(land: String) {
        store.lands[LAND] = land
        store.lands["eng"] = JSONObject(land).put("id", "eng").put("name", "Техника").put("parent", JSONObject.NULL).toString()
    }

    @After fun remove() {
        try {
            fixture.remove()
        } finally {
            store.close()
            mapDir.deleteRecursively()
            fixture.context.deleteDatabase(memoryName)
            fixture.context.deleteSharedPreferences("private-settings-$memoryName")
            ViewDecider.decide = decideView
            NextIdeas.ask = ask
            NextStepDecider.decide = decideNext
            ContentBase.use(null)
            LibrarySearch.use(null)
        }
    }

    /** A chat that answers each call with no text: the walk then tells the stored texts of the steps, with no retell. */
    private class NoTalk : ChatProvider {
        val calls = java.util.concurrent.CopyOnWriteArrayList<CloudRequest>()
        override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
            calls += request
            emit(CloudEvent.RoundComplete("{}", false))
        }
    }

    /** [prepare] writes my map before the model reads it. */
    private fun launch(address: String = store.base, prepare: (MyMap) -> Unit = {}, test: (ActivityScenario<CloudTestActivity>, ShellViewModel) -> Unit) {
        prepare(MyMap(mapDir))
        VoiceSettings(fixture.context, fixture.voiceStore).storeAddress = address
        fixture.install(chat = NoTalk(), liveVoice = fixture.liveVoice(socket, FakeLiveAudio()))
        fixture.launch().use { scenario ->
            val model = checkNotNull(fixture.model)
            robot.waitUntil { !model.loading }
            openWorkspace()
            test(scenario, model)
        }
    }


    // Assistant opens first. The map and its resume card live in Workspace.
    private fun openWorkspace() {
        robot.click(robot.text(R.string.res_workspace))
        robot.waitFor(robot.text(R.string.res_workspace_hint))
    }

    private fun here(model: ShellViewModel) = model.world.trail()?.here

    /**
     * R14, R9, R10, R11, R12: «Начать путешествие» opens the first land of the world with a lesson for the age of the listener, on «Ты здесь!».
     * «Поехали!» starts the voice mode and the store lesson of the stop by its id with no routing call; the done line gives the star, the voice
     * mode ends, and the trail shows the star and the new «Ты здесь!». The card then says «Продолжить» with the next stop.
     */
    @Test fun theLoopFromTheDeskToANewStar() = launch { scenario, model ->
        robot.click(robot.text(R.string.map_start))
        robot.waitFor("Мосты")
        robot.waitFor(robot.text(R.string.map_here))
        assertEquals(LAND_ARCH, here(model))
        // Workspace asks the world and its area for a land with a lesson. The press then asks the land.
        assertEquals(listOf("/api/world" to "", "/api/land?eng" to "", "/api/land?$LAND" to ""), store.mapRequests.toList())
        robot.click(ARCH_TITLE)
        robot.click(robot.text(R.string.map_go))
        robot.waitUntil { socket.connected }
        socket.emit(LIVE_STARTED)
        robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
        ARCH_STEPS.forEach(voice::hear)
        assertEquals(listOf(listOf(LAND_ARCH)), store.idRequests.toList())
        assertEquals(emptyList<String>(), store.questions.toList())
        voice.hear(StoreWalk.doneLine("ru"))
        robot.waitUntil(30_000) { !model.liveVoice.active }
        assertEquals(setOf(LAND_ARCH), model.world.stars)
        assertEquals(CABLE, here(model))
        assertTrue(model.world.changed.containsAll(setOf(CABLE, BEAM)))
        robot.waitFor("Мосты")
        assertEquals(listOf(LAND_ARCH), MyMap(mapDir).stars().map { it.id })
        // The link offer of the walk does not follow a lesson of the trail.
        assertFalse(voice.said().any { it.startsWith(MARK + "Кстати") })
        robot.back()
        robot.waitFor(robot.text(R.string.res_workspace_hint))
        robot.waitFor(robot.text(R.string.map_continue))
        robot.waitFor(CABLE_TITLE)
    }

    /** A goal whose prepared result is a lesson of the map: the done line of that lesson gives the goal its next step. */
    @Test fun aLessonOfTheTrailEndsTheResultOfAGoal() {
        val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation")
        fun <T> memory(read: MemoryStore.() -> T) = MemoryStore(fixture.context, memoryName).use { it.connectedAccount = { account }; it.read() }
        val now = System.currentTimeMillis()
        memory {
            agree(MemoryArea.LEARNING, account, false, now - 3 * MemoryAgenda.HOUR)
            startGoal(writeTalk("Understand bridges", MemoryArea.LEARNING, now - MemoryAgenda.HOUR), setOf(MemoryArea.LEARNING), null, null, now - MemoryAgenda.HOUR)
            val run = checkNotNull(runBlocking { reserveRun(now) })
            assertTrue(markSending(run))
            assertTrue(completeRun(run, AgentResult("synthetic", ResultKind.LESSON, ARCH_TITLE, "", emptyList(), null, null,
                "store:$LAND_ARCH", null, NextStep(NextStep.Kind.ASK, "Next?"), null, false, now), now))
            assertEquals(GoalState.READY, agentGoals().single().state)
        }
        launch { _, model ->
            robot.click(robot.text(R.string.map_start))
            // The prepared result in Workspace has the name of the stop too.
            robot.waitGone(robot.text(R.string.res_workspace_hint))
            robot.click(ARCH_TITLE)
            robot.click(robot.text(R.string.map_go))
            robot.waitUntil { socket.connected }
            socket.emit(LIVE_STARTED)
            robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
            ARCH_STEPS.forEach(voice::hear)
            assertEquals(GoalState.READY, memory { agentGoals().single().state })
            voice.hear(StoreWalk.doneLine("ru"))
            robot.waitUntil(30_000) { !model.liveVoice.active }
            robot.waitUntil { memory { agentGoals().single().state } == GoalState.NEXT }
        }
    }

    /** R10: an open stop with no ready lesson shows «Скоро будет», a shut stop names its needs, and neither starts the voice mode. */
    @Test fun aStopWithNoLessonShowsSoon() = launch(prepare = {
        it.keep(LAND, BRIDGES, "old"); it.star(checkNotNull(Land.parse(BRIDGES)).subjects.first { s -> s.id == LAND_ARCH }); it.last = LAND
    }) { scenario, model ->
        robot.click(robot.text(R.string.map_continue))
        robot.click(BEAM_TITLE)
        robot.waitFor(robot.text(R.string.map_soon))
        var disabled = false
        scenario.onActivity { activity ->
            disabled = robot.nodes(activity, merged = true).any { node -> node.config.contains(SemanticsProperties.Disabled) &&
                node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == robot.text(R.string.map_soon) } == true }
        }
        assertTrue("«Скоро будет» is a disabled button", disabled)
        robot.click(robot.text(R.string.map_close))
        robot.click(DECK_TITLE)
        robot.waitFor(robot.text(R.string.map_first, CABLE_TITLE))
        assertNull(robot.find(robot.text(R.string.map_go)))
        assertFalse(model.liveVoice.active)
    }

    /** R2: a land that grew in the store shows its new stop with «новое» one time, and the request carries the ETag of the stored land. */
    @Test fun aLandThatGrewShowsItsNewStop() = launch(prepare = { it.keep(LAND, BRIDGES, "\"old\""); it.last = LAND; store.lands[LAND] = GROWN }) { _, model ->
        robot.click(robot.text(R.string.map_continue))
        robot.waitFor(ROPE_TITLE)
        assertEquals(setOf(ROPE), model.world.fresh)
        robot.waitFor(robot.text(R.string.map_new))
        assertEquals("/api/land?$LAND" to "\"old\"", store.mapRequests.last())
        // The same land again: the store answers 304, and nothing is new.
        robot.back()
        robot.click(robot.text(R.string.map_continue))
        robot.waitUntil { store.mapRequests.size == 2 }
        robot.waitFor(ROPE_TITLE)
        robot.waitUntil { model.world.fresh.isEmpty() && model.world.trail()?.stops?.size == 5 }
        assertNull(robot.find(robot.text(R.string.map_new)))
    }

    /** R2: with no network the stored land stays; a land that the phone does not have says «Нет связи с хранилищем». */
    @Test fun noNetworkKeepsTheStoredLand() = launch(prepare = { it.keep(LAND, BRIDGES, "old"); it.last = LAND; store.offline = true }) { scenario, model ->
        robot.click(robot.text(R.string.map_continue))
        robot.waitFor(ARCH_TITLE)
        robot.waitUntil { store.mapRequests.isNotEmpty() }
        assertEquals(4, model.world.trail()?.stops?.size)
        assertFalse(model.world.failed)
        // A land that the phone does not have.
        scenario.onActivity { model.world.open("eng.roads") }
        robot.waitFor(robot.text(R.string.map_no_store))
        store.lands["eng.roads"] = JSONObject(BRIDGES).put("id", "eng.roads").put("name", "Дороги").toString()
        store.offline = false
        robot.click(robot.text(R.string.retry))
        robot.waitFor("Дороги")
    }

    /** A refused connection keeps the stored land on the screen, and the app stays open. */
    @Test fun aRefusedConnectionKeepsTheStoredLand() = launch(address = REFUSED, prepare = { it.keep(LAND, BRIDGES, "old"); it.last = LAND }) { _, model ->
        robot.click(robot.text(R.string.map_continue))
        robot.waitFor(ARCH_TITLE)
        // The two tries of the client end at once, because the port refuses them.
        Thread.sleep(1_000)
        assertFalse(model.world.failed)
        robot.back()
        robot.waitFor(robot.text(R.string.map_continue))
    }

    /** With no answer of the store and no stored land, Workspace says it and gives a retry. A later answer gives the card. */
    @Test fun noConnectionInWorkspaceGivesARetry() {
        launch(address = REFUSED) { _, _ ->
            robot.waitFor(robot.text(R.string.map_no_store))
            assertNull(robot.find(robot.text(R.string.map_start)))
            robot.click(robot.text(R.string.retry))
            robot.waitFor(robot.text(R.string.map_no_store))
        }
        launch(prepare = { store.offline = true }) { _, _ ->
            robot.waitFor(robot.text(R.string.map_no_store))
            store.offline = false
            robot.click(robot.text(R.string.retry))
            robot.waitFor(robot.text(R.string.map_start))
            robot.waitGone(robot.text(R.string.map_no_store))
        }
    }

    /** A land whose lessons do not exist yet gives no card, because the card must lead to a lesson. */
    @Test fun aLandWithNoLessonGivesNoCard() = launch(prepare = { stock(NO_LESSONS); it.keep(LAND, NO_LESSONS, "old"); it.last = LAND }) { _, _ ->
        robot.waitFor(robot.text(R.string.desktop_grid_title))
        assertNull("The card leads to no lesson", robot.find(robot.text(R.string.map_continue)))
        robot.waitUntil { store.mapRequests.any { it.first == "/api/world" } }
        robot.awaitFrames(5)
        assertNull(robot.find(robot.text(R.string.map_continue)))
        assertNull(robot.find(robot.text(R.string.map_start)))
        assertNull(robot.find(robot.text(R.string.map_no_store)))
    }

    /** A stop with no lesson does not block the next stop that has one. The arrow and Back return to Workspace. */
    @Test fun aStopWithNoLessonBlocksNoLessonAndBackReturnsToWorkspace() = launch(prepare = { stock(GAP); it.keep(LAND, GAP, "old"); it.last = LAND }) { _, model ->
        robot.click(robot.text(R.string.map_continue))
        robot.waitUntil { here(model) == CABLE }
        robot.click(CABLE_TITLE)
        robot.waitFor(robot.text(R.string.map_go))
        robot.click(robot.text(R.string.map_close))
        robot.click(robot.text(R.string.map_back))
        robot.waitFor(robot.text(R.string.res_workspace_hint))
        robot.click(robot.text(R.string.map_continue))
        robot.waitUntil { here(model) == CABLE }
        robot.back()
        robot.waitFor(robot.text(R.string.res_workspace_hint))
    }

    /** The button of the card keeps its word on one line at a large font on a narrow screen. */
    @Test fun theCardKeepsItsButtonOnOneLineAtALargeFont() {
        val width = fixture.context.resources.displayMetrics.widthPixels
        val font = robot.shell("settings get system font_scale").trim()
        try {
            robot.shell("wm density ${width * 160 / 360}")
            robot.shell("settings put system font_scale 1.5")
            robot.waitUntil { android.content.res.Resources.getSystem().configuration.fontScale == 1.5f }
            launch(prepare = { it.keep(LAND, BRIDGES, "old"); it.last = LAND }) { scenario, _ ->
                robot.waitFor(robot.text(R.string.map_continue))
                val button = robot.composedTextFit(scenario, "map-card").single { it.first == robot.text(R.string.map_continue) }
                savePicture("desk-card-360dp-font15")
                assertEquals("«${button.first}» lines", 1, button.second)
            }
        } finally {
            robot.shell(if (font == "null") "settings delete system font_scale" else "settings put system font_scale $font")
            robot.shell("wm density reset")
        }
    }

    /** R14: with no store address the desk has no card, and nothing reaches a store. */
    @Test fun noStoreAddressGivesNoCard() = launch(address = "") { _, _ ->
        robot.waitFor(robot.text(R.string.desktop_grid_title))
        assertNull(robot.find(robot.text(R.string.map_start)))
        assertNull(robot.find(robot.text(R.string.map_continue)))
        assertEquals(0, store.requests)
    }

    /**
     * Review focus 5: at 360 dp no name plate covers another stop, and «Ты здесь!» covers no plate. Every Alphy activity keeps font scale 1.0
     * (AlphyActivity), so the font of the app at 360 dp is its largest font. The pictures of the desk card and of the trail of the two areas
     * (meadow and space) are taken here.
     */
    @Test fun theTrailAt360dpAndTheLargestFont() {
        val width = fixture.context.resources.displayMetrics.widthPixels
        store.lands[NUMBER] = robot.testAsset("knowledge-map/land-math.number.json")
        store.lands["space"] = robot.testAsset("knowledge-map/land-space.json")
        val number = checkNotNull(Land.parse(robot.testAsset("knowledge-map/land-math.number.json")))
        try {
            robot.shell("wm density ${width * 160 / 360}")
            // A few stars, so the picture shows each state of a stop.
            launch(prepare = { map -> number.subjects.take(3).forEach(map::star); map.last = NUMBER }) { scenario, model ->
                fun show(topic: String, picture: String) {
                    scenario.onActivity { model.world.open(topic) }
                    robot.waitUntil(15_000) { model.world.topic == topic && model.world.trail()?.stops?.isNotEmpty() == true }
                    robot.waitFor(robot.text(R.string.map_here))
                    Thread.sleep(800)
                    savePicture(picture)
                    checkPlates(scenario, model)
                }
                robot.waitFor(robot.text(R.string.map_start))
                savePicture("desk-card-start-360dp")
                robot.click(robot.text(R.string.map_start))
                show(NUMBER, "trail-meadow-360dp")
                robot.back()
                robot.waitFor(robot.text(R.string.map_continue))
                // The exit of the trail ends before the picture.
                Thread.sleep(1_200)
                savePicture("desk-card-360dp")
                robot.click(robot.text(R.string.map_continue))
                show("space", "trail-space-360dp")
            }
        } finally {
            robot.shell("wm density reset")
        }
    }

    private fun checkPlates(scenario: ActivityScenario<CloudTestActivity>, model: ShellViewModel) {
        val stops = checkNotNull(model.world.trail()).stops.map { it.subject.id }
        fun box(tag: String): Rect? = robot.composedBoundsIn(scenario, tag) { true }
        val plates = stops.associateWith { checkNotNull(box("plate:$it")) { "no plate $it" } }
        val boxes = stops.associateWith { checkNotNull(box("stop:$it")) }
        for (a in stops) for (b in stops) if (a != b) {
            assertFalse("the plate of $a covers the stop $b: ${plates[a]} ${boxes[b]}", Rect.intersects(plates.getValue(a), boxes.getValue(b)))
        }
        val label = box("here-label")
        if (label != null) plates.forEach { (id, plate) -> assertFalse("«Ты здесь!» covers the plate of $id", Rect.intersects(label, plate)) }
    }

    private fun savePicture(picture: String) = robot.saveScreen(File(pictures, "$picture.png"))

    private companion object {
        /** No program listens on this port, so the connection is refused at once. */
        const val REFUSED = "http://127.0.0.1:9"
        const val LAND = "eng.bridges"
        /** The arch in the land has a merged id: its lesson pack tells the subject [ARCH], and the star still goes to the stop of the land. */
        const val LAND_ARCH = "eng.bridges.arch_bridge"
        const val NUMBER = "math.number"
        const val ARCH_TITLE = "Арочный мост"
        const val CABLE = StoreFixtures.CABLE
        const val CABLE_TITLE = "Вантовый мост"
        const val DECK_TITLE = "Настил моста"
        const val BEAM = "eng.bridges.beam"
        const val BEAM_TITLE = "Балочный мост"
        const val ROPE = "eng.bridges.rope_bridge"
        const val ROPE_TITLE = "Верёвочный мост"

        fun subject(id: String, name: String, needs: List<String>, ready: Boolean, picture: String? = null) = JSONObject().put("id", id).put("topic", LAND)
            .put("name", name).put("line", "$name: как он держится.").put("age", 7).put("needs", JSONArray(needs)).put("page", ready)
            .apply { picture?.let { put("picture", it) } }

        fun land(vararg subjects: JSONObject) = JSONObject().put("id", LAND).put("name", "Мосты").put("parent", "eng").put("area", "eng")
            .put("subjects", JSONArray(subjects.toList())).toString()

        /** The arch opens the cable bridge and the beam bridge; the cable bridge opens the deck, which has no lesson; the stone bridge has no link (fog). */
        val BRIDGES = land(subject(LAND_ARCH, ARCH_TITLE, emptyList(), true, StoreFixtures.hash("arch.png")), subject(CABLE, CABLE_TITLE, listOf(LAND_ARCH), true),
            subject(StoreFixtures.DECK, DECK_TITLE, listOf(CABLE), false), subject(BEAM, BEAM_TITLE, listOf(LAND_ARCH, "other.land.subject"), false),
            subject("eng.bridges.stone", "Каменный мост", emptyList(), false))
        private fun lessons(ready: (String) -> Boolean) = land(*JSONObject(BRIDGES).getJSONArray("subjects").let { list ->
            (0 until list.length()).map { list.getJSONObject(it).apply { put("page", ready(getString("id"))) } } }.toTypedArray())
        /** The bridges before the store has a lesson, and the bridges whose first stop alone has no lesson. */
        val NO_LESSONS = lessons { false }
        val GAP = lessons { it == CABLE }
        /** The same land with one more stop on the road of the beam bridge. */
        val GROWN = land(*JSONObject(BRIDGES).getJSONArray("subjects").let { list -> (0 until list.length()).map(list::getJSONObject) }.toTypedArray(),
            subject(ROPE, ROPE_TITLE, listOf(BEAM), false))
        /** A world whose first topic with a subject at age 8 is the land of the bridges. */
        val WORLD = JSONObject().put("bands", JSONArray(listOf(0, 3, 5, 7, 9, 11, 13, 15, 18))).put("areas", JSONArray(listOf(
            JSONObject().put("id", "eng").put("name", "Техника").put("topics", JSONArray(listOf(
                JSONObject().put("id", "eng.toys").put("name", "Игрушки").put("counts", JSONArray(listOf(2, 0, 0, 0, 0, 0, 0, 0, 0))),
                JSONObject().put("id", LAND).put("name", "Мосты").put("counts", JSONArray(listOf(0, 0, 0, 5, 0, 0, 0, 0, 0))))))))).toString()
    }
}
