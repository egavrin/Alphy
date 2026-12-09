package com.alpha.assistant.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

/**
 * One subject of a land of `GET /api/land` (knowledge map spec, "Store: two read requests"): [needs] are the "needs first" ids, also of other
 * lands, [ready] tells that its store lesson can play, and [picture] is the file hash of its first picture view.
 */
internal data class Subject(val id: String, val topic: String, val name: String, val line: String,
    val age: Int?, val needs: List<String>, val ready: Boolean, val picture: String?)

/** A land: one topic of the store with the subjects of the topic and of the topics under it. [area] is the root topic, which chooses the landscape. */
internal data class Land(val id: String, val name: String, val parent: String?, val area: String, val subjects: List<Subject>) {
    companion object {
        /** The land of [json], or null for text that is no land. */
        fun parse(json: String): Land? = try {
            val root = Json.parseToJsonElement(json) as JsonObject
            Land(root.text("id"), root.text("name"), root.textOrNull("parent"), root.text("area"), (root["subjects"] as JsonArray).map { item ->
                val s = item as JsonObject
                Subject(s.text("id"), s.text("topic"), s.text("name"), s.textOrNull("line").orEmpty(),
                    (s["age"] as? JsonPrimitive)?.doubleOrNull?.toInt(), (s["needs"] as JsonArray).map { (it as JsonPrimitive).content },
                    (s["page"] as? JsonPrimitive)?.booleanOrNull == true, s.textOrNull("picture"))
            })
        } catch (_: Exception) { null }

        private fun JsonObject.text(name: String): String = (this[name] as JsonPrimitive).also { require(it.isString) }.content
        private fun JsonObject.textOrNull(name: String): String? = this[name]?.takeIf { it !is JsonNull }?.let { (it as JsonPrimitive).content }
    }
}
