package com.multiroute.util

import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.util.ChannelFailoverResolver.FailoverResolution
import org.junit.Assert.*
import org.junit.Test

class RoutePlanTest {
    private val targets = mapOf(
        10001 to "rmnet0", 10002 to ("sim_" + "a".repeat(64)), 10003 to "vpn:com.example",
        10004 to CHANNEL_WIFI_ONLY, 10005 to CHANNEL_VPN_ONLY, 10006 to CHANNEL_BLOCK
    )
    private val configured = mapOf("rmnet0" to listOf(10001, 10002), "tun0" to listOf(10003))

    @Test fun onlinePolicyTargetsNeverPinTransientInterfacesAtBoot() {
        val live = configured + mapOf("wlan1" to listOf(10004), "tun1" to listOf(10005))
        val plan = RoutePlan.resolve(targets, configured, FailoverResolution(live, emptyMap(), setOf(10006)))
        assertEquals(live, plan.live.activeChannelMap)
        assertEquals(setOf(10002, 10003, 10004, 10005), plan.dynamicUids)
        assertEquals(setOf(10001, 10002), plan.cellularUids)
        assertEquals(mapOf("rmnet0" to listOf(10001)), plan.bootRoutes)
        assertEquals(setOf(10005, 10006), plan.bootBlocked)
        assertEquals(setOf(10002), plan.clearOnBoot(plan.cellularUids))
    }

    @Test fun offlineSnapshotIsEmptyButStaticBootTargetsSurvive() {
        val plan = RoutePlan.resolve(targets, configured, FailoverResolution(emptyMap(), emptyMap()))
        assertTrue(plan.live.activeChannelMap.isEmpty())
        assertTrue(plan.dynamicUids.isEmpty())
        assertEquals(mapOf("rmnet0" to listOf(10001)), plan.bootRoutes)
        assertTrue(plan.cellularUids.isEmpty())
    }

    @Test fun activeFallbackTakesPrecedenceOverOfflinePrimary() {
        val fallback = mapOf("wlan1" to listOf(10001))
        val plan = RoutePlan.resolve(targets, configured, FailoverResolution(fallback, mapOf("rmnet0" to "wlan1")))
        assertEquals(fallback, plan.bootRoutes)
        assertEquals(setOf(10001), plan.clearOnBoot(setOf(10001)))
    }
}
