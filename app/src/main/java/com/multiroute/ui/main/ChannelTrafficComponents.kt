package com.multiroute.ui.main

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.multiroute.R
import com.multiroute.util.ChannelHealthStatus
import com.multiroute.util.ChannelHealthTier
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.TrafficRateFormatter
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlin.math.roundToLong

@Composable
internal fun rememberAnimatedSpeedBytes(
    targetBytesPerSec: Long,
    label: String = "live_speed_bytes"
): Long {
    val animated by animateFloatAsState(
        targetValue = targetBytesPerSec.coerceAtLeast(0L).toFloat(),
        animationSpec = tween(durationMillis = 360, easing = FastOutSlowInEasing),
        label = label
    )
    return animated.roundToLong().coerceAtLeast(0L)
}

/**
 * Starts live interface traffic sampling while the Channels tab is visible and STARTED.
 */
@Composable
internal fun ObserveChannelTraffic(viewModel: MainScreenViewModel) {
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, viewModel) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.observeChannelTraffic()
        }
    }
}

/**
 * Runs periodic 0-byte HTTP 204 RTT health probes ONLY while the user has explicitly opted in
 * and the Channels tab is visible in the foreground. Zero outbound traffic when disabled.
 */
@Composable
internal fun ObserveChannelHealth(viewModel: MainScreenViewModel, enabled: Boolean) {
    if (!enabled) return
    val lifecycle = LocalLifecycleOwner.current
    LaunchedEffect(lifecycle, viewModel, enabled) {
        lifecycle.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            viewModel.observeChannelHealth()
        }
    }
}

@Composable
internal fun ChannelHealthBadge(
    status: ChannelHealthStatus,
    modifier: Modifier = Modifier
) {
    val dotColor = when (status.tier) {
        ChannelHealthTier.GOOD -> Color(0xFF2E7D32)
        ChannelHealthTier.FAIR -> Color(0xFFB26A00)
        ChannelHealthTier.POOR -> MaterialTheme.colorScheme.error
    }
    val containerColor = when (status.tier) {
        ChannelHealthTier.GOOD -> Color(0xFF2E7D32).copy(alpha = 0.14f)
        ChannelHealthTier.FAIR -> Color(0xFFB26A00).copy(alpha = 0.14f)
        ChannelHealthTier.POOR -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
    }
    val label = if (status.lastSucceeded && status.latestRttMs != null) {
        stringResource(R.string.channel_health_rtt_ms, status.latestRttMs)
    } else {
        stringResource(R.string.channel_health_no_internet)
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(6.dp),
        color = containerColor
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(7.dp)
                    .background(dotColor, CircleShape)
            )
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = dotColor,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

@Composable
internal fun ChannelHealthInlineSummary(
    status: ChannelHealthStatus,
    modifier: Modifier = Modifier
) {
    val tierText = when (status.tier) {
        ChannelHealthTier.GOOD -> stringResource(R.string.channel_health_tier_good)
        ChannelHealthTier.FAIR -> stringResource(R.string.channel_health_tier_fair)
        ChannelHealthTier.POOR -> stringResource(R.string.channel_health_tier_poor)
    }
    val avgText = status.averageRttMs?.let { stringResource(R.string.channel_health_rtt_ms, it) } ?: "--"
    val rangeText = if (status.minRttMs != null && status.maxRttMs != null) {
        "${status.minRttMs}–${status.maxRttMs} ms"
    } else {
        "--"
    }
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = stringResource(R.string.channel_health_section),
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            ChannelHealthBadge(status = status)
        }
        Text(
            text = stringResource(
                R.string.channel_health_stats_line,
                tierText,
                avgText,
                rangeText,
                status.successRatePercent,
                status.sampleCount
            ),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun rememberChannelTrafficStats(
    interfaceName: String,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>
): ChannelTrafficStats? {
    val stats by remember(interfaceName, trafficFlow) {
        trafficFlow.map { it[interfaceName] }.distinctUntilChanged()
    }.collectAsState(initial = trafficFlow.value[interfaceName])
    return stats
}

/**
 * Inline live download/upload speed badges used inside compact dual-pane channel cards.
 */
@Composable
fun ChannelTrafficRateRow(
    interfaceName: String,
    trafficFlow: StateFlow<Map<String, ChannelTrafficStats>>,
    modifier: Modifier = Modifier,
    dense: Boolean = false
) {
    val currentStats = rememberChannelTrafficStats(interfaceName, trafficFlow)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val rxColor = if (isDark) Color(0xFF60A5FA) else Color(0xFF2563EB)
    val txColor = if (isDark) Color(0xFFFB923C) else Color(0xFFEA580C)
    val hasSample = currentStats != null && currentStats.hasSpeedSample
    val animatedRx = rememberAnimatedSpeedBytes(
        targetBytesPerSec = if (hasSample) currentStats.rxBytesPerSec else 0L,
        label = "channel_row_rx"
    )
    val animatedTx = rememberAnimatedSpeedBytes(
        targetBytesPerSec = if (hasSample) currentStats.txBytesPerSec else 0L,
        label = "channel_row_tx"
    )
    val rxSpeedText = if (hasSample) TrafficRateFormatter.formatSpeed(animatedRx) else "--"
    val txSpeedText = if (hasSample) TrafficRateFormatter.formatSpeed(animatedTx) else "--"
    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.spacedBy(if (dense) 8.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompactRateBadge(
            isDownload = true,
            speedText = rxSpeedText,
            tint = rxColor,
            dense = dense
        )
        CompactRateBadge(
            isDownload = false,
            speedText = txSpeedText,
            tint = txColor,
            dense = dense
        )
    }
}

@Composable
private fun CompactRateBadge(
    isDownload: Boolean,
    speedText: String,
    tint: Color,
    dense: Boolean
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 3.dp)
    ) {
        Icon(
            painter = painterResource(
                if (isDownload) R.drawable.ic_symbol_arrow_downward
                else R.drawable.ic_symbol_arrow_upward
            ),
            contentDescription = stringResource(
                if (isDownload) R.string.traffic_download_short else R.string.traffic_upload_short
            ),
            tint = tint,
            modifier = Modifier.size(if (dense) 12.dp else 13.dp)
        )
        Text(
            text = speedText,
            style = (if (dense) MaterialTheme.typography.labelSmall else MaterialTheme.typography.labelMedium).copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum"
            ),
            color = tint,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}
