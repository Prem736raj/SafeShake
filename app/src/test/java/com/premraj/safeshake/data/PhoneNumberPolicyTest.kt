package com.premraj.safeshake.data

import org.junit.Assert.*
import org.junit.Test

class PhoneNumberPolicyTest {
    @Test fun ordinaryFormattingIsRemovedWithoutChangingDigits() {
        assertEquals("+919876543210", PhoneNumberPolicy.normalize(" +91 (98765) 43210 "))
        assertEquals("9876543210", PhoneNumberPolicy.normalize("98765-43210"))
    }
    @Test fun unsupportedInputNeverReachesStoredNumbers() {
        for (input in listOf("abc1234567", "1234567;911", "1234567#", "++919876543210", "12+3456789", "+0123456789", "0000000", "123456", "1".repeat(16), "(" + " ".repeat(35) + "1234567)", "१२३४५६७८९०")) {
            assertNull(input, PhoneNumberPolicy.normalize(input))
        }
    }
}
