package com.premraj.safeshake.ui

import com.premraj.safeshake.data.AppSettings
import com.premraj.safeshake.data.TrustedContact
import org.junit.Assert.*
import org.junit.Test

class WhatsAppReadinessTest {
    private val settings = AppSettings(whatsappEnabled = true, liveTrackingEnabled = true, trackingEndpoint = "https://example.org")

    @Test fun onlyConsentingValidInternationalContactsCanCount() {
        val contact = TrustedContact("id", "Example", "+12025550101", true)
        assertTrue(contact.whatsappEligible)
        assertFalse(contact.copy(whatsappOptIn = false).whatsappEligible)
        assertFalse(contact.copy(phone = "2025550101").whatsappEligible)
        assertFalse(contact.copy(phone = "+11").whatsappEligible)
    }

    @Test fun missingPrerequisitesCannotShowConfigured() {
        assertEquals("No opt-ins", whatsappSetupStatus(settings, 0, true))
        assertEquals("Check GPS", whatsappSetupStatus(settings, 1, false))
        assertEquals("Check server", whatsappSetupStatus(settings.copy(trackingEndpoint = ""), 1, true))
        assertEquals("Check server", whatsappSetupStatus(settings.copy(liveTrackingEnabled = false), 1, true))
        assertEquals("Setup needed", whatsappSetupStatus(settings.copy(whatsappEnabled = false), 1, true))
        assertEquals("Configured · 1", whatsappSetupStatus(settings, 1, true))
    }
}
