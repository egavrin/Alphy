package com.alpha.assistant.cloud

import com.alpha.assistant.data.MessageProvenance
import com.alpha.assistant.memory.MemoryArea
import com.alpha.assistant.memory.MemoryProposal
import com.alpha.assistant.memory.statements
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONArray
import org.json.JSONObject

internal const val PROPOSE_MEMORY = "propose_memory"

internal fun CloudRequest.plainMemoryTurn(): CloudTurn? {
    val context = decisionContext ?: return null
    val turn = context.originalUserTurn
    return turn.takeIf {
        it.role == "user" && turns.lastOrNull() == it && it.images.isEmpty() &&
            chatDecision && !follow && context.reviewedMemory == null && context.inputProvenance == MessageProvenance.CLEAN &&
            spokenContext == null && !voiceScreen && shownScreen == null && screenContext == null && screenImages.isEmpty() &&
            selectedText.isEmpty() && !agentPlan && !scheduledAgent && generationStage == null
    }
}

internal fun proposalSchema(): JSONObject {
    val areas = MemoryArea.entries.filterNot { it == MemoryArea.INBOX }.map { it.name }
    val fields = JSONObject().put("area",JSONObject().put("type","string").put("enum",JSONArray(areas)))
        .put("fact",JSONObject().put("type","string"))
    return JSONObject().put("type","object").put("properties",fields)
        .put("required",JSONArray(listOf("area","fact"))).put("additionalProperties",false)
}

// Untrusted proposals can only select one verbatim, eligible sentence. They cannot set a mode or write a record.
internal fun parseMemoryProposal(raw: String, input: String, provider: AiProvider): MemoryProposal? {
    val fields = try { ChatToolReply.strictObject(raw,4096) } catch (_: RuntimeException) { return null }
    if (fields.keys != setOf("area","fact")) return null
    fun field(key: String) = (fields[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
    val area = MemoryArea.entries.singleOrNull { it.name == field("area") } ?: return null
    val candidate = MemoryProposal(field("fact") ?: return null, area, provider)
    return candidate.takeIf { statements(input).any { it.permits(candidate) } }
}
