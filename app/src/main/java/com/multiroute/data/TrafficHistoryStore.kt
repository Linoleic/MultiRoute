package com.multiroute.data

import android.content.Context
import com.multiroute.util.AppInterfaceTraffic
import com.multiroute.util.BidirectionalCounter
import com.multiroute.util.InterfaceByteCounters
import java.io.File
import java.time.LocalDate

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
            val currentStart = TrafficHistoryQuery.billingCycleStartDate(today, billingStartDay)
            val prevEnd = currentStart.minusDays(1L)
            val prevStart = TrafficHistoryQuery.billingCycleStartDate(prevEnd, billingStartDay)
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
            TrafficHistoryLedger.recordSnapshot(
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
            TrafficHistoryLedger.recordSnapshotBidirectional(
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
            TrafficHistoryLedger.retireCounters(state, removed)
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
            TrafficHistoryLedger.clearHistory(state, procCounters, bootCount)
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
            TrafficHistoryQuery.querySummary(
                state = loadStateLocked(context),
                range = range,
                billingCycleStartDay = billingCycleStartDay,
                customRange = customRange
            )
        }
}
