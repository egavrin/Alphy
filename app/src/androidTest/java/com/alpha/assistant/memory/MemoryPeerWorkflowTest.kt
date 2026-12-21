package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID
import kotlinx.coroutines.runBlocking

/** Two app-private vaults, complete key exchange, file transfer, edit conflict and deletion. */
class MemoryPeerWorkflowTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val access = MemoryAccess(areas = setOf(MemoryArea.WORK))
    private val work = MemoryDetails(MemoryArea.WORK, RecordType.DECISION, subject = "Birch")

    private fun devices(action: (MemoryStore, MemoryStore) -> Unit) {
        val left = "peer-a-${UUID.randomUUID()}.db"
        val right = "peer-b-${UUID.randomUUID()}.db"
        try {
            MemoryStore(context, left).use { a -> MemoryStore(context, right).use { b -> action(a, b) } }
        } finally {
            context.deleteDatabase(left)
            context.deleteDatabase(right)
        }
    }

    private fun pair(a: MemoryStore, b: MemoryStore, scope: MemoryAccess = access): Pair<String, String> {
        val left = a.newPeer(scope, "Folding phone")
        val right = b.newPeer(scope, "Pocket phone")
        a.pairPeer(left.id, b.peerCard(right.id), right.code)
        b.pairPeer(right.id, a.peerCard(left.id), left.code)
        return left.id to right.id
    }

    private fun MemoryStore.takeFile(id: String, data: ByteArray, take: Set<String> = emptySet()): PeerPreview {
        val preview = previewChanges(id, data)
        applyChanges(preview, take)
        return preview
    }

    @Test fun receivedNotesAndLaterEditsCannotInheritAPersonalizedArea() = devices { a, b ->
        val (left, right) = pair(a, b)
        val recipient = MemoryRecipient(com.alpha.assistant.cloud.AiProvider.OPENAI, "peer-test-generation")
        val enabled = CloudRule(CloudMode.AUTOMATIC, recipient)
        for (device in listOf(a, b)) {
            device.changeCloudRule(device.cloudRules().version, MemoryArea.WORK, null, enabled, recipient)
        }
        val row = a.saveExplicitFact("Birch waterfront", details = work)
        fun sync() {
            val review = b.previewChanges(right, a.sendChanges(left))
            b.applyChanges(review, review.conflicts.map { it.local.id }.toSet())
            val incoming = b.list().single()
            assertEquals(CloudMode.DEVICE, b.cloudRules().mode(incoming, recipient))
            assertTrue(runBlocking { b.selectCloudRecords("Birch", recipient, tool = true) }.recordIds.isEmpty())
        }
        sync()
        val local = b.list().single()
        b.changeCloudRule(b.cloudRules().version, MemoryArea.WORK, local, enabled, recipient)
        assertEquals(CloudMode.AUTOMATIC, b.cloudRules().mode(local, recipient))
        a.edit(row.id, row.revision, "Birch revised location")
        sync()
        assertEquals("Birch revised location", b.list().single().text)
    }

    @Test fun onlyMutuallyCheckedCardsInTheSameScopeCanExchange() = devices { a, b ->
        assertThrows(IllegalArgumentException::class.java) { a.newPeer(MemoryAccess(), "Too broad") }
        val left = a.newPeer(access, "Travel device")
        val right = b.newPeer(access, "Home device")
        val health = b.newPeer(MemoryAccess(areas = setOf(MemoryArea.HEALTH)), "Private")
        assertThrows(Exception::class.java) { a.sendChanges(left.id) }
        assertThrows(Exception::class.java) { a.pairPeer(left.id, a.peerCard(left.id), left.code) }
        assertThrows(Exception::class.java) { a.pairPeer(left.id, b.peerCard(health.id), health.code) }
        assertThrows(Exception::class.java) { a.pairPeer(left.id, b.peerCard(right.id), "wrong code") }
        a.pairPeer(left.id, b.peerCard(right.id), right.code)
        b.pairPeer(right.id, a.peerCard(left.id), left.code)
        assertThrows(Exception::class.java) { a.pairPeer(left.id, b.peerCard(health.id), health.code) }
        val only = a.saveExplicitFact("Birch offline transfer sentinel", details = work)
        a.saveExplicitFact("DO NOT SEND", MemoryKind.HEALTH)
        val org = a.createSpace(SpaceKind.WORKSPACE, "Birch")
        a.saveExplicitFact("DO NOT SEND", details = work.copy(space = org.id))
        val data = a.sendChanges(left.id)
        assertFalse(data.decodeToString().contains("Birch"))
        assertFalse(a.peerCard(left.id).decodeToString().contains("Travel"))
        assertThrows(Exception::class.java) { b.previewChanges(health.id, data) }
        val broken = data.clone().apply { set(lastIndex, (last().toInt() xor 1).toByte()) }
        assertThrows(Exception::class.java) { b.previewChanges(right.id, broken) }
        assertTrue(b.list().isEmpty())
        val preview = b.previewChanges(right.id, data)
        assertEquals(1, preview.added)
        assertTrue(b.list().isEmpty())
        b.applyChanges(preview, emptySet())
        assertEquals(only.id, b.list().single().id)
        assertThrows(Exception::class.java) { b.previewChanges(right.id, data) }
        val next = a.sendChanges(left.id)
        val waiting = b.previewChanges(right.id, next)
        b.revokePeer(right.id)
        assertThrows(Exception::class.java) { b.applyChanges(waiting, emptySet()) }
        assertThrows(Exception::class.java) { b.sendChanges(right.id) }
        assertTrue(b.peers(access).isEmpty())
        val newRight = b.newPeer(access, "New device")
        assertThrows(Exception::class.java) { b.pairPeer(newRight.id, a.peerCard(left.id), left.code) }
        assertFalse(context.getDatabasePath(a.name).readBytes().decodeToString().contains("Travel device"))
    }

    @Test fun conflictsRequireReviewAndForgettingTravelsBothWays() = devices { a, b ->
        val (left, right) = pair(a, b)
        val first = a.saveExplicitFact("Option one", details = work)
        val file = "Decision: keep a copy".toByteArray()
        val document = runBlocking {
            a.processSource(a.capture("Notes.txt", "text/plain", file, access))
        }
        b.takeFile(right, a.sendChanges(left))
        assertArrayEquals(file, b.original(b.list().single { it.id == document.id }))
        a.edit(first.id, 1, "Option two")
        b.edit(first.id, 1, "Option three")
        val changed = a.sendChanges(left)
        val preview = b.previewChanges(right, changed)
        assertEquals(first.id, preview.conflicts.single().local.id)
        assertEquals("Option two", preview.conflicts.single().incoming.text)
        b.edit(first.id, 2, "Option four")
        assertThrows(Exception::class.java) { b.applyChanges(preview, setOf(first.id)) }
        b.takeFile(right, changed)
        a.takeFile(left, b.sendChanges(right))
        assertEquals("Option four", a.list().single { it.id == first.id }.text)
        val updated = a.list().single { it.id == first.id }
        val second = b.list().single { it.id == first.id }
        a.edit(first.id, updated.revision, "Option five")
        b.edit(first.id, second.revision, "Option six")
        val clash = b.takeFile(right, a.sendChanges(left), setOf(first.id))
        assertEquals(1, clash.conflicts.size)
        assertEquals("Option five", b.list().single { it.id == first.id }.text)
        val beforeDelete = b.sendChanges(right)
        a.delete(document.id, document.revision)
        a.takeFile(left, beforeDelete)
        assertTrue(a.list().none { it.id == document.id })
        val removal = b.takeFile(right, a.sendChanges(left))
        assertEquals(listOf(document.id), removal.removed.map { it.id })
        assertThrows(ForgottenSource::class.java) { b.capture("Renamed.txt", "text/plain", file, access) }
        val last = b.list().single()
        b.delete(last.id, last.revision)
        a.takeFile(left, b.sendChanges(right))
        assertTrue(a.list().isEmpty())
        assertTrue(b.list().isEmpty())
    }

    @Test fun synchronizedPreferencesNeverGrantModelAccessAndMovedRecordsLeaveThePeer() = devices { a, b ->
        val (left, right) = pair(a, b, MemoryAccess(areas = setOf(MemoryArea.ME)))
        val fact = a.saveExplicitFact("I prefer tea", MemoryKind.PREFERENCE)
        b.takeFile(right, a.sendChanges(left))
        assertFalse(b.list().single().reviewable)
        a.edit(fact.id, 1, "Medical tea", details = MemoryDetails(MemoryArea.HEALTH))
        val out = a.sendChanges(left)
        b.takeFile(right, out)
        assertTrue(b.list().isEmpty())
        assertEquals("Medical tea", a.list().single().text)
        a.takeFile(left, b.sendChanges(right))
        assertEquals("Medical tea", a.list().single().text)
    }
}
