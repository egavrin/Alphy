package com.alpha.assistant.store

import java.net.URI
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * The answer of `POST /api/lesson/pack` of the Content Store (docs/superpowers/specs/2026-12-07-lessons-store-contract.md): the subjects of a
 * question with their teaching steps, the checked cards that the steps name, the typed links between the subjects, and their views. The app
 * takes every id from the pack, and no id of a subject, a view, or a link is in its code.
 */
internal data class StorePack(val subjects: List<Subject>, val cards: List<Card>, val links: List<Link>, val views: List<View>) {
    data class Subject(val id: String, val title: String, val line: String, val score: Double?, val steps: List<Step>, val teaching: Teaching? = null)
    /**
     * The teaching notes of a subject (store GUIDE.md "Teaching notes"): material for the model that tells the lesson, and no text for the voice.
     * [summary] has the paragraphs of the subject. [goals] and [telling] are by age band `FROM-TO` in years. [tellingNote] says what of the telling is own writing. Each part is optional.
     */
    data class Teaching(val summary: List<String>, val goals: Map<String, String>, val mistakes: List<Mistake>, val tellingNote: String?, val telling: Map<String, Telling>,
        val adult: List<String>)
    /** A typical mistake and what to [fix]. [contested] says how sources disagree about it. */
    data class Mistake(val mistake: String, val fix: String, val contested: String?)
    /** The telling of one age band. [show] says what to show, [stuck] what to do when the learner does not understand, and [order] the order of the explanation. */
    data class Telling(val idea: String?, val story: String?, val game: String?, val song: String?, val questions: List<String>, val hook: String?,
        val show: String?, val stuck: String?, val order: List<String>, val check: List<Check>, val minutes: Double?)
    /** A task that shows whether the learner understands, and what to [expect]. */
    data class Check(val ask: String, val expect: String)
    data class Step(val id: String, val idea: String, val text: String, val cards: List<String>, val show: Show?, val ask: Ask?, val wait: Boolean)
    data class Show(val view: String, val action: String?)
    data class Ask(val text: String, val answer: String, val card: String)
    data class Card(val id: String, val subject: String, val text: String, val source: Source)
    data class Source(val title: String, val link: String)
    data class Link(val id: String, val from: String, val to: String, val kind: String, val claim: String, val claimSubject: String)
    data class View(val id: String, val subject: String, val kind: String, val names: Map<String, List<String>>, val line: Map<String, String>,
        val actions: List<Action>, val waits: String?, val files: List<File>, val scene: Scene?)
    data class Action(val id: String, val names: Map<String, String>, val line: Map<String, String>)
    data class File(val name: String, val hash: String, val bytes: Long)
    data class Scene(val contract: Int, val code: String, val textures: List<Texture>, val data: List<String>)
    data class Texture(val slot: String, val file: String, val width: Int, val height: Int)

    /** Keep the wire contract complete. A narrated walk omits question steps before route validation. */
    fun forNarration() = copy(subjects = subjects.map { subject ->
        subject.copy(steps = subject.steps.filter { it.ask == null })
    })

    fun subject(id: String) = subjects.find { it.id == id }
    fun view(id: String) = views.find { it.id == id }
    /** The card [id] of [subject]: a card id is unique only inside its subject, so a step names the cards of its subject, and a link the card of its claim subject. */
    fun card(subject: String, id: String) = cards.find { it.subject == subject && it.id == id }
    fun link(id: String) = links.find { it.id == id }
    /** The links of [subject] to another subject of the pack, in either direction. */
    fun linksOf(subject: String) = links.filter { it.from == subject || it.to == subject }

    companion object {
        val EMPTY = StorePack(emptyList(), emptyList(), emptyList(), emptyList())
        val KINDS = setOf("inside", "explains", "feeds", "needs")

        /** The pack of [text]. Throws for text that is no JSON object of the contract. */
        fun parse(text: String): StorePack {
            val root = Json.parseToJsonElement(text) as JsonObject
            return StorePack(root.list("subjects").map(::subject), root.list("cards").map(::card), root.list("links").map(::link),
                root.list("views").map(::view))
        }

        private fun subject(value: JsonElement): Subject = (value as JsonObject).let {
            Subject(it.text("id"), it.text("title"), it.text("line"), it.number("score"),
                it.list("steps").map(::step), teaching(it["teaching"]))
        }

        /** The teaching notes of [subject] of `POST /api/contents`. That answer has one telling, whose band the store chose for the age of the request, so only the goals of its ages stay. */
        fun contentsTeaching(subject: JsonObject): Teaching? {
            val telling = subject["telling"] as? JsonObject
            val band = (telling?.get("band") as? JsonPrimitive)?.content.orEmpty()
            val bands = if (telling == null) JsonNull else JsonObject(mapOf("note" to (subject["telling_note"] ?: JsonNull), band to telling))
            return teaching(JsonObject(subject + ("telling" to bands)))?.let { notes -> StoreCalls.years(band)?.let { StoreCalls.forAges(notes, it) } ?: notes }
        }

        /** The teaching notes of a subject, or null with no notes. Notes of another form give null too: they never fail the pack. */
        private fun teaching(value: JsonElement?): Teaching? = try {
            (value as? JsonObject)?.let { notes ->
                val telling = notes.objectOrNull("telling")
                Teaching(
                    notes.listOrEmpty("summary").map { paragraph -> (paragraph as JsonArray).joinToString(" ") { (it as JsonObject).text("text") } },
                    notes.objectOrNull("goal_by_age")?.mapValues { (_, goal) -> (goal as JsonObject).text("text") }.orEmpty(),
                    notes.listOrEmpty("mistakes").map { (it as JsonObject).let { one -> Mistake(one.text("mistake"), one.text("do"), one.textOrNull("contested")) } },
                    telling?.textOrNull("note"),
                    telling?.filterKeys { it != "note" }?.mapValues { (_, band) -> (band as JsonObject).let { one ->
                        Telling(one.textOrNull("idea"), one.textOrNull("comparison_or_story"), one.textOrNull("game"), one.textOrNull("song_idea"),
                            one.listOrEmpty("questions").map { (it as JsonPrimitive).string() }, one.textOrNull("hook"), one.textOrNull("show"), one.textOrNull("if_stuck"),
                            one.listOrEmpty("order").map { (it as JsonPrimitive).string() },
                            one.listOrEmpty("check").map { (it as JsonObject).let { task -> Check(task.text("ask"), task.text("expect")) } }, one.number("minutes"))
                    } }.orEmpty(),
                    notes.listOrEmpty("adult_note").map { (it as JsonObject).text("text") })
            }
        } catch (_: Exception) { null }

        private fun step(value: JsonElement): Step = (value as JsonObject).let { step ->
            Step(step.text("id"), step.text("idea"), step.text("text"), step.list("cards").map { (it as JsonPrimitive).string() },
                step.objectOrNull("show")?.let { Show(it.text("view"), it.textOrNull("action")) },
                step.objectOrNull("ask")?.let { Ask(it.text("text"), it.text("answer"), it.text("card")) },
                (step["wait"] as? JsonPrimitive)?.booleanOrNull ?: false)
        }

        private fun card(value: JsonElement): Card = (value as JsonObject).let {
            val source = it.objectOrNull("source")
            Card(it.text("id"), it.text("subject"), it.text("text"), Source(source?.textOrNull("title").orEmpty(), source?.textOrNull("link").orEmpty()))
        }

        private fun link(value: JsonElement): Link = (value as JsonObject).let {
            Link(it.text("id"), it.text("from"), it.text("to"), it.text("kind"), it.text("claim"), it.textOrNull("claimSubject").orEmpty())
        }

        private fun view(value: JsonElement): View = (value as JsonObject).let { view ->
            val names = view.objectOrNull("names")?.mapValues { (_, list) -> (list as JsonArray).map { (it as JsonPrimitive).string() } }.orEmpty()
            val actions = view.listOrEmpty("actions").map { (it as JsonObject).let { action ->
                Action(action.text("id"), action.texts("names"), action.texts("line"))
            } }
            val files = view.list("files").map { (it as JsonObject).let { file ->
                File(file.text("name"), file.text("hash"), (file["bytes"] as JsonPrimitive).longOrNull ?: error("bytes"))
            } }
            val scene = view.objectOrNull("scene")?.let { scene ->
                Scene((scene["contract"] as JsonPrimitive).intOrNull ?: error("contract"), scene.text("code"),
                    scene.listOrEmpty("textures").map { (it as JsonObject).let { texture ->
                        Texture(texture.text("slot"), texture.text("file"), (texture["width"] as JsonPrimitive).intOrNull ?: error("width"),
                            (texture["height"] as JsonPrimitive).intOrNull ?: error("height"))
                    } },
                    // A data item is its file name, or an object with the file name in file or name.
                    scene.listOrEmpty("data").map { item -> (item as? JsonPrimitive)?.string() ?: (item as JsonObject).let { it.textOrNull("file") ?: it.text("name") } })
            }
            View(view.text("id"), view.text("subject"), view.text("kind"), names, view.texts("line"), actions, view.textOrNull("waits"), files, scene)
        }

        internal fun JsonPrimitive.string(): String = if (isString) content else error("not a string")
        internal fun JsonObject.text(name: String): String = (this[name] as? JsonPrimitive)?.string() ?: error("no $name")
        private fun JsonObject.textOrNull(name: String): String? = this[name]?.takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).string() }
        private fun JsonObject.number(name: String): Double? = this[name]?.takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).doubleOrNull ?: error(name) }
        internal fun JsonObject.list(name: String): JsonArray = this[name] as? JsonArray ?: error("no $name")
        private fun JsonObject.listOrEmpty(name: String): JsonArray = this[name]?.takeIf { it !is JsonNull }?.let { it as JsonArray } ?: JsonArray(emptyList())
        private fun JsonObject.objectOrNull(name: String): JsonObject? = this[name]?.takeIf { it !is JsonNull }?.let { it as JsonObject }
        private fun JsonObject.texts(name: String): Map<String, String> = objectOrNull(name)?.mapValues { (_, it) -> (it as JsonPrimitive).string() }.orEmpty()
    }
}

/**
 * A4: the check of a pack in the app. It keeps a step whose cards are all in the pack, a show whose view and action are in the pack, a link whose
 * two subjects and claim are in the pack, and a wait only on a view with `waits`. It drops each other part and counts it for the record (A9).
 */
internal object PackCheck {
    data class Dropped(val steps: Int = 0, val shows: Int = 0, val links: Int = 0, val waits: Int = 0, val subjects: Int = 0) {
        val total get() = steps + shows + links + waits + subjects
    }

    fun check(pack: StorePack): Pair<StorePack, Dropped> {
        val cards = pack.cards.mapTo(HashSet()) { it.subject to it.id }
        var steps = 0; var shows = 0; var waits = 0
        val subjects = pack.subjects.map { subject ->
            subject.copy(steps = subject.steps.mapNotNull { step ->
                if (!step.cards.all { (subject.id to it) in cards }) { steps++; return@mapNotNull null }
                val view = step.show?.let { pack.view(it.view) }
                val show = step.show?.takeIf { view != null && (it.action == null || view.actions.any { action -> action.id == it.action }) }
                if (step.show != null && show == null) shows++
                val wait = step.wait && show != null && view?.waits != null
                if (step.wait && !wait) waits++
                step.copy(show = show, wait = wait)
            })
        }
        val kept = subjects.filter { it.steps.isNotEmpty() }
        val ids = kept.mapTo(HashSet()) { it.id }
        val links = pack.links.filter { it.from in ids && it.to in ids && it.from != it.to && (it.claimSubject to it.claim) in cards && it.kind in StorePack.KINDS }
        return pack.copy(subjects = kept, links = links) to
            Dropped(steps, shows, pack.links.size - links.size, waits, subjects.size - kept.size)
    }
}

/**
 * A8: the check of the route of a lesson. Each subject is in the checked pack, once; the first has no via; each other via is a link of the pack
 * that joins its subject with the subject before it, in either direction; and the route has 2 to 6 subjects. It gives the faults in words, for
 * the one repair call.
 */
internal object RouteCheck {
    data class Item(val subject: String, val via: String?)
    const val MIN = 2
    const val MAX = 6

    fun faults(route: List<Item>, pack: StorePack): List<String> = buildList {
        if (route.size !in MIN..MAX) add("the route has ${route.size} subjects, and a route has $MIN to $MAX")
        val seen = HashSet<String>()
        route.forEachIndexed { index, item ->
            if (pack.subject(item.subject) == null) { add("subject ${item.subject} is not in the pack"); return@forEachIndexed }
            if (!seen.add(item.subject)) add("subject ${item.subject} is twice in the route")
            if (index == 0) { if (item.via != null) add("the first subject ${item.subject} has a via"); return@forEachIndexed }
            val before = route[index - 1].subject
            val via = item.via ?: run { add("subject ${item.subject} has no via"); return@forEachIndexed }
            val link = pack.link(via) ?: run { add("link $via is not in the pack"); return@forEachIndexed }
            if (setOf(link.from, link.to) != setOf(before, item.subject)) add("link $via does not join $before and ${item.subject}")
        }
    }

    /** The route of a model answer `{"route": [{"subject": "...", "via": "..." | null}]}`, or null for another form. */
    fun parse(text: String): List<Item>? = try {
        ((Json.parseToJsonElement(text) as JsonObject)["route"] as JsonArray).map { value ->
            val item = value as JsonObject
            val subject = (item["subject"] as JsonPrimitive).takeIf { it.isString }?.content ?: return null
            val via = item["via"]?.takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).takeIf { p -> p.isString }?.content ?: return null }
            Item(subject, via)
        }
    } catch (_: Exception) { null }
}

/**
 * A2: the base URL of the setting «Адрес хранилища», or null. Plain HTTP goes only to a private IPv4 literal (10.0.0.0/8, 172.16.0.0/12,
 * 192.168.0.0/16, 127.0.0.0/8, four decimal octets with no lead zero) or to localhost, with no DNS lookup. Each other host needs HTTPS. A user
 * part, a path, a query, or a fragment gives null. The release permits cleartext in its network config, so this rule is the check of the store
 * client, and each other client keeps its own scheme check.
 */
internal object StoreAddress {
    fun base(text: String): String? {
        val trimmed = text.trim().removeSuffix("/")
        if (trimmed.isEmpty()) return null
        val uri = try { URI(trimmed) } catch (_: Exception) { return null }
        val scheme = uri.scheme?.lowercase() ?: return null
        val host = uri.host?.lowercase() ?: return null
        if (uri.rawUserInfo != null || uri.rawQuery != null || uri.rawFragment != null || !uri.rawPath.isNullOrEmpty()) return null
        if (uri.rawAuthority?.contains('@') == true) return null
        val port = if (uri.port == -1) "" else ":${uri.port}"
        return when {
            scheme == "https" -> "https://$host$port"
            scheme == "http" && (host == "localhost" || private(host)) -> "http://$host$port"
            else -> null
        }
    }

    /** [host] is a private IPv4 literal of the rule: four decimal octets of 0 to 255 with no lead zero. */
    fun private(host: String): Boolean {
        val parts = host.split('.')
        if (parts.size != 4 || parts.any { it.isEmpty() || it.length > 3 || !it.all(Char::isDigit) || it.length > 1 && it[0] == '0' }) return false
        val (a, b) = parts.map(String::toInt).also { octets -> if (octets.any { it > 255 }) return false }
        return a == 10 || a == 127 || a == 172 && b in 16..31 || a == 192 && b == 168
    }
}
