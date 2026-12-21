package com.alpha.assistant.semantic

/** Bounded foreground-only vectors. The caller must authorize and resolve each ID and revision first. */
internal object SessionVectors {
    private data class Key(val database: String, val id: String)
    private data class Entry(val revision: Long, val vectors: List<FloatArray>)
    private const val CAPACITY = 512
    private val cache = LinkedHashMap<Key, Entry>(64, 0.75f, true)

    @Synchronized fun get(database: String, id: String, revision: Long): List<FloatArray>? =
        cache[Key(database, id)]?.takeIf { it.revision == revision }?.vectors

    @Synchronized fun put(database: String, id: String, revision: Long, values: List<FloatArray>) {
        require(values.size in 1..3)
        cache[Key(database, id)] = Entry(revision, values)
        if (cache.size > CAPACITY) cache.remove(cache.keys.first())
    }

    @Synchronized fun invalidate(database: String, id: String) { cache.remove(Key(database, id)) }
    @Synchronized fun forget(database: String) { cache.keys.removeAll { it.database == database } }
    @Synchronized fun clear() { cache.clear() }
}
