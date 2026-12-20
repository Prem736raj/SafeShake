package com.premraj.safeshake.sharing

import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.tracking.TrackingSession
import org.junit.Assert.*
import org.junit.Test

class DirectDeliveryPolicyTest {
    private val settings = AppSettings(trackingEndpoint = "https://alerts.example", directAlertsEnabled = true,
        liveTrackingEnabled = true, sosLocationEnabled = true, photoEnabled = true, photoBackupEnabled = true)
    private val session = TrackingSession(settings.trackingEndpoint, "reader", "writer", 2000,
        directRequested = true, directRecipientIds = listOf("00000000-0000-4000-8000-000000000001"))

    @Test fun directDeliveryDoesNotNeedBusinessWhatsapp() {
        assertFalse(settings.whatsappEnabled)
        assertTrue(DirectDeliveryPolicy.initialAllowed(session, settings, 1000, session.reader, null))
        val photo = PhotoTransfer("00000000-0000-4000-8000-000000000002", 1, session, uploaded = true, directRequested = true)
        assertTrue(PhotoTransferPolicy.directAllowed(photo, settings))
        assertFalse(PhotoTransferPolicy.whatsappAllowed(photo, settings))
    }

    @Test fun storedActiveStateCannotOverrideStopOrLostServiceOwnership() {
        for (owner in listOf(null, "new-sos")) {
            assertFalse(DirectDeliveryPolicy.initialAllowed(session, settings, 1000, owner, null))
        }
        for (end in listOf("safe", "stopped")) {
            assertFalse(DirectDeliveryPolicy.initialAllowed(session, settings, 1000, session.reader, end))
        }
    }

    @Test fun initialRetriesRequireTheOriginalActiveUnexpiredSessionAndConsent() {
        listOf(session.copy(directRequested = false), session.copy(directAttempted = true),
            session.copy(state = "safe"), session.copy(state = "stopped"), session.copy(expiresAt = 1000))
            .forEach { assertFalse(DirectDeliveryPolicy.initialAllowed(it, settings, 1000, session.reader, null)) }
        listOf(settings.copy(directAlertsEnabled = false), settings.copy(liveTrackingEnabled = false),
            settings.copy(sosLocationEnabled = false), settings.copy(trackingEndpoint = "https://other.example"))
            .forEach { assertFalse(DirectDeliveryPolicy.initialAllowed(session, it, 1000, session.reader, null)) }
    }

    @Test fun oldOrDeletedPhotosCannotStartNewDirectNotifications() {
        val photo = PhotoTransfer("00000000-0000-4000-8000-000000000002", 1, session, uploaded = true, directRequested = true)
        listOf(photo.copy(directRequested = false), photo.copy(directAttempted = true), photo.copy(deleting = true),
            photo.copy(uploaded = false), photo.copy(uploadStopped = true))
            .forEach { assertFalse(PhotoTransferPolicy.directAllowed(it, settings)) }
        listOf(settings.copy(directAlertsEnabled = false), settings.copy(photoEnabled = false), settings.copy(photoBackupEnabled = false))
            .forEach { assertFalse(PhotoTransferPolicy.directAllowed(photo, it)) }
    }
}
