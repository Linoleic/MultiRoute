package com.multiroute.data

import android.content.Context
import com.multiroute.util.AppInterfaceTraffic
import com.multiroute.util.BidirectionalCounter
import com.multiroute.util.InterfaceByteCounters
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnTargets
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

enum class TrafficTimeRange {
    TODAY,
    DAYS_7,
    BILLING_CYCLE,
    DAYS_30,
    ALL,
    CUSTOM
}

data class CustomDateRange(
    val startDate: LocalDate,
    val endDate: LocalDate
) {
    val dayCount: Long
        get() = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1L

    val isSingleDay: Boolean
        get() = startDate == endDate

    fun csvTag(): String = if (isSingleDay) startDate.toString() else "${startDate}..${endDate}"

    fun filenameTag(): String = if (isSingleDay) startDate.toString() else "${startDate}_to_${endDate}"

    companion object {
        fun normalized(
            a: LocalDate,
            b: LocalDate,
            maxDate: LocalDate = LocalDate.now()
        ): CustomDateRange {
            val ca = if (a > maxDate) maxDate else a
            val cb = if (b > maxDate) maxDate else b
            return if (ca <= cb) CustomDateRange(ca, cb) else CustomDateRange(cb, ca)
        }

        fun yesterday(today: LocalDate = LocalDate.now()): CustomDateRange {
            val y = today.minusDays(1L)
            return CustomDateRange(y, y)
        }

        fun previousMonth(today: LocalDate = LocalDate.now()): CustomDateRange {
            val prev = today.minusMonths(1L)
            return CustomDateRange(
                startDate = prev.withDayOfMonth(1),
                endDate = prev.withDayOfMonth(prev.lengthOfMonth())
            )
        }

        fun previousBillingCycle(
            today: LocalDate = LocalDate.now(),
            billingStartDay: Int = 1
        ): CustomDateRange {
            val currentStart = TrafficHistoryCodec.billingCycleStartDate(today, billingStartDay)
            val prevEnd = currentStart.minusDays(1L)
            val prevStart = TrafficHistoryCodec.billingCycleStartDate(prevEnd, billingStartDay)
            return CustomDateRange(prevStart, prevEnd)
        }
    }
}

enum class ChannelCategory {
    PHYSICAL,
    VPN,
    HOTSPOT
}

data class ChannelByteTotal(
    val rxBytes: Long,
    val txBytes: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

data class AppByteTotal(
    val bytes: Long,
    val packets: Long,
    val rxBytes: Long = 0L,
    val txBytes: Long = bytes,
    val rxPackets: Long = 0L,
    val txPackets: Long = packets
)

data class ChannelTrafficMeta(
    val key: String,
    val interfaceName: String,
    val label: String,
    val transportType: String
)

data class AppTrafficMeta(
    val key: String,
    val uid: Int,
    val label: String
)

data class DailyChannelTraffic(
    val date: String,
    val rxBytes: Long,
    val txBytes: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

data class TrafficTrendPoint(
    val key: String,
    val label: String,
    val rxBytes: Long,
    val txBytes: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

data class AggregatedChannelTraffic(
    val key: String,
    val interfaceName: String,
    val label: String,
    val transportType: String,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val sharePercent: Int,
    val category: ChannelCategory = ChannelCategory.PHYSICAL
)

data class AggregatedAppTraffic(
    val appKey: String,
    val uid: Int,
    val label: String,
    val totalBytes: Long,
    val totalPackets: Long,
    val breakdown: List<AppInterfaceTraffic>,
    val rxBytes: Long = 0L,
    val txBytes: Long = totalBytes
)

data class TrafficHistorySummary(
    val range: TrafficTimeRange = TrafficTimeRange.TODAY,
    val channels: List<AggregatedChannelTraffic> = emptyList(),
    val physicalChannels: List<AggregatedChannelTraffic> = emptyList(),
    val virtualChannels: List<AggregatedChannelTraffic> = emptyList(),
    val dailyTotals: List<DailyChannelTraffic> = emptyList(),
    val trendPoints: List<TrafficTrendPoint> = emptyList(),
    val apps: List<AggregatedAppTraffic> = emptyList(),
    val totalChannelRxBytes: Long = 0L,
    val totalChannelTxBytes: Long = 0L,
    val totalVpnRxBytes: Long = 0L,
    val totalVpnTxBytes: Long = 0L,
    val totalHotspotRxBytes: Long = 0L,
    val totalHotspotTxBytes: Long = 0L,
    val totalAppOutboundBytes: Long = 0L,
    val lastRecordedAtMs: Long = 0L
)

internal class TrafficHistoryState(
    var lastBootCount: Int = -1,
    var lastRecordedAtMs: Long = 0L,
    val lastProcCounters: LinkedHashMap<String, ChannelByteTotal> = LinkedHashMap(),
    val ifaceToChannelKey: LinkedHashMap<String, String> = LinkedHashMap(),
    val channelMeta: LinkedHashMap<String, ChannelTrafficMeta> = LinkedHashMap(),
    val channelDaily: LinkedHashMap<String, LinkedHashMap<String, ChannelByteTotal>> = LinkedHashMap(),
    val channelHourly: LinkedHashMap<String, LinkedHashMap<String, ChannelByteTotal>> = LinkedHashMap(),
    val lastAppCounters: LinkedHashMap<String, AppByteTotal> = LinkedHashMap(),
    val appMeta: LinkedHashMap<String, AppTrafficMeta> = LinkedHashMap(),
    val appDaily: LinkedHashMap<String, LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>> = LinkedHashMap()
)

internal object TrafficHistoryCodec {
    private const val VERSION = 2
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

    fun classifyChannel(key: String, interfaceName: String, transportType: String): ChannelCategory = when {
        key.startsWith("hotspot:") || transportType.equals("hotspot", ignoreCase = true) ||
            interfaceName.startsWith("ap_br") || interfaceName.startsWith("swlan") -> ChannelCategory.HOTSPOT
        VpnTargets.isVpn(key) || transportType.equals("vpn", ignoreCase = true) ||
            RouteRuleBuilder.isTunnelInterface(interfaceName) -> ChannelCategory.VPN
        else -> ChannelCategory.PHYSICAL
    }

    fun billingCycleStartDate(today: LocalDate, startDay: Int): LocalDate {
        val safeDay = startDay.coerceIn(1, 31)
        val clampedThisMonth = safeDay.coerceAtMost(today.lengthOfMonth())
        return if (today.dayOfMonth >= clampedThisMonth) {
            today.withDayOfMonth(clampedThisMonth)
        } else {
            val prevMonth = today.minusMonths(1L)
            prevMonth.withDayOfMonth(safeDay.coerceAtMost(prevMonth.lengthOfMonth()))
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

    fun querySummary(
        state: TrafficHistoryState,
        range: TrafficTimeRange,
        today: LocalDate = LocalDate.now(),
        billingCycleStartDay: Int = 1,
        customRange: CustomDateRange? = null
    ): TrafficHistorySummary {
        val resolvedCustom = if (range == TrafficTimeRange.CUSTOM) {
            customRange?.let { CustomDateRange.normalized(it.startDate, it.endDate, maxDate = today) }
                ?: CustomDateRange(today, today)
        } else {
            null
        }
        val minDate = when (range) {
            TrafficTimeRange.TODAY -> today
            TrafficTimeRange.DAYS_7 -> today.minusDays(6L)
            TrafficTimeRange.BILLING_CYCLE -> billingCycleStartDate(today, billingCycleStartDay)
            TrafficTimeRange.DAYS_30 -> today.minusDays(29L)
            TrafficTimeRange.ALL -> LocalDate.MIN
            TrafficTimeRange.CUSTOM -> resolvedCustom!!.startDate
        }
        val maxDate = resolvedCustom?.endDate ?: today

        val channelAcc = LinkedHashMap<String, ChannelByteTotal>()
        for ((dateStr, buckets) in state.channelDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate || d > maxDate) continue
            for ((key, total) in buckets) {
                val old = channelAcc[key] ?: ChannelByteTotal(0L, 0L)
                channelAcc[key] = ChannelByteTotal(old.rxBytes + total.rxBytes, old.txBytes + total.txBytes)
            }
        }

        val rawItems = channelAcc.entries
            .filter { it.value.totalBytes > 0L }
            .sortedByDescending { it.value.totalBytes }
            .map { (key, total) ->
                val meta = state.channelMeta[key]
                val iface = meta?.interfaceName ?: key
                val type = meta?.transportType ?: inferTransportType(iface)
                val cat = classifyChannel(key, iface, type)
                Triple(key, meta, Pair(iface, type) to Pair(cat, total))
            }

        val physicalOnly = rawItems.filter { it.third.second.first == ChannelCategory.PHYSICAL }
        val virtualOnly = rawItems.filter { it.third.second.first != ChannelCategory.PHYSICAL }

        val physicalRx = physicalOnly.sumOf { it.third.second.second.rxBytes }
        val physicalTx = physicalOnly.sumOf { it.third.second.second.txBytes }
        val totalPhysicalBytes = (physicalRx + physicalTx).toDouble()

        val vpnRx = virtualOnly.filter { it.third.second.first == ChannelCategory.VPN }
            .sumOf { it.third.second.second.rxBytes }
        val vpnTx = virtualOnly.filter { it.third.second.first == ChannelCategory.VPN }
            .sumOf { it.third.second.second.txBytes }
        val hotspotRx = virtualOnly.filter { it.third.second.first == ChannelCategory.HOTSPOT }
            .sumOf { it.third.second.second.rxBytes }
        val hotspotTx = virtualOnly.filter { it.third.second.first == ChannelCategory.HOTSPOT }
            .sumOf { it.third.second.second.txBytes }
        val totalVirtualBytes = (vpnRx + vpnTx + hotspotRx + hotspotTx).toDouble()

        val physicalChannels = physicalOnly.map { (key, meta, pair) ->
            val iface = pair.first.first
            val type = pair.first.second
            val total = pair.second.second
            val share = if (totalPhysicalBytes > 0.0) {
                ((total.totalBytes.toDouble() * 100.0) / totalPhysicalBytes).roundToInt().coerceIn(0, 100)
            } else 0
            AggregatedChannelTraffic(
                key = key,
                interfaceName = iface,
                label = meta?.label ?: iface,
                transportType = type,
                rxBytes = total.rxBytes,
                txBytes = total.txBytes,
                totalBytes = total.totalBytes,
                sharePercent = share,
                category = ChannelCategory.PHYSICAL
            )
        }

        val virtualChannels = virtualOnly.map { (key, meta, pair) ->
            val iface = pair.first.first
            val type = pair.first.second
            val cat = pair.second.first
            val total = pair.second.second
            val share = if (totalVirtualBytes > 0.0) {
                ((total.totalBytes.toDouble() * 100.0) / totalVirtualBytes).roundToInt().coerceIn(0, 100)
            } else 0
            AggregatedChannelTraffic(
                key = key,
                interfaceName = iface,
                label = meta?.label ?: iface,
                transportType = type,
                rxBytes = total.rxBytes,
                txBytes = total.txBytes,
                totalBytes = total.totalBytes,
                sharePercent = share,
                category = cat
            )
        }

        val allChannels = physicalChannels + virtualChannels

        // Daily totals (7d legacy + range-specific trendPoints using physical channels only)
        val dailyTotals = (6L downTo 0L).map { offset ->
            val d = today.minusDays(offset)
            val buckets = state.channelDaily[d.toString()].orEmpty()
            var rx = 0L
            var tx = 0L
            for ((key, v) in buckets) {
                val meta = state.channelMeta[key]
                val iface = meta?.interfaceName ?: key
                val type = meta?.transportType ?: inferTransportType(iface)
                if (classifyChannel(key, iface, type) == ChannelCategory.PHYSICAL) {
                    rx += v.rxBytes
                    tx += v.txBytes
                }
            }
            DailyChannelTraffic(date = d.toString(), rxBytes = rx, txBytes = tx)
        }

        val trendPoints = buildTrendPoints(state, range, today, billingCycleStartDay, resolvedCustom)

        val appAcc = LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>()
        for ((dateStr, appsMap) in state.appDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate || d > maxDate) continue
            for ((appKey, ifacesMap) in appsMap) {
                val target = appAcc.getOrPut(appKey) { LinkedHashMap() }
                for ((iface, total) in ifacesMap) {
                    val old = target[iface] ?: AppByteTotal(0L, 0L)
                    target[iface] = AppByteTotal(
                        bytes = old.bytes + total.bytes,
                        packets = old.packets + total.packets,
                        rxBytes = old.rxBytes + total.rxBytes,
                        txBytes = old.txBytes + total.txBytes,
                        rxPackets = old.rxPackets + total.rxPackets,
                        txPackets = old.txPackets + total.txPackets
                    )
                }
            }
        }

        val apps = appAcc.entries
            .mapNotNull { (appKey, ifaceMap) ->
                val totalBytes = ifaceMap.values.sumOf { it.bytes }
                val totalPackets = ifaceMap.values.sumOf { it.packets }
                val totalRx = ifaceMap.values.sumOf { it.rxBytes }
                val totalTx = ifaceMap.values.sumOf { it.txBytes }
                if (totalBytes <= 0L && totalPackets <= 0L) return@mapNotNull null
                val meta = state.appMeta[appKey]
                val denom = if (totalBytes > 0L) totalBytes.toDouble() else totalPackets.toDouble()
                val breakdown = ifaceMap.entries
                    .filter { it.value.bytes > 0L || it.value.packets > 0L }
                    .sortedWith(compareByDescending<Map.Entry<String, AppByteTotal>> { it.value.bytes }.thenByDescending { it.value.packets })
                    .map { (iface, counts) ->
                        val num = if (totalBytes > 0L) counts.bytes.toDouble() else counts.packets.toDouble()
                        val share = if (denom > 0.0) ((num * 100.0) / denom).roundToInt().coerceIn(0, 100) else 0
                        AppInterfaceTraffic(
                            interfaceName = iface,
                            bytes = counts.bytes,
                            packets = counts.packets,
                            sharePercent = share,
                            rxBytes = counts.rxBytes,
                            txBytes = counts.txBytes,
                            rxPackets = counts.rxPackets,
                            txPackets = counts.txPackets
                        )
                    }
                AggregatedAppTraffic(
                    appKey = appKey,
                    uid = meta?.uid ?: -1,
                    label = meta?.label ?: appKey,
                    totalBytes = totalBytes,
                    totalPackets = totalPackets,
                    breakdown = breakdown,
                    rxBytes = totalRx,
                    txBytes = totalTx
                )
            }
            .sortedWith(compareByDescending<AggregatedAppTraffic> { it.totalBytes }.thenByDescending { it.totalPackets })

        val totalAppOutbound = apps.sumOf { it.txBytes }
        return TrafficHistorySummary(
            range = range,
            channels = allChannels,
            physicalChannels = physicalChannels,
            virtualChannels = virtualChannels,
            dailyTotals = dailyTotals,
            trendPoints = trendPoints,
            apps = apps,
            totalChannelRxBytes = physicalRx,
            totalChannelTxBytes = physicalTx,
            totalVpnRxBytes = vpnRx,
            totalVpnTxBytes = vpnTx,
            totalHotspotRxBytes = hotspotRx,
            totalHotspotTxBytes = hotspotTx,
            totalAppOutboundBytes = totalAppOutbound,
            lastRecordedAtMs = state.lastRecordedAtMs
        )
    }

    private fun buildTrendPoints(
        state: TrafficHistoryState,
        range: TrafficTimeRange,
        today: LocalDate,
        billingCycleStartDay: Int,
        customRange: CustomDateRange? = null
    ): List<TrafficTrendPoint> {
        val isSingleDay = range == TrafficTimeRange.TODAY ||
            (range == TrafficTimeRange.CUSTOM && customRange != null && customRange.isSingleDay)
        if (isSingleDay) {
            val targetDay = customRange?.startDate ?: today
            val dayPrefix = targetDay.toString()
            return (0 until 24 step 2).map { startHour ->
                var rx = 0L
                var tx = 0L
                for (h in startHour..(startHour + 1)) {
                    val key = "${dayPrefix}T${h.toString().padStart(2, '0')}"
                    val buckets = state.channelHourly[key].orEmpty()
                    for ((chKey, v) in buckets) {
                        val meta = state.channelMeta[chKey]
                        val iface = meta?.interfaceName ?: chKey
                        val type = meta?.transportType ?: inferTransportType(iface)
                        if (classifyChannel(chKey, iface, type) == ChannelCategory.PHYSICAL) {
                            rx += v.rxBytes
                            tx += v.txBytes
                        }
                    }
                }
                TrafficTrendPoint(
                    key = "${dayPrefix}T${startHour.toString().padStart(2, '0')}",
                    label = "${startHour.toString().padStart(2, '0')}:00",
                    rxBytes = rx,
                    txBytes = tx
                )
            }
        }
        val startDate = when (range) {
            TrafficTimeRange.DAYS_7 -> today.minusDays(6L)
            TrafficTimeRange.BILLING_CYCLE -> billingCycleStartDate(today, billingCycleStartDay)
            TrafficTimeRange.DAYS_30 -> today.minusDays(29L)
            TrafficTimeRange.ALL -> today.minusDays(29L)
            TrafficTimeRange.TODAY -> today
            TrafficTimeRange.CUSTOM -> customRange?.startDate ?: today
        }
        val endDate = if (range == TrafficTimeRange.CUSTOM) customRange?.endDate ?: today else today
        val days = generateSequence(startDate) { d -> if (d < endDate) d.plusDays(1L) else null }.toList()
        return days.map { d ->
            val buckets = state.channelDaily[d.toString()].orEmpty()
            var rx = 0L
            var tx = 0L
            for ((chKey, v) in buckets) {
                val meta = state.channelMeta[chKey]
                val iface = meta?.interfaceName ?: chKey
                val type = meta?.transportType ?: inferTransportType(iface)
                if (classifyChannel(chKey, iface, type) == ChannelCategory.PHYSICAL) {
                    rx += v.rxBytes
                    tx += v.txBytes
                }
            }
            TrafficTrendPoint(
                key = d.toString(),
                label = "${d.monthValue}/${d.dayOfMonth}",
                rxBytes = rx,
                txBytes = tx
            )
        }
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

    internal fun inferTransportType(iface: String): String = when {
        iface.startsWith("wlan") -> "WLAN"
        iface.startsWith("rmnet") || iface.startsWith("ccmni") -> "cellular"
        iface.startsWith("tun") || iface.startsWith("wg") || iface.startsWith("ppp") || iface.startsWith("tap") -> "vpn"
        iface.startsWith("ap_br") || iface.startsWith("swlan") -> "hotspot"
        iface.startsWith("eth") -> "ethernet"
        iface.startsWith("bt") -> "bluetooth"
        else -> "other"
    }

    fun encode(state: TrafficHistoryState): String {
        val root = JSONObject()
        root.put("version", VERSION)
        root.put("lastBootCount", state.lastBootCount)
        root.put("lastRecordedAtMs", state.lastRecordedAtMs)

        val procObj = JSONObject()
        state.lastProcCounters.forEach { (iface, v) ->
            procObj.put(iface, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
        }
        root.put("lastProcCounters", procObj)

        val ifaceKeyObj = JSONObject()
        state.ifaceToChannelKey.forEach { (iface, key) -> ifaceKeyObj.put(iface, key) }
        root.put("ifaceToChannelKey", ifaceKeyObj)

        val chMetaObj = JSONObject()
        state.channelMeta.forEach { (key, m) ->
            chMetaObj.put(
                key,
                JSONObject()
                    .put("iface", m.interfaceName)
                    .put("label", m.label)
                    .put("type", m.transportType)
            )
        }
        root.put("channelMeta", chMetaObj)

        val chDailyObj = JSONObject()
        state.channelDaily.forEach { (date, map) ->
            val dObj = JSONObject()
            map.forEach { (key, v) ->
                dObj.put(key, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
            }
            chDailyObj.put(date, dObj)
        }
        root.put("channelDaily", chDailyObj)

        val chHourlyObj = JSONObject()
        state.channelHourly.forEach { (hour, map) ->
            val hObj = JSONObject()
            map.forEach { (key, v) ->
                hObj.put(key, JSONObject().put("rx", v.rxBytes).put("tx", v.txBytes))
            }
            chHourlyObj.put(hour, hObj)
        }
        root.put("channelHourly", chHourlyObj)

        val lastAppObj = JSONObject()
        state.lastAppCounters.forEach { (key, v) ->
            lastAppObj.put(
                key,
                JSONObject()
                    .put("b", v.bytes)
                    .put("p", v.packets)
                    .put("rb", v.rxBytes)
                    .put("tb", v.txBytes)
                    .put("rp", v.rxPackets)
                    .put("tp", v.txPackets)
            )
        }
        root.put("lastAppCounters", lastAppObj)

        val appMetaObj = JSONObject()
        state.appMeta.forEach { (key, m) ->
            appMetaObj.put(key, JSONObject().put("uid", m.uid).put("label", m.label))
        }
        root.put("appMeta", appMetaObj)

        val appDailyObj = JSONObject()
        state.appDaily.forEach { (date, appsMap) ->
            val dObj = JSONObject()
            appsMap.forEach { (appKey, ifacesMap) ->
                val aObj = JSONObject()
                ifacesMap.forEach { (iface, v) ->
                    aObj.put(
                        iface,
                        JSONObject()
                            .put("b", v.bytes)
                            .put("p", v.packets)
                            .put("rb", v.rxBytes)
                            .put("tb", v.txBytes)
                            .put("rp", v.rxPackets)
                            .put("tp", v.txPackets)
                    )
                }
                dObj.put(appKey, aObj)
            }
            appDailyObj.put(date, dObj)
        }
        root.put("appDaily", appDailyObj)
        return root.toString()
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

    fun decode(raw: String?, strict: Boolean = false): TrafficHistoryState {
        val state = TrafficHistoryState()
        if (strict) require(!raw.isNullOrBlank())
        if (raw.isNullOrBlank()) return state
        return try {
            val root = JSONObject(raw)
            state.lastBootCount = root.optInt("lastBootCount", -1)
            state.lastRecordedAtMs = root.optLong("lastRecordedAtMs", 0L)

            root.optJSONObject("lastProcCounters")?.let { obj ->
                obj.keys().forEach { iface ->
                    val v = obj.optJSONObject(iface) ?: return@forEach
                    state.lastProcCounters[iface] = ChannelByteTotal(
                        v.optLong("rx", 0L).coerceAtLeast(0L),
                        v.optLong("tx", 0L).coerceAtLeast(0L)
                    )
                }
            }
            root.optJSONObject("ifaceToChannelKey")?.let { obj ->
                obj.keys().forEach { iface ->
                    val key = obj.optString(iface)
                    if (key.isNotBlank()) state.ifaceToChannelKey[iface] = key
                }
            }
            root.optJSONObject("channelMeta")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.channelMeta[key] = ChannelTrafficMeta(
                        key = key,
                        interfaceName = v.optString("iface", key),
                        label = v.optString("label", key),
                        transportType = v.optString("type", "other")
                    )
                }
            }
            root.optJSONObject("channelDaily")?.let { obj ->
                obj.keys().forEach { date ->
                    val dObj = obj.optJSONObject(date) ?: return@forEach
                    val dayMap = LinkedHashMap<String, ChannelByteTotal>()
                    dObj.keys().forEach { key ->
                        val v = dObj.optJSONObject(key) ?: return@forEach
                        dayMap[key] = ChannelByteTotal(
                            v.optLong("rx", 0L).coerceAtLeast(0L),
                            v.optLong("tx", 0L).coerceAtLeast(0L)
                        )
                    }
                    state.channelDaily[date] = dayMap
                }
            }
            root.optJSONObject("channelHourly")?.let { obj ->
                obj.keys().forEach { hour ->
                    val hObj = obj.optJSONObject(hour) ?: return@forEach
                    val hourMap = LinkedHashMap<String, ChannelByteTotal>()
                    hObj.keys().forEach { key ->
                        val v = hObj.optJSONObject(key) ?: return@forEach
                        hourMap[key] = ChannelByteTotal(
                            v.optLong("rx", 0L).coerceAtLeast(0L),
                            v.optLong("tx", 0L).coerceAtLeast(0L)
                        )
                    }
                    state.channelHourly[hour] = hourMap
                }
            }
            root.optJSONObject("lastAppCounters")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.lastAppCounters[key] = decodeAppByteTotal(v)
                }
            }
            root.optJSONObject("appMeta")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.appMeta[key] = AppTrafficMeta(
                        key = key,
                        uid = v.optInt("uid", -1),
                        label = v.optString("label", key)
                    )
                }
            }
            root.optJSONObject("appDaily")?.let { obj ->
                obj.keys().forEach { date ->
                    val dObj = obj.optJSONObject(date) ?: return@forEach
                    val appsMap = LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>()
                    dObj.keys().forEach { appKey ->
                        val aObj = dObj.optJSONObject(appKey) ?: return@forEach
                        val ifacesMap = LinkedHashMap<String, AppByteTotal>()
                        aObj.keys().forEach { iface ->
                            val v = aObj.optJSONObject(iface) ?: return@forEach
                            ifacesMap[iface] = decodeAppByteTotal(v)
                        }
                        appsMap[appKey] = ifacesMap
                    }
                    state.appDaily[date] = appsMap
                }
            }
            state
        } catch (error: Exception) {
            if (strict) throw error
            TrafficHistoryState()
        }
    }

    private fun decodeAppByteTotal(v: JSONObject): AppByteTotal {
        val bytes = v.optLong("b", 0L).coerceAtLeast(0L)
        val pkts = v.optLong("p", 0L).coerceAtLeast(0L)
        val rb = if (v.has("rb")) v.optLong("rb", 0L).coerceAtLeast(0L) else 0L
        val tb = if (v.has("tb")) v.optLong("tb", 0L).coerceAtLeast(0L) else bytes
        val rp = if (v.has("rp")) v.optLong("rp", 0L).coerceAtLeast(0L) else 0L
        val tp = if (v.has("tp")) v.optLong("tp", 0L).coerceAtLeast(0L) else pkts
        return AppByteTotal(
            bytes = bytes,
            packets = pkts,
            rxBytes = rb,
            txBytes = tb,
            rxPackets = rp,
            txPackets = tp
        )
    }
}

object TrafficHistoryStore {
    private const val FILE_NAME = "traffic_history.json"
    private val lock = Any()

    private fun storeFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    private fun loadStateLocked(context: Context, strict: Boolean = false): TrafficHistoryState {
        val file = storeFile(context)
        if (!file.exists()) return TrafficHistoryState()
        if (strict) return TrafficHistoryCodec.decode(file.readText(Charsets.UTF_8), strict = true)
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        return TrafficHistoryCodec.decode(raw)
    }

    private fun saveStateLocked(context: Context, state: TrafficHistoryState) {
        val file = storeFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(TrafficHistoryCodec.encode(state), Charsets.UTF_8)
        check(tmp.renameTo(file)) { "Cannot replace traffic history" }
    }

    internal fun snapshotState(context: Context): TrafficHistoryState =
        synchronized(lock) { loadStateLocked(context) }

    fun recordSnapshot(
        context: Context,
        procCounters: Map<String, InterfaceByteCounters>,
        appCounters: Map<Int, Map<String, Pair<Long, Long>>>,
        bootCount: Int,
        channelMetaByIface: Map<String, ChannelTrafficMeta> = emptyMap(),
        appMetaByUid: Map<Int, AppTrafficMeta> = emptyMap()
    ) {
        synchronized(lock) {
            val state = loadStateLocked(context)
            TrafficHistoryCodec.recordSnapshot(
                state = state,
                procCounters = procCounters,
                appCounters = appCounters,
                bootCount = bootCount,
                channelMetaByIface = channelMetaByIface,
                appMetaByUid = appMetaByUid
            )
            saveStateLocked(context, state)
        }
    }

    fun recordSnapshotBidirectional(
        context: Context,
        procCounters: Map<String, InterfaceByteCounters>,
        appCounters: Map<Int, Map<String, BidirectionalCounter>>,
        bootCount: Int,
        channelMetaByIface: Map<String, ChannelTrafficMeta> = emptyMap(),
        appMetaByUid: Map<Int, AppTrafficMeta> = emptyMap()
    ) {
        synchronized(lock) {
            val state = loadStateLocked(context, strict = true)
            TrafficHistoryCodec.recordSnapshotBidirectional(
                state = state,
                procCounters = procCounters,
                appCounters = appCounters,
                bootCount = bootCount,
                channelMetaByIface = channelMetaByIface,
                appMetaByUid = appMetaByUid
            )
            saveStateLocked(context, state)
        }
    }

    internal fun retireCounters(context: Context, removed: com.multiroute.util.StatsCounters) {
        synchronized(lock) {
            val state = loadStateLocked(context, strict = true)
            TrafficHistoryCodec.retireCounters(state, removed)
            saveStateLocked(context, state)
        }
    }

    fun clearHistory(
        context: Context,
        procCounters: Map<String, InterfaceByteCounters>,
        bootCount: Int
    ) {
        synchronized(lock) {
            val state = loadStateLocked(context)
            TrafficHistoryCodec.clearHistory(state, procCounters, bootCount)
            saveStateLocked(context, state)
        }
    }

    fun querySummary(
        context: Context,
        range: TrafficTimeRange,
        billingCycleStartDay: Int = 1,
        customRange: CustomDateRange? = null
    ): TrafficHistorySummary =
        synchronized(lock) {
            TrafficHistoryCodec.querySummary(
                state = loadStateLocked(context),
                range = range,
                billingCycleStartDay = billingCycleStartDay,
                customRange = customRange
            )
        }
}
