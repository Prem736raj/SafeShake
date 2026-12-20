package com.premraj.safeshake.emergency

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.premraj.safeshake.data.TrustedContact
import com.premraj.safeshake.core.attemptSafetyAction
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import kotlin.coroutines.resume

class EmergencyAlertDispatcher(private val context: Context) {
    private data class Attempt(val outcome: SmsOutcome, val reason: String? = null)
    suspend fun sendSmsAlerts(
        contacts: List<TrustedContact>,
        message: String,
        onSubmitted: (Boolean) -> Unit = {},
    ): AlertDeliveryResult {
        fun blocked(problem: String?): AlertDeliveryResult {
            onSubmitted(false)
            return AlertDeliveryResult(problem = problem)
        }
        if (contacts.isEmpty()) return blocked("No trusted contacts saved. Add contacts before arming.")
        val validContacts = contacts.filter { it.phoneValid }
        if (validContacts.isEmpty()) return blocked("Saved contact numbers are invalid. Correct them before arming or use your phone dialer.")
        val readiness = SmsReadiness.read(context)
        val subscription = readiness.subscriptionId ?: return blocked(readiness.problem)
        @Suppress("DEPRECATION")
        val manager = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                context.getSystemService(SmsManager::class.java)?.createForSubscriptionId(subscription)
            } else SmsManager.getSmsManagerForSubscriptionId(subscription)
        } catch (_: RuntimeException) { null }
            ?: return blocked("SMS service unavailable. Check your default SIM and phone settings.")
        val submissions = SmsSubmissions(validContacts.size, onSubmitted)
        val outcomes = coroutineScope {
            validContacts.mapIndexed { index, contact -> async {
                try {
                    attemptSafetyAction {
                        sendOne(manager, contact.phone, message) { submissions.record(index, true) }
                    } ?: Attempt(SmsOutcome.FAILED, "SMS request could not complete.")
                } finally {
                    submissions.record(index, false)
                }
            } }.awaitAll()
        }
        return AlertDeliveryResult(
            sentCount = outcomes.count { it.outcome == SmsOutcome.SENT },
            failedCount = outcomes.count { it.outcome == SmsOutcome.FAILED } + contacts.size - validContacts.size,
            unknownCount = outcomes.count { it.outcome == SmsOutcome.UNKNOWN },
            failureReasons = outcomes.mapNotNull { it.reason }.distinct(),
        )
    }

    // Sent callbacks confirm submission by the phone, not receipt by the contact.
    private suspend fun sendOne(manager: SmsManager, phone: String, message: String, submitted: () -> Unit): Attempt {
        val parts = manager.divideMessage(message)
        val action = "${context.packageName}.SMS_SENT.${UUID.randomUUID()}"
        val pending = ArrayList<PendingIntent>()
        var receiver: BroadcastReceiver? = null
        return try {
            withTimeoutOrNull(20_000L) {
                suspendCancellableCoroutine { continuation ->
                    val received = mutableMapOf<Int, Int>()
                    receiver = object : BroadcastReceiver() {
                        override fun onReceive(context: Context, intent: Intent) {
                            val index = intent.getIntExtra("part", -1)
                            if (index !in parts.indices) return
                            received[index] = resultCode
                            if (received.size == parts.size && continuation.isActive) {
                                val failure = received.values.firstOrNull { it != Activity.RESULT_OK }
                                continuation.resume(if (failure == null) Attempt(SmsOutcome.SENT)
                                    else Attempt(SmsOutcome.FAILED, SmsFailure.description(failure)))
                            }
                        }
                    }
                    ContextCompat.registerReceiver(context, receiver, IntentFilter(action), ContextCompat.RECEIVER_NOT_EXPORTED)
                    parts.indices.forEach { index ->
                        pending += PendingIntent.getBroadcast(
                            context, index,
                            Intent(action).setPackage(context.packageName).putExtra("part", index),
                            PendingIntent.FLAG_ONE_SHOT or PendingIntent.FLAG_IMMUTABLE,
                        )
                    }
                    try {
                        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS) != PackageManager.PERMISSION_GRANTED) {
                            if (continuation.isActive) continuation.resume(Attempt(SmsOutcome.FAILED, "SMS permission or phone policy blocked the request."))
                        } else {
                            if (parts.size == 1) manager.sendTextMessage(phone, null, parts[0], pending[0], null)
                            else manager.sendMultipartTextMessage(phone, null, parts, pending, null)
                            submitted()
                        }
                    } catch (_: SecurityException) {
                        if (continuation.isActive) continuation.resume(Attempt(SmsOutcome.FAILED, "SMS permission or phone policy blocked the request."))
                    } catch (_: IllegalArgumentException) {
                        if (continuation.isActive) continuation.resume(Attempt(SmsOutcome.FAILED, "SMS permission or phone policy blocked the request."))
                    } catch (_: UnsupportedOperationException) {
                        if (continuation.isActive) continuation.resume(Attempt(SmsOutcome.FAILED, "Android reports that SMS is unavailable on this device."))
                    }
                }
            } ?: Attempt(SmsOutcome.UNKNOWN, "The phone did not confirm submission within 20 seconds. No automatic resend to avoid duplicates.")
        } finally {
            receiver?.let { runCatching { context.unregisterReceiver(it) } }
            pending.forEach { it.cancel() }
        }
    }
}
