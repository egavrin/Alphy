package com.alpha.assistant.store

import java.io.File
import java.io.IOException
import java.io.InterruptedIOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONObject

/** A failure of the store client: [kind] is network, timeout, http_STATUS, json, hash, or size. It never reaches the stage. */
internal class StoreFailure(val kind: String) : IOException(kind)

/**
 * The client of the Content Store (A3, contract `2026-12-07-lessons-store-contract.md`) at [base], a URL that [StoreAddress] checked. It sends
 * no key and follows no redirect. [pack] has 2 s to connect and 3 s in all, [file] 8 s. A file is kept in [cache] by its SHA-256 and never read
 * twice. Each failure of [pack] gives null, so the turn goes on as without a store.
 */
internal class ContentStoreClient(private val base: String, private val cache: File) {
    /** The kind of the last failure of [pack], or null after a good pack. */
    @Volatile var lastFailure: String? = null; private set

    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(CONNECT_MS, TimeUnit.MILLISECONDS).build()
    private val packClient = client.newBuilder().callTimeout(PACK_MS, TimeUnit.MILLISECONDS).build()
    private val fileClient = client.newBuilder().callTimeout(FILE_MS, TimeUnit.MILLISECONDS).build()
    private val mapClient = client.newBuilder().callTimeout(MAP_MS, TimeUnit.MILLISECONDS).build()

    init { require(StoreAddress.base(base) == base) { "The store address is not checked" } }

    /** The pack of [question] in [lang], or null for a failure of any kind ([lastFailure] names it). */
    suspend fun pack(question: String, lang: String, limit: Int = LIMIT): StorePack? = try {
        val body = JSONObject().put("q", question).put("lang", lang).put("limit", limit).toString().toRequestBody(JSON)
        val bytes = call(packClient, Request.Builder().url("$base/api/lesson/pack").post(body).header("Accept", "application/json").build(), MAX_PACK)
        (try { StorePack.parse(bytes.decodeToString()) } catch (_: Exception) { throw StoreFailure("json") }).also { lastFailure = null }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: IOException) {
        lastFailure = (failure as? StoreFailure)?.kind ?: "network"
        null
    }

    /** The cached file of [hash], read from the store once. Throws [StoreFailure] for a bad hash, a size over [MAX_FILE], or a transport failure. */
    suspend fun file(hash: String): File {
        if (!HASH.matches(hash)) throw StoreFailure("hash")
        val kept = File(cache, hash)
        if (kept.isFile) return kept
        val bytes = call(fileClient, Request.Builder().url("$base/api/files/$hash").get().build(), MAX_FILE)
        if (sha256(bytes) != hash) throw StoreFailure("hash")
        return withContext(Dispatchers.IO) {
            cache.mkdirs()
            // A temp file and a rename, so a stop in the write leaves no part of a file under its hash.
            val temp = File.createTempFile(hash, ".part", cache)
            try { temp.writeBytes(bytes); if (!temp.renameTo(kept) && !kept.isFile) throw StoreFailure("network") } finally { temp.delete() }
            kept
        }
    }

    /** An answer of the map with its ETag. */
    class Tagged(val json: String, val etag: String)

    /**
     * The land of [topic] in [lang] (`GET /api/land`, knowledge map plan R1), or null when it did not change since [etag] (304). Throws
     * [StoreFailure] for a failure of any kind, as [file].
     */
    suspend fun land(topic: String, lang: String, etag: String?): Tagged? =
        tagged(base.toHttpUrl().newBuilder().addPathSegments("api/land").addQueryParameter("topic", topic).addQueryParameter("lang", lang).build(), etag)

    /** The world in [lang] (`GET /api/world`), or null when it did not change since [etag] (304). Throws [StoreFailure] as [land]. */
    suspend fun world(lang: String, etag: String?): Tagged? =
        tagged(base.toHttpUrl().newBuilder().addPathSegments("api/world").addQueryParameter("lang", lang).build(), etag)

    private suspend fun tagged(url: HttpUrl, etag: String?): Tagged? {
        val request = Request.Builder().url(url).get().header("Accept", "application/json").apply { etag?.let { header("If-None-Match", it) } }.build()
        val body = fetch(mapClient, request, MAX_MAP)
        val bytes = body.bytes ?: return null
        return Tagged(bytes.decodeToString(), body.etag.orEmpty())
    }

    /** The files of one view, in their order: at most [MAX_FILE] each and [MAX_VIEW] in all by their stated size, checked before a request. */
    suspend fun files(files: List<StorePack.File>): List<File> {
        if (files.any { it.bytes !in 0..MAX_FILE } || files.sumOf { it.bytes } > MAX_VIEW) throw StoreFailure("size")
        return files.map { file(it.hash) }
    }

    /** The body of one call of at most [limit] bytes (the bytes that come, not the stated length). A status other than 2xx is http_STATUS. */
    private suspend fun call(client: OkHttpClient, request: Request, limit: Int): ByteArray =
        fetch(client, request, limit).bytes ?: throw StoreFailure("http_304")

    /** The body of one answer and its ETag. The bytes are null for 304, the answer to a request with If-None-Match. */
    private class Body(val bytes: ByteArray?, val etag: String?)

    private suspend fun fetch(client: OkHttpClient, request: Request, limit: Int): Body =
        // One more try after a connection failure: a kept connection that the store or the path closed ends a call with
        // "unexpected end of stream" (seen on a phone on 2026-12-08). The calls of the store only read.
        try { once(client, request, limit) } catch (failure: StoreFailure) { throw failure } catch (cancel: CancellationException) { throw cancel }
        catch (failure: IOException) {
            android.util.Log.w("AlphyStore", "call again after ${failure.javaClass.simpleName}: ${failure.message}")
            try { once(client, request, limit) } catch (again: StoreFailure) { throw again } catch (_: IOException) { throw StoreFailure("network") }
        }

    private suspend fun once(client: OkHttpClient, request: Request, limit: Int): Body = client.newCall(request).await().use { response ->
        if (response.code == 304 && request.header("If-None-Match") != null) return@use Body(null, response.header("ETag"))
        if (response.code !in 200..299) throw StoreFailure("http_${response.code}")
        withContext(Dispatchers.IO) {
            val source = response.body.source()
            try { source.request(limit + 1L) } catch (_: InterruptedIOException) { throw StoreFailure("timeout") }
            if (source.buffer.size > limit) throw StoreFailure("size")
            Body(source.buffer.readByteArray(), response.header("ETag"))
        }
    }

    private suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
        continuation.invokeOnCancellation { cancel() }
        enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(if (e is InterruptedIOException) StoreFailure("timeout") else e)
            override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, late, _ -> late.close() }
        })
    }

    companion object {
        const val CONNECT_MS = 2_000L
        const val PACK_MS = 3_000L
        /** The question of the pack that warms the store when the voice mode starts (one subject). */
        const val WARM = "урок"
        const val FILE_MS = 8_000L
        /** The time of a land or world request in all. */
        const val MAP_MS = 5_000L
        const val LIMIT = 12
        const val MAX_FILE = 2 * 1024 * 1024
        const val MAX_VIEW = 12L * 1024 * 1024
        private const val MAX_PACK = 2 * 1024 * 1024
        private const val MAX_MAP = 2 * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val HASH = Regex("[0-9a-f]{64}")

        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
