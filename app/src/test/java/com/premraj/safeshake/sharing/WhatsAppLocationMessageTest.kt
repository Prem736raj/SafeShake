package com.premraj.safeshake.sharing

import com.premraj.safeshake.core.EmergencyLocation
import org.junit.Assert.*
import org.junit.Test

class WhatsAppLocationMessageTest {
    @Test fun ordinaryLocationSharingDoesNotInventAnEmergencyOrIncludeOldSosLinks() {
        val fix = EmergencyLocation(12.3, 45.6, 7f, 0, true)
        val text = WhatsAppSharePolicy.locationMessage(fix, liveLink = "https://alerts.example/track#old")
        assertTrue(text.contains("Last known"))
        assertTrue(text.contains(fix.mapsLink()))
        assertFalse(text.contains("SOS"))
        assertFalse(text.contains("EMERGENCY"))
        assertFalse(text.contains("Automated"))
        assertFalse(text.contains("track#old"))
    }

    @Test fun realSosSharingLabelsMissingGpsAndCarriesOnlyItsProvidedLiveLink() {
        val text = WhatsAppSharePolicy.locationMessage(null, true, "https://alerts.example/track#current")
        assertTrue(text.contains("SOS"))
        assertTrue(text.contains("unavailable"))
        assertTrue(text.contains("track#current"))
        assertFalse(text.contains("maps.google.com"))
    }
}
