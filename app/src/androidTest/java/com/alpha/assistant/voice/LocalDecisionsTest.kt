package com.alpha.assistant.voice

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.voice.LiveProtocol.PHOTOS
import com.alpha.assistant.voice.LiveProtocol.USER_COMMAND
import com.alpha.assistant.voice.LiveProtocol.USER_OFFER
import com.alpha.assistant.voice.LiveProtocol.USER_STEP
import com.alpha.assistant.voice.LiveProtocol.USER_VIEW
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.zip.CRC32

/**
 * The local decision model on the phone (plan of the local decision model, D4 and D5; Alpha 53): T1 tokenizer parity, T2 model parity,
 * T3 the sure answers and the none of the rest with the go_to rule, and T6 the time of the model in the log. The references come from
 * tools/decisions/make_parity.py. Each test leaves a record in the files of the app (local-decisions/), which the
 * run pulls to evidence/local-decisions/.
 */
class LocalDecisionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** T1: the Kotlin tokenizer gives the ids of the Python tokenizers library for each text of the reference. */
    @Test fun tokenizerParity() {
        val reference = testJson("decisions/tokenizer-parity.json")
        val texts = reference.getJSONArray("texts")
        val ids = reference.getJSONArray("ids")
        val startedAt = SystemClock.elapsedRealtime()
        val tokenizer = context.assets.open("decisions/tokenizer.json").use { BpeTokenizer.read(it) }
        val loadMs = SystemClock.elapsedRealtime() - startedAt
        val faults = ArrayList<String>()
        var tokens = 0
        for (i in 0 until texts.length()) {
            val expected = ints(ids.getJSONArray(i))
            val got = tokenizer.encode(texts.getString(i))
            tokens += got.size
            if (!expected.contentEquals(got)) faults += "text $i: expected ${expected.take(12)} got ${got.take(12)}"
        }
        localRecord("t1-tokenizer-parity", listOf("Texts: ${texts.length()}, tokens: $tokens, load: $loadMs ms",
            "Expected: all equal. Observed: ${texts.length() - faults.size} equal, ${faults.size} different") + faults.take(20))
        assertTrue(texts.length() >= 500)
        assertEquals(faults.joinToString("\n"), 0, faults.size)
    }

    /**
     * T2: for each case of the reference (decide.py of the model folder on the shipped graph), the app packs the same row (CRC-32 of the
     * ids and the marker positions), also when it asks only some questions, and gives the same choice with a probability within 0.02.
     * The rows where the take (probability at or over the limit) differs are counted in the record.
     */
    @Test fun modelParity() {
        val reference = testJson("decisions/model-parity.json")
        val fixtures = reference.getJSONArray("fixtures")
        val lines = ArrayList<String>()
        var rowFaults = 0
        var flips = 0
        var answers = 0
        var takeDiffers = 0
        var largest = 0.0
        for (f in 0 until fixtures.length()) {
            val fixture = fixtures.getJSONObject(f)
            val spec = ModelSpec(fixture.getJSONObject("model"))
            val limits = spec.questions.associate { it.name to it.limit }
            val local = LocalDecisions(context, spec)
            local.open()
            assertTrue("The model of ${fixture.getString("name")} did not load", runBlocking { local.awaitReady() })
            val cases = fixture.getJSONArray("cases")
            var fixtureLargest = 0.0
            for (c in 0 until cases.length()) {
                val case = cases.getJSONObject(c)
                val questions = PhraseQuestions(case.optText("scene"), case.getString("words"), case.optText("hint"), emptyList())
                val expected = case.getJSONArray("rows").getJSONObject(0)
                // The row holds the blocks of all questions whose slots have values, whatever the app asks.
                for (asked in listOf(questions, questions.only(setOf(USER_COMMAND)))) {
                    val row = local.pack(asked)
                    if (row == null || crc(row.ids) != expected.getLong("crc") || row.ids.size != expected.getInt("length") ||
                        !row.markers.contentEquals(ints(expected.getJSONArray("markers")))) {
                        rowFaults++
                        lines += "case $c (only ${asked.only}): row ${row?.ids?.size} ${row?.markers?.toList()}, expected length " +
                            "${expected.getInt("length")}, markers ${expected.getJSONArray("markers")}"
                    }
                }
                val got = checkNotNull(runBlocking { local.decide(questions) }) { "No answer for case $c" }
                val expectedAnswers = case.getJSONObject("answers")
                for (name in expectedAnswers.keys()) {
                    val want = expectedAnswers.getJSONObject(name)
                    val answer = got.find { it.name == name }
                    answers++
                    if (answer == null) { flips++; lines += "case $c $name: no answer"; continue }
                    val diff = kotlin.math.abs(answer.confidence - want.getDouble("p"))
                    fixtureLargest = maxOf(fixtureLargest, diff)
                    val limit = limits.getValue(name)
                    if ((answer.confidence >= limit) != (want.getDouble("p") >= limit)) {
                        takeDiffers++
                        lines += String.format(Locale.ROOT, "case %d %s: take differs, %s at %.5f, expected %.5f, limit %.5f", c, name, answer.choice,
                            answer.confidence, want.getDouble("p"), limit)
                    }
                    if (answer.choice != want.getString("choice")) {
                        flips++
                        lines += String.format(Locale.ROOT, "case %d %s: %s at %.4f, expected %s at %.4f (margin %.5f)", c, name, answer.choice,
                            answer.confidence, want.getString("choice"), want.getDouble("p"), want.getDouble("margin"))
                    }
                }
            }
            largest = maxOf(largest, fixtureLargest)
            lines += String.format(Locale.ROOT, "Fixture %s: %d cases, largest probability difference %.5f", fixture.getString("name"),
                cases.length(), fixtureLargest)
            local.close()
        }
        localRecord("t2-model-parity", listOf("Graph: ${reference.getString("graph")}, model ${reference.getString("version")}", "Answers: $answers",
            "Expected: equal rows (also with only the command asked), equal choices, probability difference at most 0.02.",
            String.format(Locale.ROOT, "Observed: %d row faults, %d different choices, largest difference %.5f, take differs on %d answers",
                rowFaults, flips, largest, takeDiffers)) + lines)
        assertTrue(answers >= 300)
        assertEquals(0, rowFaults)
        assertEquals(0, flips)
        assertTrue("Largest difference $largest", largest <= 0.02)
    }

    /**
     * Alpha 53, D2: «На телефоне» answers every question of the phrase alone. An answer at or over its limit acts; an answer under its limit is
     * the none choice of its question. A go_to command acts only with a sure step that is not none. The photos question is local too: the
     * shipped model.json gives a limit to each of its four questions. A model that ran gives a list, also when nothing is sure.
     */
    @Test fun theSureAnswersActAndTheRestIsNone() {
        val lines = ArrayList<String>()
        val spec = checkNotNull(ModelSpec.read(context))
        assertEquals(setOf(USER_COMMAND, USER_STEP, USER_OFFER, USER_VIEW), LocalDecisions(context, spec).limits.keys)
        val phrase = PhraseQuestions("На экране сцена «Тест». Шаги сцены:\n1. А: а.\n2. Б: б.\n3. В: в.", "Покажи второй шаг", "Хочешь, покажу ещё?", emptyList())
        val local = ScriptedLocal { null }
        val decisions = PhoneDecisions(local)
        fun run(vararg answers: ClassifierAnswer): Map<String, String> {
            local.answers = { answers.toList() }
            return checkNotNull(runBlocking { decisions.decide(phrase) }).associate { it.name to it.choice }
        }
        assertEquals(mapOf(USER_COMMAND to "next", USER_STEP to "none", USER_OFFER to "accept", USER_VIEW to PHOTOS),
            run(answer(USER_COMMAND, "next", 0.7), answer(USER_STEP, "none", 0.9), answer(USER_OFFER, "accept", 0.6), answer(USER_VIEW, PHOTOS, 0.8)))
        lines += "All sure: each answer acts, photos too"
        assertEquals(mapOf(USER_COMMAND to "none", USER_STEP to "none", USER_OFFER to "none", USER_VIEW to "none"),
            run(answer(USER_COMMAND, "next", 0.5), answer(USER_STEP, "2", 0.5), answer(USER_OFFER, "accept", 0.4), answer(USER_VIEW, PHOTOS, 0.7)))
        lines += "All under the limits: each question is none, and the list is not empty"
        assertEquals(mapOf(USER_COMMAND to "go_to", USER_STEP to "2"), run(answer(USER_COMMAND, "go_to", 0.9), answer(USER_STEP, "2", 0.9)))
        assertEquals(mapOf(USER_COMMAND to "none", USER_STEP to "none"), run(answer(USER_COMMAND, "go_to", 0.9), answer(USER_STEP, "2", 0.3)))
        assertEquals(mapOf(USER_COMMAND to "none", USER_STEP to "none"), run(answer(USER_COMMAND, "go_to", 0.9), answer(USER_STEP, "none", 0.9)))
        lines += "go_to: acts with a sure step 2, none with an unsure step or a sure step none"
        // A question that the phrase does not ask gets no answer, and a model that is not loaded gives no decision.
        assertEquals(mapOf(USER_COMMAND to "next"), checkNotNull(runBlocking {
            local.answers = { listOf(answer(USER_COMMAND, "next", 0.9), answer(USER_OFFER, "accept", 0.9)) }
            decisions.decide(phrase.only(setOf(USER_COMMAND)))
        }).associate { it.name to it.choice })
        local.answers = { null }
        assertNull(runBlocking { decisions.decide(phrase) })
        lines += "Only the asked questions; no model yet: no decision"
        localRecord("t3-sure-or-none", lines)
    }

    /**
     * Alpha 59: the shipped round 9 graph at the shipped limits (command 0.6, step 0.80, offer 0.90, photos 0.75) acts on plain phrases
     * through [PhoneDecisions]: a plain command, a step by its number, an offer accept and refuse, and a photo request. A question about the
     * scene does not act. Each phrase is at least 0.05 from its limit in decide.py of the model folder. A correction that names a step
     * («это второй а не первый …») acts as go_to with round 9 (a known fault of the round, not asserted here).
     */
    @Test fun theShippedModelActsOnPlainPhrases() {
        val spec = checkNotNull(ModelSpec.read(context))
        assertTrue(spec.version, spec.version.startsWith("d9r9-"))
        val local = LocalDecisions(context, spec)
        assertEquals(mapOf(USER_COMMAND to 0.6, USER_STEP to 0.80, USER_OFFER to 0.90, USER_VIEW to 0.75), local.limits)
        local.open()
        assertTrue(runBlocking { local.awaitReady() })
        val decisions = PhoneDecisions(local)
        val ship = "На экране сцена «Как плавает корабль». Шаги сцены:\n1. Корабль: Корабль полый, и вода держит его.\n" +
            "2. Гвоздь: Гвоздь сплошной, и он тонет.\n3. Лодка: Лодка тоже полая и плавает."
        val cases = listOf(
            Triple(PhraseQuestions(ship, "Дальше", null, emptyList()), USER_COMMAND, "next"),
            Triple(PhraseQuestions(ship, "go back", null, emptyList()), USER_COMMAND, "back"),
            Triple(PhraseQuestions(ship, "Да, давай", "Хочешь, покажу, как устроен трюм?", emptyList()), USER_OFFER, "accept"),
            Triple(PhraseQuestions(null, "Давай, включай уже", "Хочешь посмотреть, как муравей-медведь запасает сладкий сироп в своём брюшке — " +
                "сравним с баночкой мёда?", emptyList()), USER_OFFER, "accept"),
            Triple(PhraseQuestions(null, "Покажи фото вомбата", null, emptyList()), USER_VIEW, PHOTOS),
            Triple(PhraseQuestions(ship, "Покажи второй шаг", null, emptyList()), USER_STEP, "2"),
            Triple(PhraseQuestions(null, "Нет, не надо", "Хочешь, покажу, как устроен трюм?", emptyList()), USER_OFFER, "refuse"),
            Triple(PhraseQuestions(ship, "А почему гвоздь тонет?", null, emptyList()), USER_COMMAND, "none"))
        val lines = ArrayList<String>()
        val faults = ArrayList<String>()
        for ((phrase, name, want) in cases) {
            val got = runBlocking { local.decide(phrase) }?.find { it.name == name }
            val acted = runBlocking { decisions.decide(phrase) }?.find { it.name == name }?.choice
            lines += String.format(Locale.ROOT, "«%s» %s: model %s at %.4f, acted %s, expected %s", phrase.words, name, got?.choice, got?.confidence, acted, want)
            if (acted != want) faults += "«${phrase.words}» $name: $acted, expected $want"
        }
        local.close()
        localRecord("t7-shipped-phrases", listOf("Model: ${spec.version}", "Expected: each phrase gives its choice. Observed: ${cases.size - faults.size} of ${cases.size}") + lines)
        assertEquals(faults.joinToString("\n"), 0, faults.size)
    }

    /**
     * T6: the shipped model behind «Модель решений» writes the time of each phrase to the log tag AlphyVoice: numbers only. Every phrase runs
     * the model, as the photos question is local. The record gives the median for the report against the earlier model.
     */
    @Test fun localTimeInTheLog() {
        shell("logcat -c")
        val spec = checkNotNull(ModelSpec.read(context))
        val local = LocalDecisions(context, spec)
        val decisions = ChosenDecisions(mapOf(DecisionModel.PHONE to PhoneDecisions(local))) { DecisionModel.PHONE }
        val loadAt = SystemClock.elapsedRealtime()
        decisions.open()
        assertTrue(runBlocking { local.awaitReady() })
        val loadMs = SystemClock.elapsedRealtime() - loadAt
        val scene = "На экране сцена «Как плавает корабль». Шаги сцены:\n1. Корабль: Корабль полый, и вода держит его.\n" +
            "2. Гвоздь: Гвоздь сплошной, и он тонет.\n3. Лодка: Лодка тоже полая и плавает."
        val words = listOf("Дальше", "Назад", "Покажи лодку", "А почему гвоздь тонет?", "Покажи вомбата", "Повтори", "Да, давай", "Нет")
        val phrases = List(24) { i -> PhraseQuestions(scene.takeIf { i % 4 != 3 }, words[i % words.size],
            "Хочешь, покажу, как устроен трюм?".takeIf { i % 3 == 0 }, emptyList()) }
        phrases.forEach { runBlocking { decisions.decide(it) } }
        val median = decisions.medianMs
        decisions.close()
        val logged = shell("logcat -d -s AlphyVoice:I").lines().filter { "decisions source=PHONE" in it }
        val times = logged.mapNotNull { Regex(" ms=(\\d+)").find(it)?.groupValues?.get(1)?.toLong() }.sorted()
        localRecord("t6-local-time", listOf("Model: ${spec.version}, load $loadMs ms", "Phrases: 24, each runs the model",
            "Local time, ms: median ${times.getOrNull(times.size / 2)}, 95th ${times.getOrNull(times.size * 95 / 100)}, max ${times.lastOrNull()}",
            "Median of the source: $median") + logged)
        assertEquals(24, times.size)
        assertEquals(times[times.size / 2], median)
    }

    private fun testJson(path: String) =
        JSONObject(InstrumentationRegistry.getInstrumentation().context.assets.open(path).use { it.readBytes().decodeToString() })

    private fun shell(command: String): String = InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(command)
        .use { ParcelFileDescriptor.AutoCloseInputStream(it).bufferedReader().readText().trim() }
}

private fun JSONObject.optText(name: String): String? = if (isNull(name)) null else getString(name)

private fun ints(array: JSONArray) = IntArray(array.length()) { array.getInt(it) }

/** The CRC-32 of [ids] as little-endian int32 values, as make_parity.py computes it. */
private fun crc(ids: IntArray): Long {
    val bytes = ByteBuffer.allocate(ids.size * 4).order(ByteOrder.LITTLE_ENDIAN).apply { ids.forEach { putInt(it) } }.array()
    return CRC32().apply { update(bytes) }.value
}

internal fun answer(name: String, choice: String, confidence: Double) = ClassifierAnswer(name, choice, confidence)

/** A scripted local model that answers the four questions of the shipped model.json, with the act lines of the bridge as its limits. */
internal class ScriptedLocal(override val version: String = "test-1",
    override val limits: Map<String, Double> = mapOf(USER_COMMAND to 0.6, USER_STEP to 0.6, USER_OFFER to 0.5, USER_VIEW to 0.75),
    @Volatile var answers: (PhraseQuestions) -> List<ClassifierAnswer>?) : LocalModel {
    val calls = AtomicInteger()
    val opens = AtomicInteger()
    val closes = AtomicInteger()
    val asked = CopyOnWriteArrayList<PhraseQuestions>()
    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? { calls.incrementAndGet(); asked += questions; return answers(questions) }
    override fun open() { opens.incrementAndGet() }
    override fun close() { closes.incrementAndGet() }
}

/** The record of one run of a test of the local decisions, in the files of the app: the run pulls it to evidence/local-decisions/app. */
internal fun localRecord(name: String, lines: List<String>) {
    val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "local-decisions").apply { mkdirs() }
    File(folder, "$name.txt").writeText((listOf("Test: $name", "Uptime: ${SystemClock.uptimeMillis()}") + lines).joinToString("\n", postfix = "\n"))
}
