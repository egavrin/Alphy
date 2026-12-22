package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

/** Use real encrypted Android stores, a real recovery file and the same grants as the provider. */
class CloudPolicyWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val name = "cloud-rules-${UUID.randomUUID()}.db"
    private val account = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation-a")
    private val other = MemoryRecipient(AiProvider.OPENAI, "synthetic-generation-b")
    private val automatic = CloudRule(CloudMode.AUTOMATIC, account)
    private val ask = CloudRule(CloudMode.ASK)
    private val local = CloudRule(CloudMode.DEVICE)
    private val query = "Harbor project"
    private val purpose = MemoryPurpose.CHAT_ANSWER
    private fun open() = MemoryStore(context, name)
    private fun MemoryStore.change(area: MemoryArea, value: CloudRule?, fact: MemoryFact? = null) =
        changeCloudRule(cloudRules().version, area, fact, value, account)
    private fun MemoryStore.select(query: String = this@CloudPolicyWorkflowTest.query, recipient: MemoryRecipient = account) =
        runBlocking { selectCloudRecords(query, recipient, tool = true) }
    private fun MemoryStore.read(selected: MemoryRequestSelection) =
        withRequestFacts(selected, purpose, MemoryProvenance.CLEAN) { it.texts }
    private fun rejects(block: () -> Unit) {
        try { block(); fail("Expected the old request to be refused") }
        catch (_: MemoryRequestInvalidatedException) { }
    }
    @After fun remove() { context.deleteDatabase(name); context.deleteDatabase("restored-$name") }

    @Test fun allSevenAreasKeepExceptionsAcrossReopenAndKeyRotation() {
        val records = open().use { store ->
            val list = MemoryArea.entries.filter { it != MemoryArea.INBOX }.map { area ->
                val row = store.saveExplicitFact("Harbor project ${area.name}", details = MemoryDetails(area, confirmed = true))
                store.change(area, automatic)
                assertEquals(CloudMode.AUTOMATIC, store.cloudRules().mode(row, account))
                store.change(area, local, row)
                store.change(area, ask)
                assertEquals(CloudMode.DEVICE, store.cloudRules().mode(row, account))
                store.change(area, null, row)
                assertEquals(CloudMode.ASK, store.cloudRules().mode(row, account))
                store.change(area, automatic)
                row
            }
            list
        }
        open().use { store ->
            val selected = store.select()
            assertEquals(5, selected.recordIds.size)
            assertFalse(selected.needsReview)
            assertEquals(5, store.read(selected).size)
            assertTrue(store.select(recipient = other).recordIds.isEmpty())
            assertTrue(store.select(recipient = MemoryRecipient(AiProvider.ANTHROPIC, account.generation)).recordIds.isEmpty())
            records.forEach { row ->
                assertEquals(CloudMode.AUTOMATIC, store.cloudRules().mode(row, account))
                store.change(row.details.area, local)
            }
            assertTrue(store.select().recordIds.isEmpty())
            assertFalse(context.getDatabasePath(name).readBytes().decodeToString().contains(account.generation))
        }
    }

    @Test fun anAgreedAreaAnswersInTheChatLikeAnAutomaticArea() {
        val agreed = CloudRule(CloudMode.PROACTIVE, account, grantedAt = 1L)
        assertTrue(runCatching { CloudRule(CloudMode.PROACTIVE, account) }.isFailure)
        assertTrue(runCatching { CloudRule(CloudMode.PROACTIVE, grantedAt = 1L) }.isFailure)
        val area = MemoryArea.WORK
        val row = open().use { store ->
            val row = store.saveExplicitFact("Harbor project uses two reviews", details = MemoryDetails(area, confirmed = true))
            store.change(area, agreed)
            assertThrows(IllegalArgumentException::class.java) { store.change(area, agreed, row) }
            row
        }
        open().use { store ->
            assertEquals(agreed, store.cloudRules().areas.getValue(area))
            assertEquals(CloudMode.AUTOMATIC, store.cloudRules().accessFor(account))
            assertEquals(CloudMode.DEVICE, store.cloudRules().accessFor(other))
            val selected = store.select()
            assertEquals(listOf(row.id), selected.recordIds)
            assertFalse(selected.needsReview)
            assertEquals(listOf(row.text), store.read(selected))
            assertTrue(store.select(recipient = other).recordIds.isEmpty())
            // A lower rule for this record still asks before each use.
            store.change(area, ask, row)
            assertTrue(store.select().needsReview)
            store.change(area, local)
            rejects { store.read(selected) }
            assertTrue(store.select().recordIds.isEmpty())
        }
    }

    @Test fun onlyEligibleStatementsEnterTheToolAndAnotherStoreCanRevokeThem() {
        open().use { store ->
            val work = MemoryArea.WORK
            val space = store.createSpace(SpaceKind.WORKSPACE, "Another workspace")
            val clean = MemoryDetails(work, RecordType.DECISION, confirmed = true)
            val allowed = store.saveExplicitFact("Harbor project · use the north dock", details = clean)
            store.saveExplicitFact("Harbor project · other", details = clean.copy(space = space.id))
            store.saveExplicitFact("Harbor project · expired", details = clean.copy(validUntil = 100L))
            store.saveExplicitFact("Harbor project · hidden", details = clean.copy(origin = Origin.CONNECTOR))
            store.saveExplicitFact("Harbor project · derived", details = clean.copy(confirmed = false, inferred = true))
            store.saveExplicitFact("Harbor project · moved", details = clean.copy(privateHistory = true))
            store.saveExplicitFact("Harbor project · pending", details = clean.copy(processing = Processing.PENDING))
            val block = store.saveExplicitFact("Harbor project · block", details = clean)
            store.change(work, local, block)
            store.change(work, automatic)
            val before = store.select()
            assertEquals(listOf(allowed.id), before.recordIds)
            assertEquals(listOf(allowed.text), store.read(before))
            val grant = store.approve(before, query, account.provider.id, account.generation)
            open().use { peer ->
                peer.change(work, local)
                peer.change(work, automatic)
            }
            rejects { store.withGrant(grant, query, account.provider.id, account.generation) { fail() } }
            val fresh = store.select()
            store.edit(allowed.id, allowed.revision, "Changed decision")
            rejects { store.read(fresh) }
            val updated = store.list().first { it.id == allowed.id }
            store.change(work, automatic, updated)
            val edited = store.select("Changed decision")
            store.delete(updated.id, updated.revision)
            rejects { store.read(edited) }
            assertFalse(store.cloudRules().records.containsKey(updated.id))
        }
    }

    @Test fun explicitReviewHasTheSameRevisionsButNoAutomaticAuthority() {
        open().use { store ->
            val work = MemoryArea.WORK
            val data = MemoryDetails(work, confirmed = true)
            val first = store.saveExplicitFact("Harbor project alpha", details = data)
            val second = store.saveExplicitFact("Harbor project beta", details = data)
            store.change(work, automatic)
            store.change(work, ask, second)
            val both = store.select()
            assertTrue(both.needsReview)
            val one = store.narrow(both, setOf(first.id))
            assertEquals(listOf(first.text), store.read(one))
            val preview = runBlocking { store.selectCloudRecords(query, account, tool = false) }
            assertTrue(preview.needsReview)
            val grant = store.approve(preview, query, account.provider.id, account.generation)
            store.allowPersonalActions(false)
            store.allowPersonalActions(true)
            rejects { store.withGrant(grant, query, account.provider.id, account.generation) { fail() } }
            val fresh = store.select()
            rejects { store.approve(fresh, query, other.provider.id, other.generation) }
            store.change(work, local)
            assertTrue(store.select().recordIds.isEmpty())
        }
    }

    @Test fun restoredRecordsStayOnDeviceEvenInAnAutomaticArea() {
        val pass = "A synthetic backup password"
        val backup = open().use { source ->
            source.saveExplicitFact("Harbor project source", details = MemoryDetails(MemoryArea.WORK, confirmed = true))
            source.change(MemoryArea.WORK, automatic)
            source.backup(pass.toCharArray())
        }
        MemoryStore(context, "restored-$name").use { dest ->
            dest.change(MemoryArea.WORK, automatic)
            dest.restore(backup, pass.toCharArray())
            assertTrue(dest.select().recordIds.isEmpty())
            val incoming = dest.list().single()
            assertEquals(CloudMode.DEVICE, dest.cloudRules().mode(incoming, account))
            dest.change(MemoryArea.WORK, ask, incoming)
            assertEquals(listOf(incoming.text), dest.read(dest.select()))
        }
    }
}
