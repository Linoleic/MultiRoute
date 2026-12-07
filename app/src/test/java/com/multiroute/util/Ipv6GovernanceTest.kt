package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Ipv6GovernanceTest {

    @Test
    fun parseCapabilityProbeOutputHandlesAllTiersAndGarbage() {
        val fullL1 = Ipv6Governance.parseCapabilityProbeOutput(
            listOf(
                "noise before",
                Ipv6Governance.PROBE_BEGIN,
                "IP6_RULE=1",
                "IP6_RULE_DPORT=1",
                "IP6T_FILTER=1",
                "IP6T_MANGLE=1",
                "IP6T_NAT=1",
                Ipv6Governance.PROBE_END,
                "noise after"
            )
        )
        assertTrue(fullL1.probed)
        assertTrue(fullL1.canDisableIpv6PerApp)
        assertTrue(fullL1.canIpv6DnsDnat)
        assertEquals(Ipv6DnsMode.DNAT_L1, fullL1.primaryDnsMode)

        // Tablet-like GKI kernel: filter + mangle + ip6 rule, no ip6table_nat, no dport
        val tabletL2 = Ipv6Governance.parseCapabilityProbeOutput(
            listOf(
                Ipv6Governance.PROBE_BEGIN,
                "IP6_RULE=1",
                "IP6_RULE_DPORT=0",
                "IP6T_FILTER=1",
                "IP6T_MANGLE=1",
                "IP6T_NAT=0",
                Ipv6Governance.PROBE_END
            )
        )
        assertTrue(tabletL2.probed)
        assertTrue(tabletL2.canDisableIpv6PerApp)
        assertFalse(tabletL2.canIpv6DnsDnat)
        assertEquals(Ipv6DnsMode.FILTER_REJECT_L2, tabletL2.primaryDnsMode)

        // Filter-less kernel with ip -6 rule dport support -> L3
        val kernelL3 = Ipv6Governance.parseCapabilityProbeOutput(
            listOf(
                "IP6_RULE=1",
                "IP6_RULE_DPORT=1",
                "IP6T_FILTER=0",
                "IP6T_MANGLE=0",
                "IP6T_NAT=0"
            )
        )
        assertTrue(kernelL3.probed)
        assertEquals(Ipv6DnsMode.RULE_UNREACHABLE_L3, kernelL3.primaryDnsMode)

        // Minimal kernel without ip6tables or dport -> UNAVAILABLE
        val minimal = Ipv6Governance.parseCapabilityProbeOutput(
            listOf("IP6_RULE=1", "IP6_RULE_DPORT=0", "IP6T_FILTER=0", "IP6T_MANGLE=0", "IP6T_NAT=0")
        )
        assertTrue(minimal.probed)
        assertTrue(minimal.canDisableIpv6PerApp)
        assertEquals(Ipv6DnsMode.UNAVAILABLE, minimal.primaryDnsMode)

        // Garbage / empty -> unprobed
        val unprobed = Ipv6Governance.parseCapabilityProbeOutput(listOf("unexpected output", ""))
        assertFalse(unprobed.probed)
        assertFalse(unprobed.canDisableIpv6PerApp)
        assertEquals(Ipv6DnsMode.UNAVAILABLE, unprobed.primaryDnsMode)
    }

    @Test
    fun normalizeGlobalIpv6AddressAcceptsGlobalAndRejectsLocalOrMalformed() {
        assertEquals("3a77:2c88:73a5::1", Ipv6Governance.normalizeGlobalIpv6Address("/3a77:2c88:73a5::1"))
        assertEquals("2400:3200::1", Ipv6Governance.normalizeGlobalIpv6Address("2400:3200::1"))
        assertEquals("fd00::1", Ipv6Governance.normalizeGlobalIpv6Address("FD00::1"))
        assertEquals(
            "2001:4860:4860::8888",
            Ipv6Governance.normalizeGlobalIpv6Address(" /2001:4860:4860::8888 ")
        )

        // Reject unspecified, loopback, link-local, multicast, v4-mapped, IPv4, malformed, injection
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("::"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("::1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("0:0:0:0:0:0:0:1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("fe80::1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("fe80::1%wlan0"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("ff02::1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("::ffff:192.168.1.1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("192.168.1.1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("2001::1::2"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("2001:::1"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address("2001:db8::1; reboot"))
        assertNull(Ipv6Governance.normalizeGlobalIpv6Address(""))
    }
}
