package com.multiroute.util

import com.multiroute.model.CHANNEL_DEFAULT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ChannelFailoverResolverTest {

    private val simTarget = "sim_" + "a".repeat(64)

    @Test
    fun wouldCreateCycleDetectsSelfAndMultiHopCycles() {
        val map = mapOf("wlan1" to "wlan0", "wlan0" to "rmnet_data0")
        assertTrue(ChannelFailoverResolver.wouldCreateCycle(map, "wlan1", "wlan1"))
        assertTrue(ChannelFailoverResolver.wouldCreateCycle(map, "rmnet_data0", "wlan1"))
        assertFalse(ChannelFailoverResolver.wouldCreateCycle(map, "rmnet_data0", simTarget))
    }

    @Test
    fun sanitizeBackupMapRemovesInvalidSelfAndCyclicEntries() {
        val raw = linkedMapOf(
            "wlan1" to "wlan0",
            "wlan0" to "wlan1", // cycle
            "rmnet_data0" to "rmnet_data0", // self
            "bad;iface" to "wlan0", // invalid
            simTarget to "wlan0" // valid
        )
        val sanitized = ChannelFailoverResolver.sanitizeBackupMap(raw)
        assertEquals(mapOf("wlan1" to "wlan0", simTarget to "wlan0"), sanitized)
    }

    @Test
    fun collectBackupCandidateInterfacesResolvesSimTargets() {
        val candidates = ChannelFailoverResolver.collectBackupCandidateInterfaces(
            backupMap = mapOf("wlan1" to simTarget, "wlan0" to "rmnet_data0"),
            simInterfaces = mapOf(simTarget to listOf("rmnet_data1"))
        )
        assertEquals(setOf("rmnet_data1", "rmnet_data0"), candidates)
    }

    @Test
    fun resolveAssignmentsUsesMultiHopBackupWhenPrimaryOffline() {
        val res = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(
                10100 to "wlan1",
                10101 to simTarget,
                10102 to CHANNEL_DEFAULT
            ),
            simInterfaces = mapOf(simTarget to listOf("rmnet_data1")),
            onlineInterfaces = setOf("rmnet_data0"),
            backupMap = mapOf(
                "wlan1" to "wlan0",
                "wlan0" to "rmnet_data0",
                simTarget to "wlan1"
            ),
            autoFailoverEnabled = true
        )
        assertEquals(mapOf("rmnet_data0" to listOf(10100, 10101)), res.activeChannelMap)
        assertEquals(mapOf("wlan1" to "rmnet_data0", simTarget to "rmnet_data0"), res.fallbackRoutes)
    }

    @Test
    fun resolveAssignmentsSkipsFallbackWhenAutoFailoverDisabledOrVpnLoopOrHotspot() {
        val disabled = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10100 to "wlan1"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan0"),
            backupMap = mapOf("wlan1" to "wlan0"),
            autoFailoverEnabled = false
        )
        assertTrue(disabled.activeChannelMap.isEmpty())
        assertTrue(disabled.fallbackRoutes.isEmpty())

        val hotspotBlocked = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10100 to "wlan1"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan2"),
            backupMap = mapOf("wlan1" to "wlan2"),
            autoFailoverEnabled = true,
            hotspotInterfaces = setOf("wlan2")
        )
        assertTrue(hotspotBlocked.activeChannelMap.isEmpty())

        val vpnLoopBlocked = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10100 to "wlan1"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("tun0"),
            backupMap = mapOf("wlan1" to "tun0"),
            autoFailoverEnabled = true,
            isVpnLoop = { uid, iface -> uid == 10100 && iface == "tun0" }
        )
        assertTrue(vpnLoopBlocked.activeChannelMap.isEmpty())
        assertNull(vpnLoopBlocked.fallbackRoutes["wlan1"])
    }

    @Test
    fun resolvesPersistentVpnTargetsAndBackupsAcrossInterfaceRenumbering() {
        val vpnKey = "vpn:com.tailscale.ipn"
        assertTrue(ChannelFailoverResolver.isValidBackupTarget(vpnKey))
        val vpnInterfaces = mapOf(vpnKey to listOf("tun1"))

        val resolved = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10568 to vpnKey, 10569 to "wlan1"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("tun1"),
            backupMap = mapOf("wlan1" to vpnKey),
            autoFailoverEnabled = true,
            vpnInterfaces = vpnInterfaces
        )
        assertEquals(listOf(10568, 10569), resolved.activeChannelMap["tun1"])
        assertEquals("tun1", resolved.fallbackRoutes["wlan1"])
        assertEquals(
            setOf("tun1"),
            ChannelFailoverResolver.collectBackupCandidateInterfaces(mapOf("wlan1" to vpnKey), emptyMap(), vpnInterfaces)
        )
    }

    @Test
    fun offlineBlockPreventsFallbackAcrossAutoFailoverStatesAndMarksOnlineUidsStrict() {
        val block = ChannelFailoverResolver.BACKUP_BLOCK_OFFLINE
        assertTrue(ChannelFailoverResolver.isBlockOfflineTarget(block))
        assertTrue(ChannelFailoverResolver.isValidBackupValue(block))
        assertFalse(ChannelFailoverResolver.isValidBackupTarget(block))
        assertFalse(ChannelFailoverResolver.wouldCreateCycle(emptyMap(), simTarget, block))

        val sanitized = ChannelFailoverResolver.sanitizeBackupMap(
            mapOf(simTarget to block, block to "wlan0", "wlan0" to "wlan1")
        )
        assertEquals(mapOf(simTarget to block, "wlan0" to "wlan1"), sanitized)
        assertEquals(
            setOf("wlan1"),
            ChannelFailoverResolver.collectBackupCandidateInterfaces(sanitized, emptyMap())
        )

        // Direct block works even when global autoFailoverEnabled is false
        val offlineDirect = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10200 to simTarget, 10201 to "wlan0"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan0"),
            backupMap = mapOf(simTarget to block),
            autoFailoverEnabled = false
        )
        assertEquals(setOf(10200), offlineDirect.blockedUids)
        assertEquals(mapOf(simTarget to block), offlineDirect.fallbackRoutes)
        assertEquals(mapOf("wlan0" to listOf(10201)), offlineDirect.activeChannelMap)
        assertTrue(offlineDirect.strictFailClosedUids.isEmpty())

        // While primary is online with a block-terminating chain, UID is marked strictFailClosed
        val onlineStrict = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10200 to simTarget, 10201 to "wlan1"),
            simInterfaces = mapOf(simTarget to listOf("rmnet_data0")),
            onlineInterfaces = setOf("rmnet_data0", "wlan1"),
            backupMap = mapOf(simTarget to "wlan0", "wlan0" to block),
            autoFailoverEnabled = true
        )
        assertEquals(listOf(10200), onlineStrict.activeChannelMap["rmnet_data0"])
        assertEquals(setOf(10200), onlineStrict.strictFailClosedUids)
        assertTrue(onlineStrict.blockedUids.isEmpty())

        // Multi-hop chain ending in block blocks UID when all real hops are offline
        val chainBlocked = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(10200 to simTarget),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan1"),
            backupMap = mapOf(simTarget to "wlan0", "wlan0" to block),
            autoFailoverEnabled = true
        )
        assertEquals(setOf(10200), chainBlocked.blockedUids)
        assertEquals(mapOf(simTarget to block), chainBlocked.fallbackRoutes)
        assertTrue(chainBlocked.activeChannelMap.isEmpty())
    }

    @Test
    fun policyBlockAndWifiOnlyTargetsEnforceFailClosedBehavior() {
        val raw = mapOf(
            10300 to com.multiroute.model.CHANNEL_BLOCK,
            10301 to com.multiroute.model.CHANNEL_WIFI_ONLY
        )

        // Primary Wi-Fi online -> 10300 blocked, 10301 pinned to wlan0 with strict fail-closed
        val online = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = raw,
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan0", "wlan1", "rmnet_data0"),
            backupMap = emptyMap(),
            autoFailoverEnabled = true,
            wifiInterfaces = listOf("wlan0", "wlan1")
        )
        assertEquals(setOf(10300), online.blockedUids)
        assertEquals(mapOf("wlan0" to listOf(10301)), online.activeChannelMap)
        assertEquals(setOf(10301), online.strictFailClosedUids)

        // Primary Wi-Fi offline, secondary Wi-Fi online -> 10301 switches to wlan1
        val secondaryOnly = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = raw,
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan1", "rmnet_data0"),
            backupMap = emptyMap(),
            autoFailoverEnabled = true,
            wifiInterfaces = listOf("wlan0", "wlan1")
        )
        assertEquals(setOf(10300), secondaryOnly.blockedUids)
        assertEquals(mapOf("wlan1" to listOf(10301)), secondaryOnly.activeChannelMap)
        assertEquals(setOf(10301), secondaryOnly.strictFailClosedUids)

        // No Wi-Fi online (only cellular) -> BOTH 10300 and 10301 blocked, never cellular!
        val cellularOnly = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = raw,
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("rmnet_data0"),
            backupMap = emptyMap(),
            autoFailoverEnabled = true,
            wifiInterfaces = listOf("wlan0", "wlan1")
        )
        assertEquals(setOf(10300, 10301), cellularOnly.blockedUids)
        assertTrue(cellularOnly.activeChannelMap.isEmpty())
    }

    @Test
    fun quickPolicyToggleSelectionRestoresDefaultWhenReselected() {
        val default = com.multiroute.model.CHANNEL_DEFAULT
        val block = com.multiroute.model.CHANNEL_BLOCK
        val wifiOnly = com.multiroute.model.CHANNEL_WIFI_ONLY
        val vpnOnly = com.multiroute.model.CHANNEL_VPN_ONLY

        assertEquals(block, com.multiroute.model.PolicyTargets.toggleSelection(default, block))
        assertEquals(default, com.multiroute.model.PolicyTargets.toggleSelection(block, block))
        assertEquals(wifiOnly, com.multiroute.model.PolicyTargets.toggleSelection(null, wifiOnly))
        assertEquals(default, com.multiroute.model.PolicyTargets.toggleSelection(wifiOnly, wifiOnly))
        assertEquals(vpnOnly, com.multiroute.model.PolicyTargets.toggleSelection(default, vpnOnly))
        assertEquals(default, com.multiroute.model.PolicyTargets.toggleSelection(vpnOnly, vpnOnly))
        assertEquals(block, com.multiroute.model.PolicyTargets.toggleSelection(wifiOnly, block))
        assertEquals(wifiOnly, com.multiroute.model.PolicyTargets.toggleSelection(block, wifiOnly))
        assertEquals(vpnOnly, com.multiroute.model.PolicyTargets.toggleSelection(wifiOnly, vpnOnly))
    }

    @Test
    fun vpnOnlyPolicyIsStrictFailClosedAndNeverFallsBackToPhysicalLinks() {
        val raw = mapOf(
            10400 to com.multiroute.model.CHANNEL_VPN_ONLY,
            10401 to com.multiroute.model.CHANNEL_VPN_ONLY // simulates VPN owner UID (self-loop)
        )

        // With tun0 online: 10400 pins tun0 with strict fail-closed; 10401 skips self-loop and blocks
        val withVpn = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = raw,
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("tun0", "wlan0", "rmnet_data0"),
            backupMap = emptyMap(),
            autoFailoverEnabled = true,
            isVpnLoop = { uid, iface -> uid == 10401 && iface == "tun0" },
            vpnChannelInterfaces = listOf("tun0")
        )
        assertEquals(mapOf("tun0" to listOf(10400)), withVpn.activeChannelMap)
        assertEquals(setOf(10400), withVpn.strictFailClosedUids)
        assertEquals(setOf(10401), withVpn.blockedUids)

        // With no VPN online (only Wi-Fi + cellular): BOTH blocked, never falls back!
        val withoutVpn = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = raw,
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("wlan0", "rmnet_data0"),
            backupMap = emptyMap(),
            autoFailoverEnabled = true,
            vpnChannelInterfaces = emptyList()
        )
        assertTrue(withoutVpn.activeChannelMap.isEmpty())
        assertEquals(setOf(10400, 10401), withoutVpn.blockedUids)
    }
}
