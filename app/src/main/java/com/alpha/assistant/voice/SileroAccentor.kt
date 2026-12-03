package com.alpha.assistant.voice

import android.content.res.AssetManager
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.exp

/**
 * The stress accentor of the Silero package (models/accentor.py, AccentorNgram, with put_stress, put_yo, and
 * stress_single_vowel on). It puts «+» before the stressed vowel of each word and «ё» where the model is sure. The data is
 * silero/accentor.bin and silero/accentor_ngrams.txt (tools/silero/export.py). The homograph model of the package is not here.
 * This port follows the code of the Silero package, so it is under the license of that model, CC BY-NC-SA 4.0 (assets/licenses/silero-models.txt).
 */
internal class SileroAccentor(assets: AssetManager) {
    private class Layer(val rows: Int, val cols: Int, val weight: FloatArray, val bias: FloatArray)

    private val grams = HashMap<String, Int>(180_000)
    private val dim: Int
    private val table: FloatArray
    private val stress: List<Layer>
    private val yo: List<Layer>
    private val exceptions = HashMap<String, IntArray>()

    init {
        assets.open("silero/accentor_ngrams.txt").bufferedReader().useLines { lines -> lines.forEachIndexed { i, gram -> grams[gram] = i } }
        val data = ByteBuffer.wrap(assets.open("silero/accentor.bin").use { it.readBytes() }).order(ByteOrder.LITTLE_ENDIAN)
        check(ByteArray(4).also(data::get).decodeToString() == "SACC" && data.int == 1) { "Unknown accentor data" }
        val count = data.int
        dim = data.int
        val scale = data.float
        val zero = data.float
        check(count == grams.size) { "The accentor n-grams do not match its table" }
        // The package keeps the table as integer codes: weight = scale * (code - zero point), in float32.
        table = FloatArray(count * dim) { scale * (data.get().toFloat() - zero) }
        fun layers() = List(4) {
            val rows = data.int
            val cols = data.int
            Layer(rows, cols, FloatArray(rows * cols) { data.float }, FloatArray(rows) { data.float })
        }
        stress = layers()
        yo = layers()
        repeat(data.int) {
            val word = ByteArray(data.int).also(data::get).decodeToString()
            exceptions[word] = intArrayOf(data.int, data.int)
        }
    }

    /** The n-grams of «<word>» of lengths 1 to the word length + 3 (models.modules.word_ngrams with min_len 1). */
    private fun ngrams(word: String): List<String> {
        val text = "<$word>"
        val out = mutableListOf<String>()
        for (n in 1..word.length + 3) for (i in 0..text.length - n) out += text.substring(i, i + n)
        if (word.isEmpty()) out += word
        return out
    }

    /** The probabilities of the stress classes and the ё classes of [word]: the mean of its n-gram rows through two small networks. */
    private fun predict(word: String): Pair<FloatArray, FloatArray> {
        val ids = ngrams(word).mapNotNull { grams[it] }.ifEmpty { listOf(grams.getValue("UNK")) }
        val x = FloatArray(dim)
        for (id in ids) for (d in 0 until dim) x[d] += table[id * dim + d]
        for (d in 0 until dim) x[d] /= ids.size
        return softmax(run(stress, x)) to softmax(run(yo, x))
    }

    private fun run(net: List<Layer>, input: FloatArray): FloatArray =
        net.foldIndexed(input) { index, x, layer ->
            FloatArray(layer.rows) { r ->
                var sum = layer.bias[r]
                for (c in 0 until layer.cols) sum += layer.weight[r * layer.cols + c] * x[c]
                if (index < net.lastIndex && sum < 0f) 0f else sum
            }
        }

    private fun softmax(x: FloatArray): FloatArray {
        val max = x.max()
        val e = FloatArray(x.size) { exp(x[it] - max) }
        val sum = e.sum()
        return FloatArray(x.size) { e[it] / sum }
    }

    private fun FloatArray.argmax(): Int = indices.maxBy { this[it] }

    /** [sentence] with the stress marks and ё of the package accentor. */
    fun accent(sentence: String): String {
        val out = StringBuilder()
        for ((raw, clean, predict) in tokens(sentence)) out.append(if (predict) word(raw, clean) else raw)
        return out.toString()
    }

    /** _tokenize: words split at separators and hyphens. A part «то» after a hyphen is not accented. */
    private fun tokens(sentence: String): List<Triple<String, String, Boolean>> {
        val pieces = mutableListOf<String>()
        var at = 0
        for (match in SEPARATORS.findAll(sentence)) {
            pieces += sentence.substring(at, match.range.first)
            pieces += match.value
            at = match.range.last + 1
        }
        pieces += sentence.substring(at)
        return pieces.flatMap { piece ->
            val parts = piece.split('-')
            val words = if (parts.size == 1) parts else parts.dropLast(1).map { "$it-" } + parts.last()
            words.mapIndexed { i, token ->
                val clean = NOT_RUSSIAN.replace(token.lowercase(Locale.ROOT), "")
                Triple(token, clean, clean.isNotEmpty() && !(parts.size > 1 && i == words.lastIndex && parts.last() == "то"))
            }
        }
    }

    private fun word(rawWord: String, clean: String): String {
        var raw = rawWord
        val lower = raw.lowercase(Locale.ROOT)
        val hasStress = '+' in lower
        val hasYo = 'ё' in lower
        if (hasStress && hasYo) return raw
        if (!hasStress && hasYo) {
            lower.indices.filter { lower[it] == 'ё' }.forEachIndexed { i, at -> raw = raw.substring(0, at + i) + "+" + raw.substring(at + i) }
            return raw
        }
        exceptions[clean]?.let { (stressAt, yoAt) -> return exception(raw, hasStress, stressAt, yoAt) }
        val (stressProbs, yoProbs) = predict(clean)
        val stressPred = stressProbs.argmax()
        val yoPred = yoProbs.argmax()
        val setStress = stressProbs[stressPred] > 0.5f && !hasStress
        val setYo = yoProbs[yoPred] > 0.5f
        val stressed = if (hasStress) lower.split('+').map { part -> part.count { it in VOWELS } } else listOf(stressPred)
        val vowels = lower.indices.filter { lower[it] in VOWELS }
        val ye = lower.indices.filter { lower[it] == 'е' }
        var stressAt = stressed.filter { it < vowels.size }.map { vowels[it] }
        val yoAt = listOf(yoPred).filter { it > 0 && it - 1 < ye.size }.map { ye[it - 1] }
        if (vowels.isEmpty()) return raw
        for (at in yoAt) if (at in stressAt && setYo && lower[at] == 'е') raw = raw.substring(0, at) + (if (raw[at].isLowerCase()) 'ё' else 'Ё') + raw.substring(at + 1)
        var stress = setStress
        if (vowels.size == 1) { stressAt = listOf(vowels.first()); stress = true }
        if (!hasStress && stress) stressAt.forEachIndexed { i, at -> raw = raw.substring(0, at + i) + "+" + raw.substring(at + i) }
        return raw
    }

    /** _accentuate_exception: the stress and ё of the exception list. Its indices are character positions in the raw word. */
    private fun exception(raw: String, hasStress: Boolean, stressAt: Int, yoAt: Int): String {
        fun yo(word: String) = word.substring(0, yoAt) + (if (word[yoAt].isLowerCase()) 'ё' else 'Ё') + word.substring(yoAt + 1)
        if (!hasStress) return (if (yoAt != -1) yo(raw) else raw).let { it.substring(0, stressAt) + "+" + it.substring(stressAt) }
        val marks = raw.indices.filter { raw[it] == '+' }
        var word = raw.replace("+", "")
        if (yoAt != -1 && yoAt + 1 in marks) word = yo(word)
        for (at in marks) word = word.substring(0, at) + "+" + word.substring(at)
        return word
    }

    private companion object {
        val SEPARATORS = Regex("""[\s.,!?;:<>=()/\\]+""")
        val NOT_RUSSIAN = Regex("[^А-Яа-яёЁ]")
        const val VOWELS = "аоуыэиеяёю"
    }
}
