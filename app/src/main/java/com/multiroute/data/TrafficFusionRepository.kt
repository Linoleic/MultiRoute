package com.multiroute.data

import android.content.Context
import com.multiroute.R
import com.multiroute.cellular.CellularTargets
import com.multiroute.hotspot.HotspotClientTraffic
import com.multiroute.model.NetworkChannel
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.AppTrafficSnapshot
import com.multiroute.util.NetStatsNetworkIdentity
import com.multiroute.util.NetStatsParseResult
import com.multiroute.util.NetStatsParser
import com.multiroute.util.NetStatsTransport
import com.multiroute.util.NetworkUtils
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.SuHelper
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.VpnTargets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt

data class TrafficLiveChannelDescriptor(
    val key: String,
    val interfaceName: String,
    val label: String,
    val transportType: String,
    val ssid: String? = null,
    val simSlotIndex: Int = -1,
    val simSubId: Int = -1,
    val isHotspot: Boolean = false
)

data class TrafficAppDescriptor(
    val appKey: String,
    val uid: Int,
    val label: String
)

data class ChannelUsageSummary(
    val key: String,
    val interfaceName: String,
    val label: String,
    val transportType: String,
    val category: ChannelCategory,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val sharePercent: Int,
    val simSubId: Int = -1,
    val billingCycleUsageBytes: Long? = null
)

data class ChannelAppUsage(
    val appKey: String,
    val uid: Int,
    val label: String,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val sharePercent: Int,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
    val verification: AppEgressVerificationState? = null
)

data class AppChannelUsage(
    val channelKey: String,
    val interfaceName: String,
    val channelLabel: String,
    val transportType: String,
    val category: ChannelCategory,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val sharePercent: Int
)

data class AppUsageSummary(
    val appKey: String,
    val uid: Int,
    val label: String,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val foregroundBytes: Long,
    val backgroundBytes: Long,
    val verification: AppEgressVerificationState? = null,
    val channels: List<AppChannelUsage> = emptyList()
)

data class TrafficDashboardSnapshot(
    val range: TrafficTimeRange = TrafficTimeRange.TODAY,
    val customRange: CustomDateRange? = null,
    val usedSystemNetStats: Boolean = false,
    val physicalChannels: List<ChannelUsageSummary> = emptyList(),
    val virtualChannels: List<ChannelUsageSummary> = emptyList(),
    val apps: List<AppUsageSummary> = emptyList(),
    val appsByChannel: Map<String, List<ChannelAppUsage>> = emptyMap(),
    val overallTrend: List<TrafficTrendPoint> = emptyList(),
    val channelTrends: Map<String, List<TrafficTrendPoint>> = emptyMap(),
    val appTrends: Map<String, List<TrafficTrendPoint>> = emptyMap(),
    val hotspotClients: List<HotspotClientTraffic> = emptyList(),
    val totalPhysicalRxBytes: Long = 0L,
    val totalPhysicalTxBytes: Long = 0L,
    val totalVpnRxBytes: Long = 0L,
    val totalVpnTxBytes: Long = 0L,
    val totalHotspotRxBytes: Long = 0L,
    val totalHotspotTxBytes: Long = 0L,
    val lastRecordedAtMs: Long = 0L
) {
    val totalPhysicalBytes: Long get() = totalPhysicalRxBytes + totalPhysicalTxBytes
}

/**
 * Pure JVM traffic fusion engine combining:
 * 1) Android system eBPF `NetStatsParseResult` (all apps RX/TX, FG/BG, hourly buckets per physical identity)
 * 2) MultiRoute `TrafficHistoryState` (VPN tunnels, hotspot totals, CONNMARK bidirectional per-app VPN stats, offline fallback)
 * 3) Live runtime channel descriptors, egress verification state, and hotspot client counters.
 */
object TrafficFusionEngine {

    private data class MutableRxTx(
        var rxBytes: Long = 0L,
        var txBytes: Long = 0L,
        var fgBytes: Long = 0L,
        var bgBytes: Long = 0L
    ) {
        val totalBytes: Long get() = rxBytes + txBytes
        fun add(rx: Long, tx: Long, fg: Long = 0L, bg: Long = 0L) {
            rxBytes += rx
            txBytes += tx
            fgBytes += fg
            bgBytes += bg
        }
    }

    private data class ChannelInfo(
        val key: String,
        val interfaceName: String,
        val label: String,
        val transportType: String,
        val category: ChannelCategory,
        val simSubId: Int = -1
    )

    internal fun filterUniqueSingleOwnerDescriptors(
        descriptors: List<TrafficAppDescriptor>
    ): Map<Int, TrafficAppDescriptor> {
        return descriptors
            .asSequence()
            .filter { it.uid >= 0 && SystemUidCatalog.find(it.uid) == null }
            .groupBy { it.uid }
            .mapNotNull { (uid, group) ->
                if (group.size == 1) uid to group.first() else null
            }
            .toMap(LinkedHashMap())
    }

    internal fun fuse(
        range: TrafficTimeRange,
        netStats: NetStatsParseResult,
        historyState: TrafficHistoryState,
        liveChannels: List<TrafficLiveChannelDescriptor> = emptyList(),
        appDescriptorsByUid: Map<Int, TrafficAppDescriptor> = emptyMap(),
        liveAppStats: Map<Int, AppTrafficSnapshot> = emptyMap(),
        hotspotClients: List<HotspotClientTraffic> = emptyList(),
        today: LocalDate = LocalDate.now(),
        billingCycleStartDay: Int = 1,
        simQuotas: Map<String, SimTrafficQuota> = emptyMap(),
        customRange: CustomDateRange? = null,
        zoneId: ZoneId = ZoneId.systemDefault(),
        vpnFallbackLabel: String = "VPN",
        hotspotFallbackLabel: String = "Hotspot"
    ): TrafficDashboardSnapshot {
        val resolvedRange = if (range == TrafficTimeRange.CUSTOM) {
            customRange?.let { CustomDateRange.normalized(it.startDate, it.endDate, maxDate = today) }
                ?: CustomDateRange(today, today)
        } else {
            null
        }
        val minDate = when (range) {
            TrafficTimeRange.TODAY -> today
            TrafficTimeRange.DAYS_7 -> today.minusDays(6L)
            TrafficTimeRange.BILLING_CYCLE -> TrafficHistoryCodec.billingCycleStartDate(today, billingCycleStartDay)
            TrafficTimeRange.DAYS_30 -> today.minusDays(29L)
            TrafficTimeRange.ALL -> LocalDate.MIN
            TrafficTimeRange.CUSTOM -> resolvedRange!!.startDate
        }
        val maxDate = resolvedRange?.endDate ?: today
        val effectiveStart = if (minDate == LocalDate.MIN) today.minusDays(29L) else minDate
        val spanDays = java.time.temporal.ChronoUnit.DAYS.between(effectiveStart, maxDate) + 1L
        val isSingleDayTrend = range == TrafficTimeRange.TODAY || (range == TrafficTimeRange.CUSTOM && spanDays <= 1L)
        val isWeeklyTrend = range == TrafficTimeRange.CUSTOM && spanDays > 45L

        val liveByKey = liveChannels.associateBy { it.key }
        val liveByIface = liveChannels.associateBy { it.interfaceName }
        val liveBySsid = liveChannels.filter { !it.ssid.isNullOrBlank() }.associateBy { it.ssid!! }
        val liveBySubId = liveChannels.filter { it.simSubId > 0 }.associateBy { it.simSubId }

        val channelInfos = LinkedHashMap<String, ChannelInfo>()
        val channelTotals = LinkedHashMap<String, MutableRxTx>()
        val channelTrendMap = LinkedHashMap<String, LinkedHashMap<String, MutableRxTx>>()
        val appTotals = LinkedHashMap<String, MutableRxTx>()
        val appMetaByKey = LinkedHashMap<String, AppTrafficMeta>()
        val matrix = LinkedHashMap<String, LinkedHashMap<String, MutableRxTx>>() // appKey -> (channelKey -> counts)
        val appTrendMap = LinkedHashMap<String, LinkedHashMap<String, MutableRxTx>>()

        fun registerApp(uid: Int, fallbackKey: String? = null, fallbackLabel: String? = null): AppTrafficMeta {
            val desc = appDescriptorsByUid[uid]
            if (desc != null) {
                val meta = AppTrafficMeta(desc.appKey, uid, desc.label)
                appMetaByKey[meta.key] = meta
                return meta
            }
            val histMeta = historyState.appMeta.values.firstOrNull { it.uid == uid }
                ?: fallbackKey?.let { historyState.appMeta[it] }
            if (histMeta != null) {
                appMetaByKey[histMeta.key] = histMeta
                return histMeta
            }
            val key = fallbackKey ?: if (NetStatsParser.isTrackableUid(uid)) "uid:$uid" else "unknown"
            val label = fallbackLabel ?: if (NetStatsParser.isTrackableUid(uid)) "UID $uid" else key
            val meta = AppTrafficMeta(key, uid, label)
            appMetaByKey.putIfAbsent(key, meta)
            return meta
        }

        fun resolvePhysicalChannel(identity: NetStatsNetworkIdentity): ChannelInfo {
            val activeIface = identity.activeInterface
                ?: netStats.activeInterfaceByIdentityKey[identity.identityKey()]
            val liveMatch = when (identity.transport) {
                NetStatsTransport.WIFI -> identity.wifiSsid?.let { liveBySsid[it] }
                    ?: activeIface?.let { liveByIface[it] }
                NetStatsTransport.MOBILE -> (if (identity.subId > 0) liveBySubId[identity.subId] else null)
                    ?: activeIface?.let { liveByIface[it] }
                else -> activeIface?.let { liveByIface[it] }
            }
            if (liveMatch != null) {
                return ChannelInfo(
                    key = liveMatch.key,
                    interfaceName = liveMatch.interfaceName,
                    label = liveMatch.label,
                    transportType = liveMatch.transportType,
                    category = ChannelCategory.PHYSICAL,
                    simSubId = liveMatch.simSubId
                )
            }
            val fallbackKey = when (identity.transport) {
                NetStatsTransport.WIFI -> if (!identity.wifiSsid.isNullOrBlank()) {
                    "wifi:${identity.wifiSsid}"
                } else {
                    activeIface ?: "wifi"
                }
                NetStatsTransport.MOBILE -> if (identity.subId > 0) {
                    "sim:sub:${identity.subId}"
                } else {
                    activeIface ?: "cellular"
                }
                NetStatsTransport.ETHERNET -> activeIface ?: "eth0"
                NetStatsTransport.BLUETOOTH -> activeIface ?: "bt-pan"
                NetStatsTransport.VPN -> "vpn:system"
                NetStatsTransport.OTHER -> activeIface ?: "other"
            }
            val label = when (identity.transport) {
                NetStatsTransport.WIFI -> if (!identity.wifiSsid.isNullOrBlank()) {
                    "WLAN · ${identity.wifiSsid}"
                } else {
                    activeIface ?: "WLAN"
                }
                NetStatsTransport.MOBILE -> if (identity.subId > 0) {
                    "SIM (sub ${identity.subId})"
                } else {
                    activeIface ?: "Cellular"
                }
                NetStatsTransport.ETHERNET -> activeIface ?: "Ethernet"
                NetStatsTransport.BLUETOOTH -> activeIface ?: "Bluetooth"
                NetStatsTransport.VPN -> vpnFallbackLabel
                NetStatsTransport.OTHER -> activeIface ?: "Other"
            }
            val transportType = when (identity.transport) {
                NetStatsTransport.WIFI -> "WLAN"
                NetStatsTransport.MOBILE -> "cellular"
                NetStatsTransport.ETHERNET -> "ethernet"
                NetStatsTransport.BLUETOOTH -> "bluetooth"
                NetStatsTransport.VPN -> "vpn"
                NetStatsTransport.OTHER -> "other"
            }
            return ChannelInfo(
                key = fallbackKey,
                interfaceName = activeIface ?: fallbackKey,
                label = label,
                transportType = transportType,
                category = if (identity.transport == NetStatsTransport.VPN) ChannelCategory.VPN else ChannelCategory.PHYSICAL,
                simSubId = identity.subId
            )
        }

        fun resolveVpnNetStatsChannel(identity: NetStatsNetworkIdentity): ChannelInfo {
            val activeIface = identity.activeInterface
                ?: netStats.activeInterfaceByIdentityKey[identity.identityKey()]
            val liveVpns = liveChannels.filter {
                !it.isHotspot && TrafficHistoryCodec.classifyChannel(it.key, it.interfaceName, it.transportType) == ChannelCategory.VPN
            }
            val singleLiveVpn = liveVpns.singleOrNull()
            if (singleLiveVpn != null) {
                return ChannelInfo(
                    key = singleLiveVpn.key,
                    interfaceName = singleLiveVpn.interfaceName,
                    label = singleLiveVpn.label,
                    transportType = singleLiveVpn.transportType,
                    category = ChannelCategory.VPN
                )
            }
            return ChannelInfo(
                key = "vpn:system",
                interfaceName = activeIface ?: "tun",
                label = vpnFallbackLabel,
                transportType = "vpn",
                category = ChannelCategory.VPN
            )
        }

        fun resolveHotspotNetStatsChannel(): ChannelInfo {
            val singleLiveHotspot = liveChannels.filter { it.isHotspot }.singleOrNull()
            if (singleLiveHotspot != null) {
                return ChannelInfo(
                    key = singleLiveHotspot.key,
                    interfaceName = singleLiveHotspot.interfaceName,
                    label = singleLiveHotspot.label,
                    transportType = singleLiveHotspot.transportType,
                    category = ChannelCategory.HOTSPOT
                )
            }
            return ChannelInfo(
                key = "hotspot:system",
                interfaceName = "tethering",
                label = hotspotFallbackLabel,
                transportType = "hotspot",
                category = ChannelCategory.HOTSPOT
            )
        }

        fun resolveHistoryChannel(key: String): ChannelInfo {
            val live = liveByKey[key] ?: liveByIface[key]
            if (live != null) {
                val cat = if (live.isHotspot) ChannelCategory.HOTSPOT else TrafficHistoryCodec.classifyChannel(
                    live.key,
                    live.interfaceName,
                    live.transportType
                )
                return ChannelInfo(
                    key = live.key,
                    interfaceName = live.interfaceName,
                    label = live.label,
                    transportType = live.transportType,
                    category = cat,
                    simSubId = live.simSubId
                )
            }
            val meta = historyState.channelMeta[key]
            val iface = meta?.interfaceName ?: key
            val type = meta?.transportType ?: TrafficHistoryCodec.inferTransportType(iface)
            val cat = TrafficHistoryCodec.classifyChannel(key, iface, type)
            return ChannelInfo(
                key = key,
                interfaceName = iface,
                label = meta?.label ?: iface,
                transportType = type,
                category = cat,
                simSubId = -1
            )
        }

        fun trendBucketKeyForDate(d: LocalDate): String = if (isWeeklyTrend) {
            val weekIndex = (java.time.temporal.ChronoUnit.DAYS.between(effectiveStart, d) / 7L).coerceAtLeast(0L)
            effectiveStart.plusDays(weekIndex * 7L).toString()
        } else {
            d.toString()
        }
        fun trendBucketKeyForEpochSec(epochSec: Long): Pair<LocalDate, String> {
            val dt = Instant.ofEpochSecond(epochSec).atZone(zoneId).toLocalDateTime()
            val d = dt.toLocalDate()
            val bucketKey = if (isSingleDayTrend) {
                val twoHourStart = (dt.hour / 2) * 2
                "${d}T${twoHourStart.toString().padStart(2, '0')}"
            } else {
                trendBucketKeyForDate(d)
            }
            return d to bucketKey
        }

        // 1. Fuse NetStats buckets if present (authoritative for physical channels & all-app RX/TX)
        val hasNetStats = netStats.buckets.isNotEmpty()
        val hasPhysicalNetStats = netStats.buckets.any { it.identity.transport != NetStatsTransport.VPN }
        val billingCycleUsageByChannel = LinkedHashMap<String, Long>()
        fun cycleStartForCellular(ch: ChannelInfo): LocalDate {
            val startDay = SimTrafficQuotaPolicy.billingStartDayForChannel(
                quotas = simQuotas,
                channelKey = ch.key,
                simSubId = ch.simSubId,
                fallbackStartDay = billingCycleStartDay
            )
            return TrafficHistoryCodec.billingCycleStartDate(today, startDay)
        }
        var netStatsVpnTotal = 0L
        var netStatsHotspotTotal = 0L
        if (hasNetStats) {
            for (bucket in netStats.buckets) {
                val (d, _) = trendBucketKeyForEpochSec(bucket.startEpochSec)
                if (d < minDate || d > maxDate) continue
                if (bucket.identity.transport == NetStatsTransport.VPN) {
                    netStatsVpnTotal += bucket.totalBytes
                } else if (bucket.uid == NetStatsParser.UID_TETHERING) {
                    netStatsHotspotTotal += bucket.totalBytes
                }
            }
        }
        var historyVpnTotal = 0L
        var historyHotspotTotal = 0L
        for ((dateStr, buckets) in historyState.channelDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate || d > maxDate) continue
            for ((chKey, v) in buckets) {
                when (resolveHistoryChannel(chKey).category) {
                    ChannelCategory.VPN -> historyVpnTotal += v.totalBytes
                    ChannelCategory.HOTSPOT -> historyHotspotTotal += v.totalBytes
                    ChannelCategory.PHYSICAL -> Unit
                }
            }
        }
        val preferHistoryVpn = historyVpnTotal > 0L && historyVpnTotal * 5L >= netStatsVpnTotal
        val preferHistoryHotspot = historyHotspotTotal > 0L && historyHotspotTotal * 5L >= netStatsHotspotTotal

        if (hasNetStats) {
            for (bucket in netStats.buckets) {
                val (d, bucketKey) = trendBucketKeyForEpochSec(bucket.startEpochSec)
                if (d > today) continue

                val isVpnBucket = bucket.identity.transport == NetStatsTransport.VPN
                if (!isVpnBucket && bucket.identity.transport == NetStatsTransport.MOBILE) {
                    val mobCh = resolvePhysicalChannel(bucket.identity)
                    if (d >= cycleStartForCellular(mobCh)) {
                        billingCycleUsageByChannel[mobCh.key] =
                            (billingCycleUsageByChannel[mobCh.key] ?: 0L) + bucket.totalBytes
                    }
                }
                if (d < minDate || d > maxDate) continue

                if (isVpnBucket && preferHistoryVpn) continue

                val ch = if (isVpnBucket) {
                    resolveVpnNetStatsChannel(bucket.identity)
                } else {
                    resolvePhysicalChannel(bucket.identity)
                }
                channelInfos[ch.key] = ch
                val fg = if (bucket.isForeground) bucket.totalBytes else 0L
                val bg = if (!bucket.isForeground) bucket.totalBytes else 0L

                channelTotals.getOrPut(ch.key) { MutableRxTx() }.add(bucket.rxBytes, bucket.txBytes, fg, bg)
                channelTrendMap.getOrPut(ch.key) { LinkedHashMap() }
                    .getOrPut(bucketKey) { MutableRxTx() }
                    .add(bucket.rxBytes, bucket.txBytes)

                val appMeta = registerApp(bucket.uid)
                // Android NetStats migrates VPN bytes onto the physical underlay for each UID,
                // so never add NetStats VPN bytes on top of physical appTotals.
                if (!isVpnBucket || !hasPhysicalNetStats) {
                    appTotals.getOrPut(appMeta.key) { MutableRxTx() }.add(bucket.rxBytes, bucket.txBytes, fg, bg)
                    appTrendMap.getOrPut(appMeta.key) { LinkedHashMap() }
                        .getOrPut(bucketKey) { MutableRxTx() }
                        .add(bucket.rxBytes, bucket.txBytes)
                }
                matrix.getOrPut(appMeta.key) { LinkedHashMap() }
                    .getOrPut(ch.key) { MutableRxTx() }
                    .add(bucket.rxBytes, bucket.txBytes, fg, bg)

                if (!isVpnBucket && bucket.uid == NetStatsParser.UID_TETHERING && !preferHistoryHotspot) {
                    val hsCh = resolveHotspotNetStatsChannel()
                    channelInfos[hsCh.key] = hsCh
                    channelTotals.getOrPut(hsCh.key) { MutableRxTx() }.add(bucket.rxBytes, bucket.txBytes, fg, bg)
                    channelTrendMap.getOrPut(hsCh.key) { LinkedHashMap() }
                        .getOrPut(bucketKey) { MutableRxTx() }
                        .add(bucket.rxBytes, bucket.txBytes)
                    matrix.getOrPut(appMeta.key) { LinkedHashMap() }
                        .getOrPut(hsCh.key) { MutableRxTx() }
                        .add(bucket.rxBytes, bucket.txBytes, fg, bg)
                }
            }
        }

        // 2. Fuse History channels: virtual (VPN / Hotspot); physical only as fallback if NetStats empty
        val historySummary = TrafficHistoryCodec.querySummary(
            state = historyState,
            range = range,
            today = today,
            billingCycleStartDay = billingCycleStartDay,
            customRange = resolvedRange
        )
        for ((dateStr, buckets) in historyState.channelDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d > today) continue
            if (!hasPhysicalNetStats) {
                for ((chKey, v) in buckets) {
                    val ch = resolveHistoryChannel(chKey)
                    if (ch.category == ChannelCategory.PHYSICAL &&
                        ch.transportType.equals("cellular", ignoreCase = true) &&
                        d >= cycleStartForCellular(ch)
                    ) {
                        billingCycleUsageByChannel[ch.key] =
                            (billingCycleUsageByChannel[ch.key] ?: 0L) + v.totalBytes
                    }
                }
            }
            if (d < minDate || d > maxDate) continue
            for ((chKey, v) in buckets) {
                val ch = resolveHistoryChannel(chKey)
                if (ch.category == ChannelCategory.PHYSICAL && hasPhysicalNetStats) continue
                if (ch.category == ChannelCategory.VPN && !preferHistoryVpn && netStatsVpnTotal > 0L) continue
                if (ch.category == ChannelCategory.HOTSPOT && !preferHistoryHotspot && netStatsHotspotTotal > 0L) continue
                channelInfos[ch.key] = ch
                channelTotals.getOrPut(ch.key) { MutableRxTx() }.add(v.rxBytes, v.txBytes)
                if (!isSingleDayTrend) {
                    channelTrendMap.getOrPut(ch.key) { LinkedHashMap() }
                        .getOrPut(trendBucketKeyForDate(d)) { MutableRxTx() }
                        .add(v.rxBytes, v.txBytes)
                }
            }
        }
        if (isSingleDayTrend) {
            val dayPrefix = maxDate.toString()
            for ((hourKey, buckets) in historyState.channelHourly) {
                if (!hourKey.startsWith(dayPrefix)) continue
                val hour = hourKey.substringAfter('T').toIntOrNull() ?: continue
                val twoHourKey = "${dayPrefix}T${((hour / 2) * 2).toString().padStart(2, '0')}"
                for ((chKey, v) in buckets) {
                    val ch = resolveHistoryChannel(chKey)
                    if (ch.category == ChannelCategory.PHYSICAL && hasPhysicalNetStats) continue
                    if (ch.category == ChannelCategory.VPN && !preferHistoryVpn && netStatsVpnTotal > 0L) continue
                    if (ch.category == ChannelCategory.HOTSPOT && !preferHistoryHotspot && netStatsHotspotTotal > 0L) continue
                    channelTrendMap.getOrPut(ch.key) { LinkedHashMap() }
                        .getOrPut(twoHourKey) { MutableRxTx() }
                        .add(v.rxBytes, v.txBytes)
                }
            }
        }

        // 3. Fuse History per-app VPN (and fallback physical if NetStats empty)
        for ((dateStr, appsMap) in historyState.appDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate || d > maxDate) continue
            for ((rawAppKey, ifacesMap) in appsMap) {
                val histMeta = historyState.appMeta[rawAppKey]
                val appMeta = registerApp(
                    uid = histMeta?.uid ?: -1,
                    fallbackKey = rawAppKey,
                    fallbackLabel = histMeta?.label
                )
                for ((ifaceOrKey, v) in ifacesMap) {
                    val ch = resolveHistoryChannel(ifaceOrKey)
                    if (ch.category == ChannelCategory.PHYSICAL && hasPhysicalNetStats) continue
                    if (ch.category == ChannelCategory.VPN && !preferHistoryVpn && netStatsVpnTotal > 0L) continue
                    if (ch.category == ChannelCategory.HOTSPOT && !preferHistoryHotspot && netStatsHotspotTotal > 0L) continue
                    channelInfos.putIfAbsent(ch.key, ch)
                    val rx = v.rxBytes
                    val tx = if (v.txBytes > 0L || v.rxBytes > 0L) v.txBytes else v.bytes
                    if (rx == 0L && tx == 0L) continue

                    // NOTE: Do NOT add VPN app bytes on top of physical appTotals when NetStats already
                    // captured the physical underlay bytes for that app (otherwise app total doubles!).
                    if (!hasPhysicalNetStats || ch.category != ChannelCategory.VPN) {
                        appTotals.getOrPut(appMeta.key) { MutableRxTx() }.add(rx, tx)
                    }
                    matrix.getOrPut(appMeta.key) { LinkedHashMap() }
                        .getOrPut(ch.key) { MutableRxTx() }
                        .add(rx, tx)
                }
            }
        }

        // 4. Build final Channel lists (PHYSICAL vs VIRTUAL)
        val allChannelEntries = channelTotals.entries
            .filter { it.value.totalBytes > 0L }
            .sortedByDescending { it.value.totalBytes }
            .mapNotNull { (key, counts) ->
                channelInfos[key]?.let { it to counts }
            }

        val physicalPairs = allChannelEntries.filter { it.first.category == ChannelCategory.PHYSICAL }
        val virtualPairs = allChannelEntries.filter { it.first.category != ChannelCategory.PHYSICAL }

        val physRx = physicalPairs.sumOf { it.second.rxBytes }
        val physTx = physicalPairs.sumOf { it.second.txBytes }
        val physTotal = (physRx + physTx).toDouble()

        val vpnRx = virtualPairs.filter { it.first.category == ChannelCategory.VPN }.sumOf { it.second.rxBytes }
        val vpnTx = virtualPairs.filter { it.first.category == ChannelCategory.VPN }.sumOf { it.second.txBytes }
        val hsRx = virtualPairs.filter { it.first.category == ChannelCategory.HOTSPOT }.sumOf { it.second.rxBytes }
        val hsTx = virtualPairs.filter { it.first.category == ChannelCategory.HOTSPOT }.sumOf { it.second.txBytes }
        val virtTotal = (vpnRx + vpnTx + hsRx + hsTx).toDouble()

        val physicalChannels = physicalPairs.map { (ch, counts) ->
            val share = if (physTotal > 0.0) {
                ((counts.totalBytes.toDouble() * 100.0) / physTotal).roundToInt().coerceIn(0, 100)
            } else 0
            ChannelUsageSummary(
                key = ch.key,
                interfaceName = ch.interfaceName,
                label = ch.label,
                transportType = ch.transportType,
                category = ChannelCategory.PHYSICAL,
                rxBytes = counts.rxBytes,
                txBytes = counts.txBytes,
                totalBytes = counts.totalBytes,
                sharePercent = share,
                simSubId = ch.simSubId,
                billingCycleUsageBytes = if (ch.transportType.equals("cellular", ignoreCase = true)) {
                    billingCycleUsageByChannel[ch.key] ?: 0L
                } else {
                    null
                }
            )
        }
        val virtualChannels = virtualPairs.map { (ch, counts) ->
            val share = if (virtTotal > 0.0) {
                ((counts.totalBytes.toDouble() * 100.0) / virtTotal).roundToInt().coerceIn(0, 100)
            } else 0
            ChannelUsageSummary(
                key = ch.key,
                interfaceName = ch.interfaceName,
                label = ch.label,
                transportType = ch.transportType,
                category = ch.category,
                rxBytes = counts.rxBytes,
                txBytes = counts.txBytes,
                totalBytes = counts.totalBytes,
                sharePercent = share,
                simSubId = ch.simSubId
            )
        }

        // 5. Build Trend Slots (shared across overall, channels, and apps)
        val trendSlots = buildTrendSlots(range, today, billingCycleStartDay, resolvedRange)
        val overallTrend = trendSlots.map { (slotKey, slotLabel) ->
            var rx = 0L
            var tx = 0L
            for ((ch, _) in physicalPairs) {
                val cell = channelTrendMap[ch.key]?.get(slotKey)
                if (cell != null) {
                    rx += cell.rxBytes
                    tx += cell.txBytes
                }
            }
            TrafficTrendPoint(key = slotKey, label = slotLabel, rxBytes = rx, txBytes = tx)
        }
        val channelTrends = channelInfos.keys.associateWith { chKey ->
            val bySlot = channelTrendMap[chKey].orEmpty()
            trendSlots.map { (slotKey, slotLabel) ->
                val cell = bySlot[slotKey]
                TrafficTrendPoint(
                    key = slotKey,
                    label = slotLabel,
                    rxBytes = cell?.rxBytes ?: 0L,
                    txBytes = cell?.txBytes ?: 0L
                )
            }
        }
        val appTrends = appTotals.keys.associateWith { appKey ->
            val bySlot = appTrendMap[appKey].orEmpty()
            trendSlots.map { (slotKey, slotLabel) ->
                val cell = bySlot[slotKey]
                TrafficTrendPoint(
                    key = slotKey,
                    label = slotLabel,
                    rxBytes = cell?.rxBytes ?: 0L,
                    txBytes = cell?.txBytes ?: 0L
                )
            }
        }

        // 6. Build Apps list & bidirectional Channel <-> App cross-query map
        val apps = appTotals.entries
            .filter { it.value.totalBytes > 0L }
            .sortedByDescending { it.value.totalBytes }
            .map { (appKey, totals) ->
                val meta = appMetaByKey[appKey] ?: AppTrafficMeta(appKey, -1, appKey)
                val perChannel = matrix[appKey].orEmpty()
                val physAppSum = perChannel.entries
                    .filter { channelInfos[it.key]?.category == ChannelCategory.PHYSICAL }
                    .sumOf { it.value.totalBytes }
                val denom = (if (physAppSum > 0L) physAppSum else totals.totalBytes).toDouble()
                val channelsForApp = perChannel.entries
                    .filter { it.value.totalBytes > 0L }
                    .mapNotNull { (chKey, c) ->
                        val ch = channelInfos[chKey] ?: return@mapNotNull null
                        val share = if (denom > 0.0) {
                            ((c.totalBytes.toDouble() * 100.0) / denom).roundToInt().coerceIn(0, 100)
                        } else 0
                        AppChannelUsage(
                            channelKey = ch.key,
                            interfaceName = ch.interfaceName,
                            channelLabel = ch.label,
                            transportType = ch.transportType,
                            category = ch.category,
                            rxBytes = c.rxBytes,
                            txBytes = c.txBytes,
                            totalBytes = c.totalBytes,
                            sharePercent = share
                        )
                    }
                    .sortedWith(
                        compareBy<AppChannelUsage> { it.category != ChannelCategory.PHYSICAL }
                            .thenByDescending { it.totalBytes }
                    )
                val liveVerif = if (meta.uid >= 0) liveAppStats[meta.uid]?.verification else null
                AppUsageSummary(
                    appKey = appKey,
                    uid = meta.uid,
                    label = meta.label,
                    rxBytes = totals.rxBytes,
                    txBytes = totals.txBytes,
                    totalBytes = totals.totalBytes,
                    foregroundBytes = totals.fgBytes,
                    backgroundBytes = totals.bgBytes,
                    verification = liveVerif,
                    channels = channelsForApp
                )
            }

        val appsByChannelRaw = LinkedHashMap<String, MutableList<Pair<AppTrafficMeta, MutableRxTx>>>()
        for ((appKey, perChannel) in matrix) {
            val meta = appMetaByKey[appKey] ?: AppTrafficMeta(appKey, -1, appKey)
            for ((chKey, c) in perChannel) {
                if (c.totalBytes <= 0L) continue
                appsByChannelRaw.getOrPut(chKey) { ArrayList() }.add(meta to c)
            }
        }
        val appsByChannel = appsByChannelRaw.mapValues { (chKey, list) ->
            val chSum = channelTotals[chKey]?.totalBytes?.takeIf { it > 0L }
                ?: list.sumOf { it.second.totalBytes }
            val denom = chSum.toDouble()
            list.sortedByDescending { it.second.totalBytes }
                .map { (meta, c) ->
                    val share = if (denom > 0.0) {
                        ((c.totalBytes.toDouble() * 100.0) / denom).roundToInt().coerceIn(0, 100)
                    } else 0
                    ChannelAppUsage(
                        appKey = meta.key,
                        uid = meta.uid,
                        label = meta.label,
                        rxBytes = c.rxBytes,
                        txBytes = c.txBytes,
                        totalBytes = c.totalBytes,
                        sharePercent = share,
                        foregroundBytes = c.fgBytes,
                        backgroundBytes = c.bgBytes,
                        verification = if (meta.uid >= 0) liveAppStats[meta.uid]?.verification else null
                    )
                }
        }

        return TrafficDashboardSnapshot(
            range = range,
            customRange = resolvedRange,
            usedSystemNetStats = hasNetStats,
            physicalChannels = physicalChannels,
            virtualChannels = virtualChannels,
            apps = apps,
            appsByChannel = appsByChannel,
            overallTrend = overallTrend,
            channelTrends = channelTrends,
            appTrends = appTrends,
            hotspotClients = hotspotClients,
            totalPhysicalRxBytes = physRx,
            totalPhysicalTxBytes = physTx,
            totalVpnRxBytes = vpnRx,
            totalVpnTxBytes = vpnTx,
            totalHotspotRxBytes = hsRx,
            totalHotspotTxBytes = hsTx,
            lastRecordedAtMs = historySummary.lastRecordedAtMs
        )
    }

    private fun buildTrendSlots(
        range: TrafficTimeRange,
        today: LocalDate,
        billingCycleStartDay: Int,
        customRange: CustomDateRange? = null
    ): List<Pair<String, String>> {
        val startDate = when (range) {
            TrafficTimeRange.TODAY -> today
            TrafficTimeRange.DAYS_7 -> today.minusDays(6L)
            TrafficTimeRange.BILLING_CYCLE -> TrafficHistoryCodec.billingCycleStartDate(today, billingCycleStartDay)
            TrafficTimeRange.DAYS_30 -> today.minusDays(29L)
            TrafficTimeRange.ALL -> today.minusDays(29L)
            TrafficTimeRange.CUSTOM -> customRange?.startDate ?: today
        }
        val endDate = if (range == TrafficTimeRange.CUSTOM) customRange?.endDate ?: today else today
        val spanDays = java.time.temporal.ChronoUnit.DAYS.between(startDate, endDate) + 1L
        if (range == TrafficTimeRange.TODAY || (range == TrafficTimeRange.CUSTOM && spanDays <= 1L)) {
            val dayStr = endDate.toString()
            return (0 until 24 step 2).map { h ->
                val hh = h.toString().padStart(2, '0')
                "${dayStr}T$hh" to "$hh:00"
            }
        }
        if (range == TrafficTimeRange.CUSTOM && spanDays > 45L) {
            val slots = ArrayList<Pair<String, String>>()
            var ws = startDate
            while (ws <= endDate) {
                val rawEnd = ws.plusDays(6L)
                val we = if (rawEnd > endDate) endDate else rawEnd
                val label = if (ws == we) {
                    "${ws.monthValue}/${ws.dayOfMonth}"
                } else {
                    "${ws.monthValue}/${ws.dayOfMonth}–${we.monthValue}/${we.dayOfMonth}"
                }
                slots.add(ws.toString() to label)
                ws = ws.plusDays(7L)
            }
            return slots
        }
        return generateSequence(startDate) { d -> if (d < endDate) d.plusDays(1L) else null }
            .map { d -> d.toString() to "${d.monthValue}/${d.dayOfMonth}" }
            .toList()
    }
}

object TrafficCsvExporter {
    fun export(snapshot: TrafficDashboardSnapshot): String {
        val sb = StringBuilder()
        sb.append('\uFEFF') // UTF-8 BOM for Excel compatibility
        sb.appendLine("Section,Range,Key,Name,Category,RX_Bytes,TX_Bytes,Total_Bytes,Share_Percent,FG_Bytes,BG_Bytes")
        val rangeName = if (snapshot.range == TrafficTimeRange.CUSTOM && snapshot.customRange != null) {
            snapshot.customRange.csvTag()
        } else {
            snapshot.range.name
        }
        for (ch in snapshot.physicalChannels + snapshot.virtualChannels) {
            sb.appendLine(
                listOf(
                    "CHANNEL",
                    rangeName,
                    ch.key,
                    ch.label,
                    ch.category.name,
                    ch.rxBytes.toString(),
                    ch.txBytes.toString(),
                    ch.totalBytes.toString(),
                    ch.sharePercent.toString(),
                    "",
                    ""
                ).joinToString(",") { escapeCsv(it) }
            )
        }
        for (app in snapshot.apps) {
            sb.appendLine(
                listOf(
                    "APP",
                    rangeName,
                    app.appKey,
                    app.label,
                    if (NetStatsParser.isTrackableUid(app.uid)) "UID_${app.uid}" else "",
                    app.rxBytes.toString(),
                    app.txBytes.toString(),
                    app.totalBytes.toString(),
                    "",
                    app.foregroundBytes.toString(),
                    app.backgroundBytes.toString()
                ).joinToString(",") { escapeCsv(it) }
            )
        }
        return sb.toString()
    }

    private fun escapeCsv(value: String): String {
        val needsQuote = value.contains(',') || value.contains('"') ||
            value.contains('\n') || value.contains('\r')
        if (!needsQuote) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }
}

object TrafficFusionRepository {
    suspend fun loadDashboard(
        context: Context,
        range: TrafficTimeRange,
        liveChannels: List<NetworkChannel>,
        appDescriptorsByUid: Map<Int, TrafficAppDescriptor>,
        liveAppStats: Map<Int, AppTrafficSnapshot>,
        hotspotClients: List<HotspotClientTraffic>,
        billingCycleStartDay: Int = 1,
        simQuotas: Map<String, SimTrafficQuota> = emptyMap(),
        customRange: CustomDateRange? = null
    ): TrafficDashboardSnapshot = withContext(Dispatchers.IO) {
        val historyState = TrafficHistoryStore.snapshotState(context)
        val netStats = runCatching { SuHelper.readSystemNetStats() }
            .getOrDefault(com.multiroute.util.NetStatsParseResult())

        val descriptors = liveChannels.map { ch ->
            val key = if (ch.isHotspot) "hotspot:${ch.interfaceName}" else ch.id
            val label = if (VpnTargets.isVpn(ch.id)) {
                NetworkUtils.savedTargetLabel(context, ch.id)
            } else {
                NetworkUtils.channelLabel(context, ch)
            }
            TrafficLiveChannelDescriptor(
                key = key,
                interfaceName = ch.interfaceName,
                label = label,
                transportType = if (ch.isHotspot) "hotspot" else ch.transportType,
                ssid = ch.ssid,
                simSlotIndex = ch.cellularSlot,
                simSubId = ch.subscriptionId,
                isHotspot = ch.isHotspot
            )
        }.toMutableList()

        val subs = runCatching {
            com.multiroute.cellular.CellularSubscriptions.read(context, useLastConfirmed = true)
        }.getOrDefault(emptyList())
        for (sub in subs) {
            if (sub.subId <= 0 || descriptors.any { it.simSubId == sub.subId }) continue
            val slotPart = if (sub.slot > 0) "SIM ${sub.slot}" else "SIM (sub ${sub.subId})"
            val label = if (sub.carrier.isNotBlank()) "$slotPart · ${sub.carrier}" else slotPart
            descriptors.add(
                TrafficLiveChannelDescriptor(
                    key = sub.key ?: "sim:sub:${sub.subId}",
                    interfaceName = sub.networks.values.firstOrNull()
                        ?: "sim${if (sub.slot > 0) sub.slot else sub.subId}",
                    label = label,
                    transportType = "cellular",
                    simSlotIndex = sub.slot,
                    simSubId = sub.subId,
                    isHotspot = false
                )
            )
        }

        val resolvedDescriptors = LinkedHashMap(appDescriptorsByUid)
        val observedUids = LinkedHashSet<Int>()
        for (b in netStats.buckets) {
            if (NetStatsParser.isTrackableUid(b.uid)) observedUids.add(b.uid)
        }
        for (meta in historyState.appMeta.values) {
            if (NetStatsParser.isTrackableUid(meta.uid)) observedUids.add(meta.uid)
        }
        observedUids.addAll(resolvedDescriptors.keys)
        val pm = context.packageManager
        for (uid in observedUids) {
            val sysInfo = SystemUidCatalog.find(uid)
            if (sysInfo != null) {
                resolvedDescriptors[uid] = TrafficAppDescriptor(
                    appKey = "uid:$uid",
                    uid = uid,
                    label = context.getString(sysInfo.titleRes)
                )
            } else if (uid >= 1000) {
                val pkgs = runCatching { pm.getPackagesForUid(uid)?.toList().orEmpty() }
                    .getOrDefault(emptyList())
                    .filter { it.isNotBlank() }
                    .distinct()
                if (pkgs.size > 1) {
                    val labels = pkgs.map { pkg ->
                        runCatching {
                            val ai = pm.getApplicationInfo(pkg, 0)
                            pm.getApplicationLabel(ai).toString()
                        }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
                    }.sortedWith(String.CASE_INSENSITIVE_ORDER)
                    resolvedDescriptors[uid] = TrafficAppDescriptor(
                        appKey = "uid:$uid",
                        uid = uid,
                        label = context.getString(R.string.traffic_shared_uid_label, labels.first(), pkgs.size)
                    )
                } else if (pkgs.size == 1 && !resolvedDescriptors.containsKey(uid)) {
                    val pkg = pkgs.first()
                    val label = runCatching {
                        val ai = pm.getApplicationInfo(pkg, 0)
                        pm.getApplicationLabel(ai).toString()
                    }.getOrNull()?.takeIf { it.isNotBlank() } ?: pkg
                    resolvedDescriptors[uid] = TrafficAppDescriptor(
                        appKey = "uid:$uid",
                        uid = uid,
                        label = label
                    )
                }
            }
        }

        TrafficFusionEngine.fuse(
            range = range,
            netStats = netStats,
            historyState = historyState,
            liveChannels = descriptors,
            appDescriptorsByUid = resolvedDescriptors,
            liveAppStats = liveAppStats,
            hotspotClients = hotspotClients,
            billingCycleStartDay = billingCycleStartDay,
            simQuotas = simQuotas,
            customRange = customRange,
            vpnFallbackLabel = context.getString(R.string.traffic_cat_vpn),
            hotspotFallbackLabel = context.getString(R.string.traffic_cat_hotspot)
        )
    }
}
