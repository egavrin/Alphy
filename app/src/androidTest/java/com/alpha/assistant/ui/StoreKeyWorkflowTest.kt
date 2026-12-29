package com.alpha.assistant.ui

import com.alpha.assistant.R
import com.alpha.assistant.voice.VoiceSettings
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * The block «Хранилище» in «Сервис ИИ»: the address of the Content Store, then its access key. The next request of the app goes to the typed
 * address and carries the saved key.
 */
class StoreKeyWorkflowTest {
    private val fixture = ShellFixture("store-key")
    private val robot = ShellRobot("store-key")
    private val server = MockWebServer()
    @Before fun start() = server.start()
    @After fun remove() { fixture.remove(); server.close() }

    private fun save(value: String) {
        robot.reveal(robot.text(R.string.store_key_label), forward = null)
        robot.enter(robot.text(R.string.store_key_label), value)
        robot.reveal(robot.text(R.string.store_key_save), forward = null)
        robot.click(robot.text(R.string.store_key_save))
    }

    private fun shown(id: Int) = robot.waitUntil { runCatching { robot.reveal(robot.text(id), forward = null) }.isSuccess }

    /** The key headers of one request of the app to the store. */
    private fun sent(): List<String> {
        server.enqueue(MockResponse.Builder().body("{}").build())
        runBlocking { checkNotNull(checkNotNull(fixture.model).mapClient()).world("ru", null) }
        return server.takeRequest().headers.values("x-api-key")
    }

    private fun storedAddress() = VoiceSettings(fixture.context, fixture.voiceStore).storeAddress

    @Test fun theStoreAddressAndKeyStandTogetherAndTheNextRequestTakesThem() {
        robot.shell("cmd uimode night no")
        fixture.install()
        fixture.launch().use { scenario ->
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.settings))
            robot.awaitDrawerClosed(scenario)
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.click(robot.text(R.string.settings_ai))
            robot.waitUntil { robot.composed(scenario, "store_address") }
            robot.waitUntil { robot.text(R.string.store_key_title) in robot.detailTexts(scenario) }
            val texts = robot.detailTexts(scenario).filter { it.isNotEmpty() }
            assertEquals(listOf(R.string.store_title, R.string.store_address, R.string.store_address_hint, R.string.store_key_title).map { robot.text(it) },
                texts.drop(texts.indexOf(robot.text(R.string.store_title))).take(4))
            assertEquals("", storedAddress())
            shown(R.string.store_key_title)
            robot.awaitFrames(30)
            robot.saveScreen(File(checkNotNull(fixture.context.getExternalFilesDir("store-setting")), "block.png"))
            shown(R.string.store_address)
            // Plain HTTP goes only to a home network address. The field keeps the text and says why.
            robot.enter(robot.text(R.string.store_address), "http://store.example.org")
            shown(R.string.store_address_invalid)
            assertEquals("http://store.example.org", robot.field(robot.text(R.string.store_address)).text?.toString())
            assertNull(checkNotNull(fixture.model).mapClient())
            robot.enter(robot.text(R.string.store_address), server.url("/").toString())
            robot.waitUntil { storedAddress() == server.url("/").toString() }
            shown(R.string.store_address_hint)
            robot.reveal(robot.text(R.string.store_key_title), forward = null)
            robot.click(robot.text(R.string.store_key_title))
            shown(R.string.store_key_missing)
            assertEquals(emptyList<String>(), sent())
            // A header cannot hold these letters.
            save("ключ")
            shown(R.string.store_key_format)
            assertNull(fixture.storeKeys.read().getOrThrow())
            save("store-test-one")
            shown(R.string.store_key_ready)
            assertFalse(robot.field(robot.text(R.string.store_key_label)).text?.toString().orEmpty().contains("store-test-one"))
            assertEquals(listOf("store-test-one"), sent())
            save("store-test-two")
            robot.waitUntil { fixture.storeKeys.read().getOrNull() == "store-test-two" }
            assertEquals(listOf("store-test-two"), sent())
            shown(R.string.store_key_delete)
            robot.click(robot.text(R.string.store_key_delete))
            shown(R.string.store_key_missing)
            assertEquals(emptyList<String>(), sent())
        }
    }
}
