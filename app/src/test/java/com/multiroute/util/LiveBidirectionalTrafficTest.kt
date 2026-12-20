package com.multiroute.util

import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.traffic.compactLiveChannelBadgeLabel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveBidirectionalTrafficTest {

    private fun testChannel(
        iface: String,
        ip: String?,
        allIps: List<String> = emptyList(),
        isVpn: Boolean = false
    ) = NetworkChannel(
        id = if (isVpn) "vpn:test" else iface,
        interfaceName = iface,
        transportType = if (isVpn) "vpn" else "cellular",
        shortName = iface,
        ipAddress = ip,
        allIpAddresses = allIps,
        isVpn = isVpn
    )

    @Test
    fun interfaceIpMatcher_resolvesIpv4Ipv6ZoneAndRejectsLoopback() {
        val channels = listOf(
            testChannel("wlan0", "192.168.1.25", listOf("192.168.1.25", "2409:8a00::12/64")),
            testChannel("tun0", "10.0.0.2", listOf("10.0.0.2"), isVpn = true)
        )
        val ipMap = LiveInterfaceIpMatcher.buildIpToInterfaceMap(channels)
        val known = setOf("wlan0", "tun0")

        assertEquals("wlan0", LiveInterfaceIpMatcher.resolveInterface("192.168.1.25", ipMap, known))
        assertEquals("wlan0", LiveInterfaceIpMatcher.resolveInterface("::ffff:192.168.1.25", ipMap, known))
        assertEquals("wlan0", LiveInterfaceIpMatcher.resolveInterface("2409:8a00::12", ipMap, known))
        assertEquals("tun0", LiveInterfaceIpMatcher.resolveInterface("fe80::1%tun0", ipMap, known))
        assertNull(LiveInterfaceIpMatcher.resolveInterface("127.0.0.1", ipMap, known))
        assertNull(LiveInterfaceIpMatcher.resolveInterface("::1", ipMap, known))
        assertNull(LiveInterfaceIpMatcher.resolveInterface("0.0.0.0", ipMap, known))
    }

    @Test
    fun tracker_computesKernelBidirectionalRatesAndDetectsActiveEscapeVsHistoricalMixed() {
        val tracker = LiveBidirectionalTrafficTracker(staleGapMs = 15_000L)
        val channels = listOf(
            testChannel("wlan0", "192.168.1.10"),
            testChannel("rmnet_data0", "10.20.30.40")
        )
        val expected = mapOf(
            10100 to "rmnet_data0",
            10200 to "rmnet_data0"
        )

        // Baseline sample at t = 1000ms
        val k1 = mapOf(
            10100 to AppTrafficSnapshot(
                uid = 10100,
                expectedInterface = "rmnet_data0",
                totalBytes = 10_000L,
                totalPackets = 10L,
                rxBytes = 8_000L,
                txBytes = 2_000L,
                verification = AppEgressVerificationState.MIXED,
                breakdown = listOf(
                    AppInterfaceTraffic("rmnet_data0", 7_000L, 7L, 70, rxBytes = 6_000L, txBytes = 1_000L),
                    AppInterfaceTraffic("wlan0", 3_000L, 3L, 30, rxBytes = 2_000L, txBytes = 1_000L)
                )
            ),
            10200 to AppTrafficSnapshot(
                uid = 10200,
                expectedInterface = "rmnet_data0",
                totalBytes = 5_000L,
                totalPackets = 5L,
                rxBytes = 4_000L,
                txBytes = 1_000L,
                verification = AppEgressVerificationState.MIXED,
                breakdown = listOf(
                    AppInterfaceTraffic("rmnet_data0", 4_000L, 4L, 80, rxBytes = 3_000L, txBytes = 1_000L),
                    AppInterfaceTraffic("wlan0", 1_000L, 1L, 20, rxBytes = 1_000L, txBytes = 0L)
                )
            )
        )
        tracker.update(
            processSnapshot = LiveProcessSnapshot(sampledAtMs = 1_000L),
            kernelSnapshots = k1,
            channels = channels,
            expectedInterfacesByUid = expected,
            appLabelByUid = mapOf(10100 to "EscapingApp", 10200 to "MixedApp"),
            nowMs = 1_000L
        )

        // Second sample at t = 3000ms (2s elapsed):
        // UID 10100 gains 4000 RX + 1000 TX on unexpected wlan0 -> ACTIVE_ESCAPE (2000 + 500 = 2500 B/s)
        // UID 10200 only gains on expected rmnet_data0 -> HISTORICAL_MIXED (0 escape rate)
        val k2 = mapOf(
            10100 to AppTrafficSnapshot(
                uid = 10100,
                expectedInterface = "rmnet_data0",
                totalBytes = 15_000L,
                totalPackets = 15L,
                rxBytes = 12_000L,
                txBytes = 3_000L,
                verification = AppEgressVerificationState.MIXED,
                breakdown = listOf(
                    AppInterfaceTraffic("rmnet_data0", 7_000L, 7L, 47, rxBytes = 6_000L, txBytes = 1_000L),
                    AppInterfaceTraffic("wlan0", 8_000L, 8L, 53, rxBytes = 6_000L, txBytes = 2_000L)
                )
            ),
            10200 to AppTrafficSnapshot(
                uid = 10200,
                expectedInterface = "rmnet_data0",
                totalBytes = 9_000L,
                totalPackets = 9L,
                rxBytes = 8_000L,
                txBytes = 1_000L,
                verification = AppEgressVerificationState.MIXED,
                breakdown = listOf(
                    AppInterfaceTraffic("rmnet_data0", 8_000L, 8L, 89, rxBytes = 7_000L, txBytes = 1_000L),
                    AppInterfaceTraffic("wlan0", 1_000L, 1L, 11, rxBytes = 1_000L, txBytes = 0L)
                )
            )
        )
        val snap = tracker.update(
            processSnapshot = LiveProcessSnapshot(sampledAtMs = 3_000L),
            kernelSnapshots = k2,
            channels = channels,
            expectedInterfacesByUid = expected,
            appLabelByUid = mapOf(10100 to "EscapingApp", 10200 to "MixedApp"),
            nowMs = 3_000L
        )

        val app10100 = snap.byUid.getValue(10100)
        assertEquals(LiveEscapeSeverity.ACTIVE_ESCAPE, app10100.escapeSeverity)
        assertEquals(2_000L, app10100.escapeRxBytesPerSec)
        assertEquals(500L, app10100.escapeTxBytesPerSec)

        val app10200 = snap.byUid.getValue(10200)
        assertEquals(LiveEscapeSeverity.HISTORICAL_MIXED, app10200.escapeSeverity)
        assertEquals(0L, app10200.escapeCombinedBytesPerSec)
        assertEquals(2_000L, app10200.totalRxBytesPerSec)

        assertEquals(2, snap.escapingApps.size)
        assertEquals(10100, snap.escapingApps.first().uid)

        // Pure UDP/QUIC routed apps absent from `ss` are synthesized into fusedProcesses & byInterface
        assertEquals(2, snap.fusedProcesses.size)
        val wlanApps = snap.byInterface.getValue("wlan0")
        assertTrue(wlanApps.first { it.uid == 10100 }.isEscapingHere)
        assertTrue(wlanApps.first().isEscapingHere)
    }

    @Test
    fun tracker_mapsUnroutedSocketsByIpAndHandlesCounterResetsSafely() {
        val tracker = LiveBidirectionalTrafficTracker(staleGapMs = 15_000L)
        val channels = listOf(testChannel("wlan0", "192.168.1.50"))

        val ssProc = LiveProcessTrafficEntry(
            pid = 4321,
            uid = 10555,
            processName = "com.example.browser",
            rxBytesPerSec = 1_200L,
            txBytesPerSec = 300L,
            openTcpRxBytes = 20_000L,
            openTcpTxBytes = 5_000L,
            tcpCount = 1,
            udpCount = 0,
            listenCount = 0,
            hasExternalActivity = true,
            connections = listOf(
                LiveSocketConnection(
                    proto = "tcp",
                    state = "ESTAB",
                    localAddr = "192.168.1.50",
                    localPort = 51000,
                    peerAddr = "1.1.1.1",
                    peerPort = 443,
                    rxBytes = 20_000L,
                    txBytes = 5_000L,
                    rxBytesPerSec = 1_200L,
                    txBytesPerSec = 300L,
                    isLoopbackListen = false,
                    socketKey = "tcp:4321:1"
                )
            )
        )

        val routedHigh = mapOf(
            10999 to AppTrafficSnapshot(
                uid = 10999,
                expectedInterface = "wlan0",
                totalBytes = 10_000L,
                totalPackets = 10L,
                rxBytes = 9_000L,
                txBytes = 1_000L,
                verification = AppEgressVerificationState.VERIFIED,
                breakdown = listOf(
                    AppInterfaceTraffic("wlan0", 10_000L, 10L, 100, rxBytes = 9_000L, txBytes = 1_000L)
                )
            )
        )
        tracker.update(
            processSnapshot = LiveProcessSnapshot(processes = listOf(ssProc), sampledAtMs = 1_000L),
            kernelSnapshots = routedHigh,
            channels = channels,
            expectedInterfacesByUid = mapOf(10999 to "wlan0"),
            nowMs = 1_000L
        )

        // Counter reset on 10999 (curr < prev) must clamp rate to 0 without negative values
        val routedAfterReset = mapOf(
            10999 to AppTrafficSnapshot(
                uid = 10999,
                expectedInterface = "wlan0",
                totalBytes = 500L,
                totalPackets = 1L,
                rxBytes = 400L,
                txBytes = 100L,
                verification = AppEgressVerificationState.VERIFIED,
                breakdown = listOf(
                    AppInterfaceTraffic("wlan0", 500L, 1L, 100, rxBytes = 400L, txBytes = 100L)
                )
            )
        )
        val snap = tracker.update(
            processSnapshot = LiveProcessSnapshot(processes = listOf(ssProc), sampledAtMs = 3_000L),
            kernelSnapshots = routedAfterReset,
            channels = channels,
            expectedInterfacesByUid = mapOf(10999 to "wlan0"),
            nowMs = 3_000L
        )

        val unrouted = snap.byUid.getValue(10555)
        assertEquals(LiveEscapeSeverity.NONE, unrouted.escapeSeverity)
        assertFalse(unrouted.fromKernelStats)
        assertEquals("wlan0", unrouted.primaryInterface)
        assertEquals(1_200L, unrouted.totalRxBytesPerSec)

        val resetApp = snap.byUid.getValue(10999)
        assertEquals(0L, resetApp.totalRxBytesPerSec)
        assertEquals(0L, resetApp.totalTxBytesPerSec)
        assertTrue(snap.escapingApps.isEmpty())
        assertEquals(2, snap.byInterface.getValue("wlan0").size)
    }

    @Test
    fun resolveExpectedInterfacesForStats_excludesOfflineFallbackAndKeepsFailover() {
        val channels = listOf(
            testChannel("wlan0", "192.168.1.10"),
            testChannel("rmnet_data2", "10.5.92.249")
        )
        val apps = listOf(
            AppItem(
                packageName = "com.active.app",
                appName = "Active",
                icon = null,
                uid = 10100,
                targetChannelId = "rmnet_data2",
                isSystemApp = false
            ),
            AppItem(
                packageName = "com.offline.fallback",
                appName = "Offline",
                icon = null,
                uid = 10200,
                targetChannelId = "wlan1", // offline interface
                isSystemApp = false
            ),
            AppItem(
                packageName = "com.failover.app",
                appName = "Failover",
                icon = null,
                uid = 10300,
                targetChannelId = "wlan1",
                isSystemApp = false
            )
        )
        val resolved = resolveExpectedInterfacesForStats(
            apps = apps,
            channels = channels,
            effectiveTargetsByRuleKey = mapOf(
                "com.active.app" to "rmnet_data2",
                "com.offline.fallback" to "wlan1",
                "com.failover.app" to "wlan1"
            ),
            activeFailovers = mapOf(
                // Only com.failover.app isn't keyed per-app, activeFailovers maps channel -> active channel
                // Simulate wlan1 failing over only when mapped: test offline vs failover separately below
            ),
            defaultChannelId = "default"
        )
        assertEquals(mapOf(10100 to "rmnet_data2"), resolved)

        val resolvedWithFailover = resolveExpectedInterfacesForStats(
            apps = listOf(apps[2]),
            channels = channels,
            effectiveTargetsByRuleKey = mapOf("com.failover.app" to "wlan1"),
            activeFailovers = mapOf("wlan1" to "wlan0"),
            defaultChannelId = "default"
        )
        assertEquals(mapOf(10300 to "wlan0"), resolvedWithFailover)
    }

    @Test
    fun compactLiveChannelBadgeLabel_stripsParentheticalSuffixesCleanly() {
        assertEquals("SIM 2 · 中国电信", compactLiveChannelBadgeLabel("SIM 2 · 中国电信（默认数据卡）"))
        assertEquals("WLAN · F5G", compactLiveChannelBadgeLabel("WLAN (wlan0) · F5G"))
        assertEquals("VPN · FlClash", compactLiveChannelBadgeLabel("VPN · FlClash"))
    }

    @Test
    fun tracker_ignoresOrphanZeroTxRxOnUnexpectedInterface() {
        val tracker = LiveBidirectionalTrafficTracker(staleGapMs = 15_000L)
        val channels = listOf(
            testChannel("wlan0", "192.168.1.10"),
            testChannel("rmnet_data3", "10.3.79.13")
        )
        val expected = mapOf(10405 to "rmnet_data3")

        val snap1 = mapOf(
            10405 to AppTrafficSnapshot(
                uid = 10405,
                expectedInterface = "rmnet_data3",
                totalBytes = 1_000L,
                totalPackets = 2L,
                rxBytes = 1_000L,
                txBytes = 0L,
                verification = AppEgressVerificationState.NO_TRAFFIC,
                breakdown = listOf(
                    AppInterfaceTraffic("wlan0", 1_000L, 2L, 100, rxBytes = 1_000L, txBytes = 0L, rxPackets = 2L, txPackets = 0L)
                )
            )
        )
        tracker.update(
            processSnapshot = LiveProcessSnapshot(sampledAtMs = 1_000L),
            kernelSnapshots = snap1,
            channels = channels,
            expectedInterfacesByUid = expected,
            appLabelByUid = mapOf(10405 to "WeCom"),
            nowMs = 1_000L
        )

        val snap2 = mapOf(
            10405 to AppTrafficSnapshot(
                uid = 10405,
                expectedInterface = "rmnet_data3",
                totalBytes = 6_680L,
                totalPackets = 16L,
                rxBytes = 6_680L,
                txBytes = 0L,
                verification = AppEgressVerificationState.NO_TRAFFIC,
                breakdown = listOf(
                    AppInterfaceTraffic("wlan0", 6_680L, 16L, 100, rxBytes = 6_680L, txBytes = 0L, rxPackets = 16L, txPackets = 0L)
                )
            )
        )
        val result = tracker.update(
            processSnapshot = LiveProcessSnapshot(sampledAtMs = 3_000L),
            kernelSnapshots = snap2,
            channels = channels,
            expectedInterfacesByUid = expected,
            appLabelByUid = mapOf(10405 to "WeCom"),
            nowMs = 3_000L
        )

        val wecom = result.byUid.getValue(10405)
        assertEquals(LiveEscapeSeverity.NONE, wecom.escapeSeverity)
        assertEquals(0L, wecom.escapeRxBytesPerSec)
        assertEquals(0L, wecom.escapeTxBytesPerSec)
        assertTrue(result.escapingApps.isEmpty())
        assertTrue(result.byInterface["wlan0"].orEmpty().none { it.uid == 10405 })
    }
}
