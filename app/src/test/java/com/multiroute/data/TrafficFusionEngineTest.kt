package com.multiroute.data

import com.multiroute.util.NetStatsNetworkIdentity
import com.multiroute.util.NetStatsParseResult
import com.multiroute.util.NetStatsParser
import com.multiroute.util.NetStatsTransport
import com.multiroute.util.NetStatsUidBucket
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class TrafficFusionEngineTest {

    @Test
    fun fusesNetStatsAndHistoryWithoutDoubleCountingAndSupportsCrossQueries() {
        val today = LocalDate.of(2026, 12, 17)
        val zone = ZoneId.of("UTC")
        val epoch10 = today.atTime(10, 0).atZone(zone).toEpochSecond()

        val wifiIdentity = NetStatsNetworkIdentity(NetStatsTransport.WIFI, wifiSsid = "F5G", activeInterface = "wlan0")
        val simIdentity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 3, activeInterface = "rmnet_data4")
        val netStats = NetStatsParseResult(
            activeInterfaceByIdentityKey = mapOf(
                wifiIdentity.identityKey() to "wlan0",
                simIdentity.identityKey() to "rmnet_data4"
            ),
            buckets = listOf(
                NetStatsUidBucket(10315, wifiIdentity, isForeground = true, startEpochSec = epoch10, rxBytes = 6_000L, rxPackets = 6L, txBytes = 1_000L, txPackets = 2L),
                NetStatsUidBucket(10315, simIdentity, isForeground = false, startEpochSec = epoch10, rxBytes = 2_000L, rxPackets = 2L, txBytes = 500L, txPackets = 1L),
                NetStatsUidBucket(10568, wifiIdentity, isForeground = true, startEpochSec = epoch10, rxBytes = 3_000L, rxPackets = 3L, txBytes = 500L, txPackets = 1L)
            )
        )

        val historyState = TrafficHistoryState().apply {
            channelMeta["wlan0"] = ChannelTrafficMeta("wlan0", "wlan0", "WLAN (wlan0)", "WLAN")
            channelMeta["vpn:com.tailscale.ipn"] = ChannelTrafficMeta("vpn:com.tailscale.ipn", "tun1", "VPN · Tailscale", "vpn")
            channelMeta["hotspot:wlan2"] = ChannelTrafficMeta("hotspot:wlan2", "wlan2", "Hotspot", "hotspot")
            channelDaily[today.toString()] = linkedMapOf(
                "wlan0" to ChannelByteTotal(99_999L, 99_999L), // ignored because NetStats provides physical
                "vpn:com.tailscale.ipn" to ChannelByteTotal(3_000L, 500L),
                "hotspot:wlan2" to ChannelByteTotal(1_200L, 300L)
            )
            appMeta["com.carriez.flutter_hbb"] = AppTrafficMeta("com.carriez.flutter_hbb", 10568, "RustDesk")
            appDaily[today.toString()] = linkedMapOf(
                "com.carriez.flutter_hbb" to linkedMapOf(
                    "vpn:com.tailscale.ipn" to AppByteTotal(3_500L, 4L, rxBytes = 3_000L, txBytes = 500L)
                )
            )
        }

        val liveChannels = listOf(
            TrafficLiveChannelDescriptor("wlan0", "wlan0", "WLAN · F5G", "WLAN", ssid = "F5G"),
            TrafficLiveChannelDescriptor("sim:slot0", "rmnet_data4", "SIM 1 · Telecom", "cellular", simSubId = 3),
            TrafficLiveChannelDescriptor("vpn:com.tailscale.ipn", "tun1", "VPN · Tailscale", "vpn")
        )
        val appDescs = mapOf(
            10315 to TrafficAppDescriptor("com.tencent.mm", 10315, "WeChat"),
            10568 to TrafficAppDescriptor("com.carriez.flutter_hbb", 10568, "RustDesk")
        )

        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = netStats,
            historyState = historyState,
            liveChannels = liveChannels,
            appDescriptorsByUid = appDescs,
            today = today,
            zoneId = zone
        )

        assertTrue(snapshot.usedSystemNetStats)
        // Physical total = wlan0 (7000 + 3500) + sim (2500) = 13000 (no VPN/hotspot double-counting)
        assertEquals(11_000L, snapshot.totalPhysicalRxBytes)
        assertEquals(2_000L, snapshot.totalPhysicalTxBytes)
        assertEquals(3_000L, snapshot.totalVpnRxBytes)
        assertEquals(500L, snapshot.totalVpnTxBytes)
        assertEquals(1_200L, snapshot.totalHotspotRxBytes)
        assertEquals(300L, snapshot.totalHotspotTxBytes)

        // Cross-query: Channel -> Apps
        val wifiApps = snapshot.appsByChannel.getValue("wlan0")
        assertEquals(2, wifiApps.size)
        assertEquals(10315, wifiApps[0].uid)
        assertEquals(7_000L, wifiApps[0].totalBytes)

        // Cross-query: App -> Channels (RustDesk has wlan0 + VPN Tailscale, app total stays 3500)
        val rustDesk = snapshot.apps.first { it.uid == 10568 }
        assertEquals(3_500L, rustDesk.totalBytes)
        assertEquals(2, rustDesk.channels.size)

        // 12 two-hour trend slots for TODAY
        assertEquals(12, snapshot.overallTrend.size)
        assertEquals(13_000L, snapshot.overallTrend.first { it.label == "10:00" }.totalBytes)

        // CSV export contains UTF-8 BOM and escaped rows
        val csv = TrafficCsvExporter.export(snapshot)
        assertTrue(csv.startsWith("\uFEFFSection,Range,Key,Name"))
        assertTrue(csv.contains("CHANNEL,TODAY,wlan0,WLAN · F5G,PHYSICAL"))
        assertTrue(csv.contains("APP,TODAY,com.tencent.mm,WeChat"))
    }

    @Test
    fun fallsBackToHistoryWhenNetStatsIsEmpty() {
        val today = LocalDate.of(2026, 12, 17)
        val historyState = TrafficHistoryState().apply {
            channelMeta["wlan0"] = ChannelTrafficMeta("wlan0", "wlan0", "WLAN (wlan0)", "WLAN")
            channelDaily[today.toString()] = linkedMapOf("wlan0" to ChannelByteTotal(5_000L, 1_000L))
        }
        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = NetStatsParseResult(),
            historyState = historyState,
            today = today
        )
        assertFalse(snapshot.usedSystemNetStats)
        assertEquals(5_000L, snapshot.totalPhysicalRxBytes)
        assertEquals(1_000L, snapshot.totalPhysicalTxBytes)
    }

    @Test
    fun filterUniqueSingleOwnerDescriptors_excludesSystemAndSharedUids() {
        val raw = listOf(
            TrafficAppDescriptor("com.xiaomi.mtb", 1000, "鲁班(MTB)"),
            TrafficAppDescriptor("com.example.shared1", 10500, "Shared A"),
            TrafficAppDescriptor("com.example.shared2", 10500, "Shared B"),
            TrafficAppDescriptor("com.tencent.mm", 10315, "WeChat")
        )
        val filtered = TrafficFusionEngine.filterUniqueSingleOwnerDescriptors(raw)
        assertEquals(setOf(10315), filtered.keys)
        assertEquals("WeChat", filtered[10315]?.label)
    }

    @Test
    fun fuse_coalescesStaleSharedUidHistoryUnderResolvedSystemDescriptor() {
        val today = LocalDate.of(2026, 12, 17)
        val zone = ZoneId.of("Asia/Shanghai")
        val epoch = today.atTime(12, 0).atZone(zone).toEpochSecond()
        val netStats = NetStatsParseResult(
            buckets = listOf(
                NetStatsUidBucket(
                    uid = 1000,
                    identity = NetStatsNetworkIdentity(NetStatsTransport.WIFI, wifiSsid = "F5G", activeInterface = "wlan0"),
                    isForeground = false,
                    startEpochSec = epoch,
                    rxBytes = 8_000L,
                    rxPackets = 8L,
                    txBytes = 2_000L,
                    txPackets = 2L
                )
            )
        )
        val historyState = TrafficHistoryState().apply {
            appMeta["com.xiaomi.mtb"] = AppTrafficMeta("com.xiaomi.mtb", 1000, "鲁班(MTB)")
            appDaily[today.toString()] = linkedMapOf(
                "com.xiaomi.mtb" to linkedMapOf("tun0" to AppByteTotal(bytes = 600L, packets = 6L, rxBytes = 500L, txBytes = 100L))
            )
        }
        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = netStats,
            historyState = historyState,
            appDescriptorsByUid = mapOf(
                1000 to TrafficAppDescriptor("uid:1000", 1000, "Android 系统")
            ),
            today = today,
            zoneId = zone
        )
        assertEquals(1, snapshot.apps.size)
        val sysApp = snapshot.apps.first()
        assertEquals("uid:1000", sysApp.appKey)
        assertEquals("Android 系统", sysApp.label)
        assertEquals(10_000L, sysApp.totalBytes)
    }

    @Test
    fun fuse_separatesNetStatsVpnFromPhysicalTotalsWithoutDoubleCountingApps() {
        val today = LocalDate.of(2026, 12, 17)
        val zone = ZoneId.of("Asia/Shanghai")
        val epoch = today.atTime(14, 0).atZone(zone).toEpochSecond()
        val netStats = NetStatsParseResult(
            buckets = listOf(
                NetStatsUidBucket(
                    uid = 10576,
                    identity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 2, activeInterface = "rmnet_data3"),
                    isForeground = true,
                    startEpochSec = epoch,
                    rxBytes = 10_000L,
                    rxPackets = 10L,
                    txBytes = 2_000L,
                    txPackets = 2L
                ),
                NetStatsUidBucket(
                    uid = 10576,
                    identity = NetStatsNetworkIdentity(NetStatsTransport.VPN, activeInterface = "tun0"),
                    isForeground = true,
                    startEpochSec = epoch,
                    rxBytes = 9_500L,
                    rxPackets = 10L,
                    txBytes = 1_800L,
                    txPackets = 2L
                )
            )
        )
        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = netStats,
            historyState = TrafficHistoryState(),
            liveChannels = listOf(
                TrafficLiveChannelDescriptor("sim2", "rmnet_data3", "SIM 2 · 中国电信", "cellular", simSubId = 2),
                TrafficLiveChannelDescriptor("vpn:FlClash", "tun0", "FlClash", "vpn")
            ),
            appDescriptorsByUid = mapOf(10576 to TrafficAppDescriptor("com.happyelements.silverpalace", 10576, "白银之城")),
            today = today,
            zoneId = zone
        )
        // Physical total must NOT include VPN bucket
        assertEquals(10_000L, snapshot.totalPhysicalRxBytes)
        assertEquals(2_000L, snapshot.totalPhysicalTxBytes)
        // Virtual VPN channel must carry the VPN bucket
        assertEquals(9_500L, snapshot.totalVpnRxBytes)
        assertEquals(1_800L, snapshot.totalVpnTxBytes)
        assertEquals(1, snapshot.physicalChannels.size)
        assertEquals(1, snapshot.virtualChannels.size)
        assertEquals("FlClash", snapshot.virtualChannels.first().label)
        // App total must NOT double count physical + VPN
        val app = snapshot.apps.single()
        assertEquals(12_000L, app.totalBytes)
        // Physical channel should sort first in channelsForApp
        assertEquals(ChannelCategory.PHYSICAL, app.channels.first().category)
    }

    @Test
    fun selectTrendAxisIndices_keepsSparseAnchorsWithoutClipping() {
        assertEquals(emptyList<Int>(), com.multiroute.ui.main.selectTrendAxisIndices(0))
        assertEquals(listOf(0), com.multiroute.ui.main.selectTrendAxisIndices(1))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), com.multiroute.ui.main.selectTrendAxisIndices(7))
        assertEquals(listOf(0, 3, 6, 9, 11), com.multiroute.ui.main.selectTrendAxisIndices(12))
        val d30 = com.multiroute.ui.main.selectTrendAxisIndices(30)
        assertTrue(d30.size <= 5)
        assertEquals(0, d30.first())
        assertEquals(29, d30.last())
    }

    @Test
    fun computeStaggeredBarProgress_staggersMonotonicallyAndClamps() {
        assertEquals(0.4f, com.multiroute.ui.main.computeStaggeredBarProgress(0.4f, 0, 1), 1e-4f)
        assertEquals(0f, com.multiroute.ui.main.computeStaggeredBarProgress(0f, 0, 12), 1e-4f)
        assertEquals(1f, com.multiroute.ui.main.computeStaggeredBarProgress(1f, 11, 12), 1e-4f)

        val pFirst = com.multiroute.ui.main.computeStaggeredBarProgress(0.5f, 0, 12)
        val pMid = com.multiroute.ui.main.computeStaggeredBarProgress(0.5f, 6, 12)
        val pLast = com.multiroute.ui.main.computeStaggeredBarProgress(0.5f, 11, 12)
        assertTrue(pFirst > pMid)
        assertTrue(pMid > pLast)
    }

    @Test
    fun fuse_mapsUidTetheringToHotspotChannelWithoutDoubleCountingPhysicalOrApps() {
        val today = LocalDate.of(2026, 12, 17)
        val zone = ZoneId.of("Asia/Shanghai")
        val epoch = today.atTime(10, 0).atZone(zone).toEpochSecond()
        val netStats = NetStatsParseResult(
            buckets = listOf(
                NetStatsUidBucket(
                    uid = NetStatsParser.UID_TETHERING,
                    identity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 2, activeInterface = "rmnet_data3"),
                    isForeground = false,
                    startEpochSec = epoch,
                    rxBytes = 50_000L,
                    rxPackets = 40L,
                    txBytes = 10_000L,
                    txPackets = 15L
                ),
                NetStatsUidBucket(
                    uid = NetStatsParser.UID_REMOVED,
                    identity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 2, activeInterface = "rmnet_data3"),
                    isForeground = false,
                    startEpochSec = epoch,
                    rxBytes = 20_000L,
                    rxPackets = 20L,
                    txBytes = 5_000L,
                    txPackets = 5L
                )
            )
        )
        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = netStats,
            historyState = TrafficHistoryState(),
            appDescriptorsByUid = mapOf(
                NetStatsParser.UID_TETHERING to TrafficAppDescriptor("uid:-5", NetStatsParser.UID_TETHERING, "热点共享转发"),
                NetStatsParser.UID_REMOVED to TrafficAppDescriptor("uid:-4", NetStatsParser.UID_REMOVED, "已卸载应用")
            ),
            today = today,
            zoneId = zone,
            hotspotFallbackLabel = "热点转发"
        )
        assertEquals(70_000L, snapshot.totalPhysicalRxBytes)
        assertEquals(15_000L, snapshot.totalPhysicalTxBytes)
        assertEquals(50_000L, snapshot.totalHotspotRxBytes)
        assertEquals(10_000L, snapshot.totalHotspotTxBytes)
        assertEquals(1, snapshot.virtualChannels.size)
        assertEquals(ChannelCategory.HOTSPOT, snapshot.virtualChannels.first().category)
        assertEquals(2, snapshot.apps.size)
        val tetheringApp = snapshot.apps.first { it.uid == NetStatsParser.UID_TETHERING }
        assertEquals(60_000L, tetheringApp.totalBytes)
    }
}
