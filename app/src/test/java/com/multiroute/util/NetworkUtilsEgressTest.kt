package com.multiroute.util

import com.multiroute.model.TestServerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetworkUtilsEgressTest {
    @Test
    fun formatEgressResultClampsNonPositiveLatencyToOneMillisecond() {
        assertEquals("1.2.3.4 · 1 ms", NetworkUtils.formatEgressResult("1.2.3.4", 0L))
        assertEquals("1.2.3.4 · 1 ms", NetworkUtils.formatEgressResult("1.2.3.4", -5L))
        assertEquals("1.2.3.4 (江苏电信) · 42 ms", NetworkUtils.formatEgressResult("1.2.3.4 (江苏电信)", 42L))
    }

    @Test
    fun splitEgressLatencyExtractsDetailAndMillis() {
        val withLocation = NetworkUtils.splitEgressLatency("1.2.3.4 (江苏电信) · 42 ms")
        assertEquals("1.2.3.4 (江苏电信)", withLocation.detail)
        assertEquals(42L, withLocation.latencyMs)

        val ipOnly = NetworkUtils.splitEgressLatency("1.2.3.4 · 19 ms")
        assertEquals("1.2.3.4", ipOnly.detail)
        assertEquals(19L, ipOnly.latencyMs)

        val noLatency = NetworkUtils.splitEgressLatency("1.2.3.4 (江苏电信)")
        assertEquals("1.2.3.4 (江苏电信)", noLatency.detail)
        assertNull(noLatency.latencyMs)
    }

    @Test
    fun splitEgressLatencyIgnoresErrorAndInfoCodes() {
        val err = NetworkUtils.splitEgressLatency(NetworkUtils.ERR_TIMEOUT)
        assertEquals(NetworkUtils.ERR_TIMEOUT, err.detail)
        assertNull(err.latencyMs)

        val info = NetworkUtils.splitEgressLatency(NetworkUtils.INFO_HOTSPOT_DOWNLINK)
        assertEquals(NetworkUtils.INFO_HOTSPOT_DOWNLINK, info.detail)
        assertNull(info.latencyMs)
    }

    @Test
    fun compactEgressWithLatencyFirstPutsLatencyAtStartWhenPresent() {
        assertEquals(
            "38 ms · 1.2.3.4 (江苏电信)",
            NetworkUtils.compactEgressWithLatencyFirst("1.2.3.4 (江苏电信) · 38 ms")
        )
        assertEquals(
            "1.2.3.4",
            NetworkUtils.compactEgressWithLatencyFirst("1.2.3.4")
        )
    }

    @Test
    fun isFailureDistinguishesErrorsFromFormattedEgressResults() {
        assertFalse(NetworkUtils.isFailure(NetworkUtils.formatEgressResult("1.2.3.4", 25L)))
        assertTrue(NetworkUtils.isFailure(NetworkUtils.ERR_TIMEOUT))
        assertTrue(NetworkUtils.isFailure(NetworkUtils.ERR_IFACE_OFFLINE))
    }

    @Test
    fun parseHttpStatusCodeExtractsStatusFromHttpResponseLines() {
        assertEquals(204, NetworkUtils.parseHttpStatusCode("HTTP/1.1 204 No Content"))
        assertEquals(200, NetworkUtils.parseHttpStatusCode("HTTP/1.0 200 OK"))
        assertEquals(302, NetworkUtils.parseHttpStatusCode("HTTP/1.1 302 Found"))
        assertNull(NetworkUtils.parseHttpStatusCode(null))
        assertNull(NetworkUtils.parseHttpStatusCode("GARBAGE"))
    }

    @Test
    fun vpnChannelsSwitchDomesticPresetsToOverseasDefault() {
        val ipip = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_IPIP,
            activeUrl = "https://myip.ipip.net"
        )
        val cip = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_CIP,
            activeUrl = "https://cip.cc"
        )

        assertTrue(ipip.usesDomesticPreset)
        assertTrue(cip.usesDomesticPreset)
        assertEquals(TestServerConfig.VPN_DEFAULT_PRESET_ID, ipip.effectiveForChannel(isVpn = true).selectedPresetId)
        assertEquals(TestServerConfig.VPN_DEFAULT_URL, cip.effectiveForChannel(isVpn = true).activeUrl)
        assertEquals(ipip, ipip.effectiveForChannel(isVpn = false))
    }

    @Test
    fun vpnChannelsKeepOverseasAndCustomConfigsUntouched() {
        val ifconfig = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_IFCONFIG,
            activeUrl = "https://ifconfig.me/ip"
        )
        val custom = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_CUSTOM,
            customUrl = "https://example.com/ip",
            activeUrl = "https://example.com/ip"
        )

        assertFalse(ifconfig.usesDomesticPreset)
        assertFalse(custom.usesDomesticPreset)
        assertEquals(ifconfig, ifconfig.effectiveForChannel(isVpn = true))
        assertEquals(custom, custom.effectiveForChannel(isVpn = true))
    }

    @Test
    fun vpnFollowDirectAndExplicitVpnEndpointsAreHonored() {
        val followDirect = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_IPIP,
            activeUrl = "https://myip.ipip.net",
            vpnPresetId = TestServerConfig.PRESET_VPN_FOLLOW_DIRECT
        )
        assertEquals("https://myip.ipip.net", followDirect.effectiveForChannel(isVpn = true).activeUrl)

        val explicitCloudflare = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_IPIP,
            activeUrl = "https://myip.ipip.net",
            vpnPresetId = TestServerConfig.PRESET_CLOUDFLARE
        )
        assertEquals(TestServerConfig.PRESET_CLOUDFLARE, explicitCloudflare.effectiveForChannel(isVpn = true).selectedPresetId)
        assertEquals("https://cp.cloudflare.com/cdn-cgi/trace", explicitCloudflare.effectiveForChannel(isVpn = true).activeUrl)

        val explicitCustomVpn = TestServerConfig(
            selectedPresetId = TestServerConfig.PRESET_IPIP,
            activeUrl = "https://myip.ipip.net",
            vpnPresetId = TestServerConfig.PRESET_CUSTOM,
            vpnCustomUrl = "https://vpn-check.example.com/ip"
        )
        assertEquals(TestServerConfig.PRESET_CUSTOM, explicitCustomVpn.effectiveForChannel(isVpn = true).selectedPresetId)
        assertEquals("https://vpn-check.example.com/ip", explicitCustomVpn.effectiveForChannel(isVpn = true).activeUrl)
        assertEquals("https://myip.ipip.net", explicitCustomVpn.effectiveForChannel(isVpn = false).activeUrl)
    }

    @Test
    fun customUrlValidationRejectsMalformedAndCredentialUrls() {
        assertTrue(TestServerConfig.isValidCustomUrl("https://cp.cloudflare.com/cdn-cgi/trace"))
        assertTrue(TestServerConfig.isValidCustomUrl("http://192.168.1.1:8080/ip"))
        assertFalse(TestServerConfig.isValidCustomUrl(""))
        assertFalse(TestServerConfig.isValidCustomUrl("http://"))
        assertFalse(TestServerConfig.isValidCustomUrl("https://"))
        assertFalse(TestServerConfig.isValidCustomUrl("ftp://example.com/ip"))
        assertFalse(TestServerConfig.isValidCustomUrl("https://user:pass@example.com/ip"))
        assertFalse(TestServerConfig.isValidCustomUrl("https://example.com/with space"))
    }

    @Test
    fun fallbackUrlsForVpnExcludeDomesticEndpointsAndTargetUrl() {
        val vpnFallbacks = NetworkUtils.fallbackUrlsForChannel("https://api-ipv4.ip.sb/geoip", isVpn = true)
        assertEquals(
            listOf(
                "https://ipwho.is/",
                "https://cp.cloudflare.com/cdn-cgi/trace",
                "https://ipv4.icanhazip.com",
                "https://api.ipify.org"
            ),
            vpnFallbacks
        )

        val physicalFallbacks = NetworkUtils.fallbackUrlsForChannel("https://myip.ipip.net", isVpn = false)
        assertEquals(listOf("https://4.ipw.cn", "https://cip.cc", "https://ipv4.icanhazip.com"), physicalFallbacks)
    }

    @Test
    fun parseServerResponseExtractsGeoInfoFromIpSbAndIpInfoJson() {
        val ipSbTokyo = """
            {"region":"Tokyo","organization":"Isif","city":"Tokyo","isp":"Isif","ip":"152.175.33.75","country":"Japan"}
        """.trimIndent()
        assertEquals(
            "152.175.33.75 (Japan · Tokyo · Isif)",
            NetworkUtils.parseServerResponse("https://api.ip.sb/geoip", ipSbTokyo)
        )

        val ipSbSingapore = """
            {"city":"Singapore","isp":"Cloudflare","ip":"1.1.1.1","country":"Singapore"}
        """.trimIndent()
        assertEquals(
            "1.1.1.1 (Singapore · Cloudflare)",
            NetworkUtils.parseServerResponse("https://api.ip.sb/geoip", ipSbSingapore)
        )

        val ipInfo = """
            {"ip":"202.192.80.99","city":"Guangzhou","country":"CN","org":"AS4538 China Education"}
        """.trimIndent()
        assertEquals(
            "202.192.80.99 (CN · Guangzhou · AS4538 China Education)",
            NetworkUtils.parseServerResponse("https://ipinfo.io/json", ipInfo)
        )

        assertEquals("1.2.3.4", NetworkUtils.parseServerResponse("https://example.com", """{"ip":"1.2.3.4"}"""))
    }

    @Test
    fun parseServerResponseExtractsIpAndCountryFromCloudflareTrace() {
        val trace = """
            fl=1174f22
            h=cp.cloudflare.com
            ip=152.175.33.75
            loc=JP
            tls=TLSv1.3
        """.trimIndent()
        assertEquals(
            "152.175.33.75 (JP)",
            NetworkUtils.parseServerResponse("https://cp.cloudflare.com/cdn-cgi/trace", trace)
        )

        val traceUnknownLoc = "ip=152.175.33.75\nloc=XX"
        assertEquals(
            "152.175.33.75",
            NetworkUtils.parseServerResponse("https://cp.cloudflare.com/cdn-cgi/trace", traceUnknownLoc)
        )
    }

    @Test
    fun parseServerResponseExtractsIpv6FromMultilineTextWithoutFalseMatches() {
        val compressed = """
            server time: 12:34:56
            mac: aa:bb:cc:dd:ee:ff
            your address is 240e:3b4:9244::1a2b
        """.trimIndent()
        assertEquals(
            "240e:3b4:9244::1a2b",
            NetworkUtils.parseServerResponse("https://example.com", compressed)
        )

        val bracketed = """
            line 1
            client=[2001:db8::1]
        """.trimIndent()
        assertEquals(
            "2001:db8::1",
            NetworkUtils.parseServerResponse("https://example.com", bracketed)
        )

        val full8Group = """
            time=12:34:56
            addr=2001:0db8:85a3:0000:0000:8a2e:0370:7334
        """.trimIndent()
        assertEquals(
            "2001:0db8:85a3:0000:0000:8a2e:0370:7334",
            NetworkUtils.parseServerResponse("https://example.com", full8Group)
        )

        val noIpWithColons = """
            timestamp=12:34:56
            mac=aa:bb:cc:dd:ee:ff
            marker=::
        """.trimIndent()
        assertEquals(
            noIpWithColons.take(80),
            NetworkUtils.parseServerResponse("https://example.com", noIpWithColons)
        )
    }

    @Test
    fun remainingBudgetAndBoundedStepTimeoutRespectDeadlines() {
        val now = 10_000_000_000L
        val deadline = now + 1_200_000_000L
        assertEquals(1200L, NetworkUtils.remainingBudgetMs(deadline, now))
        assertEquals(1200, NetworkUtils.boundedStepTimeoutMs(deadline, 2500, now))
        assertEquals(800, NetworkUtils.boundedStepTimeoutMs(deadline, 800, now))

        assertEquals(0L, NetworkUtils.remainingBudgetMs(now, now))
        assertEquals(0L, NetworkUtils.remainingBudgetMs(now - 5_000_000L, now))
        assertEquals(0, NetworkUtils.boundedStepTimeoutMs(now - 5_000_000L, 1500, now))
    }

    @Test
    fun selectRepresentativeRttFiltersWakeupSpikesAndClampsLowerBound() {
        assertEquals(42L, NetworkUtils.selectRepresentativeRtt(120L, 42L))
        assertEquals(35L, NetworkUtils.selectRepresentativeRtt(35L, 68L))
        assertEquals(55L, NetworkUtils.selectRepresentativeRtt(55L, null))
        assertEquals(55L, NetworkUtils.selectRepresentativeRtt(55L, 0L))
        assertEquals(1L, NetworkUtils.selectRepresentativeRtt(0L, null))
        assertEquals(1L, NetworkUtils.selectRepresentativeRtt(-10L, null))
    }

    @Test
    fun probeUrlValidationAndResolutionRespectCustomAndMultiEndpointDefaults() {
        assertTrue(NetworkUtils.isValidProbeUrl("http://cp.cloudflare.com/generate_204"))
        assertTrue(NetworkUtils.isValidProbeUrl(" https://example.com/204 "))
        assertFalse(NetworkUtils.isValidProbeUrl(""))
        assertFalse(NetworkUtils.isValidProbeUrl("   "))
        assertFalse(NetworkUtils.isValidProbeUrl("ftp://example.com/204"))
        assertFalse(NetworkUtils.isValidProbeUrl("http://example.com/has space"))
        assertFalse(NetworkUtils.isValidProbeUrl("https://"))

        assertEquals(
            listOf(
                NetworkUtils.PROBE_URL_MIUI,
                NetworkUtils.PROBE_URL_HUAWEI,
                NetworkUtils.PROBE_URL_CLOUDFLARE,
                NetworkUtils.PROBE_URL_GSTATIC
            ),
            NetworkUtils.resolveProbeUrls(null)
        )
        assertEquals(
            listOf("https://my.probe.test/204"),
            NetworkUtils.resolveProbeUrls(" https://my.probe.test/204 ")
        )
        assertEquals(4, NetworkUtils.resolveProbeUrls("invalid-url").size)
    }

    @Test
    fun raceProbesReturnsFastestSuccessAndHandlesAllFailOrTimeout() {
        val started = System.nanoTime()
        val won = NetworkUtils.raceProbes(
            timeoutMs = 1500L,
            tasks = listOf(
                { Thread.sleep(1200L); false },
                { true },
                { Thread.sleep(1200L); false }
            )
        )
        val elapsedMs = (System.nanoTime() - started) / 1_000_000L
        assertTrue(won)
        assertTrue("Expected fast winner (<600ms), took ${elapsedMs}ms", elapsedMs < 600L)

        assertFalse(NetworkUtils.raceProbes(500L, listOf({ false }, { false })))
        assertFalse(NetworkUtils.raceProbes(80L, listOf({ Thread.sleep(500L); true })))
    }

    @Test
    fun parseStructuredEgressResponseHandlesIpwhoisIpsbAndDualStackPlainText() {
        val ipwhoisJson = """{"ip":"203.0.113.5","success":true,"country":"Japan","city":"Tokyo","connection":{"asn":24940,"org":"Hetzner Online GmbH","isp":"Hetzner"}}"""
        val ipwhois = NetworkUtils.parseStructuredEgressResponse("https://ipwho.is/", ipwhoisJson)!!
        assertEquals("203.0.113.5", ipwhois.ip)
        assertEquals("Japan · Tokyo", ipwhois.location)
        assertEquals("Hetzner", ipwhois.asnOrg)

        val ipwV6 = NetworkUtils.parseStructuredEgressResponse("https://6.ipw.cn", "2409:8a1e:1234::1\n")!!
        assertEquals("2409:8a1e:1234::1", ipwV6.ip)
        assertEquals("", ipwV6.location)

        val ipsbJson = """{"ip":"198.51.100.2","country":"Singapore","city":"Singapore","asn_organization":"Cloudflare, Inc."}"""
        val ipsb = NetworkUtils.parseStructuredEgressResponse("https://api-ipv4.ip.sb/geoip", ipsbJson)!!
        assertEquals("198.51.100.2", ipsb.ip)
        assertEquals("Singapore", ipsb.location)
        assertEquals("Cloudflare, Inc.", ipsb.asnOrg)
    }

    @Test
    fun hasGlobalIpv6AddressFiltersLinkLocalLoopbackAndNonDefaultUla() {
        assertFalse(NetworkUtils.hasGlobalIpv6Address(listOf("192.168.1.2", "fe80::1%wlan0", "::1")))
        assertFalse(NetworkUtils.hasGlobalIpv6Address(listOf("fd00::1"), isVpn = false, vpnHasDefaultRoute = false))
        assertTrue(NetworkUtils.hasGlobalIpv6Address(listOf("fd00::1"), isVpn = true, vpnHasDefaultRoute = true))
        assertTrue(NetworkUtils.hasGlobalIpv6Address(listOf("192.168.1.2", "240e:3b4:1234::1")))
    }

    @Test
    fun channelEgressDetailFormatsLegacySummaryAndCopyText() {
        val detail = com.multiroute.model.ChannelEgressDetail(
            ipv4 = com.multiroute.model.EgressStackResult(
                ip = "1.2.3.4",
                location = "江苏",
                asnOrg = "电信",
                latencyMs = 28L,
                serverName = "IPIP.net"
            ),
            ipv6 = com.multiroute.model.EgressStackResult(
                ip = "240e::1",
                latencyMs = 35L,
                serverName = "IPW.cn",
                usedFallback = true
            ),
            hasLocalIpv6 = true
        )
        assertEquals("1.2.3.4 (江苏 · 电信) · 28 ms", detail.toLegacySummaryString())
        val copy = detail.formatCopyText()
        assertTrue(copy.contains("IPv4: 1.2.3.4 (江苏 · 电信) · 28 ms [IPIP.net]"))
        assertTrue(copy.contains("IPv6: 240e::1 · 35 ms [IPW.cn fallback]"))
    }

    @Test
    fun testServerPresetsIncludeLegacyAndDualStackNodes() {
        val ids = TestServerConfig.PRESETS.map { it.id }.toSet()
        assertTrue(TestServerConfig.PRESET_IPIP in ids)
        assertTrue(TestServerConfig.PRESET_IPW in ids)
        assertTrue(TestServerConfig.PRESET_IPSB in ids)
        assertTrue(TestServerConfig.PRESET_IPWHOIS in ids)
        assertTrue(TestServerConfig.PRESET_IPIFY in ids)
        assertTrue(TestServerConfig.PRESET_ICANHAZIP in ids)
        assertEquals("https://6.ipw.cn", TestServerConfig.presetById(TestServerConfig.PRESET_IPW)?.ipv6Url)
        assertEquals("https://api-ipv6.ip.sb/geoip", TestServerConfig.presetById(TestServerConfig.PRESET_IPSB)?.ipv6Url)
    }
}
