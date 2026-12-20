package com.premraj.safeshake.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import com.premraj.safeshake.MainActivity
import com.premraj.safeshake.R
import com.premraj.safeshake.service.SafetyMonitoringService

class NotificationHelper(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun createChannels() {
        val safetyChannel = NotificationChannel(
            SAFETY_MODE_CHANNEL_ID,
            context.getString(R.string.safety_mode_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.safety_mode_channel_description)
            setShowBadge(false)
        }
        val emergencyChannel = NotificationChannel(
            EMERGENCY_CHANNEL_ID,
            context.getString(R.string.emergency_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = context.getString(R.string.emergency_channel_description)
            setShowBadge(true)
            lockscreenVisibility = Notification.VISIBILITY_PRIVATE
        }
        manager.createNotificationChannels(listOf(safetyChannel, emergencyChannel))
    }

    fun armedNotification(flashlightGestureEnabled: Boolean, locationReady: Boolean = false, microphoneReady: Boolean = false, sensingMessage: String = "", cameraReady: Boolean = false, receiving: Boolean = false): Notification {
        val contentIntent = PendingIntent.getActivity(
            context,
            10,
            Intent(context, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val disarmIntent = PendingIntent.getService(
            context,
            11,
            Intent(context, SafetyMonitoringService::class.java).apply {
                action = SafetyMonitoringService.ACTION_STOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val gestureText = if (flashlightGestureEnabled) {
            "2 shakes: flashlight • 5 shakes: SOS"
        } else {
            "5 shakes: SOS • Flashlight gesture is disabled"
        }

        val cameraText = if (cameraReady) " • Camera access ready" else ""
        return NotificationCompat.Builder(context, SAFETY_MODE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_safeshake)
            .setContentTitle(if (receiving) "Safety Mode armed" else "Checking motion sensor…")
            .setContentText("$gestureText • SOS location ${if (locationReady) "ready" else "off"} • Microphone ${if (microphoneReady) "ready for SOS" else "off"}$cameraText")
            .setStyle(NotificationCompat.BigTextStyle().bigText("$gestureText • SOS location ${if (locationReady) "ready" else "off"} • Microphone ${if (microphoneReady) "ready for SOS" else "off"}$cameraText. $sensingMessage"))
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Disarm", disarmIntent)
            .build()
    }

    fun flashlightNotification(receiving: Boolean, sensingMessage: String): Notification {
        val stop = PendingIntent.getService(
            context, 12,
            Intent(context, SafetyMonitoringService::class.java)
                .setAction(SafetyMonitoringService.ACTION_STOP)
                .putExtra(SafetyMonitoringService.EXTRA_STOP_LIGHT_ONLY, true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = "Shake twice to toggle the light. SOS is off."
        return NotificationCompat.Builder(context, SAFETY_MODE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_safeshake)
            .setContentTitle(if (receiving) "Flashlight only" else "Flashlight only • Checking sensor…")
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$text $sensingMessage"))
            .setContentIntent(openAppPendingIntent(13))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, "Stop flashlight", stop)
            .build()
    }

    fun monitoringStoppedNotification(message: String, lightOnly: Boolean = false): Notification = NotificationCompat.Builder(context, SAFETY_MODE_CHANNEL_ID)
        .setSmallIcon(R.drawable.ic_safeshake)
        .setContentTitle(if (lightOnly) "Flashlight shortcut stopped" else "Safety Mode stopped")
        .setContentText(message)
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setContentIntent(openAppPendingIntent(30))
        .setAutoCancel(true)
        .build()

    fun sosCountdownNotification(secondsRemaining: Int): Notification {
        val cancelIntent = PendingIntent.getService(
            context,
            21,
            Intent(context, SafetyMonitoringService::class.java).apply {
                action = SafetyMonitoringService.ACTION_CANCEL_SOS
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(context, EMERGENCY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_safeshake)
            .setContentTitle("SOS starts in $secondsRemaining seconds")
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setContentText("Cancel now if this was triggered accidentally.")
            .setContentIntent(openAppPendingIntent(20))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, "Cancel SOS", cancelIntent)
            .build()
    }

    fun sosActiveNotification(summary: String = "Preparing emergency alert…", primaryPhone: String? = null): Notification {
        val stopIntent = PendingIntent.getService(
            context,
            23,
            Intent(context, SafetyMonitoringService::class.java).apply {
                action = SafetyMonitoringService.ACTION_END_SOS
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val builder = NotificationCompat.Builder(context, EMERGENCY_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_safeshake)
            .setContentTitle("SOS active")
            .setSilent(true)
            .setContentText(summary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(summary))
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppPendingIntent(22))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
            .addAction(0, "I'm safe", stopIntent)
        if (!primaryPhone.isNullOrBlank()) {
            val callIntent = PendingIntent.getActivity(context, 24,
                Intent(if (PermissionCoordinator.callGranted(context)) Intent.ACTION_CALL else Intent.ACTION_DIAL, Uri.fromParts("tel", primaryPhone, null)),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            builder.addAction(0, "Call primary contact", callIntent)
        }
        return builder.build()
    }

    private fun openAppPendingIntent(requestCode: Int): PendingIntent = PendingIntent.getActivity(
        context,
        requestCode,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    companion object {
        const val SAFETY_MODE_NOTIFICATION_ID = 1101
        const val SOS_NOTIFICATION_ID = 1102
        const val SAFETY_MODE_CHANNEL_ID = "safety_mode"
        const val EMERGENCY_CHANNEL_ID = "emergency_alerts"
    }
}
