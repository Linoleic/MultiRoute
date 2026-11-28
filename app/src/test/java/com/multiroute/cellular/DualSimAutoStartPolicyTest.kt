package com.multiroute.cellular

import com.multiroute.data.RouteConfigProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DualSimAutoStartPolicyTest {

    private fun sub(id: Int, slot: Int, isDefault: Boolean) = CellularSubscription(
        subId = id,
        slot = slot,
        carrier = "Carrier$slot",
        key = "sub:$id",
        isDefault = isDefault,
        networks = emptyMap()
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
}
