package com.premraj.safeshake.tracking

import android.content.Context
import com.premraj.safeshake.BuildConfig
import com.premraj.safeshake.core.EmergencyLocation
import com.premraj.safeshake.core.EmergencyLocationManager
import kotlinx.coroutines.*

internal object LivePointPolicy {
    fun canReplace(previous: EmergencyLocation?, next: EmergencyLocation, now: Long): Boolean {
        if (!TrackingPolicy.usableFix(next.timestampEpochMs, now)) return false
        if (previous == null || !TrackingPolicy.usableFix(previous.timestampEpochMs, now)) return true
        return next.timestampEpochMs > previous.timestampEpochMs ||
            (next.timestampEpochMs == previous.timestampEpochMs && next.accuracyMeters < previous.accuracyMeters)
    }

    suspend fun submit(point: EmergencyLocation, now: Long, upload: suspend () -> Unit): Boolean {
        if (!TrackingPolicy.usableFix(point.timestampEpochMs, now)) return false
        return try {
            upload()
            true
        } catch (error: TrackingHttpError) {
            // A fix near the age boundary may expire in transit. Only treat
            // a 400 from the point PUT as a rejected point, never as a session end.
            if (error.status != 400) throw error
            false
        }
    }
}

class LiveTrackingController(private val context: Context, private val scope: CoroutineScope) {
    private val store = TrackingStore(context)
    private class Owner(@Volatile var session: TrackingSession) {
        @Volatile var terminalState: String? = null
    }
    private var owner: Owner? = null
    private var job: Job? = null

    suspend fun start(endpoint: String): TrackingSession? {
        val valid = TrackingPolicy.endpoint(endpoint, BuildConfig.DEBUG) ?: return null
        val session = withContext(Dispatchers.IO) {
            val issuedAt = System.currentTimeMillis()
            TrackingSession(valid, TrackingPolicy.token(issuedAt), TrackingPolicy.token(issuedAt), issuedAt + TrackingPolicy.SESSION_MS)
        }
        val started = Owner(session)
        owner = started
        TrackingRuntime.activeReader = session.reader
        try {
            withContext(Dispatchers.IO) {
                store.add(session)
                // Stop wins even when its closure ran before a busy add() completed.
                started.terminalState?.let { store.end(session.reader, it) }
            }
            currentCoroutineContext().ensureActive()
            if (owner !== started || started.terminalState != null) return null
        } catch (cancelled: CancellationException) {
            started.terminalState = started.terminalState ?: "stopped"
            TrackingRuntime.pendingEnds.record(session.reader, started.terminalState!!, session.expiresAt)
            if (owner === started) owner = null
            if (TrackingRuntime.activeReader == session.reader) TrackingRuntime.activeReader = null
            persistClosure(started)
            throw cancelled
        } catch (_: Exception) {
            if (owner === started) owner = null
            if (TrackingRuntime.activeReader == session.reader) TrackingRuntime.activeReader = null
            TrackingRuntime.status.value = TrackingStatus("Live sharing could not start: retry storage unavailable. Other SOS actions continue.")
            return null
        }
        TrackingRuntime.status.value = TrackingStatus("Connecting live sharing… Link activates when internet is available.", session.viewLink)
        runCatching { TrackingRetryWorker.ensureRecovery(context); TrackingRetryWorker.enqueue(context, delayed = true) }
        job = scope.launch {
            val api = TrackingApi()
            var failures = 0
            var created = false
            var latestFix: EmergencyLocation? = null
            var handledSequence = 0L
            while (isActive && TrackingRuntime.activeReader == session.reader) {
                if (System.currentTimeMillis() >= started.session.expiresAt) {
                    TrackingRuntime.status.value = TrackingStatus("Live link expired. SOS alarms remain active.")
                    end("stopped", report = false)
                    break
                }
                try {
                    val fix = EmergencyLocationManager(context).getBestLocation()
                    ensureActive()
                    val saved = withContext(Dispatchers.IO) {
                        if (fix != null && LivePointPolicy.canReplace(latestFix, fix, System.currentTimeMillis())) {
                            store.queue(session.reader, fix)
                            latestFix = fix
                        }
                        store.sessions().firstOrNull { it.reader == session.reader && it.state == "active" }
                    } ?: break
                    if (!created) {
                        val remote = api.create(saved)
                        if (remote.getString("state") != "active") { end("stopped"); break }
                        val expiry = minOf(saved.expiresAt, remote.optLong("expiresAt", saved.expiresAt))
                        started.session = saved.copy(expiresAt = expiry)
                        withContext(Dispatchers.IO) { store.edit { rows -> rows.map { if (it.reader == saved.reader) it.copy(expiresAt = expiry) else it } } }
                        created = true
                    }
                    ensureActive()
                    val pending = withContext(Dispatchers.IO) { store.sessions().firstOrNull { it.reader == session.reader && it.state == "active" } } ?: break
                    // Preserve the latest snapshot for other active SOS channels.
                    // A network exception leaves the sequence available for retry.
                    val submitted = if (pending.point != null && pending.sequence > handledSequence) {
                        val accepted = LivePointPolicy.submit(pending.point, System.currentTimeMillis()) { api.update(pending) }
                        handledSequence = pending.sequence
                        pending.point.takeIf { accepted }
                    } else null
                    ensureActive()
                    val remote = api.view(pending)
                    if (remote.getString("state") != "active") { end("stopped"); break }
                    failures = 0
                    val confirmed = submitted != null &&
                        remote.optJSONObject("point")?.optLong("timestampEpochMs") == submitted.timestampEpochMs
                    TrackingRuntime.status.value = TrackingStatus(
                        if (confirmed) "Live sharing connected. Location updated. Link expires within 2 hours."
                        else "Live link connected. No new position confirmed. The last location may be stale.",
                        session.viewLink, remote.optLong("acknowledgedAt", 0))
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (error: TrackingHttpError) {
                    if (error.status in listOf(400, 401, 409, 410)) {
                        TrackingRuntime.status.value = TrackingStatus("Live sharing unavailable. Check the server and phone time; other SOS actions continue.")
                        end("stopped", report = false); break
                    }
                    failures++
                    TrackingRuntime.status.value = TrackingStatus("Live update pending. Connection unavailable; keeping only the latest fix.", session.viewLink)
                } catch (_: Exception) {
                    failures++
                    TrackingRuntime.status.value = TrackingStatus("Live update pending. Connection unavailable; keeping only the latest fix.", session.viewLink)
                }
                delay(if (failures == 0) 20_000L else (10_000L * (1L shl failures.coerceAtMost(4))).coerceAtMost(120_000L))
            }
        }
        return started.session
    }

    fun end(state: String, report: Boolean = true) {
        val stopped = owner ?: return
        stopped.terminalState = state
        // Publish intent before releasing ownership; recovery can run before the IO closure task.
        TrackingRuntime.pendingEnds.record(stopped.session.reader, state, stopped.session.expiresAt)
        owner = null
        if (TrackingRuntime.activeReader == stopped.session.reader) TrackingRuntime.activeReader = null
        job?.cancel(); job = null
        if (report) TrackingRuntime.status.value = TrackingStatus("Sharing stopped on this phone. Remote ${if (state == "safe") "‘I’m safe’ update" else "closure"} pending; reconnect to finish.")
        persistClosure(stopped)
    }

    private fun persistClosure(stopped: Owner) {
        // This disk-only task must survive foreground-service scope cancellation.
        scope.launch(NonCancellable + Dispatchers.IO) {
            try {
                store.end(stopped.session.reader, stopped.terminalState ?: "stopped")
                TrackingRetryWorker.enqueue(context)
            } catch (_: Exception) {
                if (TrackingRuntime.activeReader == null) TrackingRuntime.status.value = TrackingStatus("Sharing stopped locally. Remote closure could not be queued; reopen the app to retry. Link access still expires.")
            }
        }
    }
}
