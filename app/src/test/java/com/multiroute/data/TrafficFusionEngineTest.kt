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
        assertEquals(emptyList<Int>(), com.multiroute.ui.traffic.selectTrendAxisIndices(0))
        assertEquals(listOf(0), com.multiroute.ui.traffic.selectTrendAxisIndices(1))
        assertEquals(listOf(0, 1, 2, 3, 4, 5, 6), com.multiroute.ui.traffic.selectTrendAxisIndices(7))
        assertEquals(listOf(0, 3, 6, 9, 11), com.multiroute.ui.traffic.selectTrendAxisIndices(12))
        val d30 = com.multiroute.ui.traffic.selectTrendAxisIndices(30)
        assertTrue(d30.size <= 5)
        assertEquals(0, d30.first())
        assertEquals(29, d30.last())
    }

    @Test
    fun computeStaggeredBarProgress_staggersMonotonicallyAndClamps() {
        assertEquals(0.4f, com.multiroute.ui.traffic.computeStaggeredBarProgress(0.4f, 0, 1), 1e-4f)
        assertEquals(0f, com.multiroute.ui.traffic.computeStaggeredBarProgress(0f, 0, 12), 1e-4f)
        assertEquals(1f, com.multiroute.ui.traffic.computeStaggeredBarProgress(1f, 11, 12), 1e-4f)

        val pFirst = com.multiroute.ui.traffic.computeStaggeredBarProgress(0.5f, 0, 12)
        val pMid = com.multiroute.ui.traffic.computeStaggeredBarProgress(0.5f, 6, 12)
        val pLast = com.multiroute.ui.traffic.computeStaggeredBarProgress(0.5f, 11, 12)
        assertTrue(pFirst > pMid)
        assertTrue(pMid > pLast)
    }

    @Test
    fun selectSteppedChartScale_respectsFloorProgressesCleanlyAndPassesThroughOverflow() {
        val kb = 1024L
        val mb = 1024L * kb
        val gb = 1024L * mb
        assertEquals(32L * kb, com.multiroute.ui.traffic.selectSteppedChartScale(0L, 32L * kb))
        assertEquals(64L * kb, com.multiroute.ui.traffic.selectSteppedChartScale(40L * kb, 32L * kb))
        assertEquals(2L * mb, com.multiroute.ui.traffic.selectSteppedChartScale(1200L * kb, 32L * kb))
        assertEquals(20L * mb, com.multiroute.ui.traffic.selectSteppedChartScale(12L * mb, 32L * kb))
        assertEquals(1L * gb, com.multiroute.ui.traffic.selectSteppedChartScale(600L * mb, 32L * kb))
        val huge = 20L * 1024L * gb
        assertEquals(huge, com.multiroute.ui.traffic.selectSteppedChartScale(huge, 32L * kb))
    }

    @Test
    fun formatChartScaleLabel_trimsRedundantTrailingZerosAndKeepsFractions() {
        val kb = 1024L
        val mb = 1024L * kb
        val gb = 1024L * mb
        assertEquals("64 KB/s", com.multiroute.ui.traffic.formatChartScaleLabel(64L * kb, isSpeed = true))
        assertEquals("10 MB/s", com.multiroute.ui.traffic.formatChartScaleLabel(10L * mb, isSpeed = true))
        assertEquals("1 GB", com.multiroute.ui.traffic.formatChartScaleLabel(1L * gb, isSpeed = false))
        assertEquals("1.5 MB/s", com.multiroute.ui.traffic.formatChartScaleLabel(1536L * kb, isSpeed = true))
    }

    @Test
    fun computeMonotoneTangents_preventsOvershootAtPlateausAndExtrema() {
        val xs = floatArrayOf(0f, 10f, 20f, 30f)
        val ys = floatArrayOf(0f, 100f, 100f, 0f)
        val tangents = com.multiroute.ui.traffic.computeMonotoneTangents(xs, ys)
        assertEquals(0f, tangents[1], 1e-4f)
        assertEquals(0f, tangents[2], 1e-4f)
        for (i in 0 until xs.size - 1) {
            val third = (xs[i + 1] - xs[i]) / 3f
            val c1y = ys[i] + tangents[i] * third
            val c2y = ys[i + 1] - tangents[i + 1] * third
            val minY = minOf(ys[i], ys[i + 1])
            val maxY = maxOf(ys[i], ys[i + 1])
            assertTrue("c1y=$c1y out of [$minY, $maxY]", c1y in minY..maxY)
            assertTrue("c2y=$c2y out of [$minY, $maxY]", c2y in minY..maxY)
        }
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

    @Test
    fun fuse_keepsPerSimBillingCycleUsageInvariantAcrossTimeRangesAndSupportsDualSimStartDays() {
        val today = LocalDate.of(2026, 12, 18)
        val zone = ZoneId.of("UTC")
        fun epochOn(date: LocalDate) = date.atTime(10, 0).atZone(zone).toEpochSecond()

        val wifiIdentity = NetStatsNetworkIdentity(NetStatsTransport.WIFI, wifiSsid = "F5G", activeInterface = "wlan0")
        val sim1Identity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 1, activeInterface = "rmnet_data0")
        val sim2Identity = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 2, activeInterface = "rmnet_data1")

        val netStats = NetStatsParseResult(
            buckets = listOf(
                // Wi-Fi today
                NetStatsUidBucket(10315, wifiIdentity, true, epochOn(today), 4_000L, 4L, 1_000L, 1L),
                // SIM 1 (billing start day = 1 -> 2026-12-01..12-18): 1000 (Nov 30, excluded) + 2000 (Dec 5) + 3000 (Dec 13) + 500 (Dec 18) = 5500
                NetStatsUidBucket(10315, sim1Identity, true, epochOn(LocalDate.of(2026, 11, 30)), 900L, 1L, 100L, 1L),
                NetStatsUidBucket(10315, sim1Identity, true, epochOn(LocalDate.of(2026, 12, 5)), 1_500L, 1L, 500L, 1L),
                NetStatsUidBucket(10315, sim1Identity, true, epochOn(LocalDate.of(2026, 12, 13)), 2_500L, 2L, 500L, 1L),
                NetStatsUidBucket(10315, sim1Identity, true, epochOn(today), 400L, 1L, 100L, 1L),
                // SIM 2 (billing start day = 15 -> 2026-12-15..12-18): 4000 (Dec 10, excluded) + 6000 (Dec 15) + 1200 (Dec 18) = 7200
                NetStatsUidBucket(10315, sim2Identity, true, epochOn(LocalDate.of(2026, 12, 10)), 3_000L, 3L, 1_000L, 1L),
                NetStatsUidBucket(10315, sim2Identity, true, epochOn(LocalDate.of(2026, 12, 15)), 5_000L, 5L, 1_000L, 1L),
                NetStatsUidBucket(10315, sim2Identity, true, epochOn(today), 1_000L, 1L, 200L, 1L)
            )
        )

        val liveChannels = listOf(
            TrafficLiveChannelDescriptor("wlan0", "wlan0", "WLAN · F5G", "WLAN", ssid = "F5G"),
            TrafficLiveChannelDescriptor("sim:slot0", "rmnet_data0", "SIM 1", "cellular", simSlotIndex = 1, simSubId = 1),
            TrafficLiveChannelDescriptor("sim:slot1", "rmnet_data1", "SIM 2", "cellular", simSlotIndex = 2, simSubId = 2)
        )
        val quotas = mapOf(
            SimTrafficQuotaPolicy.DEFAULT_KEY to SimTrafficQuota(billingStartDay = 10),
            "sim:slot0" to SimTrafficQuota(billingStartDay = 1, monthlyQuotaMb = 100L),
            "sim:slot1" to SimTrafficQuota(billingStartDay = 15, monthlyQuotaMb = 200L)
        )

        for (range in listOf(TrafficTimeRange.TODAY, TrafficTimeRange.DAYS_7, TrafficTimeRange.BILLING_CYCLE)) {
            val snapshot = TrafficFusionEngine.fuse(
                range = range,
                netStats = netStats,
                historyState = TrafficHistoryState(),
                liveChannels = liveChannels,
                today = today,
                billingCycleStartDay = 10,
                simQuotas = quotas,
                zoneId = zone
            )
            val sim1 = snapshot.physicalChannels.first { it.key == "sim:slot0" }
            val sim2 = snapshot.physicalChannels.first { it.key == "sim:slot1" }
            val wifi = snapshot.physicalChannels.first { it.key == "wlan0" }

            assertEquals("SIM 1 cycle usage must stay invariant on $range", 5_500L, sim1.billingCycleUsageBytes)
            assertEquals("SIM 2 cycle usage must stay invariant on $range", 7_200L, sim2.billingCycleUsageBytes)
            assertEquals(null, wifi.billingCycleUsageBytes)

            when (range) {
                TrafficTimeRange.TODAY -> {
                    assertEquals(500L, sim1.totalBytes)
                    assertEquals(1_200L, sim2.totalBytes)
                }
                TrafficTimeRange.DAYS_7 -> {
                    assertEquals(3_500L, sim1.totalBytes)
                    assertEquals(7_200L, sim2.totalBytes)
                }
                TrafficTimeRange.BILLING_CYCLE -> {
                    // Default cycle start day = 10 -> Dec 10..18
                    assertEquals(3_500L, sim1.totalBytes)
                    assertEquals(11_200L, sim2.totalBytes)
                }
                else -> Unit
            }
        }
    }

    @Test
    fun fuse_computesPerSimBillingCycleUsageInHistoryFallbackWithMonthRollover() {
        val today = LocalDate.of(2026, 12, 10)
        val historyState = TrafficHistoryState().apply {
            channelMeta["sim:slot0"] = ChannelTrafficMeta("sim:slot0", "rmnet_data0", "SIM 1", "cellular")
            channelMeta["sim:slot1"] = ChannelTrafficMeta("sim:slot1", "rmnet_data1", "SIM 2", "cellular")
            // SIM 1 startDay = 1 -> Dec 1..10 (Nov 20 excluded, Dec 2 included, Dec 10 included)
            // SIM 2 startDay = 15 -> Nov 15..Dec 10 (Nov 10 excluded, Nov 20 included, Dec 2 included, Dec 10 included)
            channelDaily["2026-11-10"] = linkedMapOf(
                "sim:slot1" to ChannelByteTotal(9_000L, 1_000L)
            )
            channelDaily["2026-11-20"] = linkedMapOf(
                "sim:slot0" to ChannelByteTotal(8_000L, 1_000L),
                "sim:slot1" to ChannelByteTotal(4_000L, 500L)
            )
            channelDaily["2026-12-02"] = linkedMapOf(
                "sim:slot0" to ChannelByteTotal(2_000L, 300L),
                "sim:slot1" to ChannelByteTotal(1_000L, 200L)
            )
            channelDaily["2026-12-10"] = linkedMapOf(
                "sim:slot0" to ChannelByteTotal(500L, 100L),
                "sim:slot1" to ChannelByteTotal(300L, 100L)
            )
        }
        val quotas = mapOf(
            "sim:slot0" to SimTrafficQuota(billingStartDay = 1, monthlyQuotaMb = 100L),
            "sim:slot1" to SimTrafficQuota(billingStartDay = 15, monthlyQuotaMb = 100L)
        )
        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.TODAY,
            netStats = NetStatsParseResult(),
            historyState = historyState,
            today = today,
            simQuotas = quotas
        )
        val sim1 = snapshot.physicalChannels.first { it.key == "sim:slot0" }
        val sim2 = snapshot.physicalChannels.first { it.key == "sim:slot1" }
        assertEquals(600L, sim1.totalBytes)
        assertEquals(400L, sim2.totalBytes)
        assertEquals(2_900L, sim1.billingCycleUsageBytes)
        assertEquals(6_100L, sim2.billingCycleUsageBytes)
    }

    @Test
    fun customDateRange_normalizesAndComputesPresetsIncludingMonthEndClamping() {
        val today = LocalDate.of(2026, 3, 15)
        val clamped = CustomDateRange.normalized(
            a = LocalDate.of(2026, 4, 1),
            b = LocalDate.of(2026, 3, 10),
            maxDate = today
        )
        assertEquals(LocalDate.of(2026, 3, 10), clamped.startDate)
        assertEquals(today, clamped.endDate)
        assertEquals(6L, clamped.dayCount)

        val yesterday = CustomDateRange.yesterday(today)
        assertEquals(LocalDate.of(2026, 3, 14), yesterday.startDate)
        assertEquals(LocalDate.of(2026, 3, 14), yesterday.endDate)
        assertTrue(yesterday.isSingleDay)
        assertEquals("2026-03-14", yesterday.csvTag())

        val lastMonth = CustomDateRange.previousMonth(today)
        assertEquals(LocalDate.of(2026, 2, 1), lastMonth.startDate)
        assertEquals(LocalDate.of(2026, 2, 28), lastMonth.endDate)

        // Billing day 31 in March 2026: current cycle started Feb 28 -> previous cycle was Jan 31..Feb 27
        val prevCycle31 = CustomDateRange.previousBillingCycle(today, billingStartDay = 31)
        assertEquals(LocalDate.of(2026, 1, 31), prevCycle31.startDate)
        assertEquals(LocalDate.of(2026, 2, 27), prevCycle31.endDate)
    }

    @Test
    fun fuse_singleDayCustomRangeProducesHourlyTrendAndExcludesToday() {
        val today = LocalDate.of(2026, 12, 18)
        val yesterday = today.minusDays(1L)
        val zone = ZoneId.of("UTC")
        val epochYesterday14 = yesterday.atTime(14, 0).atZone(zone).toEpochSecond()
        val epochToday10 = today.atTime(10, 0).atZone(zone).toEpochSecond()

        val wifiId = NetStatsNetworkIdentity(NetStatsTransport.WIFI, wifiSsid = "F5G", activeInterface = "wlan0")
        val netStats = NetStatsParseResult(
            buckets = listOf(
                NetStatsUidBucket(10315, wifiId, true, epochYesterday14, 4_000L, 4L, 1_000L, 1L),
                NetStatsUidBucket(10315, wifiId, true, epochToday10, 99_000L, 9L, 9_000L, 1L)
            )
        )
        val historyState = TrafficHistoryState().apply {
            channelMeta["vpn:tailscale"] = ChannelTrafficMeta("vpn:tailscale", "tun0", "VPN", "vpn")
            channelDaily[yesterday.toString()] = linkedMapOf("vpn:tailscale" to ChannelByteTotal(2_000L, 500L))
            channelDaily[today.toString()] = linkedMapOf("vpn:tailscale" to ChannelByteTotal(80_000L, 10_000L))
            channelHourly["${yesterday}T14"] = linkedMapOf("vpn:tailscale" to ChannelByteTotal(2_000L, 500L))
        }
        val liveChannels = listOf(
            TrafficLiveChannelDescriptor("wlan0", "wlan0", "WLAN", "WLAN", ssid = "F5G")
        )

        val snapshot = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.CUSTOM,
            netStats = netStats,
            historyState = historyState,
            liveChannels = liveChannels,
            today = today,
            customRange = CustomDateRange(yesterday, yesterday),
            zoneId = zone
        )

        assertEquals(5_000L, snapshot.totalPhysicalBytes)
        assertEquals(2_500L, snapshot.totalVpnRxBytes + snapshot.totalVpnTxBytes)
        assertEquals(12, snapshot.overallTrend.size)
        assertEquals(5_000L, snapshot.overallTrend.first { it.label == "14:00" }.totalBytes)
        assertEquals(2_500L, snapshot.channelTrends.getValue("vpn:tailscale").first { it.label == "14:00" }.totalBytes)

        val csv = TrafficCsvExporter.export(snapshot)
        assertTrue(csv.contains("CHANNEL,2026-12-17,wlan0,"))
    }

    @Test
    fun fuse_longCustomRangeAggregatesWeeklyBucketsAndKeepsSimCycleQuotaInvariant() {
        val today = LocalDate.of(2026, 12, 18)
        val start = today.minusDays(59L) // 60 days -> 9 weekly buckets (8*7 + 4)
        val zone = ZoneId.of("UTC")
        val simId = NetStatsNetworkIdentity(NetStatsTransport.MOBILE, subId = 1, activeInterface = "rmnet_data0")

        val buckets = (0L until 60L).map { offset ->
            val d = start.plusDays(offset)
            NetStatsUidBucket(
                uid = 10315,
                identity = simId,
                isForeground = true,
                startEpochSec = d.atTime(10, 0).atZone(zone).toEpochSecond(),
                rxBytes = 1_000L,
                rxPackets = 1L,
                txBytes = 0L,
                txPackets = 0L
            )
        }
        val liveChannels = listOf(
            TrafficLiveChannelDescriptor("sim:slot0", "rmnet_data0", "SIM 1", "cellular", simSlotIndex = 1, simSubId = 1)
        )
        val quotas = mapOf(
            "sim:slot0" to SimTrafficQuota(billingStartDay = 1, monthlyQuotaMb = 100L)
        )

        val snapshot60d = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.CUSTOM,
            netStats = NetStatsParseResult(buckets = buckets),
            historyState = TrafficHistoryState(),
            liveChannels = liveChannels,
            today = today,
            simQuotas = quotas,
            customRange = CustomDateRange(start, today),
            zoneId = zone
        )
        assertEquals(9, snapshot60d.overallTrend.size)
        assertEquals(60_000L, snapshot60d.overallTrend.sumOf { it.totalBytes })
        assertTrue(snapshot60d.overallTrend.first().label.contains("–"))

        // Viewing a past-month range must still report current billing-cycle SIM quota usage (Dec 1..18 = 18 * 1000)
        val lastMonth = CustomDateRange.previousMonth(today)
        val snapshotPastMonth = TrafficFusionEngine.fuse(
            range = TrafficTimeRange.CUSTOM,
            netStats = NetStatsParseResult(buckets = buckets),
            historyState = TrafficHistoryState(),
            liveChannels = liveChannels,
            today = today,
            simQuotas = quotas,
            customRange = lastMonth,
            zoneId = zone
        )
        val sim1Past = snapshotPastMonth.physicalChannels.first { it.key == "sim:slot0" }
        assertEquals(30_000L, sim1Past.totalBytes)
        assertEquals(18_000L, sim1Past.billingCycleUsageBytes)

        val csv = TrafficCsvExporter.export(snapshotPastMonth)
        assertTrue(csv.contains("CHANNEL,2026-11-01..2026-11-30,sim:slot0,"))
    }
}
