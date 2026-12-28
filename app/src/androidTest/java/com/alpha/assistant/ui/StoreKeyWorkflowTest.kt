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

/** The access key of the Content Store in «Сервис ИИ»: save and delete, and the next request of the app to the store carries what is saved. */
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

    @Test fun theStoreKeySavesGoesWithTheNextRequestAndDeletes() {
        VoiceSettings(fixture.context, fixture.voiceStore).storeAddress = server.url("/").toString()
        fixture.install()
        fixture.launch().use { scenario ->
            robot.openDrawer(scenario)
            robot.click(robot.text(R.string.settings))
            robot.awaitDrawerClosed(scenario)
            robot.waitUntil { robot.composed(scenario, "settings-pane") }
            robot.click(robot.text(R.string.settings_ai))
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
