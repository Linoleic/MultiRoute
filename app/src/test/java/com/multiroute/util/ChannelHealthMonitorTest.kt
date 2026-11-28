package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelHealthMonitorTest {

    @Test
    fun classifyTierRespectsThresholdsAndFailures() {
        assertEquals(ChannelHealthTier.GOOD, ChannelHealthPolicy.classifyTier(79L, true))
        assertEquals(ChannelHealthTier.FAIR, ChannelHealthPolicy.classifyTier(80L, true))
        assertEquals(ChannelHealthTier.FAIR, ChannelHealthPolicy.classifyTier(200L, true))
        assertEquals(ChannelHealthTier.POOR, ChannelHealthPolicy.classifyTier(201L, true))
        assertEquals(ChannelHealthTier.POOR, ChannelHealthPolicy.classifyTier(20L, false))
        assertEquals(ChannelHealthTier.POOR, ChannelHealthPolicy.classifyTier(null, true))
    }

    @Test
    fun trackerMaintainsRollingWindowStatsAndRetainsActiveChannels() {
        val tracker = ChannelHealthTracker(maxWindow = 3)
        tracker.recordSample("wlan0", "wlan0", 20L, true, 1000L)
        tracker.recordSample("wlan0", "wlan0", 40L, true, 2000L)
        tracker.recordSample("wlan0", "wlan0", null, false, 3000L)
        val afterFail = tracker.recordSample("wlan0", "wlan0", 90L, true, 4000L)

        // Window of 3 holds: 40ms (ok), null (fail), 90ms (ok)
        assertEquals(3, afterFail.sampleCount)
        assertEquals(90L, afterFail.latestRttMs)
        assertEquals(65L, afterFail.averageRttMs)
        assertEquals(40L, afterFail.minRttMs)
        assertEquals(90L, afterFail.maxRttMs)
        assertEquals(67, afterFail.successRatePercent)
        assertEquals(ChannelHealthTier.FAIR, afterFail.tier)
        assertTrue(afterFail.lastSucceeded)

        val failed = tracker.recordSample("wlan1", "wlan1", null, false, 5000L)
        assertFalse(failed.lastSucceeded)
        assertNull(failed.latestRttMs)
        assertEquals(ChannelHealthTier.POOR, failed.tier)

        tracker.retainChannels(setOf("wlan0"))
        val snap = tracker.snapshot()
        assertEquals(setOf("wlan0"), snap.keys)
    }
}
