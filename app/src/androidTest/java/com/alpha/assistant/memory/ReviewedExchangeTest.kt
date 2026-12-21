package com.alpha.assistant.memory

import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.ChatToolReply
import com.alpha.assistant.data.Conversation
import com.alpha.assistant.data.Message
import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.data.ShellStore
import com.alpha.assistant.voice.LiveProtocol
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class ReviewedExchangeTest {
    @Test fun anUnfinishedOrClarifyingReplyCannotReintroduceThePrivateQuestion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "private-turn-${UUID.randomUUID()}.db"
        val sentinel = "PRIVATE_QUESTION_TURN_7394"
        val question = Message("q", "user", sentinel, 1, "sent", provenance = MessageProvenance.MEMORY_DERIVED)
        try {
            for (state in listOf("queued", "streaming", "complete", "error", "interrupted")) {
                val answer = Message("a", "assistant", "PRIVATE_CLARIFICATION", 2, state, replyTo = "q",
                    memoryIds = listOf("record"), provenance = MessageProvenance.CLEAN)
                ShellStore(context, name).use { it.saveConversation(Conversation("c","Private",1,2,messages = listOf(question, answer))) }
                val loaded = ShellStore(context, name).use { it.load().conversations.single().messages }
                assertFalse(context.getDatabasePath(name).readBytes().decodeToString().contains(sentinel))
                assertEquals(0, LiveProtocol.history(loaded).length())
                assertTrue(ChatToolReply.spokenContext(loaded).isEmpty())
            }
        } finally { context.deleteDatabase(name) }
    }
}
