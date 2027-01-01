package com.multiroute.data

import com.multiroute.util.AppInterfaceTraffic
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnTargets
import java.time.LocalDate
import kotlin.math.roundToInt

internal object TrafficHistoryQuery {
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

    internal fun inferTransportType(iface: String): String = when {
        iface.startsWith("wlan") -> "WLAN"
        iface.startsWith("rmnet") || iface.startsWith("ccmni") -> "cellular"
        iface.startsWith("tun") || iface.startsWith("wg") || iface.startsWith("ppp") || iface.startsWith("tap") -> "vpn"
        iface.startsWith("ap_br") || iface.startsWith("swlan") -> "hotspot"
        iface.startsWith("eth") -> "ethernet"
        iface.startsWith("bt") -> "bluetooth"
        else -> "other"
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
}
