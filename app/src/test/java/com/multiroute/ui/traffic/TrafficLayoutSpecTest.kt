package com.multiroute.ui.traffic

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TrafficLayoutSpecTest {
    @Test
    fun portraitWidthsKeepSingleColumnLayout() {
        for (width in listOf(360f, 412f, 759f, 813f, 839f)) {
            val spec = resolveTrafficLayoutSpec(width)
            assertFalse("Expected portrait for $width dp", spec.isWide)
            assertEquals(1, spec.gridColumns)
            assertFalse(spec.showInlineSearch)
            assertEquals(5, spec.overviewTopAppsLimit)
            assertEquals(3, spec.overviewTopChannelsLimit)
            assertEquals(4, spec.overviewLiveChannelsLimit)
        }
    }

    @Test
    fun tabletLandscapeWidthsUseTwoColumnWideLayout() {
        for (width in listOf(840f, 960f, 1016f, 1139f)) {
            val spec = resolveTrafficLayoutSpec(width)
            assertTrue("Expected wide layout for $width dp", spec.isWide)
            assertEquals(2, spec.gridColumns)
            assertTrue(spec.showInlineSearch)
            assertEquals(10, spec.overviewTopAppsLimit)
            assertEquals(6, spec.overviewTopChannelsLimit)
            assertEquals(6, spec.overviewLiveChannelsLimit)
        }
    }

    @Test
    fun extraWideWidthsUseThreeColumnGrid() {
        for (width in listOf(1200f, 1440f)) {
            val spec = resolveTrafficLayoutSpec(width)
            assertTrue("Expected wide layout for $width dp", spec.isWide)
            assertEquals(3, spec.gridColumns)
            assertTrue(spec.showInlineSearch)
            assertEquals(10, spec.overviewTopAppsLimit)
            assertEquals(6, spec.overviewTopChannelsLimit)
            assertEquals(6, spec.overviewLiveChannelsLimit)
        }
    }
}
