package com.premraj.safeshake.core

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.telecom.TelecomManager
import com.premraj.safeshake.data.PhoneNumberPolicy

data class CallOutcome(val requested: Boolean, val message: String)

/** Uses the system Telecom API, so no app activity or permission dialog is needed during SOS. */
class EmergencyCallController(private val context: Context) {
    @SuppressLint("MissingPermission")
    fun call(phone: String): CallOutcome {
        val number = PhoneNumberPolicy.normalize(phone)
            ?: return CallOutcome(false, "Call unavailable: check the contact's phone number.")
        if (!PermissionCoordinator.callGranted(context)) {
            return CallOutcome(false, "Call unavailable: allow Phone in Setup before arming.")
        }
        if (!context.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)) {
            return CallOutcome(false, "Calling is unavailable on this device.")
        }
        val telecom = context.getSystemService(TelecomManager::class.java)
            ?: return CallOutcome(false, "The phone calling service is unavailable.")
        return try {
            // Do not enable speakerphone in a discreet emergency. The default calling SIM is
            // chosen by the phone; a missing default or OEM lock-screen rule may require input.
            telecom.placeCall(Uri.fromParts("tel", number, null), Bundle().apply {
                putBoolean(TelecomManager.EXTRA_START_CALL_WITH_SPEAKERPHONE, false)
            })
            CallOutcome(true, "Call requested. Connection is not confirmed.")
        } catch (_: SecurityException) {
            CallOutcome(false, "The phone blocked calling. Check Phone permission and the default calling SIM.")
        } catch (_: RuntimeException) {
            CallOutcome(false, "Call could not be requested. Check your SIM, signal and phone settings.")
        }
    }
}
