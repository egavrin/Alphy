package com.alpha.assistant.memory

import org.json.JSONObject

/** Inspect the stored receipt before a UI projection can reconcile it. Only for the offline owner fixtures. */
internal fun MemoryStore.readGoalRows(): List<JSONObject> {
    require(goalsEnabled() && spaces().single().id == SELF)
    return read {
        db.rawQuery("SELECT id,payload FROM memory_goals", null).use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    val id = rows.getString(0)
                    add(JSONObject(keys.open("goal:$id", rows.getBlob(1)).decodeToString()))
                }
            }
        }
    }
}

/** The receipt, status and artifact must exist before any view can reconcile a result. */
internal fun MemoryStore.storedReceipts(kind: GoalCapability, status: GoalStatus): List<JSONObject> {
    val state = readGoalRows().single { it.getString("capability") == kind.name }
    check(state.getString("status") == status.name)
    check(state.getString("owner") == SELF && state.getString("domain") == kind.area.name)
    check(state.getString("read") == kind.input && state.getString("write") == kind.output)
    check(state.getString("delivery") == "IN_APP" && state.getString("approval") == kind.approval)
    val log = state.getJSONArray("receipts")
    val events = List(log.length()) { log.getJSONObject(it) }
    val ready = events.single { it.getString("event") == "ready" && it.getString("trigger") == "DUE" }
    for (field in listOf("source", "revision", "owner", "domain", "capability", "policy", "approval", "consentedAt")) {
        check(state.get(field) == ready.get(field)) { "The stored grant and receipt disagree on $field." }
    }
    check(ready.getString("status") == "READY" && ready.getString("occurrence").isNotBlank())
    check(ready.getLong("at") >= ready.getLong("due"))
    check(ready.getString("artifact") == state.getString("artifact"))
    return events
}
