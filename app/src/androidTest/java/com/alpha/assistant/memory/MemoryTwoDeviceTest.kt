package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

/** The external driver moves only synthetic encrypted changes, public verification codes and public cards. */
class MemoryTwoDeviceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val access = MemoryAccess(areas = setOf(MemoryArea.WORK))
    private val name = "synthetic-cross-device.db"
    private val folder = File(context.noBackupFilesDir, "qa-memory-transfer")
    private fun file(name: String) = File(folder, name)
    private fun read(name: String) = file(name).readBytes()
    private fun write(name: String, data: ByteArray) = file(name).writeBytes(data)
    private val text = "Project Juniper chose the night train."
    private val other = "Second device chose new paper."
    private val source = "Decision: code 0917 is synthetic.".toByteArray()
    private val recovery get() = "Synthetic backup for the Juniper fixture".toCharArray()

    @Test fun transferOnePhase() {
        val phase = InstrumentationRegistry.getArguments().getString("exchange") ?: return
        val exists = context.getDatabasePath(name).exists()
        if (phase == "finish") {
            if (exists) check(context.deleteDatabase(name))
            if (folder.exists()) check(folder.deleteRecursively())
            return
        }
        if (phase.startsWith("create-")) check(!exists && folder.mkdir()) else check(exists)
        MemoryStore(context, name).use { store ->
            if (phase.startsWith("create-")) {
                val peer = store.newPeer(access, "Second test device")
                write("local.card", store.peerCard(peer.id))
                file("local.code").writeText(peer.code)
                if (phase == "create-a") {
                    store.saveExplicitFact(text, details = MemoryDetails(MemoryArea.WORK, RecordType.DECISION))
                    store.saveExplicitFact("Do not transfer this private item", MemoryKind.HEALTH)
                    runBlocking { store.processSource(store.capture("juniper.txt", "text/plain", source, access)) }
                    write("recovery", store.backup(recovery, access))
                }
                return
            }
            val id = store.peers(access).single().id
            fun connect() = store.pairPeer(id, read("remote.card"), file("remote.code").readText())
            fun send() = write("outgoing", store.sendChanges(id))
            fun apply(): PeerPreview {
                val proposal = store.previewChanges(id, read("incoming"))
                store.applyChanges(proposal, emptySet())
                return proposal
            }
            when (phase) {
                "pair-a" -> { connect(); send() }
                "pair-b" -> {
                    connect()
                    assertEquals(2, apply().added)
                    assertThrows(Exception::class.java) { apply() }
                    assertEquals(2, store.list().size)
                    assertArrayEquals(source, store.original(store.list().single { it.hasOriginal }))
                    assertTrue(store.list().all { it.details.disclosure == Disclosure.LOCAL_ONLY && it.details.area == MemoryArea.WORK })
                    val fact = store.list().single { it.text == text }
                    store.edit(fact.id, fact.revision, other)
                    send()
                }
                "accept-a" -> {
                    assertEquals(1, apply().updated)
                    assertEquals(other, store.list().single { it.details.type == RecordType.DECISION }.text)
                    val forgotten = store.list().single { it.hasOriginal }
                    store.delete(forgotten.id, forgotten.revision)
                    send()
                }
                "forget-b" -> {
                    assertEquals(1, apply().removed.size)
                    assertEquals(other, store.list().single().text)
                    assertThrows(ForgottenSource::class.java) { store.capture("copy.txt", "text/plain", source, access) }
                    val result = store.restore(read("recovery"), recovery)
                    assertEquals(1, result.conflicts)
                    assertEquals(1, result.skipped)
                    assertEquals(0, result.added)
                    assertEquals(other, store.list().single().text)
                    send()
                }
                "revoke-a" -> {
                    val waiting = store.previewChanges(id, read("incoming"))
                    store.revokePeer(id)
                    assertThrows(Exception::class.java) { store.applyChanges(waiting, emptySet()) }
                    assertThrows(Exception::class.java) { store.sendChanges(id) }
                    assertEquals(1, store.list().count { it.kind == MemoryKind.HEALTH })
                }
                "restore-b" -> {
                    val restoredName = "synthetic-recovered-juniper.db"
                    require(!context.getDatabasePath(restoredName).exists())
                    try {
                        MemoryStore(context, restoredName).use { target ->
                            assertEquals(2, target.restore(read("recovery"), recovery).added)
                            assertTrue(target.peers(access).isEmpty())
                            assertEquals(text, target.list().single { !it.hasOriginal }.text)
                            assertArrayEquals(source, target.original(target.list().single { it.hasOriginal }))
                        }
                    } finally { context.deleteDatabase(restoredName) }
                }
                else -> error("Unknown exchange phase.")
            }
        }
    }
}
