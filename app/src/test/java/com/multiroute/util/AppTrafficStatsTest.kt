package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTrafficStatsTest {

    @Test
    fun buildStatsAccountingCommandsGeneratesDualStackReturnRulesAndCleansUpWhenEmpty() {
        val cmds = RouteRuleBuilder.buildStatsAccountingCommands(
            routedUids = listOf(10250, 1000, 10250),
            accountingInterfaces = listOf("wlan0", "wlan1", "lo", "bad;iface")
        ).joinToString(" ")

        assertTrue(cmds.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10250 -o wlan0 -j RETURN;"))
        assertTrue(cmds.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10250 -o wlan1 -j RETURN;"))
        assertTrue(cmds.contains("/system/bin/ip6tables -t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10250 -o wlan1 -j RETURN;"))
        assertTrue(cmds.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10250 ! -o lo -j RETURN;"))
        assertFalse(cmds.contains("--uid-owner 1000"))
        assertFalse(cmds.contains("--uid-owner 10250 -o lo "))
        assertFalse(cmds.contains("bad;iface"))

        val cleanup = RouteRuleBuilder.buildStatsAccountingCommands(emptyList(), listOf("wlan0")).joinToString(" ")
        assertTrue(cleanup.contains("/system/bin/iptables -t mangle -D POSTROUTING -j MULTIROUTE_STATS"))
        assertTrue(cleanup.contains("/system/bin/ip6tables -t mangle -X MULTIROUTE_STATS"))
    }

    @Test
    fun parseAndSummarizeMergesIpv4AndIpv6AndClassifiesVerification() {
        val lines = listOf(
            "Chain MULTIROUTE_STATS (1 references)",
            "    pkts      bytes target     prot opt in     out     source               destination",
            "      10     4000 RETURN     0    --  *      wlan0   0.0.0.0/0            0.0.0.0/0            owner UID match 10250",
            "       0        0 RETURN     0    --  *      wlan1   0.0.0.0/0            0.0.0.0/0            owner UID match 10250",
            "       0        0 RETURN     0    --  *      !lo     0.0.0.0/0            0.0.0.0/0            owner UID match 10250",
            "       5     2000 RETURN     0    --  *      wlan1   0.0.0.0/0            0.0.0.0/0            owner UID match 10251",
            "       2      800 RETURN     0    --  *      !lo     0.0.0.0/0            0.0.0.0/0            owner UID match 10252",
            AppTrafficStatsParser.V6_SEPARATOR,
            "Chain MULTIROUTE_STATS (1 references)",
            "    pkts      bytes target     prot     in     out     source               destination",
            "       5     1000 RETURN     0        *      wlan0   ::/0                 ::/0                 owner UID match 10250",
            "       3     1000 RETURN     0        *      wlan0   ::/0                 ::/0                 owner UID match 10251"
        )

        val summary = AppTrafficStatsParser.parseAndSummarize(
            lines = lines,
            expectedInterfacesByUid = mapOf(
                10250 to "wlan0",
                10251 to "wlan1",
                10252 to "wlan1",
                10253 to "wlan0"
            )
        )

        val verified = summary.getValue(10250)
        assertEquals(AppEgressVerificationState.VERIFIED, verified.verification)
        assertEquals(5000L, verified.totalBytes)
        assertEquals(15L, verified.totalPackets)
        assertEquals(1, verified.breakdown.size)
        assertEquals("wlan0", verified.breakdown[0].interfaceName)
        assertEquals(100, verified.breakdown[0].sharePercent)

        val mixed = summary.getValue(10251)
        assertEquals(AppEgressVerificationState.MIXED, mixed.verification)
        assertEquals(3000L, mixed.totalBytes)
        assertEquals("wlan1", mixed.breakdown[0].interfaceName)
        assertEquals(67, mixed.breakdown[0].sharePercent)
        assertEquals("wlan0", mixed.breakdown[1].interfaceName)
        assertEquals(33, mixed.breakdown[1].sharePercent)

        val mismatch = summary.getValue(10252)
        assertEquals(AppEgressVerificationState.MISMATCH, mismatch.verification)
        assertEquals(AppTrafficStatsParser.OTHER_INTERFACE_KEY, mismatch.breakdown[0].interfaceName)

        val noTraffic = summary.getValue(10253)
        assertEquals(AppEgressVerificationState.NO_TRAFFIC, noTraffic.verification)
        assertEquals(0L, noTraffic.totalBytes)
        assertTrue(noTraffic.breakdown.isEmpty())
    }
}
