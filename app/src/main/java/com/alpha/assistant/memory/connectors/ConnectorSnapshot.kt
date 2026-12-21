package com.alpha.assistant.memory.connectors

import java.time.Instant

enum class ConnectorKind { CONTACT, CALENDAR_EVENT, STEPS, SLEEP }

enum class ConnectorUnit { STEPS, MILLISECONDS }

/** A device-local provider identity. Store the complete value and pass it back unchanged. */
data class ConnectorSource(val kind: ConnectorKind, val id: String)

/**
 * The value the user approved. Use [source] to update the same record.
 * [observedAt] is the read time. [timestamp] is the event start or the start of the health day.
 * [numericValue] and [unit] are present only for a health total.
 */
data class ConnectorSnapshot(
    val source: ConnectorSource,
    val label: String,
    val text: String,
    val observedAt: Instant,
    val numericValue: Long? = null,
    val unit: ConnectorUnit? = null,
    val timestamp: Instant? = null,
)
