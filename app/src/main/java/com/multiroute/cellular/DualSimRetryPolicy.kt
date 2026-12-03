package com.multiroute.cellular

/** Backoff schedules and event filters for secondary SIM daemon recovery. */
internal object DualSimRetryPolicy {
    const val CARRIER_CONFIG_DEBOUNCE_MS = 1_500L

    private val REFRESH_RETRY_DELAYS_MS = longArrayOf(3_000L, 5_000L, 10_000L, 20_000L, 30_000L)
    private val REARM_DELAYS_MS = longArrayOf(10_000L, 15_000L, 25_000L, 40_000L, 60_000L)

    fun refreshRetryDelayMs(attempt: Int): Long? =
        if (attempt in REFRESH_RETRY_DELAYS_MS.indices) REFRESH_RETRY_DELAYS_MS[attempt] else null

    fun rearmDelayMs(attempt: Int): Long? =
        if (attempt in REARM_DELAYS_MS.indices) REARM_DELAYS_MS[attempt] else null

    fun shouldReactToCarrierConfig(
        secondarySubId: Int,
        changedSubId: Int,
        hasActiveNetwork: Boolean
    ): Boolean {
        if (secondarySubId < 0) return true
        if (hasActiveNetwork) return false
        return changedSubId < 0 || changedSubId == secondarySubId
    }
}
