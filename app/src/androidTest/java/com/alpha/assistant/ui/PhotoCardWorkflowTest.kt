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
import com.alpha.assistant.cloud.ChatProvider
import com.alpha.assistant.cloud.CloudEvent
import com.alpha.assistant.cloud.CloudGenerationStage.APP_FILE_TEMPLATE
import com.alpha.assistant.cloud.CloudRequest
import com.alpha.assistant.cloud.CloudSearchProvider
import com.alpha.assistant.cloud.CloudSession
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.data.Source
import com.alpha.assistant.tools.AgentScriptProvider
import com.alpha.assistant.tools.DIALOGUE_TITLE_TAG
import com.alpha.assistant.tools.STAGE_PICTURE_TAG
import com.alpha.assistant.tools.photoDir
import com.alpha.assistant.voice.FakeLiveTransport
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
 * The photo card of a spoken screen (photo card plan, R1 to R3): the real shell, kit, and sandbox draw the ship template for a request with no
 * base picture, and a fake Exa source and a fake download give the photos with no network.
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

    @Test fun photosFillTheCardAfterTheScreenShows() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ -> DialogueRecorder().use { recorder ->
            // The recorder of the paid check gives the time to the first photo and the photo count.
            recorder.watch(model)
            recorder.speechEnd(SystemClock.elapsedRealtimeNanos())
            val before = shell.messages(model).size
            socket.say(WOMBAT, "d1", 100)
            // R2: the screen shows before the photos, with «Ищу фото…» under its title.
            robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, SHIP_TITLE) && robot.composedTextIn(scenario, PHOTO_WAIT_TAG, WAIT) }
            shell.waitForTheAnswer(model, before)
            val app = shell.shown(model)
            assertTrue("the card still waits", robot.composed(scenario, PHOTO_WAIT_TAG))
            assertEquals(listOf(WOMBAT), talk.asked)
            val said = socket.commentary().size + socket.thinking().size
            release.complete(Unit)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            assertEquals(0, shownDot(scenario))
            // TalkBack reads each photo as «Фото N из M, <site>».
            // The photos come in the order in which they decode.
            val shown = checkNotNull(model.screenPhotos).photos.map { it.picture }
            assertEquals(WOMBAT_PHOTOS.toSet(), shown.toSet())
            val described = descriptions(scenario)
            assertTrue(described.toString(), "Фото 1 из 5, ${shown[0].site}" in described)
            assertTrue(robot.composedNode(scenario) { it.getOrNull(SemanticsProperties.CollectionInfo)?.columnCount == 5 })
            val card = cardBounds(scenario)
            swipe(card, 0.8f, 0.2f)
            robot.waitUntil { shownDot(scenario) == 1 }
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
            // R3: each photo is a source chip of the reply, and its screen stores the set.
            robot.waitUntil { shell.messages(model).last().sources.map(Source::url).containsAll(WOMBAT_PHOTOS.map { it.page }) }
            robot.waitUntil { storedSet(app.id)?.length() == 5 }
            assertEquals(5, downloads.get())
            // The late chips change the stored reply only: the voice gets no new text.
            assertEquals(said, socket.commentary().size + socket.thinking().size)
            val times = recorder.report().getJSONArray("requests").getJSONObject(0)
            assertEquals(5, times.getInt("photos"))
            assertTrue(times.toString(), times.getLong("firstPhotoMs") > 0)
        } }
    }

    /**
     * The photos take the place of a plain picture, and the stage waits for them there (the owner, 2026-12-01): a drawing of the same thing
     * repeats them. Until the first photo the card shows «Ищу фото…» where the picture would be, and the drawing never shows. The caption stays
     * under the card, and nothing stands under the title.
     */
    @Test fun photosTakeThePlaceOfAPlainPicture() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk(plainPicture()) { release.await(); WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            val before = shell.messages(model).size
            socket.say(WOMBAT, "d1", 100)
            shell.waitForTheAnswer(model, before)
            shell.shown(model)
            robot.waitUntil(30_000) { robot.composed(scenario, PHOTO_WAIT_TAG) && robot.composedTextIn(scenario, STAGE, PLAIN_CAPTION) }
            robot.awaitFrames(10)
            assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
            assertFalse(robot.composed(scenario, DIALOGUE_TITLE_TAG))
            val waiting = cardBounds(scenario)
            release.complete(Unit)
            robot.waitUntil(15_000) { dots(scenario) == 5 }
            assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
            assertFalse(robot.composed(scenario, DIALOGUE_TITLE_TAG))
            // The photos fill the waiting card: it does not move, and the caption stays under it.
            val card = cardBounds(scenario)
            assertEquals(waiting, card)
            assertTrue("the caption is under the card", checkNotNull(robot.composedBoundsIn(scenario, STAGE) { node ->
                node.getOrNull(SemanticsProperties.Text)?.any { it.text == PLAIN_CAPTION } == true }).top >= card.bottom)
        }
    }

    /** With no photo, the waiting card of a plain picture goes, and the drawing of the screen shows in its place. */
    @Test fun aPlainPictureShowsWhenNoPhotoComes() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk(plainPicture()) { release.await(); throw IOException("no network") }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            shell.shown(model)
            robot.waitUntil(30_000) { robot.composed(scenario, PHOTO_WAIT_TAG) && robot.composedTextIn(scenario, STAGE, PLAIN_CAPTION) }
            assertFalse(robot.composed(scenario, STAGE_PICTURE_TAG))
            release.complete(Unit)
            robot.waitUntil(15_000) { !robot.composed(scenario, PHOTO_CARD_TAG) && robot.composed(scenario, STAGE_PICTURE_TAG) }
            assertTrue(robot.composedTextIn(scenario, STAGE, PLAIN_CAPTION))
            assertEquals(0, downloads.get())
        }
    }

    @Test fun noPhotoWithin8SecondsTakesTheCardAway() {
        val talk = PhotoTalk { WOMBAT_PHOTOS }
        fixture.photoOpen = { delay(60_000); null }
        cardGoes(talk, release = null) { gone -> assertTrue("gone after ${gone - talk.askedAt.get()} ms", gone - talk.askedAt.get() in 7_500..12_000) }
    }

    @Test fun aFailedCallTakesTheCardAway() {
        val release = CompletableDeferred<Unit>()
        val talk = PhotoTalk { release.await(); throw IOException("no network") }
        serve()
        cardGoes(talk, release) { assertEquals(0, downloads.get()) }
    }

    @Test fun aReopenedScreenShowsItsStoredPhotosWithNoNetwork() {
        val talk = PhotoTalk { request -> if (request == WOMBAT && network.get()) WOMBAT_PHOTOS else throw IOException("no network") }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(WOMBAT, "d1", 100)
            val app = shell.shown(model)
            robot.waitUntil(15_000) { dots(scenario) == 5 && storedSet(app.id)?.length() == 5 }
            network.set(false)
            val fetched = downloads.get()
            val first = model.screenPhotos
            // A new voice mode starts with no photo in memory, so the screen reads its set from the store.
            scenario.onActivity { model.endLiveVoice() }
            robot.waitUntil { !model.liveVoice.active }
            val starts = socket.sentOf("session.start").size
            scenario.onActivity { model.startLiveVoice(voiceApproval = false) }
            robot.waitUntil { socket.sentOf("session.start").size == starts + 1 }
            socket.emit(LIVE_STARTED)
            robot.waitUntil { model.liveVoice.phase == LivePhase.LISTENING }
            // The stage may still draw the committed preview of the screen, so any card it shows now comes from the store too.
            assertNull(model.requestPhotos)
            robot.waitUntil { model.stageToolId == null }
            val count = shell.messages(model).size
            socket.say(TemplateTalk.CHANGE_REQUEST, "d2", 2_000)
            shell.waitForTheAnswer(model, count)
            robot.waitUntil(30_000) { model.stageToolId == app.id && dots(scenario) == 5 }
            assertTrue(model.screenPhotos !== first)
            assertFalse(robot.composed(scenario, PHOTO_WAIT_TAG))
            assertEquals(fetched, downloads.get())
            assertEquals(1, talk.asked.count { it == WOMBAT })
        }
    }

    /** A data screen gets no photo card, and its photos give no stored set and no chip (photo card fix list, item 2). Its Exa call may finish. */
    @Test fun aDataScreenShowsNoCard() {
        val talk = DataPhotoTalk()
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(DataTalk.CHART_REQUEST, "d1", 100)
            val app = shell.shown(model)
            robot.waitUntil { model.stageToolId == app.id }
            robot.awaitFrames(30)
            assertEquals(listOf(DataTalk.CHART_REQUEST), talk.asked)
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
            assertNull(storedSet(app.id))
            assertTrue(shell.messages(model).last().sources.none { source -> WOMBAT_PHOTOS.any { it.page == source.url } })
        }
    }

    /** A screen whose request names a picture of the base gets no card and no Exa call (photo card plan, intent). */
    @Test fun aScreenWithABasePictureGetsNoCard() {
        val talk = PhotoTalk { WOMBAT_PHOTOS }
        serve()
        shell.live(talk) { scenario, model, _ ->
            socket.say(HEART, "d1", 100)
            shell.shown(model)
            robot.awaitFrames(20)
            assertEquals(emptyList<String>(), talk.asked)
            assertFalse(robot.composed(scenario, PHOTO_CARD_TAG))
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
            val deletion = runBlocking { model.tools.prepareDeletion(shell.stored(model, app.id)) }
            scenario.onActivity { model.tools.delete(deletion) }
            robot.waitUntil(15_000) { !setFolder(app.id).exists() }
        }
    }

    /**
     * The card shows «Ищу фото…», then goes after a failure of [talk], or after [release]. The title and the strip do not move, the title has
     * nothing under it, and [check] gets the time at which the card went.
     */
    private fun cardGoes(talk: PhotoTalk, release: CompletableDeferred<Unit>?, check: (Long) -> Unit) = shell.live(talk) { scenario, model, _ ->
        socket.say(WOMBAT, "d1", 100)
        robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, SHIP_TITLE) && robot.composed(scenario, PHOTO_WAIT_TAG) }
        shell.shown(model)
        robot.awaitFrames(10)
        assertTrue("the card still waits", robot.composed(scenario, PHOTO_WAIT_TAG))
        val title = titleBounds(scenario)
        val strip = robot.composedBounds(scenario, STRIP).first
        release?.complete(Unit)
        robot.waitUntil(15_000) { !robot.composed(scenario, PHOTO_CARD_TAG) }
        val gone = SystemClock.elapsedRealtime()
        robot.awaitFrames(10)
        assertEquals(title, titleBounds(scenario))
        assertEquals(strip, robot.composedBounds(scenario, STRIP).first)
        // No gap: a gone card leaves the title alone, with no column of a part under it.
        assertFalse(robot.composed(scenario, DIALOGUE_TITLE_TAG))
        check(gone)
    }

    private fun titleBounds(scenario: ActivityScenario<CloudTestActivity>) =
        checkNotNull(robot.composedBoundsIn(scenario, STAGE) { SemanticsProperties.Heading in it })

    private fun descriptions(scenario: ActivityScenario<CloudTestActivity>): List<String> {
        var found = emptyList<String>()
        scenario.onActivity { activity -> found = robot.nodes(activity).flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }
        return found
    }

    private fun cardBounds(scenario: ActivityScenario<CloudTestActivity>) = robot.composedBounds(scenario, PHOTO_CARD_TAG).first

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
/** The ship template with no choice: a plain picture with its caption, whose place the photos take. */
private fun plainPicture() = shipTemplate().lines().filterNot { it.startsWith("control = ") }
    .joinToString("\n") { it.replace(""", visible=${'$'}/v == "Корабль"""", "") }
/** The caption of the ship template. */
private const val PLAIN_CAPTION = "Полый корабль вытесняет достаточно воды, чтобы удержаться на плаву."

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
    override suspend fun search(key: String, query: String, session: CloudSession): List<Source> = emptyList()
    override suspend fun pictures(key: String, request: String, session: CloudSession): List<WebPicture> = WOMBAT_PHOTOS.also { asked += request }
}

/**
 * A talk of photo screens: the routing call gives a new screen for [WOMBAT] and [HEART] and a change for [TemplateTalk.CHANGE_REQUEST].
 * The template call draws [template], a later template call adds [SHIP_S4], and another generation call gets the ship with [SHIP_S4]. [photos] gives the Exa photos of each request.
 */
internal class PhotoTalk(private val template: String = shipTemplate(), private val photos: suspend (String) -> List<WebPicture>) : ChatProvider, CloudSearchProvider {
    val asked = CopyOnWriteArrayList<String>()
    val askedAt = AtomicLong()
    private val templates by lazy { AgentScriptProvider(template, SHIP_S4) }
    private val plans by lazy { AgentScriptProvider(shipWithS4()) }

    override suspend fun respond(key: String, request: CloudRequest, session: CloudSession, emit: suspend (CloudEvent) -> Unit) {
        if (request.generationStage == APP_FILE_TEMPLATE) return templates.respond(key, request, session, emit)
        if (request.generationStage != null) return plans.respond(key, request, session, emit)
        emit(CloudEvent.RoundComplete(when (request.decisionContext?.originalUserTurn?.text) {
            WOMBAT, HEART -> JSONObject(chatDecision("screen", "У вомбата коренастое тело.", "What a wombat looks like")).put("show", false).toString()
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
