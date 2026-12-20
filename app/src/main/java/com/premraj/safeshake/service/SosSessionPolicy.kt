package com.premraj.safeshake.service

import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.emergency.SosState
import com.premraj.safeshake.emergency.AlertDeliveryResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

internal object SosSessionPolicy {
    fun keepForegroundAfterSensorLoss(state: SosState) =
        state == SosState.COUNTDOWN || state == SosState.ACTIVE

    // Match both identity and destination. Re-adding the same number does not opt it
    // into an existing SOS, and reordering the list cannot change that SOS's primary.
    fun remaining(original: List<TrustedContact>, current: List<TrustedContact>): List<TrustedContact> =
        original.filter { saved ->
            saved.phoneValid && current.any { it.id == saved.id && it.phone == saved.phone }
        }

    /** Gate the single follow-up on submission to the phone, independently of
     * delayed carrier callbacks. Both children are cancelled when SOS ends. */
    suspend fun sendInOrder(
        initial: suspend ((Boolean) -> Unit) -> AlertDeliveryResult,
        followUp: suspend () -> AlertDeliveryResult?,
    ): Pair<AlertDeliveryResult, AlertDeliveryResult?> = coroutineScope {
        val submitted = CompletableDeferred<Boolean>()
        val first = async { initial { submitted.complete(it) } }
        first.invokeOnCompletion { submitted.complete(false) }
        val update = if (submitted.await()) followUp() else null
        first.await() to update
    }
}
