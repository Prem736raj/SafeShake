package com.premraj.safeshake.ui

import android.graphics.Bitmap
import android.content.Intent
import androidx.core.net.toUri
import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import com.premraj.safeshake.photo.EmergencyPhoto
import com.premraj.safeshake.photo.PhotoVault
import com.premraj.safeshake.sharing.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

@Composable
internal fun EvidenceLibraryScreen() {
    var photos by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            FilterChip(photos, { photos = true }, label = { Text("GPS photos") })
            FilterChip(!photos, { photos = false }, label = { Text("Audio") })
        }
        Box(Modifier.weight(1f)) { if (photos) PhotosScreen() else RecordingsScreen() }
    }
}

@Composable
private fun PhotosScreen() {
    val context = LocalContext.current
    val scope = rememberSafeScope()
    val owner = LocalLifecycleOwner.current
    var items by remember { mutableStateOf<List<EmergencyPhoto>>(emptyList()) }
    var transfers by remember { mutableStateOf<List<PhotoTransfer>>(emptyList()) }
    var revision by remember { mutableIntStateOf(0) }
    var feedback by remember { mutableStateOf("") }
    var selected by remember { mutableStateOf<Bitmap?>(null) }
    var deleting by remember { mutableStateOf<EmergencyPhoto?>(null) }
    var sharingPhoto by remember { mutableStateOf<EmergencyPhoto?>(null) }
    val pickWhatsApp = rememberWhatsAppAppPicker(onError = { feedback = it }) { target ->
        val photo = sharingPhoto
        if (photo != null) scope.launch {
            val intent = withContext(Dispatchers.IO) { WhatsAppAppSharing.photo(context, photo.id, WhatsAppSharePolicy.photoCaption(photo), target) }
            if (!owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return@launch
            feedback = if (openExternal(context, intent)) "Choose a contact and tap Send in ${target.label}. Delivery is not confirmed."
                else "${target.label} could not open."
        }
    }
    val resume = refreshOnResume()
    val transferMessage by PhotoTransferRuntime.message.collectAsStateWithLifecycle()
    val whatsappMessage by WhatsAppRuntime.message.collectAsStateWithLifecycle()
    LaunchedEffect(resume, revision, transferMessage) {
        try {
            val result = withContext(Dispatchers.IO) { PhotoVault(context).list() to PhotoTransferStore(context).list() }
            items = result.first; transfers = result.second
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { feedback = "Photo library unavailable. Check phone storage." }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("GPS photos", style = MaterialTheme.typography.headlineMedium)
        Text("Encrypted on this phone • 7-day cleanup", style = MaterialTheme.typography.bodySmall)
        if (transferMessage.isNotBlank()) Text(transferMessage, style = MaterialTheme.typography.bodySmall)
        if (whatsappMessage.isNotBlank()) Text(whatsappMessage, style = MaterialTheme.typography.bodySmall)
        if (feedback.isNotBlank()) Text(feedback, style = MaterialTheme.typography.bodySmall)
        if (items.isEmpty()) Text("No GPS photos yet. Enable the camera in Safety setup before arming.")
        OutlinedButton(onClick = {
            scope.launch {
                val pending = withContext(Dispatchers.IO) { PhotoTransferStore(context).list() }
                pending.forEach { PhotoTransferWorker.enqueue(context, it.id) }
                feedback = "Queued authorized photo transfers and deletions. No new photo is taken."
            }
        }) { IconLabel(SafeSymbol.REFRESH, "Retry transfers") }
        items.forEach { photo ->
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(Instant.ofEpochMilli(photo.createdAt).toString(), style = MaterialTheme.typography.titleSmall)
                    Text(photo.locationSummary, style = MaterialTheme.typography.bodySmall)
                    val row = transfers.firstOrNull { it.id == photo.id }
                    Text(when { row?.deleting == true -> "Remote deletion pending"; row?.uploaded == true -> "Photo uploaded; original SOS expiry applies"; row?.uploadStopped == true -> "Upload unavailable; local photo kept"; row != null -> "Upload pending"; else -> "Local copy • no current remote transfer" }, style = MaterialTheme.typography.labelSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(onClick = { scope.launch {
                            selected = withContext(Dispatchers.IO) { val bytes = PhotoVault(context).read(photo.id); BitmapFactory.decodeByteArray(bytes, 0, bytes.size) }
                        } }) { IconLabel(SafeSymbol.PLAY, "View") }
                        TextButton(onClick = { scope.launch {
                            val intent = withContext(Dispatchers.IO) { PhotoSharing.intent(context, photo.id) }
                            if (!openExternal(context, intent)) feedback = "No image-sharing app is available."
                        } }) { IconLabel(SafeSymbol.SHARE, "Share") }
                        IconButton(onClick = { deleting = photo }) { SafeIcon(SafeSymbol.DELETE, "Delete GPS photo") }
                    }
                    photo.mapUrl()?.let { url ->
                        TextButton(onClick = {
                            if (!openExternal(context, Intent(Intent.ACTION_VIEW, url.toUri()))) feedback = "No maps app or browser is available."
                        }) { IconLabel(SafeSymbol.LOCATION, "View on map") }
                    }
                    TextButton(onClick = { sharingPhoto = photo; pickWhatsApp() }) { IconLabel(SafeSymbol.MESSAGE, "Share in WhatsApp") }
                }
            }
        }
        ExpandableSection("Photo privacy & sharing", SafeSymbol.LOCK) {
            Text("Local photo cleanup runs in the app or scheduled work. Optional uploads and WhatsApp sending need separate setup. A shared link expires within two hours, including after I'm safe. Recipients' downloaded or WhatsApp copies cannot be recalled. Manual sharing creates a private temporary JPEG copy, cleared when cleanup runs after one hour.", style = MaterialTheme.typography.bodySmall)
        }
    }
    selected?.let { bitmap -> AlertDialog(onDismissRequest = { selected = null }, title = { Text("GPS photo") },
        text = { Image(bitmap.asImageBitmap(), "GPS-stamped SOS photo", Modifier.fillMaxWidth()) },
        confirmButton = { TextButton(onClick = { selected = null }) { Text("Close") } }) }
    deleting?.let { photo -> AlertDialog(onDismissRequest = { deleting = null }, title = { Text("Delete GPS photo?") },
        text = { Text("Deletes the local photo and queues removal of an uploaded copy. Offline removal may be delayed. Received WhatsApp or downloaded copies cannot be recalled.") },
        confirmButton = { TextButton(onClick = {
            deleting = null
            scope.launch {
                withContext(Dispatchers.IO) {
                    PhotoTransferStore(context).requestDelete(photo.id)
                    PhotoVault(context).delete(photo.id)
                    PhotoSharing.remove(context, photo.id)
                }
                PhotoTransferWorker.enqueue(context, photo.id); revision++
            }
        }) { Text("Delete") } }, dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } }) }
}
