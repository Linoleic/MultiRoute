package com.multiroute.hook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EffectiveRouteSnapshotTest {
    @Test fun legacyInterfaceAssignmentsStillWorkAtBootWhileSimBindingsAwaitDiscovery() {
        val snapshot = "#boot:12\n#dynamic:10596\n10596 rmnet_data4\n10698 wlan1\n"
        assertEquals(mapOf(10698 to "wlan1"), EffectiveRouteSnapshot.resolve(snapshot, emptyMap(), 13))
        assertEquals(mapOf(10596 to "rmnet_data4", 10698 to "wlan1"), EffectiveRouteSnapshot.resolve(snapshot, emptyMap(), 12))
        assertEquals(setOf(10596), EffectiveRouteSnapshot.suspendedSimUids(snapshot, 13))
        assertTrue(EffectiveRouteSnapshot.suspendedSimUids(snapshot, 12).isEmpty())
    }
    @Test fun previousBootSnapshotCannotPinAReusedInterface() {
        val snapshot = "#boot:12\n10596 rmnet_data4\n"
        val base = mapOf(10596 to "rmnet_data3")
        assertEquals(mapOf(10596 to "rmnet_data4"), EffectiveRouteSnapshot.resolve(snapshot, base, 12))
        assertTrue(EffectiveRouteSnapshot.resolve(snapshot, base, 13).isEmpty())
        assertTrue(EffectiveRouteSnapshot.resolve(snapshot, base).isEmpty())
    }
    @Test fun scenarioAndOnlineSnapshotWinsOverNonEmptyBaseAssignments() {
        val base = mapOf(10596 to "rmnet_data2", 10698 to "rmnet_data2")
        assertEquals(mapOf(10596 to "rmnet_data4"),
            EffectiveRouteSnapshot.resolve("10596 rmnet_data4\n", base))
        assertEquals(emptyMap<Int, String>(), EffectiveRouteSnapshot.resolve("\n", base))
    }

    @Test fun baseIsOnlyUsedBeforeTheFirstSnapshotExists() {
        assertEquals(mapOf(10596 to "rmnet_data2"), EffectiveRouteSnapshot.resolve(null,
            mapOf(10596 to "rmnet_data2", 1000 to "rmnet_data2", 10698 to "bad;cmd")))
    }

    @Test fun scenarioCanIntroduceCellularSelectionWithoutChangingTheBase() {
        val base = mapOf(10596 to "wlan0")
        val effective = EffectiveRouteSnapshot.resolve("10596 rmnet_data4", base)
        assertEquals(mapOf("rmnet_data4" to setOf(10596)),
            CellularDefaultNetworkPolicy.groups(setOf(10596), effective))
        assertEquals(mapOf(10596 to "wlan0"), base)
    }

    @Test fun vpnPackageHeaderRoundTripsAndRespectsBootFreshness() {
        val header = EffectiveRouteSnapshot.formatVpnPackageTargetsHeader(
            mapOf(
                10568 to "com.tailscale.ipn",
                1000 to "com.invalid.system",
                10569 to "bad;pkg"
            )
        )
        assertEquals("#vpnpkg:10568=com.tailscale.ipn", header)

        val snapshot = "#boot:561\n#dynamic:10568\n$header\n10568 tun1\n10569 wlan0\n"
        assertEquals(
            mapOf(10568 to "com.tailscale.ipn"),
            EffectiveRouteSnapshot.parseVpnPackageTargets(snapshot, bootCount = 561)
        )
        assertTrue(EffectiveRouteSnapshot.parseVpnPackageTargets(snapshot, bootCount = 562).isEmpty())
        assertTrue(EffectiveRouteSnapshot.parseVpnPackageTargets(snapshot, bootCount = -1).isEmpty())

        // Existing interface rule cache parser must ignore #vpnpkg: comment headers.
        assertEquals(
            mapOf(10568 to "tun1", 10569 to "wlan0"),
            com.multiroute.util.RouteRuleBuilder.parseRuleCache(snapshot)
        )
    }

    @Test fun partitionVpnRoutesKeepsRoutedUidAcrossTunRenumberingAndPendingInterface() {
        val ifaceRoutes = mapOf(10568 to "tun1", 10569 to "wlan0")
        val vpnPkgRoutes = mapOf(10568 to "com.tailscale.ipn")

        // Tailscale hot-swapped tun1 -> tun2 before cache refresh: 10568 stays in Tailscale!
        val tailscaleRenumbered = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = ifaceRoutes,
            vpnPackageRoutes = vpnPkgRoutes,
            vpnIface = "tun2",
            vpnOwnerPackages = listOf("com.tailscale.ipn")
        )
        assertEquals(setOf(10568), tailscaleRenumbered.routeUids)
        assertEquals(setOf(10569), tailscaleRenumbered.excludedUids)

        // Pending agentConnect (vpnIface == null): still injects 10568 into Tailscale.
        val tailscalePending = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = ifaceRoutes,
            vpnPackageRoutes = vpnPkgRoutes,
            vpnIface = null,
            vpnOwnerPackages = listOf("com.tailscale.ipn")
        )
        assertEquals(setOf(10568), tailscalePending.routeUids)
        assertEquals(setOf(10569), tailscalePending.excludedUids)

        // Primary VPN (tun0 / com.follow.clash) excludes both 10568 and 10569.
        val primaryVpn = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = ifaceRoutes,
            vpnPackageRoutes = vpnPkgRoutes,
            vpnIface = "tun0",
            vpnOwnerPackages = listOf("com.follow.clash")
        )
        assertTrue(primaryVpn.routeUids.isEmpty())
        assertEquals(setOf(10568, 10569), primaryVpn.excludedUids)
    }

    @Test fun partitionVpnRoutesDoesNotExcludeOfflineVpnTargetFromPrimaryUntilOnline() {
        // Tailscale was offline during last sync (not in ifaceRoutes), so 10568 is NOT excluded from FlClash,
        // yet the instant Tailscale reconnects, 10568 is injected into Tailscale.
        val ifaceRoutes = mapOf(10569 to "wlan0")
        val vpnPkgRoutes = mapOf(10568 to "com.tailscale.ipn")

        val primary = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = ifaceRoutes,
            vpnPackageRoutes = vpnPkgRoutes,
            vpnIface = "tun0",
            vpnOwnerPackages = listOf("com.follow.clash")
        )
        assertTrue(primary.routeUids.isEmpty())
        assertEquals(setOf(10569), primary.excludedUids)

        val tailscaleReconnected = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = ifaceRoutes,
            vpnPackageRoutes = vpnPkgRoutes,
            vpnIface = "tun2",
            vpnOwnerPackages = listOf("com.tailscale.ipn")
        )
        assertEquals(setOf(10568), tailscaleReconnected.routeUids)
        assertEquals(setOf(10569), tailscaleReconnected.excludedUids)
    }

    @Test fun blockedRuleCacheEntryExcludesUidFromVpnsWithoutCellularPinning() {
        val blockedTarget = com.multiroute.model.PolicyTargets.RULE_CACHE_BLOCKED_TARGET
        val snapshot = "#boot:561\n10300 $blockedTarget\n10301 wlan0\n"
        val routes = EffectiveRouteSnapshot.resolve(snapshot, emptyMap(), bootCount = 561)
        assertEquals(mapOf(10300 to blockedTarget, 10301 to "wlan0"), routes)

        val vpn = EffectiveRouteSnapshot.partitionVpnRoutes(
            ifaceRoutes = routes,
            vpnPackageRoutes = emptyMap(),
            vpnIface = "tun0",
            vpnOwnerPackages = listOf("com.follow.clash")
        )
        assertTrue(vpn.routeUids.isEmpty())
        assertEquals(setOf(10300, 10301), vpn.excludedUids)
        assertTrue(!CellularDefaultNetworkPolicy.isPhysicalPinEligible(blockedTarget))
    }
}
