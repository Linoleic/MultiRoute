package com.multiroute.tile

import com.multiroute.util.WirelessAdbInfo

internal data class RoutingTilePresentation(
    val isActive: Boolean,
    val subtitle: String
)

internal data class WirelessAdbTilePresentation(
    val isActive: Boolean,
    val subtitle: String
)

internal fun formatRoutingTilePresentation(
    routingPaused: Boolean,
    activeScenarioNames: List<String>,
    defaultLabel: String,
    pausedLabel: String
): RoutingTilePresentation {
    if (routingPaused) {
        return RoutingTilePresentation(isActive = false, subtitle = pausedLabel)
    }
    val subtitle = when (activeScenarioNames.size) {
        0 -> defaultLabel
        1 -> activeScenarioNames[0]
        else -> "${activeScenarioNames.last()} +${activeScenarioNames.size - 1}"
    }
    return RoutingTilePresentation(isActive = true, subtitle = subtitle)
}

internal fun selectBestAdbDisplayAddress(addresses: List<Pair<String, String>>): String? {
    if (addresses.isEmpty()) return null
    val ipv4 = addresses.filter { !it.second.contains(':') }
    ipv4.firstOrNull { it.first == "wlan0" }?.let { return it.second }
    ipv4.firstOrNull { it.first.startsWith("wlan") }?.let { return it.second }
    ipv4.firstOrNull()?.let { return it.second }

    val ipv6 = addresses.filter { it.second.contains(':') }
    ipv6.firstOrNull { it.first == "wlan0" }?.let { return it.second }
    ipv6.firstOrNull { it.first.startsWith("wlan") }?.let { return it.second }
    return ipv6.firstOrNull()?.second
}

internal fun formatAdbEndpoint(ip: String?, port: Int?): String? {
    if (ip != null && port != null) {
        return if (':' in ip) "[$ip]:$port" else "$ip:$port"
    }
    if (port != null) {
        return ":$port"
    }
    return null
}

internal fun formatWirelessAdbTilePresentation(
    info: WirelessAdbInfo,
    offLabel: String,
    startingLabel: String,
    listeningLabel: String
): WirelessAdbTilePresentation {
    val isListening = info.enabled == true && info.listening == true
    val isStarting = info.enabled == true && info.listening != true
    if (!isListening && !isStarting) {
        return WirelessAdbTilePresentation(isActive = false, subtitle = offLabel)
    }
    val endpoint = formatAdbEndpoint(selectBestAdbDisplayAddress(info.addresses), info.port)
    val subtitle = endpoint ?: if (isListening) listeningLabel else startingLabel
    return WirelessAdbTilePresentation(isActive = true, subtitle = subtitle)
}
