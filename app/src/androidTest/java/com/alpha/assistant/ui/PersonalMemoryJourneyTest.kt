package com.alpha.assistant.ui

import androidx.core.content.FileProvider
import com.alpha.assistant.R
import com.alpha.assistant.memory.*
import java.io.File
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Only synthetic local records. The shell uses the normal Compose destinations, database, and offline models. */
class PersonalMemoryJourneyTest {
    @get:org.junit.Rule internal val recording = SyntheticRecording()
    private val fixture = ShellFixture("memory-areas")
    private val robot = ShellRobot("memory-areas")
    private val database get() = "${fixture.store.databaseName}-memory.db"
    private val page get() = checkNotNull(fixture.model).memoryPage
    private fun click(id: Int) = robot.click(robot.text(id))
    private fun reveal(id: Int) = robot.reveal(robot.text(id))
    private fun wait(id: Int) = robot.waitFor(robot.text(id))
    private fun capture(name: String) {
        robot.waitUntil { !page.busy && !page.loadFailed && page.facts != null }
        robot.captureStep(name)
    }

    @After fun remove() {
        fixture.remove()
        fixture.context.deleteDatabase(database)
        fixture.context.deleteSharedPreferences("private-settings-$database")
    }

    private fun populate() = MemoryStore(fixture.context, database).use { store ->
        val now = System.currentTimeMillis()
        val day = MemoryAgenda.DAY
        fun save(text: String, area: MemoryArea, type: RecordType, subject: String = "", value: Measure? = null,
                 days: Int = 0, due: Int? = null, steps: List<GoalStep> = emptyList(), linkedTo: MemoryFact? = null): MemoryFact {
            val link = linkedTo?.details?.entityId ?: if (type == area.entityType) java.util.UUID.randomUUID().toString() else null
            val data = MemoryDetails(area, type, subject = subject, observedAt = now + days * day, entityId = link,
                value = value, steps = steps, confirmed = true, commitment = due?.let {
                    Commitment(now + day * it, repeat = if (type == RecordType.SUBSCRIPTION) Recurrence.MONTHLY else Recurrence.ONCE)
                })
            return store.saveExplicitFact(text, data.kind, details = data)
        }
        save("Keep Sundays free", MemoryArea.ME, RecordType.PRIORITY)
        save("I prefer a written plan", MemoryArea.ME, RecordType.PREFERENCE)
        save("Finish a field journal", MemoryArea.ME, RecordType.GOAL, steps = listOf(
            GoalStep("Pick a place to observe", true), GoalStep("Sketch the shoreline"), GoalStep("Write a short entry")))
        listOf("7.5", "6.25", "7", "8", "7.75", "7.25", "8.5").forEachIndexed { index, amount ->
            save("Sleep diary · night ${index + 1}", MemoryArea.HEALTH, RecordType.OBSERVATION, "Sleep",
                Measure(amount, "h"), days = index - 6)
        }
        save("Annual check-in", MemoryArea.HEALTH, RecordType.APPOINTMENT, due = 2)
        save("Bring the sleep journal", MemoryArea.HEALTH, RecordType.FACT)
        val lena = save("Lena Park\nWalking club · coastal trails", MemoryArea.PEOPLE, RecordType.RELATIONSHIP, "Friend")
        save("Ilya Reed\nStudio partner", MemoryArea.PEOPLE, RecordType.RELATIONSHIP, "Colleague")
        save("Return Lena’s field guide", MemoryArea.PEOPLE, RecordType.COMMITMENT, "Lena Park", due = 1, linkedTo = lena)
        val skill = save("Identify a bird by its call", MemoryArea.LEARNING, RecordType.SKILL, "Field recording", due = 3)
        save("Match calls to species", MemoryArea.LEARNING, RecordType.ASSESSMENT, "Listening quiz", Measure("75", "%"), days = -3, linkedTo = skill)
        save("Record ten seconds of ambience", MemoryArea.LEARNING, RecordType.SKILL, "Field recording")
        val project = save("Shoreline atlas", MemoryArea.WORK, RecordType.PROJECT, "Cartography")
        save("Use offline tiles for the atlas", MemoryArea.WORK, RecordType.DECISION, "Shoreline atlas", days = -46, linkedTo = project)
        save("Check map proofs with the printer", MemoryArea.WORK, RecordType.DEPENDENCY, "Shoreline atlas", due = 1, linkedTo = project)
        listOf("18.45", "47.40", "38.10", "68.30", "24.60").forEachIndexed { i, amount ->
            save("Rail ticket ${i+1}", MemoryArea.FINANCES, RecordType.EXPENSE, "Transport", Measure(amount, "EUR"), days = -i * 28)
        }
        save("Atlas storage", MemoryArea.FINANCES, RecordType.SUBSCRIPTION, value = Measure("4.90", "EUR"), due = 4)
        save("Travel allowance", MemoryArea.FINANCES, RecordType.BUDGET, value = Measure("180", "EUR"))
        save("Coastal railway trip", MemoryArea.LIFE, RecordType.EVENT, "Travel", due = 6)
        save("Renew the library card", MemoryArea.LIFE, RecordType.COMMITMENT, due = 3)
        save("Service the bicycle", MemoryArea.LIFE, RecordType.COMMITMENT, due = 5)
    }

    @Test fun sevenAreasAndOfflineSources() {
        populate()
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            if (androidx.test.platform.app.InstrumentationRegistry.getArguments().getString("portrait") == "true") {
                scenario.onActivity { it.requestedOrientation = android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
                robot.waitUntil {
                    fixture.context.resources.configuration.orientation == android.content.res.Configuration.ORIENTATION_PORTRAIT
                }
            }
            click(R.string.res_memory)
            wait(R.string.res_your_memory)
            capture("01-memory")
            val areas = listOf(R.string.vault_me to "Keep Sundays free", R.string.vault_health to "Annual check-in",
                R.string.vault_people to "Lena Park", R.string.vault_learning to "Identify a bird by its call",
                R.string.vault_work to "Use offline tiles for the atlas", R.string.vault_finances to "Atlas storage",
                R.string.vault_life to "Coastal railway trip")
            areas.forEachIndexed { index, (area, example) ->
                reveal(area)
                click(area)
                robot.waitUntil { page.area == MemoryArea.entries[index] }
                wait(area)
                capture("0${index + 2}-${page.area!!.name.lowercase()}")
                robot.reveal(example, forward = null)
                robot.click(example)
                wait(R.string.res_ask_record)
                if (index == 2) {
                    scenario.recreate()
                    robot.waitFor("Lena Park")
                    robot.reveal(robot.text(R.string.vault_linked), forward = null)
                    robot.reveal("Return Lena’s field guide", forward = null)
                    capture("people-detail")
                }
                check(page.selectedId != null)
                robot.back()
                robot.waitUntil { page.selectedId == null }
                robot.back()
                robot.waitUntil { page.area == null }
            }
            robot.reveal(robot.text(R.string.res_search_memory), forward = false)
            robot.edit(robot.text(R.string.res_search_memory), "решение atlas")
            robot.hideKeyboard(scenario)
            robot.waitUntil { page.query == "решение atlas" }
            robot.reveal("Use offline tiles for the atlas", forward = null)
            val ranked = robot.texts()
            val decision = ranked.indexOfFirst { "Use offline tiles for the atlas" in it }
            val subscription = ranked.indexOfFirst { "Atlas storage" in it }
            assertTrue("The requested decision must outrank the unrelated subscription", decision >= 0 && (subscription < 0 || decision < subscription))
            capture("09-search")
            robot.reveal(robot.text(R.string.res_clear_search), forward = false)
            click(R.string.res_clear_search)
            reveal(R.string.vault_coming)
            click(R.string.vault_coming)
            robot.waitUntil { page.panel == MemoryPanel.UPCOMING }
            robot.reveal("Return Lena’s field guide", forward = null)
            capture("10-coming")
            assertEquals(0, fixture.provider.calls)
        }
    }

    @Test fun quickCaptureEditMoveAndForgetWithoutAnAccount() {
        fixture.install(saveKey = false)
        fixture.launch().use { scenario ->
            click(R.string.res_memory)
            wait(R.string.memory_empty)
            capture("empty-library")
            click(R.string.res_list_menu)
            click(R.string.memory_add)
            robot.edit(robot.text(R.string.memory_text), "Study the shoreline")
            robot.hideKeyboard(scenario)
            reveal(R.string.memory_save)
            click(R.string.memory_save)
            wait(R.string.res_ask_record)
            assertEquals(MemoryArea.INBOX, page.facts!!.single().details.area)
            reveal(R.string.memory_edit)
            click(R.string.memory_edit)
            robot.edit(robot.text(R.string.memory_text), "Learn to draw a map")
            robot.hideKeyboard(scenario)
            click(R.string.vault_inbox)
            click(R.string.vault_learning)
            reveal(R.string.memory_save)
            click(R.string.memory_save)
            robot.waitUntil { page.facts?.singleOrNull()?.revision == 2L && !page.busy }
            scenario.recreate()
            robot.waitFor("Learn to draw a map")
            assertEquals(MemoryArea.LEARNING, page.facts!!.single().details.area)
            capture("corrected-note")
            reveal(R.string.memory_delete)
            click(R.string.memory_delete)
            wait(R.string.memory_delete_title)
            click(R.string.memory_delete)
            wait(R.string.memory_empty)
            assertEquals(0, fixture.provider.calls)
        }
        MemoryStore(fixture.context, database).use { assertTrue(it.list().isEmpty()) }
    }

    @Test fun createCorrectAndForgetATypedRecordInEveryArea() {
        fixture.install(saveKey = false)
        val cases = listOf(
            Triple(MemoryArea.ME, RecordType.PRIORITY, "Read before breakfast"),
            Triple(MemoryArea.HEALTH, RecordType.OBSERVATION, "Overnight diary"),
            Triple(MemoryArea.PEOPLE, RecordType.RELATIONSHIP, "Rowan Green"),
            Triple(MemoryArea.LEARNING, RecordType.SKILL, "Read a contour map"),
            Triple(MemoryArea.WORK, RecordType.DECISION, "Use waterproof ink"),
            Triple(MemoryArea.FINANCES, RecordType.EXPENSE, "Train ticket"),
            Triple(MemoryArea.LIFE, RecordType.EVENT, "Weekend railway trip"),
        )
        fixture.launch().use { scenario ->
            fun tap(id: Int) { robot.reveal(robot.text(id), forward = null); click(id) }
            fun write(id: Int, value: String) {
                robot.reveal(robot.text(id), forward = null)
                robot.edit(robot.text(id), value)
                robot.hideKeyboard(scenario)
            }
            click(R.string.res_memory)
            wait(R.string.memory_empty)
            for ((area, type, title) in cases) {
                tap(area.label)
                robot.waitUntil { page.area == area }
                tap(R.string.res_list_menu)
                click(type.label)
                write(R.string.memory_text, title)
                when (type) {
                    RecordType.OBSERVATION -> {
                        write(R.string.vault_metric, "Sleep")
                        write(R.string.vault_amount, "7.5")
                    }
                    RecordType.EXPENSE -> {
                        write(R.string.vault_amount, "12.35")
                        write(R.string.vault_currency, "EUR")
                    }
                    else -> Unit
                }
                tap(R.string.memory_save)
                robot.waitUntil { !page.busy && page.facts?.singleOrNull()?.text == title }
                val record = page.facts!!.single()
                assertEquals(area, record.details.area)
                assertEquals(type, record.details.type)
                if (type == RecordType.OBSERVATION) assertEquals(Measure("7.5", "h"), record.details.value)
                if (type == RecordType.EXPENSE) assertEquals(Measure("12.35", "EUR"), record.details.value)
                assertTrue(record.details.confirmed)
                val correction = "$title · revised"
                tap(R.string.memory_edit)
                write(R.string.memory_text, correction)
                tap(R.string.memory_save)
                robot.waitUntil { !page.busy && page.facts?.singleOrNull()?.revision == record.revision + 1 }
                scenario.recreate()
                robot.waitFor(correction)
                val current = page.facts!!.single()
                assertEquals(record.id, current.id)
                assertEquals(record.details.value, current.details.value)
                assertEquals(correction, current.text)
                assertFalse(current.reviewable)
                capture("edit-${area.name.lowercase()}")
                tap(R.string.memory_delete)
                wait(R.string.memory_delete_title)
                click(R.string.memory_delete)
                robot.waitUntil { !page.busy && page.facts?.isEmpty() == true && page.selectedId == null }
                wait(if (area == MemoryArea.LEARNING) R.string.vault_no_skills else R.string.memory_empty)
                tap(R.string.res_memory_back)
                robot.waitUntil { page.area == null }
                MemoryStore(fixture.context, database).use { assertTrue(it.list().isEmpty()) }
            }
            assertEquals(0, fixture.provider.calls)
            assertTrue(fixture.store.load().conversations.isEmpty())
        }
    }

    @Test fun documentDurabilityDedupAndDeliberateReAdd() {
        val dir = File(fixture.context.filesDir, "shared-images").apply { mkdirs() }
        val file = File.createTempFile("atlas", ".txt", dir).apply { writeText("Decision: keep maps offline\nRoute 44 at 7 AM.") }
        val uri = FileProvider.getUriForFile(fixture.context, "${fixture.context.packageName}.chat-camera", file)
        fixture.install(saveKey = false)
        try {
            fixture.launch().use { scenario ->
                click(R.string.res_memory)
                wait(R.string.memory_empty)
                scenario.onActivity { page.changeGrouping(true); page.saveDocument(uri) }
                robot.waitUntil { page.facts?.singleOrNull()?.details?.processing == Processing.READY && !page.busy }
                val record = page.facts!!.single()
                assertEquals(RecordType.DECISION, record.details.type)
                assertTrue(record.details.inferred)
                assertEquals(file.readText(), record.attachment?.text)
                capture("document-ready")
                scenario.onActivity { page.saveDocument(uri) }
                robot.waitUntil { !page.busy }
                assertEquals(record, page.facts!!.single())
                reveal(R.string.memory_delete)
                click(R.string.memory_delete)
                wait(R.string.memory_delete_title)
                click(R.string.memory_delete)
                wait(R.string.memory_empty)
                scenario.onActivity { page.saveDocument(uri) }
                wait(R.string.vault_readd)
                assertTrue(page.facts!!.isEmpty())
                click(R.string.vault_readd)
                robot.waitUntil { page.facts?.singleOrNull()?.details?.processing == Processing.READY }
                assertNotEquals(record.id, page.facts!!.single().id)
                assertEquals(0, fixture.provider.calls)
            }
        } finally { file.delete() }
    }
}
