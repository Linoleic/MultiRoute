package com.multiroute.util

import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import org.junit.Assert.*
import org.junit.Test

class RouteCandidatesTest {
    private fun wifi(name: String) = NetworkChannel(name, name, "WLAN", name, ipAddress = null)

    @Test fun hotspotCannotBeProbedOrUsedAsBackupAndDefaultWifiWins() {
        val env = RouteEnvironment(listOf(wifi("wlan0"), wifi("wlan1").copy(isDefault = true),
            wifi("ap0")), setOf("ap0"))
        val candidates = RouteCandidates(env, mapOf(10001 to CHANNEL_WIFI_ONLY, 10002 to "ap0"),
            mapOf("wlan1" to "ap0"), true) { error("No VPN package lookup expected") }
        assertEquals(setOf("wlan0", "wlan1"), candidates.interfaces)
        val plan = candidates.resolve(candidates.interfaces)
        assertEquals(mapOf("wlan1" to listOf(10001)), plan.live.activeChannelMap)
        assertTrue(plan.bootRoutes.isEmpty())
    }

    @Test fun vpnOwnerCannotRouteThroughItsOwnTunnelAndPackageLookupsAreShared() {
        val env = RouteEnvironment(listOf(wifi("tun1").copy(id = "vpn:com.example", isVpn = true,
            transportType = "VPN", vpnOwnerUid = 10001)), emptySet())
        val calls = mutableListOf<Int>()
        val candidates = RouteCandidates(env, mapOf(10001 to CHANNEL_VPN_ONLY, 10002 to "vpn:com.example"),
            emptyMap(), false) { calls.add(it); emptyList() }
        val plan = candidates.resolve(setOf("tun1"))
        assertEquals(setOf(10001), plan.live.blockedUids)
        assertEquals(listOf(10002), plan.live.activeChannelMap["tun1"])
        assertEquals(listOf(10001, 10002), calls.sorted())
    }

    @Test fun unavailableSimKeepsExplicitOfflineBlockWithoutProbes() {
        val sim = "sim_" + "a".repeat(64)
        val env = RouteEnvironment(emptyList(), emptySet())
        val targets = mapOf(10001 to sim)
        val candidates = RouteCandidates(env, targets,
            mapOf(sim to ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE), false) { emptyList() }
        assertTrue(candidates.interfaces.isEmpty())
        assertFalse(candidates.cleanup)
        assertEquals(setOf(10001), candidates.resolve(emptySet()).live.blockedUids)
        assertTrue(RouteCandidates(env, targets, emptyMap(), false) { emptyList() }.cleanup)
    }
}
