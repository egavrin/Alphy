package com.alpha.assistant.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.tools.STAGE_PICTURE_TAG
import com.alpha.assistant.voice.FakeLiveTransport
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The pictures of the photo card (photo card plan, look gate): the three states of the target evidence/carousel-target-2026-12-01 with its
 * photos p1.jpg to p5.jpg, which the job pushes to photo-look/ in the external files directory of the app. Each state goes to
 * look/photo-<state>-<theme>-<size>.png. A screen of a paid run that the job pushes as photo-look/screen.txt (its stored app file) shows the same
 * states with no paid call, in look/photo-replay-<state>-<theme>-<size>.png. With no `-e photoLook`, the test is skipped, so the full suite stays green.
 */
class PhotoCardLookTest {
    private val robot = ShellRobot("photo-card-look")

    @Test fun theStatesOfTheTarget() {
        assumeTrue("no -e photoLook", InstrumentationRegistry.getArguments().getString("photoLook") != null)
        val dir = File(robot.instrumentation.targetContext.getExternalFilesDir(null), "photo-look")
        val files = (1..5).map { File(dir, "p$it.jpg") }
        assumeTrue("no photos in photo-look", files.all(File::isFile))
        // The wombat title and text of the target on the ship template: the template keeps its drawing under the card.
        val template = shipTemplate().replace(SHIP_TITLE, "Вомбат")
            .replace(Regex("caption = .*"), "caption = \"У вомбата коренастое тело, короткие лапы, округлые уши и густая шерсть.\"")
        val screens = listOfNotNull("photo" to template, File(dir, "screen.txt").takeIf(File::isFile)?.let { "photo-replay" to it.readText() })
        robot.lookPictures { _, target -> for ((name, screen) in screens) {
            val fixture = ShellFixture("photo-card-look")
            val socket = FakeLiveTransport()
            val shell = TemplateShell(fixture, robot, socket)
            val release = CompletableDeferred<Unit>()
            fixture.photoOpen = { url -> photoReply(url, files[WOMBAT_PHOTOS.indexOfFirst { it.url == url }].readBytes()) }
            try {
                shell.live(PhotoTalk(screen) { release.await(); WOMBAT_PHOTOS }) { scenario, model, _ ->
                    socket.say(WOMBAT, "d1", 100)
                    // The plain picture of a paid run shows alone until the photos come: they take its place (the owner, 2026-12-01).
                    val waits = if (name == "photo") PHOTO_WAIT_TAG else STAGE_PICTURE_TAG
                    robot.waitUntil(30_000) { robot.composedTextIn(scenario, "dialogue_stage", "Вомбат") && robot.composed(scenario, waits) }
                    robot.awaitFrames(30)
                    robot.saveScreen(target("$name-wait"))
                    release.complete(Unit)
                    shell.shown(model)
                    robot.waitUntil(15_000) { selected(scenario, 0) }
                    robot.awaitFrames(30)
                    robot.saveScreen(target("$name-first"))
                    val card = robot.composedBounds(scenario, PHOTO_CARD_TAG).first
                    robot.shell("input swipe ${card.left + card.width() * 4 / 5} ${card.centerY()} ${card.left + card.width() / 5} ${card.centerY()} 300")
                    robot.waitUntil { selected(scenario, 1) }
                    robot.awaitFrames(30)
                    robot.saveScreen(target("$name-swiped"))
                }
            } finally { shell.remove() }
        } }
    }

    /** True when the card shows photo [index] of 5. */
    private fun selected(scenario: androidx.test.core.app.ActivityScenario<*>, index: Int): Boolean {
        var on = false
        scenario.onActivity { activity ->
            val dots = robot.nodes(activity).filter { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith("photo_dot_") == true }
            on = dots.size == 5 && dots.any { it.config.getOrNull(SemanticsProperties.TestTag) == photoDotTag(index) && it.config.getOrNull(SemanticsProperties.Selected) == true }
        }
        return on
    }
}
