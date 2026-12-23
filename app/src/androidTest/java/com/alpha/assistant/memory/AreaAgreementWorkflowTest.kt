package com.alpha.assistant.memory

import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import com.alpha.assistant.courses.CourseStore
import com.alpha.assistant.memory.MemoryArea.*
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** Writes one record as the talk reader does. [savedAt] is explicit, because an agreement compares times. */
internal fun MemoryStore.writeTalk(
    text: String, area: MemoryArea, savedAt: Long = System.currentTimeMillis(), type: RecordType = RecordType.FACT,
): MemoryFact = transaction {
    val details = MemoryDetails(area, type, origin = Origin.MESSAGE, confirmed = true, privateHistory = true)
    write(MemoryFact(UUID.randomUUID().toString(), text, MemorySource.TALK, 1L, savedAt, details.kind, details = details), true)
}

internal fun MemoryStore.agree(area: MemoryArea, account: MemoryRecipient, includeSaved: Boolean, now: Long) =
    agree(setOf(area), account, includeSaved, now)

/** Real encrypted stores with synthetic records. No provider and no system job takes part. */
class AreaAgreementWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefix = "agreement-${UUID.randomUUID()}"
    private val name = "$prefix-memory.db"
    private val courses = "$prefix-courses.db"
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation-a")
    private val nextKey = account.copy(generation = "synthetic-generation-b")
    private val day = MemoryAgenda.DAY

    private fun <T> open(database: String = name, block: MemoryStore.() -> T) = MemoryStore(context, database).use(block)
    private fun MemoryStore.rule(area: MemoryArea, rule: CloudRule?, fact: MemoryFact? = null, owner: MemoryRecipient = account) =
        changeCloudRule(cloudRules().version, area, fact, rule, owner)
    private fun MemoryStore.note(text: String, area: MemoryArea) =
        saveExplicitFact(text, details = MemoryDetails(area, confirmed = true))

    @After fun remove() {
        for (database in listOf(name, courses, "restored-$name")) {
            context.deleteDatabase(database)
            context.deleteSharedPreferences("private-settings-$database")
        }
    }

    @Test fun oldRecordsStayOnThePhoneUntilTheUserAddsThem() {
        val old = open { note("Synthetic allergy note", HEALTH) }
        val now = old.savedAt + 1
        open {
            assertEquals(AreaState.OPEN, areaState(HEALTH, account, now))
            agree(HEALTH, account, includeSaved = false, now)
            assertEquals(AreaState.AGREED, areaState(HEALTH, account, now))
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), account))
            agree(HEALTH, account, includeSaved = true, now)
        }
        open {
            assertEquals(listOf(old), runFacts(setOf(HEALTH), account))
            // One record "Only on device" is stronger than the area.
            rule(HEALTH, CloudRule.device, old)
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), account))
        }
    }

    @Test fun aLearnedFactAndAFileCanStayOnlyOnDevice() {
        val now = System.currentTimeMillis() - day
        val learned = open {
            agree(HEALTH, account, includeSaved = false, now)
            writeTalk("Sleeps badly after coffee", HEALTH)
        }
        open {
            assertEquals(MemorySource.TALK, list().single().source)
            val file = capture("a.txt", "text/plain", "Synthetic file".toByteArray(), MemoryAccess(areas = setOf(HEALTH)))
            // The file waits for a later stage.
            assertEquals(listOf(learned), runFacts(setOf(HEALTH), account))
            for (record in listOf(learned, file)) {
                rule(HEALTH, CloudRule.device, record)
                assertEquals(CloudMode.DEVICE, cloudRules().records.getValue(record.id).rule.mode)
                // Only a typed record can get a wider rule.
                val version = cloudRules().version
                assertTrue(runCatching { rule(HEALTH, CloudRule(CloudMode.ASK), record) }.isFailure)
                assertTrue(runCatching { rule(HEALTH, CloudRule(CloudMode.AUTOMATIC, account), record) }.isFailure)
                assertEquals(version, cloudRules().version)
            }
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), account))
            rule(HEALTH, null, learned)
            assertEquals(listOf(learned), runFacts(setOf(HEALTH), account))
        }
    }

    @Test fun onlyPermittedRecordsOfTheAgreedAreaAreAvailable() = open {
        val now = System.currentTimeMillis() - day
        agree(HEALTH, account, includeSaved = true, now)
        val typed = note("Typed health note", HEALTH)
        note("Typed work note", WORK)
        val pupil = createSpace(SpaceKind.LEARNER, "Synthetic learner")
        agree(LEARNING, account, includeSaved = true, now)
        saveExplicitFact("Learner note", details = MemoryDetails(LEARNING, space = pupil.id, confirmed = true))
        val health = MemoryDetails(HEALTH, confirmed = true)
        saveExplicitFact("Expired", details = health.copy(validUntil = 100L))
        saveExplicitFact("Pending", details = health.copy(processing = Processing.PENDING))
        saveExplicitFact("Document", details = health.copy(type = RecordType.DOCUMENT))
        val asked = note("Ask before each use", HEALTH)
        rule(HEALTH, CloudRule(CloudMode.ASK), asked)
        assertEquals(listOf(typed), runFacts(MemoryArea.entries.toSet(), account))
        assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH, WORK), nextKey))
        assertEquals(emptyList<MemoryFact>(), runFacts(setOf(WORK), account))
        assertTrue(runCatching { agree(INBOX, account, includeSaved = false, now) }.isFailure)
        allowPersonalActions(false)
        assertTrue(runCatching { agree(WORK, account, includeSaved = false, now) }.isFailure)
        assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), account))
    }

    @Test fun fact_savedAfterTheAgreement_isAvailable() = open {
        val old = note("Before", WORK)
        agree(WORK, account, includeSaved = false, old.savedAt + 1)
        val same = writeTalk("At the agreement", WORK, savedAt = old.savedAt + 1)
        val later = writeTalk("After the agreement", WORK, savedAt = old.savedAt + day)
        assertEquals(setOf(same, later), runFacts(setOf(WORK), account).toSet())
    }

    @Test fun confirmAfterNewKey_keepsLearnedFacts() {
        val now = System.currentTimeMillis() - 9 * day
        val learned = open {
            agree(HEALTH, account, includeSaved = false, now)
            writeTalk("Learned with the first key", HEALTH, savedAt = now + day)
        }
        open {
            assertEquals(AreaState.OPEN, areaState(HEALTH, nextKey, now + day))
            assertEquals(AreaState.OPEN, areaState(HEALTH, null, now + day))
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), nextKey))
            agree(HEALTH, nextKey, includeSaved = false, now + 3 * day)
            assertEquals(now, cloudRules().areas.getValue(HEALTH).grantedAt)
            assertEquals(listOf(learned), runFacts(setOf(HEALTH), nextKey))
            // After the user switches the area off, a new agreement starts again.
            rule(HEALTH, CloudRule.device, owner = nextKey)
            assertEquals(AreaState.OPEN, areaState(HEALTH, nextKey, now + 4 * day))
            agree(HEALTH, nextKey, includeSaved = false, now + 5 * day)
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(HEALTH), nextKey))
        }
    }

    @Test fun notNow_lastsFourteenDays() {
        val now = System.currentTimeMillis()
        open { decline(WORK, now) }
        open {
            assertEquals(AreaState.DECLINED, areaState(WORK, account, now))
            assertEquals(AreaState.DECLINED, areaState(WORK, account, now + 14 * day - 1))
            assertEquals(AreaState.OPEN, areaState(WORK, account, now + 14 * day))
            assertEquals(AreaState.OPEN, areaState(HEALTH, account, now))
            agree(WORK, account, includeSaved = false, now)
            assertEquals(AreaState.AGREED, areaState(WORK, account, now))
            // The tap also ends the earlier answer.
            rule(WORK, CloudRule.device)
            assertEquals(AreaState.OPEN, areaState(WORK, account, now))
        }
    }

    @Test fun manualArea_isManual() = open {
        val now = System.currentTimeMillis()
        changeSuggestions(suggestionBook().rules.copy(modes = mapOf(WORK to RememberMode.MANUAL)))
        assertEquals(AreaState.MANUAL, areaState(WORK, account, now))
        assertEquals(AreaState.MANUAL, areaState(INBOX, account, now))
        // The tap replaces the setting of this area only.
        agree(WORK, account, includeSaved = false, now)
        assertEquals(AreaState.AGREED, areaState(WORK, account, now))
        assertEquals(RememberMode.AUTOMATIC, suggestionBook().rules.mode(WORK))
        assertEquals(RememberMode.SUGGEST, suggestionBook().rules.mode(HEALTH))
        // The same rule from "Cloud memory" has the same effect.
        rule(HEALTH, CloudRule(CloudMode.PROACTIVE, account, now))
        assertEquals(RememberMode.AUTOMATIC, suggestionBook().rules.mode(HEALTH))
        changeSuggestions(suggestionBook().rules.copy(modes = mapOf(WORK to RememberMode.MANUAL)))
        assertEquals(AreaState.MANUAL, areaState(WORK, account, now))
    }

    @Test fun disableCloudRules_closesEveryArea() {
        val now = System.currentTimeMillis() - day
        val areas = MemoryArea.entries - INBOX
        open {
            for (area in areas) {
                agree(area, account, includeSaved = false, now)
                writeTalk("Learned in ${area.name}", area)
            }
            assertEquals(areas.size, runFacts(areas.toSet(), account).size)
        }
        open {
            disableCloudRules(cloudRules().version)
            for (area in areas) assertEquals(AreaState.OPEN, areaState(area, account, now))
            assertEquals(emptyList<MemoryFact>(), runFacts(areas.toSet(), account))
        }
    }

    /** The reader of a new profile finds the first goal, so the switch is on. Each agreement needs the work, so it ends a stop. */
    @Test fun theSwitchIsOnInANewProfileAndWithEachAgreement() = open {
        val now = System.currentTimeMillis()
        assertTrue(goalsEnabled())
        for (area in listOf(WORK, HEALTH)) {
            setGoalsEnabled(false)
            assertFalse(goalsEnabled())
            agree(area, account, includeSaved = false, now)
            assertTrue(goalsEnabled())
        }
    }

    @Test fun severalAreasChangeTogetherOrNotAtAll() = open {
        val now = System.currentTimeMillis()
        val old = cloudRules().version
        val rules = agree(setOf(WORK, HEALTH), account, includeSaved = false, now, old)
        assertEquals(setOf(WORK, HEALTH), rules.areas.filterValues { it.mode == CloudMode.PROACTIVE }.keys)
        assertTrue(runCatching { changeAreas(old, setOf(ME, LIFE), CloudRule(CloudMode.AUTOMATIC, account), account) }
            .exceptionOrNull() is MemoryRequestInvalidatedException)
        assertTrue(runCatching { changeAreas(rules.version, setOf(ME, INBOX), CloudRule(CloudMode.AUTOMATIC, account), account) }.isFailure)
        assertTrue(runCatching { changeAreas(rules.version, setOf(ME), CloudRule(CloudMode.AUTOMATIC, nextKey), account) }.isFailure)
        assertEquals(rules, cloudRules())
    }

    @Test fun chatSearch_neverReturnsATalkRecord() = open {
        val now = System.currentTimeMillis() - day
        val query = "Harbor project"
        agree(WORK, account, includeSaved = true, now)
        agree(ME, account, includeSaved = true, now)
        val typed = note("Harbor project uses the north dock", WORK)
        writeTalk("Harbor project moved to spring", WORK)
        writeTalk("Harbor project is my priority", ME)
        for (tool in listOf(true, false)) {
            val selected = runBlocking { selectCloudRecords(query, account, tool) }
            assertEquals(listOf(typed.id), selected.recordIds)
        }
        assertTrue(runBlocking { search(query, 0f, 10) }.isEmpty())
        assertTrue(runBlocking { selectForRequest(query, MemoryPurpose.CHAT_ANSWER) }.recordIds.isEmpty())
    }

    @Test fun aTalkRecordSurvivesARecoveryFileAndStaysOnTheNewDevice() {
        val pass = "A synthetic backup password"
        val now = System.currentTimeMillis() - day
        val (record, file) = open { writeTalk("Learned before the change", WORK) to backup(pass.toCharArray()) }
        open("restored-$name") {
            agree(WORK, account, includeSaved = true, now)
            restore(file, pass.toCharArray())
            assertEquals(record, list().single())
            assertEquals(emptyList<MemoryFact>(), runFacts(setOf(WORK), account))
        }
    }

    private fun <T> raw(block: SQLiteDatabase.() -> T): T =
        SQLiteDatabase.openDatabase(context.getDatabasePath(name),
            SQLiteDatabase.OpenParams.Builder().addOpenFlags(SQLiteDatabase.NO_LOCALIZED_COLLATORS).build()).use(block)

    /** The exact value of each cell of each table, with no key. */
    private fun rows(): Map<String, List<String>> = raw {
        tablesV8.associateWith { table ->
            rawQuery("SELECT rowid,* FROM $table ORDER BY rowid", null).use { rows ->
                buildList {
                    while (rows.moveToNext()) add((0 until rows.columnCount).joinToString("|") { cell ->
                        if (rows.getType(cell) == Cursor.FIELD_TYPE_BLOB) rows.getBlob(cell).base64()
                        else rows.getString(cell).orEmpty()
                    })
                }
            }
        }
    }

    private fun tables() = raw {
        rawQuery("SELECT name FROM sqlite_master WHERE type='table' AND substr(name,1,7)<>'sqlite_' AND name<>'android_metadata'",
            null).use { rows -> buildSet { while (rows.moveToNext()) add(rows.getString(0)) } }
    }

    /** The tables of version 8 (Alpha 59 and its successors), with every goal type of the present ledger. */
    private fun versionEight() {
        val saved = listOf("Prepare for a synthetic visit" to GoalCapability.VISIT, "Keep a synthetic sleep journal" to GoalCapability.SLEEP,
            "Compare two sorting methods" to GoalCapability.BENCHMARK, "Send the synthetic plan" to GoalCapability.PROMISE,
            "Check the synthetic renewal" to GoalCapability.BILL, "Weekend trip. Pack scarf" to GoalCapability.TRIP,
            "Understand language models" to GoalCapability.LESSON)
        CourseStore(context, courses).use { store ->
            val course = store.practiceFixture("Synthetic course")
            open {
                setGoalsEnabled(true)
                saveGoal("Practice after the course", GoalCapability.COURSE, course = CourseRef(course.id, course.outlineRevision))
                for ((text, kind) in saved) {
                    val dated = kind == GoalCapability.VISIT || DatedGoals.supports(kind)
                    saveGoal(text, kind, if (dated) LocalDate.now().plusDays(1) else null)
                }
                val links = goalViews().filter { it.capability == GoalCapability.BENCHMARK || it.capability == GoalCapability.PROMISE }
                    .map { WeekLink(it.fact.id, it.fact.revision) }.toSet()
                saveGoal("Review my week", GoalCapability.WEEKLY, selection = links)
                for (kind in listOf(GoalCapability.VISIT, GoalCapability.TRIP, GoalCapability.BENCHMARK))
                    setGoalDue(goalViews().single { it.capability == kind }.fact.id)
                prepareGoals()
                assertEquals(GoalCapability.entries.toSet(), goalViews().map { it.capability }.toSet())
                val work = note("Harbor project uses two reviews", WORK)
                rule(WORK, CloudRule(CloudMode.AUTOMATIC, account))
                rule(WORK, CloudRule(CloudMode.ASK), work)
                capture("a.txt", "text/plain", ByteArray(300_000) { 65 }, MemoryAccess(areas = setOf(HEALTH)))
                val space = createSpace(SpaceKind.WORKSPACE, "Synthetic workspace")
                saveView("""{"version":1,"component":"Timeline","area":"WORK"}""", MemoryAccess())
                newPeer(MemoryAccess(areas = setOf(WORK)), "Synthetic peer")
                saveExplicitFact("Workspace note", details = MemoryDetails(WORK, space = space.id))
                val removed = note("Removed note", ME)
                delete(removed.id, removed.revision)
                receiveSuggestions(suggestionBook().rules.version, "chat", "I prefer short answers.",
                    listOf(MemoryProposal("I prefer short answers.", ME))) { true }
                assertEquals(1, suggestionBook().pending.size)
            }
        }
        raw {
            execSQL("DROP TABLE memory_agent_goals")
            execSQL("DROP TABLE memory_agent_runs")
            version = 8
        }
        assertEquals(tablesV8.toSet(), tables())
    }

    @Test fun versionEightVault_opensAsVersionNine_withEqualPayloads() {
        versionEight()
        val before = rows()
        for (table in tablesV8 - "memory_revoked" - "memory_suggestion_receipts") assertTrue(table, before.getValue(table).isNotEmpty())
        assertEquals(9, before.getValue("memory_goals").size)
        open { read { } }
        assertEquals(9, raw { version })
        assertEquals(tablesV8.toSet() + "memory_agent_goals" + "memory_agent_runs", tables())
        assertEquals(before, rows())
        for (table in listOf("memory_agent_goals", "memory_agent_runs"))
            assertEquals(0L, raw { compileStatement("SELECT COUNT(*) FROM $table").simpleQueryForLong() })
        open {
            // Three goals were prepared before the upgrade. Their results are still there.
            assertEquals(3, goalViews().count { it.status == GoalStatus.READY && it.artifact != null })
            assertEquals(CloudMode.AUTOMATIC, cloudRules().areas.getValue(WORK).mode)
            assertEquals(1, suggestionBook().pending.size)
            for (area in MemoryArea.entries - INBOX)
                assertEquals(AreaState.OPEN, areaState(area, account, System.currentTimeMillis()))
        }
    }

    @Test fun oneDamagedRowStopsTheUpgradeAndKeepsVersionEight() {
        versionEight()
        val good = rows()
        for ((table, key) in listOf("memory_goals" to "id", "memory_suggestions" to "id", "memory_cloud_records" to "id",
            "memory_facts" to "id", "memory_views" to "id", "memory_peers" to "id", "memory_forgotten" to "id",
            "memory_spaces" to "id", "memory_originals" to "position")) {
            val column = if (table == "memory_facts") "text" else "payload"
            val (id, bytes) = raw {
                rawQuery("SELECT $key,$column FROM $table ORDER BY rowid DESC LIMIT 1", null).use {
                    check(it.moveToFirst())
                    it.getString(0) to it.getBlob(1)
                }
            }
            fun put(data: ByteArray) = raw { execSQL("UPDATE $table SET $column=? WHERE $key=?", arrayOf(data, id)) }
            put(bytes.copyOf().also { it[it.lastIndex] = (it.last() + 1).toByte() })
            val damaged = rows()
            assertTrue(table, runCatching { open { read { } } }.isFailure)
            assertEquals(table, 8, raw { version })
            assertEquals(tablesV8.toSet(), tables())
            assertEquals(damaged, rows())
            put(bytes)
        }
        assertEquals(good, rows())
        open { read { } }
        assertEquals(9, raw { version })
        assertEquals(good, rows())
    }

    private companion object {
        val tablesV8 = listOf("memory_facts", "memory_suggestion_receipts", "memory_vault", "memory_spaces", "memory_routes",
            "memory_originals", "memory_forgotten", "memory_views", "memory_peers", "memory_revoked", "memory_cloud_defaults",
            "memory_cloud_records", "memory_suggestions", "memory_suggestion_blocks", "memory_goals")
    }
}
