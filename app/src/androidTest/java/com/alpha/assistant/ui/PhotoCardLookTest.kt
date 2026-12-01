package com.alpha.assistant.ui

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.tools.CHAT_CARD_TAG
import com.alpha.assistant.voice.FakeLiveTransport
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * The pictures of the photo card (photo card plan, look gate, photo skip R4 and R5): a screen of the template photos with the photos p1.jpg to
 * p5.jpg of the target evidence/carousel-target-2026-12-01, which the job pushes to photo-look/ in the external files directory of the app.
 * The states wait, first, swiped, and chat (the chat card after the voice mode), and the state none (no photo), go to
 * look/photo-<state>-<theme>-<size>.png. A screen of the template photos of a paid run that the job pushes as photo-look/screen.txt (its stored
 * app file) shows the same states with no paid call, in look/photo-replay-<state>-<theme>-<size>.png. With no `-e photoLook`, the test is
 * skipped, so the full suite stays green.
 */
class PhotoCardLookTest {
    private val robot = ShellRobot("photo-card-look")

    @Test fun theStatesOfTheTarget() {
        assumeTrue("no -e photoLook", InstrumentationRegistry.getArguments().getString("photoLook") != null)
        val dir = File(robot.instrumentation.targetContext.getExternalFilesDir(null), "photo-look")
        val files = (1..5).map { File(dir, "p$it.jpg") }
        assumeTrue("no photos in photo-look", files.all(File::isFile))
        val screens = listOfNotNull("photo" to photosFile(), File(dir, "screen.txt").takeIf(File::isFile)?.let { "photo-replay" to it.readText() })
        robot.lookPictures { _, target ->
            for ((name, screen) in screens) {
                val title = Regex("""^\s*photos\(\s*"([^"]*)"""").find(screen)?.groupValues?.get(1) ?: WOMBAT_TITLE
                val release = CompletableDeferred<Unit>()
                look(PhotoTalk(screen) { release.await(); WOMBAT_PHOTOS }, files) { shell, socket, scenario, model ->
                    socket.say(WOMBAT, "d1", 100)
                    robot.waitUntil(30_000) { robot.composedTextIn(scenario, STAGE, title) && robot.composed(scenario, PHOTO_WAIT_TAG) }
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
                    // The chat card of the screen shows its stored photos after the voice mode (R5).
                    scenario.onActivity { model.endLiveVoice() }
                    robot.waitUntil(15_000) { !model.liveVoice.active &&
                        robot.composedBoundsIn(scenario, CHAT_CARD_TAG) { it.getOrNull(SemanticsProperties.TestTag) == PHOTO_CARD_TAG } != null && selected(scenario, 0) }
                    robot.awaitFrames(30)
                    robot.saveScreen(target("$name-chat"))
                }
            }
            // With no photo, the screen shows its title and its caption only (R4).
            look(PhotoTalk { throw IOException("no network") }, files) { shell, socket, scenario, model ->
                socket.say(WOMBAT, "d1", 100)
                shell.shown(model)
                robot.waitUntil(15_000) { robot.composedTextIn(scenario, STAGE, WOMBAT_CAPTION) && !robot.composed(scenario, PHOTO_CARD_TAG) }
                robot.awaitFrames(30)
                robot.saveScreen(target("photo-none"))
            }
        }
    }

    /** Runs [block] in the voice mode of a new shell with [talk], whose downloads give [files]. */
    private fun look(talk: PhotoTalk, files: List<File>,
        block: (TemplateShell, FakeLiveTransport, androidx.test.core.app.ActivityScenario<com.alpha.assistant.CloudTestActivity>, ShellViewModel) -> Unit) {
        val fixture = ShellFixture("photo-card-look")
        val socket = FakeLiveTransport()
        val shell = TemplateShell(fixture, robot, socket)
        fixture.photoOpen = { url -> photoReply(url, files[WOMBAT_PHOTOS.indexOfFirst { it.url == url }].readBytes()) }
        try { shell.live(talk) { scenario, model, _ -> block(shell, socket, scenario, model) } } finally { shell.remove() }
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

    private companion object {
        const val STAGE = "dialogue_stage"
    }
}
