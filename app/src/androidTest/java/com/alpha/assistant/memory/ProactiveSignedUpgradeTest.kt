package com.alpha.assistant.memory

import android.database.sqlite.SQLiteDatabase
import android.os.Build
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.SeparateDeviceSet
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.tools.ToolRecord
import com.alpha.assistant.tools.ToolStore
import com.alpha.assistant.ui.FIXTURE_APP
import java.io.File
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test

/** Only the disposable emulator runner supplies a phase. Never seed an existing installation. */
@SeparateDeviceSet("isolated signed Alpha 59 emulator update with explicit proactiveUpgrade phase")
class ProactiveSignedUpgradeTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val marker = File(context.noBackupFilesDir, "proactive-upgrade-test.ids")
    private val memory = "alpha-memory.db"
    private val probe = "proactive-upgrade-interruption.db"
    private val app = ToolRecord("saved-comparison", 1, 1, FIXTURE_APP, """{"count":7}""",
        JSONObject(FIXTURE_APP).getJSONObject("ui").toString(), "upgrade-chat", true, createdAt = 123L)

    @Test fun signedUpdate() {
        val phase = InstrumentationRegistry.getArguments().getString("proactiveUpgrade")
        assumeTrue(phase != null)
        require(Build.FINGERPRINT.contains("sdk_gphone") && context.packageName == "com.alpha.assistant")
        require(Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON) == 1)
        when (phase) {
            "seed" -> seed()
            "recovery" -> recovery()
            "verify" -> verifyCurrent()
            else -> error("Unknown upgrade phase")
        }
        checkData()
    }

    private fun seed() {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        check(info.longVersionCode == 59L && !marker.exists())
        for (name in listOf(memory, probe, "alpha.db", "alpha-tools.db")) check(!context.getDatabasePath(name).exists())
        // Invoke the public methods on the installed Alpha 59 APK. The new overloads do not exist there.
        val save = MemoryStore::class.java.getMethod("saveExplicitFact", String::class.java)
        val edit = MemoryStore::class.java.getMethod("edit", String::class.java, Long::class.javaPrimitiveType, String::class.java)
        for (name in listOf(memory, probe)) {
            MemoryStore(context, name).use { store ->
                val first = save.invoke(store, "Before correction") as MemoryFact
                edit.invoke(store, first.id, 1L, "Revised study time")
                val second = save.invoke(store, "Keep the paper notebook") as MemoryFact
                if (name == memory) marker.writeText(first.id + "\n" + second.id)
            }
        }
        ShellStore(context, "alpha.db").use { store ->
            store.saveConversation(Conversation("upgrade-chat", "Planning", 123L, 123L))
            // The Message constructor changed. Use the existing chat wire format, then load and resave with Alpha 59.
            val body = store.readableDatabase.rawQuery("SELECT body FROM conversations", null).use {
                check(it.moveToFirst())
                JSONObject(it.getString(0))
            }
            body.getJSONArray("messages").put(JSONObject("""{"id":"q","role":"user","text":"Compare plans","createdAt":123,"status":"sent","attachments":[]}"""))
            store.writableDatabase.execSQL("UPDATE conversations SET body=? WHERE id='upgrade-chat'", arrayOf(body.toString()))
            store.saveConversation(store.load().conversations.single())
        }
        ToolStore(context, "alpha-tools.db").use { it.saveTool(app, true) }
        database(probe) {
            check(version == 2)
            // Fail on the second row, after the first write. Only the test probe contains this injected wrong type.
            execSQL("UPDATE memory_facts SET text=CAST(text AS BLOB) WHERE revision=1")
        }
        database(memory) { check(version == 2) }
    }

    private fun recovery() {
        val before = probeRows()
        check(before.size == 2 && before.last().endsWith("blob"))
        assertThrows(IllegalStateException::class.java) { MemoryStore(context, probe).use { it.list() } }
        assertEquals(before, probeRows())
        database(probe) {
            check(version == 2)
            execSQL("UPDATE memory_facts SET text=CAST(text AS TEXT) WHERE revision=1")
        }
        MemoryStore(context, probe).use { store ->
            assertEquals(setOf("Revised study time", "Keep the paper notebook"), store.list().map { it.text }.toSet())
        }
        database(probe) { check(version == 9) }
    }

    private fun probeRows() = database(probe) {
        rawQuery("SELECT id,revision,hex(text),typeof(text) FROM memory_facts ORDER BY rowid", null).use { rows ->
            buildList { while (rows.moveToNext()) add((0..3).joinToString("|") { rows.getString(it) }) }
        }
    }

    private fun verifyCurrent() {
        database(memory) {
            assertEquals(9, version)
            rawQuery("SELECT typeof(text) FROM memory_facts", null).use { rows ->
                while (rows.moveToNext()) assertEquals("blob", rows.getString(0))
            }
        }
        MemoryStore(context, memory).use { store ->
            assertTrue(store.list().all { it.details.origin == Origin.LEGACY && !it.cloudEligible })
            assertFalse(store.goalsEnabled())
            assertTrue(store.goalViews().isEmpty())
            assertNull(store.nextGoalDelay())
        }
        // Only the seeded emulator reaches this phase. Verify the signed build without exporting its files.
        val oldValues = listOf("Before correction", "Revised study time", "Keep the paper notebook")
        val dir = checkNotNull(context.getDatabasePath(memory).parentFile)
        val files = checkNotNull(dir.listFiles()).filter { it.name == memory || it.name.startsWith("$memory-") }
        assertTrue(files.any { it.name == memory })
        for (file in files) {
            require(file.length() <= 2L * 1024 * 1024)
            val bytes = file.readBytes().toString(Charsets.ISO_8859_1)
            for (text in oldValues) for (encoding in listOf(Charsets.UTF_8, Charsets.UTF_16LE, Charsets.UTF_16BE))
                assertFalse(text.toByteArray(encoding).toString(Charsets.ISO_8859_1) in bytes)
        }
        println("schema=9, local-only legacy facts, goal work off, clean Memory files=${files.size}")
    }

    private fun checkData() {
        val ids = marker.readLines()
        MemoryStore(context, memory).use { store ->
            val rows = store.list().associateBy { it.id }
            assertEquals(ids.toSet(), rows.keys)
            assertEquals("Revised study time", rows.getValue(ids[0]).text)
            assertEquals(2L, rows.getValue(ids[0]).revision)
            assertEquals("Keep the paper notebook", rows.getValue(ids[1]).text)
            assertEquals(1L, rows.getValue(ids[1]).revision)
        }
        ShellStore(context, "alpha.db").use {
            assertEquals("Compare plans", it.load().conversations.single().messages.single().text)
        }
        ToolStore(context, "alpha-tools.db").use { assertEquals(app, it.tool(app.id)) }
    }

    private fun <T> database(name: String, action: SQLiteDatabase.() -> T) =
        SQLiteDatabase.openDatabase(context.getDatabasePath(name),
            SQLiteDatabase.OpenParams.Builder().addOpenFlags(SQLiteDatabase.NO_LOCALIZED_COLLATORS).build()).use(action)
}
