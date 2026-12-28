package com.almaghribisystems.spectra.data

import org.junit.Assert.*
import org.junit.Test

class DeviceRegistryTest {
    private val samsung = TvDevice("Living room", "192.168.1.20", 8002, "Samsung", verified = true)
    private val nearby = TvDevice("Nearby", "192.168.1.21", 3001, "LG")
    @Test fun discoveryCannotReplaceAStoredPairing() {
        val result = DeviceRegistry.merge(listOf(samsung), listOf(samsung.copy(verified = false), nearby))
        assertEquals(listOf(samsung, nearby), result)
    }
    @Test fun onlyConfirmedRemoteDevicesArePersisted() {
        val cast = TvDevice("Cast", "192.168.1.22", 8009, "Google Cast", verified = true)
        assertEquals(listOf(samsung), DeviceRegistry.savedOnly(listOf(samsung, nearby, cast)))
    }
    @Test fun successfulReconnectUpsertsRatherThanDuplicating() {
        val updated = samsung.copy(name = "Living room TV")
        assertEquals(listOf(updated), DeviceRegistry.upsert(listOf(samsung), updated))
    }
    @Test fun onlyAnExplicitActiveSelectionIsRestored() {
        assertEquals(samsung, DeviceRegistry.restoreSelection(listOf(samsung), samsung.host, samsung.brand))
        assertNull(DeviceRegistry.restoreSelection(listOf(samsung), null, null))
        assertNull(DeviceRegistry.restoreSelection(listOf(samsung), samsung.host, "LG"))
        assertNull(DeviceRegistry.restoreSelection(listOf(nearby), nearby.host, nearby.brand))
    }
    @Test fun publicAddressesAndHostNamesAreRejected() {
        assertFalse(DeviceRegistry.isLocalHost("8.8.8.8"))
        assertFalse(DeviceRegistry.isLocalHost("example.com"))
        assertFalse(DeviceRegistry.isLocalHost("123"))
        assertFalse(DeviceRegistry.isLocalHost("dead.beef"))
        assertFalse(DeviceRegistry.isLocalHost("192.168.1.999"))
        assertTrue(DeviceRegistry.isLocalHost("127.0.0.1"))
        assertTrue(DeviceRegistry.isLocalHost("192.168.1.20"))
        assertTrue(DeviceRegistry.isLocalHost("10.0.0.5"))
    }
    @Test fun platformPortsAreCorrect() {
        assertEquals(6466, DeviceRegistry.defaultPort("Google TV"))
        assertEquals(5555, DeviceRegistry.defaultPort("Fire TV"))
        assertEquals(8002, DeviceRegistry.defaultPort("Samsung"))
        assertEquals(3001, DeviceRegistry.defaultPort("LG"))
        assertEquals(8060, DeviceRegistry.defaultPort("Roku"))
    }
    @Test fun ipv6HttpUrlIsBracketed() {
        assertEquals("http://[::1]:8060", TvDevice("Roku", "::1").baseUrl)
    }
}
