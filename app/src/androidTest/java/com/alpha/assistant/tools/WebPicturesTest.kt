package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.ui.publicHttpsClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The download rules of the web photos of the photo card (spec 7.6, Review Focus 4), and the stored set of each screen (photo card plan, R3). */
class WebPicturesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun image(width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): ByteArray =
        ByteArrayOutputStream().also { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 200)) }.compress(format, 90, it) }.toByteArray()

    private fun reply(status: Int, type: String, bytes: ByteArray, extra: String = "") =
        ("HTTP/1.1 $status Test\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n$extra" + "Connection: close\r\n\r\n").toByteArray() + bytes

    private fun photo(name: String, site: String = "commons.wikimedia.org") =
        WebPicture("https://upload.wikimedia.org/$name", "https://$site/wiki/$name", site, "A photo of $name")

    private fun webPhoto(name: String) = WebPhoto(photo(name), Bitmap.createBitmap(240, 240, Bitmap.Config.ARGB_8888), image(240, 240))

    private fun <T> inDir(name: String, block: (File) -> T): T {
        val dir = File(context.cacheDir, "$name-${System.nanoTime()}")
        try { return block(dir) } finally { dir.deleteRecursively() }
    }

    @Test fun pictureFilter() = inDir("web-pictures-test") { dir ->
        val replies = mapOf(
            "/large.jpg" to reply(200, "image/jpeg", image(1600, 1200)),
            "/small.jpg" to reply(200, "image/jpeg", image(100, 100)),
            "/vector.svg" to reply(200, "image/svg+xml", "<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()),
            "/moved.jpg" to reply(302, "image/jpeg", ByteArray(0), "Location: /large.jpg\r\n"),
            "/huge.jpg" to reply(200, "image/jpeg", ByteArray(3 * 1024 * 1024)),
        )
        LoopbackServer { request, output -> output.write(replies.getValue(request.path)); output.flush() }.use { server ->
            val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
            // The test maps each https photo URL to the loopback server. The address rules have their own test below.
            val store = WebPictures(dir) { url -> client.newCall(Request.Builder().url(server.url + url.toHttpUrl().encodedPath).build()).execute() }
            val photos = runBlocking { store.downloads(listOf("large.jpg", "small.jpg", "vector.svg", "moved.jpg", "huge.jpg", "large.jpg").map { photo(it) }).toList() }
            assertEquals(listOf("https://upload.wikimedia.org/large.jpg"), photos.map { it.picture.url })
            assertEquals(5, server.requests.size)
            // The repeated URL is not downloaded again, and the redirect is not followed.
            assertEquals(1, server.requests.count { it.path == "/large.jpg" })
            assertEquals(1024 to 768, photos.single().bitmap.width to photos.single().bitmap.height)
            // A download writes nothing: only the set of a stored screen goes to the disk.
            assertFalse(dir.exists())
        }
    }

    @Test fun eachPhotoComesWhenItDecodes() = inDir("web-pictures-slow") { dir ->
        LoopbackServer { request, output ->
            if (request.path == "/slow.jpg") Thread.sleep(3_000)
            output.write(reply(200, "image/jpeg", image(800, 600))); output.flush()
        }.use { server ->
            val client = OkHttpClient()
            val store = WebPictures(dir) { url -> client.newCall(Request.Builder().url(server.url + url.toHttpUrl().encodedPath).build()).execute() }
            val started = System.nanoTime()
            val times = mutableListOf<Pair<String, Long>>()
            runBlocking { store.downloads(listOf(photo("slow.jpg"), photo("fast.jpg"))).collect { times += it.picture.url.substringAfterLast('/') to (System.nanoTime() - started) / 1_000_000 } }
            assertEquals(listOf("fast.jpg", "slow.jpg"), times.map { it.first })
            assertTrue("$times", times[0].second < 1_500 && times[1].second >= 2_900)
        }
    }

    /**
     * The owner's phone (Alpha 39): a failed download takes no place of the card, so the next candidate downloads until 8 photos are good, and
     * no candidate downloads after that.
     */
    @Test fun aFailedDownloadGivesItsPlaceToTheNextCandidate() = inDir("web-pictures-next") { dir ->
        val good = reply(200, "image/jpeg", image(800, 600))
        val missing = reply(404, "text/html", "<p>gone</p>".toByteArray())
        LoopbackServer { request, output -> output.write(if (request.path.startsWith("/bad")) missing else good); output.flush() }.use { server ->
            val client = OkHttpClient()
            val store = WebPictures(dir) { url -> client.newCall(Request.Builder().url(server.url + url.toHttpUrl().encodedPath).build()).execute() }
            val found = (1..4).map { photo("bad-$it.jpg") } + (1..10).map { photo("good-$it.jpg") }
            val photos = runBlocking { store.downloads(found).toList() }
            assertEquals(8, photos.size)
            assertTrue(photos.all { it.picture.url.contains("/good-") })
            assertEquals("the 4 failed downloads and 8 good ones", 12, server.requests.size)
            // With 8 good candidates first, the ninth and later ones never download.
            assertEquals(8, runBlocking { store.downloads((11..22).map { photo("good-$it.jpg") }).toList() }.size)
            assertEquals(20, server.requests.size)
        }
    }

    @Test fun aSetIsStoredLoadedAndDeleted() = inDir("web-pictures-set") { dir ->
        val store = WebPictures(dir) { error("No download") }
        runBlocking {
            store.save("tool-1", listOf(webPhoto("a.jpg"), webPhoto("b.jpg")))
            val loaded = checkNotNull(store.load("tool-1"))
            assertEquals(listOf(photo("a.jpg"), photo("b.jpg")), loaded.map { it.picture })
            assertEquals(240, loaded.first().bitmap.width)
            // A later photo of the same screen gives one set with all photos.
            store.save("tool-1", listOf(webPhoto("a.jpg"), webPhoto("b.jpg"), webPhoto("c.jpg")))
            assertEquals(3, store.load("tool-1")?.size)
            assertNull(store.load("tool-2"))
            store.delete("tool-1")
            assertNull(store.load("tool-1"))
            // A tool id is never a path out of the folder.
            store.save("../escape", listOf(webPhoto("a.jpg")))
            assertFalse(File(dir.parentFile, "escape").exists())
        }
    }

    @Test fun atMost200SetsStay() = inDir("web-pictures-cap") { dir ->
        val store = WebPictures(dir) { error("No download") }
        repeat(MAX_PHOTO_SETS) { index ->
            File(dir, "old-$index").apply { mkdirs() }.resolve("index.json").apply { writeText("[]") }.setLastModified(1_000_000L + index * 1_000L)
        }
        runBlocking { store.save("new", listOf(webPhoto("a.jpg"))) }
        val left = dir.listFiles().orEmpty().map { it.name }.toSet()
        assertEquals(MAX_PHOTO_SETS, left.size)
        assertTrue("new" in left)
        assertFalse("the oldest set goes first", "old-0" in left)
    }

    @Test fun onlyPublicHttpsAddressesDownload() = runBlocking {
        val base = OkHttpClient()
        val public = listOf(InetAddress.getByName("93.184.215.14"))
        assertNotNull(publicHttpsClient("https://upload.wikimedia.org/a.jpg".toHttpUrl(), base) { public })
        assertNull(publicHttpsClient("http://upload.wikimedia.org/a.jpg".toHttpUrl(), base) { public })
        assertNull(publicHttpsClient("https://upload.wikimedia.org:8443/a.jpg".toHttpUrl(), base) { public })
        assertNull(publicHttpsClient("https://10.0.0.1/a.jpg".toHttpUrl(), base) { public })
        assertNull(publicHttpsClient("https://upload.wikimedia.org/a.jpg".toHttpUrl(), base) { listOf(InetAddress.getByName("192.168.1.2")) })
        assertNull(publicHttpsClient("https://upload.wikimedia.org/a.jpg".toHttpUrl(), base) { listOf(InetAddress.getByName("127.0.0.1")) })
    }
}
