package com.premraj.safeshake.recording

import android.content.Context
import android.media.MediaRecorder
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.tracking.TrackingSession
import java.util.UUID

/** Recorder operations and native callbacks use one private looper, including stop during prepare. */
class EmergencyRecorder(private val context: Context) {
    private val owner = UUID.randomUUID().toString()
    init { RecordingRuntime.claim(owner) }
    private fun publish(value: RecordingStatus) = RecordingRuntime.publish(owner, value)
    private val thread = HandlerThread("SafeShakeRecording").apply { start() }
    private val handler = Handler(thread.looper)
    private val vault = RecordingVault(context)
    private var recorder: MediaRecorder? = null
    private var recordingCallback: AudioManager.AudioRecordingCallback? = null
    private var id: String? = null
    private var startedElapsed = 0L
    private var sessionElapsed = 0L
    private var createdAt = 0L
    private var backup: () -> TrackingSession? = { null }
    private var running = false
    private var closed = false
    private val generation = java.util.concurrent.atomic.AtomicInteger()
    private var sessionGeneration = 0
    private val nextSegment = Runnable { finishSegment(continueRecording = true) }

    fun start(prepared: Boolean, enabled: Boolean, session: () -> TrackingSession? = { null }) {
        if (closed) return
        val requested = generation.incrementAndGet()
        handler.post {
            if (generation.get() != requested) return@post
            if (running) return@post
            if (!enabled) { publish(RecordingStatus("Emergency recording is off.", ready = prepared)); return@post }
            if (!prepared || !PermissionCoordinator.microphoneGranted(context)) {
                publish(RecordingStatus("Recording unavailable. Disarm, enable microphone permission and re-arm from the app.")); return@post
            }
            backup = session; sessionGeneration = requested; sessionElapsed = SystemClock.elapsedRealtime(); running = true
            startSegment()
        }
    }
    private fun startSegment() {
        if (!running || sessionGeneration != generation.get()) return
        try {
            vault.cleanup()
            if (!RecordingPolicy.canStart(vault.usedBytes(), SystemClock.elapsedRealtime() - sessionElapsed)) {
                running = false; publish(RecordingStatus("Recording stopped at the 30-minute or 50 MB limit. Saved clips remain in Audio.", ready = true)); return
            }
            val newId = UUID.randomUUID().toString(); id = newId
            val file = vault.temp(newId)
            @Suppress("DEPRECATION")
            val media = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
            recorder = media
            media.setAudioSource(MediaRecorder.AudioSource.MIC)
            media.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            media.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            media.setAudioChannels(1); media.setAudioSamplingRate(16_000); media.setAudioEncodingBitRate(32_000)
            media.setOutputFile(file.absolutePath)
            media.setMaxFileSize(RecordingPolicy.MAX_CLIP_BYTES.toLong())
            val remaining = RecordingPolicy.segmentDuration(SystemClock.elapsedRealtime() - sessionElapsed)
            if (remaining <= 0) { running = false; release(media); recorder = null; id = null; vault.discardTemp(newId); publish(RecordingStatus("Recording stopped at the session time limit.", ready = true)); return }
            media.setMaxDuration(remaining.toInt())
            media.setOnInfoListener { source, what, _ -> if (recorder === source) when (what) {
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED -> finishSegment(false)
                MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED -> finishSegment(true)
            } }
            media.setOnErrorListener { source, _, _ -> if (recorder === source) fail("Microphone recording interrupted. Previously saved clips remain in Audio.") }
            if (Build.VERSION.SDK_INT >= 29) {
                val callback = object : AudioManager.AudioRecordingCallback() {
                    override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>) {
                        if (recorder === media && configs.any { it.isClientSilenced }) {
                            running = false; finishSegment(false)
                            publish(RecordingStatus("Android silenced the microphone. Recording stopped; earlier clips remain in Audio.", ready = true))
                        }
                    }
                }
                recordingCallback = callback
                media.registerAudioRecordingCallback({ command -> handler.post(command) }, callback)
            }
            publish(RecordingStatus("Starting SOS microphone recording…", ready = true))
            media.prepare()
            if (sessionGeneration != generation.get() || RecordingPolicy.segmentDuration(SystemClock.elapsedRealtime() - sessionElapsed) == 0L) {
                recorder = null; id = null; running = false; release(media); vault.discardTemp(newId)
                if (sessionGeneration == generation.get()) publish(RecordingStatus("Recording stopped at the session time limit.", ready = true))
                return
            }
            startedElapsed = SystemClock.elapsedRealtime(); createdAt = System.currentTimeMillis()
            media.start()
            if (sessionGeneration != generation.get()) { running = false; finishSegment(false); return }
            publish(RecordingStatus("Recording SOS audio. Saving encrypted clips every minute.", true, true))
            handler.postDelayed(nextSegment, RecordingPolicy.segmentDuration(SystemClock.elapsedRealtime() - sessionElapsed))
        } catch (_: Exception) { fail("Recording could not start. Check microphone availability, privacy controls and storage. SOS continues.") }
    }
    private fun finishSegment(continueRecording: Boolean) {
        handler.removeCallbacks(nextSegment)
        val media = recorder ?: return
        val clipId = id ?: return
        recorder = null; id = null
        val duration = (SystemClock.elapsedRealtime() - startedElapsed).coerceIn(0, 65_000L)
        var saved = false
        try {
            media.stop()
            val audio = java.io.File(context.noBackupFilesDir, "recordings/$clipId.part").readBytes()
            // The session may have become ready since recording started. Resolve its
            // original credentials only as each clip is finalized, never from a later SOS.
            val cloud = backup()?.takeIf { it.expiresAt > System.currentTimeMillis() }
            vault.save(SavedRecording(clipId, createdAt, duration, audio.size, cloud, if (cloud == null) "local" else "pending"), audio)
            saved = true
        } catch (_: Exception) { publish(RecordingStatus("The last audio clip could not be saved. Earlier clips remain in Audio.", ready = true)) }
        finally { release(media); vault.discardTemp(clipId) }
        if (saved) runCatching { RecordingBackupWorker.enqueue(context) }
        if (continueRecording && running && saved && sessionGeneration == generation.get()) startSegment()
        else { running = false; if (saved) publish(RecordingStatus("Recording stopped. Encrypted audio saved in Audio.", ready = true)) }
    }
    private fun fail(message: String) {
        handler.removeCallbacks(nextSegment); running = false
        runCatching { recorder?.reset() }; recorder?.let { release(it) }; recorder = null
        id?.let { vault.discardTemp(it) }; id = null
        publish(RecordingStatus(message, ready = true))
    }
    fun stop() { generation.incrementAndGet(); if (!closed) handler.post { running = false; finishSegment(false); backup = { null } } }
    private fun release(media: MediaRecorder) {
        if (Build.VERSION.SDK_INT >= 29) recordingCallback?.let { runCatching { media.unregisterAudioRecordingCallback(it) } }
        recordingCallback = null; runCatching { media.release() }
    }
    fun close() {
        if (closed) return; closed = true; generation.incrementAndGet()
        handler.post { running = false; finishSegment(false); thread.quitSafely(); publish(RecordingRuntime.status.value.copy(active = false, ready = false)) }
    }
}
