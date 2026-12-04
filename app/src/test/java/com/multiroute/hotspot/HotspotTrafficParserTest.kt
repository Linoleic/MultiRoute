package com.multiroute.hotspot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HotspotTrafficParserTest {

    @Test
    fun parseClientStatsCombinesIpv4AndIpv6UploadAndDownload() {
        val lines = listOf(
            "Chain MULTIROUTE_TETHER_STATS (1 references)",
            " pkts bytes target prot opt in out source destination",
            " 10 1500 RETURN all -- rndis0 * 0.0.0.0/0 0.0.0.0/0 MAC 56:42:6f:e7:9f:61",
            " 20 8500 RETURN all -- * rndis0 0.0.0.0/0 10.200.35.78",
            HotspotPolicyRuleBuilder.V6_STATS_SEPARATOR,
            "Chain MULTIROUTE_TETHER_STATS (1 references)",
            " pkts bytes target prot in out source destination",
            " 2 200 RETURN all rndis0 * ::/0 ::/0 MAC 56:42:6f:e7:9f:61",
            " 4 1200 RETURN all * rndis0 ::/0 240e:3b4:9244::10"
        )
        val ipToMac = mapOf(
            "10.200.35.78" to "56:42:6f:e7:9f:61",
            "240e:3b4:9244::10" to "56:42:6f:e7:9f:61"
        )
        val parsed = HotspotTrafficParser.parseClientStats(lines, ipToMac)
        assertEquals(9700L to 1700L, parsed["56:42:6f:e7:9f:61"])
    }

    @Test
    fun parseInterfaceTrafficMapsDownstreamTxToClientDownload() {
        val procNetDev = listOf(
            "Inter-|   Receive                                                |  Transmit",
            " face |bytes    packets errs drop fifo frame compressed multicast|bytes    packets errs drop fifo colls carrier compressed",
            "  rndis0: 12000 100 0 0 0 0 0 0 45000 200 0 0 0 0 0 0",
            "  wlan2:   3000  20 0 0 0 0 0 0  9000  40 0 0 0 0 0 0",
            "  wlan0: 999999 999 0 0 0 0 0 0 888888 888 0 0 0 0 0 0"
        )
        val (clientRx, clientTx) = HotspotTrafficParser.parseInterfaceTraffic(procNetDev, setOf("rndis0", "wlan2"))
        assertEquals(54000L, clientRx)
        assertEquals(15000L, clientTx)
    }

    @Test
    fun parseTtlTargetSupportedChecksExactTargetName() {
        assertTrue(HotspotTrafficParser.parseTtlTargetSupported(listOf("MASQUERADE", "TTL", "CONNMARK")))
        assertFalse(HotspotTrafficParser.parseTtlTargetSupported(listOf("MASQUERADE", "CONNMARK", "REJECT")))
    }

    @Test
    fun hotspotPolicyStorePersistsClientIsolationAndVpnKillSwitch() {
        val original = HotspotSettings(
            vpnShareTarget = "tun0",
            vpnKillSwitchEnabled = true,
            clientStatsEnabled = true,
            fixedTtlEnabled = false,
            fixedTtlValue = 64,
            clientIsolationEnabled = true
        )
        val encoded = HotspotPolicyStore.encodeSettingsJson(original)
        val decoded = HotspotPolicyStore.parseSettingsJson(encoded)
        assertEquals(original, decoded)
        assertFalse(HotspotPolicyStore.parseSettingsJson("""{"vpnShareTarget":"tun0"}""").vpnKillSwitchEnabled)
    }
}
