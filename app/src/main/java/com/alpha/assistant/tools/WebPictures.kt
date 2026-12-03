package com.alpha.assistant.tools

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.alpha.assistant.cloud.WebPicture
import com.alpha.assistant.ui.publicHttpsClient
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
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
/** The most photo sets that the folder keeps (photo card plan, R3). */
internal const val MAX_PHOTO_SETS = 200
/** The photos of one card. */
private const val MAX_PHOTOS = 8
private const val INDEX = "index.json"
// No call of a screen waits for a photo, so a slow download only adds its photo later.
private val pictureClient = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .callTimeout(6_000, TimeUnit.MILLISECONDS).build()

/**
 * One web photo of a photo card: its source and its JPEG, at most 1024 px on its long side, which its set stores. It holds no decoded picture:
 * the card decodes the shown photo and the next one at its own size (photoBitmap), so a card of 8 photos does not hold 8 pictures of 3 MB.
 */
internal class WebPhoto(val picture: WebPicture, val jpeg: ByteArray)

/** The folder of the photo sets of the tool store [toolStore] (photo card plan, R3): one set for each screen, named by its tool id. */
internal fun photoDir(context: Context, toolStore: String) = File(context.filesDir, "web-photos/$toolStore")

/**
 * The web photos of the photo card of a spoken screen (spec 7.6, photo card plan R2 and R3): the download of each photo that Exa found, and
 * the stored set of each screen in [dir]. [open] gives the reply of one photo URL, or null when the URL fails the rules of a public HTTPS
 * address (SourceIcon).
 */
internal class WebPictures(private val dir: File, private val open: suspend (String) -> Response? = ::publicPicture) {
    private val writes = Mutex()

    /**
     * The photos of [found] that download as an image of at most 2 MiB, not SVG, at least 200 px on each side, and with a new URL, at most 8, in
     * the order in which they decode. Each one is decoded to at most 1024 px on its long side. The downloads run and the good photos are at most
     * 8 together, in the order of [found]: a failed download gives its place to the next candidate, and no download starts after 8 photos are
     * good. A cancel of the collector stops each download.
     */
    fun downloads(found: List<WebPicture>): Flow<WebPhoto> = channelFlow {
        // A good photo keeps its place, and only a failed download gives its place back. The eighth good photo gives one place back too, so
        // the loop wakes and ends.
        val places = Semaphore(MAX_PHOTOS)
        val good = AtomicInteger()
        for (picture in found.distinctBy { it.url }) {
            places.acquire()
            if (good.get() >= MAX_PHOTOS) break
            launch {
                val photo = try { download(picture) } catch (cancel: kotlinx.coroutines.CancellationException) { places.release(); throw cancel }
                if (photo == null) places.release() else { if (good.incrementAndGet() == MAX_PHOTOS) places.release(); send(photo) }
            }
        }
    }.flowOn(Dispatchers.IO)

    /** Stores [photos] as the set of the screen [toolId], and keeps at most [MAX_PHOTO_SETS] sets: the oldest set goes first. */
    suspend fun save(toolId: String, photos: List<WebPhoto>) {
        val folder = folder(toolId) ?: return
        // The lock comes before the change of thread, so the saves of one screen write in the order of their calls: the last set wins.
        writes.withLock { withContext(Dispatchers.IO) {
            folder.mkdirs()
            val index = JSONArray()
            photos.forEachIndexed { number, photo ->
                val file = File(folder, "p${number + 1}.jpg")
                file.writeBytes(photo.jpeg)
                index.put(JSONObject().put("file", file.name).put("url", photo.picture.url).put("page", photo.picture.page)
                    .put("site", photo.picture.site).put("alt", photo.picture.alt))
            }
            // The index goes last, so it never names a file that is not written. Its time is the age of the set.
            File(folder, INDEX).writeText(index.toString())
            dir.listFiles(File::isDirectory).orEmpty().sortedByDescending { File(it, INDEX).lastModified() }.drop(MAX_PHOTO_SETS)
                .forEach { it.deleteRecursively() }
        } }
    }

    /** The stored set of the screen [toolId], or null when it has none. */
    suspend fun load(toolId: String): List<WebPhoto>? = withContext(Dispatchers.IO) {
        val folder = folder(toolId) ?: return@withContext null
        val index = try { JSONArray(File(folder, INDEX).readText()) } catch (_: Exception) { return@withContext null }
        List(index.length(), index::getJSONObject).mapNotNull { item ->
            val bytes = try { File(folder, item.getString("file")).readBytes() } catch (_: IOException) { return@mapNotNull null }
            // The bounds tell a picture from a broken file with no decode of its pixels.
            if (BitmapFactory.Options().apply { inJustDecodeBounds = true }.also { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, it) }.outWidth <= 0) return@mapNotNull null
            WebPhoto(WebPicture(item.getString("url"), item.getString("page"), item.getString("site"), item.optString("alt")), bytes)
        }.ifEmpty { null }
    }

    /** Deletes the stored set of the screen [toolId] (photo card plan, R3). */
    fun delete(toolId: String) { folder(toolId)?.deleteRecursively() }

    // A tool id is one name of the folder, never a path.
    private fun folder(toolId: String) = File(dir, toolId).takeIf { toolId.isNotEmpty() && toolId.all { it.isLetterOrDigit() || it == '-' || it == '_' } }

    /** The photo of [picture], or null when it breaks a rule of [downloads]. The log names the cause of each failed download. */
    private suspend fun download(picture: WebPicture): WebPhoto? {
        val failure = try {
            open(picture.url)?.use { response ->
                val body = response.body
                val type = body.contentType()
                when {
                    !response.isSuccessful -> "HTTP ${response.code}"
                    type?.type != "image" || type.subtype.startsWith("svg") -> "type $type"
                    body.contentLength() > MAX_PICTURE_BYTES || body.source().request(MAX_PICTURE_BYTES + 1) -> "over 2 MiB"
                    else -> return decoded(body.source().readByteArray())?.let { bitmap ->
                        WebPhoto(picture, ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()).also { bitmap.recycle() }
                    } ?: logFailure(picture, "under 200 px or no decode")
                }
            } ?: "no public HTTPS address, or no reply"
        } catch (cancel: kotlinx.coroutines.CancellationException) {
            throw cancel
        } catch (error: Exception) {
            error.javaClass.simpleName
        }
        return logFailure(picture, failure)
    }

    // The host of the photo only: the URL of a photo holds no data of the person, but the log needs no more.
    private fun logFailure(picture: WebPicture, cause: String): WebPhoto? = null.also { Log.i("AlphyPhotos", "photo failed: $cause, ${picture.site}") }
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
        .also { if (it !== bitmap) bitmap.recycle() }
}

/**
 * The picture of [photo] for a box of [width] x [height] px that it covers (a crop): the smallest power-of-two step down of the JPEG that
 * still covers the box on both sides, or null when it does not decode.
 */
internal fun photoBitmap(photo: WebPhoto, width: Int, height: Int): Bitmap? {
    val bytes = photo.jpeg
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (bounds.outWidth / (sample * 2) >= width.coerceAtLeast(1) && bounds.outHeight / (sample * 2) >= height.coerceAtLeast(1)) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

/** The reply of [url] from a public HTTPS address with no redirect, or null (SourceIcon rules). */
private suspend fun publicPicture(url: String): Response? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    // The log names which of the two causes it was: the kind of the failure and the host only, never the path of the photo.
    val client = publicHttpsClient(parsed, pictureClient) ?: return null.also { Log.i("AlphyPhotos", "no public address, ${parsed.host}") }
    // Wikimedia refuses the default client name with HTTP 403 (live check of 2026-12-01). The name holds no data of the person.
    return client.newCall(Request.Builder().url(parsed).header("Accept-Encoding", "identity").header("User-Agent", "Alphy (Android)").build())
        .await { Log.i("AlphyPhotos", "no reply: ${it.javaClass.simpleName}, ${parsed.host}") }
}

/** The reply of this call, or null on a network failure, which [failed] gets. A cancel cancels the call, and a reply that comes after the cancel is closed. */
internal suspend fun Call.await(failed: (IOException) -> Unit = {}): Response? = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) { if (!call.isCanceled()) failed(e); continuation.resume(null) }
        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, late, _ -> late?.close() }
    })
}
