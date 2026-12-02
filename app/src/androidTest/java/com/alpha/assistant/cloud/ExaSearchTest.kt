package com.alpha.assistant.cloud

import java.time.Instant
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Exa key of the device tests. No test sends it to the real Exa: a loopback base of a provider makes Exa loopback too (Endpoints.exa). */
internal const val EXA_TEST_KEY = "exa-test-only"

/** One Exa result with highlights, as `/search` gives it. */
internal fun exaResult(url: String, title: String = "Page", highlight: String? = "A fact.", published: String? = null): JSONObject =
    JSONObject().put("url", url).put("title", title).apply {
        highlight?.let { put("highlights", JSONArray().put(it)) }
        published?.let { put("publishedDate", it) }
    }

/** An Exa `/search` reply of [results]. */
internal fun exaReply(vararg results: JSONObject): String = JSONObject().put("results", JSONArray(results.toList())).toString()

/** The Exa wire (spec 7.1): request bodies, the mapping to sources, the failures, and the key routing, against a loopback server. */
class ExaSearchTest {
    private fun exa(server: LoopbackServer) = ExaSearch(Endpoints { server.url })
    private fun search(reply: (LoopbackRequest) -> String, query: WebQuery): Pair<List<com.alpha.assistant.data.Source>, List<LoopbackRequest>> =
        LoopbackServer { request, output -> output.jsonResponse(reply(request)) }.use { server ->
            runBlocking { exa(server).search(EXA_TEST_KEY, query, CloudSession()) } to server.requests.toList()
        }
    private val LoopbackRequest.json get() = JSONObject(body)
    private fun many(count: Int) = exaReply(*Array(count) { exaResult("https://example.com/$it") })

    @Test fun factsQuerySendsAutoHighlights() {
        val (sources, requests) = search({ many(10) }, WebQuery("CO2 Mauna Loa"))
        val request = requests.single()
        assertEquals("/search", request.path)
        assertEquals(EXA_TEST_KEY, request.headers["x-api-key"])
        assertNull(request.headers["authorization"])
        assertEquals("auto", request.json.getString("type"))
        assertEquals(10, request.json.getInt("numResults"))
        val contents = request.json.getJSONObject("contents")
        assertEquals(800, contents.getJSONObject("highlights").getInt("maxCharacters"))
        assertFalse(contents.has("text"))
        assertFalse(contents.has("maxAgeHours"))
        assertEquals(6, sources.size)
    }

    @Test fun seriesQuerySendsPageText() {
        val (sources, requests) = search({ many(6) }, WebQuery("CO2 by year", kind = SearchKind.SERIES))
        val body = requests.single().json
        assertEquals(6000, body.getJSONObject("contents").getJSONObject("text").getInt("maxCharacters"))
        assertFalse(body.getJSONObject("contents").has("highlights"))
        assertEquals(6, body.getInt("numResults"))
        assertEquals(4, sources.size)
    }

    @Test fun freshQueryAsksForADayOldPage() {
        val (_, requests) = search({ many(1) }, WebQuery("USD rate", fresh = true))
        assertEquals(24, requests.single().json.getJSONObject("contents").getInt("maxAgeHours"))
    }

    @Test fun datedQueryMapsToPublishedDates() {
        val from = Instant.parse("2026-11-30T00:00:00Z")
        val until = Instant.parse("2026-12-01T00:00:00Z")
        val reply = exaReply(exaResult("https://example.com/in", published = "2026-11-30T10:00:00.000Z"),
            exaResult("https://example.com/none"), exaResult("https://example.com/old", published = "2026-11-01"))
        val (sources, requests) = search({ reply }, WebQuery("news", from, until))
        assertEquals(from.toString(), requests.single().json.getString("startPublishedDate"))
        assertEquals(until.toString(), requests.single().json.getString("endPublishedDate"))
        assertEquals(listOf("https://example.com/in"), sources.map { it.url })
    }

    @Test fun resultMapsToSource() {
        val item = exaResult("https://www.example.org/page", "Title", null, "2025-03-04")
            .put("highlights", JSONArray().put("First.").put("x".repeat(7000))).put("favicon", "https://www.example.org/icon.png")
        val source = search({ exaReply(item) }, WebQuery("q")).first.single()
        assertEquals("Title", source.title)
        assertEquals("https://www.example.org/page", source.url)
        assertTrue(source.summary.startsWith("First.\n"))
        assertEquals(6000, source.summary.length)
        assertEquals("www.example.org", source.siteName)
        assertEquals("https://www.example.org/icon.png", source.siteIcon)
        assertEquals("2025-03-04T00:00:00Z", source.publishedAt)
    }

    @Test fun shownUrlsComeAfterNewUrls() {
        val shown = (0 until 4).map { "https://example.com/$it" }.toSet()
        LoopbackServer { _, output -> output.jsonResponse(many(10)) }.use { server ->
            val kept = runBlocking { exa(server).search(EXA_TEST_KEY, WebQuery("q"), CloudSession(), shown) }.map { it.url }
            assertEquals((4 until 10).map { "https://example.com/$it" }, kept)
            val eight = (0 until 8).map { "https://example.com/$it" }.toSet()
            val second = runBlocking { exa(server).search(EXA_TEST_KEY, WebQuery("q"), CloudSession(), eight) }.map { it.url }
            assertEquals(listOf(8, 9, 0, 1, 2, 3).map { "https://example.com/$it" }, second)
        }
    }

    @Test fun longQueryIsCutOnAWordBoundary() {
        val words = List(80) { "word$it" }.joinToString(" ")
        val cut = requireWebSearchQuery(words)
        assertTrue(cut.length <= MAX_WEB_QUERY)
        assertTrue(words.startsWith("$cut "))
        assertEquals("CloudFailure", runCatching { requireWebSearchQuery("  ") }.exceptionOrNull()?.javaClass?.simpleName)
    }

    @Test fun failureCodesMapToFailureTexts() {
        fun failure(status: Int, retryAfter: String? = null): Pair<String?, Int> {
            val calls = AtomicInteger()
            return LoopbackServer { _, output ->
                if (calls.incrementAndGet() == 1) {
                    val bytes = "{}".toByteArray()
                    output.write(("HTTP/1.1 $status Test\r\nContent-Type: application/json\r\n" + (retryAfter?.let { "Retry-After: $it\r\n" } ?: "") +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n").toByteArray()); output.write(bytes); output.flush()
                } else output.jsonResponse(many(1))
            }.use { server ->
                val code = runCatching { runBlocking { exa(server).search(EXA_TEST_KEY, WebQuery("q"), CloudSession()) } }.exceptionOrNull()?.let { (it as CloudFailure).code }
                code to calls.get()
            }
        }
        assertEquals("auth" to 1, failure(401))
        assertEquals("quota" to 1, failure(402))
        assertEquals(null to 2, failure(429, "1"))
        assertEquals("rate_limit" to 1, failure(429, "30"))
        assertEquals("unavailable" to 1, failure(503))
        assertEquals(EXA_NAME, exaFailure(401).provider)
    }

    @Test fun timeoutGivesItsFailure() {
        LoopbackServer { _, _ -> Thread.sleep(11_000) }.use { server ->
            val failure = assertThrows(CloudFailure::class.java) { runBlocking { exa(server).search(EXA_TEST_KEY, WebQuery("q"), CloudSession()) } }
            assertEquals("timeout", failure.code)
        }
    }

    @Test fun providerKeyNeverGoesToExaAndExaKeyNeverGoesToTheChatProvider() {
        LoopbackServer { _, output -> output.jsonResponse(many(1)) }.use { server ->
            val provider = CloudChatProvider({ AiAccount(AiProvider.DEEPSEEK, "alpha-test-only") }, Endpoints { server.url }, exaKey = { EXA_TEST_KEY })
            runBlocking { provider.search("alpha-test-only", "Alpha", CloudSession()) }
            val request = server.requests.single()
            assertEquals("/search", request.path)
            assertEquals(EXA_TEST_KEY, request.headers["x-api-key"])
            assertFalse(request.toString().contains("alpha-test-only"))
        }
    }

    @Test fun searchWithNoExaKeyFailsWithItsText() {
        LoopbackServer { _, output -> output.jsonResponse(many(1)) }.use { server ->
            val provider = CloudChatProvider({ AiAccount(AiProvider.DEEPSEEK, "alpha-test-only") }, Endpoints { server.url })
            val failure = assertThrows(CloudFailure::class.java) { runBlocking { provider.search("alpha-test-only", "Alpha", CloudSession()) } }
            assertEquals("exa_key_missing", failure.code)
            assertTrue(server.requests.isEmpty())
        }
    }

    @Test fun productionExaBaseIsTheOnlyRemoteBase() {
        assertEquals(EXA_BASE, Endpoints.PRODUCTION.exa())
        assertEquals("http://127.0.0.1:9", Endpoints { "http://127.0.0.1:9" }.exa())
        assertThrows(IllegalArgumentException::class.java) { object : Endpoints { override fun base(provider: AiProvider) = provider.profile.baseUrl; override fun exa() = "https://evil.example" }.checkedExa() }
    }

    @Test fun contentsReadsLinksAndReportsUnreadOnes() {
        val reply = JSONObject().put("results", JSONArray().put(JSONObject().put("id", "https://a.example/1").put("url", "https://a.example/1").put("title", "A").put("text", "Page text")))
            .put("statuses", JSONArray().put(JSONObject().put("id", "https://a.example/1").put("status", "success"))
                .put(JSONObject().put("id", "https://b.example/2").put("status", "error")))
        LoopbackServer { _, output -> output.jsonResponse(reply) }.use { server ->
            val (read, unread) = runBlocking { exa(server).contents(EXA_TEST_KEY, listOf("https://a.example/1", "https://b.example/2"), CloudSession()) }
            val body = JSONObject(server.requests.single().body)
            assertEquals("/contents", server.requests.single().path)
            assertEquals(8000, body.getJSONObject("text").getInt("maxCharacters"))
            assertEquals(5000, body.getInt("livecrawlTimeout"))
            assertEquals(listOf("https://a.example/1"), read.map { it.url })
            assertEquals("Page text", read.single().summary)
            assertEquals(listOf("https://b.example/2"), unread)
        }
    }

    /** Review of 2026-12-02, finding 3: Exa gives the final address of a page in url, and the asked URL in id, so a read page is never unread. */
    @Test fun aPageReadAtItsFinalAddressIsNotUnread() {
        val reply = JSONObject().put("results", JSONArray().put(JSONObject().put("id", "https://a.example/1").put("url", "https://www.a.example/1/")
            .put("title", "A").put("text", "Page text"))).put("statuses", JSONArray().put(JSONObject().put("id", "https://a.example/1").put("status", "success")))
        LoopbackServer { _, output -> output.jsonResponse(reply) }.use { server ->
            val (read, unread) = runBlocking { exa(server).contents(EXA_TEST_KEY, listOf("https://a.example/1"), CloudSession()) }
            assertEquals(listOf("https://www.a.example/1/"), read.map { it.url })
            assertEquals(emptyList<String>(), unread)
        }
    }

    @Test fun exaKeyCheckSendsOneSearchOfOneResult() {
        for ((status, expected) in listOf(200 to KeyCheck.ACCEPTED, 401 to KeyCheck.REJECTED, 402 to KeyCheck.NO_CREDIT, 500 to KeyCheck.UNREACHABLE)) {
            LoopbackServer { _, output -> output.jsonResponse(many(1), status) }.use { server ->
                assertEquals(expected, runBlocking { checkExaKey(EXA_TEST_KEY, Endpoints { server.url }) })
                val request = server.requests.single()
                assertEquals("/search", request.path)
                assertEquals(1, request.json.getInt("numResults"))
                assertEquals(EXA_TEST_KEY, request.headers["x-api-key"])
            }
        }
    }

    /** Review Focus 3: a removed Exa key stops the running search with the key text, as a change of the AI key does. */
    @Test fun exaKeyRemovedDuringASearchStopsIt() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val key = java.util.concurrent.atomic.AtomicReference<String?>(EXA_TEST_KEY)
        LoopbackServer { _, output -> entered.countDown(); release.await(5, TimeUnit.SECONDS); output.jsonResponse(many(1)) }.use { server ->
            val provider = CloudChatProvider({ AiAccount(AiProvider.DEEPSEEK, "alpha-test-only") }, Endpoints { server.url }, exaKey = { key.get() })
            var failure: Throwable? = null
            val search = Thread { failure = runCatching { runBlocking { provider.search("alpha-test-only", "Alpha", CloudSession()) } }.exceptionOrNull() }
            search.start()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            key.set(null)
            release.countDown()
            search.join(10_000)
            assertEquals("exa_key_changed", (failure as? CloudFailure)?.code)
        }
    }

    @Test fun picturesRequestSendsTheImageSchema() {
        val reply = JSONObject().put("output", JSONObject().put("content", JSONObject().put("images", JSONArray()
            .put(JSONObject().put("imageUrl", "https://upload.wikimedia.org/a.jpg").put("pageUrl", "https://commons.wikimedia.org/wiki/File:A.jpg").put("alt", "A flute"))
            .put(JSONObject().put("imageUrl", "http://upload.wikimedia.org/b.jpg").put("pageUrl", "https://commons.wikimedia.org/wiki/File:B.jpg"))
            .put(JSONObject().put("imageUrl", "https://cdn.example/c.jpg").put("pageUrl", "https://example.com/c")))))
            .put("results", JSONArray().put(JSONObject().put("url", "https://www.pexels.com/photo/1").put("title", "Flute photo")
                .put("image", "https://images.pexels.com/1.jpg").put("extras", JSONObject().put("imageLinks", JSONArray().put("https://images.pexels.com/2.jpg")))))
        LoopbackServer { _, output -> output.jsonResponse(reply) }.use { server ->
            val pictures = runBlocking { exa(server).pictures(EXA_TEST_KEY, "покажи флейту", CloudSession()) }
            val body = JSONObject(server.requests.single().body)
            assertTrue(body.getJSONObject("outputSchema").getJSONObject("properties").getJSONObject("images").getBoolean("x-exa-image-references"))
            assertEquals(PICTURE_SITES, List(body.getJSONArray("includeDomains").length()) { body.getJSONArray("includeDomains").getString(it) })
            assertEquals(8, body.getJSONObject("contents").getJSONObject("extras").getInt("imageLinks"))
            val small = "?auto=compress&cs=tinysrgb&w=640"
            assertEquals(listOf("https://upload.wikimedia.org/a.jpg", "https://images.pexels.com/1.jpg$small", "https://images.pexels.com/2.jpg$small"), pictures.map { it.url })
            assertEquals(listOf("commons.wikimedia.org", "pexels.com", "pexels.com"), pictures.map { it.site })
            assertEquals("A flute", pictures.first().alt)
        }
    }

    /**
     * Exa review, fix list item 1: the host asks for 640 px files where the URL form of the site has a width, and keeps a smaller thumb. Wikimedia
     * serves only its own widths, so a Wikimedia thumb gets the largest of them that is not over its width.
     */
    @Test fun picturesAskForSmallerFiles() {
        val wiki = "https://upload.wikimedia.org/wikipedia/commons/thumb/d/d2/Common_wombat_4.jpg"
        assertEquals("$wiki/960px-Common_wombat_4.jpg?utm_source=commons", smallerPicture("$wiki/1280px-Common_wombat_4.jpg?utm_source=commons"))
        assertEquals("$wiki/500px-Common_wombat_4.jpg", smallerPicture("$wiki/640px-Common_wombat_4.jpg"))
        assertEquals("$wiki/250px-Common_wombat_4.jpg", smallerPicture("$wiki/250px-Common_wombat_4.jpg"))
        assertEquals("https://upload.wikimedia.org/wikipedia/commons/d/d2/A.jpg", smallerPicture("https://upload.wikimedia.org/wikipedia/commons/d/d2/A.jpg"))
        assertEquals("https://images.pexels.com/photos/1/p.jpeg?auto=compress&cs=tinysrgb&w=640",
            smallerPicture("https://images.pexels.com/photos/1/p.jpeg?auto=compress&cs=tinysrgb&h=627&fit=crop&w=1200"))
        assertEquals("https://cdn.pixabay.com/photo/2016/11/29/05/45/astronomy-1867616_640.jpg",
            smallerPicture("https://cdn.pixabay.com/photo/2016/11/29/05/45/astronomy-1867616_1280.jpg"))
        assertEquals("https://images.unsplash.com/photo-1?ixlib=rb-4.0&q=80&w=640", smallerPicture("https://images.unsplash.com/photo-1?ixlib=rb-4.0&q=80&w=1080&h=720"))
    }
}
