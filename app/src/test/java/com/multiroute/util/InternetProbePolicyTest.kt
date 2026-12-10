package com.multiroute.util

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InternetProbePolicyTest {
    @Test
    fun platformValidationIsOnlyAShortcutForTheDefaultProbe() {
        assertTrue(InternetProbePolicy.canUsePlatformValidation(true, null))
        assertTrue(InternetProbePolicy.canUsePlatformValidation(true, ""))
        assertFalse(InternetProbePolicy.canUsePlatformValidation(false, null))
        assertFalse(InternetProbePolicy.canUsePlatformValidation(true, "https://probe.example.test/204"))
        assertFalse(InternetProbePolicy.canUsePlatformValidation(false, "https://probe.example.test/204"))
    }

    @Test
    fun onlyNoContentCountsAsReachable() {
        assertTrue(InternetProbePolicy.isSuccessStatus(204))
        for (status in listOf(null, 200, 302, 401, 500)) {
            assertFalse("Unexpected success for status $status", InternetProbePolicy.isSuccessStatus(status))
        }
    }
}
