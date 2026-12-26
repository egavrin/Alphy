package com.alpha.assistant.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log

/**
 * One copy of a large model for the whole app (split voice design, section 9): each user takes it with [acquire] and gives it back with
 * [release], and the last release closes it. The engine on the phone, the listening for the name, the composer microphone, and the Silero voice
 * share it, so two copies of the recognizer never exist. A user calls the model under `synchronized(model)`, as the model permits one thread.
 */
internal class SharedModel<T : AutoCloseable>(private val make: (Context) -> T) {
    private var model: T? = null
    private var users = 0
    /** The load time of the last load, or 0 when the model was already loaded. */
    @Volatile var lastLoadMs = 0L; private set

    @Synchronized fun acquire(context: Context): T {
        model?.let { users++; lastLoadMs = 0; return it }
        val start = SystemClock.elapsedRealtime()
        return make(context.applicationContext).also { model = it; users = 1; lastLoadMs = SystemClock.elapsedRealtime() - start }
    }

    @Synchronized fun release() {
        if (users == 0) return
        if (--users == 0) { model?.close(); model = null }
    }

    /** The model is loaded now (a device test of E16 and of the shared copy reads it). */
    @get:Synchronized val loaded: Boolean get() = model != null
}

internal val GigaamModel = SharedModel { GigaamRecognizer(it) }
internal val SileroModel = SharedModel { SileroVoice(it) }

/**
 * The parts of the engine on the phone behind one interface, so a device test can script them: the phrase end, the recognizer, and the
 * voice. [open] loads them on a worker thread, and [close] releases them. [recognize] and [speak] run on one worker thread each.
 */
internal interface PhoneParts {
    fun open()
    fun phraseEnd(): PhraseEnd
    fun recognize(samples: ShortArray): String
    /** The sample rate of the PCM of [speak]. */
    val voiceRate: Int
    /** Makes the sound of [sentence] with [speaker]: [chunk] gets each piece in order and can throw to stop it. */
    fun speak(sentence: String, speaker: SileroSpeaker, chunk: (ShortArray) -> Unit)
    /** The voice beside [speak]'s speaker that makes the sound now: a sound kept for one voice is not played for another. */
    val voiceKey: String get() = ""
    fun close()
}

/**
 * The models of the phone: Silero VAD, GigaAM, and with [voice] the Silero voice. With a choice of [eleven], read at [open], ElevenLabs says
 * each sentence, and the Silero voice says a sentence that ElevenLabs cannot start. With no [ears], it only speaks: no recognizer loads.
 */
internal class ModelParts(private val context: Context, private val voice: Boolean, private val eleven: () -> ElevenChoice? = { null },
    private val elevenVoice: ElevenVoice = ElevenVoice(), private val ears: Boolean = true) : PhoneParts {
    private var choice: ElevenChoice? = null
    override val voiceKey: String get() = choice?.voice.orEmpty()
    private var recognizer: GigaamRecognizer? = null
    private var silero: SileroVoice? = null
    override val voiceRate = SileroVoice.SAMPLE_RATE

    override fun open() {
        if (ears) {
            recognizer = GigaamModel.acquire(context)
            Log.i(VOICE_LOG, "engine gigaam_load_ms=${GigaamModel.lastLoadMs}")
        }
        if (voice) {
            choice = runCatching(eleven).getOrNull()
            silero = SileroModel.acquire(context)
            Log.i(VOICE_LOG, "engine silero_load_ms=${SileroModel.lastLoadMs}")
        }
    }

    override fun phraseEnd(): PhraseEnd = SileroPhraseEnd(context)

    override fun recognize(samples: ShortArray): String = checkNotNull(recognizer).let { synchronized(it) { it.recognize(samples) } }

    override fun speak(sentence: String, speaker: SileroSpeaker, chunk: (ShortArray) -> Unit) {
        if (choice?.let { speakEleven(elevenVoice, it, sentence, chunk) } == true) return
        val model = checkNotNull(silero)
        synchronized(model) {
            val input = model.input(SileroText.numbers(sentence)) ?: return
            model.synthesize(input, speaker) { pcm -> chunk(pcm16(pcm)) }
        }
    }

    override fun close() {
        if (recognizer != null) { recognizer = null; GigaamModel.release() }
        if (silero != null) { silero = null; SileroModel.release() }
    }
}

/** The log tag of the voice: numbers only, never a text and never audio. */
internal const val VOICE_LOG = "AlphyVoice"

/**
 * The stretches of speech of a 16 kHz stream (split voice design, section 6): [PhraseEnd] cuts each one at its pause, and [accept] gives its
 * samples with [PREROLL] samples before the speech. A stretch longer than [MAX_SAMPLES] ends there. One thread calls it.
 */
internal class Stretches(private val phraseEnd: PhraseEnd) {
    private companion object {
        const val PREROLL = SAMPLE_RATE * 3 / 10
        const val MAX_SAMPLES = SAMPLE_RATE * 30
    }
    private var buffer = ShortArray(SAMPLE_RATE * 4)
    private var size = 0
    /** The sample of the phrase end count at buffer[0]. */
    private var base = 0L
    /** The uptime of the end of the last stretch, when its pause ended it. */
    var endedAt = 0L; private set
    /** The uptime of the first speech sample of the last stretch, by the samples read since then. */
    var startedAt = 0L; private set
    val speaking: Boolean get() = phraseEnd.speechStart >= 0 && !phraseEnd.ended

    fun accept(block: ShortArray): ShortArray? {
        if (size + block.size > buffer.size) buffer = buffer.copyOf(maxOf(buffer.size * 2, size + block.size))
        block.copyInto(buffer, size)
        size += block.size
        phraseEnd.accept(block, block.size)
        val start = phraseEnd.speechStart
        if (start < 0) {
            // No speech yet: only the preroll stays.
            if (size > PREROLL * 2) { val drop = size - PREROLL; buffer.copyInto(buffer, 0, drop, size); size -= drop; base += drop }
            return null
        }
        if (!phraseEnd.ended && base + size - start < MAX_SAMPLES) return null
        val from = (maxOf(0L, start - PREROLL) - base).toInt().coerceIn(0, size)
        val to = if (phraseEnd.ended) (phraseEnd.speechEnd - base).toInt().coerceIn(from, size) else size
        val stretch = buffer.copyOfRange(from, to)
        endedAt = SystemClock.uptimeMillis()
        startedAt = endedAt - (base + size - start) * 1000 / SAMPLE_RATE
        reset()
        return stretch
    }

    fun reset() { phraseEnd.reset(); size = 0; base = 0 }
}

/**
 * The words of the voice mode on the phone (split voice design, sections 2 and 6), matched as whole words with any letter case. GigaAM
 * writes punctuation, capitals, and digits, so the match uses the words of a text with no punctuation.
 */
internal object SpokenWords {
    /**
     * The forms of the name «Альфи», and «Альфа» as the app is named, in the ways that the recognizer writes them (the owner's list of
     * 2026-12-03; a short list keeps false starts low). «альфа» and «alpha» are also common words, so a talk about them can open a phrase.
     */
    val NAMES = setOf("алфи", "альфи", "альфа", "алфа", "алфе", "альфе", "альф", "alfi", "alphi", "alphe", "alpha", "alfa", "alfie", "alphie")
    /** The stop words and phrases of the engine (the owner's list of 2026-12-03). A phrase matches the words of a text in order. */
    val STOPS = listOf("стоп", "стой", "постой", "погоди", "подожди", "подождите", "хватит", "остановись", "остановитесь", "тихо", "тише",
        "секундочку", "одну секунду", "одну секундочку", "stop", "wait")
    /** «Продолжай» after a stop. */
    val CONTINUE = setOf("продолжай", "продолжи", "продолжайте")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val name = Regex("""(?<![\p{L}\p{N}])(${NAMES.joinToString("|")})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)
    /** A name as the first word of a phrase: only there is it a call of the engine (D2), so «альфа» inside a sentence is no call. */
    private val firstName = Regex("""^[^\p{L}\p{N}]*(${NAMES.joinToString("|")})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

    fun words(text: String): List<String> = text.lowercase().split(nonWord).filter { it.isNotEmpty() }

    /**
     * The text after the first name in [text], with no punctuation at its start and a capital first letter as in a typed turn, or null when
     * [text] has no name.
     */
    fun afterName(text: String): String? = name.find(text)?.let {
        text.substring(it.range.last + 1).trimStart { c -> !c.isLetterOrDigit() }.replaceFirstChar { c -> c.titlecase() }
    }

    /** [text] with each name removed, or the text itself. */
    fun withoutName(text: String): String = afterName(text)?.takeIf { it.isNotBlank() } ?: text

    /**
     * The first entry of [list] (a word or a phrase of words) in the words of [text], or null. An entry whose forms stand in that order in
     * [own], the forms of Alphy's own words ([forms]), does not count.
     */
    fun heard(text: String, list: Collection<String>, own: Collection<String> = emptyList()): String? {
        val words = words(text)
        val spoken = own.toList()
        for (at in words.indices) for (entry in list) {
            val parts = entry.split(' ')
            if (words.subList(at, minOf(words.size, at + parts.size)) == parts && !contains(spoken, parts.map(::form))) return entry
        }
        return null
    }

    /** [text] holds no word but the stop words and phrases and the names, so it is no question. */
    fun onlyStopsAndNames(text: String): Boolean {
        val rest = words(text).toMutableList()
        var at = 0
        while (at < rest.size) {
            val stop = STOPS.map { it.split(' ') }.firstOrNull { rest.subList(at, minOf(rest.size, at + it.size)) == it }
            when {
                stop != null -> repeat(stop.size) { rest.removeAt(at) }
                rest[at] in NAMES -> rest.removeAt(at)
                else -> at++
            }
        }
        return rest.isEmpty()
    }

    private fun contains(words: List<String>, part: List<String>) = part.isNotEmpty() && words.windowed(part.size).any { it == part }

    /**
     * The forms of the words of [text]. GigaAM can write the same spoken word in Latin letters, so each name form is «алфи», and «stop» is
     * «стоп».
     */
    fun forms(text: String): List<String> = words(text).map(::form)

    private fun form(word: String) = when (word) { in NAMES -> "алфи"; "stop" -> "стоп"; else -> word }

    /**
     * The general rule of a call and a stop (D2): a name of [text] that is not in [own] counts only at the start of the phrase or in a phrase
     * of only names and stop words. A stop word counts only in such a phrase: the stop word alone or with the name, never inside a sentence.
     */
    fun called(text: String, own: Collection<String> = emptyList()): Boolean =
        heard(text, NAMES, own) != null && (firstName.containsMatchIn(text) || onlyStopsAndNames(text))

    fun stopped(text: String, own: Collection<String> = emptyList()): Boolean = heard(text, STOPS, own) != null && onlyStopsAndNames(text)

    /**
     * [text] is «Продолжай» with at most one more word, maybe after the name, such as «Продолжай, пожалуйста» or «продолжай дальше». A longer
     * phrase goes to the decision model (C4).
     */
    fun isContinue(text: String): Boolean = words(withoutName(text)).let { it.size in 1..2 && it.first() in CONTINUE }
}
