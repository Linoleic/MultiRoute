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

    @Test
    fun vpnTopologyFingerprintDetectsSameNameRebuildAndRouteUpdates() {
        fun vpn(
            iface: String = "tun1",
            ifIndex: Int = 51,
            ownerUid: Int = 10716,
            routes: List<String> = listOf("100.100.100.100/32", "192.168.10.0/24"),
            dns: List<String> = listOf("100.100.100.100")
        ) = com.multiroute.model.NetworkChannel(
            id = "vpn:com.tailscale.ipn",
            interfaceName = iface,
            interfaceIndex = ifIndex,
            transportType = "vpn",
            shortName = iface,
            ipAddress = "100.64.0.1",
            allIpAddresses = listOf("100.64.0.1/32"),
            dnsServers = dns,
            isVpn = true,
            vpnOwnerUid = ownerUid,
            vpnOwnerPackage = "com.tailscale.ipn",
            vpnRoutePrefixes = routes
        )

        val base = buildVpnTopologyFingerprint(listOf(vpn()))
        val reordered = buildVpnTopologyFingerprint(
            listOf(vpn(routes = listOf("192.168.10.0/24", "100.100.100.100/32")))
        )
        val sameNameNewIfIndex = buildVpnTopologyFingerprint(listOf(vpn(ifIndex = 57)))
        val routeChanged = buildVpnTopologyFingerprint(
            listOf(vpn(routes = listOf("100.100.100.100/32", "10.0.0.0/8")))
        )
        val ownerChanged = buildVpnTopologyFingerprint(listOf(vpn(ownerUid = 10800)))

        assertTrue(base == reordered)
        assertTrue(base != sameNameNewIfIndex)
        assertTrue(base != routeChanged)
        assertTrue(base != ownerChanged)
    }
}
