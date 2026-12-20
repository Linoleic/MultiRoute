package com.multiroute.ui.main

import com.multiroute.hook.HookPolicyHelpers
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundLinkFingerprintTest {

    @Test
    fun coarseFingerprintsSuppressRssiAndAddressOrderingChurn() {
        val tracker = HookPolicyHelpers.LinkStateFingerprintTracker<Int>()

        val cap1 = buildForegroundCapabilityKey(
            hasWifi = true,
            hasCellular = false,
            hasVpn = false,
            hasInternet = true,
            isValidated = true,
            isNotRestricted = true,
            rawSsid = "\"F5G\""
        )
        val capSame = buildForegroundCapabilityKey(
            hasWifi = true,
            hasCellular = false,
            hasVpn = false,
            hasInternet = true,
            isValidated = true,
            isNotRestricted = true,
            rawSsid = "F5G"
        )
        val capUnvalidated = buildForegroundCapabilityKey(
            hasWifi = true,
            hasCellular = false,
            hasVpn = false,
            hasInternet = true,
            isValidated = false,
            isNotRestricted = true,
            rawSsid = "F5G"
        )

        assertTrue(tracker.onCapabilities(103, cap1))
        assertFalse(tracker.onCapabilities(103, capSame))
        assertTrue(tracker.onCapabilities(103, capUnvalidated))

        val lp1 = buildForegroundLinkKey(
            iface = "wlan0",
            addresses = listOf("192.168.1.245/24", "fe80::1/64"),
            hasDefaultRoute = true,
            dnsServers = listOf("192.168.1.1", "240c::6666")
        )
        val lpReordered = buildForegroundLinkKey(
            iface = "wlan0",
            addresses = listOf("fe80::1/64", "192.168.1.245/24"),
            hasDefaultRoute = true,
            dnsServers = listOf("240c::6666", "192.168.1.1")
        )
        val lpDnsChanged = buildForegroundLinkKey(
            iface = "wlan0",
            addresses = listOf("192.168.1.245/24", "fe80::1/64"),
            hasDefaultRoute = true,
            dnsServers = listOf("223.5.5.5")
        )

        assertTrue(tracker.onLinkProperties(103, lp1))
        assertFalse(tracker.onLinkProperties(103, lpReordered))
        assertTrue(tracker.onLinkProperties(103, lpDnsChanged))
    }
}
