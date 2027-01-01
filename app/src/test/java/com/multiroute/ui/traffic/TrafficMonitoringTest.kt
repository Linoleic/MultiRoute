package com.multiroute.ui.traffic

import com.multiroute.model.NetworkChannel
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.TrafficPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrafficMonitoringTest {
    private fun channel(name: String) = NetworkChannel(name, name, "WLAN", name, ipAddress = null)

    @Test fun countsEachPhysicalInterfaceOnce() {
        val wifi = channel("wlan0")
        val channels = listOf(
            wifi, wifi.copy(id = "alias"), channel("rmnet0"),
            channel("tun0").copy(isVpn = true), channel("ap0").copy(isHotspot = true)
        )
        val stats = channels.associate {
            it.interfaceName to ChannelTrafficStats(it.interfaceName, 8, 3, hasSpeedSample = true)
        }
        assertEquals(TrafficPoint(16, 6), physicalSpeedSample(channels, stats))
    }

    @Test fun distinguishesIdleInterfaceFromMissingOrInitialSample() {
        val channels = listOf(channel("wlan0"))
        val initial = ChannelTrafficStats("wlan0")
        assertNull(physicalSpeedSample(channels, emptyMap()))
        assertNull(physicalSpeedSample(channels, mapOf("wlan0" to initial)))
        val idle = initial.copy(hasSpeedSample = true)
        assertEquals(TrafficPoint(0, 0), physicalSpeedSample(channels, mapOf("wlan0" to idle)))
    }
}
