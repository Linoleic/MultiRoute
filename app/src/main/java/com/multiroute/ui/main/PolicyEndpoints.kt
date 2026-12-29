package com.multiroute.ui.main

import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets
import com.multiroute.util.ChannelFailoverResolver
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnRouteLoopGuard
import com.multiroute.util.policyChannelOrder

/** A preview from visible links. Kernel route readiness is checked separately during sync. */
internal class PolicyEndpoints(
    channels: List<NetworkChannel>,
    private val activeFailovers: Map<String, String> = emptyMap()
) {
    private val links = channels.filterNot { it.isHotspot }.let { links ->
        links.associateBy { it.interfaceName } + links.associateBy { it.id }
    }
    private val candidates = channels.filter {
        !it.isHotspot && RouteRuleBuilder.isValidInterfaceName(it.interfaceName)
    }.sortedWith(policyChannelOrder)
    private val wifi = candidates.firstOrNull { !it.isVpn && it.transportType == "WLAN" }
    private val vpns = candidates.filter { it.isVpn }
    private val owners = vpns.mapNotNull { it.vpnOwnerUid.takeIf { uid -> uid > 0 } }.toSet()
    private val packages = vpns.mapNotNull { it.vpnOwnerPackage }.toSet()

    fun channel(target: String, app: AppItem? = null): NetworkChannel? = when (target) {
        CHANNEL_WIFI_ONLY -> wifi
        CHANNEL_VPN_ONLY -> vpns.firstOrNull { vpn ->
            app == null || !VpnRouteLoopGuard.shouldSkip(
                isVpn = true, ownerUid = vpn.vpnOwnerUid, candidateUid = app.uid,
                candidatePackageNames = listOf(app.packageName),
                vpnOwnerPackageNames = listOfNotNull(vpn.vpnOwnerPackage),
                otherVpnOwnerUids = owners - vpn.vpnOwnerUid,
                otherVpnOwnerPackages = packages - listOfNotNull(vpn.vpnOwnerPackage).toSet()
            )
        }
        else -> null
    }

    // Shared by the topology sink and its live app filter. An offline link alone is not a block.
    fun isBlocked(target: String): Boolean {
        if (PolicyTargets.isPolicyTarget(target)) return channel(target) == null
        val link = links[target]
        if (link?.isVpn == true) return false
        val fallback = if (link == null) activeFailovers[target]
            else activeFailovers[link.id] ?: activeFailovers[link.interfaceName]
        return ChannelFailoverResolver.isBlockOfflineTarget(fallback)
    }

    fun matches(target: String, filter: String, alias: String?): Boolean {
        if (filter == FILTER_TOPOLOGY_BLOCKED) return isBlocked(target)
        if (target == filter || target == alias) return true
        if (!PolicyTargets.isPolicyTarget(target)) return false
        val endpoint = channel(target) ?: return filter == CHANNEL_BLOCK
        return endpoint.id == filter || endpoint.interfaceName == filter || endpoint.interfaceName == alias
    }
}
