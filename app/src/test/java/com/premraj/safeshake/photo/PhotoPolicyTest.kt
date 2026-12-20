package com.premraj.safeshake.photo

import com.premraj.safeshake.core.EmergencyLocation
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class PhotoPolicyTest {
    private val capturedAt = Instant.parse("2026-11-29T08:17:41Z").toEpochMilli()
    private val fix = EmergencyLocation(-25.608333, -91.890879, 4.7f, capturedAt - 2000, false)
    private fun text(location: EmergencyLocation? = fix, address: String? = null) =
        PhotoStampText.lines(location, address, capturedAt, ZoneId.of("Asia/Kolkata")).joinToString("\n")

    @Test fun mapUsesOnlyTheSavedPhotosCoordinates() {
        val original = EmergencyPhoto("id", capturedAt, 120, "No GPS")
        assertTrue(original.mapUrl() == null)
        val pin = original.copy(latitude = -25.608333, longitude = 91.890879)
        assertTrue(pin.mapUrl() == "https://maps.google.com/?q=-25.608333,91.890879")
        assertTrue(pin.copy(latitude = Double.NaN).mapUrl() == null)
        assertTrue(pin.copy(longitude = 181.0).mapUrl() == null)
    }

    @Test fun actualCoordinatesUseTheCorrectHemisphereAndLocalUtcOffset() {
        val result = text()
        assertTrue(result.contains("29 Nov 2026 · 13:47:41 UTC+05:30"))
        assertTrue(result.contains("25.608333° S, 91.890879° W"))
        assertTrue(result.contains("2 s old"))
        assertTrue(result.contains("Accuracy ±4.7 m"))
        assertFalse(result.contains("Altitude"))
        assertFalse(result.contains("Plus code"))
    }

    @Test fun staleAndFallbackFixesAreExplicitlyLabelled() {
        val stale = text(fix.copy(timestampEpochMs = capturedAt - 125_000))
        assertTrue(stale.contains("Last known GPS · 2 min old"))
        assertTrue(text(fix.copy(fromFallback = true)).contains("Last known GPS"))
        assertFalse(stale.contains("live", ignoreCase = true))
    }

    @Test fun missingOrInvalidGpsNeverInventsCoordinatesOrAnAddress() {
        val missing = text(null, "Unrelated address")
        assertTrue(missing.contains("GPS unavailable at capture"))
        assertFalse(missing.contains("Unrelated address"))
        assertFalse(missing.contains("Accuracy"))
        assertTrue(text(fix.copy(latitude = Double.NaN)).contains("GPS unavailable"))
        assertTrue(text(fix.copy(longitude = 181.0)).contains("GPS unavailable"))
    }

    @Test fun futureOrMissingFixTimeIsNotPresentedAsFresh() {
        assertTrue(text(fix.copy(timestampEpochMs = capturedAt + 1000)).contains("fix time unavailable"))
        assertTrue(text(fix.copy(timestampEpochMs = 0)).contains("Last known GPS"))
        assertFalse(text(fix.copy(timestampEpochMs = capturedAt + 1000)).contains("0 s old"))
    }

    @Test fun onlySuppliedOptionalDetailsArePrintedAndControlsAreRemoved() {
        val result = text(fix.copy(altitudeMeters = 1381.4, bearingDegrees = 180f,
            addressLine = "Actual address", plusCode = "7MQHJ5VR+89"))
        assertTrue(result.contains("Actual address"))
        assertTrue(result.contains("Altitude 1381.4 m"))
        assertTrue(result.contains("Bearing 180°"))
        assertTrue(result.contains("Plus code 7MQHJ5VR+89"))
        val invalid = text(fix.copy(altitudeMeters = Double.NaN, bearingDegrees = Float.POSITIVE_INFINITY), "Line one\nLine two")
        assertTrue(invalid.contains("Line one Line two"))
        assertFalse(invalid.contains("Altitude"))
        assertFalse(invalid.contains("Bearing"))
    }

    @Test fun invalidAccuracyIsNotConvertedToAnInventedZero() {
        assertTrue(text(fix.copy(accuracyMeters = Float.NaN)).contains("Accuracy unavailable"))
        assertTrue(text(fix.copy(accuracyMeters = -1f)).contains("Accuracy unavailable"))
    }

    @Test fun photosExpireAtSevenDaysAndIdentifiersCannotEscapeTheVault() {
        assertTrue(PhotoPolicy.retained(1, PhotoPolicy.RETENTION_MS))
        assertFalse(PhotoPolicy.retained(0, PhotoPolicy.RETENTION_MS))
        assertTrue(PhotoPolicy.retained(2, 1))
        assertFalse(PhotoPolicy.retained(-1, 1))
        assertTrue(PhotoPolicy.validId(UUID.randomUUID().toString()))
        assertFalse(PhotoPolicy.validId("../private.jpg"))
        assertFalse(PhotoPolicy.validId("x/00000000-0000-0000-0000-000000000000"))
    }

    @Test fun movingTheClockBackwardDoesNotDestroyRecentPhotos() {
        assertTrue(PhotoPolicy.retained(capturedAt, capturedAt - 3_600_000))
        assertTrue(PhotoPolicy.retained(capturedAt, capturedAt + PhotoPolicy.RETENTION_MS - 1))
        assertFalse(PhotoPolicy.retained(capturedAt, capturedAt + PhotoPolicy.RETENTION_MS))
    }

    @Test fun retentionHonoursBothCountAndTotalSize() {
        assertTrue(PhotoPolicy.canRetain(19, PhotoPolicy.MAX_STORAGE_BYTES - 100, 100))
        assertFalse(PhotoPolicy.canRetain(20, 0, 100))
        assertFalse(PhotoPolicy.canRetain(0, PhotoPolicy.MAX_STORAGE_BYTES - 100, 101))
        assertFalse(PhotoPolicy.canRetain(0, Long.MAX_VALUE, 100))
        assertFalse(PhotoPolicy.canRetain(0, 0, Long.MAX_VALUE))
        assertFalse(PhotoPolicy.canRetain(-1, 0, 100))
    }

    @Test fun onlyBoundedJpegEnvelopesAreAccepted() {
        assertTrue(PhotoPolicy.isJpeg(byteArrayOf(-1, -40, -1, -39)))
        assertFalse(PhotoPolicy.isJpeg(byteArrayOf(-1, -40, 0, 0)))
        assertFalse(PhotoPolicy.isJpeg(ByteArray(PhotoPolicy.MAX_PHOTO_BYTES + 1)))
    }
}
