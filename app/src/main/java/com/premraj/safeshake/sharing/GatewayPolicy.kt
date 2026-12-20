package com.premraj.safeshake.sharing

object GatewayPolicy {
    fun validKey(value: String): Boolean = value.matches(Regex("[A-Za-z0-9_-]{32,256}"))
}
