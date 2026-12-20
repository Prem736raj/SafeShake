package com.premraj.safeshake

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.premraj.safeshake.core.EmergencyLocation
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.tracking.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.ListenableWorker
import java.io.File

@RunWith(AndroidJUnit4::class)
class Phase4TrackingTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun session() = TrackingSession("http://localhost:8787", TrackingPolicy.token(), TrackingPolicy.token(), System.currentTimeMillis() + TrackingPolicy.SESSION_MS)
    @Test fun liveSharingAndCheckInSmsDefaultOff() = runBlocking {
        val settings = SettingsRepository(context).settings.first()
        assertFalse(settings.liveTrackingEnabled); assertFalse(settings.safeSmsEnabled)
    }
    @Test fun encryptedQueueKeepsOnlyLatestFixAndEndingWins() {
        val store = TrackingStore(context)
        val session = session()
        TrackingRuntime.activeReader = session.reader
        try {
            store.add(session)
            store.queue(session.reader, EmergencyLocation(12.0, 77.0, 10f, System.currentTimeMillis(), false))
            store.queue(session.reader, EmergencyLocation(13.0, 77.0, 10f, System.currentTimeMillis(), false))
            val saved = TrackingStore(context).sessions().first { it.reader == session.reader }
            assertEquals(2L, saved.sequence); assertEquals(13.0, saved.point!!.latitude, 0.0)
            val bytes = File(context.noBackupFilesDir, "tracking.enc").readBytes()
            assertFalse(String(bytes).contains(session.reader)); assertFalse(String(bytes).contains(session.writer))
            store.end(session.reader, "safe")
            store.queue(session.reader, EmergencyLocation(14.0, 77.0, 10f, System.currentTimeMillis(), false))
            store.end(session.reader, "stopped")
            val ended = store.sessions().first { it.reader == session.reader }
            assertEquals("safe", ended.state); assertNull(ended.point)
        } finally { store.remove(session.reader); TrackingRuntime.activeReader = null }
    }
    @Test fun androidApiCreatesUpdatesAcknowledgesAndEndsLocalSession() = runBlocking {
        val api = TrackingApi()
        val session = session()
        assertEquals("active", api.create(session).getString("state"))
        assertEquals("active", api.create(session).getString("state"))
        api.update(session.copy(sequence = 1, point = EmergencyLocation(12.9, 77.6, 20f, System.currentTimeMillis(), false)))
        assertEquals(12.9, api.view(session).getJSONObject("point").getDouble("latitude"), 0.0)
        api.acknowledge(session)
        assertTrue(api.view(session).getLong("acknowledgedAt") > 0)
        api.update(session.copy(state = "safe"))
        val ended = api.view(session)
        assertEquals("safe", ended.getString("state")); assertTrue(ended.isNull("point"))
    }
    @Test fun retryWorkerPreservesRunningSessionAndClosesInterruptedSessionWithoutReplayingLocation() = runBlocking {
        val store = TrackingStore(context)
        val session = session()
        val api = TrackingApi()
        TrackingRuntime.activeReader = session.reader
        try {
            store.add(session)
            api.create(session)
            store.queue(session.reader, EmergencyLocation(12.9, 77.6, 20f, System.currentTimeMillis(), false))
            val worker = TestListenableWorkerBuilder<TrackingRetryWorker>(context).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertEquals("active", store.sessions().first { it.reader == session.reader }.state)
            // Simulates losing the foreground owner when the process dies.
            TrackingRuntime.activeReader = null
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertFalse(store.sessions().any { it.reader == session.reader })
            val remote = api.view(session)
            assertEquals("stopped", remote.getString("state")); assertTrue(remote.isNull("point"))
        } finally { TrackingRuntime.activeReader = null; store.remove(session.reader) }
    }
    @Test fun failedSafeClosureSurvivesAndFinishesAfterConnectionReturns() = runBlocking {
        val store = TrackingStore(context)
        val original = session()
        val offline = original.copy(endpoint = "http://localhost:8788")
        try {
            store.add(offline); store.end(offline.reader, "safe")
            val worker = TestListenableWorkerBuilder<TrackingRetryWorker>(context).build()
            assertEquals(ListenableWorker.Result.retry(), worker.doWork())
            assertEquals("safe", store.sessions().first { it.reader == offline.reader }.state)
            TrackingRuntime.status.value = TrackingStatus()
            TrackingRetryWorker.restorePendingStatus(context)
            assertTrue(TrackingRuntime.status.value.message.contains("closure pending"))
            store.edit { rows -> rows.map { if (it.reader == offline.reader) it.copy(endpoint = original.endpoint) else it } }
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertFalse(store.sessions().any { it.reader == offline.reader })
            val remote = TrackingApi().view(original)
            assertEquals("safe", remote.getString("state")); assertTrue(remote.isNull("point"))
        } finally { store.remove(original.reader) }
    }

    @Test fun recoveryHonorsSafeIntentBeforeAsyncClosureHasReachedStorage() = runBlocking {
        val store = TrackingStore(context)
        val session = session()
        val api = TrackingApi()
        try {
            TrackingRuntime.activeReader = session.reader
            store.add(session)
            api.create(session)
            assertEquals("active", store.sessions().first { it.reader == session.reader }.state)
            // The foreground owner has stopped, but its queued IO closure has not run yet.
            TrackingRuntime.pendingEnds.record(session.reader, "safe", session.expiresAt)
            TrackingRuntime.activeReader = null
            val worker = TestListenableWorkerBuilder<TrackingRetryWorker>(context).build()
            assertEquals(ListenableWorker.Result.success(), worker.doWork())
            assertFalse(store.sessions().any { it.reader == session.reader })
            assertEquals("safe", api.view(session).getString("state"))
            assertNull(TrackingRuntime.pendingEnds.stateFor(session.reader))
        } finally {
            TrackingRuntime.activeReader = null
            TrackingRuntime.pendingEnds.complete(session.reader)
            store.remove(session.reader)
        }
    }
}
