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
    fun sanitizePreferredModeFallsBackToAutoMode() {
        assertEquals(1, DualSimController.sanitizePreferredMode(1))
        assertEquals(2, DualSimController.sanitizePreferredMode(2))
        assertEquals(3, DualSimController.sanitizePreferredMode(3))
        assertEquals(3, DualSimController.sanitizePreferredMode(0))
        assertEquals(3, DualSimController.sanitizePreferredMode(99))
    }

    @Test
    fun autoModeFallbackAndEffectiveModeParsing() {
        // Mode 2 -> Mode 1 requires 2 consecutive failures initially (gives roaming/eSIM ~25s)
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.NONE,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = true, isRestricted = true, consecutiveModeFailures = 1)
        )
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.SWITCH_TO_COMPAT,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = true, isRestricted = true, consecutiveModeFailures = 2)
        )
        // Once Mode 2 succeeded in this daemon lifetime, tolerate 3 failures before trying compat
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.NONE,
            DualSimRetryPolicy.nextAutoModeTransition(
                autoMode = true, isRestricted = true, consecutiveModeFailures = 2, mode2EverSucceeded = true
            )
        )
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.SWITCH_TO_COMPAT,
            DualSimRetryPolicy.nextAutoModeTransition(
                autoMode = true, isRestricted = true, consecutiveModeFailures = 3, mode2EverSucceeded = true
            )
        )
        // Compat (Mode 1) failure reverts back to Request (Mode 2) immediately so it never locks in Mode 1
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.NONE,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = true, isRestricted = false, consecutiveModeFailures = 0)
        )
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.SWITCH_TO_REQUEST,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = true, isRestricted = false, consecutiveModeFailures = 1)
        )
        // Disabled in non-auto mode
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.NONE,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = false, isRestricted = true, consecutiveModeFailures = 5)
        )
        assertEquals(
            DualSimRetryPolicy.AutoModeTransition.NONE,
            DualSimRetryPolicy.nextAutoModeTransition(autoMode = false, isRestricted = false, consecutiveModeFailures = 5)
        )

        assertFalse(DualSimRetryPolicy.shouldFallbackFromRequestToCompat(autoMode = true, isRestricted = true, consecutiveFailures = 1))
        assertTrue(DualSimRetryPolicy.shouldFallbackFromRequestToCompat(autoMode = true, isRestricted = true, consecutiveFailures = 2))
        assertFalse(DualSimRetryPolicy.shouldFallbackFromRequestToCompat(autoMode = true, isRestricted = false, consecutiveFailures = 2))
        assertFalse(DualSimRetryPolicy.shouldFallbackFromRequestToCompat(autoMode = false, isRestricted = true, consecutiveFailures = 2))

        assertEquals(0, DualSimController.parseEffectiveMode("123:1", daemonPid = 123, configuredMode = 0))
        assertEquals(1, DualSimController.parseEffectiveMode("123:2", daemonPid = 123, configuredMode = 1))
        assertEquals(2, DualSimController.parseEffectiveMode("123:1", daemonPid = 123, configuredMode = 2))
        assertEquals(1, DualSimController.parseEffectiveMode("123:1\n", daemonPid = 123, configuredMode = 3))
        assertEquals(2, DualSimController.parseEffectiveMode("999:1\n", daemonPid = 123, configuredMode = 3))
        assertEquals(2, DualSimController.parseEffectiveMode(null, daemonPid = 123, configuredMode = 3))
    }

    @Test
    fun buildBootAutoStartScriptContainsUninstallCleanupAndMode() {
        val script = DualSimController.buildBootAutoStartScript(mode = DualSimController.MODE_AUTO)
        assertTrue(script.contains("#!/system/bin/sh"))
        assertTrue(script.contains("03-multiroute-dualsim.sh"))
        assertTrue(script.contains("last_dualsim_boot.log"))
        assertTrue(script.contains("dualsim_effective_mode"))
        assertTrue(script.contains("com.multiroute.cellular.DualSimDaemon 3"))
        assertTrue(script.contains("pm path io.github.linoleic.multiroute"))
        assertTrue(script.contains("/system/bin/setsid /system/bin/env CLASSPATH="))
        assertTrue(script.contains("/system/bin/nohup /system/bin/env CLASSPATH="))
        assertFalse(script.contains("@@"))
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
        val expectedRefresh = listOf(3_000L, 5_000L, 10_000L, 20_000L, 30_000L, 60_000L)
        expectedRefresh.forEachIndexed { index, delay ->
            assertEquals(delay, DualSimRetryPolicy.refreshRetryDelayMs(index))
        }
        assertNull(DualSimRetryPolicy.refreshRetryDelayMs(-1))
        assertNull(DualSimRetryPolicy.refreshRetryDelayMs(expectedRefresh.size))

        val expectedRearm = listOf(10_000L, 15_000L, 25_000L, 40_000L, 60_000L, 90_000L, 120_000L)
        expectedRearm.forEachIndexed { index, delay ->
            assertEquals(delay, DualSimRetryPolicy.rearmDelayMs(index))
        }
        assertNull(DualSimRetryPolicy.rearmDelayMs(-1))
        assertNull(DualSimRetryPolicy.rearmDelayMs(expectedRearm.size))
    }

    @Test
    fun rearmTeardownDelayOnlyAppliesWhenReplacingExistingCallbacks() {
        assertEquals(1_200L, DualSimRetryPolicy.REARM_TEARDOWN_SETTLE_MS)
        assertTrue(DualSimRetryPolicy.shouldDelayRearmSubmission(forceRearm = true, hadPreviousCallbacks = true))
        assertFalse(DualSimRetryPolicy.shouldDelayRearmSubmission(forceRearm = true, hadPreviousCallbacks = false))
        assertFalse(DualSimRetryPolicy.shouldDelayRearmSubmission(forceRearm = false, hadPreviousCallbacks = true))
        assertFalse(DualSimRetryPolicy.shouldDelayRearmSubmission(forceRearm = false, hadPreviousCallbacks = false))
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
        assertTrue(DualSimController.shouldRearmRunningDaemon(autoStartEnabled = true, currentMode = 3, subscriptions = offlineSims))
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

    @Test
    fun postRequestCheckUsesHandoverDelayOnDdsSwitchAndIgnoresAllNetworksFallback() {
        assertEquals(
            DualSimRetryPolicy.DDS_HANDOVER_CHECK_DELAY_MS,
            DualSimRetryPolicy.postRequestCheckDelayMs(
                defaultDataChanged = true,
                hasCallbackNetwork = false,
                rearmAttempt = 0
            )
        )
        assertNull(
            DualSimRetryPolicy.postRequestCheckDelayMs(
                defaultDataChanged = true,
                hasCallbackNetwork = true,
                rearmAttempt = 0
            )
        )
        assertEquals(
            DualSimRetryPolicy.rearmDelayMs(2),
            DualSimRetryPolicy.postRequestCheckDelayMs(
                defaultDataChanged = false,
                hasCallbackNetwork = false,
                rearmAttempt = 2
            )
        )
    }

    @Test
    fun unchangedTargetsStillScheduleRearmWhenSecondaryIsOffline() {
        assertTrue(
            DualSimRetryPolicy.shouldRearmWhenTargetsUnchanged(
                secondarySubId = 2,
                hasCallbacks = true,
                hasSecondaryOnline = false
            )
        )
        assertFalse(
            DualSimRetryPolicy.shouldRearmWhenTargetsUnchanged(
                secondarySubId = 2,
                hasCallbacks = true,
                hasSecondaryOnline = true
            )
        )
        assertFalse(
            DualSimRetryPolicy.shouldRearmWhenTargetsUnchanged(
                secondarySubId = -1,
                hasCallbacks = true,
                hasSecondaryOnline = false
            )
        )
        assertFalse(
            DualSimRetryPolicy.shouldRearmWhenTargetsUnchanged(
                secondarySubId = 2,
                hasCallbacks = false,
                hasSecondaryOnline = false
            )
        )
    }

    @Test
    fun cellularTopologyDetectsDefaultSwitchAndOfflineNetworkLoss() {
        assertEquals(
            DualSimRetryPolicy.TopologyAction.REFRESH_SUBSCRIPTIONS,
            DualSimRetryPolicy.shouldReactToCellularTopology(
                currentDefaultSubId = 1,
                observedDefaultSubId = 2,
                secondarySubId = 2,
                isNetworkLost = false,
                hasSecondaryOnline = true
            )
        )
        assertEquals(
            DualSimRetryPolicy.TopologyAction.SCHEDULE_REARM,
            DualSimRetryPolicy.shouldReactToCellularTopology(
                currentDefaultSubId = 2,
                observedDefaultSubId = 2,
                secondarySubId = 1,
                isNetworkLost = true,
                hasSecondaryOnline = false
            )
        )
        assertEquals(
            DualSimRetryPolicy.TopologyAction.NONE,
            DualSimRetryPolicy.shouldReactToCellularTopology(
                currentDefaultSubId = 2,
                observedDefaultSubId = 2,
                secondarySubId = 1,
                isNetworkLost = false,
                hasSecondaryOnline = false
            )
        )
        assertEquals(
            DualSimRetryPolicy.TopologyAction.NONE,
            DualSimRetryPolicy.shouldReactToCellularTopology(
                currentDefaultSubId = 2,
                observedDefaultSubId = 2,
                secondarySubId = 1,
                isNetworkLost = true,
                hasSecondaryOnline = true
            )
        )
    }

    @Test
    fun runningDaemonRecoveryGateRateLimitsAndResetsOnDdsSwitchOrRecovery() {
        var clock = 1_000L
        val gate = RunningDaemonRecoveryGate(
            now = { clock },
            cooldownMs = 30_000L,
            maxAttemptsPerEpisode = 2
        )

        // Stopped or single-SIM never triggers
        assertFalse(gate.shouldTrigger(runningMode = 0, defaultSubId = 1, hasSecondarySim = true, hasSecondaryOnline = false))
        assertFalse(gate.shouldTrigger(runningMode = 2, defaultSubId = 1, hasSecondarySim = false, hasSecondaryOnline = false))

        // Auto mode (3) also triggers recovery
        assertTrue(gate.shouldTrigger(runningMode = 3, defaultSubId = 1, hasSecondarySim = true, hasSecondaryOnline = false))
        assertFalse(gate.shouldTrigger(runningMode = 3, defaultSubId = 1, hasSecondarySim = true, hasSecondaryOnline = false))
        clock += 30_000L
        assertTrue(gate.shouldTrigger(runningMode = 2, defaultSubId = 1, hasSecondarySim = true, hasSecondaryOnline = false))

        // Capped at maxAttemptsPerEpisode = 2 even after cooldown
        clock += 60_000L
        assertFalse(gate.shouldTrigger(runningMode = 2, defaultSubId = 1, hasSecondarySim = true, hasSecondaryOnline = false))

        // Switching default SIM resets cooldown & episode cap immediately
        assertTrue(gate.shouldTrigger(runningMode = 2, defaultSubId = 2, hasSecondarySim = true, hasSecondaryOnline = false))

        // Coming back online resets episode cap for future offline events
        assertFalse(gate.shouldTrigger(runningMode = 2, defaultSubId = 2, hasSecondarySim = true, hasSecondaryOnline = true))
        assertTrue(gate.shouldTrigger(runningMode = 2, defaultSubId = 2, hasSecondarySim = true, hasSecondaryOnline = false))
    }
}
