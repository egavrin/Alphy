package com.alpha.assistant.voice

import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The Silero voice on the phone against the official Python package (tools/silero/references.py makes the reference files).
 * Failure cases: other token ids, sentence types, or stress marks than the package; audio of another length or shape than the
 * package for the same sentence and speaker; a number read wrong or not read; a crash or audio for a text that the model
 * cannot read. Each run writes its measured values to the log with the tag SileroEvidence: the run removes the app files.
 */
class SileroVoiceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun json(path: String) = assets.open(path).bufferedReader().use { it.readText() }
    private fun JSONArray.longs() = LongArray(length()) { getLong(it) }
    private fun JSONArray.objects() = List(length()) { getJSONObject(it) }

    /** T1: the app makes the same audio as apply_tts of the package: length within one frame, correlation at least 0.98. */
    @Test fun audioMatchesThePackage() {
        val results = JSONArray()
        SileroVoice(context).use { voice ->
            for ((n, item) in JSONArray(json("silero/t1.json")).objects().withIndex()) {
                val sentences = SileroText.sentences(item.getString("raw"))
                assertEquals(listOf(item.getString("text")), sentences)
                val input = checkNotNull(voice.input(sentences.single()))
                assertEquals(item.getString("accented"), input.accented)
                assertEquals(item.getJSONArray("seq").longs().toList(), input.ids.toList())
                assertEquals(item.getJSONArray("type_ids").longs().toList(), input.types.toList())
                val pieces = mutableListOf<FloatArray>()
                val timing = voice.synthesize(input, SileroSpeaker.XENIA) { pieces += it }
                val audio = FloatArray(pieces.sumOf { it.size }).also { all -> var at = 0; pieces.forEach { it.copyInto(all, at); at += it.size } }
                val reference = assets.open("silero/t1_$n.pcm").use { it.readBytes() }.let { bytes ->
                    val shorts = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
                    FloatArray(shorts.remaining()) { shorts.get(it) / 32767f }
                }
                val correlation = correlation(audio, reference)
                results.put(JSONObject().put("sentence", n).put("reference_samples", reference.size).put("app_samples", audio.size)
                    .put("correlation", correlation).put("snr_db", snr(audio, reference))
                    .put("first_sound_ms", timing.firstSoundMs).put("whole_ms", timing.wholeMs).put("audio_ms", timing.audioMs))
                record("t1", JSONObject().put("load_ms", voice.loadMs).put("sentences", results))
                assertTrue("length ${audio.size} against ${reference.size}", abs(audio.size - reference.size) <= SileroVoice.FRAME_SAMPLES)
                assertTrue("correlation $correlation", correlation >= 0.98)
                assertEquals(audio.size * 1000L / SileroVoice.SAMPLE_RATE, timing.audioMs)
                assertTrue(timing.firstSoundMs in 1..timing.wholeMs)
            }
        }
    }

    /** T2: the Kotlin accentor puts the stress marks and ё of the Python accentor of the package. */
    @Test fun stressMatchesThePackage() {
        val reference = JSONObject(json("silero/t2.json"))
        val accentor = SileroAccentor(context.assets)
        val misses = mutableListOf<String>()
        var count = 0
        for (key in listOf("words", "sentences")) {
            val pairs = reference.getJSONArray(key)
            for (i in 0 until pairs.length()) {
                val pair = pairs.getJSONArray(i)
                val accented = accentor.accent(pair.getString(0))
                if (accented != pair.getString(1)) misses += "${pair.getString(0)}: $accented, not ${pair.getString(1)}"
                count++
            }
        }
        record("t2", JSONObject().put("items", count).put("misses", JSONArray(misses)))
        assertTrue(reference.getJSONArray("words").length() >= 200 && reference.getJSONArray("sentences").length() >= 20)
        assertEquals(emptyList<String>(), misses)
    }

    /** T3: whole numbers in Russian words, with the forms of тысяча and миллион; a group space keeps a number whole. */
    @Test fun numbersInWords() {
        val table = mapOf(
            "0" to "ноль", "5" to "пять", "11" to "одиннадцать", "21" to "двадцать один", "100" to "сто",
            "1 001" to "тысяча один", "2 000" to "две тысячи", "5 000" to "пять тысяч", "21 000" to "двадцать одна тысяча",
            "1 000 000" to "один миллион", "1001" to "тысяча один", "342 517" to "триста сорок две тысячи пятьсот семнадцать",
            "2 004 000" to "два миллиона четыре тысячи", "1 000 000 000" to "один миллиард",
        )
        for ((digits, words) in table) assertEquals(digits, words, SileroText.numbers(digits))
        assertEquals("В классе двадцать пять учеников и три учителя.", SileroText.numbers("В классе 25 учеников и 3 учителя."))
        // A decimal comma: the digits are read group by group, with a pause between the groups.
        assertEquals("Пи равно три, четырнадцать.", SileroText.numbers("Пи равно 3,14."))
        assertEquals(listOf("Мне двадцать пять лет.", "А тебе?"), SileroText.sentences("Мне 25 лет. А тебе?"))
    }

    /** T5: a text of symbols that the model does not know gives no sentence and no audio, and does not crash. */
    @Test fun unknownSymbolsSpeakNothing() {
        val text = "@#\$%&*() ☺ ✓ ™ abc xyz ✈ ½"
        SileroVoice(context).use { voice ->
            for (sentence in SileroText.sentences(text)) assertNull(sentence, voice.input(sentence))
        }
        val speech = SileroSpeech(context, VoiceSettings(context, "silero-unknown-${System.nanoTime()}"))
        runBlocking { speech.speak(text) }
        assertEquals(emptyList<SentenceTiming>(), speech.timings)
        speech.stop()
    }
}

internal fun correlation(a: FloatArray, b: FloatArray): Double {
    val n = minOf(a.size, b.size)
    val ma = (0 until n).sumOf { a[it].toDouble() } / n
    val mb = (0 until n).sumOf { b[it].toDouble() } / n
    var ab = 0.0; var aa = 0.0; var bb = 0.0
    for (i in 0 until n) { val x = a[i] - ma; val y = b[i] - mb; ab += x * y; aa += x * x; bb += y * y }
    return ab / sqrt(aa * bb)
}

internal fun snr(a: FloatArray, reference: FloatArray): Double {
    val n = minOf(a.size, reference.size)
    var signal = 0.0; var noise = 0.0
    for (i in 0 until n) { signal += reference[i].toDouble() * reference[i]; val e = a[i] - reference[i].toDouble(); noise += e * e }
    return 10 * log10(signal / maxOf(noise, 1e-20))
}

/** Writes the measured values of a test to the log (tag SileroEvidence), which the run keeps after it removes the app. */
internal fun record(name: String, values: JSONObject) {
    Log.i("SileroEvidence", "$name $values")
}
