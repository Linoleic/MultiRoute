package com.multiroute.util

import android.content.Context
import android.util.Log
import com.multiroute.model.NetworkChannel
import com.multiroute.data.TrafficHistoryStore
import com.multiroute.data.TrafficSnapshotCollector
import kotlinx.coroutines.CancellationException

/** The caller holds the route gate. Take the capture lock only inside that gate. */
internal class RouteAccounting(
    private val shell: RootShellExecutor,
    private val firewall: FirewallSupport
) {
    private companion object { const val TAG = "MultiRoute-SU" }

    private val statsSlotAllocator = StatsSlotAllocator()
    @Volatile private var verification: EgressVerificationWindow? = null

    // A cold process may still have accounting rules. Read them without guessing the route.
    fun hasAppTrafficTargets(): Boolean = verification?.expected?.isNotEmpty() ?: true

    fun readAppTrafficStats(): Map<Int, AppTrafficSnapshot> {
        val lines = shell.executeShellWithOutput(RouteRuleBuilder.buildStatsReadCommand(), timeoutSeconds = 4)
        val counters = AppTrafficStatsParser.parseBidirectionalChainOutput(lines)
        val window = verification ?: EgressVerificationWindow()
        return window.summarize(counters)
    }

    // Caller holds the route gate, including when resetting all history.
    fun resetAppTrafficStatsLocked(): Boolean {
        val ok = shell.executeCommand(RouteRuleBuilder.buildStatsResetCommands(), timeoutSeconds = 3)
        verification = if (ok) verification?.let { EgressVerificationWindow(it.expected) } else null
        return ok
    }

    fun invalidate() {
        verification = null
    }

    private val connmarkSupported by lazy {
        shell.executeCommand(RouteRuleBuilder.buildConnmarkProbeCommand(), timeoutSeconds = 2)
    }

    suspend fun reconcile(context: Context, kernel: KernelRoutePlan, readyRuntimeChannels: List<NetworkChannel>): Boolean {
        val activeChannelMap = kernel.routes.live.activeChannelMap
        val routedUids = activeChannelMap.values.flatten()
        val physicalRoutedUids = activeChannelMap
            .filterKeys { RouteRuleBuilder.isValidInterfaceName(it) && it !in kernel.vpnInterfaces && !RouteRuleBuilder.isTunnelInterface(it) }
            .values
            .flatten()
        val physicalExtraV6Prefixes = kernel.prefixes
            .filterKeys { it !in kernel.vpnInterfaces && !RouteRuleBuilder.isTunnelInterface(it) }
            .values
            .flatten()
            .filter { it.contains(':') && RouteRuleBuilder.isValidPrefix(it) && !RouteRuleBuilder.isLinkLocalIpv6Prefix(it) }
            .distinct()
            .sorted()
        val vpnPassthroughList = kernel.passthrough
            .map { it.ownerUid to it.prefixes.filter(RouteRuleBuilder::isValidPrefix).distinct().sorted() }
            .filter { it.second.isNotEmpty() }
            .sortedBy { it.first }
        val accountingIfaces = readyRuntimeChannels.filterNot { it.isHotspot }.map { it.interfaceName } + activeChannelMap.keys
        val accounting = syncStatsAccounting(
            context = context,
            channels = readyRuntimeChannels,
            ipv6 = kernel.ipv6,
            routedUids = routedUids,
            accountingInterfaces = accountingIfaces,
            lanBypassUids = physicalRoutedUids,
            lanBypassExtraPrefixes = physicalExtraV6Prefixes,
            vpnPassthroughCidrs = vpnPassthroughList
        )
        verification = accounting?.let {
            (verification ?: EgressVerificationWindow()).applied(activeChannelMap, it)
        }
        return accounting != null
    }

    private suspend fun syncStatsAccounting(
        context: Context,
        channels: List<NetworkChannel>,
        ipv6: Ipv6KernelCapabilities,
        routedUids: Collection<Int>,
        accountingInterfaces: Collection<String>,
        lanBypassUids: Collection<Int> = emptyList(),
        lanBypassExtraPrefixes: Collection<String> = emptyList(),
        vpnPassthroughCidrs: List<Pair<Int, List<String>>> = emptyList()
    ): List<StatsUpdate>? {
        return try {
            val bidirectional = routedUids.isNotEmpty() && connmarkSupported
            val slots = if (bidirectional) statsSlotAllocator.assign(routedUids) else emptyMap()
            fun commands(rx: Boolean) = RouteRuleBuilder.buildStatsAccountingCommands(
                routedUids, accountingInterfaces, rx, lanBypassUids.toSet(),
                lanBypassExtraPrefixes, vpnPassthroughCidrs, slots
            )
            val families = buildMap {
                put(RouteRuleBuilder.IPTABLES_BIN, firewall.restore4)
                if (ipv6.ip6tablesMangle) put(RouteRuleBuilder.IP6TABLES_BIN, firewall.restore6)
            }
            TrafficSnapshotCollector.withAccountingLock {
                val snapshots = families.mapValues { (binary, restore) ->
                    val result = shell.runCommand(StatsFirewall.read(binary, restore), sensitive = true)
                    check(result.completedCleanly && result.exitCode == 0) { "Stats inventory failed" }
                    result.output
                }
                fun plans(rx: Boolean): List<StatsUpdate> {
                    val desired = commands(rx)
                    return snapshots.map { (binary, lines) -> StatsFirewall.plan(binary, lines, desired) }
                }
                var updates = plans(bidirectional)
                if (updates.all { it.edits.isEmpty() }) {
                    if (routedUids.isEmpty()) statsSlotAllocator.clear()
                    Log.d(TAG, "Stats rules unchanged; reused live counters")
                    return@withAccountingLock updates
                }
                // Check CONNMARK support before either address family changes. Never replay
                // positional edits after an ambiguous write or downgrade on a lock timeout.
                if (bidirectional && updates.any { update ->
                        update.edits.any { " -j CONNMARK " in it } && families.getValue(update.binary) &&
                            !shell.executeCommand(update.script(restore = true, test = true))
                    }) {
                    if (updates.any { it.counters.isNotEmpty() }) {
                        Log.w(TAG, "Stats dry run failed; retaining existing accounting")
                        return@withAccountingLock null
                    }
                    updates = plans(false)
                }
                if (updates.any { it.removed.isNotEmpty() }) {
                    TrafficSnapshotCollector.checkpointAppStats(
                        context, StatsFirewall.sum(updates.map { it.counters }), channels
                    )
                }
                for (update in updates) {
                    if (update.edits.isEmpty()) continue
                    val result = shell.runCommand(
                        update.script(families.getValue(update.binary)),
                        timeoutSeconds = 30L,
                        retryStaleSession = false
                    )
                    check(result.completedCleanly && result.exitCode == 0) { "Stats update failed" }
                    if (update.removed.isNotEmpty()) TrafficHistoryStore.retireCounters(context, update.removed)
                }
                if (routedUids.isEmpty()) statsSlotAllocator.clear()
                updates
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w(TAG, "Stats reconciliation incomplete; will recheck next sync (${error.javaClass.simpleName})")
            null
        }
    }
}
