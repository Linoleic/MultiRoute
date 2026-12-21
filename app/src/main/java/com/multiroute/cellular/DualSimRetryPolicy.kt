package com.multiroute.cellular

/** Backoff schedules, topology reactions, and recovery gates for secondary SIM daemon recovery. */
internal object DualSimRetryPolicy {
    const val CARRIER_CONFIG_DEBOUNCE_MS = 1_500L
    const val DDS_HANDOVER_CHECK_DELAY_MS = 4_000L
    const val REARM_TEARDOWN_SETTLE_MS = 1_200L
    const val UI_RECOVERY_COOLDOWN_MS = 30_000L
    const val MAX_UI_RECOVERY_ATTEMPTS = 2
    const val AUTO_FALLBACK_FAILURE_THRESHOLD = 2
    const val AUTO_FALLBACK_AFTER_SUCCESS_THRESHOLD = 3
    const val AUTO_COMPAT_REVERT_FAILURE_THRESHOLD = 1

    enum class AutoModeTransition {
        NONE,
        SWITCH_TO_COMPAT,
        SWITCH_TO_REQUEST
    }

    enum class TopologyAction {
        NONE,
        REFRESH_SUBSCRIPTIONS,
        SCHEDULE_REARM
    }

    private val REFRESH_RETRY_DELAYS_MS = longArrayOf(3_000L, 5_000L, 10_000L, 20_000L, 30_000L, 60_000L)
    private val REARM_DELAYS_MS = longArrayOf(10_000L, 15_000L, 25_000L, 40_000L, 60_000L, 90_000L, 120_000L)

    fun refreshRetryDelayMs(attempt: Int): Long? =
        if (attempt in REFRESH_RETRY_DELAYS_MS.indices) REFRESH_RETRY_DELAYS_MS[attempt] else null

    fun rearmDelayMs(attempt: Int): Long? =
        if (attempt in REARM_DELAYS_MS.indices) REARM_DELAYS_MS[attempt] else null

    fun shouldDelayRearmSubmission(forceRearm: Boolean, hadPreviousCallbacks: Boolean): Boolean =
        forceRearm && hadPreviousCallbacks

    fun nextAutoModeTransition(
        autoMode: Boolean,
        isRestricted: Boolean,
        consecutiveModeFailures: Int,
        mode2EverSucceeded: Boolean = false
    ): AutoModeTransition {
        if (!autoMode) return AutoModeTransition.NONE
        return if (isRestricted) {
            val threshold = if (mode2EverSucceeded) {
                AUTO_FALLBACK_AFTER_SUCCESS_THRESHOLD
            } else {
                AUTO_FALLBACK_FAILURE_THRESHOLD
            }
            if (consecutiveModeFailures >= threshold) AutoModeTransition.SWITCH_TO_COMPAT
            else AutoModeTransition.NONE
        } else {
            if (consecutiveModeFailures >= AUTO_COMPAT_REVERT_FAILURE_THRESHOLD) AutoModeTransition.SWITCH_TO_REQUEST
            else AutoModeTransition.NONE
        }
    }

    fun shouldFallbackFromRequestToCompat(
        autoMode: Boolean,
        isRestricted: Boolean,
        consecutiveFailures: Int
    ): Boolean = nextAutoModeTransition(autoMode, isRestricted, consecutiveFailures) == AutoModeTransition.SWITCH_TO_COMPAT

    fun shouldReactToCarrierConfig(
        secondarySubId: Int,
        changedSubId: Int,
        hasActiveNetwork: Boolean
    ): Boolean {
        if (secondarySubId < 0) return true
        if (hasActiveNetwork) return false
        return changedSubId < 0 || changedSubId == secondarySubId
    }

    /**
     * Schedules a post-request verification check using only whether the current request
     * generation has already received `onAvailable`. Ignoring `cm.getAllNetworks()` prevents
     * an outgoing old primary network during a DDS handover from suppressing recovery.
     */
    fun postRequestCheckDelayMs(
        defaultDataChanged: Boolean,
        hasCallbackNetwork: Boolean,
        rearmAttempt: Int
    ): Long? {
        if (hasCallbackNetwork) return null
        return if (defaultDataChanged) DDS_HANDOVER_CHECK_DELAY_MS else rearmDelayMs(rearmAttempt)
    }

    fun shouldRearmWhenTargetsUnchanged(
        secondarySubId: Int,
        hasCallbacks: Boolean,
        hasSecondaryOnline: Boolean
    ): Boolean = secondarySubId >= 0 && hasCallbacks && !hasSecondaryOnline

    fun shouldReactToCellularTopology(
        currentDefaultSubId: Int,
        observedDefaultSubId: Int,
        secondarySubId: Int,
        isNetworkLost: Boolean,
        hasSecondaryOnline: Boolean
    ): TopologyAction = when {
        observedDefaultSubId >= 0 && observedDefaultSubId != currentDefaultSubId ->
            TopologyAction.REFRESH_SUBSCRIPTIONS
        isNetworkLost && secondarySubId >= 0 && !hasSecondaryOnline ->
            TopologyAction.SCHEDULE_REARM
        else -> TopologyAction.NONE
    }
}

/**
 * Rate-limits foreground/UI-triggered `rearm` calls so a running daemon with an offline
 * secondary SIM recovers without spamming root shells, while resetting immediately when
 * the user switches the default data SIM or the secondary network comes online.
 */
internal class RunningDaemonRecoveryGate(
    private val now: () -> Long,
    private val cooldownMs: Long = DualSimRetryPolicy.UI_RECOVERY_COOLDOWN_MS,
    private val maxAttemptsPerEpisode: Int = DualSimRetryPolicy.MAX_UI_RECOVERY_ATTEMPTS
) {
    private var lastObservedDefaultSubId: Int? = null
    private var attemptsInEpisode: Int = 0
    private var lastAttemptAtMs: Long? = null

    @Synchronized
    fun shouldTrigger(
        runningMode: Int,
        defaultSubId: Int?,
        hasSecondarySim: Boolean,
        hasSecondaryOnline: Boolean
    ): Boolean {
        if (runningMode !in 1..3 || !hasSecondarySim || hasSecondaryOnline) {
            attemptsInEpisode = 0
            lastAttemptAtMs = null
            lastObservedDefaultSubId = defaultSubId
            return false
        }

        val ddsSwitched = lastObservedDefaultSubId != null &&
            defaultSubId != null &&
            lastObservedDefaultSubId != defaultSubId
        lastObservedDefaultSubId = defaultSubId
        if (ddsSwitched) {
            attemptsInEpisode = 0
            lastAttemptAtMs = null
        }

        if (attemptsInEpisode >= maxAttemptsPerEpisode) return false

        val nowMs = now()
        val lastMs = lastAttemptAtMs
        if (lastMs != null && nowMs - lastMs < cooldownMs) return false

        attemptsInEpisode++
        lastAttemptAtMs = nowMs
        return true
    }
}
