package com.premraj.safeshake

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineExceptionHandler
import com.premraj.safeshake.core.SafetyRuntime
import com.premraj.safeshake.ui.SafeShakeApp
import com.premraj.safeshake.ui.theme.SafeShakeTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        lifecycleScope.launch(Dispatchers.IO + CoroutineExceptionHandler { _, _ ->
            SafetyRuntime.message.value = "Pending safety-data cleanup or retries could not initialize. Check phone storage and reopen SafeShake."
        }) {
            val soundRecovery = com.premraj.safeshake.core.EmergencyQuietController.recoverInterruptedSession(this@MainActivity)
            if (soundRecovery.isNotBlank()) SafetyRuntime.message.value = soundRecovery
            val vault = com.premraj.safeshake.recording.RecordingVault(this@MainActivity)
            runCatching { vault.cleanup() }
            // Recovery must clear temporary plaintext even if encrypted cleanup fails.
            runCatching { vault.clearPlayback() }
            com.premraj.safeshake.recording.RecordingBackupWorker.ensureCleanup(this@MainActivity)
            com.premraj.safeshake.recording.RecordingBackupWorker.enqueue(this@MainActivity)
            com.premraj.safeshake.sharing.PhotoMaintenanceWorker.ensureCleanup(this@MainActivity)
            runCatching { com.premraj.safeshake.sharing.PhotoMaintenanceWorker.cleanup(this@MainActivity) }
            com.premraj.safeshake.tracking.TrackingRetryWorker.restorePendingStatus(this@MainActivity)
            com.premraj.safeshake.tracking.TrackingRetryWorker.enqueue(this@MainActivity)
            com.premraj.safeshake.sharing.DirectAlertWorker.enqueue(this@MainActivity)
            com.premraj.safeshake.sharing.WhatsAppAlertWorker.enqueue(this@MainActivity)
            com.premraj.safeshake.sharing.DirectRevocationWorker.enqueue(this@MainActivity)
        }
        enableEdgeToEdge()
        setContent {
            SafeShakeTheme {
                // Paint behind inset padding too, so system bars remain readable in dark mode.
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SafeShakeApp()
                }
            }
        }
    }
}
