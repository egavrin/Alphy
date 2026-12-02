package com.alpha.assistant.semantic

import android.content.Context
import android.content.res.Resources
import android.util.Log
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import kotlin.math.sqrt
import com.alpha.assistant.tools.three.ThreeSceneWebView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject

/** The pictures that the template prompt gets for one request (stage 6, S1 and S3). */
internal const val LIBRARY_CANDIDATES = 24
/** The stored screens that the prompt gets for one request beside the pictures (content base plan, C1.5). A sound comes only with its picture (C2). */
internal const val LIBRARY_SCREENS = 8
/** The longest wait of a template call for its candidates (S4): a later search gives the call the elements only. */
internal const val LIBRARY_WAIT_MS = 150L
/** The stored 3D scenes among the views of one request, and the ready screens among them (views plan, stage 1, R4). */
internal const val LIBRARY_SCENES = 3
internal const val LIBRARY_VIEW_SCREENS = 3

/**
 * One entry of the content base (content/catalog.json, ContentBase): its id, its kind, its names and other words in each language, its one line
 * (in English, else its first line), the ids of its parts, and the id of the sound of a picture, else "".
 */
internal data class LibraryEntry(val id: String, val kind: String, val names: List<String>, val words: List<String>, val line: String, val parts: List<String>,
    val sound: String = "", val country: String = "") {
    /** The text that the embedding model reads for this entry: its names, its line, and its other words. */
    val document: String by lazy { (names + line + words).joinToString(". ") }
    /** The stems of each name and of each other word, made once: a search of a base of 10000 entries makes none (C1.6). */
    val nameStems: List<Set<String>> by lazy { names.map(::stems) }
    val wordStems: List<Set<String>> by lazy { words.map(::stems) }

    companion object {
        /** The entries of a catalog JSON text {entries: [...]}, as content/catalog.json and the test fixtures hold them. */
        fun parse(text: String): List<LibraryEntry> {
            val list = JSONObject(text).getJSONArray("entries")
            return List(list.length()) { of(list.getJSONObject(it)) }
        }

        /** The entry of one catalog item. */
        fun of(one: JSONObject): LibraryEntry {
            fun texts(value: Any?): List<String> = when (value) {
                is JSONArray -> List(value.length()) { value.get(it) }.flatMap(::texts)
                is JSONObject -> value.keys().asSequence().toList().sorted().flatMap { texts(value.get(it)) }
                is String -> listOf(value)
                else -> emptyList()
            }
            // The line of the candidate line of kit/prompt.js: its English line, else its first line.
            val line = when (val value = one.opt("line")) {
                is JSONObject -> value.optString("en").ifEmpty { value.keys().asSequence().firstOrNull()?.let(value::optString).orEmpty() }
                else -> one.optString("line")
            }
            val parts = one.optJSONArray("parts")?.let { array -> List(array.length()) { array.getJSONObject(it).getString("id") } }.orEmpty()
            return LibraryEntry(one.getString("id"), one.optString("kind", "picture"), texts(one.opt("names")), texts(one.opt("words")), line, parts,
                one.optString("sound"), one.optString("country"))
        }
    }
}

/**
 * The candidates of one search and their source (fix list 4, K4): [VECTORS] for the ranked list of the embedding model, [WORDS] for the word
 * match alone, and [NONE] for no candidate. [mark] is the detail of the trace mark library_candidates, with no name and no request text.
 */
internal data class LibraryFound(val entries: List<LibraryEntry>, val source: String) {
    val mark: String get() = "${entries.size} ${if (entries.isEmpty()) NONE else source}"
    /** The candidates of a screen call: a template cannot hold a stored scene (views spec 7.2). */
    fun withoutScenes(): LibraryFound = if (entries.none { it.kind == SCENE }) this else copy(entries = entries.filter { it.kind != SCENE })
    /** The views of the request, best first: at most [LIBRARY_SCENES] stored scenes and [LIBRARY_VIEW_SCREENS] ready screens (views spec 7.2). */
    val views: List<LibraryEntry> get() {
        val taken = HashMap<String, Int>()
        return entries.filter { it.kind == SCENE || it.kind == "screen" }
            .filter { (taken.merge(it.kind, 1, Int::plus) ?: 0) <= if (it.kind == SCENE) LIBRARY_SCENES else LIBRARY_VIEW_SCREENS }
    }

    companion object {
        const val VECTORS = "vectors"
        const val WORDS = "words"
        const val NONE = "none"
        const val SCENE = "scene"
        val EMPTY = LibraryFound(emptyList(), NONE)
    }
}

/** A started search (fix list 4, K1): the ranked list of the vectors, and the word match, which needs no model and is ready at once. */
internal class LibraryQuery(val search: Deferred<LibraryFound>, val words: Deferred<LibraryFound>)

/** The vectors of the search: the embedding model of the app (SemanticRuntime), or a fake of a test. A failure is SemanticUnavailable. */
internal interface LibraryVectors {
    /** The vectors of each piece of a request. */
    suspend fun query(text: String): List<FloatArray>
    suspend fun documents(texts: List<String>): List<FloatArray>
}

/**
 * The search of the ready objects for a request (stage 6, S1 to S5): the cosine of EmbeddingGemma vectors and a word match of the names and other
 * words, with no model call. The vectors of the entries are kept in [store] with the vector [signature] of the model, so a new model makes new
 * vectors (S2). With no model, the search is the word match only.
 */
internal class LibrarySearch(
    private val entries: List<LibraryEntry>,
    private val vectors: LibraryVectors?,
    private val store: File?,
    private val signature: String = VECTOR_SIGNATURE,
    private val countries: Map<String, List<Set<String>>> = emptyMap(),
    private val region: () -> String = { Resources.getSystem().configuration.locales[0]?.country?.lowercase().orEmpty() },
    /** True when this device runs a three.js scene. With false, a search lists no scene (views spec 7.2). */
    private val scenesRun: () -> Boolean = ThreeSceneWebView::available,
) {
    private val lock = Mutex()
    /**
     * [scenesRun] once it is known. Its check loads the WebView for 0.1 to 0.3 s, so only [warm] and the ranked search make it, never the word
     * match, which a template call waits for at most [LIBRARY_WAIT_MS]. A word match before the check lists no scene.
     */
    @Volatile private var sceneSupport: Boolean? = null
    private fun knowSceneSupport(): Boolean = sceneSupport ?: scenesRun().also { sceneSupport = it }
    private var known: Map<String, FloatArray>? = null
    /** The number of entry vectors that the model made in this process: a test reads it to see that old vectors were not used. */
    @Volatile internal var made = 0

    /**
     * The best entries for [request], best first: [count] pictures and [LIBRARY_SCREENS] stored screens, all scored
     * entries with the model, the matched entries with no model.
     */
    suspend fun candidates(request: String, count: Int = LIBRARY_CANDIDATES): List<LibraryEntry> = found(request, count).entries

    /** The word match alone, with no model: the entries whose names or other words are in [request], best first (K1). With [scenes], the stored scenes too. */
    fun words(request: String, count: Int = LIBRARY_CANDIDATES, scenes: Boolean = false): List<LibraryEntry> {
        val stems = stems(request)
        val shortName = if (stems.isEmpty()) normalizedName(request) else ""
        val permitted = permitted(request, stems, shortName)
        val match = FloatArray(entries.size)
        for (index in permitted) match[index] = matchScore(stems, entries[index], shortName)
        return capped(permitted.filter { match[it] > 0f }.sortedByDescending { match[it] }.map(entries::get), count, scenes)
    }

    /**
     * True when the base has a picture of [request] (spec 7.6): all words of a name of a picture stand in the request, as «покажи флейту» names
     * the flute. Then the screen gets no web photos. The ranked list of the vectors is no test of this: it always has candidates.
     */
    fun hasPicture(request: String): Boolean {
        val stems = stems(request)
        return entries.any { it.kind == "picture" && it.nameStems.any(stems::matchesPhrase) }
    }

    /**
     * The views whose name stands in [request], in the order of [found] (next-step design 5, I2): an idea of a next step opens a ready view only
     * when it names that view.
     */
    suspend fun named(request: String): List<LibraryEntry> {
        val stems = stems(request)
        val ids = entries.filter { it.nameStems.any(stems::matchesPhrase) }.mapTo(HashSet()) { it.id }
        return if (ids.isEmpty()) emptyList() else found(request, scenes = true).views.filter { it.id in ids }
    }

    /** Starts the search of [request] in [scope] and its word match beside it: the caller waits for them with [within]. */
    fun query(request: String, scope: CoroutineScope): LibraryQuery =
        LibraryQuery(scope.async { found(request, scenes = true) }, scope.async { LibraryFound(words(request, scenes = true), LibraryFound.WORDS) })

    /** [candidates] with their source: the vectors, or the word match when the model is unavailable. With [scenes], the stored scenes too. */
    suspend fun found(request: String, count: Int = LIBRARY_CANDIDATES, scenes: Boolean = false): LibraryFound {
        if (scenes) knowSceneSupport()
        val stems = stems(request)
        val shortName = if (stems.isEmpty()) normalizedName(request) else ""
        val permitted = permitted(request, stems, shortName)
        // The scores stand in arrays by the place of each entry: a map by an entry hashes all its names, and a search of 10000 entries took 230 ms (C1.6).
        val cosine = try {
            vectors?.let { model ->
                val query = model.query(request).map(::unit)
                val document = documentVectors(model)
                FloatArray(entries.size).also { score ->
                    for (index in permitted) {
                        score[index] = document[entries[index].document]?.let { vector -> query.maxOfOrNull { dot(it, vector) } } ?: 0f
                    }
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: SemanticUnavailable) {
            null
        }
        if (cosine == null) return LibraryFound(words(request, count, scenes), LibraryFound.WORDS)
        for (index in permitted) cosine[index] += MATCH_WEIGHT * matchScore(stems, entries[index], shortName)
        return LibraryFound(capped(permitted.sortedByDescending { cosine[it] }.map(entries::get), count, scenes), LibraryFound.VECTORS)
    }

    private fun permitted(request: String, stems: Set<String>, shortName: String): List<Int> {
        val terms = countryStems(request)
        val named = countries.filterValues { names -> names.any { it.isNotEmpty() && terms.containsAll(it) } }.keys
        val allowed = named.ifEmpty { setOf(region()) }
        return entries.indices.filter { index ->
            val entry = entries[index]
            entry.country.isEmpty() || entry.country in allowed ||
                entry.nameStems.any(stems::matchesPhrase) || entry.hasWholeName(shortName)
        }
    }

    /** Makes the check of the scenes and the vectors of the entries now, so the first request does not wait for them (S5: the voice mode starts it). */
    suspend fun warm() {
        knowSceneSupport()
        val model = vectors ?: return
        try { documentVectors(model) } catch (error: CancellationException) { throw error } catch (_: SemanticUnavailable) {}
    }

    /**
     * The entries of [ranked] in their order, at most [pictures] pictures and the cap of each other kind. A scene counts only with [scenes] on a
     * device that runs scenes, and a scene that failed in this app run counts no more (views spec 7.4).
     */
    private fun capped(ranked: List<LibraryEntry>, pictures: Int, scenes: Boolean = false): List<LibraryEntry> {
        val taken = HashMap<String, Int>()
        val sceneCap = if (scenes && sceneSupport == true) LIBRARY_SCENES else 0
        val cap = { kind: String -> when (kind) { "picture" -> pictures; "screen" -> LIBRARY_SCREENS; LibraryFound.SCENE -> sceneCap; else -> 0 } }
        return ranked.filter { entry -> !(entry.kind == LibraryFound.SCENE && entry.id in failedScenes) && (taken.merge(entry.kind, 1, Int::plus) ?: 0) <= cap(entry.kind) }
    }

    private suspend fun documentVectors(model: LibraryVectors): Map<String, FloatArray> = lock.withLock {
        val texts = entries.mapTo(LinkedHashSet()) { it.document }
        val have = (known ?: withContext(Dispatchers.IO) { read() }).filterKeys { it in texts }
        val missing = texts.filter { it !in have }
        if (missing.isEmpty()) return@withLock have.also { known = it }
        val fresh = missing.zip(model.documents(missing).map(::unit)).toMap()
        made += fresh.size
        (have + fresh).also { all ->
            known = all
            withContext(Dispatchers.IO) { write(all) }
        }
    }

    /** The stored vectors, or none for a file of another signature, another dimension, or no file (S2). */
    private fun read(): Map<String, FloatArray> = try {
        store?.takeIf { it.isFile }?.let { file ->
            DataInputStream(file.inputStream().buffered()).use { input ->
                if (input.readUTF() != signature) return emptyMap()
                val count = input.readInt()
                buildMap {
                    repeat(count) {
                        val text = input.readUTF()
                        put(text, unit(FloatArray(input.readInt()) { input.readFloat() }))
                    }
                }
            }
        }.orEmpty()
    } catch (_: IOException) {
        emptyMap()
    }

    private fun write(all: Map<String, FloatArray>) {
        val file = store ?: return
        try {
            val partial = File(file.parentFile, file.name + ".partial")
            DataOutputStream(partial.outputStream().buffered()).use { output ->
                output.writeUTF(signature)
                output.writeInt(all.size)
                for ((text, vector) in all) {
                    output.writeUTF(text)
                    output.writeInt(vector.size)
                    vector.forEach(output::writeFloat)
                }
            }
            if (!partial.renameTo(file)) partial.delete()
        } catch (_: IOException) {
            Log.w("AlphyLibrary", "vectors not saved")
        }
    }

    companion object {
        /** The weight of a word match against the cosine: a name or a word of the request lifts its entry above the entries that only resemble it. */
        private const val MATCH_WEIGHT = 0.15f
        @Volatile private var instance: LibrarySearch? = null
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        /** The scenes that failed to open in this app run: no search lists them again (views spec 7.4). */
        val failedScenes: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** The search of the content base (ContentBase) with the embedding model of the app, made once. */
        fun get(context: Context): LibrarySearch = instance ?: synchronized(this) {
            instance ?: run {
                val app = context.applicationContext
                val runtime = SemanticRuntime.get(app)
                val model = object : LibraryVectors {
                    override suspend fun query(text: String) = runtime.queries(text)
                    override suspend fun documents(texts: List<String>) = runtime.documents(texts)
                }
                val base = ContentBase.get(app)
                LibrarySearch(base.entries.map(LibraryEntry::of), model, File(app.noBackupFilesDir, "library-vectors.bin"), countries = base.countries)
            }.also { instance = it }
        }

        /** A test sets the search of its own catalog, and null gives the search of the app again. */
        @androidx.annotation.VisibleForTesting fun use(search: LibrarySearch?) { synchronized(this) { instance = search } }

        /** Starts the load of the model and the vectors of the catalog (S5). */
        fun warm(context: Context) { scope.launch { get(context).warm() } }

        /** Starts the search of [request] and its word match: the caller waits for them with [within]. The catalog is read off the caller's thread. */
        fun start(context: Context, request: String): LibraryQuery {
            val search = scope.async { get(context) }
            return LibraryQuery(scope.async { search.await().found(request, scenes = true) },
                scope.async { LibraryFound(search.await().words(request, scenes = true), LibraryFound.WORDS) })
        }

        /**
         * The candidates of [query] when its search is ready within [wait] ms, else its word match (K1): the embedding model loads for seconds
         * after the start of the voice mode, and a template call never waits longer than [wait] for its search (S4).
         */
        suspend fun within(query: LibraryQuery?, wait: Long = LIBRARY_WAIT_MS): LibraryFound {
            suspend fun ready(found: Deferred<LibraryFound>) = withTimeoutOrNull(wait) {
                try { found.await() } catch (error: CancellationException) { throw error } catch (_: Exception) { null }
            }
            return query?.let { ready(it.search) ?: ready(it.words) } ?: LibraryFound.EMPTY
        }
    }
}

private val WORD_SEPARATOR = Regex("[^\\p{L}\\p{N}]+")
private fun normalizedName(text: String): String = text.lowercase().replace(WORD_SEPARATOR, " ").trim()
private fun LibraryEntry.hasWholeName(name: String): Boolean = name.isNotEmpty() && names.any { normalizedName(it) == name }

private fun stems(text: String, minimum: Int): Set<String> =
    text.lowercase().split(WORD_SEPARATOR).filter { it.length >= minimum }.map { it.take(5) }.toSet()

/** The word stems of a text: each word of 3 or more letters, cut to 5 letters, so a Russian word matches in each case form. */
internal fun stems(text: String): Set<String> = stems(text, 3)
internal fun countryStems(text: String): Set<String> = stems(text, 1)

private fun Set<String>.matchesPhrase(phrase: Set<String>): Boolean = phrase.isNotEmpty() && containsAll(phrase)

/** The word match of an entry: 1 for each name with all its stems in the request, 0.5 for each such other word. */
private fun matchScore(request: Set<String>, entry: LibraryEntry, shortName: String): Float {
    val score = entry.nameStems.count(request::matchesPhrase) + 0.5f * entry.wordStems.count(request::matchesPhrase)
    return if (score == 0f && entry.country.isNotEmpty() && entry.hasWholeName(shortName)) 1f else score
}

/** The vector of length 1 in the direction of [vector], or the zero vector as it is. */
private fun unit(vector: FloatArray): FloatArray {
    var sum = 0.0
    for (value in vector) sum += value * value
    if (sum == 0.0) return vector
    val scale = (1 / sqrt(sum)).toFloat()
    return FloatArray(vector.size) { vector[it] * scale }
}

/** The cosine of two unit vectors (unit), 0 for vectors of two sizes. */
private fun dot(left: FloatArray, right: FloatArray): Float {
    if (left.size != right.size) return 0f
    var sum = 0f
    for (index in left.indices) sum += left[index] * right[index]
    return sum
}
