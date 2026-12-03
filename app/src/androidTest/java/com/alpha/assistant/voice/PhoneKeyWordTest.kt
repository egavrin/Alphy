package com.alpha.assistant.voice

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.ui.phoneRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * T8 and E3, E4, E14: the name «Алфи» in recordings, with the real Silero VAD phrase end and the real GigaAM model. The recordings are
 * Silero voices of the key word study (androidTest assets keyword/), and the phrases with no name are the GigaAM fixtures.
 */
class PhoneKeyWordTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets
    private fun samples(path: String) = wavSamples(assets.open(path).use { it.readBytes() })

    /** The text of each stretch of [samples] with 1 s of silence after it, as the engine cuts and reads them. */
    private fun stretches(parts: PhoneParts, samples: ShortArray): List<String> {
        val phraseEnd = parts.phraseEnd()
        try {
            val cut = Stretches(phraseEnd)
            val all = samples + ShortArray(SAMPLE_RATE)
            return (all.indices step LIVE_BLOCK).mapNotNull { from ->
                cut.accept(all.copyOfRange(from, minOf(from + LIVE_BLOCK, all.size)))?.let(parts::recognize)
            }
        } finally { phraseEnd.close() }
    }

    @Test fun nameInRecordingsAndNoNameInOtherSpeech() {
        val parts = ModelParts(context, voice = false)
        val lines = ArrayList<String>()
        try {
            parts.open()
            // One copy: a second user gets the same recognizer.
            val second = GigaamModel.acquire(context)
            assertSame(second, GigaamModel.acquire(context).also { GigaamModel.release() })
            GigaamModel.release()
            val expected = mapOf(
                "keyword/test-pos-0-xenia.wav" to "Почему небо синее",
                "keyword/test-pos-6-xenia.wav" to "Что едят киты",
                // GigaAM can write the stop word in Latin letters («stop»): the words must hold a stop word.
                "keyword/test-pos-7-xenia.wav" to null,
                "keyword/test-pos-20-xenia.wav" to "Почему снег белый",
                "keyword/test-pos-40-xenia.wav" to "",
            )
            var found = 0
            for ((file, after) in expected) {
                val started = SystemClock.uptimeMillis()
                val texts = stretches(parts, samples(file))
                val heard = texts.firstNotNullOfOrNull(SpokenWords::afterName)
                lines += "$file: texts=$texts after=$heard ms=${SystemClock.uptimeMillis() - started}"
                if (heard != null && (if (after == null) SpokenWords.heard(heard, SpokenWords.STOPS) != null else SpokenWords.words(heard) == SpokenWords.words(after))) found++
            }
            val stop = SpokenWords.heard(checkNotNull(stretches(parts, samples("keyword/test-pos-7-xenia.wav")).firstOrNull()), SpokenWords.STOPS)
            lines += "stop word of test-pos-7: $stop"
            var falseNames = 0
            for (file in listOf("gigaam/long-1.wav", "gigaam/long-2.wav", "gigaam/long-3.wav")) {
                val texts = stretches(parts, samples(file))
                val heard = texts.firstNotNullOfOrNull(SpokenWords::afterName)
                lines += "$file: stretches=${texts.size} name=${heard != null}"
                if (heard != null) falseNames++
            }
            lines += "Expected: 5 of 5 names with their words, 0 names in 3 phrases with no name. Observed: $found of 5, $falseNames names"
            phoneRecord("key-word-recordings", lines)
            assertEquals(5, found)
            assertEquals(0, falseNames)
            assertTrue(stop in SpokenWords.STOPS)
        } finally { parts.close() }
        assertFalse(GigaamModel.loaded)
    }

    @Test fun spokenWordsRules() {
        assertEquals("Как дела", SpokenWords.afterName("Слушай, алфи, как дела?")?.trimEnd('?'))
        assertEquals("", SpokenWords.afterName("Alphi!"))
        assertNull(SpokenWords.afterName("Алфавит и алфизм"))
        // The person also calls the assistant «Альфа», as the app is named: each of these forms is the name.
        for (form in listOf("Альфа", "альфа", "Alpha", "Альфи", "Алфа", "Alfa")) {
            assertEquals(form, "Как дела", SpokenWords.afterName("$form, как дела?")?.trimEnd('?'))
        }
        assertNull(SpokenWords.afterName("Альфавит и альфарий"))
        assertEquals(null, SpokenWords.heard("Тише едешь", SpokenWords.STOPS, own = SpokenWords.forms("Тише едешь, дальше будешь.").toSet()))
        assertEquals("стоп", SpokenWords.heard("Стоп!", SpokenWords.STOPS, own = SpokenWords.forms("Тише едешь.").toSet()))
        // GigaAM writes the words of an echo in other letters («stop», «Alfi»): they are still words of the sentence that sounds.
        assertNull(SpokenWords.heard("Stop!", SpokenWords.STOPS, own = SpokenWords.forms("Скажи стоп, и я замолчу.").toSet()))
        assertNull(SpokenWords.heard("Alfi", SpokenWords.NAMES, own = SpokenWords.forms("Меня зовут Алфи.").toSet()))
        assertEquals("alphe", SpokenWords.heard("Alphe!", SpokenWords.NAMES, own = SpokenWords.forms("Скажи стоп.").toSet()))
        assertTrue(SpokenWords.isContinue("Алфи, продолжай."))
        assertFalse(SpokenWords.isContinue("Продолжай рассказ про китов"))
    }

    /**
     * The owner's lists of 2026-12-03: the forms of the name and the stop words and phrases. A phrase matches the words of a text in order, and
     * a phrase of the reply that sounds, in the same order, does not count. Forms outside the lists do nothing.
     */
    @Test fun namesAndStopPhrases() {
        for (form in listOf("Альф", "альфе", "Alfie", "alphie", "Алфе", "Alfa")) {
            assertEquals(form, "Как дела", SpokenWords.afterName("$form, как дела?")?.trimEnd('?'))
        }
        for (other in listOf("Алф, как дела?", "Альфик, как дела?", "Alphy, как дела?", "Алфавит")) assertNull(other, SpokenWords.afterName(other))
        fun stop(text: String, own: String = "") = SpokenWords.heard(text, SpokenWords.STOPS, own = SpokenWords.forms(own).toSet())
        assertEquals("одну секунду", stop("Одну секунду!"))
        assertEquals("одну секундочку", stop("Так, одну секундочку."))
        assertEquals("секундочку", stop("Секундочку"))
        assertEquals("стой", stop("Стой!"))
        assertEquals("постой", stop("Постой, Алфи"))
        assertEquals("wait", stop("Wait!"))
        for (other in listOf("Минутку!", "Пауза.", "Hold on!", "Одну минуту", "Секунду")) assertNull(other, stop(other))
        // Own speech: the phrase in the reply, in the same order, does not count; its words in another order do.
        assertNull(stop("Одну секунду.", own = "Подожди одну секунду, и я покажу."))
        assertEquals("одну секунду", stop("Одну секунду.", own = "Секунду, одну минуту."))
    }
}
