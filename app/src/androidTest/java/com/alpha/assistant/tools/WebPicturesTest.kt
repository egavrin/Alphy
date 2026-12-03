package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Debug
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

    private fun webPhoto(name: String, width: Int = 240, height: Int = 240) = WebPhoto(photo(name), image(width, height))

    /** The width and the height of the picture of [bytes]. */
    private fun size(bytes: ByteArray) = BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }
        .let { it.outWidth to it.outHeight }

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
            assertEquals(1024 to 768, size(photos.single().jpeg))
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

    /**
     * Finding 7 of the review of Alpha 35 to 39: a card held each of its 8 photos decoded at 1024 px, about 25 MB for one card on the screen.
     * A loaded set now holds its JPEG files only, so it takes less native memory than one decoded photo of 1024 x 768 px.
     */
    @Test fun aLoadedSetHoldsNoDecodedPhoto() = inDir("web-pictures-memory") { dir ->
        val store = WebPictures(dir) { error("No download") }
        runBlocking {
            store.save("tool-1", (1..8).map { webPhoto("p$it.jpg", 1024, 768) })
            Runtime.getRuntime().gc()
            val before = Debug.getNativeHeapAllocatedSize()
            val loaded = checkNotNull(store.load("tool-1"))
            val grown = Debug.getNativeHeapAllocatedSize() - before
            assertEquals(8, loaded.size)
            assertTrue("the set of 8 photos took $grown bytes of native memory", grown < 1024 * 768 * 4)
        }
    }

    /** The card decodes a photo for its own box: the smallest picture of a power-of-two step that still covers the box (Crop). */
    @Test fun aPhotoDecodesAtTheSizeOfItsCard() {
        val photo = webPhoto("wide.jpg", 1024, 768)
        assertEquals(512 to 384, checkNotNull(photoBitmap(photo, 300, 300)).let { it.width to it.height })
        // A box taller than half of the picture keeps the whole picture, and a box of no size takes the smallest step.
        assertEquals(1024 to 768, checkNotNull(photoBitmap(photo, 300, 400)).let { it.width to it.height })
        assertNotNull(photoBitmap(photo, 0, 0))
    }

    @Test fun aSetIsStoredLoadedAndDeleted() = inDir("web-pictures-set") { dir ->
        val store = WebPictures(dir) { error("No download") }
        runBlocking {
            store.save("tool-1", listOf(webPhoto("a.jpg"), webPhoto("b.jpg")))
            val loaded = checkNotNull(store.load("tool-1"))
            assertEquals(listOf(photo("a.jpg"), photo("b.jpg")), loaded.map { it.picture })
            assertEquals(240 to 240, size(loaded.first().jpeg))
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

    /**
     * A network can give the phone an IPv6 address with no IPv6 route. The resolver then lists the IPv6 address of a host first, and a
     * connect to it fails at once. So the client tries the IPv4 addresses first and goes on to the next address after a failed connect.
     */
    @Test fun ipv4ComesFirstAndAFailedAddressGivesItsPlaceToTheNext() = runBlocking {
        val base = OkHttpClient.Builder().retryOnConnectionFailure(false).build()
        val v6 = InetAddress.getByName("2a02:ec80:300:ed1a::2:b")
        val v4 = InetAddress.getByName("185.15.59.240")
        val client = publicHttpsClient("https://upload.wikimedia.org/a.jpg".toHttpUrl(), base) { listOf(v6, v4) }!!
        assertEquals(listOf(v4, v6), client.dns.lookup("upload.wikimedia.org"))
        assertTrue("A failed connect must go on to the next address", client.retryOnConnectionFailure)
    }

    /**
     * With a VPN on the phone, the resolver of one network can give no answer at once, while the normal lookup of the system works. Then
     * the client takes the addresses of the normal lookup, and they pass the same public address check.
     */
    @Test fun anEmptyAnswerFallsBackToTheSystemLookup() = runBlocking {
        val base = OkHttpClient()
        val url = "https://upload.wikimedia.org/a.jpg".toHttpUrl()
        val v4 = InetAddress.getByName("185.15.59.240")
        val client = publicHttpsClient(url, base, resolve = { emptyList() }, system = { listOf(v4) })
        assertEquals(listOf(v4), client!!.dns.lookup("upload.wikimedia.org"))
        assertNull("A private address of the system lookup must not pass",
            publicHttpsClient(url, base, resolve = { emptyList() }, system = { listOf(InetAddress.getByName("192.168.1.2")) }))
        val first = InetAddress.getByName("93.184.215.14")
        assertEquals("An answer of the resolver needs no system lookup", listOf(first),
            publicHttpsClient(url, base, resolve = { listOf(first) }, system = { error("not asked") })!!.dns.lookup("upload.wikimedia.org"))
    }
}
