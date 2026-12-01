package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.LoopbackServer
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.ui.publicHttpsClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The download rules of the web photos of a screen (spec 7.6, Review Focus 4), and their entries in the content base. */
class WebPicturesTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun image(width: Int, height: Int, format: Bitmap.CompressFormat = Bitmap.CompressFormat.JPEG): ByteArray =
        ByteArrayOutputStream().also { Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 120, 200)) }.compress(format, 90, it) }.toByteArray()

    private fun reply(status: Int, type: String, bytes: ByteArray, extra: String = "") =
        ("HTTP/1.1 $status Test\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n$extra" + "Connection: close\r\n\r\n").toByteArray() + bytes

    @Test fun pictureFilter() {
        val large = image(1600, 1200)
        val replies = mapOf(
            "/large.jpg" to reply(200, "image/jpeg", large),
            "/small.jpg" to reply(200, "image/jpeg", image(100, 100)),
            "/vector.svg" to reply(200, "image/svg+xml", "<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()),
            "/moved.jpg" to reply(302, "image/jpeg", ByteArray(0), "Location: /large.jpg\r\n"),
            "/huge.jpg" to reply(200, "image/jpeg", ByteArray(3 * 1024 * 1024)),
        )
        val dir = File(context.cacheDir, "web-pictures-test-${System.nanoTime()}")
        try {
            LoopbackServer { request, output -> output.write(replies.getValue(request.path)); output.flush() }.use { server ->
                val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).build()
                // The test maps each https photo URL to the loopback server. The address rules have their own test below.
                val store = WebPictures(dir) { url -> client.newCall(Request.Builder().url(server.url + url.toHttpUrl().encodedPath).build()).execute() }
                fun photo(name: String) = WebPicture("", "https://upload.wikimedia.org/$name", "https://commons.wikimedia.org/wiki/$name", "commons.wikimedia.org", name)
                val kept = runBlocking { store.keep(listOf("large.jpg", "small.jpg", "vector.svg", "moved.jpg", "huge.jpg", "large.jpg").map(::photo)) }
                assertEquals(listOf("https://upload.wikimedia.org/large.jpg"), kept.map { it.url })
                assertEquals(5, server.requests.size)
                // The repeated URL is not downloaded again, and the redirect is not followed.
                assertEquals(1, server.requests.count { it.path == "/large.jpg" })
                val id = kept.single().id
                assertTrue(id, Regex("web\\.w[a-z0-9]+\\.p1").matches(id))
                // The base reads the stored photo as a picture entry, and the drawing host decodes it at 1024 px wide with the strip of its site.
                val base = ContentBase("{}", dir) { error("No asset") }
                val entry = checkNotNull(base.entry(id))
                assertEquals("picture", entry.getString("kind"))
                assertEquals("commons.wikimedia.org", entry.getString("site"))
                assertEquals("https://commons.wikimedia.org/wiki/large.jpg", entry.getString("page"))
                val bitmap = checkNotNull(LibraryImages.load(base, id))
                assertEquals(1024, bitmap.width)
                assertTrue(bitmap.height > 768)
                assertEquals(0.5f to 0.5f, base.cover(id))
                assertEquals(listOf(id), base.named("- $id (picture): a photo").map { it.getString("id") })
            }
        } finally { dir.deleteRecursively() }
    }

    @Test fun aSlowPhotoStaysOutAndDoesNotDelayTheOthers() {
        val dir = File(context.cacheDir, "web-pictures-slow-${System.nanoTime()}")
        try {
            LoopbackServer { request, output ->
                if (request.path == "/slow.jpg") Thread.sleep(3_000)
                output.write(reply(200, "image/jpeg", image(800, 600))); output.flush()
            }.use { server ->
                val client = OkHttpClient()
                val store = WebPictures(dir) { url -> client.newCall(Request.Builder().url(server.url + url.toHttpUrl().encodedPath).build()).execute() }
                fun photo(name: String) = WebPicture("", "https://images.pexels.com/$name", "https://www.pexels.com/photo/$name", "pexels.com", name)
                val started = System.nanoTime()
                val kept = runBlocking { store.keep(listOf(photo("slow.jpg"), photo("fast.jpg")), withinMs = 1_000) }
                assertTrue((System.nanoTime() - started) / 1_000_000 < 2_500)
                assertEquals(listOf("https://images.pexels.com/fast.jpg"), kept.map { it.url })
                assertTrue(kept.single().id.endsWith(".p1"))
            }
        } finally { dir.deleteRecursively() }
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
