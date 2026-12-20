package com.premraj.safeshake.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import com.premraj.safeshake.sharing.WhatsAppAppSharing

/** A user-selected hand-off, never a background sender or an automatic second send. */
@Composable
internal fun rememberWhatsAppAppPicker(
    onError: (String) -> Unit,
    onPick: (WhatsAppAppSharing.Target) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val choose by rememberUpdatedState(onPick)
    val error by rememberUpdatedState(onError)
    var choices by remember { mutableStateOf<List<WhatsAppAppSharing.Target>>(emptyList()) }
    if (choices.isNotEmpty()) AlertDialog(onDismissRequest = { choices = emptyList() }, title = { Text("Choose WhatsApp app") },
        confirmButton = { Column {
            choices.forEach { target -> TextButton(onClick = { choices = emptyList(); choose(target) }) { Text(target.label) } }
        } }, dismissButton = { TextButton(onClick = { choices = emptyList() }) { Text("Cancel") } })
    return {
        val installed = WhatsAppAppSharing.availableTargets(context)
        when (installed.size) {
            0 -> error("WhatsApp and WhatsApp Business are not installed in this phone profile.")
            1 -> choose(installed.single())
            else -> choices = installed
        }
    }
}
