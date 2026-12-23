package com.alpha.assistant.ui.world

import com.alpha.assistant.store.Land
import com.alpha.assistant.store.Subject

/** The state of a stop: a star ([Got]), no lesson to do before it ([Open], see [waitsFor]), else [Shut]. */
internal enum class StopState { Got, Open, Shut }

/**
 * One stop of the trail at [column] (-1 left, 0 the main road, 1 right) and [row] from the bottom (a side stop stands 0.8 rows above the stop of
 * its road). [from] is the stop that its road comes from, or null for the first stop of a road.
 */
internal data class TrailStop(val subject: Subject, val state: StopState, val column: Int, val row: Float, val from: String?, val onGoalRoad: Boolean)

/** The trail of the land [land]: its [stops], the count of subjects in the fog, «Ты здесь!» ([here]), the [goal], and the stops [left] on the road to it. */
internal data class Trail(val land: String, val stops: List<TrailStop>, val fog: Int, val here: String?, val goal: String?, val left: Int) {
    /** The stop of «Ты здесь!» when its lesson can open. */
    val next: TrailStop? get() = stops.find { it.subject.id == here && it.subject.ready }
}

/**
 * The lessons that [subject] still waits for: each need of the land ([byId]) with no star. A need with no lesson can give no star yet, so its own
 * needs stand in for it, and it blocks no later stop.
 */
internal fun waitsFor(subject: Subject, byId: Map<String, Subject>, stars: Set<String>): List<Subject> {
    val seen = HashSet<String>()
    fun walk(s: Subject): List<Subject> = s.needs.mapNotNull(byId::get).filter { it.id !in stars && seen.add(it.id) }
        .flatMap { if (it.ready) listOf(it) else walk(it) }
    return walk(subject)
}

/** At most this many stops show on one trail (G8). */
internal const val MAX_STOPS = 40
/** A trail of more than [MAX_STOPS] stops shows the rows up to this many above «Ты здесь!» (R7). */
private const val ROWS_ABOVE = 12
/** The layout counts in tenths of a row, so a row is exact. A side stop stands 8 tenths above the stop that its road leaves (one-loop.html). */
private const val ROW = 10
private const val SIDE_RISE = 8

/**
 * The trail of [land] for the stars [stars] and the [goal] of the land (knowledge map plan, job 1, R4 to R8), by the rule of `trail()` of the drawn
 * target: the stops are the subjects with a need in the land or that are such a need, each hangs on its deepest need, the longest chain is the main
 * road, and each other stop is a side road, left and right in turn. The layout does not depend on the stars, so a star moves no stop.
 */
internal fun trail(land: Land, stars: Set<String>, goal: String?): Trail {
    val byId = land.subjects.associateBy { it.id }
    val linked = land.subjects.flatMap { s -> s.needs.filter(byId::containsKey).let { if (it.isEmpty()) it else it + s.id } }.toSet()
    // The depth of a stop: 1 + the depth of its deepest need in the land. A need that the walk is in (a cycle of the fill) counts as absent.
    val depths = HashMap<String, Int>()
    val walking = HashSet<String>()
    fun depth(id: String): Int = depths[id] ?: run {
        walking += id
        val d = byId.getValue(id).needs.filter { it in byId && it !in walking }.maxOfOrNull { depth(it) + 1 } ?: 0
        walking -= id
        d.also { depths[id] = it }
    }
    val stops = land.subjects.filter { it.id in linked }.sortedBy { depth(it.id) }
    // A cycle of lessons gives no Got need, so its stops stay Shut.
    fun stateOf(s: Subject) = when {
        s.id in stars -> StopState.Got
        waitsFor(s, byId, stars).isEmpty() -> StopState.Open
        else -> StopState.Shut
    }
    // Each stop hangs on its deepest need of a smaller depth; a stop with none starts a road.
    val up = stops.associate { s -> s.id to s.needs.filter { it in linked && depth(it) < depth(s.id) }.maxByOrNull(::depth) }
    val kids = stops.groupBy { up[it.id] }
    val talls = HashMap<String, Int>()
    fun tall(s: Subject): Int = talls.getOrPut(s.id) { 1 + (kids[s.id]?.maxOfOrNull(::tall) ?: 0) }
    val places = HashMap<String, Pair<Int, Int>>()
    val free = intArrayOf(0, 0)
    var turn = 0
    fun side(s: Subject, column: Int, top: Int) {
        val slot = if (column < 0) 0 else 1
        val row = maxOf(top, free[slot])
        free[slot] = row + ROW
        places[s.id] = column to row
        kids[s.id]?.forEach { side(it, column, row + ROW) }
    }
    val roots = kids[null].orEmpty()
    val main = roots.maxByOrNull(::tall)
    var y = 0
    var at = main
    while (at != null) {
        val list = kids[at.id].orEmpty().sortedByDescending(::tall)
        places[at.id] = 0 to y
        list.drop(1).forEach { side(it, if (turn++ % 2 == 0) -1 else 1, y + SIDE_RISE) }
        y = if (list.size > 1) maxOf(y + ROW, free[0], free[1]) else y + ROW
        at = list.firstOrNull()
    }
    // Each other first stop of a road starts at the bottom of a side column.
    roots.filter { it !== main }.forEach { side(it, if (turn++ % 2 == 0) -1 else 1, 0) }

    val states = stops.associate { it.id to stateOf(it) }
    val reached = goal?.takeIf { it in places && states[it] != StopState.Got }
    // The road to the goal: the goal and each need in the land that is not got, followed to the end.
    val road = LinkedHashSet<String>()
    fun walk(id: String) {
        if (states[id] == StopState.Got || !road.add(id)) return
        byId.getValue(id).needs.filter { it in places }.forEach(::walk)
    }
    reached?.let(::walk)
    // «Ты здесь!» stands on a stop with a lesson while one is open.
    val open = stops.filter { states[it.id] == StopState.Open }.let { all -> all.filter { it.ready }.ifEmpty { all } }
    val here = (open.firstOrNull { it.id in road } ?: open.firstOrNull { places.getValue(it.id).first == 0 } ?: open.firstOrNull())?.id
    // R7: with more than MAX_STOPS stops, the rows up to ROWS_ABOVE above here and the nearest rows below it, at most MAX_STOPS.
    val hereRow = here?.let { places.getValue(it).second } ?: 0
    val shown = if (stops.size <= MAX_STOPS) stops
        else stops.filter { places.getValue(it.id).second <= hereRow + ROWS_ABOVE * ROW }
            .sortedBy { kotlin.math.abs(places.getValue(it.id).second - hereRow) }.take(MAX_STOPS).toSet().let { kept -> stops.filter { it in kept } }
    val bottom = shown.minOfOrNull { places.getValue(it.id).second } ?: 0
    val ids = shown.map { it.id }.toSet()
    return Trail(land.id, shown.map { s ->
        val (column, row) = places.getValue(s.id)
        TrailStop(s, states.getValue(s.id), column, (row - bottom) / ROW.toFloat(), up[s.id]?.takeIf { it in ids }, s.id in road)
    }, land.subjects.size - shown.size, here, reached, road.size)
}
