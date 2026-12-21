package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.ui.VisibleSemanticRuntime
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test

class MemoryViewWorkflowTest {
    @get:Rule val visible = VisibleSemanticRuntime()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "view-qa-${UUID.randomUUID()}.db"
    private val health = MemoryAccess(areas = setOf(MemoryArea.HEALTH))
    private val work = MemoryAccess(areas = setOf(MemoryArea.WORK))

    @After fun clear() { context.deleteDatabase(name) }

    @Test fun describeThenSaveReopenCorrectAndForgetWithLiveData() {
        val now = System.currentTimeMillis()
        val saved = MemoryStore(context, name).use { store ->
            fun log(subject: String, quantity: Measure, daysAgo: Int) = store.saveExplicitFact("Reading", MemoryKind.HEALTH,
                details = MemoryDetails(MemoryArea.HEALTH, RecordType.OBSERVATION, subject = subject,
                    observedAt = now - daysAgo * MemoryAgenda.DAY, value = quantity))
            log("Sleep", Measure("7.5", "h"), 6)
            log("Сон", Measure("410", "min"), 2)
            log("Morning walk", Measure("7198", "steps"), 5)
            log("Sleep", Measure("8", "h"), 70)
            log("Temperature", Measure("35", "°C"), 1)
            val a = runBlocking { store.designView("My sleep and activity over the past month", health) }
            val b = runBlocking { store.designView("Мой сон и активность за месяц", health) }
            assertEquals(a, b)
            val binding = requireNotNull(a)
            assertEquals(MemoryComponent.MetricChart, binding.component)
            assertEquals(30, binding.days)
            assertEquals(ViewFocus.SLEEP_ACTIVITY, binding.focus)
            val json = binding.json()
            assertFalse(json.contains("Morning walk") || json.contains("Мой сон"))
            store.saveView(json, health)
        }
        MemoryStore(context, name).use { store ->
            val rendered = store.openView(saved.id, health, now)
            assertEquals(listOf("7198", "410", "7.5"), rendered.records.map { it.details.value!!.amount })
            val source = rendered.records.first()
            val corrected = store.edit(source.id, source.revision, source.text, details = source.details.copy(value = Measure("7250", "steps")))
            assertEquals("7250", store.openView(saved.id, health, now).records.first().details.value?.amount)
            store.delete(corrected.id, corrected.revision)
            assertEquals(2, store.openView(saved.id, health, now).records.size)
            assertTrue(store.openView(saved.id, health, now + 31 * MemoryAgenda.DAY).records.isEmpty())
            assertThrows(IllegalArgumentException::class.java) { store.openView(saved.id, work) }
            assertEquals(listOf(saved), store.savedViews(health))
        }
    }

    @Test fun generatedBindingsNeverAddAnAreaOrCarryExecutableInput() {
        MemoryStore(context, name).use { store ->
            val team = store.createSpace(SpaceKind.WORKSPACE, "Team board")
            val access = MemoryAccess(team.id, team.areas)
            val design = runBlocking { store.designView("Show project decisions over the last 7 days", access) }
            assertEquals(ViewFocus.DECISIONS, design?.focus)
            assertEquals(7, design?.days)
            val saved = store.saveView(requireNotNull(design).json(), access)
            store.saveExplicitFact("Hidden decision", details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION))
            val visible = store.saveExplicitFact("Visible decision", details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, team.id))
            store.saveExplicitFact("Not a decision", details = MemoryDetails(MemoryArea.WORK, RecordType.PROJECT, team.id))
            assertEquals(listOf(visible), store.openView(saved.id, access).records)
            assertThrows(IllegalArgumentException::class.java) { store.openView(saved.id, work) }
            for (query in listOf(" ", "SELECT * FROM memory_facts", "Покажи мой сон", "create view with javascript:alert(1)")) {
                assertNull(query, runBlocking { store.designView(query, access) })
            }
            val invalid = listOf(
                """{"version":1,"component":"Timeline","area":"WORK","focus":"SLEEP"}""",
                """{"version":1,"component":"MetricChart","area":"WORK","area":"HEALTH"}""",
                """{"version":1,"component":"Timeline","area":"WORK","days":9999}""",
                """{"version":1,"component":"Timeline","area":"WORK","sql":"select *"}""",
                """{"version":1,"component":"Timeline","area":"WORK","focus":"ANYTHING"}""",
            )
            for (json in invalid) assertThrows(IllegalArgumentException::class.java) { store.saveView(json, MemoryAccess()) }
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { store.designView("Show my work projects", MemoryAccess(team.id, setOf(MemoryArea.HEALTH))) }
            }
        }
    }
}
