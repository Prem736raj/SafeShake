package com.premraj.safeshake.emergency

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import com.premraj.safeshake.core.PermissionCoordinator

/** One decision for Home, the confirmed setup test and every actual submission. */
internal data class SmsReadiness(val subscriptionId: Int?, val problem: String?) {
    companion object {
        fun evaluate(granted: Boolean, messaging: Boolean, legacySms: Boolean, subscription: Int): SmsReadiness =
            when {
                !granted -> SmsReadiness(null, "Allow SMS in Safety setup")
                !messaging && !legacySms -> SmsReadiness(null, "This phone does not report SMS support")
                subscription < 0 || subscription == SubscriptionManager.DEFAULT_SUBSCRIPTION_ID ->
                    SmsReadiness(null, "Choose a default SMS SIM in phone settings")
                else -> SmsReadiness(subscription, null)
            }

        @Suppress("DEPRECATION")
        fun read(context: Context): SmsReadiness {
            val granted = PermissionCoordinator.smsGranted(context)
            val pm = context.packageManager
            val messaging = Build.VERSION.SDK_INT >= 33 &&
                pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY_MESSAGING)
            // Android 8–12 and some Android 13 devices (including Redmi Note 11)
            // expose SMS via the legacy telephony capability only.
            val legacySms = !messaging && pm.hasSystemFeature(PackageManager.FEATURE_TELEPHONY) &&
                runCatching { context.getSystemService(TelephonyManager::class.java)?.isSmsCapable == true }
                    .getOrDefault(false)
            val subscription = runCatching { SubscriptionManager.getDefaultSmsSubscriptionId() }
                .getOrDefault(SubscriptionManager.INVALID_SUBSCRIPTION_ID)
            return evaluate(granted, messaging, legacySms, subscription)
        }
    }
}
