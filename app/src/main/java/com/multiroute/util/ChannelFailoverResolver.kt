package com.multiroute.util

import com.multiroute.cellular.CellularTargets
import com.multiroute.model.CHANNEL_DEFAULT
import com.multiroute.model.PolicyTargets

/**
 * Pure policy-routing failover resolver.
 *
 * When an assigned channel (interface name or `sim:<subId>` target) is offline or fails
 * connectivity validation, walks the user-configured backup chain with cycle protection until
 * finding the first usable online interface, or falls back to system default if none is available.
 */
object ChannelFailoverResolver {

    /**
     * Sentinel backup value meaning "do not fall back when this channel goes offline; block
     * outbound traffic (`unreachable`) instead to prevent silent IP/network leaks."
     */
    const val BACKUP_BLOCK_OFFLINE = "action:block"

    sealed interface BackupOutcome {
        data class Interface(val iface: String) : BackupOutcome
        data object BlockOffline : BackupOutcome
        data object SystemDefault : BackupOutcome
    }

    data class FailoverResolution(
        val activeChannelMap: Map<String, List<Int>>,
        val fallbackRoutes: Map<String, String>,
        val blockedUids: Set<Int> = emptySet(),
        val strictFailClosedUids: Set<Int> = emptySet()
    )

    fun isBlockOfflineTarget(target: String?): Boolean = target == BACKUP_BLOCK_OFFLINE

    fun isValidBackupTarget(target: String): Boolean =
        target != CHANNEL_DEFAULT &&
            (CellularTargets.isSim(target) || VpnTargets.isVpn(target) || RouteRuleBuilder.isValidInterfaceName(target))

    fun isValidBackupValue(target: String): Boolean =
        isBlockOfflineTarget(target) || isValidBackupTarget(target)

    fun wouldCreateCycle(
        backupMap: Map<String, String>,
        source: String,
        candidateBackup: String
    ): Boolean {
        if (isBlockOfflineTarget(candidateBackup)) return false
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
            if (!isValidBackupTarget(source) || !isValidBackupValue(backup)) continue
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
        return backupMap.values
            .asSequence()
            .filterNot(::isBlockOfflineTarget)
            .mapNotNull { target ->
                VpnTargets.resolveDynamicTarget(target, simInterfaces, vpnInterfaces)
                    ?.takeIf(RouteRuleBuilder::isValidInterfaceName)
            }.toSet()
    }

    fun resolveBackupOutcome(
        sourceTarget: String,
        primaryIface: String?,
        backupMap: Map<String, String>,
        simInterfaces: Map<String, List<String>>,
        onlineInterfaces: Set<String>,
        disallowedInterfaces: Set<String> = emptySet(),
        maxHops: Int = 8,
        vpnInterfaces: Map<String, List<String>> = emptyMap()
    ): BackupOutcome {
        var next: String? = backupMap[sourceTarget] ?: primaryIface?.let { backupMap[it] }
        val visited = mutableSetOf(sourceTarget)
        primaryIface?.let(visited::add)

        var hops = 0
        while (next != null && hops < maxHops) {
            if (isBlockOfflineTarget(next)) return BackupOutcome.BlockOffline
            if (!visited.add(next)) return BackupOutcome.SystemDefault
            val resolved = VpnTargets.resolveDynamicTarget(next, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)
            if (resolved != null && resolved !in disallowedInterfaces && resolved in onlineInterfaces) {
                return BackupOutcome.Interface(resolved)
            }
            next = backupMap[next] ?: resolved?.let { backupMap[it] }
            hops++
        }
        return BackupOutcome.SystemDefault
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
    ): String? = (resolveBackupOutcome(
        sourceTarget = sourceTarget,
        primaryIface = primaryIface,
        backupMap = backupMap,
        simInterfaces = simInterfaces,
        onlineInterfaces = onlineInterfaces,
        disallowedInterfaces = disallowedInterfaces,
        maxHops = maxHops,
        vpnInterfaces = vpnInterfaces
    ) as? BackupOutcome.Interface)?.iface

    private fun terminatesInBlock(
        sourceTarget: String,
        primaryIface: String?,
        backupMap: Map<String, String>,
        simInterfaces: Map<String, List<String>>,
        vpnInterfaces: Map<String, List<String>>,
        maxHops: Int = 8
    ): Boolean {
        var next: String? = backupMap[sourceTarget] ?: primaryIface?.let { backupMap[it] }
        val visited = mutableSetOf(sourceTarget)
        primaryIface?.let(visited::add)
        var hops = 0
        while (next != null && hops < maxHops) {
            if (isBlockOfflineTarget(next)) return true
            if (!visited.add(next)) return false
            val resolved = VpnTargets.resolveDynamicTarget(next, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)
            next = backupMap[next] ?: resolved?.let { backupMap[it] }
            hops++
        }
        return false
    }

    fun resolveAssignments(
        rawUidTargets: Map<Int, String>,
        simInterfaces: Map<String, List<String>>,
        onlineInterfaces: Set<String>,
        backupMap: Map<String, String>,
        autoFailoverEnabled: Boolean,
        hotspotInterfaces: Set<String> = emptySet(),
        isVpnLoop: (uid: Int, iface: String) -> Boolean = { _, _ -> false },
        vpnInterfaces: Map<String, List<String>> = emptyMap(),
        wifiInterfaces: List<String> = emptyList(),
        vpnChannelInterfaces: List<String> = emptyList()
    ): FailoverResolution {
        val activeMap = linkedMapOf<String, MutableList<Int>>()
        val fallbacks = linkedMapOf<String, String>()
        val blocked = linkedSetOf<Int>()
        val strictFailClosed = linkedSetOf<Int>()

        for ((uid, originalTarget) in rawUidTargets) {
            if (originalTarget == CHANNEL_DEFAULT || !RouteRuleBuilder.isValidUid(uid)) continue
            if (PolicyTargets.isBlock(originalTarget)) {
                blocked.add(uid)
                continue
            }
            if (PolicyTargets.isWifiOnly(originalTarget)) {
                val wifiIface = wifiInterfaces.firstOrNull {
                    RouteRuleBuilder.isValidInterfaceName(it) &&
                        it in onlineInterfaces &&
                        it !in hotspotInterfaces
                }
                if (wifiIface != null) {
                    activeMap.getOrPut(wifiIface) { mutableListOf() }.add(uid)
                    strictFailClosed.add(uid)
                } else {
                    blocked.add(uid)
                }
                continue
            }
            if (PolicyTargets.isVpnOnly(originalTarget)) {
                val vpnIface = vpnChannelInterfaces.firstOrNull {
                    RouteRuleBuilder.isValidInterfaceName(it) &&
                        it in onlineInterfaces &&
                        it !in hotspotInterfaces &&
                        !isVpnLoop(uid, it)
                }
                if (vpnIface != null) {
                    activeMap.getOrPut(vpnIface) { mutableListOf() }.add(uid)
                    strictFailClosed.add(uid)
                } else {
                    blocked.add(uid)
                }
                continue
            }
            val primaryIface = VpnTargets.resolveDynamicTarget(originalTarget, simInterfaces, vpnInterfaces)
                ?.takeIf(RouteRuleBuilder::isValidInterfaceName)

            if (primaryIface != null && primaryIface in hotspotInterfaces) continue

            val directBlock = isBlockOfflineTarget(
                backupMap[originalTarget] ?: primaryIface?.let { backupMap[it] }
            )
            val chainBlocks = directBlock ||
                (autoFailoverEnabled && terminatesInBlock(originalTarget, primaryIface, backupMap, simInterfaces, vpnInterfaces))

            if (primaryIface != null && primaryIface in onlineInterfaces) {
                if (!isVpnLoop(uid, primaryIface)) {
                    activeMap.getOrPut(primaryIface) { mutableListOf() }.add(uid)
                    if (chainBlocks) {
                        strictFailClosed.add(uid)
                    }
                }
            } else if (directBlock) {
                blocked.add(uid)
                fallbacks[originalTarget] = BACKUP_BLOCK_OFFLINE
            } else if (autoFailoverEnabled) {
                when (val outcome = resolveBackupOutcome(
                    sourceTarget = originalTarget,
                    primaryIface = primaryIface,
                    backupMap = backupMap,
                    simInterfaces = simInterfaces,
                    onlineInterfaces = onlineInterfaces,
                    disallowedInterfaces = hotspotInterfaces,
                    vpnInterfaces = vpnInterfaces
                )) {
                    is BackupOutcome.Interface -> {
                        if (!isVpnLoop(uid, outcome.iface)) {
                            activeMap.getOrPut(outcome.iface) { mutableListOf() }.add(uid)
                            fallbacks[originalTarget] = outcome.iface
                            if (chainBlocks) {
                                strictFailClosed.add(uid)
                            }
                        }
                    }
                    BackupOutcome.BlockOffline -> {
                        blocked.add(uid)
                        fallbacks[originalTarget] = BACKUP_BLOCK_OFFLINE
                    }
                    BackupOutcome.SystemDefault -> Unit
                }
            }
        }

        return FailoverResolution(
            activeChannelMap = activeMap,
            fallbackRoutes = fallbacks,
            blockedUids = blocked,
            strictFailClosedUids = strictFailClosed
        )
    }
}
