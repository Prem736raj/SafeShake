package com.premraj.safeshake.sharing

import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.tracking.TrackingSession
import org.junit.Assert.*
import org.junit.Test

class WhatsAppDeliveryPolicyTest {
    private val settings = AppSettings(whatsappEnabled = true, whatsappTransport = "linked_device",
        liveTrackingEnabled = true, sosLocationEnabled = true, photoEnabled = true, photoBackupEnabled = true, trackingEndpoint = "https://sos.example")
    private val session = TrackingSession(settings.trackingEndpoint, "reader", "writer", 2000,
        whatsappRequested = true, whatsappRecipients = listOf("+15555550123"), whatsappTransport = "linked_device")

    @Test fun linkedAccountDeliveryRequiresNoBusinessConsentOrMobileUiStep() {
        assertTrue(WhatsAppDeliveryPolicy.initialAllowed(session, settings, 1000))
        val photo = PhotoTransfer("00000000-0000-4000-8000-000000000001", 1, session, uploaded = true,
            whatsappRequested = true, whatsappTransport = "linked_device")
        assertTrue(PhotoTransferPolicy.whatsappAllowed(photo, settings))
    }
    @Test fun transportChangesCannotReuseAnOlderConsentOrQueuedPhoto() {
        assertFalse(WhatsAppDeliveryPolicy.initialAllowed(session, settings.copy(whatsappTransport = "cloud_api"), 1000))
        val photo = PhotoTransfer("00000000-0000-4000-8000-000000000001", 1, session, uploaded = true, whatsappRequested = true)
        assertFalse(PhotoTransferPolicy.whatsappAllowed(photo, settings))
    }
    @Test fun stoppedExpiredDisabledAndAlreadyAttemptedInitialAlertsCannotResume() {
        assertFalse(WhatsAppDeliveryPolicy.initialAllowed(session, settings, 1000, ownedByActiveSos = false))
        assertFalse(WhatsAppDeliveryPolicy.initialAllowed(session, settings, 1000, stopping = true))
        listOf(session.copy(state = "safe"), session.copy(state = "stopped"), session.copy(expiresAt = 1000),
            session.copy(whatsappRequested = false), session.copy(whatsappAttempted = true))
            .forEach { assertFalse(WhatsAppDeliveryPolicy.initialAllowed(it, settings, 1000)) }
        listOf(settings.copy(whatsappEnabled = false), settings.copy(liveTrackingEnabled = false),
            settings.copy(sosLocationEnabled = false), settings.copy(trackingEndpoint = "https://other.example"))
            .forEach { assertFalse(WhatsAppDeliveryPolicy.initialAllowed(session, it, 1000)) }
    }
}
