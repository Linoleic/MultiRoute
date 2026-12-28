package com.multiroute.ui.main

/** Which batch internet-block actions are useful for the current selection. */
internal data class BatchInternetBlockState(
    val hasBlockedApps: Boolean,
    val hasUnblockedApps: Boolean
) {
    val canBlock: Boolean get() = hasUnblockedApps
    val canUnblock: Boolean get() = hasBlockedApps
}

internal fun resolveBatchInternetBlockState(
    selectedRuleKeys: Set<String>,
    blockedRuleKeys: Set<String>
): BatchInternetBlockState {
    val selectedBlockedCount = selectedRuleKeys.count { it in blockedRuleKeys }
    return BatchInternetBlockState(
        hasBlockedApps = selectedBlockedCount > 0,
        hasUnblockedApps = selectedBlockedCount < selectedRuleKeys.size
    )
}
