package com.multiroute.ui.main

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.multiroute.R
import com.multiroute.model.NetworkChannel
import com.multiroute.util.HotspotUpstreamPolicy
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder

internal fun NetworkChannel.isHotspotUpstream(): Boolean =
    !isVpn && !isHotspot && !cellularRestricted && !RouteRuleBuilder.isTunnelInterface(interfaceName)

internal fun NetworkChannel.isHotspotVpnUpstream(): Boolean =
    !isHotspot && (isVpn || RouteRuleBuilder.isTunnelInterface(interfaceName))

internal data class HotspotUpstreamOption(
    val target: String,
    val channel: NetworkChannel? = null,
    val isDefault: Boolean = false,
    val isStandbyCellular: Boolean = false,
    val isOfflineSaved: Boolean = false
)

internal data class HotspotVpnOption(
    val target: String,
    val iface: String,
    val channel: NetworkChannel? = null,
    val isOfflineSaved: Boolean = false
)

internal fun isHotspotTargetSelected(
    optionTarget: String,
    currentTarget: String,
    hasSpecificCellular: Boolean
): Boolean {
    val opt = HotspotUpstreamPolicy.normalize(optionTarget)
    val cur = HotspotUpstreamPolicy.normalize(currentTarget)
    if (opt == cur) return true
    return opt == "cellular" && !hasSpecificCellular && HotspotUpstreamPolicy.needsCellular(cur)
}

internal fun buildHotspotUpstreamOptions(
    channels: List<NetworkChannel>,
    currentTarget: String,
    supportsCellularData: Boolean = true,
    primaryConnected: Boolean = false,
    secondaryConnected: Boolean = false,
    primaryIface: String? = null,
    secondaryIface: String? = null
): List<HotspotUpstreamOption> {
    val eligible = channels.filter { it.isHotspotUpstream() }.distinctBy { it.interfaceName }
    val cellularCount = eligible.count { it.transportType.equals("cellular", ignoreCase = true) }
    val hasSpecificCellular = cellularCount > 1

    val effectivePrimary = primaryIface?.takeIf { it.isNotBlank() } ?: "wlan0"
    val effectiveSecondary = secondaryIface?.takeIf {
        it.isNotBlank() && !it.equals(effectivePrimary, ignoreCase = true)
    } ?: if (effectivePrimary.equals("wlan0", ignoreCase = true)) "wlan1" else "wlan0"

    val options = mutableListOf<HotspotUpstreamOption>()
    options += HotspotUpstreamOption(target = "default", isDefault = true)
    for (channel in eligible) {
        val isCellular = channel.transportType.equals("cellular", ignoreCase = true)
        val isSingleCellular = isCellular && cellularCount == 1
        val target = when {
            isSingleCellular -> "cellular"
            isCellular && channel.subscriptionId > 0 -> HotspotUpstreamPolicy.subscriptionTarget(channel.subscriptionId)
            else -> channel.interfaceName
        }
        options += HotspotUpstreamOption(
            target = target,
            channel = channel
        )
    }
    if (cellularCount == 0 && supportsCellularData) {
        options += HotspotUpstreamOption(target = "cellular", isStandbyCellular = true)
    }
    if (primaryConnected && options.none { it.target.equals(effectivePrimary, ignoreCase = true) }) {
        options += HotspotUpstreamOption(target = effectivePrimary)
    }
    if (secondaryConnected && options.none { it.target.equals(effectiveSecondary, ignoreCase = true) }) {
        options += HotspotUpstreamOption(target = effectiveSecondary)
    }

    val normalized = HotspotUpstreamPolicy.normalize(currentTarget)
    if (normalized != "default" &&
        options.none { isHotspotTargetSelected(it.target, normalized, hasSpecificCellular) }
    ) {
        options += HotspotUpstreamOption(target = normalized, isOfflineSaved = true)
    }
    return options
}

internal fun buildHotspotVpnOptions(
    channels: List<NetworkChannel>,
    currentVpnTarget: String
): List<HotspotVpnOption> {
    val normalizedTarget = currentVpnTarget.trim()
    val online = channels.filter { it.isHotspotVpnUpstream() }
        .distinctBy { it.interfaceName }
    val options = online.map { channel ->
        HotspotVpnOption(
            target = channel.id,
            iface = channel.interfaceName,
            channel = channel
        )
    }.toMutableList()
    if (normalizedTarget.isNotBlank() && options.none {
            it.target.equals(normalizedTarget, ignoreCase = true) ||
                it.iface.equals(normalizedTarget, ignoreCase = true) ||
                it.channel?.id.equals(normalizedTarget, ignoreCase = true)
        }
    ) {
        options += HotspotVpnOption(
            target = normalizedTarget,
            iface = normalizedTarget,
            channel = null,
            isOfflineSaved = true
        )
    }
    return options
}

internal fun isHotspotVpnChannelOnline(vpnTarget: String, channels: List<NetworkChannel>): Boolean {
    val normalizedTarget = vpnTarget.trim()
    if (normalizedTarget.isBlank()) return false
    return channels.any {
        it.isHotspotVpnUpstream() && (
            it.interfaceName.equals(normalizedTarget, ignoreCase = true) ||
                it.id.equals(normalizedTarget, ignoreCase = true)
            )
    }
}

internal fun isHotspotUpstreamWaiting(
    target: String,
    activeIface: String,
    channels: List<NetworkChannel>
): Boolean {
    val normalized = HotspotUpstreamPolicy.normalize(target)
    if (normalized == "default") return false
    if (activeIface.isBlank() || activeIface == "none") return true
    if (normalized == "cellular") return !HotspotUpstreamPolicy.needsCellular(activeIface)
    val targetSubId = HotspotUpstreamPolicy.subscriptionIdOf(normalized)
    if (targetSubId != null) {
        val activeChannel = channels.firstOrNull { it.interfaceName.equals(activeIface, true) }
        return activeChannel?.subscriptionId != targetSubId
    }
    return !normalized.equals(activeIface, true)
}

@Composable
internal fun hotspotUpstreamLabel(target: String, channels: List<NetworkChannel>): String {
    val context = LocalContext.current
    val normalized = HotspotUpstreamPolicy.normalize(target)
    if (normalized == "default") return stringResource(R.string.dual_wifi_hotspot_upstream_default)
    val eligible = channels.filter { it.isHotspotUpstream() }
    if (normalized == "cellular") {
        val singleCellular = eligible.filter { it.transportType.equals("cellular", ignoreCase = true) }.singleOrNull()
        return if (singleCellular != null) NetworkUtils.channelLabel(context, singleCellular)
        else stringResource(R.string.ui_hotspot_upstream_default_cellular_short)
    }
    val targetSubId = HotspotUpstreamPolicy.subscriptionIdOf(normalized)
    if (targetSubId != null) {
        val matchedSub = eligible.firstOrNull { it.subscriptionId == targetSubId }
        return if (matchedSub != null) NetworkUtils.channelLabel(context, matchedSub)
        else stringResource(R.string.ui_hotspot_upstream_sim_offline, targetSubId)
    }
    val matched = eligible.firstOrNull { it.interfaceName.equals(normalized, ignoreCase = true) }
    return when {
        matched != null -> NetworkUtils.channelLabel(context, matched)
        normalized.startsWith("wlan", ignoreCase = true) ->
            context.getString(R.string.transport_wlan, normalized)
        HotspotUpstreamPolicy.needsCellular(normalized) ->
            stringResource(R.string.wifi_i18n_cellular_upstream, normalized)
        else -> normalized
    }
}

@Composable
internal fun hotspotVpnShareLabel(iface: String, channels: List<NetworkChannel>): String {
    val context = LocalContext.current
    val matched = channels.firstOrNull {
        it.isHotspotVpnUpstream() &&
            (it.interfaceName.equals(iface, ignoreCase = true) || it.id.equals(iface, ignoreCase = true))
    }
    return matched?.let { NetworkUtils.channelLabel(context, it) }
        ?: NetworkUtils.savedTargetLabel(context, iface)
}
