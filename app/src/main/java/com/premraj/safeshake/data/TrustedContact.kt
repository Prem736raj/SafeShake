package com.premraj.safeshake.data

data class TrustedContact(
    val id: String,
    val name: String,
    val phone: String,
    val whatsappOptIn: Boolean = false,
) {
    val whatsappEligible: Boolean get() = whatsappOptIn && phone.startsWith('+') && phoneValid
    val phoneValid: Boolean get() = PhoneNumberPolicy.normalize(phone) != null
}
