package com.multiroute.util

import com.multiroute.util.ChannelFailoverResolver.FailoverResolution
import com.multiroute.util.VpnIntranetPassthroughPolicy.VpnPassthroughTarget
import org.junit.Assert.*
import org.junit.Test

class KernelRoutePlanTest {
    private fun cleanup(
        disabled: Set<Int> = emptySet(),
        targets: List<VpnPassthroughTarget> = emptyList()
    ) = KernelRoutePlan(RoutePlan.cleanup(), Ipv6KernelCapabilities.DEFAULT_ASSUMED,
        disabled, emptySet(), emptySet(), targets)

    @Test fun cleanupDistinguishesRemovalStubAndPersistentPolicies() {
        assertNull(cleanup().bootRestore(emptySet()))
        val stub = requireNotNull(cleanup().bootRestore(setOf(10011)))
        assertEquals("", stub.script)
        assertEquals(setOf(10011), stub.clearOnBoot)
        assertTrue(requireNotNull(cleanup(setOf(10011)).bootRestore(emptySet())).script.isNotBlank())
        val target = VpnPassthroughTarget("tun1", "com.example", 10012, listOf("10.0.0.0/8"))
        val restore = requireNotNull(cleanup(targets = listOf(target)).bootRestore(emptySet()))
        assertEquals(setOf("tun1"), restore.interfaces)
        assertEquals(setOf("tun1"), restore.vpnInterfaces)
    }

    @Test fun liveDnsAndDynamicTunnelStayOutOfBootRules() {
        val active = mapOf("wlan0" to listOf(10001), "tun0" to listOf(10002))
        val routes = RoutePlan.resolve(mapOf(10001 to "wlan0", 10002 to "vpn:com.example"),
            active, FailoverResolution(active, emptyMap()))
        val kernel = KernelRoutePlan(routes, Ipv6KernelCapabilities.DEFAULT_ASSUMED,
            emptySet(), setOf("tun0"), setOf("tun0"), emptyList(),
            resolvers = mapOf("wlan0" to listOf("192.0.2.53")))
        val live = kernel.liveScript(false, false, false)
        assertTrue(live.contains("192.0.2.53"))
        assertTrue(live.contains("10002-10002"))
        val boot = requireNotNull(kernel.bootRestore(emptySet()))
        assertEquals(setOf("wlan0"), boot.interfaces)
        assertTrue(boot.script.contains("10001-10001"))
        assertFalse(boot.script.contains("10002-10002"))
        assertFalse(boot.script.contains("192.0.2.53"))
    }
}
