package com.multiroute.util

import kotlin.math.roundToInt
import kotlin.math.roundToLong

enum class ChannelHealthTier {
    GOOD,
    FAIR,
    POOR
}

data class ChannelHealthSample(
    val rttMs: Long?,
    val succeeded: Boolean,
    val timestampMs: Long
)

data class ChannelHealthStatus(
    val channelId: String,
    val interfaceName: String,
    val latestRttMs: Long?,
    val averageRttMs: Long?,
    val minRttMs: Long?,
    val maxRttMs: Long?,
    val successRatePercent: Int,
    val sampleCount: Int,
    val tier: ChannelHealthTier,
    val lastProbedAtMs: Long,
    val lastSucceeded: Boolean
)

object ChannelHealthPolicy {
    const val GOOD_RTT_THRESHOLD_MS = 80L
    const val FAIR_RTT_THRESHOLD_MS = 200L

    fun classifyTier(latestRttMs: Long?, lastSucceeded: Boolean): ChannelHealthTier {
        if (!lastSucceeded || latestRttMs == null) return ChannelHealthTier.POOR
        return when {
            latestRttMs < GOOD_RTT_THRESHOLD_MS -> ChannelHealthTier.GOOD
            latestRttMs <= FAIR_RTT_THRESHOLD_MS -> ChannelHealthTier.FAIR
            else -> ChannelHealthTier.POOR
        }
    }
}

/**
 * Maintains a bounded rolling window of recent RTT/reachability samples per channel.
 */
class ChannelHealthTracker(
    private val maxWindow: Int = 6
) {
    private val samplesByChannel = LinkedHashMap<String, ArrayDeque<ChannelHealthSample>>()
    private val latestByChannel = LinkedHashMap<String, ChannelHealthStatus>()

    @Synchronized
    fun recordSample(
        channelId: String,
        interfaceName: String,
        rttMs: Long?,
        succeeded: Boolean,
        nowMs: Long = System.currentTimeMillis()
    ): ChannelHealthStatus {
        val queue = samplesByChannel.getOrPut(channelId) { ArrayDeque(maxWindow) }
        if (queue.size >= maxWindow) {
            queue.removeFirst()
        }
        val safeRtt = if (succeeded) rttMs?.coerceAtLeast(1L) else null
        queue.addLast(ChannelHealthSample(rttMs = safeRtt, succeeded = succeeded, timestampMs = nowMs))

        val okRtts = queue.mapNotNull { if (it.succeeded) it.rttMs else null }
        val okCount = queue.count { it.succeeded }
        val status = ChannelHealthStatus(
            channelId = channelId,
            interfaceName = interfaceName,
            latestRttMs = safeRtt,
            averageRttMs = if (okRtts.isNotEmpty()) okRtts.average().roundToLong() else null,
            minRttMs = okRtts.minOrNull(),
            maxRttMs = okRtts.maxOrNull(),
            successRatePercent = ((okCount * 100.0) / queue.size.toDouble()).roundToInt(),
            sampleCount = queue.size,
            tier = ChannelHealthPolicy.classifyTier(safeRtt, succeeded),
            lastProbedAtMs = nowMs,
            lastSucceeded = succeeded
        )
        latestByChannel[channelId] = status
        return status
    }

    @Synchronized
    fun retainChannels(activeChannelIds: Set<String>) {
        samplesByChannel.keys.retainAll(activeChannelIds)
        latestByChannel.keys.retainAll(activeChannelIds)
    }

    @Synchronized
    fun snapshot(): Map<String, ChannelHealthStatus> = LinkedHashMap(latestByChannel)
}
