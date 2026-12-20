package com.premraj.safeshake.core

import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.UUID

data class QuietOutcome(val active: Boolean, val message: String)

/** Restores only values still matching what this session set, respecting manual volume changes. */
internal object QuietRestorePolicy {
    fun shouldRestore(current: Int, applied: Int): Boolean = current == applied
}

/** All phone changes are opt-in, serialized, and recorded before muting for crash recovery. */
class EmergencyQuietController(context: Context) {
    private val app = context.applicationContext
    private val owner = UUID.randomUUID().toString()

    suspend fun begin(): QuietOutcome = withContext(Dispatchers.IO) {
        lock.withLock {
            if (activeOwner == owner) return@withLock QuietOutcome(true, "Emergency quiet mode is active.")
            if (activeOwner != null) return@withLock QuietOutcome(false, "Another quiet session is already active.")
            if (!PermissionCoordinator.quietAccessGranted(app)) {
                return@withLock QuietOutcome(false, "Quiet mode unavailable: allow Do Not Disturb access in Setup.")
            }
            val audio = app.getSystemService(AudioManager::class.java)
            val notifications = app.getSystemService(NotificationManager::class.java)
            val prefs = app.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            // A previous process may have ended without onDestroy. Recover before a new session.
            if (prefs.contains(SNAPSHOT)) restoreLocked(app)
            if (prefs.contains(SNAPSHOT)) return@withLock QuietOutcome(false, "Previous sound settings need recovery; reopen Setup before using quiet mode.")
            val originals = JSONObject()
            val applied = JSONObject()
            for (stream in STREAMS) {
                runCatching {
                    originals.put(stream.toString(), audio.getStreamVolume(stream))
                    applied.put(stream.toString(), if (Build.VERSION.SDK_INT >= 28) audio.getStreamMinVolume(stream) else 0)
                }
            }
            val snapshot = JSONObject()
                .put("originals", originals).put("applied", applied)
                .put("ringer", audio.ringerMode).put("appliedRinger", AudioManager.RINGER_MODE_SILENT)
                .put("filter", notifications.currentInterruptionFilter)
            if (!prefs.edit().putString(SNAPSHOT, snapshot.toString()).commit()) {
                return@withLock QuietOutcome(false, "Quiet mode could not save sound settings. Other SOS actions continue.")
            }
            activeOwner = owner
            var restricted = false
            // Lower streams first. Android refuses volume changes to streams already muted
            // by DND, so activating total silence before these calls leaves old levels intact.
            for (stream in STREAMS) {
                val key = stream.toString()
                if (!originals.has(key)) continue
                runCatching { audio.setStreamVolume(stream, applied.getInt(key), 0) }.onFailure { restricted = true }
            }
            runCatching { audio.ringerMode = AudioManager.RINGER_MODE_SILENT }.onFailure { restricted = true }
            // Android 15+ creates an app-owned implicit DND rule; older versions change the
            // global filter. Never overwrite the global policy or another application's rule.
            runCatching { notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_NONE) }
                .onFailure { restricted = true }
            delay(250)
            for (stream in STREAMS) if (applied.has(stream.toString())) {
                if (runCatching { audio.getStreamVolume(stream) > applied.getInt(stream.toString()) }.getOrDefault(true)) restricted = true
            }
            QuietOutcome(true, if (restricted) "Quiet mode applied where permitted; this phone restricts some sounds." else
                "Emergency quiet mode active. Some protected or call sounds remain controlled by Android.")
        }
    }

    suspend fun end(): String = withContext(Dispatchers.IO) {
        lock.withLock {
            if (activeOwner != null && activeOwner != owner) return@withLock ""
            try { restoreLocked(app) } finally {
                // Ending SOS releases ownership even if the persisted recovery needs a retry.
                activeOwner = null
            }
        }
    }

    companion object {
        private const val STORE = "emergency_quiet_recovery"
        private const val SNAPSHOT = "sound_snapshot"
        private val lock = Mutex()
        private var activeOwner: String? = null
        private val STREAMS = intArrayOf(AudioManager.STREAM_MUSIC, AudioManager.STREAM_ALARM,
            AudioManager.STREAM_RING, AudioManager.STREAM_NOTIFICATION, AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_DTMF, AudioManager.STREAM_VOICE_CALL, AudioManager.STREAM_ACCESSIBILITY)

        suspend fun recoverInterruptedSession(context: Context): String = withContext(Dispatchers.IO) {
            lock.withLock { if (activeOwner == null) restoreLocked(context.applicationContext) else "" }
        }

        private suspend fun restoreLocked(context: Context): String {
            val prefs = context.getSharedPreferences(STORE, Context.MODE_PRIVATE)
            val raw = prefs.getString(SNAPSHOT, null) ?: return ""
            val snapshot = runCatching { JSONObject(raw) }.getOrNull()
                ?: return "Saved sound settings could not be read. Check phone sound settings."
            val audio = context.getSystemService(AudioManager::class.java)
            val notifications = context.getSystemService(NotificationManager::class.java)
            var failed = false
            val originals = snapshot.getJSONObject("originals")
            val applied = snapshot.getJSONObject("applied")
            // Clear only our DND rule on Android 15+. On older versions restore the previous
            // filter only if it is still the total-silence filter that we requested.
            runCatching {
                if (PermissionCoordinator.quietAccessGranted(context)) {
                    if (Build.VERSION.SDK_INT >= 35) notifications.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
                    else if (notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) {
                        notifications.setInterruptionFilter(snapshot.getInt("filter"))
                    }
                } else if (notifications.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_NONE) {
                    failed = true
                }
            }.onFailure { failed = true }
            // DND rule changes are asynchronous. Give Android time to unmute the streams
            // before asking it to restore their levels; otherwise those writes are ignored.
            delay(300)
            // DND can report zero for a stream whose stored minimum is one. Read
            // unmuted indices now, before restoring ringer mode changes ring levels.
            val restoreStreams = STREAMS.filter { stream ->
                val key = stream.toString()
                originals.has(key) && runCatching {
                    QuietRestorePolicy.shouldRestore(audio.getStreamVolume(stream), applied.getInt(key))
                }.getOrDefault(false)
            }
            runCatching {
                if (QuietRestorePolicy.shouldRestore(audio.ringerMode, snapshot.getInt("appliedRinger"))) {
                    audio.ringerMode = snapshot.getInt("ringer")
                }
            }.onFailure { failed = true }
            for (stream in restoreStreams) {
                val key = stream.toString()
                if (!originals.has(key)) continue
                runCatching {
                    audio.setStreamVolume(stream, originals.getInt(key), 0)
                }.onFailure { failed = true }
            }
            delay(150)
            for (stream in restoreStreams) {
                if (runCatching { audio.getStreamVolume(stream) != originals.getInt(stream.toString()) }.getOrDefault(true)) failed = true
            }
            if (!failed && prefs.edit().remove(SNAPSHOT).commit()) return "Previous sound settings restored."
            return "Some sound settings could not be restored. Check phone volumes and Do Not Disturb; reopen SafeShake after granting quiet access."
        }
    }
}
