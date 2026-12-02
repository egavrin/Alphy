package com.alpha.assistant.cloud

import com.alpha.assistant.data.Source
import java.io.IOException
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.json.JSONArray
import org.json.JSONObject

/** The kind of values of a search (spec 7.2): facts get short passages, and a series (values over time, a ranking, a table) gets page text. */
internal enum class SearchKind { FACTS, SERIES }

/**
 * One web search: its text, the publication bounds of a dated query of the scheduled agent, the kind of values, and [fresh] for values that
 * change, such as prices, rates, scores, and news (spec 7.1).
 */
internal data class WebQuery(val query: String, val from: Instant? = null, val until: Instant? = null, val kind: SearchKind = SearchKind.FACTS,
    val fresh: Boolean = false) {
    /** A dated query keeps only a source with a publication time inside its bounds: a source with no date is dropped. */
    fun includes(source: Source): Boolean {
        if (from == null || until == null) return true
        val published = source.publishedAt?.let(Instant::parse) ?: return false
        return published >= from && published < until
    }
}

/** A photo of the web for the photo card of a screen (spec 7.6): its file, its page, the host of the page, and its alt text. */
data class WebPicture internal constructor(val url: String, val page: String, val site: String, val alt: String)

/** The sites of web photos: they give free licenses, and the page of each photo names its author (spec 7.6). */
internal val PICTURE_SITES = listOf("commons.wikimedia.org", "pexels.com", "pixabay.com", "unsplash.com")

/** The width of a web photo that the host asks for (Exa review, fix list item 1): 1280 px files often missed the download timeout. */
private const val PICTURE_WIDTH = 640
private val WIKIMEDIA_THUMB = Regex("""(/thumb/.+/)(\d+)px-([^/]+)$""")
/** The thumbnail widths that Wikimedia serves, largest first: it refuses another width with HTTP 400 (live check of 2026-12-01). */
private val WIKIMEDIA_WIDTHS = listOf(960, 500, 330, 250, 120)
private val PIXABAY_SIZE = Regex("""_(?:1280|1920|960_720)(\.(?:jpe?g|png))$""")
/** The candidates of one photo search: 8 photos download from at most this many, so a failed or small one gives its place to the next one. */
internal const val PHOTO_CANDIDATES = 16

/**
 * [found] with one URL for each photo, at most [PHOTO_CANDIDATES], in their order: a Wikimedia thumb under 200 px wide goes, because it is
 * under the smallest side of a photo (WebPictures), and of one Wikimedia file at two widths the widest thumb stays (the owner's phone, Alpha 39).
 * The original file of a thumb stays only with no thumb: it can be over the 2 MiB of a download.
 */
internal fun photoCandidates(found: List<WebPicture>): List<WebPicture> = found
    .filter { (wikimediaWidth(it.url) ?: Int.MAX_VALUE) >= 200 }
    .groupBy { photoKey(it.url) }.values.map { same -> same.maxBy { wikimediaWidth(it.url) ?: 0 } }
    .take(PHOTO_CANDIDATES)

private fun isWikimedia(url: String) = url.toHttpUrlOrNull()?.host.let { it == "upload.wikimedia.org" || it == "thumb.wikimedia.org" }
private fun wikimediaWidth(url: String) = if (isWikimedia(url)) url.toHttpUrlOrNull()?.encodedPath?.let(WIKIMEDIA_THUMB::find)?.groupValues?.get(2)?.toIntOrNull() else null
/** The file of a Wikimedia URL with no host, query, and thumb width, else the URL. */
private fun photoKey(url: String) = if (!isWikimedia(url)) url else url.toHttpUrlOrNull()!!.encodedPath.replace("/thumb/", "/").replace(Regex("""/\d+px-[^/]+$"""), "")

/**
 * [url] of a smaller file of the same photo, 640 px wide, where the URL form of its site has a width. A smaller thumb stays as it is. A Wikimedia
 * thumb gets the largest width of [WIKIMEDIA_WIDTHS] that is not over its own.
 */
internal fun smallerPicture(url: String): String {
    val parsed = url.toHttpUrlOrNull() ?: return url
    val path = parsed.encodedPath
    return when (parsed.host) {
        "upload.wikimedia.org", "thumb.wikimedia.org" -> parsed.newBuilder().encodedPath(path.replace(WIKIMEDIA_THUMB) { match ->
            // The largest served width that is not over the given one, so the thumbnail is never larger than its original.
            val given = match.groupValues[2].toLongOrNull() ?: Long.MAX_VALUE
            WIKIMEDIA_WIDTHS.firstOrNull { it <= given }?.let { match.groupValues[1] + "${it}px-" + match.groupValues[3] } ?: match.value
        }).build().toString()
        "images.pexels.com" -> parsed.newBuilder().query(null).addQueryParameter("auto", "compress").addQueryParameter("cs", "tinysrgb")
            .addQueryParameter("w", "$PICTURE_WIDTH").build().toString()
        "cdn.pixabay.com" -> parsed.newBuilder().encodedPath(path.replace(PIXABAY_SIZE, "_$PICTURE_WIDTH\$1")).build().toString()
        "images.unsplash.com", "plus.unsplash.com" -> parsed.newBuilder().removeAllQueryParameters("h").removeAllQueryParameters("dpr")
            .setQueryParameter("w", "$PICTURE_WIDTH").build().toString()
        else -> url
    }
}

/** The longest query of a search, in characters (spec 7.2). A longer query is cut at the last word boundary. */
internal const val MAX_WEB_QUERY = 300

/** The name of the search in a failure text, such as «Поиск Exa: ключ отклонён…» (FailureText.kt). */
internal const val EXA_NAME = "Поиск Exa"

private const val MAX_RESPONSE = 2 * 1024 * 1024
/** The longest excerpt of one source, in characters. */
private const val MAX_EXCERPT = 6000
/** The read timeout of each Exa call (spec 7.1). */
private const val EXA_TIMEOUT_MS = 10_000

/** [text] cut to [MAX_WEB_QUERY] characters at the last word boundary, with no broken surrogate pair. */
internal fun cutQuery(text: String): String {
    val trimmed = text.trim()
    if (trimmed.length <= MAX_WEB_QUERY) return trimmed
    val head = trimmed.take(MAX_WEB_QUERY + 1)
    val space = head.lastIndexOf(' ')
    val cut = if (space > 0) head.take(space) else head.take(MAX_WEB_QUERY).let { if (it.last().isHighSurrogate()) it.dropLast(1) else it }
    return cut.trimEnd()
}

/**
 * The one web search of every chat provider (docs/superpowers/specs/2026-12-01-exa-search-design.md): Exa `/search` for a query and for
 * photos, and `/contents` for the links of the person. The key goes only to the Exa base of [endpoints], in `x-api-key`. It logs nothing.
 */
internal class ExaSearch(private val endpoints: Endpoints, onHttpCall: (() -> Unit)? = null) {
    private val http = CloudHttp(onHttpCall, EXA_TIMEOUT_MS)

    /**
     * The sources of [query]. Facts ask for 10 results with highlights and keep 6, a series asks for 6 with page text and keeps 4. A result whose
     * URL is in [shown] (an earlier source of the chat) comes after the new ones (spec 7.3).
     */
    suspend fun search(key: String, query: WebQuery, session: CloudSession, shown: Set<String> = emptySet()): List<Source> {
        val series = query.kind == SearchKind.SERIES
        val contents = if (series) JSONObject().put("text", JSONObject().put("maxCharacters", MAX_EXCERPT))
            else JSONObject().put("highlights", JSONObject().put("maxCharacters", 800))
        if (query.fresh) contents.put("maxAgeHours", 24)
        val body = JSONObject().put("query", query.query).put("type", "auto").put("numResults", if (series) 6 else 10).put("contents", contents)
        query.from?.let { body.put("startPublishedDate", it.toString()) }
        query.until?.let { body.put("endPublishedDate", it.toString()) }
        val results = post("/search", key, body, session).optJSONArray("results") ?: throw invalidReply()
        val usable = results.objects().mapNotNull(::source).distinctBy { it.url }
        if (results.length() > 0 && usable.isEmpty())
            throw CloudFailure("search_no_usable_results", "Search returned no usable sources. Retry the search or ask without web sources.")
        val (known, fresh) = usable.filter(query::includes).partition { it.url.withoutFragment() in shown }
        return (fresh + known).take(if (series) 4 else 6)
    }

    /** The pages of [urls] as sources with their text (spec 7.5), and the URLs that Exa could not read. */
    suspend fun contents(key: String, urls: List<String>, session: CloudSession): Pair<List<Source>, List<String>> {
        val body = JSONObject().put("urls", JSONArray(urls)).put("text", JSONObject().put("maxCharacters", 8000)).put("livecrawlTimeout", 5000)
        val reply = post("/contents", key, body, session)
        val failed = reply.optJSONArray("statuses").objects().filter { it.optString("status") != "success" }.mapNotNull { it.opt("id") as? String }.toSet()
        val results = reply.optJSONArray("results").objects()
            .filter { (it.opt("id") as? String) !in failed && (it.opt("url") as? String) !in failed && (it.opt("text") as? String)?.isNotBlank() == true }
            .mapNotNull { result -> source(result)?.let { result to it } }
        // The id of a result is the asked URL, and its url can be the final address (a slash, www, a redirect): a page is read by either one.
        val asked = results.flatMap { (result, _) -> listOfNotNull(result.opt("id") as? String, result.opt("url") as? String) }.mapTo(HashSet()) { it.withoutFragment() }
        return results.map { it.second }.distinctBy { it.url } to urls.filter { it.withoutFragment() !in asked }
    }

    /**
     * Up to 8 photos for [query] from the free-license sites (spec 7.6): the structured `images` output, then the image links of the results.
     */
    suspend fun pictures(key: String, query: String, session: CloudSession): List<WebPicture> {
        val images = JSONObject().put("type", "array").put("x-exa-image-references", true)
            .put("description", "Up to 8 photos of the thing that the query names, best first.")
        val schema = JSONObject().put("type", "object").put("properties", JSONObject().put("images", images)).put("required", JSONArray().put("images"))
        val body = JSONObject().put("query", cutQuery(query)).put("type", "auto").put("numResults", 10)
            .put("includeDomains", JSONArray(PICTURE_SITES)).put("outputSchema", schema)
            .put("contents", JSONObject().put("extras", JSONObject().put("imageLinks", 8)))
        val reply = post("/search", key, body, session)
        val structured = reply.optJSONObject("output")?.optJSONObject("content")?.optJSONArray("images").objects().mapNotNull { image ->
            picture(image.opt("imageUrl"), image.opt("pageUrl"), image.opt("alt") ?: image.opt("sourceTitle"))
        }
        val linked = reply.optJSONArray("results").objects().flatMap { result ->
            val links = listOfNotNull(result.opt("image")) + result.optJSONObject("extras")?.optJSONArray("imageLinks").let { array ->
                if (array == null) emptyList() else (0 until array.length()).mapNotNull(array::opt)
            }
            links.mapNotNull { picture(it, result.opt("url"), result.opt("title")) }
        }
        return photoCandidates((structured + linked).distinctBy { it.url })
    }

    private fun picture(url: Any?, page: Any?, alt: Any?): WebPicture? {
        if (url !is String || page !is String || !url.startsWith("https://") || !validSourceUrl(url) || !validSourceUrl(page)) return null
        val site = URI(page).host?.removePrefix("www.") ?: return null
        if (PICTURE_SITES.none { site == it || site.endsWith(".$it") }) return null
        return WebPicture(smallerPicture(url), page, site, (alt as? String)?.trim()?.take(160).orEmpty())
    }

    /** One result as a source (spec 7.1), or null when its URL is not usable. */
    private fun source(item: JSONObject): Source? {
        val url = item.opt("url") as? String ?: return null
        if (!validSourceUrl(url)) return null
        val host = URI(url).host
        val title = (item.opt("title") as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: host
        val highlights = item.optJSONArray("highlights").let { array -> if (array == null) emptyList() else (0 until array.length()).mapNotNull { array.opt(it) as? String } }
        val summary = highlights.filter { it.isNotBlank() }.ifEmpty { listOfNotNull((item.opt("text") as? String)?.takeIf { it.isNotBlank() }) }
            .distinct().joinToString("\n").take(MAX_EXCERPT)
        val icon = (item.opt("favicon") as? String)?.takeIf { it.startsWith("https://") && validSourceUrl(it) }
        // WebQuery.includes parses the stored value again, so only a parsed instant is stored.
        val published = (item.opt("publishedDate") as? String)?.let { date ->
            runCatching { Instant.parse(date) }.recoverCatching { LocalDate.parse(date.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant() }.getOrNull()?.toString()
        }
        return Source(title.take(300), url, summary, host, icon, published)
    }

    /**
     * Sends one request on a child session of [parent], so two calls of one request can run at the same time, and reads its JSON reply of at
     * most 2 MiB. A 429 with a Retry-After of 2 s or less gets one retry.
     */
    private suspend fun post(path: String, key: String, body: JSONObject, parent: CloudSession): JSONObject {
        var retried = false
        while (true) {
            val session = parent.child()
            var connection: HttpURLConnection? = null
            try {
                connection = http.open(endpoints.checkedExa() + path, mapOf("x-api-key" to key, "Accept" to "application/json"),
                    "application/json", body.utf8(), session)
                val status = connection.responseCode
                if (status == 429 && !retried) {
                    val wait = connection.getHeaderField("Retry-After")?.trim()?.toLongOrNull()
                    if (wait != null && wait in 0..2) {
                        retried = true
                        session.detach(connection)
                        connection = null
                        delay(wait * 1000)
                        continue
                    }
                }
                if (status !in 200..299) throw exaFailure(status)
                val bytes = connection.inputStream.use { readBounded(it, MAX_RESPONSE + 1) }
                if (bytes.size > MAX_RESPONSE) throw CloudFailure("search_response", "The Exa reply exceeds its size limit.", EXA_NAME)
                parent.checkActive(currentCoroutineContext())
                return try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { throw invalidReply() }
            } catch (failure: CloudFailure) {
                throw failure
            } catch (failure: IOException) {
                // A stop disconnects the request, so its IOException reports the stop.
                parent.checkActive(currentCoroutineContext())
                if (failure is SocketTimeoutException) throw CloudFailure("timeout", "Exa did not answer in time.", EXA_NAME)
                throw CloudFailure("network", "The Exa connection failed.", EXA_NAME)
            } finally {
                connection?.let(session::detach)
            }
        }
    }
}

/** The failure of an Exa status (spec 7.1). The texts come from the code (FailureText.kt) with the name of the search. */
internal fun exaFailure(status: Int): CloudFailure = when (status) {
    401, 403 -> CloudFailure("auth", "$EXA_NAME: key rejected.", EXA_NAME)
    402 -> CloudFailure("quota", "$EXA_NAME: no credit.", EXA_NAME)
    429 -> CloudFailure("rate_limit", "$EXA_NAME: rate limit.", EXA_NAME)
    in 500..599 -> CloudFailure("unavailable", "$EXA_NAME: unavailable.", EXA_NAME)
    else -> CloudFailure("http_$status", "$EXA_NAME: HTTP $status.", EXA_NAME)
}

private fun invalidReply() = CloudFailure("search_response", "The Exa reply is not valid.", EXA_NAME)

/** The address with no fragment, such as #page=16 of a file. */
internal fun String.withoutFragment() = substringBefore('#')

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(this::optJSONObject)
