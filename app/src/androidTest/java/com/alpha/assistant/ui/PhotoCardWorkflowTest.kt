package com.alpha.assistant.ui

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.core.app.ActivityScenario
import com.alpha.assistant.CloudTestActivity
import com.alpha.assistant.R
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSearchProvider
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.data.Draft
import com.alpha.assistant.data.Source
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.CHAT_CARD_TAG
import com.alpha.assistant.tools.STAGE_PICTURE_TAG
import com.alpha.assistant.tools.Scripted
import com.alpha.assistant.tools.ToolSpec
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.tools.appfile.AppFilePrompt
import com.alpha.assistant.tools.photoDir
import com.alpha.assistant.voice.FakeLiveTransport
import com.alpha.assistant.voice.LiveProtocol
import com.alpha.assistant.voice.classified
import com.alpha.assistant.voice.inputDelta
import com.alpha.assistant.voice.liveDecision
import com.alpha.assistant.voice.liveDelegation
import com.alpha.assistant.voice.LIVE_STARTED
import com.alpha.assistant.voice.LivePhase
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The photo card of a spoken screen (photo card plan, photo skip R1 to R6): the real shell, kit, and sandbox draw a screen of the template photos
 * or the ship template for a request with no base picture, and a fake Exa source and a fake download give the photos with no network.
 */
class PhotoCardWorkflowTest {
    private val fixture = ShellFixture("photo-card")
    private val robot = ShellRobot("photo-card")
    private val socket = FakeLiveTransport()
    private val shell = TemplateShell(fixture, robot, socket)
    private val downloads = AtomicInteger()
    private val network = AtomicBoolean(true)
    @After fun remove() = shell.remove()

    /** Each download gives the test photo of its URL, while [network] is on. */
    private fun serve() {
        fixture.photoOpen = { url -> if (network.get()) { downloads.incrementAndGet(); photoReply(url, testJpeg(WOMBAT_PHOTOS.indexOfFirst { it.url == url })) } else null }
    }

    /**
     * A screen of photos (photo skip, R1 to R4): the template call offers the template photos, the model draws nothing, and the card stands in
     * the place of the picture. It shows «Ищу фото…» first, then the photos in the same place, with the caption under it.
     */
    @Test fun aPhotoScreenWaitsThenFillsItsCard() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, phases -> DialogueRecorder().use { recorder ->
            // The recorder of the paid check gives the time to the first photo and the photo count.
            recorder.watch(model)
            recorder.speechEnd(SystemClock.elapsedRealtimeNanos())
            val before = shell.messages(model).size
            socket.say(WOMBAT, "d1", 100)
            // R4: the screen shows before the photos, with «Ищу фото…» in the place of the picture and the caption under it.
            robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, WOMBAT_TITLE) && robot.composedTextIn(scenario, PHOTO_WAIT_TAG, WAIT) &&
                robot.composedTextIn(scenario, STAGE, WOMBAT_CAPTION) }
            shell.waitForTheAnswer(model, before)
            val app = shell.shown(model)
            assertTrue("the card still waits", robot.composed(scenario, PHOTO_WAIT_TAG))
            assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
            // R1 and R2: the grant gives the template call the line of the template photos, and its trace mark says so.
            assertTrue(talk.templateInputs().toString(), talk.templateInputs().first().contains(photosLine()))
            assertTrue(phases.toString(), phases.any { it.startsWith("library_candidates:") && it.endsWith(" photos") })
            val waiting = cardBounds(scenario)
            // The say line of the screen goes to the voice after the scene, so the count starts after it.
            shell.finalFile(model, app.id)
            robot.awaitFrames(20)
            val said = socket.commentary() + socket.thinking()
            release.complete(Unit)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            assertEquals(0, shownDot(scenario))
            // The photos fill the waiting card: it does not move, and the caption stays under it.
            val card = cardBounds(scenario)
            assertEquals(waiting, card)
            // Finding 7: the card decodes the shown photo at its own size, and the middle of the card has the color of that photo.
            val order = checkNotNull(model.screenPhotos).photos.map { WOMBAT_PHOTOS.indexOf(it.picture) }
            robot.waitUntil(5_000) { showsPhoto(card, order[0]) }
            assertTrue("the caption is under the card", captionBounds(scenario).top >= card.bottom)
            assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
            // TalkBack reads each photo as «Фото N из M, <site>».
            // The photos come in the order in which they decode.
            val shown = checkNotNull(model.screenPhotos).photos.map { it.picture }
            assertEquals(WOMBAT_PHOTOS.toSet(), shown.toSet())
            val described = descriptions(scenario)
            assertTrue(described.toString(), "Фото 1 из 5, ${shown[0].site}" in described)
            assertTrue(robot.composedNode(scenario) { it.getOrNull(SemanticsProperties.CollectionInfo)?.columnCount == 5 })
            swipe(card, 0.8f, 0.2f)
            robot.waitUntil { shownDot(scenario) == 1 }
            robot.waitUntil(5_000) { showsPhoto(card, order[1]) }
            // A swipe back to the first photo moves the pager, not the drawer.
            swipe(card, 0.2f, 0.8f)
            robot.waitUntil { shownDot(scenario) == 0 }
            robot.awaitFrames(20)
            var drawer = -1f
            scenario.onActivity { drawer = robot.drawerRight(it) }
            assertEquals(0f, drawer)
            // A tap on the pill opens the page of the photo, and a tap on the photo opens nothing.
            val opened = CopyOnWriteArrayList<Intent>()
            val monitor = object : Instrumentation.ActivityMonitor() {
                override fun onStartActivity(intent: Intent): Instrumentation.ActivityResult {
                    opened += Intent(intent)
                    return Instrumentation.ActivityResult(Activity.RESULT_CANCELED, null)
                }
            }
            robot.instrumentation.addMonitor(monitor)
            try {
                robot.shell("input tap ${card.centerX()} ${card.centerY()}")
                robot.awaitFrames(20)
                assertTrue(opened.isEmpty())
                val pill = pillBounds(scenario, card)
                robot.shell("input tap ${pill.centerX()} ${pill.centerY()}")
                robot.waitUntil { opened.isNotEmpty() }
                assertEquals(listOf(Intent.ACTION_VIEW to shown[0].page), opened.map { it.action to it.dataString })
            } finally { robot.instrumentation.removeMonitor(monitor) }
            // R5: each photo is a source chip of the reply, and its screen stores the set.
            robot.waitUntil { shell.messages(model).last().sources.map(Source::url).containsAll(WOMBAT_PHOTOS.map { it.page }) }
            robot.waitUntil { storedSet(app.id)?.length() == 5 }
            assertEquals(5, downloads.get())
            // The late chips change the stored reply only: the voice gets no new text.
            assertEquals(said, socket.commentary() + socket.thinking())
            val times = recorder.report().getJSONArray("requests").getJSONObject(0)
            assertEquals(5, times.getInt("photos"))
            assertTrue(times.toString(), times.getLong("firstPhotoMs") > 0)
        } }
    }

    /**
     * The owner's phone (Alpha 39): the photos came 2 to 5 s after the screen, because the search started at the frame of the caption, at the
     * end of the template call. The first line of the call gives the frame, so the search starts and «Ищу фото…» shows before the caption comes.
     */
    @Test fun thePhotoSearchStartsAtTheFirstLineOfTheCall() {
        val talk = PhotoTalk(templateReply = firstLineFirst()) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            robot.waitUntil(30_000) { talk.asked.isNotEmpty() && robot.composed(scenario, PHOTO_CARD_TAG) }
            assertFalse("the caption has not come", robot.composedTextIn(scenario, STAGE, WOMBAT_CAPTION))
            assertTrue(robot.composedTextIn(scenario, STAGE, WOMBAT_TITLE))
            robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, WOMBAT_CAPTION) && dots(scenario) == 5 }
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
            shell.shown(model)
        }
    }

    /**
     * The owner's phone (Alpha 39): «Ищу фото…» went away, the stage showed no card for some seconds, and then the photos came. From its first
     * frame to its first photo the card stays on the stage, also while the preview ends and the screen is stored. The stage is read each 50 ms.
     */
    @Test fun theCardStaysFromItsFirstFrameToItsFirstPhoto() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val before = shell.messages(model).size
            socket.say(WOMBAT, "d1", 100)
            robot.waitUntil(30_000) { robot.composed(scenario, PHOTO_CARD_TAG) }
            val missing = ArrayList<Long>()
            val start = SystemClock.elapsedRealtime()
            fun sample() { if (!robot.composed(scenario, PHOTO_CARD_TAG)) missing += SystemClock.elapsedRealtime() - start; Thread.sleep(50) }
            // The answer, the stored screen, and its final file come while the card waits.
            while (shell.messages(model).size <= before || shell.messages(model).last().status != "complete") sample()
            val app = shell.shown(model)
            while (shell.finalFile(model, app.id) == null) sample()
            repeat(20) { sample() }
            release.complete(Unit)
            while (dots(scenario) != 5) { sample(); check(SystemClock.elapsedRealtime() - start < 30_000) { "no photos" } }
            assertEquals("the stage had no card at these ms: $missing", emptyList<Long>(), missing)
        }
    }

    /** The owner's phone (Alpha 39): the photos of a new screen drew over the chart before it. The card never stands over the table before it. */
    @Test fun aNewPhotoScreenAfterATableShowsNoRowOfTheTable() {
        val talk = TableThenPhotosTalk()
        serve()
        shell.live(talk) { scenario, model, phases ->
            socket.say(DataTalk.DATA_REQUEST, "d1", 100)
            val table = shell.shown(model)
            robot.waitUntil(30_000) { model.stageToolId == table.id && robot.composedTextIn(scenario, STAGE, ROW) }
            socket.say(WOMBAT, "d2", 2_000)
            val over = ArrayList<Long>()
            val start = SystemClock.elapsedRealtime()
            while (dots(scenario) != 5 && SystemClock.elapsedRealtime() - start < 20_000) {
                if (robot.composed(scenario, PHOTO_CARD_TAG) && robot.composedTextIn(scenario, STAGE, ROW)) over += SystemClock.elapsedRealtime() - start
                Thread.sleep(50)
            }
            val file = model.stageToolId?.let { shell.stored(model, it) }?.let { ToolSpec.availablePersisted(it)?.appFile }
            val state = "the stage file: $file; the replies: ${shell.messages(model).map { "${it.role} ${it.status} ${it.text.take(40)} ${it.error}" }}; " +
                "the calls: ${talk.calls}; the phases: ${phases.takeLast(30)}"
            assertEquals("the card stood over the table at these ms; $state", emptyList<Long>(), over)
            assertEquals(state, 5, dots(scenario))
            robot.waitUntil { AppFilePrompt.isPhotos(model.stageToolId?.let { shell.stored(model, it) }?.let { ToolSpec.availablePersisted(it)?.appFile }) }
        }
    }


    /** The search can start at the frame of an early plan before the routing call ends: a decision with no screen drops the card. */
    @Test fun aDecisionWithNoScreenDropsACardOfAnEarlyFrame() {
        val route = CompletableDeferred<Unit>()
        val talk = PhotoTalk(templateReply = firstLineFirst(), routeGate = route) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, phases ->
            val before = shell.messages(model).size
            socket.say(NO_SCREEN, "d1", 100)
            try { robot.waitUntil(30_000) { talk.asked.isNotEmpty() } } catch (error: AssertionError) {
                throw AssertionError("no photo search; the calls: ${talk.calls}; the phases: ${phases.takeLast(20)}", error)
            }
            route.complete(Unit)
            shell.waitForTheAnswer(model, before)
            robot.waitUntil { model.requestPhotos == null && !robot.composed(scenario, PHOTO_CARD_TAG) }
            assertNull(model.screenPhotos)
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
        }
    }

    /** R4: with no photo, a screen of photos shows its title and its caption only, with no empty box and no gap between them. */
    @Test fun aPhotoScreenWithNoPhotoShowsItsTitleAndCaptionOnly() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); throw IOException("no network") }
        serve()
        cardGoes(talk, release) { assertEquals(0, downloads.get()) }
    }

    @Test fun noPhotoWithin8SecondsTakesTheCardAway() {
        val talk = PhotoTalk { WOMBAT_PHOTOS }
        fixture.photoOpen = { delay(60_000); null }
        cardGoes(talk, release = null) { gone -> assertTrue("gone after ${gone - talk.askedAt.get()} ms", gone - talk.askedAt.get() in 7_500..12_000) }
    }

    /**
     * R3: the model may draw a screen for a request that has the grant. The search waits for a screen of photos (Alpha 39), so a drawn screen
     * asks Exa for nothing, shows no card, and has no stored set and no chip.
     */
    @Test fun aDrawnScreenAsksExaForNoPhoto() {
        val talk = PhotoTalk(shipTemplate()) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val before = shell.messages(model).size
            socket.say(WOMBAT, "d1", 100)
            var card = false
            robot.waitUntil(60_000) {
                card = card || robot.composed(scenario, PHOTO_CARD_TAG)
                model.stageToolId != null && !model.tools.busy
            }
            shell.waitForTheAnswer(model, before)
            val app = shell.shown(model)
            robot.waitUntil(15_000) { robot.composed(scenario, STAGE_PICTURE_TAG) }
            robot.awaitFrames(30)
            assertEquals(emptyList<String>(), talk.asked)
            assertEquals(0, downloads.get())
            assertTrue(talk.templateInputs().first().contains(photosLine()))
            assertFalse("a card showed", card || robot.composed(scenario, PHOTO_CARD_TAG))
            assertNull(model.requestPhotos)
            assertNull(model.screenPhotos)
            assertNull(storedSet(app.id))
            assertTrue(shell.messages(model).last().sources.none { source -> WOMBAT_PHOTOS.any { it.page == source.url } })
        }
    }

    /**
     * R5: a screen of photos that the app pane opens again shows its stored set with no network. After the voice mode no photo is in memory,
     * and the pane reads the set from the store.
     */
    @Test fun theAppPaneShowsTheStoredPhotosWithNoNetwork() {
        val talk = PhotoTalk { request -> if (network.get()) WOMBAT_PHOTOS else throw IOException("no network $request") }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            val app = shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 && storedSet(app.id)?.length() == 5 }
            network.set(false)
            val fetched = downloads.get()
            scenario.onActivity { model.endLiveVoice() }
            robot.waitUntil { !model.liveVoice.active && !robot.composed(scenario, STAGE) }
            robot.waitUntil { robot.composed(scenario, CHAT_CARD_TAG) }
            robot.click(robot.text(R.string.tool_open))
            robot.waitUntil(15_000) { !robot.composed(scenario, CHAT_CARD_TAG) && dots(scenario) == 5 }
            assertTrue(robot.composedNode(scenario) { node -> node.getOrNull(SemanticsProperties.Text)?.any { it.text == WOMBAT_CAPTION } == true })
            assertFalse(robot.composed(scenario, PHOTO_WAIT_TAG))
            assertEquals(fetched, downloads.get())
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
        }
    }

    /** R5: the chat card of a screen of photos shows its stored set with the same card, with no network, also when the photos came late. */
    @Test fun theChatCardOfAPhotoScreenShowsItsStoredPhotos() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            val app = shell.shown(model)
            robot.awaitFrames(20)
            release.complete(Unit)
            robot.waitUntil(15_000) { dots(scenario) == 5 && storedSet(app.id)?.length() == 5 }
            network.set(false)
            val fetched = downloads.get()
            scenario.onActivity { model.endLiveVoice() }
            robot.waitUntil { !model.liveVoice.active && !robot.composed(scenario, STAGE) }
            robot.waitUntil(15_000) { robot.composedBoundsIn(scenario, CHAT_CARD_TAG) { it.getOrNull(SemanticsProperties.TestTag) == PHOTO_CARD_TAG } != null &&
                dots(scenario) == 5 }
            assertTrue(robot.composedTextIn(scenario, CHAT_CARD_TAG, WOMBAT_CAPTION))
            assertFalse(robot.composed(scenario, PHOTO_WAIT_TAG))
            assertEquals(fetched, downloads.get())
        }
    }

    /** A data screen gets no photo card, asks Exa for no photo, and has no stored set and no chip (photo card fix list, item 2, and Alpha 39). */
    @Test fun aDataScreenShowsNoCard() {
        val talk = DataPhotoTalk()
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(DataTalk.CHART_REQUEST, "d1", 100)
            val app = shell.shown(model)
            robot.waitUntil { model.stageToolId == app.id }
            robot.awaitFrames(30)
            assertEquals(emptyList<String>(), talk.asked)
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
            assertNull(storedSet(app.id))
            assertTrue(shell.messages(model).last().sources.none { source -> WOMBAT_PHOTOS.any { it.page == source.url } })
        }
    }

    /** A request that names a picture of the base gets no grant: no Exa call, and its template call has no line of the template photos (R1). */
    /** Views plan O6, the refusal: the routing step lists the view photos, and a reply with no view keeps the present rule of a base picture. */
    @Test fun aScreenWithABasePictureGetsNoCard() {
        val talk = PhotoTalk(shipTemplate()) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, phases ->
            socket.say(HEART, "d1", 100)
            shell.shown(model)
            robot.awaitFrames(20)
            assertTrue(talk.routed.single().views.map { it.id }.toString(), talk.routed.single().views.any { it.id == ChatToolReply.PHOTOS })
            assertEquals(emptyList<String>(), talk.asked)
            assertTrue(talk.templateInputs().isNotEmpty() && talk.templateInputs().none { photosLine() in it })
            assertTrue(phases.toString(), phases.none { it.startsWith("library_candidates:") && it.endsWith(" photos") })
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
        }
    }

    /**
     * Views plan O6: the routing reply with the view photos gives the photo screen and the photo grant for a thing that the base has as a
     * picture. The one search of the request runs, and the card shows its photos.
     */
    @Test fun thePhotosViewGivesWebPhotosForABasePicture() {
        val talk = PhotoTalk(photosView = true) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(HEART, "d1", 100)
            shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
            assertTrue(talk.templateInputs().toString(), talk.templateInputs().last().contains(photosLine()))
            assertTrue(robot.composed(scenario, PHOTO_CARD_TAG))
        }
    }

    /**
     * E1 to E3 (views job, part 5): at the hand-off, the classifier answer photos at 0.75 or more gives the request the photo grant, also for a
     * base picture, before the routing reply. Its one Exa search waits for the title of a photos line (2026-12-03): the template call here gives
     * its whole file at once, so no frame shows before the routing reply, and the search starts after it, with the title and no second search.
     */
    @Test fun aSurePhotosAnswerGivesTheGrantAndTheSearchWaitsForTheTitle() {
        val route = CompletableDeferred<Unit>()
        val talk = PhotoTalk(routeGate = route) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            photosTurn(0.9)
            // The routing reply waits at the gate: the grant came before it, and no search with the raw words started.
            robot.waitUntil(10_000) { model.requestPhotos != null && talk.routed.size == 1 }
            SystemClock.sleep(1_500)
            assertEquals(emptyList<String>(), talk.asked)
            route.complete(Unit)
            shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
        }
    }

    /** E2, the refusal: an answer photos under 0.75 starts nothing before the routing reply, and the present rule of a base picture stays. */
    @Test fun aWeakPhotosAnswerStartsNoSearch() {
        val route = CompletableDeferred<Unit>()
        val talk = PhotoTalk(shipTemplate(), routeGate = route) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            photosTurn(0.5)
            robot.waitUntil(10_000) { talk.routed.size == 1 }
            SystemClock.sleep(1_500)
            assertEquals(emptyList<String>(), talk.asked)
            route.complete(Unit)
            shell.shown(model)
            robot.awaitFrames(20)
            assertEquals(emptyList<String>(), talk.asked)
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
        }
    }

    /**
     * T1, the owner's phone of 2026-12-03: the recognizer wrote «Покажи вам бата.» for «покажи вомбата», and the chat model understood a wombat.
     * The one Exa search asks with the title of the screen of photos, the subject that the model understood, and not with the raw words.
     */
    @Test fun thePhotoSearchAsksWithTheUnderstoodSubject() {
        val talk = PhotoTalk(photosView = true) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val said = SystemClock.elapsedRealtime()
            socket.say(MISHEARD, "d1", 100)
            shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            photoRecord("subject-not-raw-words", listOf("Spoken (raw): $MISHEARD", "Expected query: [$WOMBAT_TITLE]", "Observed queries: ${talk.asked}",
                "Search start after the hand-off: ${talk.askedAt.get() - said} ms (scripted replies)"))
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
        }
    }

    /**
     * T2: the classifier grant before the routing reply shows the card «Ищу фото…» at the first photos frame of the early template call, and the
     * one search asks with the title of that frame, still before the routing reply.
     */
    @Test fun anEarlyGrantSearchesWithTheSubjectOfTheFrame() {
        val route = CompletableDeferred<Unit>()
        // The template call streams its first line first, as a model does, so its frame shows before the routing reply.
        // The photos wait for the release, so the card keeps «Ищу фото…» while the routing reply waits.
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk(templateReply = firstLineFirst(), routeGate = route) { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val said = SystemClock.elapsedRealtime()
            photosTurn(0.9, MISHEARD)
            robot.waitUntil(10_000) { talk.routed.size == 1 && talk.asked.isNotEmpty() && robot.composed(scenario, PHOTO_WAIT_TAG) }
            val early = talk.asked.toList()
            release.complete(Unit)
            route.complete(Unit)
            shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            photoRecord("early-grant-subject", listOf("Spoken (raw): $MISHEARD", "Expected query: [$WOMBAT_TITLE] before the routing reply",
                "Observed before the routing reply: $early", "Observed at the end: ${talk.asked}",
                "Search start after the hand-off: ${talk.askedAt.get() - said} ms (scripted replies)"))
            assertEquals(listOf(WOMBAT_TITLE), early)
            assertEquals(listOf(WOMBAT_TITLE), talk.asked)
        }
    }

    /** T3: the classifier grant, then a routing reply with no screen and a drawn early frame: no photo screen comes, so no search runs. */
    @Test fun anEarlyGrantWithNoPhotoScreenSearchesNothing() {
        val route = CompletableDeferred<Unit>()
        val talk = PhotoTalk(shipTemplate(), routeGate = route) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val before = shell.messages(model).size
            photosTurn(0.9, NO_SCREEN)
            robot.waitUntil(10_000) { talk.routed.size == 1 && model.requestPhotos != null }
            SystemClock.sleep(1_500)
            val early = talk.asked.toList()
            route.complete(Unit)
            shell.waitForTheAnswer(model, before)
            robot.waitUntil { model.requestPhotos == null }
            robot.awaitFrames(20)
            photoRecord("no-photo-screen-no-search", listOf("Spoken: $NO_SCREEN with the classifier grant", "Expected queries: []",
                "Observed before the routing reply: $early", "Observed at the end: ${talk.asked}"))
            assertEquals(emptyList<String>(), talk.asked)
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
        }
    }

    /** The spoken [text] with the classifier answer photos at [confidence] for its caption piece, and its hand-off. */
    private fun photosTurn(confidence: Double, text: String = HEART) {
        socket.emit(inputDelta(text, 100, 600, "p1"))
        socket.emit(liveDecision("p1", true, classified(LiveProtocol.USER_VIEW, LiveProtocol.PHOTOS, confidence)))
        socket.emit(liveDelegation("d1", 700))
    }

    /**
     * R6: with search off, a spoken request sends nothing to Exa, and its template call does not offer the template photos. The voice mode
     * sends each spoken request with search on, so the test submits the request itself, and the stage does not track it.
     */
    @Test fun searchOffSendsNothingToExa() {
        val talk = PhotoTalk(shipTemplate()) { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val before = shell.messages(model).size
            robot.instrumentation.runOnMainSync { model.submitDraft(Draft(WOMBAT), search = false, spoken = true) }
            shell.waitForTheAnswer(model, before)
            robot.waitUntil(60_000) { !model.tools.busy }
            robot.awaitFrames(20)
            assertEquals(emptyList<String>(), talk.asked)
            assertTrue(talk.templateInputs().isNotEmpty() && talk.templateInputs().none { photosLine() in it })
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
            assertEquals(0, downloads.get())
        }
    }

    @Test fun aDeletedScreenDeletesItsPhotos() {
        val talk = PhotoTalk { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            val app = shell.shown(model)
            // The photos come before the reply ends here, as in most paid questions: the stored reply keeps their chips.
            robot.waitUntil(15_000) {
                val reply = shell.messages(model).last()
                storedSet(app.id)?.length() == 5 && reply.status == "complete" && reply.sources.map(Source::url).containsAll(WOMBAT_PHOTOS.map { it.page })
            }
            // The host saves the say line after the scene, so the deletion takes the record after that save.
            shell.finalFile(model, app.id)
            // The list on the screen follows the store a moment later, and the app refuses to delete an older record.
            ToolStore(fixture.context, "${fixture.store.databaseName}-tools.db").use { store -> robot.waitUntil { store.tool(app.id) == shell.stored(model, app.id) } }
            val deletion = runBlocking { model.tools.prepareDeletion(shell.stored(model, app.id)) }
            scenario.onActivity { model.tools.delete(deletion) }
            robot.waitUntil(15_000) { !setFolder(app.id).exists() }
        }
    }

    /**
     * The card shows «Ищу фото…», then goes after a failure of [talk], or after [release]. The strip does not move, the caption stands under the
     * title with no empty box and no gap, and [check] gets the time at which the card went.
     */
    private fun cardGoes(talk: PhotoTalk, release: CompletableDeferred<Unit>?, check: (Long) -> Unit) = shell.live(talk) { scenario, model, _ ->
        socket.say(WOMBAT, "d1", 100)
        robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, WOMBAT_TITLE) && robot.composed(scenario, PHOTO_WAIT_TAG) }
        shell.shown(model)
        robot.awaitFrames(10)
        assertTrue("the card still waits", robot.composed(scenario, PHOTO_WAIT_TAG))
        val strip = robot.composedBounds(scenario, STRIP).first
        release?.complete(Unit)
        robot.waitUntil(15_000) { !robot.composed(scenario, PHOTO_CARD_TAG) }
        val gone = SystemClock.elapsedRealtime()
        robot.awaitFrames(10)
        assertEquals(strip, robot.composedBounds(scenario, STRIP).first)
        assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
        // No gap: the caption stands under the title at most one gap of the stage column away.
        val title = titleBounds(scenario)
        val caption = captionBounds(scenario)
        val most = (40 * fixture.context.resources.displayMetrics.density).toInt()
        assertTrue("title $title, caption $caption", caption.top >= title.bottom && caption.top - title.bottom <= most)
        check(gone)
    }

    private fun titleBounds(scenario: ActivityScenario<CloudTestActivity>) =
        checkNotNull(robot.composedBoundsIn(scenario, STAGE) { SemanticsProperties.Heading in it })

    private fun captionBounds(scenario: ActivityScenario<CloudTestActivity>) = checkNotNull(robot.composedBoundsIn(scenario, STAGE) { node ->
        node.getOrNull(SemanticsProperties.Text)?.any { it.text == WOMBAT_CAPTION } == true })

    /** The line of the template photos that the grant adds to the template call (photo skip, R2). */
    private fun photosLine() = AppFilePrompt.load(fixture.context).templatePhotos

    private fun descriptions(scenario: ActivityScenario<CloudTestActivity>): List<String> {
        var found = emptyList<String>()
        scenario.onActivity { activity -> found = robot.nodes(activity).flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }
        return found
    }

    private fun cardBounds(scenario: ActivityScenario<CloudTestActivity>) = robot.composedBounds(scenario, PHOTO_CARD_TAG).first

    /** True when the middle of [card] on the screen has the color of the test photo [index] (testJpeg), within the loss of the JPEG. */
    private fun showsPhoto(card: Rect, index: Int): Boolean {
        val shot = checkNotNull(robot.instrumentation.uiAutomation.takeScreenshot())
        val screen = if (shot.config == Bitmap.Config.HARDWARE) shot.copy(Bitmap.Config.ARGB_8888, false).also { shot.recycle() } else shot
        try {
            // The card is the photo and the row of its dots under it.
            val dots = PHOTO_DOTS_HEIGHT.value * robot.instrumentation.targetContext.resources.displayMetrics.density
            val seen = screen.getPixel(card.centerX(), (card.top + (card.height() - dots) / 2).toInt())
            val color = android.graphics.Color.HSVToColor(floatArrayOf(index * 70f, 0.5f, 0.7f))
            return listOf(16, 8, 0).all { kotlin.math.abs((seen shr it and 255) - (color shr it and 255)) <= 12 }
        } finally { screen.recycle() }
    }

    /** A drag across the middle of [card], from [from] to [to] of its width. */
    private fun swipe(card: Rect, from: Float, to: Float) {
        fun x(part: Float) = (card.left + card.width() * part).toInt()
        robot.shell("input swipe ${x(from)} ${card.centerY()} ${x(to)} ${card.centerY()} 300")
    }

    private fun dots(scenario: ActivityScenario<CloudTestActivity>) = dotNodes(scenario).size
    private fun shownDot(scenario: ActivityScenario<CloudTestActivity>) = dotNodes(scenario).filterValues { it }.keys.singleOrNull()

    /** The dots of the card: index to selected. */
    private fun dotNodes(scenario: ActivityScenario<CloudTestActivity>): Map<Int, Boolean> {
        var dots = emptyMap<Int, Boolean>()
        scenario.onActivity { activity ->
            dots = robot.nodes(activity).mapNotNull { node ->
                val index = node.config.getOrNull(SemanticsProperties.TestTag)?.removePrefix("photo_dot_")?.toIntOrNull() ?: return@mapNotNull null
                index to (node.config.getOrNull(SemanticsProperties.Selected) == true)
            }.toMap()
        }
        return dots
    }

    /** The touch area of the site pill of the photo that the card shows. */
    private fun pillBounds(scenario: ActivityScenario<CloudTestActivity>, card: Rect): Rect {
        var pill: Rect? = null
        scenario.onActivity { activity ->
            pill = robot.nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag) == PHOTO_PILL_TAG }.map { node ->
                Rect(node.positionInWindow.x.toInt(), node.positionInWindow.y.toInt(), (node.positionInWindow.x + node.size.width).toInt(),
                    (node.positionInWindow.y + node.size.height).toInt())
            }.firstOrNull { it.centerX() > card.left && it.centerX() < card.right }
        }
        return checkNotNull(pill)
    }

    private fun setFolder(toolId: String) = File(photoDir(fixture.context, "${fixture.store.databaseName}-tools.db"), toolId)
    private fun storedSet(toolId: String) = File(setFolder(toolId), "index.json").takeIf { it.isFile }?.let { JSONArray(it.readText()) }

    private companion object {
        const val STAGE = "dialogue_stage"
        const val STRIP = "dialogue_strip"
        const val WAIT = "Ищу фото…"
    }
}

/** A spoken request whose thing has no picture in the base. */
internal const val WOMBAT = "Как выглядит вомбат?"
internal const val WOMBAT_TITLE = "Вомбат"
internal const val WOMBAT_CAPTION = "У вомбата коренастое тело, короткие лапы, округлые уши и густая шерсть."

/** A screen of the template photos (photo skip, R2): its title, its caption, and a say, with no drawing. */
internal fun photosFile() = "photos(\"$WOMBAT_TITLE\", lang=\"ru\", palette=\"brown\")\ncaption = \"$WOMBAT_CAPTION\"\nsay = \"Посмотри на его лапы и уши.\""

/** A row of [DataTalk.PLANETS]. */
private const val ROW = "Земля"

/**
 * A table of [DataTalk], then [WOMBAT] as a new screen of photos (the owner's phone, Alpha 39). Each template call of [WOMBAT] streams
 * [photosFile] as a model does, and its Exa source gives [WOMBAT_PHOTOS].
 */
private class TableThenPhotosTalk : ChatProvider, CloudSearchProvider {
    private val data = DataTalk(AgentScriptProvider(DataTalk.PLANETS))
    private val photos = AgentScriptProvider(listOf(firstLineFirst()))
    /** Each call: follow, its stage, and the start of its last turn. */
    val calls = CopyOnWriteArrayList<String>()
    override fun canSearchPictures() = true
    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        val wombat = !request.follow && (request.decisionContext?.originalUserTurn?.text == WOMBAT || request.turns.lastOrNull()?.text?.contains(WOMBAT) == true)
        calls += "${request.follow} ${request.generationStage} $wombat ${request.turns.lastOrNull()?.text?.take(60)?.replace("\n", " ")}"
        if (!wombat) return data.respond(key, request, session, emit)
        if (request.generationStage != null) return photos.respond(key, request, session, emit)
        emit(CloudEvent.RoundComplete(JSONObject(chatDecision("screen", "У вомбата коренастое тело.", "What a wombat looks like")).put("show", false).toString(), false))
    }
    override suspend fun search(key: String, query: String, session: CloudSession): List<Source> = emptyList()
    override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> = WOMBAT_PHOTOS
}

/** The template photos with its first line alone first, as a model streams it, so the frame of that line shows. */
private fun firstLineFirst(): Scripted {
    val head = photosFile().lineSequence().first()
    return Scripted.Deltas(listOf(0L to "$head\n", 4_000L to photosFile().removePrefix(head)))
}

/** A spoken request that the routing call answers with no screen. It names no picture of the base, so it gets the grant of a photo search. */
private const val NO_SCREEN = "Сколько лет живут вомбаты?"

/** The words that the recognizer of the owner's phone wrote for «покажи вомбата» (2026-12-03). The chat model understands a wombat. */
internal const val MISHEARD = "Покажи вам бата."

/** A record of a photo query test in the log tag AlphyPhotoQuery, which stays after the test app goes: `adb logcat -d -s AlphyPhotoQuery`. */
internal fun photoRecord(name: String, lines: List<String>) = (listOf("Test: $name") + lines).forEach { android.util.Log.i("AlphyPhotoQuery", "$name | $it") }

/** A spoken request that names a picture of the base (body.human.heart). */
private const val HEART = "Покажи сердце человека"

private val SITES = listOf("commons.wikimedia.org", "pexels.com", "unsplash.com", "pixabay.com", "commons.wikimedia.org")
/** Five web photos of a wombat, as Exa gives them. */
internal val WOMBAT_PHOTOS = SITES.mapIndexed { index, site -> WebPicture("https://images.$site/wombat-$index.jpg", "https://$site/photo/wombat-$index", site, "A wombat $index") }

/** A 800 × 600 JPEG of one color for photo [index]. */
internal fun testJpeg(index: Int): ByteArray = ByteArrayOutputStream().also { out ->
    Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(android.graphics.Color.HSVToColor(floatArrayOf(index * 70f, 0.5f, 0.7f))) }
        .compress(Bitmap.CompressFormat.JPEG, 90, out)
}.toByteArray()

/** The HTTP reply of [url] with the JPEG [bytes], with no network. */
internal fun photoReply(url: String, bytes: ByteArray): Response = Response.Builder().request(Request.Builder().url(url).build())
    .protocol(Protocol.HTTP_1_1).code(200).message("OK").body(bytes.toResponseBody("image/jpeg".toMediaType())).build()

/** [DataTalk] with a data screen of [DataTalk.PLANETS], whose Exa source gives [WOMBAT_PHOTOS] for each request. */
private class DataPhotoTalk(talk: DataTalk = DataTalk(AgentScriptProvider(DataTalk.PLANETS))) : ChatProvider by talk, CloudSearchProvider {
    val asked = CopyOnWriteArrayList<String>()
    override fun canSearchPictures() = true
    override suspend fun search(key: String, query: String, session: CloudSession): List<Source> = emptyList()
    override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> = WOMBAT_PHOTOS.also { asked += request }
}

/**
 * A talk of photo screens: the routing call gives a new screen for [WOMBAT] and [HEART] and a change for [TemplateTalk.CHANGE_REQUEST].
 * The template call gives [template], a later template call adds [SHIP_S4], and another generation call gets the ship with [SHIP_S4]. [photos]
 * gives the Exa photos of each request.
 */
internal class PhotoTalk(private val template: String = photosFile(), private val templateReply: Scripted = Scripted.Text(template),
    private val routeGate: CompletableDeferred<Unit>? = null,
    /** The routing reply names the view photos when the request lists it (views plan O6), and each template call gives [templateReply]. */
    private val photosView: Boolean = false, private val photos: suspend (String) -> List<WebPicture>) : ChatProvider, CloudSearchProvider {
    val asked = CopyOnWriteArrayList<String>()
    val askedAt = AtomicLong()
    /** Each call: its stage and whether it is the routing call. */
    val calls = CopyOnWriteArrayList<String>()
    /** Each routing call. */
    val routed = CopyOnWriteArrayList<CloudRequest>()
    private val templates by lazy { AgentScriptProvider(listOf(templateReply, if (photosView) templateReply else Scripted.Text(SHIP_S4))) }
    private val plans by lazy { AgentScriptProvider(shipWithS4()) }

    /** The input of each template call, in its order. */
    fun templateInputs() = templates.calls.map { it.turns.last().text }
    override fun canSearchPictures() = true

    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        calls += "${request.generationStage} ${request.follow} ${request.decisionContext != null}"
        if (request.generationStage == APP_FILE_TEMPLATE) return templates.respond(key, request, session, emit)
        if (request.generationStage != null) return plans.respond(key, request, session, emit)
        if (request.decisionContext != null) { routed += request; routeGate?.await() }
        val photosListed = photosView && request.views.any { it.id == ChatToolReply.PHOTOS }
        emit(CloudEvent.RoundComplete(when (request.decisionContext?.originalUserTurn?.text) {
            WOMBAT, HEART, MISHEARD -> JSONObject(chatDecision("screen", "У вомбата коренастое тело.", "What a wombat looks like")).put("show", false)
                .apply { if (photosListed) put("view", ChatToolReply.PHOTOS) }.toString()
            TemplateTalk.CHANGE_REQUEST -> chatDecision("refine", "Готово.", TemplateTalk.CHANGE_BRIEF)
            else -> chatDecision("answer", "Fixture response")
        }, false))
    }

    override suspend fun search(key: String, query: String, session: CloudSession): List<Source> = emptyList()
    override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> {
        asked += request
        askedAt.compareAndSet(0, SystemClock.elapsedRealtime())
        return photos(request)
    }
}
