package com.almaghribisystems.spectra

import org.junit.Assert.*
import org.junit.Test

class SpectraOnboardingTest {
    @Test fun orderedSectionsAndNavigation() {
        assertEquals(listOf("Remote", "Devices", "Remote", "ScreenShare", "Settings"),
            SpectraTourStep.entries.map { it.pageName })
        for (index in 0 until SpectraTourStep.entries.lastIndex) {
            assertEquals(index + 1, SpectraTourStep.nextIndex(index))
            assertEquals(index, SpectraTourStep.previousIndex(index + 1))
        }
        assertNull(SpectraTourStep.nextIndex(SpectraTourStep.entries.lastIndex))
        assertEquals(0, SpectraTourStep.previousIndex(0))
    }
    @Test fun truthfulInstructionsAndIndependentPersistence() {
        val all = SpectraTourStep.entries.joinToString(" ") { it.body }
        assertTrue(all.contains("without connecting, sending remote commands or requesting permissions"))
        assertTrue(SpectraTourStep.Cast.body.contains("Android manages"))
        assertTrue(SpectraTourStep.Cast.body.contains("Not all TVs"))
        assertTrue(SpectraTourStep.Settings.body.contains("Android may override"))
        assertEquals("guided_tour_1_completed", ONBOARDING_PREF)
    }
}