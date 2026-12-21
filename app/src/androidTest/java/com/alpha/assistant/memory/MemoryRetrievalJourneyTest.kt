package com.alpha.assistant.memory

import android.os.BatteryManager
import android.os.Debug
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.semantic.SemanticIndex
import com.alpha.assistant.semantic.SemanticRecord
import com.alpha.assistant.semantic.SemanticUnavailable
import com.alpha.assistant.semantic.MODEL_BYTES
import com.alpha.assistant.ui.VisibleSemanticRuntime
import com.alpha.assistant.ui.removeSemanticIndexes
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** Only this synthetic comparison puts test vectors in platform AppSearch. Production private vectors remain in RAM. */
class MemoryRetrievalJourneyTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val scope = MemoryAccess(areas = MemoryArea.entries.toSet() - MemoryArea.INBOX, purpose = LocalPurpose.RECALL)
    private fun time() = SystemClock.elapsedRealtimeNanos() / 1e6
    private data class Case(val query: String, val expected: MemoryFact?)

    @Test fun similarIdentifiersCannotReplaceCorrectedOrForgottenEvidence() = runBlocking {
        val name = "lookup-${UUID.randomUUID()}.db"
        val target = "Ticket KJ-47"
        val scope = MemoryAccess(areas = setOf(MemoryArea.ME), purpose = LocalPurpose.RECALL)
        try {
            val original = MemoryStore(context, name).use { store ->
                val saved = store.saveExplicitFact("$target · first itinerary")
                repeat(520) { store.saveExplicitFact("Archived information · ${1000 + it}") }
                store.saveExplicitFact("Ticket KJ-470 · different route")
                store.saveExplicitFact("Ticket BA-47 · different trip")
                store.saveExplicitFact("Ticket code KJ47X")
                store.saveExplicitFact("Workshop 113")
                store.saveExplicitFact("Flight400")
                saved
            }
            MemoryStore(context, name).use { store ->
                suspend fun verify(query: String, expected: List<MemoryFact>) {
                    val ids = expected.map { it.id }
                    assertEquals("Recall for $query", ids, store.recall(query, scope).map { it.record.id })
                    assertEquals("Library for $query", ids, lexicalPassages(query, store.records(scope), 10).map { it.record.id })
                    val selection = store.selectForRequest(query, MemoryPurpose.CHAT_DECISION)
                    store.withRequestFacts(selection, MemoryPurpose.CHAT_ANSWER, MemoryProvenance.CLEAN) {
                        assertEquals("Review for $query", expected.map { fact -> fact.text }, it.texts)
                    }
                }
                verify("ticket kj-47", listOf(original))
                for (query in listOf("KJ47", "Workshop 11", "Flight40")) verify(query, emptyList())
                val changed = store.edit(original.id, original.revision, "Ticket KJ-99 · updated itinerary")
                verify(target, emptyList())
                verify("KJ-99", listOf(changed))
                store.delete(changed.id, changed.revision)
            }
            MemoryStore(context, name).use { store ->
                assertTrue(store.recall("KJ-99", scope).isEmpty())
                assertTrue(store.recall(target, scope).isEmpty())
                assertTrue(store.search(target, 0f, 5).isEmpty())
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test fun compareAcrossSessions() = runBlocking {
        val name = "retrieval-${UUID.randomUUID()}.db"
        val index = "synthetic:$name"
        val testCases = mutableListOf<Case>()
        val report = JSONObject().put("modelBytes", MODEL_BYTES).put("device", android.os.Build.MODEL)
        val out = File(context.filesDir, "qa-retrieval.json")
        val battery = context.getSystemService(BatteryManager::class.java)
        val power = MemoryPowerReadings(context)
        report.put("powerStart", power.sample())
        val start = time()
        val energy = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        val today = LocalDate.now()
        fun at(day: LocalDate) = day.atTime(10, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        val past = at(today.minusMonths(1).withDayOfMonth(12))
        val now = System.currentTimeMillis()
        try {
            MemoryStore(context, name).use { store ->
                fun row(text: String, area: MemoryArea, type: RecordType = RecordType.FACT, date: Long = past, subject: String = "") =
                    store.saveExplicitFact(text, details = MemoryDetails(area, type, observedAt = date, subject = subject))
                fun example(query: String, text: String, area: MemoryArea, type: RecordType = RecordType.FACT, subject: String = "") {
                    testCases.add(Case(query, row(text, area, type, subject = subject)))
                }
                example("decision last month", "Решение проекта · поезд до Перми", MemoryArea.WORK, RecordType.DECISION, "Juniper")
                example("уроки музыки", "Music lessons now meet on Fridays", MemoryArea.LEARNING, RecordType.SKILL)
                example("renew passport", "Обновить загранпаспорт до мая", MemoryArea.LIFE)
                example("цель прошлый месяц", "My goal is to make a field journal", MemoryArea.ME, RecordType.GOAL)
                example("Lena birthday", "Lena · день рождения в июле", MemoryArea.PEOPLE, RecordType.EVENT, "Lena")
                example("Cedar Bay", "Trip by rail to Cedar Bay", MemoryArea.LIFE, RecordType.EVENT)
                example("предпочитаю синий", "I prefer a blue notebook", MemoryArea.ME, RecordType.PREFERENCE)
                example("What breed is the dog?", "My pet is a black Labrador dog named Pepper.", MemoryArea.LIFE)
                example("список покупок", "Список покупок для мастерской", MemoryArea.LIFE)
                example("February report 113", "February report 113 was approved", MemoryArea.WORK)
                example("sleep journal", "Сон и отдых · записал режим сна", MemoryArea.HEALTH)
                example("printing budget", "Бюджет на печать атласа одобрен", MemoryArea.FINANCES)
                val before = row("The Juniper map was coral", MemoryArea.WORK)
                val after = store.edit(before.id, before.revision, "The Juniper map is amber")
                testCases.add(Case("amber", after))
                val removed = row("My lost lighthouse token is KJ444", MemoryArea.LIFE)
                store.delete(removed.id, removed.revision)
                row("We decided to use a ferry instead", MemoryArea.WORK, RecordType.DECISION, now, "Juniper")
                store.saveExplicitFact("Кодовый маркер 441", details = MemoryDetails(MemoryArea.ME, validUntil = now - 1))
                val team = store.createSpace(SpaceKind.WORKSPACE, "Juniper")
                store.saveExplicitFact("KJ444 private team", details = MemoryDetails(MemoryArea.WORK, RecordType.FACT, team.id))
                row("KJ444 ambiguous", MemoryArea.INBOX)
                testCases.addAll(listOf("KJ444", "coral", "Кодовый маркер 441", "lunar eclipse", "решение марсианской экспедиции")
                    .map { Case(it, null) })
                val extras = listOf("Repaired the bicycle", "Garden inventory", "Прогулка по мосту", "Checked proof sheets",
                    "Practice the violin", "Осмотр мастерской", "Take recycling out", "Note about flour",
                    "New cabinet hinges", "Каталог выставки", "Sketch of the park", "Собрать рюкзак")
                repeat(242) { i ->
                    row(extras[i % extras.size] + " · ${1000 + i}",
                        scope.areas.elementAt(i % scope.areas.size), date = at(today.minusDays((i % 166 + 1).toLong())))
                }
            }
            report.put("writeMs", time() - start)
            MemoryStore(context, name).use { store ->
                val records = store.records(scope).filter { it.details.validAt(now) }
                assertEquals(256, records.size)
                report.put("records", records.size)
                val preparedAt = time()
                val prepared = store.prepareRecall(scope) { _, _ -> }
                report.put("ramIndexMs", time() - preparedAt).put("prepared", prepared)
                assertEquals(records.size, prepared)
                assertEquals(0, store.prepareRecall(scope) { _, _ -> })
                val platform = SemanticIndex(context, index)
                val synthetic = records.map { SemanticRecord(it.id, it.revision.toString(), it.text) }
                val version = synthetic.associate { it.id to it.revision }
                val platformAt = time()
                val supported = try {
                    platform.update({ synthetic }) { id, rev -> version[id] == rev }
                    report.put("appSearchIndexMs", time() - platformAt)
                    true
                } catch (_: SemanticUnavailable) { false }
                report.put("appSearch", supported)
                val results = JSONArray()
                val missed = mutableListOf<String>()
                for (test in testCases) {
                    val datum = JSONObject().put("query", test.query).put("present", test.expected != null)
                    suspend fun run(method: String, lookup: suspend () -> List<String>) {
                        val began = time()
                        val list = lookup()
                        val rank = list.indexOf(test.expected?.id) + 1
                        val correct = if (test.expected == null) list.isEmpty() else rank in 1..3
                        datum.put(method, JSONObject().put("ms", time() - began).put("rank", rank)
                            .put("hits", list.size).put("correct", correct))
                        if (method == "hybrid" && !correct) missed.add(test.query)
                    }
                    run("literal") { records.filter { it.text.contains(test.query, true) }.map { it.id }.take(3) }
                    run("lexical") { lexicalPassages(test.query, records, 3).map { it.record.id } }
                    run("vector") { store.rankPrivate(test.query, records, 0).take(3).filter { it.score >= 0.82f }.map { it.item.id } }
                    if (supported) run("appSearch") {
                        platform.search(test.query, 0.82f, 3, { synthetic }, { id, rev -> version[id] == rev }).map { it.id }
                    }
                    run("hybrid") { store.recall(test.query, scope).map { it.record.id } }
                    results.put(datum)
                }
                report.put("queries", results)
                val before = testCases.first().expected!!
                val edited = store.edit(before.id, before.revision, "Decision changed to a bicycle")
                assertEquals(1, store.prepareRecall(scope) { _, _ -> })
                assertTrue(store.recall("Перми", scope).none { it.record.id == before.id })
                store.delete(edited.id, edited.revision)
                assertEquals(0, store.prepareRecall(scope) { _, _ -> })
                assertTrue(store.recall("bicycle", scope).none { it.record.id == edited.id })
                report.put("pssKiB", Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss)
                report.put("peakRssKiB", File("/proc/self/status").useLines { lines ->
                    lines.first { it.startsWith("VmHWM:") }.filter(Char::isDigit).toLong()
                })
                report.put("elapsedMs", time() - start).put("charging", battery.isCharging)
                    .put("energyStartNwh", energy).put("energyEndNwh", battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER))
                report.put("powerEnd", power.sample())
                out.writeText(report.toString(2))
                assertEquals("Unexpected misses or unsupported answers", emptyList<String>(), missed)
            }
        } finally {
            context.deleteDatabase(name)
            removeSemanticIndexes(context, index)
        }
    }
}
