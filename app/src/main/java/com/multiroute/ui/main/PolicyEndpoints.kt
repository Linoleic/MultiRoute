package com.multiroute.ui.main

import com.multiroute.model.AppItem
import com.multiroute.model.CHANNEL_BLOCK
import com.multiroute.model.CHANNEL_VPN_ONLY
import com.multiroute.model.CHANNEL_WIFI_ONLY
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnRouteLoopGuard
import com.multiroute.util.policyChannelOrder

/** A preview from visible links. Kernel route readiness is checked separately during sync. */
internal class PolicyEndpoints(channels: List<NetworkChannel>) {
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

    fun matches(target: String, filter: String, alias: String?): Boolean {
        if (target == filter || target == alias) return true
        if (!PolicyTargets.isPolicyTarget(target)) return false
        val endpoint = channel(target) ?: return filter == CHANNEL_BLOCK
        return endpoint.id == filter || endpoint.interfaceName == filter || endpoint.interfaceName == alias
    }
}
