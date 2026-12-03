package com.alpha.assistant.voice

import android.os.Debug
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The GigaAM recognizer and the Silero phrase end on the phone against the references of tools/gigaam/references.py (sherpa-onnx
 * and kaldi-native-fbank with the same model files, VADIterator of the silero-vad package). Failure cases: features of another
 * shape or scale than the model expects; a decode loop that drops, repeats, or joins tokens differently; a phrase end that
 * comes at a short pause inside the phrase, too late, or too early. Each test writes its values to the log with the tag
 * GigaamEvidence.
 */
class LocalSpeechTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val assets = InstrumentationRegistry.getInstrumentation().context.assets

    private fun samples(path: String) = wavSamples(assets.open(path).use { it.readBytes() })
    private fun json(path: String) = JSONObject(assets.open(path).bufferedReader().use { it.readText() })

    /**
     * T1: the words of each short request and long recording equal the words of sherpa-onnx; the features of one file match knf.
     * A punctuation mark or a capital can differ: the features of the app differ from those of knf by float rounding (about 2e-4),
     * and that moves one mark in one long recording. The record keeps the exact comparison of each text.
     */
    @Test fun recognitionMatchesSherpa() {
        val pssBefore = Debug.getPss()
        GigaamRecognizer(context).use { recognizer ->
            val pssLoaded = Debug.getPss()
            val reference = assets.open("gigaam/features.f32").use { it.readBytes() }.let { bytes ->
                val floats = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                FloatArray(floats.remaining()).also { floats.get(it) }
            }
            // The app gives [1, 64, T]; the reference is [T, 64].
            val features = recognizer.features(samples("voice/explain-atom.wav"))
            val frames = reference.size / 64
            assertEquals(reference.size, features.size)
            var worst = 0f
            for (t in 0 until frames) for (b in 0 until 64) worst = maxOf(worst, abs(features[b * frames + t] - reference[t * 64 + b]))
            val items = JSONArray()
            val differences = mutableListOf<String>()
            for (item in json("gigaam/parity.json").getJSONArray("items").let { a -> List(a.length()) { a.getJSONObject(it) } }) {
                val audio = samples(item.getString("file"))
                val start = System.nanoTime()
                val text = recognizer.recognize(audio)
                val ms = (System.nanoTime() - start) / 1_000_000
                val expected = item.getString("text")
                items.put(JSONObject().put("file", item.getString("file")).put("audio_ms", audio.size / 16).put("decode_ms", ms)
                    .put("equal", text == expected).put("text", text).put("reference", expected))
                if (spokenWords(text) != spokenWords(expected)) differences += "${item.getString("file")}: «$text», not «$expected»"
            }
            val pssDecoded = Debug.getPss()
            gigaamRecord("t1", JSONObject().put("load_ms", recognizer.loadMs).put("feature_max_diff", worst.toDouble()).put("frames", frames)
                .put("pss_kb_before", pssBefore).put("pss_kb_loaded", pssLoaded).put("pss_kb_after_decode", pssDecoded)
                .put("equal", items.length() - differences.size).put("items", items))
            assertTrue("feature difference $worst", worst < 0.01f)
            assertEquals(13, items.length())
            assertEquals(emptyList<String>(), differences)
        }
    }

    /** T2: the phrase end of each case is within 150 ms of VADIterator, and a 300 ms pause inside a phrase does not end it. */
    @Test fun phraseEndMatchesSileroVad() {
        val reference = json("gigaam/vad.json")
        assertEquals(SileroPhraseEnd.PAUSE_MS, reference.getInt("pause_ms"))
        val tolerance = SAMPLE_RATE * 150 / 1000
        val results = JSONArray()
        SileroPhraseEnd(context).use { vad ->
            for (case in reference.getJSONArray("cases").let { a -> List(a.length()) { a.getJSONObject(it) } }) {
                val parts = case.getJSONArray("parts").let { a -> List(a.length()) { a.getString(it) } }
                val pause = ShortArray(SAMPLE_RATE * case.getInt("pause_ms") / 1000)
                val audio = (listOf(ShortArray(SAMPLE_RATE * case.getInt("lead_ms") / 1000)) +
                    parts.flatMapIndexed { i, name -> listOfNotNull(pause.takeIf { i > 0 }, samples("voice/$name.wav")) } +
                    listOf(ShortArray(reference.getInt("tail_samples")))).let { list ->
                    ShortArray(list.sumOf { it.size }).also { all -> var at = 0; list.forEach { it.copyInto(all, at); at += it.size } }
                }
                vad.reset()
                // The blocks of PcmCapture: 100 ms.
                var endedAt = -1
                val block = ShortArray(SAMPLE_RATE / 10)
                var at = 0
                while (at < audio.size && endedAt < 0) {
                    val count = minOf(block.size, audio.size - at)
                    audio.copyInto(block, 0, at, at + count)
                    vad.accept(block, count)
                    at += count
                    if (vad.ended) endedAt = at
                }
                results.put(JSONObject().put("parts", JSONArray(parts)).put("pause_ms", case.getInt("pause_ms")).put("lead_ms", case.getInt("lead_ms"))
                    .put("start", vad.speechStart).put("end", vad.speechEnd).put("ended_at", endedAt)
                    .put("ref_start", case.getInt("start")).put("ref_end", case.getInt("end")).put("ref_ended_at", case.getInt("ended_at")))
                gigaamRecord("t2", JSONObject().put("cases", results))
                assertTrue(case.toString(), endedAt > 0)
                assertTrue("start ${vad.speechStart}: $case", abs(vad.speechStart - case.getInt("start")) <= tolerance)
                assertTrue("end ${vad.speechEnd}: $case", abs(vad.speechEnd - case.getInt("end")) <= tolerance)
                // The block of 100 ms adds its length to the moment that the app sees the end.
                assertTrue("ended at $endedAt: $case", abs(endedAt - case.getInt("ended_at")) <= tolerance + block.size)
            }
        }
    }
}

/** Writes the measured values of a test to the log (tag GigaamEvidence), which the run keeps after it removes the app. */
internal fun gigaamRecord(name: String, values: JSONObject) {
    Log.i("GigaamEvidence", "$name $values")
}
