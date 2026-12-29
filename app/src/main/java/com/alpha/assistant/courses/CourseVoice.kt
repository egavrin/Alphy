package com.alpha.assistant.courses

import android.content.Context
import android.os.SystemClock
import com.alpha.assistant.store.StoreCalls
import com.alpha.assistant.voice.ElevenChoice
import com.alpha.assistant.voice.ElevenFailure
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.SileroAccentor
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The made sounds of the courses, one directory for each course. A sound has the name of its text, so a text that is written again has no old sound.
 * shortcut: PCM of the rate of the player, about 9 MB for a lesson. Store a compressed form when that is too much.
 */
internal class CourseSounds(private val directory: File) {
    constructor(context: Context, database: String) : this(File(context.noBackupFilesDir, "course-voice/$database"))

    private fun file(course: String, text: String) = File(File(directory, course), MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) } + ".pcm")

    fun has(course: String, text: String) = file(course, text).isFile

    /** The sound of [text] when each text of its slide has one, so a slide never has two voices. */
    fun ofSlide(course: String, narration: CourseNarration, text: String) = if (narration.texts.all { has(course, it) }) read(course, text) else null

    fun read(course: String, text: String): ShortArray? = file(course, text).takeIf { it.isFile }?.let { file ->
        val samples = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        ShortArray(samples.remaining()).also(samples::get)
    }

    fun write(course: String, text: String, pcm: ByteArray) {
        val file = file(course, text)
        check(file.parentFile!!.isDirectory || file.parentFile!!.mkdirs())
        // A stopped write leaves no half of a sound.
        val part = File(file.path + ".part").apply { writeBytes(pcm) }
        check(part.renameTo(file))
    }

    /** Removes the sounds of each course that is not in [courses]. */
    fun keepOnly(courses: Set<String>) { directory.listFiles().orEmpty().filter { it.name !in courses }.forEach { it.deleteRecursively() } }
}

/** Makes the sounds of a course with ElevenLabs, while its key and its choice are there ([choice]). Only the text of the narration leaves the phone. */
internal class CourseVoice(val sounds: CourseSounds, private val choice: () -> ElevenChoice?, private val voice: ElevenVoice, accentor: () -> SileroAccentor) {
    private val accentor by lazy(accentor)

    class Made(val requests: Int, val characters: Int)

    val chosen: Boolean get() = runCatching(choice).getOrNull() != null

    /** Makes [texts] with what is left of the characters of [course]. [log] counts each request before it goes, so a run that is stopped has its cost there. */
    suspend fun make(log: PreparationLog, course: String, texts: List<String>, language: String?) {
        val spent = log.read(course)?.optInt(PreparationLog.ELEVEN_CHARACTERS) ?: 0
        make(course, texts, language, CoursePreparation.ELEVEN_COURSE - spent) { characters ->
            log.change(course) {
                put(PreparationLog.ELEVEN_REQUESTS, optInt(PreparationLog.ELEVEN_REQUESTS) + 1)
                put(PreparationLog.ELEVEN_CHARACTERS, optInt(PreparationLog.ELEVEN_CHARACTERS) + characters)
            }
        }
    }

    /** Makes each of [texts] that has no sound, with at most [room] characters. After two failures the rest stays with the voice of the phone. */
    suspend fun make(course: String, texts: List<String>, language: String?, room: Int, sent: (Int) -> Unit = {}): Made {
        val chosen = choice() ?: return Made(0, 0)
        var requests = 0
        var characters = 0
        var failures = 0
        for (text in texts.distinct()) {
            if (sounds.has(course, text)) continue
            val spoken = if (language == "ru") stressed(text) else text
            while (failures < TRIES && characters + spoken.length <= room) {
                currentCoroutineContext().ensureActive()
                requests++
                characters += spoken.length
                sent(spoken.length)
                val from = SystemClock.elapsedRealtime()
                try {
                    val pcm = ByteArrayOutputStream()
                    runInterruptible(Dispatchers.IO) {
                        voice.speak(chosen, spoken, language) { samples -> pcm.write(ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(samples) }.array()) }
                    }
                    sounds.write(course, text, pcm.toByteArray())
                    android.util.Log.i("AlphyStore", "course voice ms=${SystemClock.elapsedRealtime() - from} characters=${spoken.length}")
                    break
                } catch (failure: ElevenFailure) {
                    currentCoroutineContext().ensureActive()
                    failures++
                    android.util.Log.w("AlphyStore", "course voice failed: ${failure.kind}")
                }
            }
        }
        return Made(requests, characters)
    }

    /**
     * [text] with a stress mark (U+0301) on each word of two or more vowels, as for the films: without one, the voice guesses. The accentor of the
     * voice of the phone writes «+» before the vowel. A word with «ё» needs no mark. A word that the accentor does not know stays as it is.
     */
    private fun stressed(text: String): String = WORD.replace(accentor.accent(text)) { match ->
        val word = match.value
        val plain = word.replace("+", "")
        val at = word.indexOf('+')
        if (at < 0 || plain.count { it.lowercaseChar() in VOWELS } < 2 || plain.any { it.lowercaseChar() == 'ё' }) plain else plain.substring(0, at + 1) + MARK + plain.substring(at + 1)
    }

    private companion object {
        const val TRIES = 2
        const val MARK = "\u0301"
        const val VOWELS = "аеёиоуыэюя"
        val WORD = Regex("[а-яёА-ЯЁ+]+")
    }
}

/**
 * The sounds of the slides that are made during the play. The slide waits for them, at most [textMs] for each text. When one is not made, the rest
 * of the lesson stays with the voice of the phone until the app ends: a lesson does not go from voice to voice, and no later slide waits again.
 */
internal class SlideSounds(private val voice: CourseVoice, private val log: PreparationLog, private val textMs: Long = TEXT_MS) {
    // A read of the network does not end with its coroutine, so the work has an own scope and the slide does not wait for that end.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val quiet = ConcurrentHashMap.newKeySet<String>()

    suspend fun make(course: String, step: CourseStep, content: CourseSlideContent) {
        val lesson = "$course/${step.lessonId}"
        if (lesson in quiet || !voice.chosen) return
        val texts = runCatching { CourseNarration.read(parseCourseSpec(content, step.slide.kind), step.slide.kind) }.getOrNull()?.texts ?: return
        // Only Russian is known from its letters. ElevenLabs finds another language by itself.
        val work = scope.async { voice.make(log, course, texts, StoreCalls.scriptLanguage(texts.first()).takeIf { it == "ru" }) }
        try {
            withTimeoutOrNull(textMs * texts.size) { work.await() }
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (failure: Exception) {
            // The slide is made, and the voice of the phone tells it.
            android.util.Log.w("AlphyStore", "slide voice not made: ${failure.javaClass.simpleName}")
        } finally {
            work.cancel()
        }
        if (!texts.all { voice.sounds.has(course, it) }) quiet += lesson
    }

    private companion object {
        /** No time of a whole text is measured yet. The first sound of a sentence comes in 0.11 to 0.15 s (split voice design). */
        const val TEXT_MS = 8_000L
    }
}
