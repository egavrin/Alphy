package com.alpha.assistant.semantic

import android.content.Context
import android.content.res.AssetManager
import android.util.Log
import androidx.annotation.VisibleForTesting
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONException
import org.json.JSONObject

/**
 * The content base of the app (content/GUIDE.md): the index that `bun content/build.js` copies to the assets (content/catalog.json, format
 * [FORMAT]) and the files of its entries. The kit gets the entries that a text names with each compile (AppFileCompiler), the search ranks
 * them (LibrarySearch), and LibraryImages draws their pictures.
 */
internal class ContentBase(catalog: String, private val web: File? = null, private val files: (String) -> InputStream) {
    /** Each entry of the index, in the order of the ids. A catalog of another format version gives no entry. */
    val entries: List<JSONObject>
    val countries: Map<String, List<Set<String>>>
    private val byName: Map<String, JSONObject>
    private val present = ConcurrentHashMap<String, Boolean>()
    private val texts = ConcurrentHashMap<String, String>()

    init {
        val json = try { JSONObject(catalog) } catch (_: JSONException) { JSONObject() }
        val supported = json.optInt("format") == FORMAT
        val list = json.optJSONArray("entries")
        countries = (if (supported) json.optJSONObject("countries") else null)?.let { names ->
            names.keys().asSequence().associateWith { code ->
                val words = names.getJSONArray(code)
                List(words.length()) { countryStems(words.getString(it)) }
            }
        }.orEmpty()
        val all = if (supported && list != null) List(list.length(), list::getJSONObject) else {
            Log.w(TAG, "the content index has no entries of format $FORMAT")
            emptyList()
        }
        entries = all
        // An entry by its id, by its short name, and by the id of a moved object of Alpha 26 (AREA.NAME, such as body.heart): a stored app
        // draws its picture by that id, because a stored app runs its stored definition. An id wins over each short name.
        byName = buildMap {
            for (entry in all) entry.optString("alias").takeIf { it.isNotEmpty() }?.let { alias ->
                put(alias, entry)
                put("${entry.getString("id").substringBefore('.')}.$alias", entry)
            }
            for (entry in all) put(entry.getString("id"), entry)
        }
    }

    /** The entry of [name]: an id, a short name, the id of a moved object of Alpha 26, or the id of a stored web photo (WebPictures). */
    fun entry(name: String): JSONObject? = byName[name] ?: webEntry(name)

    // The web photos of each tag, read once from the index of their folder. A tag with no index has none.
    private val webTags = ConcurrentHashMap<String, Map<String, JSONObject>>()

    private fun webEntry(name: String): JSONObject? {
        val folder = web ?: return null
        val tag = WEB_ID.matchEntire(name)?.groupValues?.get(1) ?: return null
        return webTags.getOrPut(tag) {
            val list = try { JSONObject(File(folder, "$tag/$WEB_INDEX").readText()).getJSONArray("entries") } catch (_: Exception) { return null }
            List(list.length(), list::getJSONObject).associateBy { it.getString("id") }
        }[name]
    }

    /**
     * The id of the ready picture whose name in some language is [name], with case and the spaces at its ends ignored, or null (C5 of
     * docs/superpowers/specs/2026-11-30-style-system-design.md): a list or a comparison shows it as the sign of a thing. Of two pictures of one
     * name, the first of the index wins. A picture whose file the base cannot open is none.
     */
    fun pictureNamed(name: String): String? = pictures[name.trim().lowercase()]?.takeIf(::opens)?.getString("id")

    private val pictures: Map<String, JSONObject> by lazy {
        buildMap {
            for (entry in this@ContentBase.entries) if (entry.optString("kind") == PICTURE && entry.has("file")) entry.optJSONObject("names")?.let { names ->
                for (language in names.keys()) names.optJSONArray(language)?.let { list -> repeat(list.length()) { putIfAbsent(list.getString(it).trim().lowercase(), entry) } }
            }
        }
    }

    /** The asset path of the file of the entry of [name], or null for an entry with no file, such as a vector figure. */
    fun filePath(name: String): String? = entry(name)?.optJSONObject("file")?.optString("path")?.takeIf { it.isNotEmpty() }?.let { "content/$it" }

    /** The bytes of the file at [path], or null when the base cannot open it. */
    fun open(path: String): InputStream? = try {
        if (web != null && path.startsWith(WEB_PATH)) File(web, path.removePrefix(WEB_PATH)).inputStream() else files(path)
    } catch (_: IOException) { null }

    /**
     * The point of an opaque picture that stays in view when it covers the large picture card, as fractions of its width and height, or null for
     * a cut-out picture with alpha and for each other entry. The center is the default.
     */
    fun cover(name: String): Pair<Float, Float>? {
        val entry = entry(name) ?: return null
        entry.optJSONObject("file")?.takeUnless { it.optBoolean("alpha", true) } ?: return null
        val focus = entry.optJSONArray("focus")
        return if (focus != null && focus.length() == 2) focus.getDouble(0).toFloat() to focus.getDouble(1).toFloat() else 0.5f to 0.5f
    }

    /**
     * The entries that [task] and [texts] name, as the kit takes them (kit/src/library.js useEntries): an id or a short name in quotes, or an
     * id with no quotes, such as a candidate line of a task. An entry whose file the base cannot open is left out, so the kit gives the fault of a missing
     * picture and the repair draws it in another way.
     */
    fun named(task: String?, vararg texts: String?): List<JSONObject> {
        val found = (listOf(task) + texts).filterNotNull().flatMap(::namesIn).toSet().mapNotNull(::entry).distinct().filter(::opens)
        // A screen that a reply or a plan names goes to the kit with the text of its file, and with the entries that this text names, so a
        // taken screen draws its pictures (content base plan, C3.2). A screen that only a candidate line of [task] names gets no text, so
        // each compile and frame of a call does not carry the files of all candidate screens.
        val taken = texts.filterNotNull().flatMap(::namesIn).mapNotNull(::entry).map { it.getString("id") }.toSet()
        val screens = found.filter { it.optString("kind") == SCREEN }.map { if (it.getString("id") in taken) withText(it) else it }
        val drawn = screens.flatMap { namesIn(it.optString("text")) }.toSet().mapNotNull(::entry).filter { it.optString("kind") != SCREEN && opens(it) }
        val shown = (found.filter { it.optString("kind") != SCREEN } + screens + drawn).distinctBy { it.getString("id") }
        // The sound of a named picture goes with it, so the kit gives a sound button only for a sound whose file opens (content base plan, C2.2).
        val sounds = shown.mapNotNull { it.optString("sound").takeIf(String::isNotEmpty)?.let(::entry) }.filter { it.optString("kind") == SOUND && opens(it) }
        return (shown + sounds).distinctBy { it.getString("id") }
    }

    private fun namesIn(text: String) = (ID.findAll(text) + QUOTED.findAll(text)).map { it.groupValues[1] }.toList()

    /** A copy of the screen [entry] with the text of its file as text (kit/src/compile.js takeOf). A file that does not open gives the entry as it is. */
    private fun withText(entry: JSONObject): JSONObject {
        val path = filePath(entry.getString("id")) ?: return entry
        val text = texts.getOrPut(path) { open(path)?.use { it.readBytes().decodeToString() } ?: return entry }
        return JSONObject(entry.toString()).put("text", text)
    }

    private fun opens(entry: JSONObject): Boolean {
        val path = filePath(entry.getString("id")) ?: return true
        return present.getOrPut(path) { open(path)?.use { true } ?: false }
    }

    companion object {
        /** The format version of content/catalog.json that the app reads (content/build.js FORMAT). */
        const val FORMAT = 1
        private const val SCREEN = "screen"
        private const val SOUND = "sound"
        private const val PICTURE = "picture"
        private const val CATALOG = "content/catalog.json"
        private const val TAG = "AlphyContent"
        private val ID = Regex("\\b([a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*\\.[a-z][a-z0-9_]*)\\b")
        private val QUOTED = Regex("\"([a-z][a-z0-9_]*(?:\\.[a-z][a-z0-9_]*)?)\"")
        /** The index file of the web photos of one tag (WebPictures). */
        const val WEB_INDEX = "index.json"
        private const val WEB_PATH = "content/web/"
        private val WEB_ID = Regex("web\\.(w[a-z0-9]{1,20})\\.p[1-8]")
        @Volatile private var instance: ContentBase? = null

        /** The folder of the stored web photos of the app (spec 7.6). */
        fun webDir(context: Context) = File(context.applicationContext.filesDir, "web-pictures")

        /** The content base of the assets of the app, read once. */
        // shortcut: the first caller (the search warm, a compile, or a picture decode on Dispatchers.IO) reads the index on its own thread and
        // blocks the others: a few ms for the base of today (31 KB) and 0.5 s for 10,000 entries. Warm it at app start before the base grows.
        fun get(context: Context): ContentBase = instance ?: synchronized(this) {
            instance ?: of(context.applicationContext.assets, webDir(context)).also { instance = it }
        }

        /** The base of the index and the files of [assets], and the web photos of [web]. */
        fun of(assets: AssetManager, web: File? = null): ContentBase =
            ContentBase(try { assets.open(CATALOG).use { it.readBytes().decodeToString() } } catch (_: IOException) { "{}" }, web, assets::open)

        /** Sets the base of the process: a device test gives the test base of the kit (kit/test/fixtures/content). Null reads the assets again. */
        @VisibleForTesting fun use(base: ContentBase?) { synchronized(this) { instance = base } }
    }
}
