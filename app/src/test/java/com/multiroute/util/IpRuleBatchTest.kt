package com.multiroute.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IpRuleBatchTest {
    private fun script(batch: Boolean) = RouteRuleBuilder.buildFullSyncScript(
        mapOf("wlan0" to listOf(10001, 10002), "tun0" to listOf(10003)),
        connectedPrefixes = mapOf("wlan0" to listOf("192.0.2.0/24", "2001:db8::/64")),
        vpnInterfaces = setOf("tun0"),
        vpnCidrTargets = listOf(
            VpnIntranetPassthroughPolicy.VpnPassthroughTarget(
                "tun0", "example.vpn", 10100, listOf("10.1.0.0/16", "fd00::/64")
            )
        ),
        channelResolvers = mapOf("wlan0" to listOf("192.0.2.1")),
        strictFailClosedUids = setOf(10001),
        offlineBlockedUids = setOf(10004),
        ipv6DisabledUids = setOf(10002),
        useIpBatch = batch
    )

    @Test fun batchPreservesFamilyOrderAndNetfilterTail() {
        val legacy = script(false)
        val batched = script(true)
        val tail = RouteRuleBuilder.IPTABLES_BIN
        assertEquals(legacy.substringAfter(tail), batched.substringAfter(tail))
        val additions = Regex("""\{ (echo '[^}]+)\} \| /system/bin/ip (-[46]) -batch - \|\| exit 1;""")
            .findAll(batched.substringBefore(tail)).toList()
        assertEquals(listOf("-4", "-6", "-4", "-6"), additions.map { it.groupValues[2] })
        for (family in listOf("-4", "-6")) {
            val prefix = if (family == "-4") "/system/bin/ip " else "/system/bin/ip -6 "
            val expected = Regex(prefix + "(rule add [^;]+);").findAll(legacy.substringBefore(tail))
                .map { it.groupValues[1] }.toList()
            val actual = additions.filter { it.groupValues[2] == family }.flatMap { batch ->
                Regex("echo '([^']+)';").findAll(batch.groupValues[1]).map { it.groupValues[1] }
            }
            assertEquals(expected, actual)
        }
    }

    @Test fun cleanupIsScopedAndGuardedAcrossPhases() {
        val script = script(true)
        val primaryCleanup = script.indexOf("14500:|12900:|12850:|12810:|14400:|12800:|14450:)")
        val guard = script.lastIndexOf("pref 14499';")
        val primary = script.lastIndexOf("pref 14500';")
        assertTrue(guard >= 0 && guard < primaryCleanup && primaryCleanup < primary)
        assertTrue(script.lastIndexOf("14499:)") > primary)
        assertFalse(script.contains("rule flush"))
        assertFalse(script.contains("-force"))
        assertTrue(script.split("-batch -").drop(1).all { it.startsWith(" || exit 1;") })
    }

    @Test fun emptySyncOnlyCleansAndDefaultRemainsPortable() {
        val legacy = RouteRuleBuilder.buildFullSyncScript(emptyMap())
        assertFalse(legacy.contains("-batch"))
        val script = RouteRuleBuilder.buildFullSyncScript(emptyMap(), useIpBatch = true)
        assertFalse(script.contains("rule add"))
        assertTrue(script.contains("rule del pref"))
        assertTrue(script.contains("-6 rule show"))
        assertTrue(script.contains("-4 rule show"))
    }

    @Test fun probeIsReadOnlyAndChecksBothFamilies() {
        for (family in listOf("-4", "-6")) {
            assertTrue(IpRuleBatch.probe.contains("/system/bin/ip $family -batch -"))
        }
        assertFalse(IpRuleBatch.probe.contains("rule add"))
        assertFalse(IpRuleBatch.probe.contains("rule del"))
    }
}
