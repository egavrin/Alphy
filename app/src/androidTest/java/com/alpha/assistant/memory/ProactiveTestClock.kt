package com.alpha.assistant.memory

import org.json.JSONObject

/** Move only the due check in an isolated workflow database. Android still owns the live job clock. */
internal fun MemoryStore.setGoalDue(id: String, late: Long = 1L, expiry: Boolean = false) {
    require(name != "alpha-memory.db")
    transaction {
        val label = "goal:$id"
        val state = db.rawQuery("SELECT payload FROM memory_goals WHERE id=?", arrayOf(id)).use {
            check(it.moveToFirst())
            JSONObject(keys.open(label, it.getBlob(0)).decodeToString())
        }
        state.put(if (expiry) "expires" else "due", System.currentTimeMillis() - late)
        db.execSQL("UPDATE memory_goals SET payload=? WHERE id=?",
            arrayOf(keys.seal(label, state.toString().toByteArray()), id))
    }
}
