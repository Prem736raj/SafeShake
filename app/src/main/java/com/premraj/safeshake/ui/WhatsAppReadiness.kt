package com.premraj.safeshake.ui

import com.premraj.safeshake.data.AppSettings

/** A saved configuration does not prove that the remote sender can deliver. */
internal fun whatsappSetupStatus(settings: AppSettings, count: Int, locationReady: Boolean): String = when {
    !settings.whatsappEnabled -> "Setup needed"
    count == 0 -> "No opt-ins"
    !settings.liveTrackingEnabled || settings.trackingEndpoint.isBlank() -> "Check server"
    !locationReady -> "Check GPS"
    else -> "Configured · $count"
}
