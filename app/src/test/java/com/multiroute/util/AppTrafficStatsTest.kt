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

    @Test
    fun bidirectionalConnmarkCommandsUseHighByteMaskAndRespectCap() {
        val cmds = RouteRuleBuilder.buildStatsAccountingCommands(
            routedUids = listOf(10250, 10568),
            accountingInterfaces = listOf("wlan0", "tun1"),
            enableBidirectional = true
        ).joinToString(" ")

        assertTrue(cmds.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10250 -j CONNMARK --set-xmark 0x20400000/0x3fc00000;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10568 -j CONNMARK --set-xmark 0x20800000/0x3fc00000;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20400000/0x3fc00000 -i wlan0 -j RETURN;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20800000/0x3fc00000 -i tun1 -j RETURN;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20800000/0x3fc00000 ! -i lo -j RETURN;"))

        // Legacy default call tears down MULTIROUTE_STATS_IN
        val legacyCmds = RouteRuleBuilder.buildStatsAccountingCommands(
            routedUids = listOf(10250),
            accountingInterfaces = listOf("wlan0")
        ).joinToString(" ")
        assertTrue(legacyCmds.contains("/system/bin/iptables -t mangle -D INPUT -j MULTIROUTE_STATS_IN"))
    }

    @Test
    fun parseBidirectionalChainOutputSeparatesRxAndTxAndIgnoresConnmarkStamping() {
        val lines = listOf(
            "Chain MULTIROUTE_STATS (1 references)",
            "    pkts      bytes target     prot opt in     out     source               destination",
            "      10     2000 CONNMARK   all  --  *      *       0.0.0.0/0            0.0.0.0/0            owner UID match 10568 CONNMARK xset 0x20400000/0x3fc00000",
            "      10     2000 RETURN     all  --  *      tun1    0.0.0.0/0            0.0.0.0/0            owner UID match 10568",
            AppTrafficStatsParser.V6_SEPARATOR,
            "Chain MULTIROUTE_STATS (1 references)",
            "    pkts      bytes target     prot     in     out     source               destination",
            "       2      500 CONNMARK   all      *      *       ::/0                 ::/0                 owner UID match 10568 CONNMARK xset 0x20400000/0x3fc00000",
            "       2      500 RETURN     all      *      tun1    ::/0                 ::/0                 owner UID match 10568",
            AppTrafficStatsParser.IN_V4_SEPARATOR,
            "Chain MULTIROUTE_STATS_IN (1 references)",
            "    pkts      bytes target     prot opt in     out     source               destination",
            "      40    50000 RETURN     all  --  tun1   *       0.0.0.0/0            0.0.0.0/0            connmark match  0x20400000/0x3fc00000",
            AppTrafficStatsParser.IN_V6_SEPARATOR,
            "Chain MULTIROUTE_STATS_IN (1 references)",
            "    pkts      bytes target     prot     in     out     source               destination",
            "       5     5000 RETURN     all      tun1   *       ::/0                 ::/0                 connmark match  0x20400000/0x3fc00000"
        )

        val summary = AppTrafficStatsParser.parseAndSummarize(
            lines = lines,
            expectedInterfacesByUid = mapOf(10568 to "tun1")
        )

        val rustDesk = summary.getValue(10568)
        assertEquals(AppEgressVerificationState.VERIFIED, rustDesk.verification)
        assertEquals(55_000L, rustDesk.rxBytes)
        assertEquals(2_500L, rustDesk.txBytes)
        assertEquals(57_500L, rustDesk.totalBytes)
        assertEquals(57L, rustDesk.totalPackets)
        assertEquals(1, rustDesk.breakdown.size)
        assertEquals(55_000L, rustDesk.breakdown[0].rxBytes)
        assertEquals(2_500L, rustDesk.breakdown[0].txBytes)

        // Legacy TX-only parseChainOutput must ignore CONNMARK and INBOUND lines
        val txOnly = AppTrafficStatsParser.parseChainOutput(lines)
        assertEquals(12L to 2_500L, txOnly.getValue(10568).getValue("tun1"))
    }

    @Test
    fun statsAccountingExcludesLanBypassBeforeConnmarkOnlyForPhysicalUids() {
        val cmds = RouteRuleBuilder.buildStatsAccountingCommands(
            routedUids = listOf(10251, 10568),
            accountingInterfaces = listOf("rmnet_data2", "wlan0", "tun0"),
            enableBidirectional = true,
            lanBypassUids = setOf(10251)
        )
        val joined = cmds.joinToString(" ")

        // Chain-level link-local / multicast / broadcast skips
        assertTrue(joined.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -d 169.254.0.0/16 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -d 224.0.0.0/4 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS -d 255.255.255.255/32 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/ip6tables -t mangle -A MULTIROUTE_STATS -d fe80::/10 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/ip6tables -t mangle -A MULTIROUTE_STATS -d ff00::/8 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/iptables -t mangle -A MULTIROUTE_STATS_IN -s 169.254.0.0/16 -j RETURN;"))
        assertTrue(joined.contains("/system/bin/ip6tables -t mangle -A MULTIROUTE_STATS_IN -s fe80::/10 -j RETURN;"))

        // Physical UID 10251 gets private LAN skips BEFORE CONNMARK stamping
        val v4LanIdx = cmds.indexOfFirst {
            it.contains("-t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10251 -d 192.168.0.0/16 -j RETURN;")
        }
        val v4ConnmarkIdx = cmds.indexOfFirst {
            it.contains("-t mangle -A MULTIROUTE_STATS -m owner --uid-owner 10251 -j CONNMARK --set-xmark 0x20400000/0x3fc00000;")
        }
        assertTrue(v4LanIdx >= 0 && v4ConnmarkIdx > v4LanIdx)
        assertTrue(joined.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10251 -d 10.0.0.0/8 -j RETURN;"))
        assertTrue(joined.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10251 -d 172.16.0.0/12 -j RETURN;"))
        assertTrue(joined.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10251 -d fc00::/7 -j RETURN;"))
        assertTrue(joined.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20400000/0x3fc00000 -s 192.168.0.0/16 -j RETURN;"))
        assertTrue(joined.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20400000/0x3fc00000 -s fc00::/7 -j RETURN;"))

        // VPN UID 10568 must NOT skip private LAN/intranet traffic
        assertFalse(joined.contains("--uid-owner 10568 -d 192.168.0.0/16"))
        assertFalse(joined.contains("--uid-owner 10568 -d 10.0.0.0/8"))
        assertFalse(joined.contains("--uid-owner 10568 -d fc00::/7"))
        assertFalse(joined.contains("--mark 0x20800000/0x3fc00000 -s 192.168.0.0/16"))
    }

    @Test
    fun parseBidirectionalChainOutputIgnoresLanSkipReturnRules() {
        val lines = listOf(
            "Chain MULTIROUTE_STATS (1 references)",
            "    pkts      bytes target     prot opt in     out     source               destination",
            "       5      600 RETURN     all  --  *      *       0.0.0.0/0            224.0.0.0/4",
            "      27    11888 RETURN     all  --  *      *       0.0.0.0/0            192.168.0.0/16       owner UID match 10251",
            "     100    50000 CONNMARK   all  --  *      *       0.0.0.0/0            0.0.0.0/0            owner UID match 10251 CONNMARK xset 0x20400000/0x3fc00000",
            "     100    50000 RETURN     all  --  *      rmnet_data2 0.0.0.0/0        0.0.0.0/0            owner UID match 10251",
            "       2      400 RETURN     all  --  *      !lo     0.0.0.0/0            0.0.0.0/0            owner UID match 10251",
            AppTrafficStatsParser.IN_V4_SEPARATOR,
            "Chain MULTIROUTE_STATS_IN (1 references)",
            "    pkts      bytes target     prot opt in     out     source               destination",
            "      12     2400 RETURN     all  --  *      *       192.168.0.0/16       0.0.0.0/0            connmark match  0x20400000/0x3fc00000",
            "      80    90000 RETURN     all  --  rmnet_data2 *  0.0.0.0/0            0.0.0.0/0            connmark match  0x20400000/0x3fc00000"
        )

        val summary = AppTrafficStatsParser.parseAndSummarize(
            lines = lines,
            expectedInterfacesByUid = mapOf(10251 to "rmnet_data2")
        )

        val flclash = summary.getValue(10251)
        assertEquals(AppEgressVerificationState.MIXED, flclash.verification)
        assertEquals(90_000L, flclash.rxBytes)
        assertEquals(50_400L, flclash.txBytes)
        assertEquals(2, flclash.breakdown.size)
        assertEquals("rmnet_data2", flclash.breakdown[0].interfaceName)
        assertEquals(AppTrafficStatsParser.OTHER_INTERFACE_KEY, flclash.breakdown[1].interfaceName)
    }

    @Test
    fun statsAccountingSkipsVpnPassthroughCidrsAndLanExtraPrefixes() {
        val cmds = RouteRuleBuilder.buildStatsAccountingCommands(
            routedUids = listOf(10251, 10575),
            accountingInterfaces = listOf("rmnet_data2", "tun1"),
            enableBidirectional = true,
            lanBypassUids = setOf(10251),
            lanBypassExtraPrefixes = listOf("240e:47c:c28:4fe3::/64", "fe80::/64"),
            vpnPassthroughCidrs = listOf(10575 to listOf("100.64.0.0/10"))
        ).joinToString(" ")

        // Physical UID 10251 skips on-link IPv6 GUA prefix (not fe80::/64 duplicate) and secondary VPN CGNAT CIDR
        assertTrue(cmds.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10251 -d 240e:47c:c28:4fe3::/64 -j RETURN;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS -m owner --uid-owner 10251 -d 100.64.0.0/10 -j RETURN;"))
        assertTrue(cmds.contains("-A MULTIROUTE_STATS_IN -m connmark --mark 0x20400000/0x3fc00000 -s 100.64.0.0/10 -j RETURN;"))
        assertFalse(cmds.contains("--uid-owner 10251 -d fe80::/64"))

        // VPN owner UID 10575 must NOT skip its own passthrough CIDR or physical LAN extra prefixes
        assertFalse(cmds.contains("--uid-owner 10575 -d 100.64.0.0/10"))
        assertFalse(cmds.contains("--uid-owner 10575 -d 240e:47c:c28:4fe3::/64"))
    }

    @Test
    fun statsConnmarkEncodingAvoidsBits0To21AndUsesTwoBitSignature() {
        val reservedLowMask = 0x003fffff
        val reservedHighMask = 0xc0000000.toInt()
        for (slot in 1..RouteRuleBuilder.STATS_CONNMARK_MAX_UIDS) {
            val value = RouteRuleBuilder.statsConnmarkValueForSlot(slot)
            assertEquals("bits 0..21 must be zero", 0, value and reservedLowMask)
            assertEquals("bits 30..31 must be zero", 0, value and reservedHighMask)
            assertEquals(
                "signature 0x20000000 must be set",
                RouteRuleBuilder.STATS_CONNMARK_SIGNATURE,
                value and RouteRuleBuilder.STATS_CONNMARK_SIGNATURE
            )
            assertTrue("at least 2 bits must be set for slot $slot", Integer.bitCount(value) >= 2)
        }
    }

    @Test
    fun statsSlotAllocatorKeepsExistingSlotsStableAndDelaysReuse() {
        val allocator = StatsSlotAllocator(maxSlots = 3)
        val first = allocator.assign(listOf(10251, 10405))
        assertEquals(mapOf(10251 to 1, 10405 to 2), first)

        // Removing 10251 keeps 10405 pinned on slot 2; new UID 10575 takes fresh slot 3 first.
        val second = allocator.assign(listOf(10405, 10575))
        assertEquals(mapOf(10405 to 2, 10575 to 3), second)

        // Only after fresh slots are exhausted is retired slot 1 reused.
        val third = allocator.assign(listOf(10405, 10575, 10600))
        assertEquals(mapOf(10405 to 2, 10575 to 3, 10600 to 1), third)
    }

    @Test
    fun orphanRxWithoutTxReturnsNoTrafficInsteadOfMismatch() {
        val raw = mapOf(
            10405 to mapOf(
                "wlan0" to BidirectionalCounter(rxBytes = 6680L, rxPackets = 16L, txBytes = 0L, txPackets = 0L)
            )
        )
        val summary = AppTrafficStatsParser.summarizeBidirectional(raw, mapOf(10405 to "rmnet_data3"))
        assertEquals(AppEgressVerificationState.NO_TRAFFIC, summary.getValue(10405).verification)
    }
}
