package com.alpha.assistant.store

import java.io.File
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put

/** The JSON of [file], or null for a file that is absent or does not parse. */
internal fun readJson(file: File): JsonElement? = try { if (file.isFile) Json.parseToJsonElement(file.readText()) else null } catch (_: Exception) { null }

/** Writes [value] to a temp file first, so a stop in the write keeps the file before. */
internal fun writeJson(file: File, value: JsonElement) {
    file.parentFile?.mkdirs()
    val temp = File(file.parentFile, file.name + ".part")
    temp.writeText(value.toString())
    if (!temp.renameTo(file)) { file.delete(); temp.renameTo(file) }
}

/** A finished store lesson: the subject [id] of the land [topic], with its [age] for the rings of the world. */
internal data class Star(val id: String, val topic: String, val age: Int?)

/**
 * The map of the phone (knowledge map spec, "App: my map") in the folder [dir]: one file for each land that the child entered (the answer of
 * the store and its ETag), the world file, the stars, the last land, and the goal of each land. The stars never leave the phone. A file that
 * does not parse reads as absent. Each write goes to a temp file first, so a stop in the write keeps the file before.
 */
internal class MyMap(private val dir: File) {
    /** The stored land of [topic], or null. */
    @Synchronized fun land(topic: String): Land? = landFile(topic)?.let(::read)?.let { it["land"]?.toString() }?.let(Land::parse)

    /** Each land of this phone, the last kept first. */
    @Synchronized fun lands(): List<Land> = File(dir, "lands").listFiles { file -> file.extension == "json" }.orEmpty()
        .sortedByDescending(File::lastModified).mapNotNull { land(it.nameWithoutExtension) }

    /** The ETag of the stored land of [topic], or null. */
    @Synchronized fun etag(topic: String): String? = landFile(topic)?.let(::read)?.text("etag")

    /** Keeps [json] as the land of [topic] with [etag], and gives the ids that the stored land did not have (none for a first keep or a bad land). */
    @Synchronized fun keep(topic: String, json: String, etag: String): Set<String> {
        val file = landFile(topic) ?: return emptySet()
        val land = Land.parse(json) ?: return emptySet()
        val before = land(topic)
        writeJson(file, buildJsonObject { put("etag", etag); put("land", Json.parseToJsonElement(json)) })
        return before?.let { old -> land.subjects.map { it.id }.toSet() - old.subjects.map { it.id }.toSet() }.orEmpty()
    }

    /** The world answer of the store as it came, or null. */
    @Synchronized fun world(): String? = read(File(dir, WORLD))?.get("world")?.toString()
    @Synchronized fun worldEtag(): String? = read(File(dir, WORLD))?.text("etag")
    @Synchronized fun keepWorld(json: String, etag: String) {
        val world = try { Json.parseToJsonElement(json) as JsonObject } catch (_: Exception) { return }
        writeJson(File(dir, WORLD), buildJsonObject { put("etag", etag); put("world", world) })
    }

    @Synchronized fun stars(): List<Star> = (readJson(File(dir, STARS)) as? JsonArray)?.mapNotNull { item ->
        (item as? JsonObject)?.let { s -> Star(s.text("id") ?: return@mapNotNull null, s.text("topic").orEmpty(), (s["age"] as? JsonPrimitive)?.intOrNull) }
    }.orEmpty()

    /** Gives [subject] its star, once. */
    fun star(subject: Subject) = synchronized(STARS_LOCK) { addStar(subject.id, subject.topic, subject.age) }

    /** Gives the bundled lesson [id] of [topic] its star, once. */
    fun star(id: String, topic: String) = synchronized(STARS_LOCK) { addStar(id, topic, null) }

    @Synchronized private fun addStar(id: String, topic: String, age: Int?) {
        val all = stars()
        if (all.any { it.id == id }) return
        writeJson(File(dir, STARS), buildJsonArray {
            (all + Star(id, topic, age)).forEach { star ->
                add(buildJsonObject { put("id", star.id); put("topic", star.topic); put("age", star.age) })
            }
        })
    }

    /** The last land that the trail showed. */
    var last: String?
        @Synchronized get() = state()?.text("last")
        @Synchronized set(value) = writeState(value, goals())

    @Synchronized fun goal(topic: String): String? = goals()[topic]
    @Synchronized fun setGoal(topic: String, subject: String?) = writeState(last, if (subject == null) goals() - topic else goals() + (topic to subject))

    private fun goals(): Map<String, String> = (state()?.get("goals") as? JsonObject)?.mapNotNull { (k, v) ->
        (v as? JsonPrimitive)?.takeIf { it.isString }?.let { k to it.content } }?.toMap().orEmpty()

    private fun state() = read(File(dir, STATE))

    private fun writeState(last: String?, goals: Map<String, String>) = writeJson(File(dir, STATE), buildJsonObject {
        put("last", last)
        put("goals", JsonObject(goals.mapValues { JsonPrimitive(it.value) }))
    })

    /** The file of the land [topic]: only a dotted id of the store is a file name. */
    private fun landFile(topic: String): File? = topic.takeIf(TOPIC::matches)?.let { File(dir, "lands/$it.json") }

    private fun read(file: File): JsonObject? = readJson(file) as? JsonObject

    private fun JsonObject.text(name: String): String? = (this[name] as? JsonPrimitive)?.takeIf { it.isString && it !is JsonNull }?.content

    private companion object {
        const val WORLD = "world.json"
        val STARS_LOCK = Any()
        const val STARS = "stars.json"
        const val STATE = "state.json"
        val TOPIC = Regex("[a-z][a-z0-9_]*(\\.[a-z0-9_]+)*")
    }
}
