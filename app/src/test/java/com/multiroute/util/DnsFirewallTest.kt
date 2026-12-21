package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DnsFirewallTest {
    private val dual = Ipv6KernelCapabilities.DEFAULT_ASSUMED.copy(probed = true, ip6tablesNat = true)

    private fun script(v4: Boolean, v6: Boolean, caps: Ipv6KernelCapabilities = dual) =
        RouteRuleBuilder.buildFullSyncScript(
            mapOf("wlan0" to listOf(10001, 10002), "rmnet0" to listOf(10003, 10004)),
            channelResolvers = mapOf(
                "wlan0" to listOf("192.0.2.1", "2001:db8::1"),
                "rmnet0" to listOf("192.0.2.2")
            ),
            dnsExcludedUids = setOf(10002),
            ipv6DisabledUids = setOf(10004),
            ipv6Capabilities = caps,
            restoreDns4 = v4,
            restoreDns6 = v6
        )

    @Test fun preservesRuleOrderWithinEachChainAndExclusions() {
        val old = script(false, false)
        val new = script(true, true)
        fun bodies(script: String) = Regex("""-A (MULTIROUTE_DNS\w*) [^;']+""")
            .findAll(script).groupBy({ it.groupValues[1] }, { it.value })
        assertEquals(7, bodies(old).size)
        assertEquals(bodies(old), bodies(new))
        assertFalse(new.contains("--uid-owner 10002"))
        assertTrue(new.contains("MULTIROUTE_DNS6_REJECT -m owner --uid-owner 10003"))
        assertFalse(new.contains("MULTIROUTE_DNS6_REJECT -m owner --uid-owner 10004"))
        assertTrue(new.indexOf("rule add fwmark") < new.indexOf("echo '*mangle'"))
        assertTrue(new.contains("-I OUTPUT 1 -j MULTIROUTE_DNS_MARK"))
        assertTrue(new.contains("-I OUTPUT 1 -j MULTIROUTE_DNS6_MARK"))
    }

    @Test fun restoreIsOptInPerFamilyAndNeverFlushesSystemChains() {
        val old = script(false, false)
        assertFalse(old.contains("tables-restore"))
        assertTrue(script(true, false).contains("/system/bin/ip6tables -t filter -A"))
        assertFalse(script(true, false).contains("ip6tables-restore"))
        assertTrue(script(false, true).contains("/system/bin/iptables -t nat -A"))
        assertFalse(script(false, true).contains("/system/bin/iptables-restore"))
        val both = script(true, true)
        val transactions = both.split("echo COMMIT; } | ").drop(1)
        assertEquals(5, transactions.size)
        assertTrue(transactions.all {
            it.startsWith("/system/bin/") && it.substringBefore(';').endsWith("tables-restore --noflush -w 2 || exit 1")
        })
        assertTrue(Regex("""echo '-[FX] ([^']+)'""").findAll(both).all {
            it.groupValues[1].startsWith("MULTIROUTE_DNS")
        })
        assertFalse(both.contains("echo ':OUTPUT"))
        assertTrue(both.startsWith("set -o pipefail"))
    }

    @Test fun emptySyncDetachesJumpsAndRemovesUnusedIpv6Chains() {
        val empty = RouteRuleBuilder.buildFullSyncScript(
            emptyMap(), restoreDns4 = true, restoreDns6 = true
        )
        assertTrue(empty.contains("echo '-D OUTPUT -j MULTIROUTE_DNS'"))
        assertTrue(empty.contains("echo '-D POSTROUTING -j MULTIROUTE_DNS_SNAT'"))
        assertTrue(empty.contains("echo '-X MULTIROUTE_DNS6_REJECT'"))
        assertFalse(empty.contains("echo '-A "))
        assertFalse(empty.contains("echo '-I "))
        assertFalse(empty.contains("MULTIROUTE_DNS6_SNAT"))
    }

    @Test fun unsupportedIpv6TablesStayUntouchedAndDportFallbackIsPreserved() {
        val caps = Ipv6KernelCapabilities(ip6Rule = true, ip6RuleDport = true)
        val script = script(true, true, caps)
        assertFalse(script.contains("/system/bin/ip6tables"))
        assertTrue(script.contains("ipproto udp dport 53 unreachable pref 12810 || exit 1;"))
        val filterOnly = script(true, true, Ipv6KernelCapabilities(ip6tablesFilter = true))
        assertTrue(filterOnly.contains("MULTIROUTE_DNS6_REJECT"))
        assertFalse(filterOnly.contains("MULTIROUTE_DNS6_MARK"))
        assertFalse(filterOnly.contains("MULTIROUTE_DNS6_SNAT"))
    }

    @Test fun probesAreDryRunsAndDoNotRequireIpv6Nat() {
        for (v6 in listOf(false, true)) {
            val probe = DnsFirewall.probe(v6)
            assertTrue(probe.endsWith("--noflush -w 2 --test"))
            assertTrue(probe.contains(if (v6) "/system/bin/ip6tables-restore" else "/system/bin/iptables-restore"))
            if (v6) assertFalse(probe.contains("nat"))
        }
    }
}
