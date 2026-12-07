package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class ChannelDnsDiagnosticsTest {

    @Test
    fun buildQueryAndParseResponseWithCompressionAAndTxt() {
        val query = DnsWireCodec.buildQuery("whoami.ds.akahelp.net", DnsWireCodec.TYPE_TXT, txId = 0x1234)
        assertTrue(query.size > 12)
        assertEquals(0x12, query[0].toInt() and 0xFF)
        assertEquals(0x34, query[1].toInt() and 0xFF)
        assertEquals(0x01, query[5].toInt() and 0xFF) // QDCOUNT=1

        // Build synthetic DNS response echoing the question + 1 TXT answer ("ns" "114.114.114.114") + 1 A answer
        val out = ByteArrayOutputStream()
        // Header: txId=0x1234, flags=0x8180, QD=1, AN=2, NS=0, AR=0
        out.write(byteArrayOf(0x12, 0x34, 0x81.toByte(), 0x80.toByte(), 0x00, 0x01, 0x00, 0x02, 0, 0, 0, 0))
        // Question (reuse from query[12..])
        out.write(query, 12, query.size - 12)
        // Answer 1: compressed name 0xC0 0x0C, TYPE_TXT(16), CLASS_IN(1), TTL=60, RDLENGTH
        val txtPart1 = "ns".toByteArray(Charsets.UTF_8)
        val txtPart2 = "114.114.114.114".toByteArray(Charsets.UTF_8)
        val txtRdLen = 1 + txtPart1.size + 1 + txtPart2.size
        out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0, 16, 0, 1, 0, 0, 0, 60, 0, txtRdLen.toByte()))
        out.write(txtPart1.size)
        out.write(txtPart1)
        out.write(txtPart2.size)
        out.write(txtPart2)
        // Answer 2: compressed name 0xC0 0x0C, TYPE_A(1), CLASS_IN(1), TTL=60, RDLENGTH=4 -> 198.18.0.2
        out.write(byteArrayOf(0xC0.toByte(), 0x0C, 0, 1, 0, 1, 0, 0, 0, 60, 0, 4, 198.toByte(), 18, 0, 2))

        val raw = out.toByteArray()
        val parsed = DnsWireCodec.parseResponse(raw, raw.size, expectedTxId = 0x1234)
        assertNotNull(parsed)
        assertEquals(0, parsed!!.rcode)
        assertEquals(listOf("ns 114.114.114.114"), parsed.txtRecords)
        assertEquals(listOf("198.18.0.2"), parsed.aRecords)

        // Mismatched txId or query packet (QR=0) -> null
        assertNull(DnsWireCodec.parseResponse(raw, raw.size, expectedTxId = 0x9999))
        assertNull(DnsWireCodec.parseResponse(query, query.size))
        // Truncated packet -> null
        assertNull(DnsWireCodec.parseResponse(raw, 8))
    }

    @Test
    fun parseWhoamiTxtAndFakeIpDetection() {
        val akamai = DnsWireCodec.parseWhoamiTxtRecords(
            listOf("ecs 223.5.5.0/24", "ns 114.114.114.114")
        )
        assertEquals("114.114.114.114", akamai.resolverIp)
        assertEquals("223.5.5.0/24", akamai.ecsPrefix)

        val google = DnsWireCodec.parseWhoamiTxtRecords(
            listOf("8.8.8.8", "edns0-client-subnet 1.2.3.0/24")
        )
        assertEquals("8.8.8.8", google.resolverIp)
        assertEquals("1.2.3.0/24", google.ecsPrefix)

        assertTrue(DnsWireCodec.isFakeIpV4("198.18.0.2"))
        assertTrue(DnsWireCodec.isFakeIpV4("198.19.255.254"))
        assertFalse(DnsWireCodec.isFakeIpV4("198.17.0.1"))
        assertFalse(DnsWireCodec.isFakeIpV4("192.168.1.1"))
    }

    @Test
    fun analyzerDetectsAllUnreachableL2FallbackAndEgressIsolation() {
        val l2Caps = Ipv6KernelCapabilities(
            probed = true,
            ip6Rule = true,
            ip6tablesFilter = true,
            ip6tablesMangle = true,
            ip6tablesNat = false
        )

        // 1) All unreachable -> ERROR
        val allFail = ChannelDnsAnalyzer.assess(
            isDefaultChannel = false,
            isVpnChannel = false,
            resolverResults = listOf(ResolverProbeResult("192.168.1.1", false, false, error = "Timeout")),
            platformFakeIp = false,
            isDnsFollowsChannel = true,
            ipv6Capabilities = l2Caps,
            privateDnsMode = "off",
            privateDnsHostname = "",
            defaultChannelHasIpv6Dns = true,
            defaultChannelEgressIp = "8.8.8.8"
        )
        assertTrue(allFail.any { it.code == DnsFindingCode.ALL_RESOLVERS_UNREACHABLE && it.severity == DnsFindingSeverity.ERROR })

        // 2) Non-default physical channel on L2 kernel with distinct egress IP -> L2 fallback + EGRESS_ISOLATED
        val isolated = ChannelDnsAnalyzer.assess(
            isDefaultChannel = false,
            isVpnChannel = false,
            resolverResults = listOf(
                ResolverProbeResult("3a77:2c88:73a5::1", isIpv6 = true, reachable = true, rttMs = 12, egressResolverIp = "223.5.5.5"),
                ResolverProbeResult("192.168.1.1", isIpv6 = false, reachable = true, rttMs = 4, egressResolverIp = "223.5.5.5")
            ),
            platformFakeIp = false,
            isDnsFollowsChannel = true,
            ipv6Capabilities = l2Caps,
            privateDnsMode = "opportunistic",
            privateDnsHostname = "",
            defaultChannelHasIpv6Dns = false,
            defaultChannelEgressIp = "8.8.8.8"
        )
        assertTrue(isolated.any { it.code == DnsFindingCode.IPV6_DNS_FALLBACK_L2 })
        assertTrue(isolated.any { it.code == DnsFindingCode.EGRESS_ISOLATED && it.detail == "223.5.5.5" })

        // 3) Shared egress IP on non-default physical channel -> WARNING EGRESS_MATCHES_DEFAULT
        val shared = ChannelDnsAnalyzer.assess(
            isDefaultChannel = false,
            isVpnChannel = false,
            resolverResults = listOf(
                ResolverProbeResult("192.168.1.1", isIpv6 = false, reachable = true, rttMs = 4, egressResolverIp = "8.8.8.8")
            ),
            platformFakeIp = false,
            isDnsFollowsChannel = true,
            ipv6Capabilities = l2Caps,
            privateDnsMode = "hostname",
            privateDnsHostname = "dns.alidns.com",
            defaultChannelHasIpv6Dns = false,
            defaultChannelEgressIp = "8.8.8.8"
        )
        assertTrue(shared.any { it.code == DnsFindingCode.EGRESS_MATCHES_DEFAULT && it.severity == DnsFindingSeverity.WARNING })
        assertTrue(shared.any { it.code == DnsFindingCode.PRIVATE_DNS_STRICT && it.detail == "dns.alidns.com" })

        // 4) Kernel with no IPv6 filter/dport & default has IPv6 DNS -> IPV6_LEAK_RISK_NO_FILTER
        val leakRisk = ChannelDnsAnalyzer.assess(
            isDefaultChannel = false,
            isVpnChannel = false,
            resolverResults = listOf(ResolverProbeResult("192.168.1.1", isIpv6 = false, reachable = true, rttMs = 5)),
            platformFakeIp = false,
            isDnsFollowsChannel = true,
            ipv6Capabilities = Ipv6KernelCapabilities(probed = true, ip6Rule = true),
            privateDnsMode = "off",
            privateDnsHostname = "",
            defaultChannelHasIpv6Dns = true,
            defaultChannelEgressIp = null
        )
        assertTrue(leakRisk.any { it.code == DnsFindingCode.IPV6_LEAK_RISK_NO_FILTER && it.severity == DnsFindingSeverity.WARNING })
    }
}
