package com.alpha.assistant.voice

import android.util.JsonReader
import android.util.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.InputStreamReader

/**
 * The tokenizer of a Hugging Face `tokenizer.json` with a BPE model, as the Python `tokenizers` library encodes it (local decision model,
 * L1). It reads the parts that the file declares and supports only these: added tokens with no strip and no normalization, a `Replace`
 * normalizer (or a `Sequence` of them, or none), a `Metaspace` pre-tokenizer, a BPE model with byte fallback and an optional fused unknown
 * token, and a `TemplateProcessing` post-processor. Any other declaration fails the read, so a changed file cannot give other ids silently.
 */
internal class BpeTokenizer private constructor(
    /** The added tokens by their first character, longest first: they match on the raw text before the normalizer. */
    private val added: Map<Char, List<Pair<String, Int>>>,
    private val normalize: (String) -> String,
    private val replacement: String,
    private val prepend: String,
    private val split: Boolean,
    /** The id of each token of one code point, and of each byte token `<0xNN>`. */
    private val chars: HashMap<Int, Int>,
    private val bytes: IntArray,
    private val unk: Int,
    private val fuseUnk: Boolean,
    private val merges: MergeTable,
    /** The post-processor for one text: a special token id, or -1 for the text. */
    private val single: IntArray,
) {
    /** The ids of [text]. With [special], the post-processor adds its special tokens (the decision rows place them themselves). */
    fun encode(text: String, special: Boolean = false): IntArray {
        val out = IdList()
        var start = 0
        var i = 0
        while (i < text.length) {
            val hit = added[text[i]]?.firstOrNull { text.startsWith(it.first, i) }
            if (hit == null) { i++; continue }
            if (start < i) segment(text.substring(start, i), start == 0, out)
            out.add(hit.second)
            i += hit.first.length
            start = i
        }
        if (start < text.length) segment(text.substring(start), start == 0, out)
        val ids = out.toArray()
        if (!special) return ids
        val full = IdList()
        for (part in single) if (part >= 0) full.add(part) else ids.forEach(full::add)
        return full.toArray()
    }

    /** The id of the token [token]: an added token or a token of one character. */
    fun id(token: String): Int = added[token.firstOrNull() ?: error("empty token")]?.firstOrNull { it.first == token }?.second
        ?: token.takeIf { it.codePointCount(0, it.length) == 1 }?.let { chars[it.codePointAt(0)] } ?: error("no token $token")

    /** The normalizer and the Metaspace pre-tokenizer on one stretch between added tokens, then BPE on each word. */
    private fun segment(raw: String, first: Boolean, out: IdList) {
        var text = normalize(raw).replace(" ", replacement)
        if ((prepend == "always" || prepend == "first" && first) && !text.startsWith(replacement)) text = replacement + text
        if (!split) { word(text, out); return }
        var from = 0
        var at = text.indexOf(replacement, 1)
        while (at >= 0) {
            if (at > from) word(text.substring(from, at), out)
            from = at
            at = text.indexOf(replacement, at + replacement.length)
        }
        if (from < text.length) word(text.substring(from), out)
    }

    /**
     * BPE on one word: one symbol for each code point (its token, else its UTF-8 byte tokens, else the unknown token), then the merge of the
     * lowest rank, the leftmost on a tie, until no merge applies. shortcut: each merge scans the word (quadratic in the word length); the
     * words of a decision row are short, so a heap is not needed until a word of thousands of characters is common.
     */
    private fun word(text: String, out: IdList) {
        val symbols = IdList()
        var i = 0
        while (i < text.length) {
            val point = text.codePointAt(i)
            i += Character.charCount(point)
            val id = chars[point]
            if (id != null) { symbols.add(id); continue }
            val utf8 = String(Character.toChars(point)).toByteArray(Charsets.UTF_8)
            if (utf8.all { bytes[it.toInt() and 0xFF] >= 0 }) { utf8.forEach { symbols.add(bytes[it.toInt() and 0xFF]) }; continue }
            if (!(fuseUnk && symbols.size > 0 && symbols[symbols.size - 1] == unk)) symbols.add(unk)
        }
        while (symbols.size > 1) {
            var best = -1
            var bestRank = Int.MAX_VALUE
            for (k in 0 until symbols.size - 1) {
                val rank = merges.rank(symbols[k], symbols[k + 1])
                if (rank in 0 until bestRank) { bestRank = rank; best = k }
            }
            if (best < 0) break
            symbols.merge(best, merges.merged(symbols[best], symbols[best + 1]))
        }
        for (k in 0 until symbols.size) out.add(symbols[k])
    }

    companion object {
        /** Reads a tokenizer.json with a streaming reader: the vocabulary and the merges stay out of a JSON tree. */
        fun read(input: InputStream): BpeTokenizer = JsonReader(InputStreamReader(input.buffered(1 shl 16), Charsets.UTF_8)).use { reader ->
            var addedTokens: JSONArray? = null
            var normalizer: Any? = null
            var preTokenizer: Any? = null
            var postProcessor: Any? = null
            var vocab: HashMap<String, Int>? = null
            val mergeTexts = ArrayList<String>()
            var mergeTable: MergeTable? = null
            val modelKeys = JSONObject()
            reader.beginObject()
            while (reader.hasNext()) when (reader.nextName()) {
                "added_tokens" -> addedTokens = readValue(reader) as JSONArray
                "normalizer" -> normalizer = readValue(reader)
                "pre_tokenizer" -> preTokenizer = readValue(reader)
                "post_processor" -> postProcessor = readValue(reader)
                "model" -> {
                    reader.beginObject()
                    while (reader.hasNext()) when (val key = reader.nextName()) {
                        "vocab" -> vocab = HashMap<String, Int>(1 shl 19).also { map ->
                            reader.beginObject()
                            while (reader.hasNext()) map[reader.nextName()] = reader.nextInt()
                            reader.endObject()
                        }
                        "merges" -> {
                            reader.beginArray()
                            while (reader.hasNext()) mergeTexts += if (reader.peek() == JsonToken.BEGIN_ARRAY) {
                                reader.beginArray(); val pair = reader.nextString() + " " + reader.nextString(); reader.endArray(); pair
                            } else reader.nextString()
                            reader.endArray()
                        }
                        else -> modelKeys.put(key, readValue(reader))
                    }
                    reader.endObject()
                    val words = checkNotNull(vocab) { "no vocab" }
                    mergeTable = MergeTable(mergeTexts.size).apply {
                        mergeTexts.forEachIndexed { rank, text ->
                            val parts = text.split(' ')
                            check(parts.size == 2) { "merge $rank has ${parts.size} parts" }
                            val a = checkNotNull(words[parts[0]]) { "merge $rank" }
                            val b = checkNotNull(words[parts[1]]) { "merge $rank" }
                            put(a, b, rank, checkNotNull(words[parts[0] + parts[1]]) { "merge $rank" })
                        }
                    }
                    mergeTexts.clear()
                }
                else -> reader.skipValue()
            }
            reader.endObject()
            build(checkNotNull(vocab), checkNotNull(mergeTable), modelKeys, addedTokens ?: JSONArray(), normalizer, preTokenizer, postProcessor)
        }

        private fun build(vocab: HashMap<String, Int>, merges: MergeTable, model: JSONObject, addedTokens: JSONArray, normalizer: Any?,
            preTokenizer: Any?, postProcessor: Any?): BpeTokenizer {
            check(model.optString("type") == "BPE") { "model ${model.opt("type")}" }
            check(model.isNull("dropout")) { "dropout" }
            check(model.optString("continuing_subword_prefix").let { model.isNull("continuing_subword_prefix") || it.isEmpty() }) { "subword prefix" }
            check(model.optString("end_of_word_suffix").let { model.isNull("end_of_word_suffix") || it.isEmpty() }) { "word suffix" }
            check(!model.optBoolean("ignore_merges", false)) { "ignore_merges" }
            check(model.optBoolean("byte_fallback", false)) { "no byte fallback" }
            val unk = checkNotNull(vocab[model.getString("unk_token")]) { "unk token" }
            val added = HashMap<Char, MutableList<Pair<String, Int>>>()
            for (i in 0 until addedTokens.length()) {
                val token = addedTokens.getJSONObject(i)
                check(!token.optBoolean("normalized") && !token.optBoolean("lstrip") && !token.optBoolean("rstrip") && !token.optBoolean("single_word")) {
                    "added token ${token.getInt("id")}"
                }
                val content = token.getString("content")
                added.getOrPut(content[0]) { ArrayList() } += content to token.getInt("id")
            }
            added.values.forEach { list -> list.sortByDescending { it.first.length } }
            val (replacement, prepend, split) = metaspace(preTokenizer)
            val chars = HashMap<Int, Int>(1 shl 15)
            for ((token, id) in vocab) if (token.isNotEmpty() && token.codePointCount(0, token.length) == 1) chars[token.codePointAt(0)] = id
            val bytes = IntArray(256) { vocab[String.format(java.util.Locale.ROOT, "<0x%02X>", it)] ?: -1 }
            return BpeTokenizer(added, normalizer(normalizer), replacement, prepend, split, chars, bytes, unk, model.optBoolean("fuse_unk"),
                merges, single(postProcessor, added))
        }

        private fun normalizer(spec: Any?): (String) -> String {
            if (spec == null || spec == JSONObject.NULL) return { it }
            spec as JSONObject
            return when (spec.getString("type")) {
                "Replace" -> {
                    val pattern = checkNotNull(spec.getJSONObject("pattern").optString("String").takeIf { spec.getJSONObject("pattern").has("String") }) { "regex pattern" }
                    val content = spec.getString("content");
                    { text: String -> text.replace(pattern, content) }
                }
                "Sequence" -> spec.getJSONArray("normalizers").let { list -> (0 until list.length()).map { normalizer(list.get(it)) } }
                    .let { steps -> { text: String -> steps.fold(text) { t, step -> step(t) } } }
                else -> error("normalizer ${spec.getString("type")}")
            }
        }

        private fun metaspace(spec: Any?): Triple<String, String, Boolean> {
            spec as JSONObject
            check(spec.getString("type") == "Metaspace") { "pre-tokenizer ${spec.getString("type")}" }
            val prepend = if (spec.has("prepend_scheme")) spec.getString("prepend_scheme")
                else if (spec.optBoolean("add_prefix_space", true)) "always" else "never"
            check(prepend in setOf("always", "first", "never")) { "prepend $prepend" }
            return Triple(spec.getString("replacement"), prepend, spec.optBoolean("split", true))
        }

        private fun single(spec: Any?, added: Map<Char, List<Pair<String, Int>>>): IntArray {
            if (spec == null || spec == JSONObject.NULL) return intArrayOf(-1)
            spec as JSONObject
            check(spec.getString("type") == "TemplateProcessing") { "post-processor ${spec.getString("type")}" }
            val template = spec.getJSONArray("single")
            return IntArray(template.length()) { i ->
                val part = template.getJSONObject(i)
                if (part.has("Sequence")) -1 else spec.getJSONObject("special_tokens").getJSONObject(part.getJSONObject("SpecialToken").getString("id"))
                    .getJSONArray("ids").getInt(0)
            }.also { ids -> ids.filter { it >= 0 }.forEach { id -> check(added.values.any { list -> list.any { it.second == id } }) { "special id $id" } } }
        }

        /** A small JSON value as org.json objects. */
        private fun readValue(reader: JsonReader): Any = when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> JSONObject().also { o -> reader.beginObject(); while (reader.hasNext()) o.put(reader.nextName(), readValue(reader)); reader.endObject() }
            JsonToken.BEGIN_ARRAY -> JSONArray().also { a -> reader.beginArray(); while (reader.hasNext()) a.put(readValue(reader)); reader.endArray() }
            JsonToken.STRING -> reader.nextString()
            JsonToken.NUMBER -> reader.nextString().let { it.toLongOrNull() ?: it.toDouble() }
            JsonToken.BOOLEAN -> reader.nextBoolean()
            else -> { reader.nextNull(); JSONObject.NULL }
        }
    }
}

/** The merges as an open-addressing table from a pair of ids to its rank and the id of the merged token. */
private class MergeTable(count: Int) {
    private val size = Integer.highestOneBit(maxOf(4, count * 2)) shl 1
    private val keys = LongArray(size) { -1L }
    private val ranks = IntArray(size)
    private val ids = IntArray(size)

    /** A later merge of the same pair replaces the earlier one, as the HashMap of the reference library does. */
    fun put(a: Int, b: Int, rank: Int, id: Int) {
        val key = key(a, b)
        var slot = slot(key)
        while (keys[slot] != -1L && keys[slot] != key) slot = (slot + 1) and (size - 1)
        keys[slot] = key; ranks[slot] = rank; ids[slot] = id
    }

    /** The rank of the merge of [a] and [b], or -1. */
    fun rank(a: Int, b: Int): Int = find(a, b).let { if (it < 0) -1 else ranks[it] }
    fun merged(a: Int, b: Int): Int = ids[find(a, b)]

    private fun find(a: Int, b: Int): Int {
        val key = key(a, b)
        var slot = slot(key)
        while (true) {
            val stored = keys[slot]
            if (stored == key) return slot
            if (stored == -1L) return -1
            slot = (slot + 1) and (size - 1)
        }
    }

    private fun key(a: Int, b: Int) = (a.toLong() shl 32) or (b.toLong() and 0xFFFFFFFFL)
    private fun slot(key: Long) = ((key * -0x61c8864680b583ebL) ushr 40).toInt() and (size - 1)
}

/** A growing list of ids. */
private class IdList {
    private var data = IntArray(16)
    var size = 0; private set
    operator fun get(i: Int) = data[i]
    fun add(id: Int) { if (size == data.size) data = data.copyOf(size * 2); data[size++] = id }
    /** Replaces the ids at [at] and [at] + 1 with [id]. */
    fun merge(at: Int, id: Int) { data[at] = id; System.arraycopy(data, at + 2, data, at + 1, size - at - 2); size-- }
    fun toArray(): IntArray = data.copyOf(size)
}
