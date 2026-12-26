package com.multiroute.ui.main

import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AppRoutingFilterTest {

    @Test
    fun resolvePolicyFilterClearsEmptyBasePolicyFilters() {
        assertNull(resolvePolicyFilter(CHANNEL_WIFI_ONLY, wifiOnlyCount = 0, vpnOnlyCount = 1, blockedCount = 1))
        assertEquals(CHANNEL_WIFI_ONLY, resolvePolicyFilter(CHANNEL_WIFI_ONLY, wifiOnlyCount = 1, vpnOnlyCount = 0, blockedCount = 0))
        assertNull(resolvePolicyFilter(CHANNEL_VPN_ONLY, wifiOnlyCount = 1, vpnOnlyCount = 0, blockedCount = 1))
        assertEquals(CHANNEL_VPN_ONLY, resolvePolicyFilter(CHANNEL_VPN_ONLY, wifiOnlyCount = 0, vpnOnlyCount = 1, blockedCount = 0))
        assertNull(resolvePolicyFilter(CHANNEL_BLOCK, wifiOnlyCount = 1, vpnOnlyCount = 1, blockedCount = 0))
        assertEquals(CHANNEL_BLOCK, resolvePolicyFilter(CHANNEL_BLOCK, wifiOnlyCount = 0, vpnOnlyCount = 0, blockedCount = 2))
        assertEquals("wlan0", resolvePolicyFilter("wlan0", wifiOnlyCount = 0, vpnOnlyCount = 0, blockedCount = 0))
    }

    @Test
    fun resolvePolicyFilterPreservesEffectiveChannelFilter() {
        assertEquals(
            CHANNEL_BLOCK,
            resolvePolicyFilter(CHANNEL_BLOCK, wifiOnlyCount = 0, vpnOnlyCount = 0, blockedCount = 0, byEffectiveChannel = true)
        )
        assertEquals(
            CHANNEL_WIFI_ONLY,
            resolvePolicyFilter(CHANNEL_WIFI_ONLY, wifiOnlyCount = 0, vpnOnlyCount = 0, blockedCount = 0, byEffectiveChannel = true)
        )
        assertEquals(
            CHANNEL_VPN_ONLY,
            resolvePolicyFilter(CHANNEL_VPN_ONLY, wifiOnlyCount = 0, vpnOnlyCount = 0, blockedCount = 0, byEffectiveChannel = true)
        )
    }

    @Test
    fun resolveIpv6DisabledAndProxyFiltersClearWhenEmpty() {
        assertNull(resolveIpv6DisabledFilter(FILTER_IPV6_DISABLED, ipv6DisabledCount = 0))
        assertEquals(FILTER_IPV6_DISABLED, resolveIpv6DisabledFilter(FILTER_IPV6_DISABLED, ipv6DisabledCount = 1))
        assertNull(resolveProxyEgressFilter(FILTER_PROXY_EGRESS, configuredRuleKeys = emptySet()))
        assertEquals(FILTER_PROXY_EGRESS, resolveProxyEgressFilter(FILTER_PROXY_EGRESS, configuredRuleKeys = setOf("com.a")))
    }
}
