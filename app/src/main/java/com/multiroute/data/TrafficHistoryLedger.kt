package com.multiroute.data

import com.multiroute.data.TrafficHistoryQuery.inferTransportType
import com.multiroute.util.BidirectionalCounter
import com.multiroute.util.InterfaceByteCounters
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnTargets
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal object TrafficHistoryLedger {
    const val MAX_RETENTION_DAYS = 90L
    const val MAX_HOURLY_RETENTION_DAYS = 2L
    private val HOUR_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH")

    private val IGNORED_IFACE_PREFIXES = listOf(
        "lo", "dummy", "ifb", "sit", "ip6tnl", "ip_vti",
        "rmnet_ipa", "r_rmnet_data", "p2p", "ap_br", "swlan", "bond", "gre", "v4-"
    )

    fun isTrackableInterface(iface: String): Boolean {
        if (iface.isBlank()) return false
        return IGNORED_IFACE_PREFIXES.none { prefix ->
            if (prefix == "lo") iface == "lo" else iface.startsWith(prefix)
        }
    }

    fun recordSnapshot(
        state: TrafficHistoryState,
        procCounters: Map<String, InterfaceByteCounters>,
        appCounters: Map<Int, Map<String, Pair<Long, Long>>>,
        bootCount: Int,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis(),
        channelMetaByIface: Map<String, ChannelTrafficMeta> = emptyMap(),
        appMetaByUid: Map<Int, AppTrafficMeta> = emptyMap()
    ) {
        val bidir = LinkedHashMap<Int, Map<String, BidirectionalCounter>>(appCounters.size)
        for ((uid, ifaceMap) in appCounters) {
            bidir[uid] = ifaceMap.mapValues { (_, counts) ->
                BidirectionalCounter(txPackets = counts.first, txBytes = counts.second)
            }
        }
        recordSnapshotBidirectional(
            state = state,
            procCounters = procCounters,
            appCounters = bidir,
            bootCount = bootCount,
            today = today,
            nowMs = nowMs,
            channelMetaByIface = channelMetaByIface,
            appMetaByUid = appMetaByUid
        )
    }

    fun recordSnapshotBidirectional(
        state: TrafficHistoryState,
        procCounters: Map<String, InterfaceByteCounters>,
        appCounters: Map<Int, Map<String, BidirectionalCounter>>,
        bootCount: Int,
        today: LocalDate = LocalDate.now(),
        nowMs: Long = System.currentTimeMillis(),
        channelMetaByIface: Map<String, ChannelTrafficMeta> = emptyMap(),
        appMetaByUid: Map<Int, AppTrafficMeta> = emptyMap(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ) {
        val dateStr = today.toString()
        val hourKey = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDateTime().format(HOUR_FORMAT)
        val rebooted = state.lastBootCount > 0 && bootCount > 0 && bootCount != state.lastBootCount

        if (rebooted) {
            // A checkpoint may cover only one source. Persist zero for known interfaces
            // so their first post-boot sample is credited even after a process restart.
            state.lastProcCounters.replaceAll { _, _ -> ChannelByteTotal(0L, 0L) }
            state.lastAppCounters.clear()
        }

        if (procCounters.isNotEmpty()) {
            val staleTuns = (state.ifaceToChannelKey.keys + state.lastProcCounters.keys)
                .filter { RouteRuleBuilder.isTunnelInterface(it) && it !in procCounters }
            for (stale in staleTuns) {
                state.ifaceToChannelKey.remove(stale)
                state.lastProcCounters.remove(stale)
            }
        }

        for ((iface, curr) in procCounters) {
            val meta = channelMetaByIface[iface]
            if (meta == null && !isTrackableInterface(iface) && iface !in state.ifaceToChannelKey) {
                continue
            }
            if (meta != null) {
                state.ifaceToChannelKey[iface] = meta.key
                state.channelMeta[meta.key] = meta
            }
            val channelKey = state.ifaceToChannelKey[iface] ?: iface
            if (channelKey !in state.channelMeta) {
                state.channelMeta[channelKey] = ChannelTrafficMeta(
                    key = channelKey,
                    interfaceName = iface,
                    label = iface,
                    transportType = inferTransportType(iface)
                )
            }

            val prev = state.lastProcCounters[iface]
            val deltaRx: Long
            val deltaTx: Long
            when {
                rebooted -> {
                    deltaRx = curr.rxBytes.coerceAtLeast(0L)
                    deltaTx = curr.txBytes.coerceAtLeast(0L)
                }
                prev == null -> {
                    // Credit initial counters for a newly appeared tunnel when history already has
                    // a prior snapshot; otherwise treat as boot baseline to avoid pre-install dump.
                    if (RouteRuleBuilder.isTunnelInterface(iface) && meta != null && state.lastRecordedAtMs > 0L) {
                        deltaRx = curr.rxBytes.coerceAtLeast(0L)
                        deltaTx = curr.txBytes.coerceAtLeast(0L)
                    } else {
                        deltaRx = 0L
                        deltaTx = 0L
                    }
                }
                else -> {
                    deltaRx = if (curr.rxBytes >= prev.rxBytes) curr.rxBytes - prev.rxBytes else curr.rxBytes
                    deltaTx = if (curr.txBytes >= prev.txBytes) curr.txBytes - prev.txBytes else curr.txBytes
                }
            }
            state.lastProcCounters[iface] = ChannelByteTotal(curr.rxBytes.coerceAtLeast(0L), curr.txBytes.coerceAtLeast(0L))

            if (deltaRx > 0L || deltaTx > 0L) {
                val dayBucket = state.channelDaily.getOrPut(dateStr) { LinkedHashMap() }
                val old = dayBucket[channelKey] ?: ChannelByteTotal(0L, 0L)
                dayBucket[channelKey] = ChannelByteTotal(old.rxBytes + deltaRx, old.txBytes + deltaTx)

                val hourBucket = state.channelHourly.getOrPut(hourKey) { LinkedHashMap() }
                val oldHour = hourBucket[channelKey] ?: ChannelByteTotal(0L, 0L)
                hourBucket[channelKey] = ChannelByteTotal(oldHour.rxBytes + deltaRx, oldHour.txBytes + deltaTx)
            }
        }

        for ((uid, ifaceMap) in appCounters) {
            val meta = appMetaByUid[uid]
                ?: state.appMeta.values.firstOrNull { it.uid == uid }
                ?: AppTrafficMeta(key = "uid:$uid", uid = uid, label = "UID $uid")
            state.appMeta[meta.key] = meta

            for ((iface, curr) in ifaceMap) {
                val currRxBytes = curr.rxBytes.coerceAtLeast(0L)
                val currRxPkts = curr.rxPackets.coerceAtLeast(0L)
                val currTxBytes = curr.txBytes.coerceAtLeast(0L)
                val currTxPkts = curr.txPackets.coerceAtLeast(0L)
                val baselineKey = "$uid:$iface"
                val prev = state.lastAppCounters[baselineKey]

                val deltaRxBytes: Long
                val deltaRxPkts: Long
                val deltaTxBytes: Long
                val deltaTxPkts: Long
                if (prev == null || rebooted) {
                    deltaRxBytes = currRxBytes
                    deltaRxPkts = currRxPkts
                    deltaTxBytes = currTxBytes
                    deltaTxPkts = currTxPkts
                } else {
                    deltaRxBytes = if (currRxBytes >= prev.rxBytes) currRxBytes - prev.rxBytes else currRxBytes
                    deltaRxPkts = if (currRxPkts >= prev.rxPackets) currRxPkts - prev.rxPackets else currRxPkts
                    deltaTxBytes = if (currTxBytes >= prev.txBytes) currTxBytes - prev.txBytes else currTxBytes
                    deltaTxPkts = if (currTxPkts >= prev.txPackets) currTxPkts - prev.txPackets else currTxPkts
                }
                state.lastAppCounters[baselineKey] = AppByteTotal(
                    bytes = currRxBytes + currTxBytes,
                    packets = currRxPkts + currTxPkts,
                    rxBytes = currRxBytes,
                    txBytes = currTxBytes,
                    rxPackets = currRxPkts,
                    txPackets = currTxPkts
                )

                val deltaTotalBytes = deltaRxBytes + deltaTxBytes
                val deltaTotalPkts = deltaRxPkts + deltaTxPkts
                if (deltaTotalBytes > 0L || deltaTotalPkts > 0L) {
                    val bucketKey = channelMetaByIface[iface]?.key?.takeIf(VpnTargets::isVpn)
                        ?: state.ifaceToChannelKey[iface]?.takeIf(VpnTargets::isVpn)
                        ?: iface
                    val dayApps = state.appDaily.getOrPut(dateStr) { LinkedHashMap() }
                    val appBucket = dayApps.getOrPut(meta.key) { LinkedHashMap() }
                    val old = appBucket[bucketKey] ?: AppByteTotal(0L, 0L)
                    appBucket[bucketKey] = AppByteTotal(
                        bytes = old.bytes + deltaTotalBytes,
                        packets = old.packets + deltaTotalPkts,
                        rxBytes = old.rxBytes + deltaRxBytes,
                        txBytes = old.txBytes + deltaTxBytes,
                        rxPackets = old.rxPackets + deltaRxPkts,
                        txPackets = old.txPackets + deltaTxPkts
                    )
                }
            }
        }

        if (bootCount > 0) {
            state.lastBootCount = bootCount
        }
        state.lastRecordedAtMs = nowMs
        pruneOldDates(state, today)
    }

    fun clearHistory(
        state: TrafficHistoryState,
        procCounters: Map<String, InterfaceByteCounters>,
        bootCount: Int,
        nowMs: Long = System.currentTimeMillis()
    ) {
        state.channelDaily.clear()
        state.channelHourly.clear()
        state.appDaily.clear()
        state.lastAppCounters.clear()
        state.lastProcCounters.clear()
        for ((iface, curr) in procCounters) {
            if (isTrackableInterface(iface) || iface in state.ifaceToChannelKey) {
                state.lastProcCounters[iface] = ChannelByteTotal(
                    curr.rxBytes.coerceAtLeast(0L),
                    curr.txBytes.coerceAtLeast(0L)
                )
            }
        }
        if (bootCount > 0) state.lastBootCount = bootCount
        state.lastRecordedAtMs = nowMs
    }

    private fun pruneOldDates(state: TrafficHistoryState, today: LocalDate) {
        val cutoff = today.minusDays(MAX_RETENTION_DAYS - 1L)
        state.channelDaily.keys.removeAll { key ->
            val d = runCatching { LocalDate.parse(key) }.getOrNull()
            d == null || d < cutoff
        }
        state.appDaily.keys.removeAll { key ->
            val d = runCatching { LocalDate.parse(key) }.getOrNull()
            d == null || d < cutoff
        }
        val hourCutoff = today.minusDays(MAX_HOURLY_RETENTION_DAYS - 1L)
        state.channelHourly.keys.removeAll { key ->
            val d = runCatching { LocalDateTime.parse(key, HOUR_FORMAT).toLocalDate() }.getOrNull()
            d == null || d < hourCutoff
        }
    }

    /** Subtract only removed rows from the kernel baseline. Never subtract from daily totals. */
    fun retireCounters(state: TrafficHistoryState, removed: com.multiroute.util.StatsCounters) {
        for ((uid, counters) in removed) for ((iface, delta) in counters) {
            val key = "$uid:$iface"
            val old = state.lastAppCounters[key] ?: continue
            val rx = (old.rxBytes - delta.rxBytes).coerceAtLeast(0)
            val tx = (old.txBytes - delta.txBytes).coerceAtLeast(0)
            val rp = (old.rxPackets - delta.rxPackets).coerceAtLeast(0)
            val tp = (old.txPackets - delta.txPackets).coerceAtLeast(0)
            state.lastAppCounters[key] = AppByteTotal(rx + tx, rp + tp, rx, tx, rp, tp)
        }
    }
}
