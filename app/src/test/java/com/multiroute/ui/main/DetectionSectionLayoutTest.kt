package com.multiroute.ui.main

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DetectionSectionLayoutTest {

    @Test
    fun allItemsVisible_indicesAreContiguous() {
        val layout = computeDetectionSectionLayout(showHoldOff = true, showProbeInternet = true)
        assertEquals(0, layout.holdOffIndex)
        assertEquals(1, layout.probeInternetIndex)
        assertEquals(2, layout.autoProbeIndex)
        assertEquals(3, layout.captivePortalIndex)
        assertEquals(4, layout.count)
    }

    @Test
    fun onlyHoldOffVisible_indicesAreContiguous() {
        val layout = computeDetectionSectionLayout(showHoldOff = true, showProbeInternet = false)
        assertEquals(0, layout.holdOffIndex)
        assertNull(layout.probeInternetIndex)
        assertEquals(1, layout.autoProbeIndex)
        assertEquals(2, layout.captivePortalIndex)
        assertEquals(3, layout.count)
    }

    @Test
    fun onlyProbeInternetVisible_indicesAreContiguous() {
        val layout = computeDetectionSectionLayout(showHoldOff = false, showProbeInternet = true)
        assertNull(layout.holdOffIndex)
        assertEquals(0, layout.probeInternetIndex)
        assertEquals(1, layout.autoProbeIndex)
        assertEquals(2, layout.captivePortalIndex)
        assertEquals(3, layout.count)
    }

    @Test
    fun optionalItemsHidden_indicesAreContiguous() {
        val layout = computeDetectionSectionLayout(showHoldOff = false, showProbeInternet = false)
        assertNull(layout.holdOffIndex)
        assertNull(layout.probeInternetIndex)
        assertEquals(0, layout.autoProbeIndex)
        assertEquals(1, layout.captivePortalIndex)
        assertEquals(2, layout.count)
    }
}
