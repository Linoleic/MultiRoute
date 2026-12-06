package com.multiroute.util

import com.multiroute.cellular.CellularTargets
import com.multiroute.model.CHANNEL_DEFAULT

/**
 * Pure policy-routing failover resolver.
 *
 * When an assigned channel (interface name or `sim:<subId>` target) is offline or fails
 * connectivity validation, walks the user-configured backup chain with cycle protection until
 * finding the first usable online interface, or falls back to system default if none is available.
 */
object ChannelFailoverResolver {

    data class FailoverResolution(
        val activeChannelMap: Map<String, List<Int>>,
        val fallbackRoutes: Map<String, String>
    )

    fun isValidBackupTarget(target: String): Boolean =
        target != CHANNEL_DEFAULT &&
            (CellularTargets.isSim(target) || VpnTargets.isVpn(target) || RouteRuleBuilder.isValidInterfaceName(target))

    fun wouldCreateCycle(
        backupMap: Map<String, String>,
        source: String,
        candidateBackup: String
    ): Boolean {
        if (source == candidateBackup) return true
        val visited = mutableSetOf(source)
        var current: String? = candidateBackup
        var steps = 0
        while (current != null && steps < 32) {
            if (!visited.add(current)) return true
            current = backupMap[current]
            steps++
        }
        return false
    }

    fun sanitizeBackupMap(raw: Map<String, String>): Map<String, String> {
        if (raw.isEmpty()) return emptyMap()
        val sanitized = LinkedHashMap<String, String>()
        for ((source, backup) in raw) {
            if (!isValidBackupTarget(source) || !isValidBackupTarget(backup)) continue
            if (!wouldCreateCycle(sanitized, source, backup)) {
                sanitized[source] = backup
            }
        }
        return sanitized
    }

    fun collectBackupCandidateInterfaces(
        backupMap: Map<String, String>,
        simInterfaces: Map<String, List<String>>,
        vpnInterfaces: Map<String, List<String>> = emptyMap()
    ): Set<String> {
        if (backupMap.isEmpty()) return emptySet()
        return backupMap.values.mapNotNull { target ->
            VpnTargets.resolveDynamicTarget(target, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)
        }.toSet()
    }

    fun resolveBackupInterface(
        sourceTarget: String,
        primaryIface: String?,
        backupMap: Map<String, String>,
        simInterfaces: Map<String, List<String>>,
        onlineInterfaces: Set<String>,
        disallowedInterfaces: Set<String> = emptySet(),
        maxHops: Int = 8,
        vpnInterfaces: Map<String, List<String>> = emptyMap()
    ): String? {
        var next: String? = backupMap[sourceTarget] ?: primaryIface?.let { backupMap[it] }
        val visited = mutableSetOf(sourceTarget)
        primaryIface?.let(visited::add)

        var hops = 0
        while (next != null && hops < maxHops) {
            if (!visited.add(next)) return null
            val resolved = VpnTargets.resolveDynamicTarget(next, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)
            if (resolved != null && resolved !in disallowedInterfaces && resolved in onlineInterfaces) {
                return resolved
            }
            next = backupMap[next] ?: resolved?.let { backupMap[it] }
            hops++
        }
        return null
    }

    fun resolveAssignments(
        rawUidTargets: Map<Int, String>,
        simInterfaces: Map<String, List<String>>,
        onlineInterfaces: Set<String>,
        backupMap: Map<String, String>,
        autoFailoverEnabled: Boolean,
        hotspotInterfaces: Set<String> = emptySet(),
        isVpnLoop: (uid: Int, iface: String) -> Boolean = { _, _ -> false },
        vpnInterfaces: Map<String, List<String>> = emptyMap()
    ): FailoverResolution {
        val activeMap = linkedMapOf<String, MutableList<Int>>()
        val fallbacks = linkedMapOf<String, String>()

        for ((uid, originalTarget) in rawUidTargets) {
            if (originalTarget == CHANNEL_DEFAULT || !RouteRuleBuilder.isValidUid(uid)) continue
            val primaryIface = VpnTargets.resolveDynamicTarget(originalTarget, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)

            if (primaryIface != null && primaryIface in hotspotInterfaces) continue

            if (primaryIface != null && primaryIface in onlineInterfaces) {
                if (!isVpnLoop(uid, primaryIface)) {
                    activeMap.getOrPut(primaryIface) { mutableListOf() }.add(uid)
                }
            } else if (autoFailoverEnabled) {
                val backupIface = resolveBackupInterface(
                    sourceTarget = originalTarget,
                    primaryIface = primaryIface,
                    backupMap = backupMap,
                    simInterfaces = simInterfaces,
                    onlineInterfaces = onlineInterfaces,
                    disallowedInterfaces = hotspotInterfaces,
                    vpnInterfaces = vpnInterfaces
                )
                if (backupIface != null && !isVpnLoop(uid, backupIface)) {
                    activeMap.getOrPut(backupIface) { mutableListOf() }.add(uid)
                    fallbacks[originalTarget] = backupIface
                }
            }
        }

        return FailoverResolution(
            activeChannelMap = activeMap,
            fallbackRoutes = fallbacks
        )
    }
}
