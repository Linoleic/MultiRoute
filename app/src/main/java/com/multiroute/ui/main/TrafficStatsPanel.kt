package com.multiroute.ui.main

import com.multiroute.ui.common.AutoSizeDialogTitle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.cellular.CellularTargets
import com.multiroute.data.DailyChannelTraffic
import com.multiroute.data.TrafficTimeRange
import com.multiroute.util.AppEgressVerificationState
import com.multiroute.util.AppTrafficStatsParser
import com.multiroute.util.NetworkUtils
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.VpnTargets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun TrafficStatsPanel(
    uiState: MainUiState,
    viewModel: MainScreenViewModel
) {
    val context = LocalContext.current
    val range by viewModel.trafficTimeRange.collectAsState()
    val summary by viewModel.trafficHistorySummary.collectAsState()
    val isRefreshing by viewModel.isRefreshingTrafficHistory.collectAsState()
    val liveAppStats by viewModel.appTrafficStats.collectAsState()
    var showClearConfirm by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        viewModel.refreshTrafficHistory(captureNow = true)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Time-range chips + actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val options = listOf(
                TrafficTimeRange.TODAY to R.string.traffic_range_today,
                TrafficTimeRange.DAYS_7 to R.string.traffic_range_7d,
                TrafficTimeRange.DAYS_30 to R.string.traffic_range_30d,
                TrafficTimeRange.ALL to R.string.traffic_range_all
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                options.forEach { (itemRange, labelRes) ->
                    FilterChip(
                        selected = range == itemRange,
                        onClick = { viewModel.setTrafficTimeRange(itemRange) },
                        label = {
                            Text(
                                text = stringResource(labelRes),
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    )
                }
            }
            IconButton(
                onClick = { viewModel.refreshTrafficHistory(captureNow = true) },
                enabled = !isRefreshing
            ) {
                if (isRefreshing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_refresh),
                        contentDescription = stringResource(R.string.app_traffic_refresh_cd)
                    )
                }
            }
            IconButton(onClick = { showClearConfirm = true }) {
                Icon(
                    painter = painterResource(R.drawable.ic_symbol_delete),
                    contentDescription = stringResource(R.string.traffic_history_clear_action)
                )
            }
        }

        // Overview totals card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_overview_title),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (summary.lastRecordedAtMs > 0L) {
                        val timeText = remember(summary.lastRecordedAtMs) {
                            SimpleDateFormat("MM-dd HH:mm:ss", Locale.getDefault())
                                .format(Date(summary.lastRecordedAtMs))
                        }
                        Text(
                            text = stringResource(R.string.traffic_last_updated, timeText),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_download_short),
                        value = TrafficRateFormatter.formatTotalBytes(summary.totalChannelRxBytes),
                        accent = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.weight(1f)
                    )
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_upload_short),
                        value = TrafficRateFormatter.formatTotalBytes(summary.totalChannelTxBytes),
                        accent = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.weight(1f)
                    )
                    TrafficStatMetricBox(
                        label = stringResource(R.string.traffic_app_routed_outbound),
                        value = TrafficRateFormatter.formatTotalBytes(summary.totalAppOutboundBytes),
                        accent = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        // 7-day stacked bar chart
        if (summary.dailyTotals.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    val peakBytes = summary.dailyTotals.maxOfOrNull { it.totalBytes } ?: 0L
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.traffic_7d_chart_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(
                                R.string.traffic_peak_badge,
                                TrafficRateFormatter.formatTotalBytes(peakBytes)
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    DailyTrafficBarChart(dailyTotals = summary.dailyTotals)
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChartLegendDot(
                            color = MaterialTheme.colorScheme.primary,
                            label = stringResource(R.string.traffic_download_short)
                        )
                        ChartLegendDot(
                            color = MaterialTheme.colorScheme.tertiary,
                            label = stringResource(R.string.traffic_upload_short)
                        )
                    }
                }
            }
        }

        // Network channels traffic breakdown
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.traffic_channels_section),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (summary.channels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    summary.channels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val liveLabel = uiState.channels
                            .firstOrNull {
                                it.id == ch.key ||
                                    (!VpnTargets.isVpn(ch.key) && !CellularTargets.isSim(ch.key) && it.interfaceName == ch.interfaceName)
                            }
                            ?.let { NetworkUtils.channelLabel(context, it) }
                            ?: if (VpnTargets.isVpn(ch.key)) NetworkUtils.savedTargetLabel(context, ch.key) else ch.label
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    painter = painterResource(getTransportIcon(ch.transportType)),
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(
                                    text = liveLabel,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    modifier = Modifier.weight(1f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${TrafficRateFormatter.formatTotalBytes(ch.totalBytes)} (${ch.sharePercent}%)",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            LinearProgressIndicator(
                                progress = { (ch.sharePercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp)),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                            )
                            Text(
                                text = "↓ ${TrafficRateFormatter.formatTotalBytes(ch.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(ch.txBytes)}",
                                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
            }
        }

        // App split traffic & live verification
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = stringResource(R.string.traffic_apps_section),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.primary
                )
                val installedByRuleKey = remember(uiState.routing.baseApps) {
                    uiState.routing.baseApps.associateBy { it.ruleKey }
                }
                val installedByUid = remember(uiState.routing.baseApps) {
                    uiState.routing.baseApps.associateBy { it.uid }
                }
                if (summary.apps.isEmpty() && liveAppStats.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_app_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    val displayedApps = remember(summary.apps, liveAppStats, installedByUid) {
                        val list = summary.apps.toMutableList()
                        val existingUids = list.map { it.uid }.toSet()
                        liveAppStats.values
                            .filter { it.uid !in existingUids }
                            .forEach { live ->
                                val appItem = installedByUid[live.uid]
                                list.add(
                                    com.multiroute.data.AggregatedAppTraffic(
                                        appKey = appItem?.ruleKey ?: "uid:${live.uid}",
                                        uid = live.uid,
                                        label = appItem?.appName ?: "UID ${live.uid}",
                                        totalBytes = live.totalBytes,
                                        totalPackets = live.totalPackets,
                                        breakdown = live.breakdown
                                    )
                                )
                            }
                        list
                    }

                    displayedApps.forEachIndexed { idx, appTraffic ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val appItem = installedByRuleKey[appTraffic.appKey] ?: installedByUid[appTraffic.uid]
                        val live = liveAppStats[appTraffic.uid]
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .then(
                                    if (appItem != null) Modifier.clickable { viewModel.openAppSheet(appItem) }
                                    else Modifier
                                )
                                .padding(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (appItem != null) {
                                    AppIcon(drawable = appItem.icon, size = 28.dp)
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = appItem?.appName ?: appTraffic.label,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.app_traffic_outbound_summary,
                                            TrafficRateFormatter.formatTotalBytes(appTraffic.totalBytes),
                                            appTraffic.totalPackets
                                        ),
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.outline
                                    )
                                }
                                if (live != null) {
                                    VerificationStatusPill(state = live.verification)
                                }
                            }
                            appTraffic.breakdown.forEach { item ->
                                val matchedChannel = uiState.channels.firstOrNull {
                                    it.id == item.interfaceName ||
                                        (!VpnTargets.isVpn(item.interfaceName) && it.interfaceName == item.interfaceName)
                                }
                                val ifaceLabel = if (item.interfaceName == AppTrafficStatsParser.OTHER_INTERFACE_KEY) {
                                    stringResource(R.string.app_traffic_other_iface)
                                } else {
                                    matchedChannel?.let { NetworkUtils.channelLabel(context, it) }
                                        ?: NetworkUtils.savedTargetLabel(context, item.interfaceName)
                                }
                                val isExpected = live?.expectedInterface == null ||
                                    item.interfaceName == live.expectedInterface ||
                                    matchedChannel?.interfaceName == live.expectedInterface
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = ifaceLabel,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isExpected) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                                    )
                                    Text(
                                        text = "${TrafficRateFormatter.formatTotalBytes(item.bytes)} (${item.sharePercent}%)",
                                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.traffic_stats_scope_note),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
        }

        // Persistent background snapshot toggle
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { viewModel.toggleTrafficBackgroundSnapshot() }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = stringResource(R.string.traffic_bg_snapshot_title),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Text(
                        text = stringResource(R.string.traffic_bg_snapshot_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = uiState.isTrafficBackgroundSnapshotEnabled,
                    onCheckedChange = { viewModel.toggleTrafficBackgroundSnapshot() }
                )
            }
        }
    }

    if (showClearConfirm) {
        AlertDialog(
            onDismissRequest = { showClearConfirm = false },
            title = { AutoSizeDialogTitle(stringResource(R.string.traffic_history_clear_title)) },
            text = { Text(stringResource(R.string.traffic_history_clear_msg)) },
            confirmButton = {
                TextButton(onClick = {
                    showClearConfirm = false
                    viewModel.clearTrafficHistory()
                }) {
                    Text(stringResource(R.string.traffic_history_clear_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearConfirm = false }) {
                    Text(stringResource(R.string.ui_cancel))
                }
            }
        )
    }
}

@Composable
private fun TrafficStatMetricBox(
    label: String,
    value: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.copy(
                    fontWeight = FontWeight.Bold,
                    fontFeatureSettings = "tnum"
                ),
                color = accent,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun DailyTrafficBarChart(
    dailyTotals: List<DailyChannelTraffic>
) {
    val rxColor = MaterialTheme.colorScheme.primary
    val txColor = MaterialTheme.colorScheme.tertiary
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val maxTotal = dailyTotals.maxOfOrNull { it.totalBytes }?.coerceAtLeast(1L) ?: 1L

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(92.dp)
        ) {
            val count = dailyTotals.size.coerceAtLeast(1)
            val slotWidth = size.width / count.toFloat()
            val barWidth = (slotWidth * 0.46f).coerceAtMost(24.dp.toPx())
            val corner = CornerRadius(4.dp.toPx(), 4.dp.toPx())

            dailyTotals.forEachIndexed { idx, day ->
                val left = idx * slotWidth + (slotWidth - barWidth) / 2f
                drawRoundRect(
                    color = trackColor,
                    topLeft = Offset(left, 0f),
                    size = Size(barWidth, size.height),
                    cornerRadius = corner
                )
                if (day.totalBytes > 0L) {
                    val totalRatio = (day.totalBytes.toFloat() / maxTotal.toFloat()).coerceIn(0.04f, 1f)
                    val totalHeight = size.height * totalRatio
                    val rxRatio = day.rxBytes.toFloat() / day.totalBytes.toFloat()
                    val rxHeight = totalHeight * rxRatio
                    val txHeight = (totalHeight - rxHeight).coerceAtLeast(0f)
                    if (txHeight > 0f) {
                        drawRoundRect(
                            color = txColor,
                            topLeft = Offset(left, size.height - totalHeight),
                            size = Size(barWidth, txHeight),
                            cornerRadius = corner
                        )
                    }
                    if (rxHeight > 0f) {
                        drawRoundRect(
                            color = rxColor,
                            topLeft = Offset(left, size.height - rxHeight),
                            size = Size(barWidth, rxHeight),
                            cornerRadius = corner
                        )
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            dailyTotals.forEach { day ->
                val shortDate = if (day.date.length >= 10) day.date.substring(5) else day.date
                Text(
                    text = shortDate,
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Clip
                )
            }
        }
    }
}

@Composable
private fun ChartLegendDot(color: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Box(modifier = Modifier.size(8.dp).background(color, CircleShape))
        Text(text = label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun VerificationStatusPill(state: AppEgressVerificationState) {
    val (textRes, dotColor, bgColor) = when (state) {
        AppEgressVerificationState.VERIFIED -> Triple(
            R.string.app_traffic_status_verified,
            Color(0xFF2E7D32),
            Color(0xFF2E7D32).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MIXED -> Triple(
            R.string.app_traffic_status_mixed,
            Color(0xFFB26A00),
            Color(0xFFB26A00).copy(alpha = 0.14f)
        )
        AppEgressVerificationState.MISMATCH -> Triple(
            R.string.app_traffic_status_mismatch,
            MaterialTheme.colorScheme.error,
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
        )
        AppEgressVerificationState.NO_TRAFFIC -> Triple(
            R.string.app_traffic_status_no_traffic,
            MaterialTheme.colorScheme.outline,
            MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
    Surface(shape = RoundedCornerShape(6.dp), color = bgColor) {
        Row(
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Box(modifier = Modifier.size(7.dp).background(dotColor, CircleShape))
            Text(
                text = stringResource(textRes),
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = dotColor
            )
        }
    }
}
