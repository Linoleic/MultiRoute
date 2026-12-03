package com.multiroute.cellular

import com.multiroute.data.RouteConfigProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSimAutoStartPolicyTest {

    private fun sub(
        id: Int,
        slot: Int,
        isDefault: Boolean,
        networks: Map<String, String> = emptyMap()
    ) = CellularSubscription(
        subId = id,
        slot = slot,
        carrier = "Carrier$slot",
        key = "sub:$id",
        isDefault = isDefault,
        networks = networks
    )

    @Test
    fun sanitizePreferredModeFallsBackToRequestMode() {
        assertEquals(1, DualSimController.sanitizePreferredMode(1))
        assertEquals(2, DualSimController.sanitizePreferredMode(2))
        assertEquals(2, DualSimController.sanitizePreferredMode(0))
        assertEquals(2, DualSimController.sanitizePreferredMode(99))
    }

    @Test
    fun shouldAutoStartRequiresEnabledStoppedAndExactlyOneSecondarySim() {
        val twoSims = listOf(sub(1, 1, isDefault = true), sub(2, 2, isDefault = false))
        assertTrue(DualSimController.shouldAutoStart(autoStartEnabled = true, currentMode = 0, subscriptions = twoSims))
        assertFalse(DualSimController.shouldAutoStart(autoStartEnabled = false, currentMode = 0, subscriptions = twoSims))
        assertFalse(DualSimController.shouldAutoStart(autoStartEnabled = true, currentMode = 2, subscriptions = twoSims))
        assertFalse(DualSimController.shouldAutoStart(autoStartEnabled = true, currentMode = 0, subscriptions = listOf(sub(1, 1, true))))
        assertFalse(
            DualSimController.shouldAutoStart(
                autoStartEnabled = true,
                currentMode = 0,
                subscriptions = listOf(sub(1, 1, isDefault = true), sub(2, 2, isDefault = true))
            )
        )
    }

    @Test
    fun newCellularPreferencesAreNotTreatedAsAppRuleKeys() {
        assertFalse(RouteConfigProvider.isValidRuleKey(RouteConfigProvider.KEY_SECONDARY_CELLULAR_AUTO_START))
        assertFalse(RouteConfigProvider.isValidRuleKey(RouteConfigProvider.KEY_SECONDARY_CELLULAR_PREFERRED_MODE))
    }

    @Test
    fun retrySchedulesFollowExactBackoffAndBounds() {
        val expectedRefresh = listOf(3_000L, 5_000L, 10_000L, 20_000L, 30_000L)
        expectedRefresh.forEachIndexed { index, delay ->
            assertEquals(delay, DualSimRetryPolicy.refreshRetryDelayMs(index))
        }
        assertNull(DualSimRetryPolicy.refreshRetryDelayMs(-1))
        assertNull(DualSimRetryPolicy.refreshRetryDelayMs(expectedRefresh.size))

        val expectedRearm = listOf(10_000L, 15_000L, 25_000L, 40_000L, 60_000L)
        expectedRearm.forEachIndexed { index, delay ->
            assertEquals(delay, DualSimRetryPolicy.rearmDelayMs(index))
        }
        assertNull(DualSimRetryPolicy.rearmDelayMs(-1))
        assertNull(DualSimRetryPolicy.rearmDelayMs(expectedRearm.size))
    }

    @Test
    fun carrierConfigReactionRespectsSecondarySubAndOnlineState() {
        assertTrue(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = -1, changedSubId = 1, hasActiveNetwork = false))
        assertTrue(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = -1, changedSubId = 1, hasActiveNetwork = true))
        assertFalse(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = 2, changedSubId = 2, hasActiveNetwork = true))
        assertFalse(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = 2, changedSubId = -1, hasActiveNetwork = true))
        assertTrue(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = 2, changedSubId = 2, hasActiveNetwork = false))
        assertTrue(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = 2, changedSubId = -1, hasActiveNetwork = false))
        assertFalse(DualSimRetryPolicy.shouldReactToCarrierConfig(secondarySubId = 2, changedSubId = 1, hasActiveNetwork = false))
    }

    @Test
    fun runningDaemonRearmPolicyRequiresOfflineSecondaryInDualSimMode() {
        val offlineSims = listOf(
            sub(1, 1, isDefault = true, networks = mapOf("100" to "rmnet_data0")),
            sub(2, 2, isDefault = false, networks = emptyMap())
        )
        val onlineSims = listOf(
            sub(1, 1, isDefault = true, networks = mapOf("100" to "rmnet_data0")),
            sub(2, 2, isDefault = false, networks = mapOf("101" to "rmnet_data1"))
        )
        assertFalse(DualSimController.hasSecondaryNetwork(offlineSims))
        assertTrue(DualSimController.hasSecondaryNetwork(onlineSims))

        assertTrue(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 2, subscriptions = offlineSims))
        assertTrue(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 1, subscriptions = offlineSims))
        assertFalse(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 2, subscriptions = onlineSims))
        assertFalse(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 0, subscriptions = offlineSims))
        assertFalse(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = false, currentMode = 2, subscriptions = offlineSims))
        assertFalse(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 2, subscriptions = listOf(sub(1, 1, isDefault = false))))
    }

    @Test
    fun parseRearmOutputHandlesAllDaemonReplies() {
        assertEquals(
            DualSimController.RearmResult.REARMED,
            DualSimController.parseRearmOutput(listOf("MULTIROUTE_DUALSIM_REARM=REARMED"))
        )
        assertEquals(
            DualSimController.RearmResult.ALREADY_ONLINE,
            DualSimController.parseRearmOutput(listOf("noise", "  MULTIROUTE_DUALSIM_REARM=ALREADY_ONLINE  "))
        )
        assertEquals(
            DualSimController.RearmResult.FAILED,
            DualSimController.parseRearmOutput(emptyList())
        )
        assertEquals(
            DualSimController.RearmResult.FAILED,
            DualSimController.parseRearmOutput(listOf("Exception: connection refused"))
        )
    }
}
