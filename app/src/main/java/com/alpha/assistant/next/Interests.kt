package com.alpha.assistant.next

import com.alpha.assistant.semantic.cosine as vectorCosine
import kotlin.math.pow

/** The kind of one event of the profile (next-step design, section 4). */
internal enum class EventKind {
    /** An own question or request of the person. */
    QUESTION,
    /** One option of an offer that the voice said. An offer of two has two events with the same time. */
    OFFER,
    /** The person followed the offer: [Event.ref] is the entry of the taken option, or empty. */
    TAKEN,
    REFUSED,
    /** The person went on with another thing (a passed hint, design 5a), or said nothing to it. */
    NO_ANSWER,
    /** The other option of an offer of two, after the person took one. */
    LOST,
    /** A view on the stage: [Event.ref] is its entry, or empty for a drawn screen, and [Event.seconds] its time on the stage. */
    VIEW,
    /** A spoken action in a scene. */
    ACTION,
}

/** One event of the profile: its time, its kind, its text, and the embedding of its text, or null when the model gave none. */
internal class Event(val at: Long, val kind: EventKind, val text: String, val ref: String = "", val seconds: Int = 0, val vector: FloatArray? = null)

/** The shares of the offer results (M1). */
internal data class OfferShares(val offers: Int, val taken: Double, val refused: Double, val noAnswer: Double) {
    override fun toString() = "offers $offers, taken %.2f, refused %.2f, no answer %.2f".format(taken, refused, noAnswer)
}

/**
 * The values that the app derives from the events (next-step design, section 4), with no model call and no second store. The interest of a
 * text is the sum over the events of the weight of their kind, the closeness of their vectors to it, and their age.
 */
internal object Interests {
    /** The weight of each kind (P2): an own question moves most, a taken offer raises, a refusal lowers, no answer and a lost option lower a little. */
    val WEIGHTS = mapOf(EventKind.QUESTION to 1.0, EventKind.TAKEN to 0.7, EventKind.REFUSED to -0.7, EventKind.NO_ANSWER to -0.15, EventKind.LOST to -0.15)
    /** An event of this age counts half (Implementation choice). */
    const val HALF_LIFE_MS = 7 * DAY_MS
    /**
     * A cosine at or below this counts as no closeness. Assumption: unrelated texts of the embedding model of the app stay below it. Test: the
     * cosines of the profile lines of a few real talks.
     */
    const val FLOOR = 0.4
    /** A view seen in this time is no candidate (C2, the proposal of design 11). */
    const val SEEN_MS = 7 * DAY_MS
    const val LINES = 3

    /** The interest of [vector] at [now]. */
    fun score(events: List<Event>, vector: FloatArray, now: Long): Double = events.sumOf { event ->
        val weight = WEIGHTS[event.kind] ?: return@sumOf 0.0
        val other = event.vector ?: return@sumOf 0.0
        val closeness = ((cosine(vector, other) - FLOOR) / (1 - FLOOR)).coerceAtLeast(0.0)
        weight * closeness * 0.5.pow((now - event.at).coerceAtLeast(0) / HALF_LIFE_MS.toDouble())
    }

    /** The strongest interests: the texts of the questions and the taken offers, best first, each with a positive interest. */
    fun strongest(events: List<Event>, now: Long, count: Int = LINES): List<Event> = events
        .filter { (it.kind == EventKind.QUESTION || it.kind == EventKind.TAKEN) && it.vector != null && it.text.isNotBlank() }
        .distinctBy { it.text.trim().lowercase() }
        .map { it to score(events, checkNotNull(it.vector), now) }.filter { it.second > 0 }
        .sortedByDescending { it.second }.take(count).map { it.first }

    /** The refused topics of the last [SEEN_MS] that no later question or taken offer raised again, newest first. */
    fun refused(events: List<Event>, now: Long, count: Int = LINES): List<String> = events
        .filter { it.kind == EventKind.REFUSED && now - it.at < SEEN_MS && it.text.isNotBlank() }
        .filter { refusal -> events.none { (it.kind == EventKind.QUESTION || it.kind == EventKind.TAKEN) && it.at > refusal.at &&
            it.text.trim().equals(refusal.text.trim(), ignoreCase = true) } }
        .sortedByDescending { it.at }.map { it.text.trim() }.distinct().take(count)

    /** The interest lines of the idea call (I1): the strongest interests and the refused topics, as a few short lines. Empty for an empty profile. */
    fun lines(events: List<Event>, now: Long): List<String> = listOfNotNull(
        strongest(events, now).takeIf { it.isNotEmpty() }?.joinToString("; ", "Interests: ") { it.text.trim().take(LINE_TEXT) },
        refused(events, now).takeIf { it.isNotEmpty() }?.joinToString("; ", "Refused: ") { it.take(LINE_TEXT) })

    /** The entries of the views that the person saw in the last [SEEN_MS] (C2). */
    fun seen(events: List<Event>, now: Long): Set<String> =
        events.filter { it.kind == EventKind.VIEW && it.ref.isNotEmpty() && now - it.at < SEEN_MS }.mapTo(HashSet()) { it.ref }

    /** The results of the last offers, oldest first: taken, refused, or no answer (the rhythm of design 4). */
    fun rhythm(events: List<Event>, count: Int = LINES): List<EventKind> = results(events).sortedBy { it.at }.map { it.kind }.takeLast(count)

    /** The shares of the offers taken, refused, and with no answer (M1). An offer of two counts once. */
    fun shares(events: List<Event>): OfferShares {
        val results = results(events)
        val offers = events.filter { it.kind == EventKind.OFFER }.map { it.at }.distinct().size
        fun share(kind: EventKind) = if (results.isEmpty()) 0.0 else results.count { it.kind == kind }.toDouble() / results.size
        return OfferShares(offers, share(EventKind.TAKEN), share(EventKind.REFUSED), share(EventKind.NO_ANSWER))
    }

    private val RESULTS = setOf(EventKind.TAKEN, EventKind.REFUSED, EventKind.NO_ANSWER)
    /** One result for each offer: the app records a refused or passed offer of two as one event for each option, with the same time. */
    private fun results(events: List<Event>) = events.filter { it.kind in RESULTS }.distinctBy { it.at to it.kind }
    private const val LINE_TEXT = 80

    /** The closeness of two vectors. Vectors of different sizes and an empty vector have none. */
    fun cosine(left: FloatArray, right: FloatArray): Double =
        if (left.size != right.size) 0.0 else vectorCosine(left, right).toDouble().takeUnless { it.isNaN() } ?: 0.0
}

internal const val DAY_MS = 24L * 60 * 60 * 1000
