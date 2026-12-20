package com.premraj.safeshake.emergency

/** Stable Android SMS result codes. No automatic retry: an unconfirmed SMS may already be sent. */
object SmsFailure {
    fun description(code: Int): String = when (code) {
        2, 9 -> "Phone radio is off. Check airplane mode before arming."
        4, 17 -> "No SMS network service. Check signal and carrier service."
        5 -> "Android's SMS sending limit was reached."
        6 -> "The SIM's fixed-dialling rules blocked this number."
        7, 8 -> "Android blocked this premium or short-code destination."
        10 -> "The network rejected the SMS. Check your carrier plan and balance."
        19 -> "The SIM's SMS service-centre address is invalid. Contact your carrier."
        32 -> "No default SMS route. Select the default SMS SIM and messaging app before arming."
        else -> "SMS rejected (code $code). Check carrier balance, SMS permission and phone restrictions."
    }
}
