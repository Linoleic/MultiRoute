package com.multiroute.tile

import com.multiroute.adb.AdbMode
import com.multiroute.util.WirelessAdbInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickSettingsTileModelsTest {

    @Test
    fun routingTilePresentationShowsPausedDefaultSingleAndMultiPlan() {
        val paused = formatRoutingTilePresentation(
            routingPaused = true,
            activeScenarioNames = listOf("Work", "Home"),
            defaultLabel = "Base rules",
            pausedLabel = "Routing paused"
        )
        assertFalse(paused.isActive)
        assertEquals("Routing paused", paused.subtitle)

        val base = formatRoutingTilePresentation(
            routingPaused = false,
            activeScenarioNames = emptyList(),
            defaultLabel = "Base rules",
            pausedLabel = "Routing paused"
        )
        assertTrue(base.isActive)
        assertEquals("Base rules", base.subtitle)

        val single = formatRoutingTilePresentation(
            routingPaused = false,
            activeScenarioNames = listOf("Gaming"),
            defaultLabel = "Base rules",
            pausedLabel = "Routing paused"
        )
        assertTrue(single.isActive)
        assertEquals("Gaming", single.subtitle)

        val multi = formatRoutingTilePresentation(
            routingPaused = false,
            activeScenarioNames = listOf("Home", "Gaming"),
            defaultLabel = "Base rules",
            pausedLabel = "Routing paused"
        )
        assertTrue(multi.isActive)
        assertEquals("Gaming +1", multi.subtitle)
    }

    @Test
    fun selectBestAdbDisplayAddressPrefersWlan0Ipv4ThenOtherIpv4ThenIpv6() {
        assertEquals(
            "192.168.1.50",
            selectBestAdbDisplayAddress(
                listOf(
                    "wlan1" to "192.168.2.20",
                    "wlan0" to "2001:db8::1",
                    "wlan0" to "192.168.1.50",
                    "eth0" to "10.0.0.2"
                )
            )
        )
        assertEquals(
            "192.168.2.20",
            selectBestAdbDisplayAddress(
                listOf(
                    "eth0" to "10.0.0.2",
                    "wlan1" to "192.168.2.20"
                )
            )
        )
        assertEquals(
            "2001:db8::1",
            selectBestAdbDisplayAddress(
                listOf(
                    "eth0" to "2001:db8::2",
                    "wlan0" to "2001:db8::1"
                )
            )
        )
        assertNull(selectBestAdbDisplayAddress(emptyList()))
    }

    @Test
    fun formatAdbEndpointFormatsIpv4Ipv6AndPortOnly() {
        assertEquals("192.168.1.50:5555", formatAdbEndpoint("192.168.1.50", 5555))
        assertEquals("[2001:db8::1]:37123", formatAdbEndpoint("2001:db8::1", 37123))
        assertEquals(":5555", formatAdbEndpoint(null, 5555))
        assertNull(formatAdbEndpoint("192.168.1.50", null))
    }

    @Test
    fun formatWirelessAdbTilePresentationCoversOffStartingAndListening() {
        val off = formatWirelessAdbTilePresentation(
            info = WirelessAdbInfo(enabled = false, port = null, listening = false, addresses = emptyList()),
            offLabel = "Off",
            startingLabel = "Starting…",
            listeningLabel = "Active"
        )
        assertFalse(off.isActive)
        assertEquals("Off", off.subtitle)

        val startingNoPort = formatWirelessAdbTilePresentation(
            info = WirelessAdbInfo(enabled = true, port = null, listening = false, addresses = emptyList(), mode = AdbMode.TLS),
            offLabel = "Off",
            startingLabel = "Starting…",
            listeningLabel = "Active"
        )
        assertTrue(startingNoPort.isActive)
        assertEquals("Starting…", startingNoPort.subtitle)

        val listeningWithIp = formatWirelessAdbTilePresentation(
            info = WirelessAdbInfo(
                enabled = true,
                port = 41235,
                listening = true,
                addresses = listOf("wlan0" to "192.168.31.88"),
                mode = AdbMode.TLS
            ),
            offLabel = "Off",
            startingLabel = "Starting…",
            listeningLabel = "Active"
        )
        assertTrue(listeningWithIp.isActive)
        assertEquals("192.168.31.88:41235", listeningWithIp.subtitle)

        val listeningNoIpNoPort = formatWirelessAdbTilePresentation(
            info = WirelessAdbInfo(enabled = true, port = null, listening = true, addresses = emptyList()),
            offLabel = "Off",
            startingLabel = "Starting…",
            listeningLabel = "Active"
        )
        assertTrue(listeningNoIpNoPort.isActive)
        assertEquals("Active", listeningNoIpNoPort.subtitle)
    }
}
