package com.alpha.assistant.store

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okio.Buffer
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** A3: the client of the Content Store against a fake store on loopback: a good pack, each failure kind, the file cache, and a wrong hash. */
class ContentStoreClientTest {
    private val server = MockWebServer()
    private lateinit var cache: File
    private lateinit var client: ContentStoreClient

    @Before fun start() {
        server.start()
        cache = File(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir, "store-client-test").also { it.deleteRecursively() }
        client = ContentStoreClient(checkNotNull(StoreAddress.base(server.url("/").toString())), cache)
    }

    @After fun stop() { server.close(); cache.deleteRecursively() }

    private fun json(body: String, code: Int = 200) = MockResponse.Builder().code(code).body(body).build()

    @Test fun aGoodPackParsesAndTheRequestFollowsTheContract() = runBlocking {
        server.enqueue(json(StoreFixtures.BRIDGES))
        val pack = checkNotNull(client.pack("Почему арка держит мост?", "ru"))
        assertEquals(listOf(StoreFixtures.ARCH, StoreFixtures.CABLE, StoreFixtures.DECK), pack.subjects.map { it.id })
        val request = server.takeRequest()
        assertEquals("POST", request.method)
        assertEquals("/api/lesson/pack", request.url.encodedPath)
        val body = JSONObject(checkNotNull(request.body).utf8())
        assertEquals("Почему арка держит мост?", body.getString("q"))
        assertEquals("ru", body.getString("lang"))
        assertEquals(12, body.getInt("limit"))
        assertNull(client.lastFailure)
    }

    @Test fun aPackOfIdsAndACourseFollowTheContract() = runBlocking {
        server.enqueue(json(StoreFixtures.byIds(listOf(StoreFixtures.CABLE, "eng.bridges.ghost", StoreFixtures.ARCH))))
        val ids = listOf(StoreFixtures.CABLE, "eng.bridges.ghost", StoreFixtures.ARCH)
        assertEquals(listOf(StoreFixtures.CABLE, StoreFixtures.ARCH), checkNotNull(client.pack(ids, "ru")).subjects.map { it.id })
        assertEquals("""{"ids":["eng.bridges.cable","eng.bridges.ghost","eng.bridges.arch"],"lang":"ru"}""", checkNotNull(server.takeRequest().body).utf8())
        server.enqueue(json(StoreFixtures.course(listOf(StoreFixtures.ARCH), listOf(StoreFixtures.DECK))))
        assertEquals(listOf(1, 2), checkNotNull(client.course("ru", 5, q = "мосты")).lessons.map { it.n })
        val request = server.takeRequest()
        assertEquals("/api/course", request.url.encodedPath)
        assertEquals("""{"q":"мосты","lang":"ru","age":5,"lessons":10}""", checkNotNull(request.body).utf8())
        server.enqueue(json("""{"course":null,"lessons":[]}"""))
        assertNull(client.course("ru", 5, topic = "eng.bridges"))
        assertNull(client.lastFailure)
        assertEquals("""{"topic":"eng.bridges","lang":"ru","age":5,"lessons":10}""", checkNotNull(server.takeRequest().body).utf8())
        server.enqueue(json("""{"course":{},"lessons":[]}"""))
        assertNull(client.course("ru", 5, q = "мосты"))
        assertEquals("json", client.lastFailure)
    }

    @Test fun eachFailureGivesNullAndItsKind() = runBlocking {
        val cases = listOf(
            json("{}", 500) to "http_500",
            json("not json") to "json",
            json("""{"subjects":"x"}""") to "json",
            MockResponse.Builder().body(StoreFixtures.BRIDGES).headersDelay(4, TimeUnit.SECONDS).build() to "timeout",
            MockResponse.Builder().code(302).setHeader("Location", "https://example.org/").build() to "http_302",
        )
        for ((response, kind) in cases) {
            server.enqueue(response)
            assertNull(kind, client.pack("Мост", "ru"))
            assertEquals(kind, client.lastFailure)
        }
        // A closed store: the connection fails.
        val closed = ContentStoreClient("http://127.0.0.1:9", cache)
        assertNull(closed.pack("Мост", "ru"))
        assertEquals("network", closed.lastFailure)
        // Each caller of the map and of a file reads one kind of failure, also after the second try.
        val calls: List<suspend () -> Any?> = listOf({ closed.land("eng", "ru", null) }, { closed.world("ru", null) }, { closed.file("0".repeat(64)) })
        calls.forEach { call ->
            val failure = runCatching { call() }.exceptionOrNull()
            assertTrue("A refused connection gives $failure", failure is StoreFailure)
            assertEquals("network", (failure as StoreFailure).kind)
        }
    }

    @Test fun eachRequestCarriesTheSavedKeyAndNoneWithoutOne() = runBlocking {
        var key: String? = null
        val keyed = ContentStoreClient(checkNotNull(StoreAddress.base(server.url("/").toString())), cache) { key }
        val bytes = "picture bytes".toByteArray()
        val calls: List<suspend () -> Any?> = listOf({ keyed.pack("Мост", "ru") }, { keyed.pack(listOf(StoreFixtures.ARCH), "ru") },
            { keyed.course("ru", 5, q = "мосты") }, { keyed.find("мост", "ru", 5, listOf("subject")) }, { keyed.contents(listOf(StoreFixtures.ARCH), "ru", 5) },
            { keyed.land("eng", "ru", null) }, { keyed.world("ru", null) }, { cache.deleteRecursively(); keyed.file(sha(bytes)) })
        // The same client takes a new, a changed, and a deleted key at its next request.
        for (saved in listOf(null, "store-key-one", "store-key-two", null)) {
            key = saved
            for (call in calls) {
                server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
                call()
                val request = server.takeRequest()
                assertEquals("${request.url}", listOfNotNull(saved), request.headers.values("x-api-key"))
                assertTrue("${request.url}", saved == null || saved !in request.url.toString() && saved !in request.body?.utf8().orEmpty())
            }
        }
    }

    @Test fun aRefusedKeyIsHttp401() = runBlocking {
        val keyed = ContentStoreClient(checkNotNull(StoreAddress.base(server.url("/").toString())), cache) { "store-key-wrong" }
        server.enqueue(json("{}", 401))
        assertNull(keyed.pack("Мост", "ru"))
        assertEquals("http_401", keyed.lastFailure)
        server.enqueue(json("{}", 401))
        val failure = runCatching { keyed.world("ru", null) }.exceptionOrNull()
        assertEquals("http_401", (failure as StoreFailure).message)
    }

    @Test fun aFileIsReadOnceAndKeptByItsHash() = runBlocking {
        val bytes = "picture bytes".toByteArray()
        server.enqueue(MockResponse.Builder().body(Buffer().write(bytes)).build())
        val hash = sha(bytes)
        assertArrayEquals(bytes, client.file(hash).readBytes())
        assertEquals("/api/files/$hash", server.takeRequest().url.encodedPath)
        assertArrayEquals(bytes, client.file(hash).readBytes())
        assertEquals(1, server.requestCount)
    }

    @Test fun aWrongHashABadHashAndALargeFileFail() = runBlocking {
        server.enqueue(MockResponse.Builder().body("other bytes").build())
        val hash = sha("expected".toByteArray())
        assertEquals("hash", runCatching { client.file(hash) }.exceptionOrNull().let { (it as StoreFailure).kind })
        assertTrue(File(cache, hash).exists().not())
        // A hash that is no lower-case SHA-256 never goes into a URL or a path.
        assertEquals("hash", (runCatching { client.file("../x") }.exceptionOrNull() as StoreFailure).kind)
        assertEquals(1, server.requestCount)
        val large = ByteArray(ContentStoreClient.MAX_FILE + 1)
        server.enqueue(MockResponse.Builder().body(Buffer().write(large)).build())
        assertEquals("size", (runCatching { client.file(sha(large)) }.exceptionOrNull() as StoreFailure).kind)
    }

    @Test fun aViewOverItsLimitIsRefusedBeforeARequest() = runBlocking {
        val files = (1..7).map { StorePack.File("f$it.webp", sha("$it".toByteArray()), 2L * 1024 * 1024) }
        assertEquals("size", (runCatching { client.files(files) }.exceptionOrNull() as StoreFailure).kind)
        assertEquals(0, server.requestCount)
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
