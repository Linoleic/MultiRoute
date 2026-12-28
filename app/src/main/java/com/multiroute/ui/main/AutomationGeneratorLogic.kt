package com.multiroute.ui.main

import com.multiroute.automation.AutomationProtocol
import com.multiroute.model.NetworkChannel
import com.multiroute.model.ScenarioProfile

/** Only targets that the command can currently resolve are offered by the generator. */
internal fun buildAutomationHotspotUpstreamOptions(
    channels: List<NetworkChannel>,
    supportsCellularData: Boolean
): List<HotspotUpstreamOption> {
    val regular = buildHotspotUpstreamOptions(
        channels,
        currentTarget = "default",
        supportsCellularData = supportsCellularData
    )
    val vpn = buildHotspotVpnOptions(channels, currentVpnTarget = "").map {
        HotspotUpstreamOption(target = it.target, channel = it.channel)
    }
    return regular + vpn
}

internal fun automationScenarioParams(
    mode: String,
    action: String,
    profile: ScenarioProfile?,
    customName: String
): Map<String, String> = buildMap {
    put(AutomationProtocol.KEY_MODE, mode)
    if (mode == "manual") {
        if (profile != null) put(AutomationProtocol.KEY_ID, profile.id)
        else if (customName.isNotBlank()) put(AutomationProtocol.KEY_NAME, customName.trim())
        if (action != "replace") put(AutomationProtocol.KEY_ACTION, action)
    }
}

internal fun resolveAutomationHotspotTarget(
    selectedTarget: String,
    options: List<HotspotUpstreamOption>
): String = options.firstOrNull { it.target.equals(selectedTarget, ignoreCase = true) }?.target
    ?: "default"

internal fun resolveAutomationScenarioProfile(
    selectedId: String?,
    profiles: List<ScenarioProfile>
): ScenarioProfile? = selectedId?.let { id -> profiles.firstOrNull { it.id == id } }

internal fun automationScenarioOptionLabel(
    profile: ScenarioProfile,
    profiles: List<ScenarioProfile>
): String {
    val matches = profiles.filter { it.name == profile.name }
    if (matches.size < 2) return profile.name
    val suffix = profile.id.takeLast(8)
    val label = if (matches.count { it.id.endsWith(suffix) } == 1) suffix else profile.id
    return "${profile.name} · $label"
}
