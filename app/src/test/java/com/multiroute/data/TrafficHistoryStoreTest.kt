package com.multiroute.data

import com.multiroute.util.InterfaceByteCounters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TrafficHistoryStoreTest {
    @Test fun partialFirstSampleAfterRebootInvalidatesBothBaselinesAcrossReload() {
        val day = LocalDate.of(2026, 1, 1)
        val proc = mapOf("wlan0" to InterfaceByteCounters(100, 0))
        val apps = mapOf(10250 to mapOf("wlan0" to (1L to 100L)))
        for (appFirst in listOf(true, false)) {
            val state = TrafficHistoryState()
            TrafficHistoryLedger.recordSnapshot(state, proc, apps, 1, day)
            TrafficHistoryLedger.recordSnapshot(state, if (appFirst) emptyMap() else proc,
                if (appFirst) apps else emptyMap(), 2, day)
            val restored = TrafficHistoryCodec.decode(TrafficHistoryCodec.encode(state), strict = true)
            TrafficHistoryLedger.recordSnapshot(restored, proc, apps, 2, day)
            val summary = TrafficHistoryQuery.querySummary(restored, TrafficTimeRange.TODAY, day)
            assertEquals(100L, summary.totalChannelRxBytes)
            assertEquals(200L, summary.totalAppOutboundBytes)
        }
    }


    @Test
    fun initialProcBaselineDoesNotDumpPreExistingBytesAndHandlesResetsAndReboots() {
        val state = TrafficHistoryState()
        val day1 = LocalDate.of(2026, 11, 28)

        // 1. First baseline: 10000 RX / 2000 TX already on wlan0 -> should NOT count into Today
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(10_000L, 2_000L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (10L to 1500L))),
            bootCount = 10,
            today = day1,
            nowMs = 1000L,
            channelMetaByIface = mapOf("wlan0" to ChannelTrafficMeta("wlan0", "wlan0", "WLAN (wlan0)", "WLAN")),
            appMetaByUid = mapOf(10250 to AppTrafficMeta("com.example", 10250, "Example"))
        )
        var summary = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(0L, summary.totalChannelRxBytes)
        assertEquals(0L, summary.totalChannelTxBytes)
        assertEquals(1500L, summary.totalAppOutboundBytes)

        // 2. Same-boot delta: wlan0 grows +3000 RX / +500 TX
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(13_000L, 2_500L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (14L to 2000L))),
            bootCount = 10,
            today = day1,
            nowMs = 2000L
        )
        summary = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(3_000L, summary.totalChannelRxBytes)
        assertEquals(500L, summary.totalChannelTxBytes)
        assertEquals(2_000L, summary.totalAppOutboundBytes)

        // 3. Interface/chain counter reset within same boot (curr < prev)
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(1_000L, 200L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (2L to 400L))),
            bootCount = 10,
            today = day1,
            nowMs = 3000L
        )
        summary = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(4_000L, summary.totalChannelRxBytes)
        assertEquals(700L, summary.totalChannelTxBytes)
        assertEquals(2_400L, summary.totalAppOutboundBytes)

        // 4. Reboot (bootCount 10 -> 11) on next day: full new boot counters credited to day2
        val day2 = day1.plusDays(1)
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(5_000L, 1_000L)),
            appCounters = emptyMap(),
            bootCount = 11,
            today = day2,
            nowMs = 4000L
        )
        val today2 = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.TODAY, day2)
        assertEquals(5_000L, today2.totalChannelRxBytes)
        assertEquals(1_000L, today2.totalChannelTxBytes)

        val week = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.DAYS_7, day2)
        assertEquals(9_000L, week.totalChannelRxBytes)
        assertEquals(1_700L, week.totalChannelTxBytes)
        assertEquals(7, week.dailyTotals.size)
        assertEquals(day1.toString(), week.dailyTotals[5].date)
        assertEquals(day2.toString(), week.dailyTotals[6].date)
    }

    @Test
    fun jsonRoundTripPruningAndClearHistoryWorkCorrectly() {
        val state = TrafficHistoryState()
        val oldDay = LocalDate.of(2026, 8, 1)
        val currentDay = LocalDate.of(2026, 11, 29)

        state.channelDaily[oldDay.toString()] = linkedMapOf("wlan0" to ChannelByteTotal(999L, 999L))
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(100L, 50L), "lo" to InterfaceByteCounters(999L, 999L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (3L to 600L))),
            bootCount = 5,
            today = currentDay,
            nowMs = 5000L
        )
        assertFalse(state.channelDaily.containsKey(oldDay.toString()))
        assertFalse(state.lastProcCounters.containsKey("lo"))

        val decoded = TrafficHistoryCodec.decode(TrafficHistoryCodec.encode(state))
        val decodedSummary = TrafficHistoryQuery.querySummary(decoded, TrafficTimeRange.ALL, currentDay)
        assertEquals(600L, decodedSummary.totalAppOutboundBytes)
        assertEquals(5000L, decodedSummary.lastRecordedAtMs)

        TrafficHistoryLedger.clearHistory(
            state = decoded,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(200L, 80L)),
            bootCount = 5,
            nowMs = 6000L
        )
        val cleared = TrafficHistoryQuery.querySummary(decoded, TrafficTimeRange.ALL, currentDay)
        assertTrue(cleared.channels.isEmpty())
        assertTrue(cleared.apps.isEmpty())
        assertEquals(0L, cleared.totalChannelRxBytes)
        assertEquals(200L, decoded.lastProcCounters.getValue("wlan0").rxBytes)
    }

    @Test
    fun vpnTrafficAggregatesAcrossTunRenumberingAndPreventsCrossVpnBleed() {
        val state = TrafficHistoryState()
        val day = LocalDate.of(2026, 12, 6)
        val tsKey = "vpn:com.tailscale.ipn"
        val wgKey = "vpn:com.wireguard.android"
        val tsMeta = ChannelTrafficMeta(tsKey, "tun2", "VPN · Tailscale", "vpn")
        val appMeta = AppTrafficMeta("com.carriez.flutter_hbb", 10568, "RustDesk")

        // 1. Initial baseline on tun2 (lastRecordedAtMs == 0L -> proc baseline is 0)
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("tun2" to InterfaceByteCounters(1_000L, 500L)),
            appCounters = mapOf(10568 to mapOf("tun2" to (5L to 400L))),
            bootCount = 10,
            today = day,
            nowMs = 1_000L,
            channelMetaByIface = mapOf("tun2" to tsMeta),
            appMetaByUid = mapOf(10568 to appMeta)
        )

        // 2. Delta on tun2 (+2000 RX / +1000 TX, app +600B)
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("tun2" to InterfaceByteCounters(3_000L, 1_500L)),
            appCounters = mapOf(10568 to mapOf("tun2" to (10L to 1_000L))),
            bootCount = 10,
            today = day,
            nowMs = 2_000L,
            channelMetaByIface = mapOf("tun2" to tsMeta),
            appMetaByUid = mapOf(10568 to appMeta)
        )

        // 3. Tailscale disconnects, then reconnects on tun1 with initial counters (500 RX / 250 TX)
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = emptyMap(),
            appCounters = emptyMap(),
            bootCount = 10,
            today = day,
            nowMs = 3_000L
        )
        val tsMetaTun1 = tsMeta.copy(interfaceName = "tun1")
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf("tun1" to InterfaceByteCounters(500L, 250L)),
            appCounters = mapOf(10568 to mapOf("tun1" to (3L to 500L))),
            bootCount = 10,
            today = day,
            nowMs = 4_000L,
            channelMetaByIface = mapOf("tun1" to tsMetaTun1),
            appMetaByUid = mapOf(10568 to appMeta)
        )

        // 4. Another VPN (WireGuard) reuses tun2: must NOT bleed into Tailscale
        val wgMeta = ChannelTrafficMeta(wgKey, "tun2", "VPN · WireGuard", "vpn")
        TrafficHistoryLedger.recordSnapshot(
            state = state,
            procCounters = mapOf(
                "tun1" to InterfaceByteCounters(500L, 250L),
                "tun2" to InterfaceByteCounters(4_000L, 1_000L)
            ),
            appCounters = emptyMap(),
            bootCount = 10,
            today = day,
            nowMs = 5_000L,
            channelMetaByIface = mapOf("tun1" to tsMetaTun1, "tun2" to wgMeta)
        )

        val summary = TrafficHistoryQuery.querySummary(state, TrafficTimeRange.TODAY, day)
        val tsAgg = summary.virtualChannels.single { it.key == tsKey }
        val wgAgg = summary.virtualChannels.single { it.key == wgKey }
        assertEquals(2_500L, tsAgg.rxBytes)
        assertEquals(1_250L, tsAgg.txBytes)
        assertEquals(4_000L, wgAgg.rxBytes)
        assertEquals(1_000L, wgAgg.txBytes)
        // Virtual VPN tunnels must NOT inflate physical totals
        assertEquals(0L, summary.totalChannelRxBytes)
        assertEquals(6_500L, summary.totalVpnRxBytes)

        val rustDesk = summary.apps.single { it.uid == 10568 }
        assertEquals(1_500L, rustDesk.totalBytes)
        assertEquals(1, rustDesk.breakdown.size)
        assertEquals(tsKey, rustDesk.breakdown.single().interfaceName)
    }

    @Test
    fun billingCycleStartDateClampsEndOfMonthSafely() {
        assertEquals(LocalDate.of(2026, 2, 28), TrafficHistoryQuery.billingCycleStartDate(LocalDate.of(2026, 3, 15), 31))
        assertEquals(LocalDate.of(2024, 2, 29), TrafficHistoryQuery.billingCycleStartDate(LocalDate.of(2024, 3, 10), 31))
        assertEquals(LocalDate.of(2026, 3, 31), TrafficHistoryQuery.billingCycleStartDate(LocalDate.of(2026, 3, 31), 31))
        assertEquals(LocalDate.of(2026, 3, 15), TrafficHistoryQuery.billingCycleStartDate(LocalDate.of(2026, 3, 20), 15))
    }

    @Test
    fun decodesV1JsonFormatAndSupports90DayRetention() {
        val v1Json = """
            {
              "version": 1,
              "lastBootCount": 3,
              "lastRecordedAtMs": 1000,
              "channelMeta": {"wlan0": {"iface": "wlan0", "label": "WLAN", "type": "WLAN"}},
              "channelDaily": {"2026-10-15": {"wlan0": {"rx": 4000, "tx": 1000}}},
              "appMeta": {"com.app": {"uid": 10250, "label": "App"}},
              "appDaily": {"2026-10-15": {"com.app": {"wlan0": {"b": 800, "p": 4}}}}
            }
        """.trimIndent()
        val decoded = TrafficHistoryCodec.decode(v1Json)
        val summary = TrafficHistoryQuery.querySummary(decoded, TrafficTimeRange.ALL, LocalDate.of(2026, 12, 17))
        assertEquals(4000L, summary.totalChannelRxBytes)
        assertEquals(1000L, summary.totalChannelTxBytes)
        assertEquals(800L, summary.apps.single().totalBytes)
        assertEquals(800L, summary.apps.single().txBytes)
    }
}
