package com.alpha.assistant.memory

enum class MemorySource {
    EXPLICIT_SAVE_COMMAND,
    ACCEPTED_SUGGESTION,
    /** The reader found this record in the owner's words and saved it without a card. */
    TALK,
}

enum class MemoryKind { PERSONAL, PREFERENCE, HEALTH, DOCUMENT }

data class MemoryAttachment(
    val uri: String,
    val name: String,
    val mime: String,
    val text: String,
    val retainedAccess: Boolean,
    val pages: List<String> = emptyList(),
)

data class MemoryFact(
    val id: String,
    val text: String,
    val source: MemorySource,
    val revision: Long,
    val savedAt: Long = 0,
    val kind: MemoryKind = MemoryKind.PERSONAL,
    val attachment: MemoryAttachment? = null,
    val details: MemoryDetails = MemoryDetails.explicit(kind, attachment),
) {
    internal val title get() = attachment?.name ?: text.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty().take(96)
    internal val body get() = if (attachment == null && text.startsWith("$title\n")) text.substringAfter('\n') else text
}

enum class MemoryPurpose {
    CHAT_DECISION,
    CHAT_ANSWER,
    AGENT_PLAN,
    MINI_APP_GENERATION,
    LESSON,
    AUTOMATION,
}

enum class MemoryRejection {
    FACT_NOT_FOUND,
    STALE_REVISION,
}

class MemoryStoreException(val reason: MemoryRejection) : IllegalStateException(reason.name)
