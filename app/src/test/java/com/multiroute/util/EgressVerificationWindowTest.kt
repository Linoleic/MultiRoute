package com.multiroute.util

import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.util.AppEgressVerificationState.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EgressVerificationWindowTest {
    private val uid = 10234
    private val wifi = mapOf("wlan0" to listOf(uid))
    private val vpn = mapOf("tun0" to listOf(uid))

    private fun counts(wlan: Long, tun: Long = 0): StatsCounters = mapOf(uid to mapOf(
        "wlan0" to BidirectionalCounter(txBytes = wlan * 100, txPackets = wlan),
        "tun0" to BidirectionalCounter(rxBytes = 50, rxPackets = 1, txBytes = tun * 100, txPackets = tun)
    ))

    private fun update(raw: StatsCounters, removed: StatsCounters = emptyMap()) =
        StatsUpdate("iptables", emptyList(), raw, removed)

    @Test fun switchKeepsCumulativeTotalsButRequiresNewOutboundPackets() {
        val before = EgressVerificationWindow().applied(wifi, emptyList())
        assertEquals(VERIFIED, before.summarize(counts(16)).getValue(uid).verification)
        val after = before.applied(vpn, listOf(update(counts(16))))
        val idle = after.summarize(counts(16)).getValue(uid)
        assertEquals("tun0", idle.expectedInterface)
        assertEquals(NO_TRAFFIC, idle.verification)
        assertEquals(1650L, idle.totalBytes)
        assertEquals(17L, idle.totalPackets)
        val current = after.summarize(counts(16, 3)).getValue(uid)
        assertEquals(VERIFIED, current.verification)
        assertEquals(1950L, current.totalBytes)
        assertEquals(16L, current.breakdown.first().txPackets)
        assertEquals(0L, current.breakdown.first().verificationTxPackets)
        assertEquals(MISMATCH, after.summarize(counts(17)).getValue(uid).verification)
        assertEquals(MIXED, after.summarize(counts(17, 3)).getValue(uid).verification)
    }

    @Test fun sameRouteResyncKeepsEvidenceAndSwitchBackStartsAnotherWindow() {
        val adopted = EgressVerificationWindow().applied(vpn, listOf(update(counts(5, 4))))
        val unchanged = adopted.applied(vpn, listOf(update(counts(5, 6))))
        assertEquals(VERIFIED, unchanged.summarize(counts(5, 6)).getValue(uid).verification)
        val restored = unchanged.applied(wifi, listOf(update(counts(5, 6))))
        assertEquals(NO_TRAFFIC, restored.summarize(counts(5, 6)).getValue(uid).verification)
        assertEquals(VERIFIED, restored.summarize(counts(6, 6)).getValue(uid).verification)
    }

    @Test fun usesActualPolicyAndBackupAssignmentsAndOmitsBlockedAndOffline() {
        val resolution = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = mapOf(uid to CHANNEL_VPN_ONLY, 10235 to CHANNEL_WIFI_ONLY,
                10236 to "wlan1", 10237 to CHANNEL_BLOCK, 10238 to "wlan2"),
            simInterfaces = emptyMap(),
            onlineInterfaces = setOf("tun0", "wlan0", "rmnet_data2"),
            backupMap = mapOf("wlan1" to "rmnet_data2"),
            autoFailoverEnabled = true,
            wifiInterfaces = listOf("wlan0"),
            vpnChannelInterfaces = listOf("tun0")
        )
        val state = EgressVerificationWindow().applied(resolution.activeChannelMap, emptyList())
        assertEquals(mapOf(uid to "tun0", 10235 to "wlan0", 10236 to "rmnet_data2"), state.expected)
    }

    @Test fun liveBadgeAndEscapeWarningsIgnoreLargerHistoricalCounters() {
        val after = EgressVerificationWindow().applied(vpn, listOf(update(counts(100))))
        val tracker = LiveBidirectionalTrafficTracker()
        for (newPackets in listOf(0L, 1L)) {
            val live = tracker.update(
                processSnapshot = LiveProcessSnapshot(sampledAtMs = 1000L + newPackets * 1000),
                kernelSnapshots = after.summarize(counts(100, newPackets)),
                channels = emptyList()
            )
            assertEquals("tun0", live.byUid.getValue(uid).primaryInterface)
            assertEquals(LiveEscapeSeverity.NONE, live.byUid.getValue(uid).escapeSeverity)
        }
    }

    @Test fun missingTargetRowDoesNotTurnAnIncompleteReadIntoAMismatch() {
        val after = EgressVerificationWindow().applied(vpn, emptyList())
        val partial = mapOf(uid to counts(3).getValue(uid).minus("tun0"))
        assertEquals(UNKNOWN, after.summarize(partial).getValue(uid).verification)
    }

    @Test fun unconfirmedRoutesNeverCertifyTraffic() {
        val cold = EgressVerificationWindow().summarize(counts(12)).getValue(uid)
        assertNull(cold.expectedInterface)
        assertEquals(UNKNOWN, cold.verification)
        assertEquals(1250L, cold.totalBytes)
    }

    @Test fun bothFamiliesAreCountedAndOnlyRetainedRowsEnterTheBaseline() {
        val adopted = EgressVerificationWindow().applied(wifi,
            listOf(update(counts(8, 2)), update(counts(7, 4), counts(7, 0))))
        assertEquals(NO_TRAFFIC, adopted.summarize(counts(8, 6)).getValue(uid).verification)
        assertEquals(VERIFIED, adopted.summarize(counts(9, 6)).getValue(uid).verification)
        assertEquals(UNKNOWN, adopted.summarize(counts(1, 0)).getValue(uid).verification)
        val refreshed = adopted.applied(wifi, listOf(update(counts(1, 0))))
        assertEquals(VERIFIED, refreshed.summarize(counts(2)).getValue(uid).verification)
    }
}
