package com.multiroute.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimTrafficQuotaTest {

    @Test
    fun jsonRoundTripClampsOutOfRangeValues() {
        val raw = mapOf(
            "sim:slot0" to SimTrafficQuota(billingStartDay = 35, monthlyQuotaMb = 10240L, warnPercent = 120),
            "default" to SimTrafficQuota(billingStartDay = 0, monthlyQuotaMb = -50L, warnPercent = 10)
        )
        val decoded = SimTrafficQuotaPolicy.decodeJson(SimTrafficQuotaPolicy.encodeJson(raw))
        val sim0 = decoded.getValue("sim:slot0")
        assertEquals(31, sim0.billingStartDay)
        assertEquals(10240L, sim0.monthlyQuotaMb)
        assertEquals(99, sim0.warnPercent)

        val def = decoded.getValue("default")
        assertEquals(1, def.billingStartDay)
        assertEquals(0L, def.monthlyQuotaMb)
        assertEquals(50, def.warnPercent)
    }

    @Test
    fun evaluateDistinguishesNoneNormalWarningAndExceeded() {
        val unlimited = SimTrafficQuota(billingStartDay = 5, monthlyQuotaMb = 0L, warnPercent = 80)
        assertEquals(QuotaAlertLevel.NONE, SimTrafficQuotaPolicy.evaluate(500_000_000L, unlimited).level)

        val quota = SimTrafficQuota(billingStartDay = 15, monthlyQuotaMb = 100L, warnPercent = 80)
        val normal = SimTrafficQuotaPolicy.evaluate(50L * 1024L * 1024L, quota)
        assertEquals(QuotaAlertLevel.NORMAL, normal.level)
        assertEquals(50, normal.usedPercent)

        val warning = SimTrafficQuotaPolicy.evaluate(85L * 1024L * 1024L, quota)
        assertEquals(QuotaAlertLevel.WARNING, warning.level)
        assertEquals(85, warning.usedPercent)

        val exceeded = SimTrafficQuotaPolicy.evaluate(105L * 1024L * 1024L, quota)
        assertEquals(QuotaAlertLevel.EXCEEDED, exceeded.level)
        assertEquals(105, exceeded.usedPercent)
    }

    @Test
    fun effectiveBillingStartDayAndChannelLookupResolveCorrectly() {
        val quotas = mapOf(
            SimTrafficQuotaPolicy.DEFAULT_KEY to SimTrafficQuota(billingStartDay = 10),
            "sim:sub:3" to SimTrafficQuota(billingStartDay = 25, monthlyQuotaMb = 20480L, warnPercent = 85)
        )
        assertEquals(10, SimTrafficQuotaPolicy.effectiveBillingStartDay(quotas))
        assertEquals(25, SimTrafficQuotaPolicy.effectiveBillingStartDay(quotas, preferredKey = "sim:sub:3"))

        assertEquals(20480L, SimTrafficQuotaPolicy.findQuotaForChannel(quotas, "sim:slot1", 3)?.monthlyQuotaMb)
        assertNull(SimTrafficQuotaPolicy.findQuotaForChannel(quotas, "wlan0", -1))

        assertEquals(25, SimTrafficQuotaPolicy.billingStartDayForChannel(quotas, "sim:slot1", 3))
        assertEquals(10, SimTrafficQuotaPolicy.billingStartDayForChannel(quotas, "sim:slot0", 1))
    }
}
