package com.multiroute.hook

import android.net.NetworkCapabilities
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CellularDefaultNetworkPolicyTest {
    @Test fun keepsTwoSimAssignmentsSeparateAndLeavesUnassignedUidsAlone() {
        val groups = CellularDefaultNetworkPolicy.groups(setOf(10596, 10698, 10700, 10701), mapOf(
            10596 to "rmnet_data2", 10698 to "rmnet_data4", 10700 to "wlan0",
            10702 to "rmnet_data2", 10701 to "default"))
        assertEquals(mapOf("rmnet_data2" to setOf(10596), "rmnet_data4" to setOf(10698)), groups)
    }

    @Test fun switchingInterfaceMovesTheSameUidAndClearingRemovesIt() {
        val uids = setOf(10596)
        assertEquals(mapOf("rmnet_data4" to uids),
            CellularDefaultNetworkPolicy.groups(uids, mapOf(10596 to "rmnet_data4")))
        assertEquals(emptyMap<String, Set<Int>>(), CellularDefaultNetworkPolicy.groups(uids, emptyMap()))
    }

    @Test fun rejectsSystemUidsAndInvalidInterfaceNames() {
        assertEquals(emptyMap<String, Set<Int>>(), CellularDefaultNetworkPolicy.groups(
            setOf(1000, 10596), mapOf(1000 to "rmnet_data2", 10596 to "rmnet_data2;reboot")))
    }

    @Test fun physicalGroupsIncludesWifiAndEthernetWhileExcludingVpnAndDefault() {
        val routes = mapOf(
            10596 to "rmnet_data2",
            10374 to "wlan1",
            10375 to "wlan0",
            10376 to "eth0",
            10377 to "tun0",
            10378 to "wg0",
            10379 to "default",
            1000 to "wlan1",
            10380 to "wlan1;reboot"
        )
        val allUids = routes.keys
        assertEquals(
            mapOf(
                "rmnet_data2" to setOf(10596),
                "wlan1" to setOf(10374),
                "wlan0" to setOf(10375),
                "eth0" to setOf(10376)
            ),
            CellularDefaultNetworkPolicy.physicalGroups(allUids, routes)
        )
        assertEquals(
            setOf(10374, 10375, 10376),
            CellularDefaultNetworkPolicy.nonCellularPinnedUids(routes)
        )
    }

    @Test fun remainingForPlatformMobileFallbackNeverLeaksOfflineWifiOrEthernetUids() {
        val allUids = setOf(10596, 10374, 10376, 10999)
        val pinnedUids = setOf(10596) // wlan1/eth0 offline so not in pinnedUids
        val nonCellularPinned = setOf(10374, 10376)
        assertEquals(
            setOf(10999),
            CellularDefaultNetworkPolicy.remainingForPlatformMobileFallback(
                allUids = allUids,
                pinnedUids = pinnedUids,
                nonCellularPinnedUids = nonCellularPinned
            )
        )
    }

    @Test fun transportForInterfaceMapsPhysicalTransportsOnly() {
        assertEquals(NetworkCapabilities.TRANSPORT_CELLULAR, CellularDefaultNetworkPolicy.transportForInterface("rmnet_data0"))
        assertEquals(NetworkCapabilities.TRANSPORT_CELLULAR, CellularDefaultNetworkPolicy.transportForInterface("ccmni1"))
        assertEquals(NetworkCapabilities.TRANSPORT_CELLULAR, CellularDefaultNetworkPolicy.transportForInterface("cellular"))
        assertEquals(NetworkCapabilities.TRANSPORT_WIFI, CellularDefaultNetworkPolicy.transportForInterface("wlan0"))
        assertEquals(NetworkCapabilities.TRANSPORT_WIFI, CellularDefaultNetworkPolicy.transportForInterface("wlan1"))
        assertEquals(NetworkCapabilities.TRANSPORT_ETHERNET, CellularDefaultNetworkPolicy.transportForInterface("eth0"))
        assertNull(CellularDefaultNetworkPolicy.transportForInterface("tun0"))
        assertNull(CellularDefaultNetworkPolicy.transportForInterface("default"))
    }

    @Test fun mergePreferredUidsIncludesPhysicalRoutesEvenWhenPlatformSetIsEmpty() {
        assertEquals(
            setOf(10374),
            CellularDefaultNetworkPolicy.mergePreferredUids(
                platformUids = emptySet(),
                physicalPinnedUids = setOf(10374, 10596),
                suspendedSimUids = setOf(10596)
            )
        )
    }
}
