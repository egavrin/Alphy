package com.alpha.assistant.courses

import android.content.Context
import com.alpha.assistant.voice.ElevenChoice
import com.alpha.assistant.voice.ElevenFailure
import com.alpha.assistant.voice.ElevenVoice
import com.alpha.assistant.voice.SileroAccentor
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.runInterruptible

/**
 * The made sounds of the courses, one directory for each course. A sound has the name of its text, so a text that is written again has no old sound.
 * shortcut: PCM of the rate of the player, about 9 MB for a lesson. Store a compressed form when that is too much.
 */
internal class CourseSounds(private val directory: File) {
    constructor(context: Context, database: String) : this(File(context.noBackupFilesDir, "course-voice/$database"))

    private fun file(course: String, text: String) = File(File(directory, course), MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) } + ".pcm")

    fun has(course: String, text: String) = file(course, text).isFile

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

    /** Makes each of [texts] that has no sound, with at most [room] characters. After two failures the rest stays with the voice of the phone. */
    suspend fun make(course: String, texts: List<String>, language: String, room: Int): Made {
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
                try {
                    val pcm = ByteArrayOutputStream()
                    runInterruptible(Dispatchers.IO) {
                        voice.speak(chosen, spoken, language) { samples -> pcm.write(ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).apply { asShortBuffer().put(samples) }.array()) }
                    }
                    sounds.write(course, text, pcm.toByteArray())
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
