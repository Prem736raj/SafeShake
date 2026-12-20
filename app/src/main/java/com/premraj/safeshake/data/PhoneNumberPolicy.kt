package com.premraj.safeshake.data

/** Only ordinary phone numbers are accepted; no dial commands, extensions or letters. */
object PhoneNumberPolicy {
    fun normalize(value: String): String? {
        val input = value.trim()
        if (input.length !in 7..40 || input.any { it !in "0123456789+ -()." }) return null
        val compact = input.filterNot { it in " -()." }
        if (compact.count { it == '+' } > 1 || ('+' in compact && !compact.startsWith('+'))) return null
        val digits = compact.removePrefix("+")
        if (digits.length !in 7..15 || digits.any { it !in '0'..'9' } || digits.all { it == '0' }) return null
        if (compact.startsWith('+') && digits.startsWith('0')) return null
        return compact
    }
}
