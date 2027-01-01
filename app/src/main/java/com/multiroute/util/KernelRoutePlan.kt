package com.multiroute.util

import com.multiroute.util.VpnIntranetPassthroughPolicy.VpnPassthroughTarget

internal data class BootRestore(
    val script: String,
    val interfaces: Set<String>,
    val vpnInterfaces: Set<String>,
    val clearOnBoot: Set<Int>
)

/** Network inputs captured once. Live DNS and batch flags must never leak into service.d. */
internal class KernelRoutePlan(
    val routes: RoutePlan,
    val ipv6: Ipv6KernelCapabilities,
    val disabledUids: Set<Int>,
    val vpnInterfaces: Set<String>,
    val splitVpns: Set<String>,
    val passthrough: List<VpnPassthroughTarget>,
    val prefixes: Map<String, List<String>> = emptyMap(),
    val resolvers: Map<String, List<String>> = emptyMap(),
    val vpnOwners: Set<Int> = emptySet()
) {
    fun liveScript(batch: Boolean, restore4: Boolean, restore6: Boolean) =
        RouteRuleBuilder.buildFullSyncScript(
            routes.live.activeChannelMap, prefixes,
            channelResolvers = resolvers,
            vpnInterfaces = vpnInterfaces,
            dnsExcludedUids = vpnOwners,
            vpnCidrTargets = passthrough,
            ipv6DisabledUids = disabledUids,
            ipv6Capabilities = ipv6,
            offlineBlockedUids = routes.live.blockedUids,
            strictFailClosedUids = routes.live.strictFailClosedUids,
            useIpBatch = batch, restoreDns4 = restore4, restoreDns6 = restore6
        )

    fun bootRestore(managed: Set<Int>): BootRestore? {
        val cidrIfaces = passthrough.map { it.interfaceName }.toSet()
        val interfaces = routes.bootRoutes.keys + cidrIfaces
        val clear = routes.clearOnBoot(managed)
        if (interfaces.isEmpty() && disabledUids.isEmpty() && routes.bootBlocked.isEmpty()) {
            return if (managed.isEmpty()) null else BootRestore("", emptySet(), emptySet(), clear)
        }
        val script = RouteRuleBuilder.buildFullSyncScript(
            routes.bootRoutes, prefixes,
            vpnInterfaces = vpnInterfaces,
            vpnCidrTargets = passthrough,
            ipv6DisabledUids = disabledUids,
            ipv6Capabilities = ipv6,
            offlineBlockedUids = routes.bootBlocked,
            strictFailClosedUids = routes.live.strictFailClosedUids
        )
        return BootRestore(script, interfaces, splitVpns + cidrIfaces, clear)
    }
}
