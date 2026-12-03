package com.alpha.assistant.voice

import java.util.Locale

/**
 * The text front end of the Silero voice: generic rules only. It splits a reply into the sentences that the voice makes one at a
 * time, writes whole numbers as Russian words, and gives the model text and the sentence type ids of the package
 * (tts_package/multi_acc_v3_package.py of v5_6_ru: prepare_text_input, classify_sentence, build_type_ids_tokens).
 */
internal object SileroText {
    /** The symbols of the model, in the order of their ids. Any other character is dropped. */
    const val SYMBOLS = "_~|!+,-.:;?абвгдежзийклмнопрстуфхцчшщъыьэюяё–… "
    /** The longest sentence that the voice makes in one piece. A longer one is split at spaces. */
    private const val MAX_SENTENCE = 400
    private val sentenceEnd = Regex("""(?<=[.!?])\s+""")
    private val spaces = Regex("""\s+""")

    /** The sentences of [text] in the order to speak them, with numbers in words, or as written with [words] false (the engine on the phone shows them). */
    fun sentences(text: String, words: Boolean = true): List<String> {
        val trimmed = (if (words) numbers(text) else text).trim { it.isWhitespace() }
        // The package: a line break after punctuation is a space, any other line break ends a sentence.
        val lines = Regex("\n").replace(trimmed) { if (it.range.first > 0 && trimmed[it.range.first - 1] in ",;:.!?") " " else ". " }
        return lines.split(sentenceEnd).map { it.trim { c -> c.isWhitespace() } }.filter(String::isNotEmpty)
            .flatMap { if (it.length <= MAX_SENTENCE) listOf(it) else speechChunks(it, MAX_SENTENCE) }
    }

    private val grouped = Regex("""(?<!\d)\d{1,3}(?:[   ]\d{3})+(?!\d)|\d+""")
    private val decimal = Regex("""(?<=\d)[.,](?=\d)""")

    /** [text] with each whole number in words. A space between groups of three digits keeps a number whole; a decimal point or comma is a pause between two numbers. */
    fun numbers(text: String): String =
        grouped.replace(decimal.replace(text, ", ")) { match ->
            val digits = match.value.filter(Char::isDigit)
            // shortcut: 13 or more digits are read one by one, not as a number; add larger scales when replies need them.
            if (digits.length > 12) digits.map { ONES[it - '0'] }.joinToString(" ") else cardinal(digits.toLong())
        }

    private val ONES = listOf("ноль", "один", "два", "три", "четыре", "пять", "шесть", "семь", "восемь", "девять")
    private val TEENS = listOf("десять", "одиннадцать", "двенадцать", "тринадцать", "четырнадцать", "пятнадцать", "шестнадцать",
        "семнадцать", "восемнадцать", "девятнадцать")
    private val TENS = listOf("", "", "двадцать", "тридцать", "сорок", "пятьдесят", "шестьдесят", "семьдесят", "восемьдесят", "девяносто")
    private val HUNDREDS = listOf("", "сто", "двести", "триста", "четыреста", "пятьсот", "шестьсот", "семьсот", "восемьсот", "девятьсот")
    /** The scales: value, the forms for one, two to four, and five or more, and the gender of the counted word. */
    private class Scale(val value: Long, val one: String, val few: String, val many: String, val feminine: Boolean)
    private val SCALES = listOf(
        Scale(1_000_000_000, "миллиард", "миллиарда", "миллиардов", false),
        Scale(1_000_000, "миллион", "миллиона", "миллионов", false),
        Scale(1_000, "тысяча", "тысячи", "тысяч", true),
    )

    /** [n] (0 to 999 999 999 999) in Russian words, nominative case. */
    fun cardinal(n: Long): String {
        if (n == 0L) return ONES[0]
        val words = mutableListOf<String>()
        var rest = n
        for (scale in SCALES) {
            val count = (rest / scale.value).toInt()
            rest %= scale.value
            if (count == 0) continue
            // «тысяча один», but «один миллион», as people say them.
            if (!(count == 1 && scale.feminine)) words += below1000(count, scale.feminine)
            words += when {
                count % 100 in 11..14 -> scale.many
                count % 10 == 1 -> scale.one
                count % 10 in 2..4 -> scale.few
                else -> scale.many
            }
        }
        if (rest > 0) words += below1000(rest.toInt(), false)
        return words.joinToString(" ")
    }

    private fun below1000(n: Int, feminine: Boolean): List<String> {
        val words = mutableListOf<String>()
        if (n >= 100) words += HUNDREDS[n / 100]
        val rest = n % 100
        when {
            rest >= 20 -> { words += TENS[rest / 10]; if (rest % 10 > 0) words += unit(rest % 10, feminine) }
            rest >= 10 -> words += TEENS[rest - 10]
            rest > 0 -> words += unit(rest, feminine)
        }
        return words
    }

    private fun unit(n: Int, feminine: Boolean) = if (feminine && n == 1) "одна" else if (feminine && n == 2) "две" else ONES[n]

    /** The model text of [sentence] as prepare_text_input of the package makes it, or null when it has no Russian letter to read. */
    fun prepare(sentence: String): String? {
        val text = sentence.lowercase(Locale.ROOT).replace('—', '–').replace('‑', '-').filter { it in SYMBOLS.substring(3) }
            .replace(spaces, " ").trim()
        return text.takeIf { prepared -> prepared.any { it in 'а'..'я' || it == '-' } }
    }

    // Sentence types of the package (TYPE2ID).
    private const val STATEMENT = 0L
    private const val WH_QUESTION = 1L
    private const val GENERAL_QUESTION = 2L
    private const val ALTERNATIVE_QUESTION = 3L
    private const val TAG_QUESTION = 4L
    private const val EXCLAMATION = 5L

    private val WH_FORMS = setOf("кто", "кого", "кому", "кем", "ком", "что", "чего", "чему", "чем", "чём", "чё", "чо", "где", "куда",
        "откуда", "когда", "почему", "зачем", "как", "почём", "отчего", "насколько", "сколько", "скольких", "скольким", "сколькими",
        "какой", "какая", "какое", "какие", "какого", "каких", "какому", "каким", "какими", "каком", "какую", "чей", "чья", "чьё", "чье",
        "чьи", "чьего", "чьей", "чьих", "чьему", "чьим", "чьими", "чьём", "чьем", "чью", "который", "которая", "которое", "которые",
        "которого", "которой", "которых", "которому", "которым", "которыми", "котором", "которую", "каков", "какова", "каково", "каковы")
    private val LEADING_FILLERS = setOf("а", "ну", "и", "так", "вот", "слышь", "слушай", "скажите", "скажи", "пожалуйста", "вобще",
        "вообще", "типа", "короче")
    private val TAG = Regex(listOf("""[,\s]+(правда|верно|да)\s*\?$""", """[,\s]+(не\s+так\s+ли|не\s+правда\s+ли|разве\s+не\s+так|ведь\s+так)\s*\?$""",
        """[,\s]+ведь\s*\?$""", """[,\s]+а\s*\?$""").joinToString("|") { "(?:$it)" })
    private val WORD = Regex("[а-яёa-z]+")
    private val OR = Regex("""(?<![\p{L}\p{N}_])или(?![\p{L}\p{N}_])""")
    private const val QUOTE_OPEN = "\"«“„"
    private const val QUOTE_CLOSE = "\"»”’"

    private fun String.stripPy() = trim { it.isWhitespace() }
    private fun stripQuotes(s: String): String {
        var t = s.stripPy()
        while (t.isNotEmpty() && t[0] in QUOTE_OPEN) t = t.substring(1).stripPy()
        while (t.isNotEmpty() && t.last() in QUOTE_CLOSE) t = t.dropLast(1).stripPy()
        return t
    }

    /** classify_sentence of the package. */
    fun type(sentence: String): Long {
        val clean = stripQuotes(sentence.stripPy())
        if (clean.isEmpty()) return STATEMENT
        val tail = if (clean.endsWith("?!") || clean.endsWith("?..") || clean.endsWith("?...")) clean.trimEnd('.', '!') else clean
        if (tail.endsWith("?")) {
            val q = stripQuotes(tail).replace("+", "").replace('ё', 'е').replace('Ё', 'Е').replace(spaces, " ").stripPy().lowercase(Locale.ROOT)
            if (TAG.containsMatchIn(q)) return TAG_QUESTION
            val content = WORD.findAll(q).map { it.value }.take(8).filter { it !in LEADING_FILLERS }.take(4)
            if (content.any { it in WH_FORMS }) return WH_QUESTION
            if (OR.containsMatchIn(q)) return ALTERNATIVE_QUESTION
            return GENERAL_QUESTION
        }
        return if (clean.endsWith("!")) EXCLAMATION else STATEMENT
    }

    /** Sentence ids of the characters of [text]: the whitespace after a sentence end belongs to that sentence (char_sent_ids). */
    private fun sentenceIds(text: String): IntArray {
        val ids = IntArray(text.length)
        var position = 0
        var sentence = 0
        for (match in sentenceEnd.findAll(text)) {
            ids.fill(sentence, position, match.range.last + 1)
            position = match.range.last + 1
            sentence++
        }
        ids.fill(sentence, position, text.length)
        return ids
    }

    /** The type id of each token of [tokens] (sos + accented text + eos) for the raw [sentence] (build_type_ids_tokens). */
    fun typeIds(sentence: String, tokens: String): LongArray {
        val inner = tokens.substring(1, tokens.length - 1)
        val ids = sentenceIds(inner)
        val spans = (0..(ids.lastOrNull() ?: -1)).map { k -> inner.filterIndexed { i, _ -> ids[i] == k }.trimEnd(' ') }
        val raw = sentence.stripPy()
        val parts = if (raw.isEmpty()) listOf("") else raw.split(sentenceEnd).map { it.stripPy() }.filter(String::isNotEmpty)
        val types = (if (parts.size == spans.size) parts else spans.map { it.replace("+", "") }).map(::type)
        val values = ids.map { types[minOf(it, types.lastIndex)] }
        val out = LongArray(tokens.length)
        for ((i, v) in values.withIndex()) if (i + 1 < tokens.length - 1) out[i + 1] = v
        if (values.isNotEmpty()) { out[0] = values.first(); out[out.lastIndex] = values.last() }
        return out
    }
}
