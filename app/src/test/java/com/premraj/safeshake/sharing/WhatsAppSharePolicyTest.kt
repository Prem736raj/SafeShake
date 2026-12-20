package com.premraj.safeshake.sharing

import com.premraj.safeshake.photo.EmergencyPhoto
import org.junit.Assert.*
import org.junit.Test
import java.net.URI
import java.net.URLDecoder

class WhatsAppSharePolicyTest {
    @Test fun formattedInternationalNumbersKeepTheirCountryCode() {
        assertEquals("12025550100", WhatsAppSharePolicy.recipientDigits("+1 (202) 555-0100"))
        assertEquals("919876543210", WhatsAppSharePolicy.recipientDigits(" +91 98765 43210 "))
    }

    @Test fun localNumbersDialCommandsAndInjectedUrlsCannotChooseAChat() {
        listOf("", "2025550100", "02025550100", "+02025550100", "++12025550100",
            "+12025550100#", "*21*12025550100#", "+12025550100 ext 2",
            "+12025550100?text=other", "+12025550100/path", "+１２３４５６７８９０")
            .forEach { phone ->
                assertNull(phone, WhatsAppSharePolicy.recipientDigits(phone))
                assertNull(phone, WhatsAppSharePolicy.chatUrl(phone, "Synthetic test"))
            }
    }

    @Test fun emptyPrefillOpensOnlyTheChosenChat() {
        val url = URI(requireNotNull(WhatsAppSharePolicy.chatUrl("+12025550100")))
        assertEquals("https", url.scheme)
        assertEquals("wa.me", url.host)
        assertEquals("/12025550100", url.path)
        assertNull(url.query)
        assertNull(url.fragment)
        assertEquals(url.toString(), WhatsAppSharePolicy.chatUrl("+12025550100", "   "))
    }

    @Test fun encodedTextCannotReplaceTheDestinationOrAddQueryParameters() {
        val message = "Synthetic location: https://maps.google.com/?q=12.3,45.6&z=18\nA+B #safe? नाम"
        val url = URI(requireNotNull(WhatsAppSharePolicy.chatUrl("+1 (202) 555-0100", message)))
        assertEquals("https", url.scheme)
        assertEquals("wa.me", url.host)
        assertEquals("/12025550100", url.path)
        assertNull(url.rawUserInfo)
        assertNull(url.rawFragment)
        assertTrue(url.rawQuery.startsWith("text="))
        assertEquals("Only one encoded text parameter is allowed", 1, url.rawQuery.split('&').size)
        assertEquals(message, URLDecoder.decode(url.rawQuery.removePrefix("text="), "UTF-8"))
    }

    @Test fun largePrefillsAreBoundedWithoutChangingTheRecipient() {
        val url = URI(requireNotNull(WhatsAppSharePolicy.chatUrl("+12025550100", "x".repeat(5000))))
        assertEquals("/12025550100", url.path)
        assertEquals(4096, URLDecoder.decode(url.rawQuery.removePrefix("text="), "UTF-8").length)
    }

    @Test fun photoCaptionUsesThatPhotosRealMetadataAndCaptureTime() {
        val metadata = "12.345678 N, 45.678901 E\nAccuracy ±4.7 m\nSynthetic supplied address"
        val photo = EmergencyPhoto("00000000-0000-4000-8000-000000000001", 1_700_000_000_000L, 128, metadata)
        val caption = WhatsAppSharePolicy.photoCaption(photo)
        assertTrue(caption.contains("2023-11-14T22:13:20Z"))
        assertTrue(caption.contains(metadata))
        assertTrue(caption.length <= 1000)
        assertFalse(caption.contains("Delivery confirmed"))
    }

    @Test fun longPhotoCaptionsAreBoundedAndDoNotInventAMissingFix() {
        val photo = EmergencyPhoto("00000000-0000-4000-8000-000000000002", 0, 128,
            "GPS unavailable at capture\n" + "Synthetic metadata ".repeat(100))
        val caption = WhatsAppSharePolicy.photoCaption(photo)
        assertTrue(caption.contains("GPS unavailable at capture"))
        assertTrue(caption.length <= 1000)
        assertFalse(caption.contains("maps.google.com"))
        assertFalse(caption.contains("0.0, 0.0"))
    }
}
