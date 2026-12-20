package com.premraj.safeshake.tracking

import java.util.concurrent.ConcurrentHashMap

/**
 * Keeps a user's terminal choice visible while its encrypted row is being saved.
 * This is process-local: after process death an unclosed active row defaults to stopped.
 */
internal class PendingTrackingEnds(private val nowEpochMs: () -> Long = { System.currentTimeMillis() }) {
    private data class Intent(val state: String, val expiresAt: Long)
    private val intents = ConcurrentHashMap<String, Intent>()

    fun record(reader: String, state: String, expiresAt: Long) {
        require(state == "safe" || state == "stopped")
        pruneExpired()
        // Like persisted terminal rows, the first terminal choice cannot be reopened or overwritten.
        intents.putIfAbsent(reader, Intent(state, expiresAt))
    }

    fun stateFor(reader: String): String? {
        val intent = intents[reader] ?: return null
        if (intent.expiresAt <= nowEpochMs()) {
            intents.remove(reader, intent)
            return null
        }
        return intent.state
    }

    fun complete(reader: String) { intents.remove(reader) }

    fun pruneExpired() {
        val now = nowEpochMs()
        intents.entries.removeAll { it.value.expiresAt <= now }
    }
}
