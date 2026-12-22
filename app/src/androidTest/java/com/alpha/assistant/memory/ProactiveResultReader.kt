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
