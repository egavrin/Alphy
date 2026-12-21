package com.alpha.assistant.memory

/** Host-assigned provenance for model output and other request inputs. */
internal enum class MemoryProvenance {
    CLEAN,
    MEMORY_DERIVED,
    UNKNOWN;

    /** Only clean model output is eligible for mini-app, lesson, and automation inputs. */
    val isEligibleForRestrictedRequest: Boolean get() = this == CLEAN

    fun merge(other: MemoryProvenance): MemoryProvenance = when {
        this == MEMORY_DERIVED || other == MEMORY_DERIVED -> MEMORY_DERIVED
        this == UNKNOWN || other == UNKNOWN -> UNKNOWN
        else -> CLEAN
    }
}

/** An opaque set of fact revisions for one active request. */
internal sealed interface MemoryRequestSelection {
    val needsReview: Boolean
    val recordIds: List<String>
    val revisions: Map<String, Long>
    val deadlines: Map<String, Long>
}

internal class MemoryRequestFacts(
    val texts: List<String>,
    val outputProvenance: MemoryProvenance,
)

internal class MemoryRequestInvalidatedException : IllegalStateException("A selected memory fact changed.")

internal const val MEMORY_REQUEST_TTL_MS = 120_000L

/** Non-persistent, single-use authorization. The provider key itself never enters the grant. */
internal class MemoryGrant internal constructor(
    val selection: MemoryRequestSelection,
    private val query: String,
    private val provider: String,
    private val generation: String,
    private val issued: Long,
    private val authorized: () -> Boolean,
) {
    private val consumed = java.util.concurrent.atomic.AtomicBoolean()
    @Volatile private var revoked = false
    fun revoke() { revoked = true }
    fun check(query: String, provider: String, current: String?, now: Long) {
        if (current != generation || provider != this.provider || query.trim() != this.query ||
            now < issued || now - issued >= MEMORY_REQUEST_TTL_MS || revoked || !authorized()) throw MemoryRequestInvalidatedException()
    }
    fun claim(query: String, provider: String, current: String?, now: Long) {
        check(query, provider, current, now)
        if (!consumed.compareAndSet(false, true)) throw MemoryRequestInvalidatedException()
    }
}
