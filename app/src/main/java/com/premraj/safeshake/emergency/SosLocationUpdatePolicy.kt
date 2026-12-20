package com.premraj.safeshake.emergency

import com.premraj.safeshake.core.EmergencyLocation

object SosLocationUpdatePolicy {
    /** Never replace the first SMS pin with a weaker or older provider result.
     * This also applies when a new live link warrants a second message by itself. */
    fun best(initial: EmergencyLocation?, next: EmergencyLocation?): EmergencyLocation? = when {
        next == null -> initial
        initial == null -> next
        next.timestampEpochMs < initial.timestampEpochMs -> initial
        next.accuracyMeters > initial.accuracyMeters -> initial
        next.timestampEpochMs > initial.timestampEpochMs || next.accuracyMeters < initial.accuracyMeters -> next
        else -> initial
    }

    fun useful(initial: EmergencyLocation?, next: EmergencyLocation?, initialLink: String?, nextLink: String?): Boolean {
        if (initialLink.isNullOrBlank() && !nextLink.isNullOrBlank()) return true
        return best(initial, next) != initial
    }
}
