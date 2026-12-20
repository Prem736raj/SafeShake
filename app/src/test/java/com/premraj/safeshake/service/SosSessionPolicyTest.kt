package com.premraj.safeshake.service

import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.emergency.AlertDeliveryResult
import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test

class SosSessionPolicyTest {
    @Test fun gpsUpdateWaitsForSubmissionButDoesNotWaitForCarrierConfirmation() = runBlocking {
        val events = mutableListOf<String>()
        val sent = AlertDeliveryResult(sentCount = 1)
        val updateStarted = CompletableDeferred<Unit>()
        val outcomes = withTimeout(2_000L) {
            SosSessionPolicy.sendInOrder(
                initial = { submitted ->
                    yield()
                    events.add("submitted")
                    submitted(true)
                    updateStarted.await()
                    events.add("confirmed")
                    sent
                },
                followUp = {
                    events.add("update")
                    updateStarted.complete(Unit)
                    sent
                },
            )
        }
        assertEquals(listOf("submitted", "update", "confirmed"), events)
        assertEquals(sent to sent, outcomes)
    }

    @Test fun failedOrDisabledInitialSmsNeverTriggersAnUpdate() = runBlocking {
        for (explicit in listOf(true, false)) {
            val outcomes = withTimeout(2_000L) {
                SosSessionPolicy.sendInOrder(
                    initial = { submitted ->
                        if (explicit) submitted(false)
                        AlertDeliveryResult(problem = "Unavailable")
                    },
                    followUp = { fail("Submitted an update without an initial alert"); null },
                )
            }
            assertNull(outcomes.second)
        }
    }

    @Test fun sensorExpiryDisarmsIdleOnlyAndNeverEndsCountdownOrActiveSos() {
        assertFalse(SosSessionPolicy.keepForegroundAfterSensorLoss(SosState.IDLE))
        assertTrue(SosSessionPolicy.keepForegroundAfterSensorLoss(SosState.COUNTDOWN))
        assertTrue(SosSessionPolicy.keepForegroundAfterSensorLoss(SosState.ACTIVE))
    }

    @Test fun removedNewReaddedAndChangedRecipientsCannotReceiveUpdatesOrCheckIns() {
        val first = TrustedContact("a", "First", "+12025550111")
        val second = TrustedContact("b", "Second", "+12025550112")
        val added = TrustedContact("c", "New", "+12025550113")
        val original = listOf(first, second)
        assertEquals(original, SosSessionPolicy.remaining(original, listOf(second, first, added)))
        assertEquals(listOf(second), SosSessionPolicy.remaining(original, listOf(added, second)))
        assertTrue(SosSessionPolicy.remaining(original, listOf(first.copy(id = "d"), second.copy(phone = added.phone))).isEmpty())
        assertTrue(SosSessionPolicy.remaining(original, emptyList()).isEmpty())
        assertTrue(SosSessionPolicy.remaining(emptyList(), original).isEmpty())
    }
}
