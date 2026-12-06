package com.multiroute.data

import android.content.Context
import com.multiroute.util.AppInterfaceTraffic
import com.multiroute.util.InterfaceByteCounters
import com.multiroute.util.RouteRuleBuilder
import com.multiroute.util.VpnTargets
import org.json.JSONObject
import java.io.File
import java.time.LocalDate
import kotlin.math.roundToInt

enum class TrafficTimeRange {
    TODAY,
    DAYS_7,
    DAYS_30,
    ALL
}

data class ChannelByteTotal(
    val rxBytes: Long,
    val txBytes: Long
) {
    val totalBytes: Long get() = rxBytes + txBytes
}

data class AppByteTotal(
    val bytes: Long,
    val packets: Long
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

data class AggregatedChannelTraffic(
    val key: String,
    val interfaceName: String,
    val label: String,
    val transportType: String,
    val rxBytes: Long,
    val txBytes: Long,
    val totalBytes: Long,
    val sharePercent: Int
)

data class AggregatedAppTraffic(
    val appKey: String,
    val uid: Int,
    val label: String,
    val totalBytes: Long,
    val totalPackets: Long,
    val breakdown: List<AppInterfaceTraffic>
)

data class TrafficHistorySummary(
    val range: TrafficTimeRange = TrafficTimeRange.TODAY,
    val channels: List<AggregatedChannelTraffic> = emptyList(),
    val dailyTotals: List<DailyChannelTraffic> = emptyList(),
    val apps: List<AggregatedAppTraffic> = emptyList(),
    val totalChannelRxBytes: Long = 0L,
    val totalChannelTxBytes: Long = 0L,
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
    val lastAppCounters: LinkedHashMap<String, AppByteTotal> = LinkedHashMap(),
    val appMeta: LinkedHashMap<String, AppTrafficMeta> = LinkedHashMap(),
    val appDaily: LinkedHashMap<String, LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>> = LinkedHashMap()
)

internal object TrafficHistoryCodec {
    private const val VERSION = 1
    const val MAX_RETENTION_DAYS = 30L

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
        val dateStr = today.toString()
        val rebooted = state.lastBootCount > 0 && bootCount > 0 && bootCount != state.lastBootCount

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
            }
        }

        for ((uid, ifaceMap) in appCounters) {
            val meta = appMetaByUid[uid]
                ?: state.appMeta.values.firstOrNull { it.uid == uid }
                ?: AppTrafficMeta(key = "uid:$uid", uid = uid, label = "UID $uid")
            state.appMeta[meta.key] = meta

            for ((iface, counts) in ifaceMap) {
                val pkts = counts.first.coerceAtLeast(0L)
                val bytes = counts.second.coerceAtLeast(0L)
                val baselineKey = "$uid:$iface"
                val prev = state.lastAppCounters[baselineKey]
                val deltaBytes: Long
                val deltaPkts: Long
                if (prev == null || rebooted) {
                    deltaBytes = bytes
                    deltaPkts = pkts
                } else {
                    deltaBytes = if (bytes >= prev.bytes) bytes - prev.bytes else bytes
                    deltaPkts = if (pkts >= prev.packets) pkts - prev.packets else pkts
                }
                state.lastAppCounters[baselineKey] = AppByteTotal(bytes, pkts)

                if (deltaBytes > 0L || deltaPkts > 0L) {
                    val bucketKey = channelMetaByIface[iface]?.key?.takeIf(VpnTargets::isVpn)
                        ?: state.ifaceToChannelKey[iface]?.takeIf(VpnTargets::isVpn)
                        ?: iface
                    val dayApps = state.appDaily.getOrPut(dateStr) { LinkedHashMap() }
                    val appBucket = dayApps.getOrPut(meta.key) { LinkedHashMap() }
                    val old = appBucket[bucketKey] ?: AppByteTotal(0L, 0L)
                    appBucket[bucketKey] = AppByteTotal(old.bytes + deltaBytes, old.packets + deltaPkts)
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
        today: LocalDate = LocalDate.now()
    ): TrafficHistorySummary {
        val minDate = when (range) {
            TrafficTimeRange.TODAY -> today
            TrafficTimeRange.DAYS_7 -> today.minusDays(6L)
            TrafficTimeRange.DAYS_30 -> today.minusDays(29L)
            TrafficTimeRange.ALL -> LocalDate.MIN
        }

        val channelAcc = LinkedHashMap<String, ChannelByteTotal>()
        for ((dateStr, buckets) in state.channelDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate) continue
            for ((key, total) in buckets) {
                val old = channelAcc[key] ?: ChannelByteTotal(0L, 0L)
                channelAcc[key] = ChannelByteTotal(old.rxBytes + total.rxBytes, old.txBytes + total.txBytes)
            }
        }

        val totalRx = channelAcc.values.sumOf { it.rxBytes }
        val totalTx = channelAcc.values.sumOf { it.txBytes }
        val totalAllChannels = (totalRx + totalTx).toDouble()

        val channels = channelAcc.entries
            .filter { it.value.totalBytes > 0L }
            .sortedByDescending { it.value.totalBytes }
            .map { (key, total) ->
                val meta = state.channelMeta[key]
                val iface = meta?.interfaceName ?: key
                val share = if (totalAllChannels > 0.0) {
                    ((total.totalBytes.toDouble() * 100.0) / totalAllChannels).roundToInt().coerceIn(0, 100)
                } else 0
                AggregatedChannelTraffic(
                    key = key,
                    interfaceName = iface,
                    label = meta?.label ?: iface,
                    transportType = meta?.transportType ?: inferTransportType(iface),
                    rxBytes = total.rxBytes,
                    txBytes = total.txBytes,
                    totalBytes = total.totalBytes,
                    sharePercent = share
                )
            }

        val dailyTotals = (6L downTo 0L).map { offset ->
            val d = today.minusDays(offset)
            val buckets = state.channelDaily[d.toString()].orEmpty()
            DailyChannelTraffic(
                date = d.toString(),
                rxBytes = buckets.values.sumOf { it.rxBytes },
                txBytes = buckets.values.sumOf { it.txBytes }
            )
        }

        val appAcc = LinkedHashMap<String, LinkedHashMap<String, AppByteTotal>>()
        for ((dateStr, appsMap) in state.appDaily) {
            val d = runCatching { LocalDate.parse(dateStr) }.getOrNull() ?: continue
            if (d < minDate) continue
            for ((appKey, ifacesMap) in appsMap) {
                val target = appAcc.getOrPut(appKey) { LinkedHashMap() }
                for ((iface, total) in ifacesMap) {
                    val old = target[iface] ?: AppByteTotal(0L, 0L)
                    target[iface] = AppByteTotal(old.bytes + total.bytes, old.packets + total.packets)
                }
            }
        }

        val apps = appAcc.entries
            .mapNotNull { (appKey, ifaceMap) ->
                val totalBytes = ifaceMap.values.sumOf { it.bytes }
                val totalPackets = ifaceMap.values.sumOf { it.packets }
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
                            sharePercent = share
                        )
                    }
                AggregatedAppTraffic(
                    appKey = appKey,
                    uid = meta?.uid ?: -1,
                    label = meta?.label ?: appKey,
                    totalBytes = totalBytes,
                    totalPackets = totalPackets,
                    breakdown = breakdown
                )
            }
            .sortedWith(compareByDescending<AggregatedAppTraffic> { it.totalBytes }.thenByDescending { it.totalPackets })

        val totalAppOutbound = apps.sumOf { it.totalBytes }
        return TrafficHistorySummary(
            range = range,
            channels = channels,
            dailyTotals = dailyTotals,
            apps = apps,
            totalChannelRxBytes = totalRx,
            totalChannelTxBytes = totalTx,
            totalAppOutboundBytes = totalAppOutbound,
            lastRecordedAtMs = state.lastRecordedAtMs
        )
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
    }

    private fun inferTransportType(iface: String): String = when {
        iface.startsWith("wlan") -> "WLAN"
        iface.startsWith("rmnet") || iface.startsWith("ccmni") -> "cellular"
        iface.startsWith("tun") || iface.startsWith("wg") || iface.startsWith("ppp") || iface.startsWith("tap") -> "vpn"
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

        val lastAppObj = JSONObject()
        state.lastAppCounters.forEach { (key, v) ->
            lastAppObj.put(key, JSONObject().put("b", v.bytes).put("p", v.packets))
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
                    aObj.put(iface, JSONObject().put("b", v.bytes).put("p", v.packets))
                }
                dObj.put(appKey, aObj)
            }
            appDailyObj.put(date, dObj)
        }
        root.put("appDaily", appDailyObj)
        return root.toString()
    }

    fun decode(raw: String?): TrafficHistoryState {
        val state = TrafficHistoryState()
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
            root.optJSONObject("lastAppCounters")?.let { obj ->
                obj.keys().forEach { key ->
                    val v = obj.optJSONObject(key) ?: return@forEach
                    state.lastAppCounters[key] = AppByteTotal(
                        v.optLong("b", 0L).coerceAtLeast(0L),
                        v.optLong("p", 0L).coerceAtLeast(0L)
                    )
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
                            ifacesMap[iface] = AppByteTotal(
                                v.optLong("b", 0L).coerceAtLeast(0L),
                                v.optLong("p", 0L).coerceAtLeast(0L)
                            )
                        }
                        appsMap[appKey] = ifacesMap
                    }
                    state.appDaily[date] = appsMap
                }
            }
            state
        } catch (_: Exception) {
            TrafficHistoryState()
        }
    }
}

object TrafficHistoryStore {
    private const val FILE_NAME = "traffic_history.json"
    private val lock = Any()

    private fun storeFile(context: Context): File =
        File(context.noBackupFilesDir, FILE_NAME)

    private fun loadStateLocked(context: Context): TrafficHistoryState {
        val file = storeFile(context)
        if (!file.exists()) return TrafficHistoryState()
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull()
        return TrafficHistoryCodec.decode(raw)
    }

    private fun saveStateLocked(context: Context, state: TrafficHistoryState) {
        val file = storeFile(context)
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "$FILE_NAME.tmp")
        tmp.writeText(TrafficHistoryCodec.encode(state), Charsets.UTF_8)
        if (!tmp.renameTo(file)) {
            file.writeText(TrafficHistoryCodec.encode(state), Charsets.UTF_8)
            tmp.delete()
        }
    }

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

    fun querySummary(context: Context, range: TrafficTimeRange): TrafficHistorySummary =
        synchronized(lock) {
            TrafficHistoryCodec.querySummary(loadStateLocked(context), range)
        }
}
