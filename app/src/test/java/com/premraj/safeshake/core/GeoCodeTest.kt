package com.premraj.safeshake.core

import org.junit.Assert.*
import org.junit.Test

class GeoCodeTest {
    @Test fun knownTenDigitCodesAndEdges() {
        assertEquals("6FG22222+22", GeoCode.encode(0.0, 0.0))
        assertEquals("849VCWC8+Q9", GeoCode.encode(37.4219999, -122.0840575))
        assertEquals(GeoCode.encode(10.0, -180.0), GeoCode.encode(10.0, 180.0))
        assertEquals(11, GeoCode.encode(90.0, 0.0)!!.length)
        assertNull(GeoCode.encode(Double.NaN, 0.0))
        assertNull(GeoCode.encode(91.0, 0.0))
    }
}
