package com.msi.openchat.core.backend

/**
 * Thread-safe, bounded LRU event deduplicator with TTL expiration.
 * Ensures idempotent processing of FCM, RTDB, and retry-redelivered events
 * without unbounded memory growth.
 */
class EventDeduplicator(
    private val maxEntries: Int = DEFAULT_MAX_ENTRIES,
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val clockMs: () -> Long = { System.currentTimeMillis() }
) {
    private val seen = object : LinkedHashMap<String, Long>(maxEntries, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>?): Boolean {
            return size > maxEntries
        }
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES = 256
        const val DEFAULT_TTL_MS = 5 * 60 * 1000L // 5 minutes
    }

    /**
     * Marks [eventId] as seen if not already recorded within [ttlMs].
     *
     * @return `true` if this event should be processed (first time seen or expired),
     *         `false` if it is a duplicate within the TTL window.
     */
    @Synchronized
    fun shouldProcess(eventId: String?): Boolean {
        val normalized = eventId?.trim().orEmpty()
        if (normalized.isEmpty()) return true
        val now = clockMs()
        pruneExpiredLocked(now)
        val existing = seen[normalized]
        if (existing != null && (now - existing) < ttlMs) {
            return false
        }
        seen[normalized] = now
        return true
    }

    @Synchronized
    fun markProcessed(eventId: String?) {
        val normalized = eventId?.trim().orEmpty()
        if (normalized.isEmpty()) return
        val now = clockMs()
        pruneExpiredLocked(now)
        seen[normalized] = now
    }

    @Synchronized
    fun size(): Int = seen.size

    @Synchronized
    fun clear() {
        seen.clear()
    }

    private fun pruneExpiredLocked(now: Long) {
        if (seen.size < maxEntries / 2) return
        val it = seen.entries.iterator()
        while (it.hasNext()) {
            if ((now - it.next().value) >= ttlMs) {
                it.remove()
            }
        }
    }
}
