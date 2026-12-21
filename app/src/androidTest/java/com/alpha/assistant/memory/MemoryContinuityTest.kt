package com.alpha.assistant.memory

import android.os.BatteryManager
import android.os.Debug
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.R
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.SecureKeyStore
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.ui.FIXTURE_APP
import com.alpha.assistant.ui.ShellFixture
import com.alpha.assistant.ui.ShellRobot
import com.alpha.assistant.ui.VisibleSemanticRuntime
import java.io.File
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

/** The same test APK source runs before and after an in-place Android package update. */
class MemoryContinuityTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val visible = VisibleSemanticRuntime()

    @Test fun packageUpdate() {
        val phase = InstrumentationRegistry.getArguments().getString("phase") ?: return
        require(phase == "seed" || phase == "verify")
        val prefix = "synthetic-upgrade-dec21"
        val name = "$prefix-memory.db"
        val keys = SecureKeyStore(context, prefix, prefix)
        val marker = File(context.noBackupFilesDir, "$prefix.json")
        val note = "Зимой я выбираю утренние занятия"
        val file = MemoryAttachment("content://fixture/course", "Schedule.txt", "text/plain", "Lesson at noon", false)
        val tool = ToolRecord("saved-tool", 1, 1, FIXTURE_APP, """{"count":7}""", "{}", "chat", true, createdAt = 123L)
        val message = Message("q", "user", "Keep this conversation", 123L, "sent")
        if (phase == "seed") {
            check(!marker.exists() && !context.getDatabasePath(name).exists())
            val manifest = JSONObject()
            MemoryStore(context, name).use { store ->
                val first = store.saveExplicitFact("Before correction", MemoryKind.PREFERENCE)
                store.edit(first.id, 1, note)
                store.saveExplicitFact("Clinic appointment", MemoryKind.HEALTH)
                store.saveExplicitFact("Workshop", MemoryKind.DOCUMENT, file)
                store.saveExplicitFact("Personal statement")
                store.list().forEach { manifest.put(it.id, it.savedAt) }
            }
            ShellStore(context, "$prefix.db").use {
                it.saveConversation(Conversation("chat", "Fixture", 123L, 123L, messages = listOf(message)))
            }
            keys.save("synthetic-offline-credential", AiProvider.OPENAI).getOrThrow()
            ToolStore(context, "$prefix-tools.db").use { it.saveTool(tool, true) }
            marker.writeText(manifest.toString())
        }
        val manifest = JSONObject(marker.readText())
        val from = InstrumentationRegistry.getArguments().getString("fromVault")?.toInt()
        if (phase == "verify" && from != null) {
            android.database.sqlite.SQLiteDatabase.openDatabase(context.getDatabasePath(name).path, null,
                android.database.sqlite.SQLiteDatabase.OPEN_READONLY).use { assertEquals(from.toInt(), it.version) }
        }
        repeat(2) {
            MemoryStore(context, name).use { store ->
                val facts = store.list()
                assertEquals(4, facts.size)
                assertEquals(setOf(note, "Clinic appointment", "Workshop", "Personal statement"), facts.map { it.text }.toSet())
                assertEquals(file, facts.single { it.kind == MemoryKind.DOCUMENT }.attachment)
                assertEquals(2L, facts.single { it.text == note }.revision)
                facts.forEach { assertEquals(manifest.getLong(it.id), it.savedAt) }
                if (phase == "verify") {
                    val book = store.suggestionBook()
                    assertEquals(SuggestionBook(),book)
                    assertEquals(7,MemoryArea.entries.count { book.rules.mode(it) == RememberMode.SUGGEST })
                }
                if (phase == "verify" && from == 6) {
                    val account = MemoryRecipient(AiProvider.OPENAI,checkNotNull(keys.consentIdentity()))
                    val rules = store.cloudRules()
                    assertEquals(mapOf(MemoryArea.ME to CloudRule(CloudMode.AUTOMATIC,account)),rules.areas)
                    val restricted = facts.single { it.text == "Personal statement" }
                    assertEquals(mapOf(restricted.id to RecordCloudRule(MemoryArea.ME,CloudRule.device)),rules.records)
                    assertEquals(CloudMode.DEVICE,rules.mode(restricted,account))
                    assertEquals(CloudMode.AUTOMATIC,rules.mode(facts.single { it.text == note },account))
                } else if (phase == "verify" && from in setOf(5, 7, 8)) runBlocking {
                    // New explicit Me records in v7 already support manual review. A schema
                    // change must preserve that choice without granting automatic use.
                    if (from != 5) {
                        val manual = facts.filter { it.text == note || it.text == "Personal statement" }
                        assertEquals(2, manual.size)
                        assertTrue(manual.all { it.details.disclosure == Disclosure.REVIEW_EACH_TIME && it.reviewable })
                        assertTrue((facts - manual.toSet()).none { it.reviewable })
                    }
                    val account = MemoryRecipient(AiProvider.OPENAI, checkNotNull(keys.consentIdentity()))
                    val rules = store.cloudRules()
                    assertTrue(rules.areas.isEmpty() && rules.records.isEmpty())
                    for (fact in facts) {
                        val manual = fact.text == note || fact.text == "Personal statement"
                        assertEquals(if (manual) CloudMode.ASK else CloudMode.DEVICE, rules.mode(fact, account))
                        assertNull(store.cloudOffer(fact.text, account, store.approvalGeneration))
                        assertTrue(store.selectCloudRecords(fact.text, account, tool = true).recordIds.isEmpty())
                    }
                    val review = store.selectCloudRecords(note, account, tool = false)
                    assertTrue(review.needsReview)
                    assertTrue(facts.single { it.text == note }.id in review.recordIds)
                } else if (phase == "verify") runBlocking {
                    for (fact in facts) {
                        val selection = store.selectForRequest(fact.text, MemoryPurpose.CHAT_DECISION)
                        store.withRequestFacts(selection, MemoryPurpose.CHAT_ANSWER, MemoryProvenance.CLEAN) { projection ->
                            assertTrue("A migrated record became eligible for disclosure", projection.texts.isEmpty())
                            assertEquals(MemoryProvenance.CLEAN, projection.outputProvenance)
                        }
                    }
                }
            }
        }
        assertEquals("synthetic-offline-credential", keys.read().getOrThrow())
        ShellStore(context, "$prefix.db").use { assertEquals(listOf(message), it.load().conversations.single().messages) }
        ToolStore(context, "$prefix-tools.db").use { assertEquals(tool, it.tool(tool.id)) }
        println("Preserved 4 facts, IDs, revisions, timestamps, attachment, chat, saved tool and credential in phase $phase")
        if (phase == "verify") {
            listOf(name, "$prefix.db", "$prefix-tools.db").forEach { context.deleteDatabase(it) }
            keys.clear().getOrThrow()
            context.deleteSharedPreferences(prefix)
            java.security.KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(prefix) }
            check(marker.delete())
        }
    }

    @Test fun offlineArchiveMeasurements() {
        val fixture = ShellFixture("archive-benchmark")
        val robot = ShellRobot("archive-benchmark")
        val name = "${fixture.store.databaseName}-memory.db"
        val report = JSONObject()
        val out = File(context.filesDir, "memory-measurement.json")
        val battery = context.getSystemService(BatteryManager::class.java)
        fun batteryNow() = battery.getLongProperty(BatteryManager.BATTERY_PROPERTY_ENERGY_COUNTER)
        fun millis() = SystemClock.elapsedRealtimeNanos() / 1_000_000.0
        fun sample(key: String, action: () -> Unit) {
            val start = millis()
            action()
            report.accumulate(key, millis() - start)
        }
        val power = MemoryPowerReadings(context)
        report.put("powerStart", power.sample())
        val energy = batteryNow()
        val start = millis()
        val samples = listOf("Trip by train to Cedar Bay", "The project decision was amber", "Уроки музыки по пятницам",
            "I prefer the blue notebook", "Обновить загранпаспорт до мая", "The pottery group meets in July")
        val count = 192
        try {
            MemoryStore(context, name).use { store ->
                sample("writeMs") {
                    repeat(count) { i -> store.saveExplicitFact("Archive $i · " + samples[i % samples.size]) }
                }
            }
            MemoryStore(context, name).use { store ->
                repeat(5) {
                    sample("listMs") { assertEquals(count, store.list().size) }
                }
                val facts = store.list()
                repeat(10) {
                    sample("containsMs") { assertEquals(1, facts.count { it.text.contains("Archive 177", true) }) }
                }
                sample("semanticMs") {
                    val results = runBlocking {
                        com.alpha.assistant.semantic.SemanticRuntime.get(context).rank("music lessons on Fridays",
                            facts.take(18), { it.text })
                    }
                    report.put("vectorHitAt3", results.take(3).any { it.item.text.contains("музыки") })
                }
            }
            fixture.install(saveKey = false)
            fixture.launch().use {
                robot.waitFor(robot.text(R.string.res_memory))
                sample("openToRecordsMs") {
                    robot.click(robot.text(R.string.res_memory))
                    robot.waitUntil(30_000) { fixture.model?.memoryPage?.facts?.size == count && fixture.model?.memoryPage?.busy == false }
                    robot.waitFor(robot.text(R.string.res_search_memory))
                }
                sample("searchToMatchMs") {
                    robot.edit(robot.text(R.string.res_search_memory), "Archive 177")
                    robot.waitFor("Archive 177 · " + samples[177 % samples.size])
                }
                val memory = Debug.MemoryInfo().also { info -> Debug.getMemoryInfo(info) }
                report.put("pssKiB", memory.totalPss)
                report.put("peakRssKiB", File("/proc/self/status").useLines { lines ->
                    lines.first { it.startsWith("VmHWM:") }.filter(Char::isDigit).toLong()
                })
            }
            report.put("records", count).put("elapsedMs", millis() - start)
            report.put("fingerprint", android.os.Build.FINGERPRINT)
            report.put("energyStartNwh", energy).put("energyEndNwh", batteryNow())
            report.put("charging", battery.isCharging)
            report.put("powerEnd", power.sample())
            out.writeText(report.toString(2))
            println("Measurements $report")
        } finally {
            fixture.remove()
            context.deleteDatabase(name)
        }
    }
}
