package com.multiroute.util

import com.multiroute.cellular.CellularTargets
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.NetworkChannel
import com.multiroute.model.PolicyTargets

/** All channel indexes and hotspot exclusions belong to one topology observation. */
internal class RouteEnvironment(val channels: List<NetworkChannel>, val hotspots: Set<String>) {
    val vpns = channels.filter { it.isVpn }.associateBy { it.interfaceName }
    val splitVpns = vpns.filterValues { it.vpnOwnerUid > 0 }.keys
    val simInterfaces = channels.filter { CellularTargets.isSim(it.id) }.groupBy({ it.id }, { it.interfaceName })
    val vpnInterfaces = channels.filter { VpnTargets.isVpn(it.id) }.groupBy({ it.id }, { it.interfaceName })
    val wifiOrder = channels.filter { it.transportType == "WLAN" && !it.isHotspot }
        .sortedWith(policyChannelOrder).map { it.interfaceName }
    val vpnOrder = vpns.values.sortedWith(policyChannelOrder).map { it.interfaceName }
}

/** Discover interfaces before probing, then resolve with the same policy and package snapshot. */
internal class RouteCandidates(
    private val environment: RouteEnvironment,
    private val targets: Map<Int, String>,
    private val backups: Map<String, String>,
    private val autoFailover: Boolean,
    private val lookupPackages: (Int) -> List<String>
) {
    private val packages = mutableMapOf<Int, List<String>>()
    private val owners = environment.vpns.values.map { it.vpnOwnerUid }.filter { it > 0 }.toSet()

    private fun packagesFor(uid: Int) =
        if (uid <= 0) emptyList() else packages.getOrPut(uid) { lookupPackages(uid) }

    private fun isVpnLoop(uid: Int, iface: String): Boolean {
        if (iface !in environment.vpns && !RouteRuleBuilder.isTunnelInterface(iface)) return false
        val owner = environment.vpns[iface]?.vpnOwnerUid ?: -1
        val others = owners - owner
        return VpnRouteLoopGuard.shouldSkip(
            isVpn = true, ownerUid = owner, candidateUid = uid,
            candidatePackageNames = packagesFor(uid), vpnOwnerPackageNames = packagesFor(owner),
            otherVpnOwnerUids = others, otherVpnOwnerPackages = others.flatMapTo(mutableSetOf(), ::packagesFor)
        )
    }

    val resolvedTargets = targets.mapNotNull { (uid, target) ->
        VpnTargets.resolveDynamicTarget(target, environment.simInterfaces, environment.vpnInterfaces)?.let { uid to it }
    }.toMap()

    private val configured = resolvedTargets.entries.filter { (uid, iface) ->
        iface != CHANNEL_DEFAULT && RouteRuleBuilder.isValidUid(uid) &&
            RouteRuleBuilder.isValidInterfaceName(iface) && iface !in environment.hotspots && !isVpnLoop(uid, iface)
    }.groupBy({ it.value }, { it.key })

    val interfaces = buildSet {
        addAll(configured.keys)
        if (autoFailover) addAll(ChannelFailoverResolver.collectBackupCandidateInterfaces(
            backups, environment.simInterfaces, environment.vpnInterfaces
        ))
        if (targets.values.any(PolicyTargets::isWifiOnly)) addAll(environment.wifiOrder)
        if (targets.values.any(PolicyTargets::isVpnOnly)) addAll(environment.vpnOrder)
        removeAll(environment.hotspots)
    }

    // Policy and offline blocks can require rules even without a usable interface.
    val cleanup = targets.none { (uid, target) -> target != CHANNEL_DEFAULT && RouteRuleBuilder.isValidUid(uid) } ||
        (interfaces.isEmpty() && backups.values.none(ChannelFailoverResolver::isBlockOfflineTarget) &&
            targets.values.none(PolicyTargets::isPolicyTarget))

    fun resolve(online: Set<String>): RoutePlan {
        if (cleanup) return RoutePlan.cleanup()
        val live = ChannelFailoverResolver.resolveAssignments(
            rawUidTargets = targets, simInterfaces = environment.simInterfaces,
            onlineInterfaces = online, backupMap = backups, autoFailoverEnabled = autoFailover,
            hotspotInterfaces = environment.hotspots, isVpnLoop = ::isVpnLoop,
            vpnInterfaces = environment.vpnInterfaces, wifiInterfaces = environment.wifiOrder,
            vpnChannelInterfaces = environment.vpnOrder
        )
        return RoutePlan.resolve(targets, configured, live)
    }
}
