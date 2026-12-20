package com.premraj.safeshake.sharing

import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.tracking.TrackingSession
import org.junit.Assert.*
import org.junit.Test

class PhotoTransferPolicyTest {
    private val endpoint = "https://alerts.example"
    private val row = PhotoTransfer("00000000-0000-4000-8000-000000000001", 1,
        TrackingSession(endpoint, "reader", "writer", Long.MAX_VALUE),
        uploaded = true, whatsappRequested = true, recipients = listOf("+919876543210"))
    private val enabled = AppSettings(photoEnabled = true, photoBackupEnabled = true,
        liveTrackingEnabled = true, sosLocationEnabled = true, whatsappEnabled = true, trackingEndpoint = endpoint)

    @Test fun uploadedPhotosStillRequireEveryCurrentSharingConsent() {
        assertTrue(PhotoTransferPolicy.whatsappAllowed(row, enabled))
        listOf(enabled.copy(photoEnabled = false), enabled.copy(photoBackupEnabled = false),
            enabled.copy(liveTrackingEnabled = false), enabled.copy(sosLocationEnabled = false),
            enabled.copy(whatsappEnabled = false), enabled.copy(trackingEndpoint = "https://other.example"))
            .forEach { assertFalse(PhotoTransferPolicy.whatsappAllowed(row, it)) }
    }

    @Test fun deletedUnuploadedAndAlreadyAttemptedPhotosCannotBeForwarded() {
        listOf(row.copy(deleting = true), row.copy(uploaded = false),
            row.copy(whatsappRequested = false), row.copy(whatsappAttempted = true), row.copy(uploadStopped = true))
            .forEach { assertFalse(PhotoTransferPolicy.whatsappAllowed(it, enabled)) }
    }

    @Test fun photoBackupDoesNotRequireWhatsappOptIn() {
        assertTrue(PhotoTransferPolicy.backupAllowed(row.copy(whatsappRequested = false), enabled.copy(whatsappEnabled = false)))
    }
}
