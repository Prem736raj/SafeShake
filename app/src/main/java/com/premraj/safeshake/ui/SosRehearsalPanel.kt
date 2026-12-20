package com.premraj.safeshake.ui

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.premraj.safeshake.feature.test.RehearsalPhase
import com.premraj.safeshake.feature.test.SosRehearsal
import kotlinx.coroutines.delay

@Composable
internal fun SosRehearsalPanel(enabled: Boolean, gestureTriggers: Int) {
    var phase by rememberSaveable { mutableStateOf(RehearsalPhase.IDLE) }
    var seconds by rememberSaveable { mutableIntStateOf(SosRehearsal.COUNTDOWN_SECONDS) }
    val owner = LocalLifecycleOwner.current
    fun begin() { if (enabled) { seconds = SosRehearsal.COUNTDOWN_SECONDS; phase = RehearsalPhase.COUNTDOWN } }
    LaunchedEffect(gestureTriggers) { if (gestureTriggers > 0) begin() }
    LaunchedEffect(enabled) { if (!enabled) phase = RehearsalPhase.IDLE }
    LaunchedEffect(phase) {
        if (phase == RehearsalPhase.COUNTDOWN) while (phase == RehearsalPhase.COUNTDOWN) {
            delay(1000)
            if (phase != RehearsalPhase.COUNTDOWN) return@LaunchedEffect
            phase = SosRehearsal.afterTick(seconds)
            seconds = (seconds - 1).coerceAtLeast(0)
        }
    }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_STOP && phase == RehearsalPhase.COUNTDOWN) phase = RehearsalPhase.CANCELLED }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { SafeIcon(SafeSymbol.TEST); Text("SOS rehearsal", style = MaterialTheme.typography.titleLarge) }
            Text("Practice only. No calls, messages or recording.")
            when (phase) {
                RehearsalPhase.COUNTDOWN -> {
                    Text("Simulated SOS starts in $seconds seconds", style = MaterialTheme.typography.titleMedium)
                    Text("Practice countdown • no alert sent")
                    Button(onClick = { phase = SosRehearsal.afterCancel(phase) }) { Text("Cancel rehearsal") }
                }
                RehearsalPhase.ACTIVE -> {
                    Text("Simulated SOS active", style = MaterialTheme.typography.titleMedium)
                    Text("Practice active • no alert sent")
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) { SafeIcon(SafeSymbol.PHONE); SafeIcon(SafeSymbol.MESSAGE); SafeIcon(SafeSymbol.LOCATION); SafeIcon(SafeSymbol.QUIET) }
                    Button(onClick = { phase = SosRehearsal.afterSafe(phase) }) { Text("I'm safe — finish rehearsal") }
                }
                RehearsalPhase.CANCELLED -> Text("Rehearsal cancelled. No emergency action was performed.")
                RehearsalPhase.SAFE -> Text("Practice complete. No real check-in sent.")
                RehearsalPhase.IDLE -> Text("Tap below or try five shakes in Gesture test.")
            }
            if (phase != RehearsalPhase.COUNTDOWN && phase != RehearsalPhase.ACTIVE) Button(enabled = enabled, onClick = ::begin) { Text("Start safe SOS rehearsal") }
        }
    }
}
