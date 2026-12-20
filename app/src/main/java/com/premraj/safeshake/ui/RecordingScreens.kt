package com.premraj.safeshake.ui

import android.Manifest
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.premraj.safeshake.core.PermissionCoordinator
import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.SettingsRepository
import com.premraj.safeshake.recording.*
import kotlinx.coroutines.*
import java.time.Instant

@Composable
internal fun RecordingSetup(settings: AppSettings, repository: SettingsRepository) {
    val context = LocalContext.current; val scope = rememberSafeScope()
    val server by ServerSetupChecks.status.collectAsStateWithLifecycle()
    var consent by remember { mutableStateOf<String?>(null) }; var feedback by remember { mutableStateOf("") }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        scope.launch { repository.setRecordingEnabled(granted) }
        feedback = if (granted) "Recording enabled. Re-arm from the visible app to prepare microphone access." else "Microphone permission denied. Other SOS actions remain available."
    }
    Text("Emergency audio", style = MaterialTheme.typography.titleMedium)
    Text("Record only during SOS after you enable this option and arm Safety Mode. Android shows microphone use. Completed clips are encrypted on your phone and kept for 7 days.")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Record audio during SOS", Modifier.weight(1f).padding(top = 12.dp))
        Switch(settings.recordingEnabled, modifier = Modifier.semantics { contentDescription = "Record audio during SOS" }, enabled = !settings.isArmed, onCheckedChange = {
            if (it) consent = "record" else scope.launch { repository.setRecordingEnabled(false) }
        })
    }
    Text(if (PermissionCoordinator.microphoneGranted(context)) "Microphone permission granted" else "Microphone permission needed", style = MaterialTheme.typography.bodySmall)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("Back up audio to my SOS link", Modifier.weight(1f).padding(top = 12.dp))
        Switch(settings.recordingBackupEnabled, modifier = Modifier.semantics { contentDescription = "Back up audio to my SOS link" }, enabled = !settings.isArmed, onCheckedChange = {
            if (!it) scope.launch { repository.setRecordingBackupEnabled(false) }
            else if (!settings.recordingEnabled || !settings.liveTrackingEnabled) feedback = "Enable SOS recording and configured live SOS sharing first. The server must support audio backup."
            else if (server.origin != settings.trackingEndpoint || !server.audio) feedback = "Check server connection above; compatible audio storage must be available."
            else consent = "backup"
        })
    }
    Text("Clips are saved about every minute. Recording stops after 30 minutes, when storage reaches 50 MB, or when you end/disarm SOS. A siren or phone call can obscure or interrupt audio. A sudden process interruption may lose the current unfinished clip.", style = MaterialTheme.typography.bodySmall)
    Text("Backup requires internet and your configured audio-enabled server. Anyone holding the SOS link can listen until its original 2-hour expiry, including after I'm safe. Disabling backup cancels pending uploads; use Audio → Delete to request removal of uploaded copies. Downloaded copies cannot be recalled.", style = MaterialTheme.typography.bodySmall)
    if (feedback.isNotBlank()) Text(feedback)
    if (settings.isArmed) Text("Disarm to change recording options, then re-arm.")
    if (consent != null) {
        val record = consent == "record"
        AlertDialog(onDismissRequest = { consent = null }, title = { Text(if (record) "Enable SOS microphone recording?" else "Back up emergency audio?") },
            text = { Text(if (record) "While Safety Mode is armed, SafeShake prepares microphone access. Audio capture starts only after the SOS countdown finishes and continues with the screen locked while the service runs. Completed clips are encrypted in private app storage; the unfinished clip and playback use temporary private audio files. Clips expire locally after 7 days. No audio is uploaded unless backup is separately enabled. Test gestures never record or contact anyone." else "During SOS, audio clips will be sent over HTTPS to ${settings.trackingEndpoint} and made available through the private SOS link. The server operator and link holders can listen. Cloud storage is encrypted by the provider; this is not end-to-end encryption. Access expires with the original 2-hour session. Failed uploads retry until expiry while backup remains enabled. Offline deletion can be delayed. Only enable for a server you trust.") },
            confirmButton = { TextButton(onClick = { consent = null
                if (record) {
                    if (PermissionCoordinator.microphoneGranted(context)) scope.launch { repository.setRecordingEnabled(true) }
                    else microphone.launch(Manifest.permission.RECORD_AUDIO)
                } else scope.launch { repository.setRecordingBackupEnabled(true) }
            }) { Text("Enable") } }, dismissButton = { TextButton(onClick = { consent = null }) { Text("Cancel") } })
    }
}

@Composable
internal fun RecordingStatusCard() {
    val status by RecordingRuntime.status.collectAsStateWithLifecycle()
    if (status.message.isNotBlank()) Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if (status.active) "Microphone recording active" else "Emergency audio", style = MaterialTheme.typography.titleMedium)
            Text(status.message)
        }
    }
}

@Composable
internal fun RecordingsScreen() {
    val context = LocalContext.current; val scope = rememberSafeScope()
    val vault = remember { RecordingVault(context) }
    val revision by RecordingRuntime.revision.collectAsStateWithLifecycle()
    val recording by RecordingRuntime.status.collectAsStateWithLifecycle()
    val resume = refreshOnResume()
    var items by remember { mutableStateOf(emptyList<SavedRecording>()) }
    var pendingCount by remember { mutableIntStateOf(0) }
    var blockedDeletionCount by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf<SavedRecording?>(null) }
    var player by remember { mutableStateOf<MediaPlayer?>(null) }
    var playing by remember { mutableStateOf<String?>(null) }
    var playbackJob by remember { mutableStateOf<Job?>(null) }
    var playbackFile by remember { mutableStateOf<java.io.File?>(null) }
    val lifecycle = LocalLifecycleOwner.current
    fun stopPlayback() {
        playbackJob?.cancel(); playbackJob = null
        runCatching { player?.release() }; player = null; playing = null
        playbackFile?.delete(); playbackFile = null
    }
    DisposableEffect(lifecycle) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP) stopPlayback() }
        lifecycle.lifecycle.addObserver(observer)
        onDispose { lifecycle.lifecycle.removeObserver(observer); stopPlayback() }
    }
    LaunchedEffect(recording.active) { if (recording.active) stopPlayback() }
    LaunchedEffect(revision, resume) {
        try {
            val result = withContext(Dispatchers.IO) { vault.cleanup(); Triple(vault.list(), vault.pendingDeletes().size, vault.blockedDeletionCount()) }
            items = result.first; pendingCount = result.second; blockedDeletionCount = result.third
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { feedback = "Audio library unavailable. Check device storage." }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text("Emergency audio", style = MaterialTheme.typography.headlineMedium)
        RecordingStatusCard()
        ExpandableSection("Audio storage details", SafeSymbol.LOCK) { Text("Encrypted on this phone. Playback stops when you leave. Clips older than 7 days are removed when cleanup runs.") }
        if (blockedDeletionCount > 0) Text("$blockedDeletionCount damaged deletion request(s) were isolated. Other audio remains usable. These remote removals could not be confirmed; original link access still expires. Encrypted recovery records are removed when cleanup runs after 7 days.", color = MaterialTheme.colorScheme.error)
        if (pendingCount > 0) Text("$pendingCount remote deletion request(s) pending. Reconnect to complete removal; link access expires within 2 hours of SOS.")
        OutlinedButton(onClick = { RecordingBackupWorker.enqueue(context); feedback = "Backups and deletions will retry with internet. Disabled backup cancels pending uploads." }) { IconLabel(SafeSymbol.REFRESH, "Retry backup & deletion") }
        if (feedback.isNotBlank()) Text(feedback)
        if (items.isEmpty()) Text(if (recording.active) "Saving the first clip…" else "No recordings yet. Enable audio in Settings.")
        items.forEach { item -> Card(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(Instant.ofEpochMilli(item.createdAt).toString(), style = MaterialTheme.typography.titleSmall)
                Text("${item.durationMs / 1000} seconds • ${item.bytes / 1024} KB")
                Text(when (item.backupState) {
                    "pending" -> "Backup queued until the SOS link expires."
                    "uploaded" -> "Backup uploaded. Available through the SOS link until ${Instant.ofEpochMilli(item.backup!!.expiresAt)}."
                    "expired" -> "Backup window expired. Local clip kept."
                    "cancelled" -> "Backup cancelled. Local clip kept."
                    "unavailable" -> "Backup failed or unsupported. Local clip kept."
                    "corrupt" -> "Recording damaged or key unavailable. Playback is unavailable."
                    else -> "Stored only on this phone."
                })
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(enabled = !recording.active && item.backupState != "corrupt", onClick = {
                        if (playing == item.id) stopPlayback()
                        else {
                            stopPlayback(); playing = item.id
                            playbackJob = scope.launch {
                                var materialized: java.io.File? = null
                                try {
                                    val file = withContext(Dispatchers.IO) { vault.playback(item.id).also { materialized = it } }
                                    ensureActive()
                                    playbackFile = file
                                    player = MediaPlayer().apply {
                                        setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                                        setDataSource(file.absolutePath)
                                        setOnPreparedListener { if (playing == item.id) it.start() else it.release() }
                                        setOnCompletionListener { stopPlayback() }
                                        setOnErrorListener { _, _, _ -> feedback = "Audio could not be played."; stopPlayback(); true }
                                        prepareAsync()
                                    }
                                } catch (cancelled: CancellationException) { withContext(NonCancellable + Dispatchers.IO) { materialized?.delete() }; throw cancelled }
                                catch (_: Exception) { feedback = "Audio could not be played."; stopPlayback() }
                            }
                        }
                    }) { Text(if (playing == item.id) "Stop" else "Play") }
                    TextButton(onClick = { deleting = item }) { Text("Delete") }
                }
            }
        } }
    }
    deleting?.let { item -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete this recording?") },
        text = { Text("This removes the local clip and queues deletion of its server copy if backup was enabled. Offline remote deletion may be delayed until reconnection or link expiry. Copies already downloaded by others cannot be recalled.") },
        confirmButton = { TextButton(onClick = { deleting = null; stopPlayback(); scope.launch {
            try { withContext(Dispatchers.IO) { vault.delete(item.id) }; RecordingBackupWorker.enqueue(context); feedback = "Local recording deleted. Any remote removal will retry when connected." }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { feedback = "Recording could not be deleted. Check storage and try again." }
        } }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Keep") } }) }
}
