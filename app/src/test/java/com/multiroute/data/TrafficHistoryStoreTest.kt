package com.multiroute.data

import com.multiroute.util.InterfaceByteCounters
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TrafficHistoryStoreTest {

    @Test
    fun initialProcBaselineDoesNotDumpPreExistingBytesAndHandlesResetsAndReboots() {
        val state = TrafficHistoryState()
        val day1 = LocalDate.of(2026, 11, 28)

        // 1. First baseline: 10000 RX / 2000 TX already on wlan0 -> should NOT count into Today
        TrafficHistoryCodec.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(10_000L, 2_000L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (10L to 1500L))),
            bootCount = 10,
            today = day1,
            nowMs = 1000L,
            channelMetaByIface = mapOf("wlan0" to ChannelTrafficMeta("wlan0", "wlan0", "WLAN (wlan0)", "WLAN")),
            appMetaByUid = mapOf(10250 to AppTrafficMeta("com.example", 10250, "Example"))
        )
        var summary = TrafficHistoryCodec.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(0L, summary.totalChannelRxBytes)
        assertEquals(0L, summary.totalChannelTxBytes)
        assertEquals(1500L, summary.totalAppOutboundBytes)

        // 2. Same-boot delta: wlan0 grows +3000 RX / +500 TX
        TrafficHistoryCodec.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(13_000L, 2_500L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (14L to 2000L))),
            bootCount = 10,
            today = day1,
            nowMs = 2000L
        )
        summary = TrafficHistoryCodec.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(3_000L, summary.totalChannelRxBytes)
        assertEquals(500L, summary.totalChannelTxBytes)
        assertEquals(2_000L, summary.totalAppOutboundBytes)

        // 3. Interface/chain counter reset within same boot (curr < prev)
        TrafficHistoryCodec.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(1_000L, 200L)),
            appCounters = mapOf(10250 to mapOf("wlan0" to (2L to 400L))),
            bootCount = 10,
            today = day1,
            nowMs = 3000L
        )
        summary = TrafficHistoryCodec.querySummary(state, TrafficTimeRange.TODAY, day1)
        assertEquals(4_000L, summary.totalChannelRxBytes)
        assertEquals(700L, summary.totalChannelTxBytes)
        assertEquals(2_400L, summary.totalAppOutboundBytes)

        // 4. Reboot (bootCount 10 -> 11) on next day: full new boot counters credited to day2
        val day2 = day1.plusDays(1)
        TrafficHistoryCodec.recordSnapshot(
            state = state,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(5_000L, 1_000L)),
            appCounters = emptyMap(),
            bootCount = 11,
            today = day2,
            nowMs = 4000L
        )
        val today2 = TrafficHistoryCodec.querySummary(state, TrafficTimeRange.TODAY, day2)
        assertEquals(5_000L, today2.totalChannelRxBytes)
        assertEquals(1_000L, today2.totalChannelTxBytes)

        val week = TrafficHistoryCodec.querySummary(state, TrafficTimeRange.DAYS_7, day2)
        assertEquals(9_000L, week.totalChannelRxBytes)
        assertEquals(1_700L, week.totalChannelTxBytes)
        assertEquals(7, week.dailyTotals.size)
        assertEquals(day1.toString(), week.dailyTotals[5].date)
        assertEquals(day2.toString(), week.dailyTotals[6].date)
    }

    @Test
    fun jsonRoundTripPruningAndClearHistoryWorkCorrectly() {
        val state = TrafficHistoryState()
        val oldDay = LocalDate.of(2026, 10, 1)
        val currentDay = LocalDate.of(2026, 11, 29)

        state.channelDaily[oldDay.toString()] = linkedMapOf("wlan0" to ChannelByteTotal(999L, 999L))
        TrafficHistoryCodec.recordSnapshot(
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
        val decodedSummary = TrafficHistoryCodec.querySummary(decoded, TrafficTimeRange.ALL, currentDay)
        assertEquals(600L, decodedSummary.totalAppOutboundBytes)
        assertEquals(5000L, decodedSummary.lastRecordedAtMs)

        TrafficHistoryCodec.clearHistory(
            state = decoded,
            procCounters = mapOf("wlan0" to InterfaceByteCounters(200L, 80L)),
            bootCount = 5,
            nowMs = 6000L
        )
        val cleared = TrafficHistoryCodec.querySummary(decoded, TrafficTimeRange.ALL, currentDay)
        assertTrue(cleared.channels.isEmpty())
        assertTrue(cleared.apps.isEmpty())
        assertEquals(0L, cleared.totalChannelRxBytes)
        assertEquals(200L, decoded.lastProcCounters.getValue("wlan0").rxBytes)
    }
}
