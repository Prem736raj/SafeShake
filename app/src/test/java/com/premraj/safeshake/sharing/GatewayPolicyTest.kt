package com.premraj.safeshake.sharing

import org.junit.Assert.*
import org.junit.Test

class GatewayPolicyTest {
    @Test fun acceptsOnlyTheServerKeyAlphabetAndBounds() {
        assertTrue(GatewayPolicy.validKey("Ab9_-".repeat(7)))
        assertTrue(GatewayPolicy.validKey("a".repeat(256)))
        listOf("", "a".repeat(31), "a".repeat(257), "a".repeat(31) + " ",
            "a".repeat(31) + "\n", "a".repeat(31) + "+", "a".repeat(31) + "é").forEach {
            assertFalse(GatewayPolicy.validKey(it))
        }
    }
}
