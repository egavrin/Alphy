package com.alpha.assistant.voice

import android.content.Context
import android.os.SystemClock
import android.util.Log

/**
 * One copy of a large model for the whole app (split voice design, section 9): each user takes it with [acquire] and gives it back with
 * [release], and the last release closes it. The engine on the phone, the listening for the name, «GigaAM (на телефоне)», and the Silero voice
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
    /** Makes the sound of [sentence]: [chunk] gets each piece in order and can throw to stop it. */
    fun speak(sentence: String, chunk: (ShortArray) -> Unit)
    fun close()
}

/** The models of the phone: Silero VAD, GigaAM, and with [voice] the Silero voice with the speaker of «Голос Силеро». */
internal class ModelParts(private val context: Context, private val settings: VoiceSettings?, private val voice: Boolean) : PhoneParts {
    private var recognizer: GigaamRecognizer? = null
    private var silero: SileroVoice? = null
    override val voiceRate = SileroVoice.SAMPLE_RATE

    override fun open() {
        recognizer = GigaamModel.acquire(context)
        Log.i(VOICE_LOG, "engine gigaam_load_ms=${GigaamModel.lastLoadMs}")
        if (voice) {
            silero = SileroModel.acquire(context)
            Log.i(VOICE_LOG, "engine silero_load_ms=${SileroModel.lastLoadMs}")
        }
    }

    override fun phraseEnd(): PhraseEnd = SileroPhraseEnd(context)

    override fun recognize(samples: ShortArray): String = checkNotNull(recognizer).let { synchronized(it) { it.recognize(samples) } }

    override fun speak(sentence: String, chunk: (ShortArray) -> Unit) {
        val model = checkNotNull(silero)
        val speaker = settings?.sileroSpeaker ?: SileroSpeaker.XENIA
        synchronized(model) {
            val input = model.input(SileroText.numbers(sentence)) ?: return
            model.synthesize(input, speaker) { pcm -> chunk(ShortArray(pcm.size) { (pcm[it].coerceIn(-1f, 1f) * Short.MAX_VALUE).toInt().toShort() }) }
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
     * The forms of the name: «Алфи», and «Альфа» as the app is named, in the ways that the recognizer writes them. «альфа» and «alpha» are
     * also common words, so a talk about them can open a phrase: the person calls the assistant by that word, which decides it.
     */
    val NAMES = setOf("алфи", "alfi", "alphi", "алфе", "alphe", "альфи", "альфа", "алфа", "альфе", "alpha", "alfa", "alfie", "alphie")
    /** The stop words: the one list of the engine. */
    val STOPS = setOf("стоп", "подожди", "подождите", "погоди", "хватит", "остановись", "остановитесь", "тихо", "тише", "stop")
    /** «Продолжай» after a stop. */
    val CONTINUE = setOf("продолжай", "продолжи", "продолжайте")
    private val nonWord = Regex("""[^\p{L}\p{N}]+""")
    private val name = Regex("""(?<![\p{L}\p{N}])(${NAMES.joinToString("|")})(?![\p{L}\p{N}])""", RegexOption.IGNORE_CASE)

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

    /** The first word of [set] in [text] whose form is not in [own], the forms of Alphy's own words ([forms]), or null. */
    fun heard(text: String, set: Set<String>, own: Set<String> = emptySet()): String? = words(text).firstOrNull { it in set && form(it) !in own }

    /**
     * The forms of the words of [text]. GigaAM can write the same spoken word in Latin letters, so each name form is «алфи», and «stop» is
     * «стоп».
     */
    fun forms(text: String): List<String> = words(text).map(::form)

    private fun form(word: String) = when (word) { in NAMES -> "алфи"; "stop" -> "стоп"; else -> word }

    /** [text] is only «Продолжай», maybe after the name. */
    fun isContinue(text: String): Boolean = words(withoutName(text)).let { it.isNotEmpty() && it.all { word -> word in CONTINUE } }
}
