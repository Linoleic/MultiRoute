package com.multiroute.hotspot

import com.multiroute.model.NetworkChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class HotspotPolicyReconcilerSignatureTest {

    private fun vpnChannel(iface: String = "tun1", ifIndex: Int = 51): NetworkChannel =
        NetworkChannel(
            id = "vpn:com.tailscale.ipn",
            interfaceName = iface,
            transportType = "vpn",
            shortName = iface,
            ipAddress = "100.64.0.1",
            allIpAddresses = listOf("100.64.0.1/32"),
            dnsServers = listOf("100.100.100.100"),
            isVpn = true,
            vpnOwnerPackage = "com.tailscale.ipn",
            interfaceIndex = ifIndex
        )

    private val tethered = listOf(
        TetheredInterface(iface = "wlan2", type = TetherType.WIFI, ipv4Subnet = "192.168.43.0/24")
    )

    @Test
    fun policySignatureChangesWhenVpnRebuildsWithSameNameAndNewIfIndex() {
        val settings = HotspotSettings(vpnShareTarget = "vpn:com.tailscale.ipn")
        val vpnShare = HotspotPolicyRuleBuilder.VpnShareSpec("tun1", "100.100.100.100")
        val cidrs = listOf(HotspotPolicyRuleBuilder.VpnCidrPassthroughSpec("tun1", listOf("192.168.10.0/24")))
        val routes = listOf(
            HotspotPolicyRuleBuilder.ClientRouteSpec(
                mac = "aa:bb:cc:dd:ee:ff",
                ipv4 = "192.168.43.10",
                downstreamIface = "wlan2",
                targetIface = "tun1",
                blockIpv6Leak = true,
                isVpnTarget = true,
                vpnDnsIpv4 = "100.100.100.100"
            )
        )

        val sigOld = HotspotPolicyReconciler.buildPolicySignature(
            tetheredInterfaces = tethered,
            settings = settings,
            vpnShare = vpnShare,
            vpnCidrPassthroughs = cidrs,
            vpnKillSwitchActive = false,
            effectiveTtl = null,
            effectiveIsolation = false,
            blocks = emptyList(),
            routes = routes,
            channels = listOf(vpnChannel(ifIndex = 51))
        )
        val sigSame = HotspotPolicyReconciler.buildPolicySignature(
            tetheredInterfaces = tethered,
            settings = settings,
            vpnShare = vpnShare,
            vpnCidrPassthroughs = cidrs,
            vpnKillSwitchActive = false,
            effectiveTtl = null,
            effectiveIsolation = false,
            blocks = emptyList(),
            routes = routes,
            channels = listOf(vpnChannel(ifIndex = 51))
        )
        val sigRebuilt = HotspotPolicyReconciler.buildPolicySignature(
            tetheredInterfaces = tethered,
            settings = settings,
            vpnShare = vpnShare,
            vpnCidrPassthroughs = cidrs,
            vpnKillSwitchActive = false,
            effectiveTtl = null,
            effectiveIsolation = false,
            blocks = emptyList(),
            routes = routes,
            channels = listOf(vpnChannel(ifIndex = 57))
        )

        assertEquals(sigOld, sigSame)
        assertNotEquals(sigOld, sigRebuilt)

        // Verify each individual rule type (14350 share, 14275 CIDR, 14300 route) detects rebuilds.
        val shareOnlyOld = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, vpnShare, emptyList(), false, null, false, emptyList(), emptyList(),
            listOf(vpnChannel(ifIndex = 51))
        )
        val shareOnlyNew = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, vpnShare, emptyList(), false, null, false, emptyList(), emptyList(),
            listOf(vpnChannel(ifIndex = 57))
        )
        assertNotEquals(shareOnlyOld, shareOnlyNew)

        val cidrOnlyOld = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, null, cidrs, false, null, false, emptyList(), emptyList(),
            listOf(vpnChannel(ifIndex = 51))
        )
        val cidrOnlyNew = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, null, cidrs, false, null, false, emptyList(), emptyList(),
            listOf(vpnChannel(ifIndex = 57))
        )
        assertNotEquals(cidrOnlyOld, cidrOnlyNew)

        val routeOnlyOld = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, null, emptyList(), false, null, false, emptyList(), routes,
            listOf(vpnChannel(ifIndex = 51))
        )
        val routeOnlyNew = HotspotPolicyReconciler.buildPolicySignature(
            tethered, settings, null, emptyList(), false, null, false, emptyList(), routes,
            listOf(vpnChannel(ifIndex = 57))
        )
        assertNotEquals(routeOnlyOld, routeOnlyNew)
    }
}
