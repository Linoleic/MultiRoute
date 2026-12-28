package com.multiroute.automation

import com.multiroute.hotspot.HotspotSettings

/** Keep the previous VPN share until its physical replacement is confirmed. */
internal suspend fun applyHotspotUpstream(
    current: HotspotSettings,
    target: String,
    vpnTarget: String?,
    killSwitch: Boolean?,
    writePhysical: (String) -> Boolean,
    save: (HotspotSettings) -> Boolean,
    reconcile: suspend (clearingVpnShare: Boolean) -> Boolean
): AutomationExecutionResult {
    if (vpnTarget == null && !writePhysical(target)) {
        return AutomationExecutionResult(false, "hotspot_upstream_failed",
            "Physical upstream write not confirmed. VPN sharing settings unchanged.")
    }
    val next = current.copy(
        vpnShareTarget = vpnTarget.orEmpty(),
        vpnKillSwitchEnabled = killSwitch ?: current.vpnKillSwitchEnabled
    )
    if (next != current && !save(next)) {
        // SharedPreferences also updates its memory cache on a failed disk commit.
        val restored = save(current)
        val physical = if (vpnTarget == null) "saved" else "unchanged"
        return AutomationExecutionResult(false, "hotspot_settings_failed",
            "Physical upstream $physical. VPN settings save failed. Previous settings restored=$restored.")
    }
    val description = if (vpnTarget == null) "Hotspot upstream -> $target" else "Hotspot VPN share -> $vpnTarget"
    if (!reconcile(vpnTarget == null && current.vpnShareTarget.isNotEmpty())) {
        return AutomationExecutionResult(false, "hotspot_policy_failed", "$description saved. Policy application failed.")
    }
    return AutomationExecutionResult(true, "ok", description)
}
