package com.alpha.assistant.voice

import android.os.ParcelFileDescriptor
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.ui.ScriptedDecisions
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
 * The local decision model on the phone (plan of the local decision model, D4 and D5): T1 tokenizer parity, T2 model parity, T3 the
 * states of the proof, T6 the time of the model in the log, T7 the go_to rule, and T8 the photos question that is not local. The
 * references come from tools/decisions/make_parity.py. Each test leaves a record in the files of the app (local-decisions/), which the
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
     * T3: scripted local and cloud sources drive one question from SHADOW through 300 comparisons to LOCAL at 97% and another to CLOUD
     * below it. The counts survive a new proof on the same store (a restart of the app), the cloud answer acts in SHADOW, the off switch
     * sends all to the cloud, and the reset returns to SHADOW. A phrase with every question LOCAL and sure makes no cloud call; with no
     * network a phrase under the limits gives no decision. The photos question is not local: the cloud gets it with each phrase. A trial
     * model keeps every question in SHADOW.
     */
    @Test fun theProofMovesEachQuestion() {
        val store = "local-decisions-proof-test"
        context.deleteSharedPreferences(store)
        val lines = ArrayList<String>()
        val phrase = PhraseQuestions("На экране сцена «Тест». Шаги сцены:\n1. А: а.\n2. Б: б.", "Дальше", "Хочешь, покажу ещё?", emptyList())
        var turn = 0
        val local = ScriptedLocal { listOf(answer(USER_COMMAND, "next", 0.9), answer(USER_STEP, "2", 0.9), answer(USER_OFFER, "accept", 0.9)) }
        val cloud = ScriptedDecisions(answers = { listOf(answer(USER_COMMAND, "next", 0.8), answer(USER_STEP, if (turn < 291) "2" else "3", 0.8),
            answer(USER_OFFER, if (turn < 290) "accept" else "refuse", 0.8), answer(USER_VIEW, PHOTOS, 0.8)) })
        val decisions = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
        repeat(DecisionProof.PROOF_ANSWERS) { index ->
            turn = index
            val got = checkNotNull(runBlocking { decisions.decide(phrase) })
            if (index == 295) assertEquals("In SHADOW the cloud answer acts", "3", got.single { it.name == USER_STEP }.choice)
            if (index == DecisionProof.PROOF_ANSWERS - 2) for (name in listOf(USER_COMMAND, USER_STEP, USER_OFFER)) assertEquals(DecisionState.SHADOW, decisions.state(name))
        }
        lines += "After 300: " + states(decisions)
        assertEquals(DecisionState.LOCAL, decisions.state(USER_COMMAND))
        assertEquals("291 of 300 is 97%", DecisionState.LOCAL, decisions.state(USER_STEP))
        assertEquals("290 of 300 is under 97%", DecisionState.CLOUD, decisions.state(USER_OFFER))
        assertEquals(listOf(300, 291, 290), listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { decisions.proof.agreed(it) })
        val again = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
        assertEquals(states(decisions), states(again))
        lines += "A new proof on the store: " + states(again)
        // LOCAL questions take the phone answer, the CLOUD question the cloud answer (a command none settles nothing, so the cloud runs).
        turn = 400
        val localCalls = local.calls.get()
        val proven = local.answers
        local.answers = { listOf(answer(USER_COMMAND, "none", 0.9), answer(USER_STEP, "2", 0.9), answer(USER_OFFER, "accept", 0.9)) }
        val mixed = checkNotNull(runBlocking { again.decide(phrase) })
        local.answers = proven
        assertEquals(listOf("none", "2", "refuse", PHOTOS), listOf(USER_COMMAND, USER_STEP, USER_OFFER, USER_VIEW).map { name -> mixed.single { it.name == name }.choice })
        assertEquals(localCalls + 1, local.calls.get())
        lines += "LOCAL and CLOUD: ${mixed.map { it.name + "=" + it.choice }}"
        // The off switch: the phone model does not run, and the cloud answers each question.
        again.proof.on = false
        val asked = cloud.asked.size
        val off = checkNotNull(runBlocking { again.decide(phrase) })
        assertEquals(localCalls + 1, local.calls.get())
        assertEquals(asked + 1, cloud.asked.size)
        assertEquals("3", off.single { it.name == USER_STEP }.choice)
        assertTrue(DecisionProof(context, store, local.version).on.not())
        again.proof.on = true
        lines += "Off: the cloud answered ${off.size} questions, the phone model did not run"
        again.proof.reset()
        assertEquals(List(3) { DecisionState.SHADOW }, listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { again.state(it) })
        assertEquals(List(3) { 0 }, listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { again.proof.compared(it) })
        lines += "Reset: " + states(again)

        // Every question LOCAL and sure: no cloud call, also with no network. Under the limits with no network: no decision.
        val sure = ScriptedLocal(version = "test-all-local") { listOf(answer(USER_COMMAND, "next", 0.9), answer(USER_STEP, "2", 0.9), answer(USER_OFFER, "accept", 0.9)) }
        val agreeing = ScriptedDecisions(answers = { listOf(answer(USER_COMMAND, "next", 0.8), answer(USER_STEP, "2", 0.8), answer(USER_OFFER, "accept", 0.8), answer(USER_VIEW, "none", 0.8)) })
        val allLocal = PhoneDecisions(sure, agreeing, DecisionProof(context, store, sure.version))
        repeat(DecisionProof.PROOF_ANSWERS) { runBlocking { allLocal.decide(phrase) } }
        assertEquals(List(3) { DecisionState.LOCAL }, listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { allLocal.state(it) })
        agreeing.answers = { null }
        val calls = agreeing.asked.size
        val offline = checkNotNull(runBlocking { allLocal.decide(phrase) })
        assertEquals(listOf("next", "2", "accept"), listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { name -> offline.single { it.name == name }.choice })
        assertEquals("All LOCAL and a sure command: no cloud call", calls, agreeing.asked.size)
        sure.answers = { listOf(answer(USER_COMMAND, "next", 0.3), answer(USER_STEP, "2", 0.3), answer(USER_OFFER, "accept", 0.3)) }
        assertNull(runBlocking { allLocal.decide(phrase) })
        assertEquals(calls + 1, agreeing.asked.size)
        assertEquals(setOf(USER_COMMAND, USER_STEP, USER_OFFER, USER_VIEW), agreeing.asked.last().only)
        lines += "All LOCAL: a sure command gives no cloud call; under the limits with no network gives no decision"

        // A trial model: every question stays in SHADOW after 300 agreeing answers.
        val trial = ScriptedLocal(trained = false, version = "test-trial") { sure.answers(it)?.map { a -> a.copy(confidence = 0.9) } }
        agreeing.answers = { listOf(answer(USER_COMMAND, "next", 0.8), answer(USER_STEP, "2", 0.8), answer(USER_OFFER, "accept", 0.8), answer(USER_VIEW, "none", 0.8)) }
        val trialDecisions = PhoneDecisions(trial, agreeing, DecisionProof(context, store, trial.version))
        repeat(DecisionProof.PROOF_ANSWERS + 5) { runBlocking { trialDecisions.decide(phrase) } }
        assertEquals(List(3) { DecisionState.SHADOW }, listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { trialDecisions.state(it) })
        assertEquals(305, trialDecisions.proof.compared(USER_COMMAND))
        lines += "Trial model after 305: " + states(trialDecisions)
        context.deleteSharedPreferences(store)
        localRecord("t3-proof-states", lines)
    }

    /**
     * The go_to rule (final contract, section 5): a go_to command of the phone acts only when the phone also takes the step answer and it is
     * not none. Else the command question of that phrase goes to the cloud. In SHADOW such a go_to is not compared.
     */
    @Test fun goToActsOnlyWithAPhoneStep() {
        val store = "local-decisions-go-to-test"
        context.deleteSharedPreferences(store)
        val lines = ArrayList<String>()
        val phrase = PhraseQuestions("На экране сцена «Тест». Шаги сцены:\n1. А: а.\n2. Б: б.\n3. В: в.", "Покажи второй шаг", null, emptyList())
        val local = ScriptedLocal(version = "test-go-to") { null }
        val cloud = ScriptedDecisions(answers = { q -> listOf(answer(USER_COMMAND, "next", 0.8), answer(USER_STEP, "3", 0.8), answer(USER_VIEW, "none", 0.8))
            .filter { q.only == null || it.name in q.only } })
        fun run(command: String, step: String, stepP: Double): Pair<List<ClassifierAnswer>, Set<String>> {
            local.answers = { listOf(answer(USER_COMMAND, command, 0.95), answer(USER_STEP, step, stepP), answer(USER_VIEW, "none", 0.99)) }
            val decisions = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
            val before = cloud.asked.size
            val got = checkNotNull(runBlocking { decisions.decide(phrase) })
            return got to if (cloud.asked.size > before) cloud.asked.last().only.orEmpty() else emptySet()
        }
        fun choices(got: List<ClassifierAnswer>) = listOf(USER_COMMAND, USER_STEP).map { name -> got.single { it.name == name }.choice }

        seed(store, local.version, mapOf(USER_COMMAND to DecisionState.LOCAL, USER_STEP to DecisionState.LOCAL))
        val (taken, askedTaken) = run("go_to", "2", 0.95)
        assertEquals("go_to with a phone step", listOf("go_to", "2"), choices(taken))
        assertEquals("a taken go_to settles the phrase: no cloud call", emptySet<String>(), askedTaken)
        lines += "LOCAL, go_to with step 2 sure: ${choices(taken)}, cloud asked $askedTaken"
        val (none, askedNone) = run("go_to", "none", 0.95)
        assertEquals("go_to with step none goes to the cloud", listOf("next", "none"), choices(none))
        assertEquals(setOf(USER_COMMAND, USER_VIEW), askedNone)
        lines += "LOCAL, go_to with step none sure: ${choices(none)}, cloud asked $askedNone"
        val (unsure, askedUnsure) = run("go_to", "2", 0.3)
        assertEquals("go_to with an unsure step goes to the cloud", listOf("next", "3"), choices(unsure))
        assertEquals(setOf(USER_COMMAND, USER_STEP, USER_VIEW), askedUnsure)
        lines += "LOCAL, go_to with step 2 unsure: ${choices(unsure)}, cloud asked $askedUnsure"
        val (next, askedNext) = run("next", "none", 0.95)
        assertEquals("another command does not need the step", listOf("next", "none"), choices(next))
        assertEquals(emptySet<String>(), askedNext)
        seed(store, local.version, mapOf(USER_STEP to DecisionState.CLOUD))
        val (cloudStep, _) = run("go_to", "2", 0.95)
        assertEquals("a step in CLOUD is not taken by the phone", listOf("next", "3"), choices(cloudStep))
        lines += "LOCAL command, step in CLOUD: ${choices(cloudStep)}"

        // SHADOW: a go_to without a sure step that is not none is not compared; with one, it is.
        context.deleteSharedPreferences(store)
        val shadow = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
        local.answers = { listOf(answer(USER_COMMAND, "go_to", 0.95), answer(USER_STEP, "none", 0.95)) }
        runBlocking { shadow.decide(phrase) }
        assertEquals(0, shadow.proof.compared(USER_COMMAND))
        assertEquals(1, shadow.proof.compared(USER_STEP))
        local.answers = { listOf(answer(USER_COMMAND, "go_to", 0.95), answer(USER_STEP, "2", 0.95)) }
        runBlocking { shadow.decide(phrase) }
        assertEquals(1, shadow.proof.compared(USER_COMMAND))
        lines += "SHADOW: go_to with step none not compared, with step 2 compared"
        context.deleteSharedPreferences(store)
        localRecord("t7-go-to-rule", lines)
    }

    /**
     * The photos question is not local (it failed its bar): with the shipped model.json the phone does not list it, does not take its answer
     * even when every question is LOCAL, and the cloud answers it with each phrase. Its block stays in the row of the model.
     */
    @Test fun photosAreNeverAnsweredByThePhone() {
        val store = "local-decisions-photos-test"
        context.deleteSharedPreferences(store)
        val spec = checkNotNull(ModelSpec.read(context))
        val local = LocalDecisions(context, spec)
        assertEquals(setOf(USER_COMMAND, USER_STEP, USER_OFFER), local.limits.keys)
        val cloud = ScriptedDecisions(answers = { q -> listOf(answer(USER_VIEW, "none", 0.8), answer(USER_COMMAND, "none", 0.8))
            .filter { q.only == null || it.name in q.only } })
        seed(store, spec.version, listOf(USER_COMMAND, USER_STEP, USER_OFFER, USER_VIEW).associateWith { DecisionState.LOCAL })
        val decisions = PhoneDecisions(local, cloud, DecisionProof(context, store, spec.version))
        assertEquals(listOf(USER_COMMAND, USER_STEP, USER_OFFER), decisions.questions)
        decisions.open()
        assertTrue(runBlocking { local.awaitReady() })
        val lines = ArrayList<String>()
        for (words in listOf("Покажи вомбата", "Как выглядит гепард?", "Покажи фото Эйфелевой башни")) {
            val phrase = PhraseQuestions(null, words, null, emptyList())
            val phone = checkNotNull(runBlocking { local.decide(phrase) }).single { it.name == USER_VIEW }
            val got = checkNotNull(runBlocking { decisions.decide(phrase) })
            assertTrue(USER_VIEW in cloud.asked.last().only.orEmpty())
            assertEquals("the cloud answer of the photos question acts", "none", got.single { it.name == USER_VIEW }.choice)
            lines += String.format(Locale.ROOT, "phone photos answer %s at %.4f; acted: %s; cloud asked %s", phone.choice, phone.confidence,
                got.single { it.name == USER_VIEW }.choice, cloud.asked.last().only)
        }
        decisions.close()
        context.deleteSharedPreferences(store)
        localRecord("t8-photos-not-local", lines)
    }

    /**
     * A taken answer that settles the phrase (a command other than none, or accept or refuse to a hint) acts at once: no cloud decision
     * call, no photos question. A taken none still asks the cloud the open questions. Only for questions in LOCAL.
     */
    @Test fun aSettledPhraseMakesNoCloudCall() {
        val store = "local-decisions-settled-test"
        context.deleteSharedPreferences(store)
        val lines = ArrayList<String>()
        val phrase = PhraseQuestions("На экране сцена «Тест». Шаги сцены:\n1. А: а.\n2. Б: б.", "Дальше", "Хочешь, покажу ещё?", emptyList())
        val local = ScriptedLocal(version = "test-settled") { null }
        val cloud = ScriptedDecisions(delayMs = 3_000, answers = { q -> listOf(answer(USER_VIEW, PHOTOS, 0.8), answer(USER_COMMAND, "back", 0.8))
            .filter { q.only == null || it.name in q.only } })
        seed(store, local.version, listOf(USER_COMMAND, USER_STEP, USER_OFFER).associateWith { DecisionState.LOCAL })
        val decisions = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
        for ((command, offer) in listOf("next" to "none", "none" to "accept", "none" to "refuse")) {
            local.answers = { listOf(answer(USER_COMMAND, command, 0.95), answer(USER_STEP, "none", 0.95), answer(USER_OFFER, offer, 0.95),
                answer(USER_VIEW, PHOTOS, 0.99)) }
            val before = cloud.asked.size
            val startedAt = SystemClock.elapsedRealtime()
            val got = checkNotNull(runBlocking { decisions.decide(phrase) })
            val ms = SystemClock.elapsedRealtime() - startedAt
            assertEquals("$command/$offer: no cloud call", before, cloud.asked.size)
            assertTrue("$command/$offer: acted in $ms ms, before the cloud (3000 ms)", ms < 1_000)
            assertEquals(listOf(command, "none", offer), listOf(USER_COMMAND, USER_STEP, USER_OFFER).map { name -> got.single { it.name == name }.choice })
            assertTrue("no photos answer", got.none { it.name == USER_VIEW })
            lines += "LOCAL, command $command, offer $offer: $ms ms, no cloud call, answers ${got.map { it.name + "=" + it.choice }}"
        }
        // A taken none settles nothing: the cloud gets the photos question.
        cloud.delayMs = 0
        local.answers = { listOf(answer(USER_COMMAND, "none", 0.95), answer(USER_STEP, "none", 0.95), answer(USER_OFFER, "none", 0.95)) }
        val got = checkNotNull(runBlocking { decisions.decide(phrase) })
        assertEquals(setOf(USER_VIEW), cloud.asked.last().only)
        assertEquals(PHOTOS, got.single { it.name == USER_VIEW }.choice)
        lines += "LOCAL, all none: cloud asked ${cloud.asked.last().only}"
        // In SHADOW nothing changes: the cloud answers and acts.
        context.deleteSharedPreferences(store)
        val shadow = PhoneDecisions(local, cloud, DecisionProof(context, store, local.version))
        local.answers = { listOf(answer(USER_COMMAND, "next", 0.95), answer(USER_STEP, "none", 0.95), answer(USER_OFFER, "none", 0.95)) }
        val shadowGot = checkNotNull(runBlocking { shadow.decide(phrase) })
        assertEquals("back", shadowGot.single { it.name == USER_COMMAND }.choice)
        lines += "SHADOW, sure next: the cloud answer back acted"
        context.deleteSharedPreferences(store)
        localRecord("t9-settled-phrase", lines)
    }

    /** Writes [states] of the proof of [version] into [store], as the proof stores them. */
    private fun seed(store: String, version: String, states: Map<String, DecisionState>) {
        val edit = context.getSharedPreferences(store, android.content.Context.MODE_PRIVATE).edit()
        states.forEach { (name, state) -> edit.putString("$version/$name/state", state.name) }
        edit.commit()
    }

    /** T6: the shipped model in the composition writes the local time of each phrase to the log tag AlphyVoice: numbers only. */
    @Test fun localTimeInTheLog() {
        val store = "local-decisions-time-test"
        context.deleteSharedPreferences(store)
        shell("logcat -c")
        val spec = checkNotNull(ModelSpec.read(context))
        val local = LocalDecisions(context, spec)
        val decisions = PhoneDecisions(local, ScriptedDecisions(answers = { emptyList() }), DecisionProof(context, store, spec.version))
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
        // A phrase with no scene and no hint has no question that the phone may take (photos is not local): the model does not run.
        val run = phrases.count { it.scene != null || it.hint != null }
        decisions.close()
        val logged = shell("logcat -d -s AlphyVoice:I").lines().filter { "decisions local_ms=" in it }
        val times = logged.mapNotNull { Regex("local_ms=(\\d+)").find(it)?.groupValues?.get(1)?.toLong() }.sorted()
        localRecord("t6-local-time", listOf("Model: ${spec.version}, load $loadMs ms", "Phrases: 24, with a local question: $run",
            "Local time, ms: median ${times.getOrNull(times.size / 2)}, 95th ${times.getOrNull(times.size * 95 / 100)}, max ${times.lastOrNull()}") + logged)
        context.deleteSharedPreferences(store)
        assertEquals(run, times.size)
    }

    private fun states(decisions: PhoneDecisions) = listOf(USER_COMMAND, USER_STEP, USER_OFFER).joinToString { name ->
        "$name ${decisions.state(name)} ${decisions.proof.agreed(name)}/${decisions.proof.compared(name)}"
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

/**
 * A scripted local model that answers the three local questions of the shipped model.json (the photos question is not local) with the
 * act lines of the app as limits. Its [answers] may also hold a photos answer, as the real model does.
 */
internal class ScriptedLocal(override val trained: Boolean = true, override val version: String = "test-1",
    @Volatile var answers: (PhraseQuestions) -> List<ClassifierAnswer>?) : LocalModel {
    override val limits = mapOf(USER_COMMAND to 0.6, USER_STEP to 0.6, USER_OFFER to 0.5)
    val calls = AtomicInteger()
    val opens = AtomicInteger()
    val closes = AtomicInteger()
    val asked = CopyOnWriteArrayList<PhraseQuestions>()
    override fun asks(questions: PhraseQuestions) = limits.keys.filter { it != USER_OFFER || questions.hint != null }.toSet()
    override suspend fun decide(questions: PhraseQuestions): List<ClassifierAnswer>? { calls.incrementAndGet(); asked += questions; return answers(questions) }
    override fun open() { opens.incrementAndGet() }
    override fun close() { closes.incrementAndGet() }
}

/** The record of one run of a test of the local decisions, in the files of the app: the run pulls it to evidence/local-decisions/app. */
internal fun localRecord(name: String, lines: List<String>) {
    val folder = File(InstrumentationRegistry.getInstrumentation().targetContext.getExternalFilesDir(null), "local-decisions").apply { mkdirs() }
    File(folder, "$name.txt").writeText((listOf("Test: $name", "Uptime: ${SystemClock.uptimeMillis()}") + lines).joinToString("\n", postfix = "\n"))
}
