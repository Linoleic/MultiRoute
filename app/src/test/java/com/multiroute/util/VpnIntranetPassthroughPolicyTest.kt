package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VpnIntranetPassthroughPolicyTest {

    @Test
    fun tailscaleIntranetRoutesAreEligibleAndOwnHostExcluded() {
        val assessment = VpnIntranetPassthroughPolicy.assessRoutes(
            routes = listOf(
                "100.67.4.106/32",
                "100.86.204.122/32",
                "100.85.13.5/32",
                "100.100.100.100/32",
                "fd7a:115c:a1e0::/48",
                "fd7a:115c:a1e0::b32d:d06/128",
                "fe80::/64"
            ),
            dnsServers = listOf("100.100.100.100", "fd7a:115c:a1e0::53", "8.8.8.8"),
            linkAddresses = listOf("100.85.13.5/32", "fd7a:115c:a1e0::b32d:d06/128")
        )

        assertFalse(assessment.isGlobalVpn)
        assertTrue(assessment.isEligibleForPassthrough)
        assertEquals(
            listOf(
                "100.100.100.100/32",
                "100.67.4.106/32",
                "100.86.204.122/32",
                "fd7a:115c:a1e0::/48",
                "fd7a:115c:a1e0::53/128"
            ),
            assessment.prefixes
        )
    }

    @Test
    fun defaultRouteAndClashSplitGlobalRoutesAreRejected() {
        val exitNode = VpnIntranetPassthroughPolicy.assessRoutes(
            routes = listOf("0.0.0.0/0", "100.64.0.0/10"),
            dnsServers = listOf("100.100.100.100")
        )
        assertTrue(exitNode.hasDefaultRoute)
        assertTrue(exitNode.isGlobalVpn)
        assertFalse(exitNode.isEligibleForPassthrough)
        assertTrue(exitNode.prefixes.isEmpty())

        val clashSplit = VpnIntranetPassthroughPolicy.assessRoutes(
            routes = listOf("1.0.0.0/8", "64.0.0.0/3", "128.0.0.0/3", "198.18.0.0/30"),
            dnsServers = listOf("198.18.0.2")
        )
        assertTrue(clashSplit.coversBroadPublicSpace)
        assertTrue(clashSplit.isGlobalVpn)
        assertFalse(clashSplit.isEligibleForPassthrough)
        assertTrue(clashSplit.prefixes.isEmpty())
    }

    @Test
    fun parseShellRouteTableNormalizesHostAndSkipsUnreachable() {
        val v4 = VpnIntranetPassthroughPolicy.parseShellRouteTable(
            listOf(
                "100.67.4.106 dev tun2 proto static scope link",
                "100.100.100.100 dev tun2 proto static scope link",
                "unreachable default dev lo"
            ),
            ipv6 = false
        )
        assertEquals(listOf("100.67.4.106/32", "100.100.100.100/32"), v4)

        val v6 = VpnIntranetPassthroughPolicy.parseShellRouteTable(
            listOf(
                "fd7a:115c:a1e0::/48 dev tun2 proto static metric 1024",
                "fe80::/64 dev tun2 proto kernel metric 256",
                "default via fe80::1 dev tun2"
            ),
            ipv6 = true
        )
        assertEquals(listOf("fd7a:115c:a1e0::/48", "::/0"), v6)
    }

    @Test
    fun excludedOwnerUidRangesSplitCleanlyAroundOwnerUid() {
        assertEquals(
            listOf(0..10568, 10570..VpnIntranetPassthroughPolicy.MAX_UID_RANGE),
            VpnIntranetPassthroughPolicy.buildExcludedOwnerUidRanges(10569)
        )
        assertTrue(VpnIntranetPassthroughPolicy.buildExcludedOwnerUidRanges(1000).isEmpty())
    }

    @Test
    fun buildDnsSnippetsFormatsClashAndSingBox() {
        assertNull(VpnIntranetPassthroughPolicy.buildDnsSnippets(null, listOf("100.100.100.100")))
        assertNull(VpnIntranetPassthroughPolicy.buildDnsSnippets("taile86e72.ts.net", emptyList()))

        val snippets = VpnIntranetPassthroughPolicy.buildDnsSnippets(
            domainsRaw = ".taile86e72.ts.net, corp.internal",
            dnsServers = listOf("fd7a:115c:a1e0::53", "100.100.100.100")
        )
        assertNotNull(snippets)
        assertEquals(listOf("taile86e72.ts.net", "corp.internal"), snippets!!.domains)
        assertEquals(listOf("100.100.100.100", "fd7a:115c:a1e0::53"), snippets.dnsServers)
        assertTrue(snippets.clashYaml.contains("'+.taile86e72.ts.net'"))
        assertTrue(snippets.clashYaml.contains("'+.taile86e72.ts.net': ['100.100.100.100', 'fd7a:115c:a1e0::53']"))
        assertTrue(snippets.singBoxJson.contains("\"domain_suffix\": [\"taile86e72.ts.net\", \"corp.internal\"]"))
        assertTrue(snippets.singBoxJson.contains("\"address\": \"100.100.100.100\""))
    }

    @Test
    fun cidrOverlapAndNetworkPrefixAndLanConflictAvoidance() {
        assertTrue(VpnIntranetPassthroughPolicy.cidrsOverlap("192.168.1.5/32", "192.168.1.0/24"))
        assertTrue(VpnIntranetPassthroughPolicy.cidrsOverlap("192.168.0.0/16", "192.168.1.0/24"))
        assertFalse(VpnIntranetPassthroughPolicy.cidrsOverlap("192.168.2.0/24", "192.168.1.0/24"))
        assertTrue(VpnIntranetPassthroughPolicy.cidrsOverlap("fd7a:115c:a1e0::53/128", "fd7a:115c:a1e0::/48"))
        assertFalse(VpnIntranetPassthroughPolicy.cidrsOverlap("10.0.0.0/8", "fd7a:115c:a1e0::/48"))

        assertEquals("192.168.1.0/24", VpnIntranetPassthroughPolicy.networkPrefixOf("192.168.1.42/24"))
        assertNull(VpnIntranetPassthroughPolicy.networkPrefixOf("192.168.1.42/32"))
        assertNull(VpnIntranetPassthroughPolicy.networkPrefixOf("169.254.1.2/16"))

        val (valid, invalid) = VpnIntranetPassthroughPolicy.parseCidrList("100.64.0.0/10, 10.1.2.3\n0.0.0.0/0, bad_cidr")
        assertEquals(listOf("100.64.0.0/10", "10.1.2.3/32"), valid)
        assertEquals(listOf("0.0.0.0/0", "bad_cidr"), invalid)

        val assessed = VpnIntranetPassthroughPolicy.assessRoutes(
            routes = listOf("192.168.1.0/24", "10.8.0.0/16", "100.67.4.106/32"),
            localLanPrefixes = listOf("192.168.1.0/24"),
            extraCidrs = listOf("100.64.0.0/10"),
            excludeCidrs = listOf("10.8.0.0/16")
        )
        assertFalse(assessed.isGlobalVpn)
        assertEquals(listOf("100.64.0.0/10", "100.67.4.106/32"), assessed.prefixes)
        assertEquals(listOf("192.168.1.0/24"), assessed.conflictedPrefixes)
        assertEquals(listOf("10.8.0.0/16"), assessed.excludedPrefixes)
        assertEquals(listOf("100.64.0.0/10"), assessed.extraPrefixesApplied)
    }
}
