package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.AiProvider
import org.junit.Assert.*
import org.junit.Test

/** The external journey restarts the production Android package between all three invocations. */
class SuggestionRestartTest {
    @Test fun crossProcessReview() {
        val registry = InstrumentationRegistry.getInstrumentation()
        val phase = InstrumentationRegistry.getArguments().getString("suggestionPhase") ?: return
        val context = registry.targetContext
        val name = "synthetic-remember-cross-process.db"
        val file = context.getDatabasePath(name)
        val pending = "I prefer quiet mornings and cedar notebooks."
        val spanish = "I started learning Spanish and want to study three times a week."
        val dismissed = "I love playing the oboe."
        val edited = "I prefer quiet mornings."
        val expected = mapOf(MemoryArea.LEARNING to RememberMode.AUTOMATIC,MemoryArea.WORK to RememberMode.MANUAL)
        if (phase == "stage") check(!file.exists()) else check(file.exists())
        MemoryStore(context,name).use { store ->
            fun receive(text: String, area: MemoryArea) = store.receiveSuggestions(
                store.suggestionBook().rules.version,"chat",text,listOf(MemoryProposal(text,area,AiProvider.OPENAI))
            ) { true }
            when (phase) {
                "stage" -> {
                    store.changeSuggestions(RememberRules(modes = expected,local = false))
                    receive(spanish,MemoryArea.LEARNING)
                    receive(pending,MemoryArea.ME)
                    store.dismissSuggestion(receive(dismissed,MemoryArea.ME).pending.first())
                    assertEquals(1,store.suggestionBook().pending.size)
                    assertEquals(listOf(spanish),store.list().map { it.text })
                }
                "review" -> {
                    val book = store.suggestionBook()
                    assertEquals(expected,book.rules.modes)
                    assertFalse(book.rules.local)
                    assertTrue(book.rules.cloud)
                    assertEquals(pending,book.pending.single().text)
                    assertEquals(listOf(spanish),store.list().map { it.text })
                    assertEquals(book,receive(dismissed,MemoryArea.ME))
                    assertEquals(book,receive(spanish,MemoryArea.LEARNING))
                    store.hideReceipt(book.recent.single())
                    store.acceptSuggestion(book.pending.single(),edited,MemoryArea.ME)
                    assertEquals(setOf(edited,spanish),store.list().map { it.text }.toSet())
                }
                "undo" -> {
                    val book = store.suggestionBook()
                    assertTrue(book.pending.isEmpty())
                    assertNull(book.recent.single().chat)
                    store.undoSuggestion(book.recent.single())
                    receive(spanish,MemoryArea.LEARNING)
                    receive(pending,MemoryArea.ME)
                    assertTrue(store.suggestionBook().pending.isEmpty() && store.suggestionBook().recent.isEmpty())
                    assertEquals(listOf(edited),store.list().map { it.text })
                    assertTrue(store.list().single().details.confirmed)
                }
                else -> error("Unknown test phase")
            }
        }
        // Check the database and SQLite sidecars only for these synthetic sentinel strings.
        val synthetic = checkNotNull(file.parentFile).listFiles().orEmpty().filter { it.name == name || it.name.startsWith("$name-") }
        assertTrue(synthetic.isNotEmpty())
        for (f in synthetic) {
            val raw = f.readBytes().toString(Charsets.ISO_8859_1)
            for (sentinel in listOf(pending,spanish,dismissed,edited)) assertFalse(raw.contains(sentinel))
        }
        if (phase == "undo") check(context.deleteDatabase(name))
    }
}
