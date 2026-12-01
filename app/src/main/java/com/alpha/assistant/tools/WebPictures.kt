package com.alpha.assistant.tools

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.ui.publicHttpsClient
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject

private const val MAX_PICTURE_BYTES = 2L * 1024 * 1024
private const val MAX_PICTURE_SIDE = 1024
private const val MIN_PICTURE_SIDE = 200
private val pictureClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .callTimeout(2_500, TimeUnit.MILLISECONDS).build()

/**
 * The web photos of a spoken screen (spec 7.6): the host downloads each photo that Exa found, keeps the fitting ones, and stores them as entries of
 * the content base (ContentBase web entries), so the kit and the drawing host take them as base pictures and a reopened screen draws them.
 * [open] gives the reply of one photo URL, or null when the URL fails the rules of a public HTTPS address (SourceIcon).
 */
internal class WebPictures(private val dir: File, private val open: suspend (String) -> Response? = ::publicPicture) {
    private val downloads = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /**
     * The photos of [found] that download as an image of at most 2 MiB, not SVG, at least 200 px on each side, and with a new URL, at most 8, with
     * their ids web.TAG.p1 to web.TAG.p8. Each one is decoded to at most 1024 px on its long side and stored with its site name drawn under it.
     * Only the photos that are decoded within [withinMs] stay.
     */
    suspend fun keep(found: List<WebPicture>, withinMs: Long = Long.MAX_VALUE): List<WebPicture> {
        val tag = "w" + UUID.randomUUID().toString().replace("-", "").take(10)
        val folder = File(dir, tag)
        // The downloads are outside the scope of the call, so a slow one stops at its call timeout and never delays the kept photos.
        val running = found.distinctBy { it.url }.take(8).map { picture -> downloads.async { picture to download(picture.url) } }
        withTimeoutOrNull(withinMs.coerceAtLeast(1)) { running.awaitAll() }
        running.filterNot { it.isCompleted }.forEach { it.cancel() }
        val kept = running.filter { it.isCompleted && !it.isCancelled }.mapNotNull { done -> done.await().let { (picture, bitmap) -> bitmap?.let { picture to it } } }
        if (kept.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            folder.mkdirs()
            val entries = JSONArray()
            val pictures = kept.mapIndexed { index, (picture, bitmap) ->
                val id = "web.$tag.p${index + 1}"
                val shown = captioned(bitmap, picture.site)
                File(folder, "p${index + 1}.jpg").outputStream().use { shown.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                entries.put(entry(id, picture, "web/$tag/p${index + 1}.jpg", shown.width, shown.height))
                picture.copy(id = id)
            }
            // The index goes last, so the base never names a file that is not written.
            File(folder, ContentBase.WEB_INDEX).writeText(JSONObject().put("entries", entries).toString())
            pictures
        }
    }

    /** The decoded picture of [url], or null when it breaks a rule of [keep]. */
    private suspend fun download(url: String): Bitmap? = try {
        open(url)?.use { response ->
            val body = response.body
            val type = body.contentType()
            if (!response.isSuccessful || type?.type != "image" || type.subtype.startsWith("svg") || body.contentLength() > MAX_PICTURE_BYTES) return@use null
            val source = body.source()
            if (source.request(MAX_PICTURE_BYTES + 1)) return@use null
            decoded(source.readByteArray())
        }
    } catch (cancel: kotlinx.coroutines.CancellationException) {
        throw cancel
    } catch (_: Exception) {
        null
    }

    private fun entry(id: String, picture: WebPicture, path: String, width: Int, height: Int): JSONObject {
        val name = picture.alt.ifBlank { picture.site }
        return JSONObject().put("id", id).put("kind", "picture").put("names", JSONObject().put("en", JSONArray().put(name)))
            .put("line", JSONObject().put("en", "$name (a photo of ${picture.site})")).put("site", picture.site).put("page", picture.page)
            .put("box", JSONArray().put(100).put(100.0 * height / width))
            .put("file", JSONObject().put("path", path).put("width", width).put("height", height).put("alpha", false))
    }
}

/** The bitmap of [bytes] with its long side at most 1024 px, or null for a picture under 200 px on a side or one that does not decode. */
internal fun decoded(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (minOf(bounds.outWidth, bounds.outHeight) < MIN_PICTURE_SIDE) return null
    var sample = 1
    while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_PICTURE_SIDE) sample *= 2
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample }) ?: return null
    val scale = MAX_PICTURE_SIDE.toFloat() / maxOf(bitmap.width, bitmap.height)
    return if (scale >= 1f) bitmap else Bitmap.createScaledBitmap(bitmap, (bitmap.width * scale).toInt(), (bitmap.height * scale).toInt(), true)
}

/** [bitmap] with a dark strip under it that names [site]: each screen and card that draws the photo shows its source (spec 7.6). */
private fun captioned(bitmap: Bitmap, site: String): Bitmap {
    val strip = maxOf(28, bitmap.width / 18)
    val out = Bitmap.createBitmap(bitmap.width, bitmap.height + strip, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(out)
    canvas.drawColor(Color.rgb(32, 33, 36))
    canvas.drawBitmap(bitmap, 0f, 0f, null)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = strip * 0.6f; typeface = Typeface.DEFAULT; textAlign = Paint.Align.CENTER }
    // A screen box crops a photo at its center (cover), so the name is in the center, not at the left edge (live check of 2026-12-01).
    canvas.drawText(site, bitmap.width / 2f, bitmap.height + strip * 0.72f, paint)
    return out
}

/** The reply of [url] from a public HTTPS address with no redirect, or null (SourceIcon rules). */
private suspend fun publicPicture(url: String): Response? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    val client = publicHttpsClient(parsed, pictureClient) ?: return null
    return client.newCall(Request.Builder().url(parsed).header("Accept-Encoding", "identity").build()).await()
}

/** The reply of this call, or null on a network failure. A cancel cancels the call. */
internal suspend fun Call.await(): Response? = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resume(null)
        override fun onResponse(call: Call, response: Response) = continuation.resume(response)
    })
}
