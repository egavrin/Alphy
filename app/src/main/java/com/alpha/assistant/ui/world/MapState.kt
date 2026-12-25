package com.alpha.assistant.ui.world

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.alpha.assistant.store.ContentStoreClient
import com.alpha.assistant.store.Land
import com.alpha.assistant.store.MyMap
import com.alpha.assistant.store.StoreFailure
import com.alpha.assistant.store.Subject
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/**
 * The trail on the screen and the lands of the phone (knowledge map plan, job 1, R2, R3, R12, R14). [map] keeps the lands and the stars, [client]
 * gives the store of «Адрес хранилища» (null with no address), and [age] the age of the listener of «Кто слушает». The store is only access to data:
 * each screen comes from [trail] on the phone.
 */
internal class MapState(val map: MyMap, private val client: () -> ContentStoreClient?, private val age: () -> Int, private val scope: CoroutineScope) {
    /** The topic of the trail on the screen, or null when no trail shows. */
    var topic by mutableStateOf<String?>(null); private set
    var land by mutableStateOf<Land?>(null); private set
    /** A land that the phone does not have waits for the store. */
    var waiting by mutableStateOf(false); private set
    /** The store gave no land, and the phone has none: «Нет связи с хранилищем». */
    var failed by mutableStateOf(false); private set
    /** The ids that the last answer of the store added: they get «новое» one time. */
    var fresh by mutableStateOf<Set<String>>(emptySet()); private set
    var stars by mutableStateOf(map.stars().map { it.id }.toSet()); private set
    /** The stops whose state changed with the last star: they move one time on the trail. */
    var changed by mutableStateOf<Set<String>>(emptySet())
    /** Counts each change of the stored map, so the desk card reads it again. */
    var version by mutableIntStateOf(0); private set
    private var loading: Job? = null

    /** The trail of the land on the screen, or null. */
    fun trail(): Trail? = land?.let { trail(it, stars, null) }

    /** The land that [look] found for the card. The phone keeps a land only when the person opens it. */
    var found by mutableStateOf<Land?>(null); private set
    /** [look] waits for the store. */
    var looking by mutableStateOf(false); private set
    /** The last [look] had no answer of the store. */
    var unreachable by mutableStateOf(false); private set

    /** The land of the card of Workspace: [last] is false for «Начать путешествие». */
    class Offer(val land: Land, val trail: Trail, val last: Boolean)

    /**
     * The card «Продолжить» (R14), only for a land with a lesson that the person can open: the last land while it has a next lesson, else the land of
     * [look], else the last land for a lesson that has its star. Null for no card.
     */
    fun offer(): Offer? {
        val last = map.last?.let(map::land)?.let { Offer(it, trail(it, stars, null), true) }
        val next = found?.let { Offer(it, trail(it, stars, null), last != null) }
        return listOfNotNull(last, next).firstOrNull { it.trail.next != null }
            ?: last?.takeIf { it.trail.stops.any { stop -> stop.state == StopState.Got && stop.subject.ready } }
    }

    /** Asks the store for a land with a lesson when the phone has none. */
    fun look() {
        if (looking || offer()?.trail?.next != null) return
        looking = true
        scope.launch {
            try {
                found = withContext(Dispatchers.Default) { lessonLand() }
                unreachable = false
            } catch (failure: IOException) {
                android.util.Log.w("AlphyMap", "look: ${failure.message}")
                unreachable = true
            } finally { looking = false }
        }
    }

    /**
     * The first topic of the world file that has a lesson to open and subjects in the age band of the listener. The land of an area holds the
     * subjects of all its topics, so one request answers for each of them. A small topic opens the land of its parent (R3), so it does not count.
     */
    private suspend fun lessonLand(): Land? {
        val store = client() ?: return null
        store.world(LANG, map.worldEtag())?.let { withContext(Dispatchers.IO) { map.keepWorld(it.json, it.etag) } }
        for ((area, topics) in topics(map.world())) {
            // An area that the store cannot give must not hide the lessons of the next area.
            val answer = try { store.land(area, LANG, null) } catch (failure: StoreFailure) { if (failure.kind.startsWith("http_")) continue else throw failure }
            val all = answer?.let { Land.parse(it.json) } ?: continue
            val lands = topics.map { (id, name) -> all.copy(id = id, name = name, subjects = all.subjects.filter { it.topic == id || it.topic.startsWith("$id.") }) } + all
            lands.firstOrNull { land -> trail(land, stars, null).let { it.next != null && (land === all || it.stops.size >= MIN_STOPS) } }?.let { return it }
        }
        return null
    }

    /** R2: shows the stored land of [topic] at once, then asks the store with its ETag. */
    fun open(topic: String) {
        loading?.cancel()
        loading = scope.launch { enter(topic, HashSet()) }
    }

    // The land stays, so the trail keeps its content while its exit runs; the next open replaces it.
    fun close() { loading?.cancel(); topic = null; fresh = emptySet(); changed = emptySet() }

    private suspend fun enter(id: String, seen: MutableSet<String>) {
        seen += id
        topic = id
        val stored = withContext(Dispatchers.IO) { map.land(id) }
        land = stored; fresh = emptySet(); failed = false; waiting = stored == null
        val store = client()
        val new = try {
            store?.land(id, LANG, stored?.let { map.etag(id) })?.let { answer -> withContext(Dispatchers.IO) { map.keep(id, answer.json, answer.etag) } }
        } catch (failure: IOException) {
            android.util.Log.w("AlphyMap", "land $id: ${failure.message}"); null
        }
        val now = withContext(Dispatchers.IO) { map.land(id) }
        waiting = false
        if (now == null) { failed = true; return }
        land = now; fresh = new.orEmpty()
        // R3: a land of fewer than 4 stops shows the land of its parent.
        val parent = now.parent
        if (trail(now, stars, null).stops.size < MIN_STOPS && parent != null && parent !in seen) return enter(parent, seen)
        map.last = id
        version++
    }

    /** The subject [id] of a land on the phone, for a start of its lesson from a goal. */
    fun subject(id: String): Subject? = map.lands().firstNotNullOfOrNull { land -> land.subjects.find { it.id == id && it.ready } }

    /** Reads stars that a different writer kept, such as a goal lesson. Gives no star. */
    fun reload() {
        val kept = map.stars().map { it.id }.toSet()
        if (kept != stars) { stars = kept; version++ }
    }

    /** R12: the star of [subject]; the stops whose state it changed move one time. */
    fun star(subject: Subject) {
        val before = land?.let { trail(it, stars, null) }
        map.star(subject)
        stars = map.stars().map { it.id }.toSet()
        val after = land?.let { trail(it, stars, null) }
        changed = after?.stops.orEmpty().filter { stop -> before?.stops?.find { it.subject.id == stop.subject.id }?.state != stop.state }
            .map { it.subject.id }.toSet() + listOfNotNull(after?.here)
        version++
    }

    /** The star of the store subject [id] that a talk told to its end. */
    fun star(id: String) {
        land?.subjects?.find { it.id == id }?.let { return star(it) }
        map.star(id, id.substringBeforeLast('.'))
        reload()
    }

    /** Each area of [world] with its topics (id and name) that have a subject in the age band of the listener. */
    private fun topics(world: String?): List<Pair<String, List<Pair<String, String>>>> = try {
        val root = Json.parseToJsonElement(world.orEmpty()) as JsonObject
        val band = (root["bands"] as JsonArray).mapNotNull { (it as JsonPrimitive).intOrNull }.indexOfLast { age() >= it }
        fun JsonObject.text(name: String) = (getValue(name) as JsonPrimitive).content
        (root["areas"] as JsonArray).map { it as JsonObject }.map { area ->
            area.text("id") to (area["topics"] as JsonArray).map { it as JsonObject }
                .filter { t -> ((t["counts"] as JsonArray).getOrNull(band) as? JsonPrimitive)?.intOrNull?.let { it > 0 } == true }
                .map { it.text("id") to it.text("name") }
        }.filter { it.second.isNotEmpty() }
    } catch (_: Exception) { emptyList() }

    private companion object {
        const val LANG = "ru"
        const val MIN_STOPS = 4
    }
}
