package com.almaghribisystems.spectra.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class RokuClientTest {
    @Test fun deviceBaseUrlUsesHostAndPort() {
        assertEquals("http://192.168.1.20:8060", TvDevice("Roku", "192.168.1.20").baseUrl)
    }
    @Test fun newDevicesAreNotTrustedUntilVerified() {
        assertFalse(TvDevice("Roku", "192.168.1.20").verified)
    }
}
