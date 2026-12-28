package com.multiroute.ui.main

import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.CHANNEL_VPN_ONLY
import org.junit.Assert.assertEquals
import org.junit.Test

class AppCardTargetTest {
    @Test
    fun blockTakesPrecedenceUntilLiftedWithoutLosingRoute() {
        for (target in listOf(CHANNEL_DEFAULT, "wlan0", "rmnet_data4", CHANNEL_VPN_ONLY)) {
            val app = AppItem("test.app", "Test", null, targetChannelId = target,
                isSystemApp = false, internetBlocked = true)
            assertEquals(CHANNEL_BLOCK, app.cardTarget)
            assertEquals(target, app.copy(internetBlocked = false).cardTarget)
        }
    }
}
