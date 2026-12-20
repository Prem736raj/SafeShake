package com.premraj.safeshake.core

/** A non-wake-up accelerometer requires the processor to stay awake for timely delivery. */
object MonitoringPolicy {
    const val FALLBACK_SESSION_MS = 2 * 60 * 60 * 1_000L
    // Renew before the timeout only for an explicitly extended, still-healthy session.
    const val RENEW_AFTER_MS = FALLBACK_SESSION_MS - 60_000L
    fun canRenew(optedIn: Boolean, monitoring: Boolean, receiving: Boolean, lockHeld: Boolean): Boolean =
        optedIn && monitoring && receiving && lockHeld

    fun fallbackExpired(startElapsedMs: Long, nowElapsedMs: Long): Boolean =
        nowElapsedMs - startElapsedMs >= FALLBACK_SESSION_MS
}
