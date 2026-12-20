package com.multiroute.util

import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class LiveEscapeSeverity {
    NONE,
    HISTORICAL_MIXED,
    ACTIVE_ESCAPE
}

data class LiveChannelInterfaceRate(
    val interfaceName: String,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val totalBytes: Long,
    val totalPackets: Long,
    val sharePercent: Int,
    val isExpected: Boolean,
    val fromKernelStats: Boolean,
    val hasOutboundProof: Boolean = true
) {
    val combinedBytesPerSec: Long get() = rxBytesPerSec + txBytesPerSec
}

data class LiveAppEgressState(
    val uid: Int,
    val expectedInterface: String?,
    val verification: AppEgressVerificationState,
    val escapeSeverity: LiveEscapeSeverity,
    val escapeRxBytesPerSec: Long,
    val escapeTxBytesPerSec: Long,
    val totalRxBytesPerSec: Long,
    val totalTxBytesPerSec: Long,
    val totalBytes: Long,
    val totalPackets: Long,
    val channels: List<LiveChannelInterfaceRate>,
    val primaryInterface: String?,
    val fromKernelStats: Boolean
) {
    val escapeCombinedBytesPerSec: Long get() = escapeRxBytesPerSec + escapeTxBytesPerSec
    val totalCombinedBytesPerSec: Long get() = totalRxBytesPerSec + totalTxBytesPerSec
}

data class LiveChannelAppRate(
    val uid: Int,
    val pid: Int,
    val label: String,
    val interfaceName: String,
    val rxBytesPerSec: Long,
    val txBytesPerSec: Long,
    val totalBytes: Long,
    val expectedInterface: String?,
    val isRouted: Boolean,
    val isEscapingHere: Boolean,
    val fromKernelStats: Boolean,
    val processEntry: LiveProcessTrafficEntry?
) {
    val combinedBytesPerSec: Long get() = rxBytesPerSec + txBytesPerSec
}

data class LiveBidirectionalSnapshot(
    val byUid: Map<Int, LiveAppEgressState> = emptyMap(),
    val byInterface: Map<String, List<LiveChannelAppRate>> = emptyMap(),
    val escapingApps: List<LiveAppEgressState> = emptyList(),
    val fusedProcesses: List<LiveProcessTrafficEntry> = emptyList(),
    val sampledAtMs: Long = 0L
)

/**
 * Pure JVM helper that maps socket local addresses from `ss` back to active [NetworkChannel]
 * interface names (handling CIDR suffixes, IPv6 zone IDs, and `::ffff:` IPv4-mapped addresses).
 */
object LiveInterfaceIpMatcher {

    internal fun normalizeIp(raw: String): String {
        var s = raw.trim().lowercase()
        if (s.startsWith("[") && s.contains("]")) {
            s = s.substringAfter("[").substringBefore("]")
        }
        s = s.substringBefore("/")
        s = s.substringBefore("%")
        if (s.startsWith("::ffff:")) {
            s = s.removePrefix("::ffff:")
        }
        return s.trim()
    }

    internal fun isLoopbackOrWildcard(ip: String): Boolean {
        if (ip.isEmpty() || ip == "*" || ip == "0.0.0.0" || ip == "::") return true
        if (ip.startsWith("127.") || ip == "::1") return true
        return false
    }

    fun buildIpToInterfaceMap(channels: List<NetworkChannel>): Map<String, String> {
        val map = LinkedHashMap<String, String>()
        for (ch in channels) {
            if (ch.interfaceName.isBlank()) continue
            val candidates = buildList {
                if (!ch.ipAddress.isNullOrBlank()) add(ch.ipAddress)
                addAll(ch.allIpAddresses)
            }
            for (raw in candidates) {
                val ip = normalizeIp(raw)
                if (!isLoopbackOrWildcard(ip)) {
                    map.putIfAbsent(ip, ch.interfaceName)
                }
            }
        }
        return map
    }

    fun resolveInterface(
        localAddr: String,
        ipToInterface: Map<String, String>,
        knownInterfaces: Set<String>
    ): String? {
        val trimmed = localAddr.trim()
        val zoneIdx = trimmed.indexOf('%')
        if (zoneIdx in 1 until trimmed.lastIndex) {
            val zone = trimmed.substring(zoneIdx + 1)
            if (zone in knownInterfaces) return zone
        }
        val ip = normalizeIp(trimmed)
        if (isLoopbackOrWildcard(ip)) return null
        return ipToInterface[ip]
    }
}

/**
 * Resolves the active expected interface per routed UID for live escape verification,
 * excluding apps whose target (or failover) interface is currently offline and allowed
 * to fall back to the system default network.
 */
internal fun resolveExpectedInterfacesForStats(
    apps: List<AppItem>,
    channels: List<NetworkChannel>,
    effectiveTargetsByRuleKey: Map<String, String>,
    activeFailovers: Map<String, String>,
    defaultChannelId: String
): Map<Int, String> {
    val channelsById = channels.associateBy { it.id }
    val activeIfaces = channels.mapNotNullTo(HashSet()) { ch ->
        ch.interfaceName.takeIf(RouteRuleBuilder::isValidInterfaceName)
    }
    val expected = LinkedHashMap<Int, String>()
    for (app in apps) {
        if (!RouteRuleBuilder.isValidUid(app.uid)) continue
        val rawTarget = effectiveTargetsByRuleKey[app.ruleKey] ?: app.targetChannelId
        if (rawTarget == defaultChannelId) continue
        val resolvedChannel = channelsById[rawTarget] ?: channels.firstOrNull { it.interfaceName == rawTarget }
        val rawIface = resolvedChannel?.interfaceName ?: rawTarget
        val activeIface = activeFailovers[rawTarget]
            ?: activeFailovers[rawIface]
            ?: rawIface
        val finalIface = channelsById[activeIface]?.interfaceName ?: activeIface
        if (RouteRuleBuilder.isValidInterfaceName(finalIface) && finalIface in activeIfaces) {
            expected[app.uid] = finalIface
        }
    }
    return expected
}

/**
 * Dual-source live bidirectional traffic tracker combining:
 * 1) Kernel `MULTIROUTE_STATS` / `MULTIROUTE_STATS_IN` per-UID × interface counters (TCP + UDP/QUIC)
 * 2) `ss -tunapei` socket-level connections mapped to channel interfaces via local IP.
 */
class LiveBidirectionalTrafficTracker(
    private val staleGapMs: Long = 15_000L
) {
    private val prevKernelCounters = HashMap<Pair<Int, String>, Pair<Long, Long>>()
    private var prevSampledAtMs: Long = 0L

    fun reset() {
        prevKernelCounters.clear()
        prevSampledAtMs = 0L
    }

    fun update(
        processSnapshot: LiveProcessSnapshot,
        kernelSnapshots: Map<Int, AppTrafficSnapshot>,
        channels: List<NetworkChannel>,
        expectedInterfacesByUid: Map<Int, String>,
        appLabelByUid: Map<Int, String> = emptyMap(),
        nowMs: Long = processSnapshot.sampledAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
    ): LiveBidirectionalSnapshot {
        val elapsedMs = if (prevSampledAtMs > 0L) nowMs - prevSampledAtMs else 0L
        val validDeltaWindow = elapsedMs in 1..staleGapMs

        val nextKernelCounters = HashMap<Pair<Int, String>, Pair<Long, Long>>()
        val byUid = LinkedHashMap<Int, LiveAppEgressState>()
        val byInterfaceRaw = LinkedHashMap<String, MutableList<LiveChannelAppRate>>()
        val escapingApps = ArrayList<LiveAppEgressState>()

        val procsByUid = processSnapshot.processes.groupBy { it.uid }
        val primaryProcByUid = HashMap<Int, LiveProcessTrafficEntry>(procsByUid.size)
        for ((uid, list) in procsByUid) {
            val primary = list.maxWithOrNull(
                compareBy<LiveProcessTrafficEntry> { it.combinedBytesPerSec }
                    .thenBy { it.hasExternalActivity }
                    .thenBy { it.openTcpRxBytes + it.openTcpTxBytes }
                    .thenBy { it.pid }
            )
            if (primary != null) primaryProcByUid[uid] = primary
        }

        // 1. Routed UIDs from kernel MULTIROUTE_STATS (authoritative bidirectional TCP + UDP/QUIC)
        val routedUids = (expectedInterfacesByUid.keys + kernelSnapshots.keys).toSortedSet()
        for (uid in routedUids) {
            val snap = kernelSnapshots[uid]
            val expectedIface = expectedInterfacesByUid[uid] ?: snap?.expectedInterface
            val breakdown = snap?.breakdown.orEmpty()
            val totalBytes = snap?.totalBytes ?: 0L
            val totalPackets = snap?.totalPackets ?: 0L

            var sumRxSec = 0L
            var sumTxSec = 0L
            var escapeRxSec = 0L
            var escapeTxSec = 0L
            val ifaceRates = ArrayList<LiveChannelInterfaceRate>(breakdown.size)

            for (item in breakdown) {
                val key = uid to item.interfaceName
                val prev = prevKernelCounters[key]
                var rxSec = 0L
                var txSec = 0L
                if (validDeltaWindow && prev != null) {
                    val rxDelta = if (item.rxBytes >= prev.first) item.rxBytes - prev.first else 0L
                    val txDelta = if (item.txBytes >= prev.second) item.txBytes - prev.second else 0L
                    rxSec = ((rxDelta.toDouble() * 1000.0) / elapsedMs.toDouble()).roundToLong()
                    txSec = ((txDelta.toDouble() * 1000.0) / elapsedMs.toDouble()).roundToLong()
                }
                nextKernelCounters[key] = item.rxBytes to item.txBytes

                val isExpected = expectedIface == null || item.interfaceName == expectedIface
                val hasOutboundProof = item.txPackets > 0L || item.txBytes > 0L
                val isConfirmedEscapeInterface = !isExpected && hasOutboundProof
                sumRxSec += rxSec
                sumTxSec += txSec
                if (isConfirmedEscapeInterface) {
                    escapeRxSec += rxSec
                    escapeTxSec += txSec
                }
                ifaceRates.add(
                    LiveChannelInterfaceRate(
                        interfaceName = item.interfaceName,
                        rxBytesPerSec = rxSec,
                        txBytesPerSec = txSec,
                        totalBytes = item.bytes,
                        totalPackets = item.packets,
                        sharePercent = item.sharePercent,
                        isExpected = isExpected,
                        fromKernelStats = true,
                        hasOutboundProof = hasOutboundProof
                    )
                )
            }

            val sortedRates = ifaceRates.sortedWith(
                compareByDescending<LiveChannelInterfaceRate> { it.combinedBytesPerSec }
                    .thenByDescending { it.totalBytes }
                    .thenBy { it.interfaceName }
            )
            val verification = snap?.verification ?: AppEgressVerificationState.NO_TRAFFIC
            val severity = when {
                expectedIface == null -> LiveEscapeSeverity.NONE
                (escapeRxSec + escapeTxSec) > 0L || verification == AppEgressVerificationState.MISMATCH ->
                    LiveEscapeSeverity.ACTIVE_ESCAPE
                verification == AppEgressVerificationState.MIXED ->
                    LiveEscapeSeverity.HISTORICAL_MIXED
                else -> LiveEscapeSeverity.NONE
            }
            val primaryIface = sortedRates.firstOrNull { it.combinedBytesPerSec > 0L }?.interfaceName
                ?: sortedRates.firstOrNull()?.interfaceName
                ?: expectedIface

            val appState = LiveAppEgressState(
                uid = uid,
                expectedInterface = expectedIface,
                verification = verification,
                escapeSeverity = severity,
                escapeRxBytesPerSec = escapeRxSec,
                escapeTxBytesPerSec = escapeTxSec,
                totalRxBytesPerSec = sumRxSec,
                totalTxBytesPerSec = sumTxSec,
                totalBytes = totalBytes,
                totalPackets = totalPackets,
                channels = sortedRates,
                primaryInterface = primaryIface,
                fromKernelStats = true
            )
            byUid[uid] = appState
            if (severity != LiveEscapeSeverity.NONE) {
                escapingApps.add(appState)
            }
        }

        prevKernelCounters.clear()
        prevKernelCounters.putAll(nextKernelCounters)
        prevSampledAtMs = nowMs

        // 2. Unrouted UIDs mapped via `ss` socket local addresses -> NetworkChannel interfaces
        val ipToInterface = LiveInterfaceIpMatcher.buildIpToInterfaceMap(channels)
        val knownInterfaces = channels.mapTo(HashSet()) { it.interfaceName }

        for ((uid, procList) in procsByUid) {
            if (uid in byUid) continue
            val ifaceAgg = LinkedHashMap<String, LongArray>() // [rxSec, txSec, openBytes, sockCount]
            for (proc in procList) {
                for (conn in proc.connections) {
                    val iface = LiveInterfaceIpMatcher.resolveInterface(
                        conn.localAddr,
                        ipToInterface,
                        knownInterfaces
                    ) ?: continue
                    val acc = ifaceAgg.getOrPut(iface) { LongArray(4) }
                    acc[0] += conn.rxBytesPerSec
                    acc[1] += conn.txBytesPerSec
                    acc[2] += conn.rxBytes + conn.txBytes
                    acc[3] += 1L
                }
            }
            if (ifaceAgg.isEmpty()) continue

            val totalRate = ifaceAgg.values.sumOf { it[0] + it[1] }
            val totalOpen = ifaceAgg.values.sumOf { it[2] }
            val denom = if (totalRate > 0L) totalRate.toDouble() else totalOpen.toDouble()
            val rates = ifaceAgg.entries.map { (iface, acc) ->
                val num = if (totalRate > 0L) (acc[0] + acc[1]).toDouble() else acc[2].toDouble()
                val share = if (denom > 0.0) ((num * 100.0) / denom).roundToInt().coerceIn(0, 100) else 0
                LiveChannelInterfaceRate(
                    interfaceName = iface,
                    rxBytesPerSec = acc[0],
                    txBytesPerSec = acc[1],
                    totalBytes = acc[2],
                    totalPackets = acc[3],
                    sharePercent = share,
                    isExpected = true,
                    fromKernelStats = false
                )
            }.sortedWith(
                compareByDescending<LiveChannelInterfaceRate> { it.combinedBytesPerSec }
                    .thenByDescending { it.totalBytes }
                    .thenBy { it.interfaceName }
            )

            val sumRx = rates.sumOf { it.rxBytesPerSec }
            val sumTx = rates.sumOf { it.txBytesPerSec }
            byUid[uid] = LiveAppEgressState(
                uid = uid,
                expectedInterface = null,
                verification = if (totalOpen > 0L || totalRate > 0L) {
                    AppEgressVerificationState.VERIFIED
                } else {
                    AppEgressVerificationState.NO_TRAFFIC
                },
                escapeSeverity = LiveEscapeSeverity.NONE,
                escapeRxBytesPerSec = 0L,
                escapeTxBytesPerSec = 0L,
                totalRxBytesPerSec = sumRx,
                totalTxBytesPerSec = sumTx,
                totalBytes = totalOpen,
                totalPackets = rates.sumOf { it.totalPackets },
                channels = rates,
                primaryInterface = rates.firstOrNull()?.interfaceName,
                fromKernelStats = false
            )
        }

        // 3. Fuse `fusedProcesses`: boost routed UID primary process with kernel bidirectional rates,
        // and synthesize entries for active UDP/QUIC or escaping routed UIDs missing from `ss`.
        val fused = ArrayList<LiveProcessTrafficEntry>(processSnapshot.processes.size + byUid.size)
        val handledRoutedUids = HashSet<Int>()

        for (proc in processSnapshot.processes) {
            val appState = byUid[proc.uid]
            val primary = primaryProcByUid[proc.uid]
            if (appState != null && appState.fromKernelStats && primary?.pid == proc.pid) {
                handledRoutedUids.add(proc.uid)
                val rxSec = maxOf(proc.rxBytesPerSec, appState.totalRxBytesPerSec)
                val txSec = maxOf(proc.txBytesPerSec, appState.totalTxBytesPerSec)
                fused.add(
                    proc.copy(
                        rxBytesPerSec = rxSec,
                        txBytesPerSec = txSec,
                        hasExternalActivity = proc.hasExternalActivity ||
                            (rxSec + txSec > 0L) ||
                            appState.escapeSeverity != LiveEscapeSeverity.NONE
                    )
                )
            } else {
                fused.add(proc)
            }
        }

        for ((uid, appState) in byUid) {
            if (!appState.fromKernelStats || uid in handledRoutedUids) continue
            if (appState.totalCombinedBytesPerSec == 0L && appState.escapeSeverity == LiveEscapeSeverity.NONE) continue
            val label = appLabelByUid[uid] ?: "UID $uid"
            val snap = kernelSnapshots[uid]
            val synthetic = LiveProcessTrafficEntry(
                pid = -uid.coerceAtLeast(1),
                uid = uid,
                processName = label,
                rxBytesPerSec = appState.totalRxBytesPerSec,
                txBytesPerSec = appState.totalTxBytesPerSec,
                openTcpRxBytes = snap?.rxBytes ?: appState.totalBytes,
                openTcpTxBytes = snap?.txBytes ?: 0L,
                tcpCount = 0,
                udpCount = 0,
                listenCount = 0,
                hasExternalActivity = true,
                connections = emptyList(),
                lastActiveAtMs = nowMs
            )
            fused.add(synthetic)
            primaryProcByUid.putIfAbsent(uid, synthetic)
        }

        // 4. Populate channel -> live apps index using fused primary process entries
        val fusedPrimaryByUid = HashMap<Int, LiveProcessTrafficEntry>()
        for (proc in fused) {
            val existing = fusedPrimaryByUid[proc.uid]
            if (existing == null || proc.combinedBytesPerSec > existing.combinedBytesPerSec) {
                fusedPrimaryByUid[proc.uid] = proc
            }
        }

        for ((uid, appState) in byUid) {
            val proc = fusedPrimaryByUid[uid]
            val label = appLabelByUid[uid] ?: proc?.processName ?: "UID $uid"
            for (chRate in appState.channels) {
                if (chRate.combinedBytesPerSec == 0L && chRate.totalBytes == 0L) continue
                if (appState.expectedInterface != null && !chRate.isExpected && !chRate.hasOutboundProof) continue
                val isEscapingHere = appState.expectedInterface != null && !chRate.isExpected && chRate.hasOutboundProof
                byInterfaceRaw.getOrPut(chRate.interfaceName) { ArrayList() }.add(
                    LiveChannelAppRate(
                        uid = uid,
                        pid = proc?.pid ?: -uid.coerceAtLeast(1),
                        label = label,
                        interfaceName = chRate.interfaceName,
                        rxBytesPerSec = chRate.rxBytesPerSec,
                        txBytesPerSec = chRate.txBytesPerSec,
                        totalBytes = chRate.totalBytes,
                        expectedInterface = appState.expectedInterface,
                        isRouted = appState.expectedInterface != null,
                        isEscapingHere = isEscapingHere,
                        fromKernelStats = chRate.fromKernelStats,
                        processEntry = proc
                    )
                )
            }
        }

        val byInterface = byInterfaceRaw.mapValues { (_, list) ->
            list.sortedWith(
                compareByDescending<LiveChannelAppRate> { it.isEscapingHere }
                    .thenByDescending { it.combinedBytesPerSec }
                    .thenByDescending { it.totalBytes }
                    .thenBy { it.label }
            )
        }

        val sortedEscaping = escapingApps.sortedWith(
            compareByDescending<LiveAppEgressState> { it.escapeSeverity == LiveEscapeSeverity.ACTIVE_ESCAPE }
                .thenByDescending { it.escapeCombinedBytesPerSec }
                .thenByDescending { it.totalBytes }
                .thenBy { it.uid }
        )

        return LiveBidirectionalSnapshot(
            byUid = byUid,
            byInterface = byInterface,
            escapingApps = sortedEscaping,
            fusedProcesses = fused,
            sampledAtMs = nowMs
        )
    }
}
