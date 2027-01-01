package com.multiroute.util

internal data class CellularPreferenceUpdate(val owned: Set<Int>, val success: Boolean)

internal fun ShellExecResult.checkedSetting(): String? {
    check(completedCleanly && !timedOut && exitCode == 0)
    return output.single().trim().takeUnless { it == "null" }
}

internal fun reconcileCellularPreferences(
    assigned: Set<Int>,
    owned: Set<Int>,
    read: () -> String?,
    write: (Set<Int>) -> Boolean
): CellularPreferenceUpdate {
    val failed = CellularPreferenceUpdate(owned, false)
    val raw = runCatching(read).getOrElse { return failed }
    // Never rewrite an unrecognized setting from a lossy subset of the platform list.
    if (raw.orEmpty().split(';').any { token ->
            token.isNotBlank() && token.trim().toIntOrNull()?.let(RouteRuleBuilder::isValidUid) != true
        }) return failed
    val current = RouteRuleBuilder.parseUidList(raw)
    val (desired, contribution) = RouteRuleBuilder.mergeCellularUids(current, assigned, owned)
    if (current != desired && !write(desired)) return failed
    return CellularPreferenceUpdate(contribution, true)
}
