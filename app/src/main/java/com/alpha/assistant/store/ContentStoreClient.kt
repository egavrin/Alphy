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
import org.json.JSONArray
import org.json.JSONObject

/** A failure of the store client: [kind] is network, timeout, http_STATUS, json, hash, or size. It never reaches the stage. */
internal class StoreFailure(val kind: String) : IOException(kind)

/**
 * The client of the Content Store (A3, contract `2026-12-07-lessons-store-contract.md`) at [base], a URL that [StoreAddress] checked. Each
 * request reads [key] and sends it in the header x-api-key, or no such header for null. It follows no redirect, so the key goes only to [base]. [pack] has 2 s to connect and 3 s in all, [file] 8 s. A file is kept in [cache] by its SHA-256 and never read
 * twice. Each failure of [pack] and [course] gives null, so the turn goes on as without a store.
 */
internal class ContentStoreClient(private val base: String, private val cache: File, private val key: () -> String? = { null }) {
    /** The kind of the last failure of [pack] or [course], or null after a good answer. */
    @Volatile var lastFailure: String? = null; private set

    private val client = OkHttpClient.Builder().followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
        .connectTimeout(CONNECT_MS, TimeUnit.MILLISECONDS)
        .addInterceptor { chain -> chain.proceed(key()?.let { chain.request().newBuilder().header("x-api-key", it).build() } ?: chain.request()) }.build()
    private val packClient = client.newBuilder().callTimeout(PACK_MS, TimeUnit.MILLISECONDS).build()
    private val fileClient = client.newBuilder().callTimeout(FILE_MS, TimeUnit.MILLISECONDS).build()
    private val mapClient = client.newBuilder().callTimeout(MAP_MS, TimeUnit.MILLISECONDS).build()

    init { require(StoreAddress.base(base) == base) { "The store address is not checked" } }

    /** The pack of [question] in [lang], or null for a failure of any kind ([lastFailure] names it). */
    suspend fun pack(question: String, lang: String, limit: Int = LIMIT): StorePack? =
        post("lesson/pack", JSONObject().put("q", question).put("lang", lang).put("limit", limit), StorePack::parse)

    /** The pack of exactly the subjects [ids] in their order. The store leaves out an id with no steps. Null as [pack] of a question. */
    suspend fun pack(ids: List<String>, lang: String): StorePack? =
        post("lesson/pack", JSONObject().put("ids", JSONArray(ids)).put("lang", lang), StorePack::parse)

    /**
     * The course of the theme in the words [q], or of the topic id [topic] (exactly one of them), for the [age]. Null with no [lastFailure]
     * when the store has no course for it, and null as [pack] for a failure.
     */
    suspend fun course(lang: String, age: Int, q: String? = null, topic: String? = null, lessons: Int = LESSONS): StoreCourse? {
        require((q == null) != (topic == null)) { "A course needs a question or a topic" }
        return post("course", JSONObject().put("q", q).put("topic", topic).put("lang", lang).put("age", age).put("lessons", lessons), StoreCourse::parse)
    }

    /** The search of the store (`POST /api/$FIND`): the answer for [query] in [lang] for the [age], with results of [kinds]. Null as [pack] for a failure. */
    suspend fun find(query: String, lang: String, age: Int, kinds: List<String>, limit: Int = FINDS): String? =
        post(FIND, JSONObject().put("query", query).put("lang", lang).put("age", age).put("kinds", JSONArray(kinds)).put("limit", limit)) { JSONObject(it); it }

    /** The material of the subjects and steps [ids] (`POST /api/contents`), at most [CONTENTS]. Null as [pack] for a failure. */
    suspend fun contents(ids: List<String>, lang: String, age: Int): String? =
        post("contents", JSONObject().put("ids", JSONArray(ids)).put("lang", lang).put("age", age)) { JSONObject(it); it }

    private suspend fun <T> post(path: String, body: JSONObject, parse: (String) -> T): T? = try {
        val request = Request.Builder().url("$base/api/$path").post(body.toString().toRequestBody(JSON)).header("Accept", "application/json").build()
        val bytes = call(packClient, request, MAX_PACK)
        (try { parse(bytes.decodeToString()) } catch (_: Exception) { throw StoreFailure("json") }).also { lastFailure = null }
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (failure: IOException) {
        lastFailure = (failure as? StoreFailure)?.kind ?: "network"
        // The pack and the course of one request run beside each other, so the line names its own call.
        android.util.Log.w("AlphyStore", "$path failed: $lastFailure")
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
        /** The path of the search. A store before the search contract answers another request there, with an error status. */
        const val FIND = "find"
        /** The results of each kind of a search, and the most ids of one read of contents. */
        const val FINDS = 8
        const val CONTENTS = 12
        /** The lessons of a course request. */
        const val LESSONS = 10
        const val MAX_FILE = 2 * 1024 * 1024
        const val MAX_VIEW = 12L * 1024 * 1024
        private const val MAX_PACK = 2 * 1024 * 1024
        private const val MAX_MAP = 2 * 1024 * 1024
        private val JSON = "application/json; charset=utf-8".toMediaType()
        private val HASH = Regex("[0-9a-f]{64}")

        fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
    }
}
