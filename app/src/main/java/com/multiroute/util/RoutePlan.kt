package com.multiroute.util

import com.multiroute.cellular.CellularTargets
import com.multiroute.hook.CellularDefaultNetworkPolicy
import com.multiroute.model.PolicyTargets
import com.multiroute.util.ChannelFailoverResolver.FailoverResolution

/** One resolution drives the kernel, hook snapshot and boot restore, without Android I/O. */
internal class RoutePlan private constructor(
    val live: FailoverResolution,
    val dynamicUids: Set<Int>,
    val bootRoutes: Map<String, List<Int>>,
    val bootBlocked: Set<Int>
) {
    val cellularUids = cellular(live.activeChannelMap)
    private val staticCellular = cellular(bootRoutes)

    fun clearOnBoot(managed: Set<Int>): Set<Int> = managed - staticCellular

    private fun cellular(routes: Map<String, List<Int>>) =
        routes.filterKeys(CellularDefaultNetworkPolicy::isCellular).values.flatten().toSet()

    companion object {
        fun cleanup() = RoutePlan(FailoverResolution(emptyMap(), emptyMap()), emptySet(), emptyMap(), emptySet())

        fun resolve(
            targets: Map<Int, String>,
            configured: Map<String, List<Int>>,
            live: FailoverResolution
        ): RoutePlan {
            val dynamic = targets.filterValues {
                PolicyTargets.isWifiOnly(it) || PolicyTargets.isVpnOnly(it) ||
                    CellularTargets.isSim(it) || VpnTargets.isVpn(it)
            }.keys
            // Offline primary rules may be restored, but dynamic interfaces need a fresh resolution.
            val bootRoutes = live.activeChannelMap.ifEmpty { configured }.mapValues { (_, uids) ->
                uids.filterNot { it in dynamic }
            }.filterValues { it.isNotEmpty() }
            val bootBlocked = targets.filterValues { PolicyTargets.isBlock(it) || PolicyTargets.isVpnOnly(it) }.keys
            val offline = live.activeChannelMap.isEmpty() && live.blockedUids.isEmpty()
            return RoutePlan(live, if (offline) emptySet() else dynamic, bootRoutes, bootBlocked)
        }
    }
}
