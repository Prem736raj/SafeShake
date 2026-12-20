package com.premraj.safeshake.core

import android.content.Context
import android.os.PowerManager

/** A wake-up sensor keeps the CPU awake only for its callback, not our idle timer. */
class GestureCpuLease(context: Context, tagSuffix: String = "gesture-dispatch") {
    private val wakeLock = context.getSystemService(PowerManager::class.java)
        .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "${context.packageName}:$tagSuffix")
        .apply { setReferenceCounted(false) }

    fun hold(timeoutMs: Long = GESTURE_TIMEOUT_MS): Boolean = runCatching {
        wakeLock.acquire(timeoutMs.coerceIn(1L, SOS_TIMEOUT_MS))
        wakeLock.isHeld
    }.getOrDefault(false)

    fun release() { runCatching { if (wakeLock.isHeld) wakeLock.release() } }
    internal fun isHeld(): Boolean = wakeLock.isHeld

    companion object {
        const val GESTURE_TIMEOUT_MS = 2_000L
        const val SOS_TIMEOUT_MS = 60_000L
    }
}
