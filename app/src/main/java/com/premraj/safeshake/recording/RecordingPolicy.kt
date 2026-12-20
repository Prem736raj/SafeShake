package com.premraj.safeshake.recording

object RecordingPolicy {
    const val SEGMENT_MS = 60_000L
    const val SESSION_MS = 30 * 60_000L
    const val MAX_CLIP_BYTES = 1_048_576
    const val MAX_STORAGE_BYTES = 50 * 1_048_576L
    const val RETENTION_MS = 7 * 24 * 60 * 60_000L
    fun validId(id: String) = id.matches(Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"))
    fun canStart(usedBytes: Long, elapsedMs: Long) = usedBytes + MAX_CLIP_BYTES <= MAX_STORAGE_BYTES && elapsedMs in 0 until SESSION_MS
    fun segmentDuration(elapsedMs: Long): Long = (SESSION_MS - elapsedMs).coerceIn(0, SEGMENT_MS)
    fun retained(createdAt: Long, now: Long) = now - createdAt < RETENTION_MS
}
