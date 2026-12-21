package com.alpha.assistant.memory

import android.content.ContentValues
import org.json.JSONObject
import java.util.UUID
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

/** A view can only select a native renderer. The host supplies the owner, query and current rows. */
internal enum class MemoryComponent {
    MetricChart, Timeline, DocumentCard, SourceLink, ComparisonTable, KnowledgeMap, GoalProgress, ProjectCard, Checklist, Exercise;

    fun supports(area: MemoryArea) = when (this) {
        MetricChart -> area == MemoryArea.HEALTH || area == MemoryArea.FINANCES
        KnowledgeMap, Exercise -> area == MemoryArea.LEARNING
        ProjectCard -> area == MemoryArea.WORK
        ComparisonTable -> area == MemoryArea.FINANCES || area == MemoryArea.HEALTH
        else -> area != MemoryArea.INBOX
    }

    fun accepts(fact: MemoryFact): Boolean = when (this) {
        MetricChart -> fact.details.type in setOf(RecordType.OBSERVATION, RecordType.EXPENSE) &&
            fact.details.value != null && !fact.details.inferred
        ComparisonTable -> fact.details.value != null && !fact.details.inferred
        Timeline -> fact.details.commitment != null || fact.details.type in setOf(RecordType.EVENT, RecordType.DECISION)
        DocumentCard -> fact.attachment != null
        SourceLink -> true
        KnowledgeMap, Exercise -> fact.details.type in setOf(RecordType.SKILL, RecordType.ASSESSMENT)
        GoalProgress -> fact.details.type == RecordType.GOAL
        ProjectCard -> fact.details.type in setOf(RecordType.PROJECT, RecordType.DECISION, RecordType.DEPENDENCY, RecordType.COMMITMENT)
        Checklist -> fact.details.commitment != null || fact.details.steps.isNotEmpty()
    }
}

internal data class ViewBinding(
    val area: MemoryArea, val component: MemoryComponent, val days: Int? = null, val focus: ViewFocus? = null,
) {
    init {
        require(component.supports(area) && (focus == null || focus.supports(area, component)))
        require(days == null || days in 1..366)
    }

    fun json(): String = JSONObject().put("version", 1).put("area", area.name)
        .put("component", component.name).put("days", days).put("focus", focus?.name).toString()

    companion object {
        fun parse(source: String): ViewBinding {
            require(source.length in 1..512)
            val obj = Json.parseToJsonElement(source) as? JsonObject ?: throw IllegalArgumentException()
            // The grammar only contains flat enum names and integers. Reject duplicate keys before use.
            require('\\' !in source && source.count { it == ':' } == obj.size)
            require(obj.keys.all { it in setOf("version", "area", "component", "days", "focus") })
            val version = obj["version"] as? JsonPrimitive
            require(version?.isString == false && version.intOrNull == 1)
            fun text(name: String): String {
                val value = obj[name] as? JsonPrimitive
                require(value?.isString == true)
                return value.content
            }
            val area = MemoryArea.valueOf(text("area"))
            val component = MemoryComponent.valueOf(text("component"))
            val days = obj["days"]?.let {
                require(it is JsonPrimitive && !it.isString)
                requireNotNull(it.intOrNull)
            }
            val focus = obj["focus"]?.let { ViewFocus.valueOf(text("focus")) }
            return ViewBinding(area, component, days, focus)
        }
    }
}

internal data class SavedMemoryView(val id: String, val space: String, val binding: ViewBinding)
internal data class CurrentMemoryView(val view: SavedMemoryView, val records: List<MemoryFact>)

private fun VaultSession.views(access: MemoryAccess): List<SavedMemoryView> {
    val permitted = space(access.space).areas.intersect(access.areas)
    return db.rawQuery("SELECT id,payload FROM memory_views WHERE scope=?", arrayOf(keys.bucket("views:${access.space}"))).use { rows ->
        buildList {
            while (rows.moveToNext()) {
                val id = rows.getString(0)
                val spec = keys.open("view:${access.space}:$id", rows.getBlob(1)).decodeToString()
                val binding = ViewBinding.parse(spec)
                if (binding.area in permitted) add(SavedMemoryView(id, access.space, binding))
            }
        }
    }
}

internal fun MemoryStore.savedViews(access: MemoryAccess) = read { views(access) }

internal fun MemoryStore.saveView(spec: String, access: MemoryAccess): SavedMemoryView = transaction {
    val binding = ViewBinding.parse(spec)
    require(binding.area in access.areas && binding.area in space(access.space).areas)
    val saved = views(access)
    saved.firstOrNull { it.binding == binding }?.let { return@transaction it }
    require(saved.size < 48)
    val id = UUID.randomUUID().toString()
    db.insertOrThrow("memory_views", null, ContentValues().apply {
        put("id", id)
        put("scope", keys.bucket("views:${access.space}"))
        put("payload", keys.seal("view:${access.space}:$id", binding.json().toByteArray()))
    })
    SavedMemoryView(id, access.space, binding)
}

internal fun MemoryStore.removeView(id: String, access: MemoryAccess) = transaction {
    require(views(access).any { it.id == id })
    check(db.delete("memory_views", "id=?", arrayOf(id)) == 1)
}

internal fun MemoryStore.openView(id: String, access: MemoryAccess, now: Long = System.currentTimeMillis()) = transaction {
    val view = requireNotNull(views(access).singleOrNull { it.id == id })
    val binding = view.binding
    val start = binding.days?.let { now - it * MemoryAgenda.DAY }
    val rows = records(access.copy(areas = setOf(binding.area), purpose = LocalPurpose.VIEW))
        .filter { it.details.validAt(now) && binding.component.accepts(it) && binding.focus?.accepts(it) != false &&
            (start == null || it.eventTime in start..now) }
    CurrentMemoryView(view, rows)
}
