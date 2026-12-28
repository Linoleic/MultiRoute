package com.multiroute.data

import android.content.Context
import android.provider.Settings
import com.multiroute.model.NetworkChannel
import com.multiroute.util.AppTrafficStatsParser
import com.multiroute.util.NetworkUtils
import com.multiroute.util.ProcNetDevParser
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.VpnTargets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Captures `/proc/net/dev` interface counters and `MULTIROUTE_STATS` per-UID egress counters
 * locally and persists them into [TrafficHistoryStore] with zero outbound network traffic.
 */
object TrafficSnapshotCollector {
    private val captureMutex = Mutex()

    suspend fun captureAndPersist(
        context: Context,
        activeChannels: List<NetworkChannel>? = null,
        appMetaByUid: Map<Int, AppTrafficMeta>? = null
    ): Boolean = withContext(Dispatchers.IO) {
        captureMutex.withLock {
            runCatching {
                val procLines = SuHelper.executeShellWithOutput("cat /proc/net/dev", timeoutSeconds = 2)
                val procCounters = ProcNetDevParser.parse(procLines)
                val statsLines = SuHelper.executeShellWithOutput(
                    RouteRuleBuilder.buildStatsReadCommand(),
                    timeoutSeconds = 3
                )
                val appCounters = AppTrafficStatsParser.parseBidirectionalChainOutput(statsLines)
                if (procCounters.isEmpty() && appCounters.isEmpty()) return@withLock false

                val bootCount = runCatching {
                    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
                }.getOrDefault(-1)

                val channels = activeChannels ?: runCatching {
                    NetworkUtils.getActiveChannels(context)
                }.getOrDefault(emptyList())

                val channelMetaByIface = LinkedHashMap<String, ChannelTrafficMeta>(channels.size)
                for (ch in channels) {
                    val key = if (ch.isHotspot) "hotspot:${ch.interfaceName}" else ch.id
                    val transportType = if (ch.isHotspot) "hotspot" else ch.transportType
                    val label = if (VpnTargets.isVpn(ch.id)) {
                        NetworkUtils.savedTargetLabel(context, ch.id)
                    } else {
                        NetworkUtils.channelLabel(context, ch)
                    }
                    channelMetaByIface[ch.interfaceName] = ChannelTrafficMeta(
                        key = key,
                        interfaceName = ch.interfaceName,
                        label = label,
                        transportType = transportType
                    )
                }

                val resolvedAppMeta = appMetaByUid ?: resolveAppMetaFromRules(context, appCounters.keys)
                TrafficHistoryStore.recordSnapshotBidirectional(
                    context = context,
                    procCounters = procCounters,
                    appCounters = appCounters,
                    bootCount = bootCount,
                    channelMetaByIface = channelMetaByIface,
                    appMetaByUid = resolvedAppMeta
                )
                true
            }.getOrDefault(false)
        }
    }

    /** Serialize kernel reads, history writes and edits with scheduled samples and manual resets. */
    internal suspend fun <T> withAccountingLock(block: () -> T): T = captureMutex.withLock { block() }

    internal fun checkpointAppStats(
        context: Context,
        appCounters: com.multiroute.util.StatsCounters,
        channels: List<NetworkChannel>
    ) {
        val vpnMeta = channels.filter { it.isVpn && !it.isHotspot }.associate { ch ->
            val label = if (VpnTargets.isVpn(ch.id)) NetworkUtils.savedTargetLabel(context, ch.id)
                else NetworkUtils.channelLabel(context, ch)
            ch.interfaceName to ChannelTrafficMeta(ch.id, ch.interfaceName, label, ch.transportType)
        }
        TrafficHistoryStore.recordSnapshotBidirectional(
            context = context,
            procCounters = emptyMap(),
            appCounters = appCounters,
            bootCount = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1),
            channelMetaByIface = vpnMeta,
            appMetaByUid = resolveAppMetaFromRules(context, appCounters.keys)
        )
    }

    suspend fun clearAllHistory(context: Context) = withContext(Dispatchers.IO) {
        SuHelper.withRouteConfigLock {
            captureMutex.withLock {
                runCatching { SuHelper.resetAppTrafficStatsLocked() }
                val procCounters = runCatching {
                    ProcNetDevParser.parse(SuHelper.executeShellWithOutput("cat /proc/net/dev", timeoutSeconds = 2))
                }.getOrDefault(emptyMap())
                val bootCount = runCatching {
                    Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1)
                }.getOrDefault(-1)
                TrafficHistoryStore.clearHistory(context, procCounters, bootCount)
            }
        }
    }

    private fun resolveAppMetaFromRules(
        context: Context,
        uids: Collection<Int>
    ): Map<Int, AppTrafficMeta> {
        if (uids.isEmpty()) return emptyMap()
        val pm = context.packageManager
        val result = LinkedHashMap<Int, AppTrafficMeta>(uids.size)
        for (uid in uids) {
            if (!RouteRuleBuilder.isValidUid(uid)) continue
            val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList().orEmpty() }.getOrDefault(emptyList())
            val primaryPkg = pkgs.firstOrNull()
            val label = if (primaryPkg != null) {
                runCatching {
                    val info = pm.getApplicationInfo(primaryPkg, 0)
                    pm.getApplicationLabel(info).toString()
                }.getOrDefault(primaryPkg)
            } else {
                "UID $uid"
            }
            val userId = uid / 100000
            val key = if (primaryPkg != null) RouteRuleBuilder.ruleKey(primaryPkg, userId) else "uid:$uid"
            val displayLabel = if (userId > 0 && !label.endsWith("($userId)")) "$label ($userId)" else label
            result[uid] = AppTrafficMeta(key = key, uid = uid, label = displayLabel)
        }
        return result
    }
}
