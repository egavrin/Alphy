package com.alpha.assistant.memory

import com.alpha.assistant.voice.Listener
import java.time.LocalDate
import java.time.LocalTime

internal enum class ItemKind { GOAL, FACT, EVENT, PROMISE, PREFERENCE, CHANGE, STOP }

/**
 * One item that the reader found in the words of the person. It is a proposal: the phone checks it before a save. [turn] is the id of the
 * message, [quote] its exact words, and [target] the reference of an open goal. [stated] is false for a guess. [quiet] asks for fewer notices.
 */
internal data class TalkItem(val kind: ItemKind, val area: MemoryArea, val text: String, val quote: String, val turn: String,
    val date: LocalDate?, val otherDate: LocalDate?, val time: LocalTime?, val stated: Boolean, val target: String?, val quiet: Boolean,
    /** At most two more areas that the purpose of a goal needs. */
    val alsoReads: Set<MemoryArea>) {
    override fun toString() = "TalkItem($kind, $area)"
}

/** One message of the person for the reader. [appAuthored]: the app wrote the text, so it is no source of an item. */
internal data class TalkTurn(val id: String, val text: String, val spoken: Boolean, val listener: Listener, val appAuthored: Boolean) {
    override fun toString() = "TalkTurn($id)"
}

/** The tap of the person on a card. */
internal sealed interface CardChoice {
    data class Allow(val areas: Set<MemoryArea>, val includeSaved: Boolean) : CardChoice
    data object NotNow : CardChoice
    data object Yes : CardChoice
    data object No : CardChoice
    data class Day(val date: LocalDate) : CardChoice
}

internal enum class CardKind { AGREEMENT, DATE, IS_IT_YOU, SUGGESTION, GUESS }
