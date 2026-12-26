package com.multiroute.ui.traffic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.multiroute.R
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.TrafficDashboardSnapshot
import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.main.RollingMetricText
import com.multiroute.ui.main.getTransportIcon
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.LiveBidirectionalSnapshot
import com.multiroute.util.LiveEscapeSeverity
import com.multiroute.util.LiveProcessSnapshot
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.LiveRankStabilizer
import com.multiroute.util.NetworkUtils
import com.multiroute.util.TrafficPoint
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.VpnTargets

@Composable
internal fun OverviewSubView(
    dashboard: TrafficDashboardSnapshot,
    simQuotas: Map<String, SimTrafficQuota>,
    installedByRuleKey: Map<String, com.multiroute.model.AppItem>,
    installedByUid: Map<Int, com.multiroute.model.AppItem>,
    onOpenChannel: (String) -> Unit,
    onOpenApp: (String) -> Unit,
    onSwitchView: (TrafficSubView) -> Unit,
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    var selectedTrendIdx by remember(dashboard.overallTrend) { mutableStateOf<Int?>(null) }

    val heroCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                val selectedPoint = selectedTrendIdx?.let { dashboard.overallTrend.getOrNull(it) }
                val displayTotal = selectedPoint?.totalBytes ?: dashboard.totalPhysicalBytes
                val displayRx = selectedPoint?.rxBytes ?: dashboard.totalPhysicalRxBytes
                val displayTx = selectedPoint?.txBytes ?: dashboard.totalPhysicalTxBytes

                val selectedLabelText = if (selectedPoint != null) {
                    stringResource(R.string.traffic_selected_slot_label, selectedPoint.label)
                } else {
                    stringResource(R.string.traffic_physical_total)
                }
                val totalDisplayText = TrafficRateFormatter.formatTotalBytes(displayTotal)
                val rxTxDisplayText = "↓ ${TrafficRateFormatter.formatTotalBytes(displayRx)} · ↑ ${TrafficRateFormatter.formatTotalBytes(displayTx)}"

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AnimatedContent(
                        targetState = selectedLabelText to (selectedPoint != null),
                        transitionSpec = {
                            (fadeIn(tween(180)) + slideInVertically(tween(180)) { it / 5 })
                                .togetherWith(fadeOut(tween(130)) + slideOutVertically(tween(130)) { -it / 5 })
                                .using(null)
                        },
                        contentAlignment = Alignment.CenterStart,
                        label = "hero_eyebrow"
                    ) { (text, isSlot) ->
                        Text(
                            text = text,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = if (isSlot) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = if (isSlot) {
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { selectedTrendIdx = null }
                            } else {
                                Modifier
                            }
                        )
                    }
                    val (rxLegendColor, txLegendColor) = rememberTrafficSemanticColors()
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        ChartLegendDot(
                            color = rxLegendColor,
                            label = stringResource(R.string.traffic_download_short)
                        )
                        ChartLegendDot(
                            color = txLegendColor,
                            label = stringResource(R.string.traffic_upload_short)
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    RollingMetricText(
                        formattedText = totalDisplayText,
                        rawValue = displayTotal,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    AnimatedContent(
                        targetState = rxTxDisplayText,
                        transitionSpec = {
                            fadeIn(tween(180)).togetherWith(fadeOut(tween(130)))
                                .using(null)
                        },
                        contentAlignment = Alignment.CenterEnd,
                        label = "hero_rx_tx"
                    ) { formatted ->
                        Text(
                            text = formatted,
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(bottom = 3.dp)
                        )
                    }
                }

                if (dashboard.overallTrend.isNotEmpty()) {
                    InteractiveTrendBarChart(
                        points = dashboard.overallTrend,
                        selectedIdx = selectedTrendIdx,
                        onSelectIdx = { selectedTrendIdx = it },
                        showInlineHeaderReadout = false,
                        chartHeight = if (layoutSpec.isWide) 148.dp else 124.dp
                    )
                }
            }
        }
    }

    val channelsCard: @Composable () -> Unit = {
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
                        text = stringResource(R.string.traffic_top_channels),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.physicalChannels.size + dashboard.virtualChannels.size > layoutSpec.overviewTopChannelsLimit) {
                        Text(
                            text = stringResource(R.string.traffic_view_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSwitchView(TrafficSubView.CHANNELS) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                val topChannels = (dashboard.physicalChannels + dashboard.virtualChannels)
                    .take(layoutSpec.overviewTopChannelsLimit)
                if (topChannels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                    }
                }
            }
        }
    }

    val appsCard: @Composable () -> Unit = {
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
                        text = stringResource(R.string.traffic_top_apps),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.apps.size > layoutSpec.overviewTopAppsLimit) {
                        Text(
                            text = stringResource(R.string.traffic_view_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onSwitchView(TrafficSubView.APPS) }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                val topApps = dashboard.apps.take(layoutSpec.overviewTopAppsLimit)
                if (topApps.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_app_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topApps.forEachIndexed { idx, app ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val appItem = installedByRuleKey[app.appKey] ?: installedByUid[app.uid]
                        AppUsageRow(
                            app = app,
                            appItem = appItem,
                            onClick = { onOpenApp(app.appKey) }
                        )
                    }
                }
            }
        }
    }

    if (layoutSpec.isWide) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            val floatingInset = com.multiroute.theme.LocalFloatingBottomBarInset.current
            Column(
                modifier = Modifier
                    .weight(1.18f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp + floatingInset),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                heroCard()
                channelsCard()
            }
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .verticalScroll(rememberScrollState())
                    .padding(bottom = 20.dp + floatingInset)
            ) {
                appsCard()
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            heroCard()
            channelsCard()
            appsCard()
        }
    }
}


@Composable
internal fun LiveTrafficOverviewView(
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    physicalSpeedHistory: List<TrafficPoint>,
    processSnapshot: LiveProcessSnapshot,
    bidirectionalSnapshot: LiveBidirectionalSnapshot = LiveBidirectionalSnapshot(),
    channelLabelsByIface: Map<String, String> = emptyMap(),
    isPaused: Boolean,
    animatePulse: Boolean = !isPaused,
    onTogglePause: () -> Unit,
    installedByUid: Map<Int, AppItem>,
    onSwitchToChannels: () -> Unit,
    onSwitchToProcesses: () -> Unit,
    onOpenChannelDetail: (NetworkChannel) -> Unit = {},
    onOpenEscapeSheet: () -> Unit = {},
    onInspectProcess: (LiveProcessTrafficEntry) -> Unit,
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()

    var physRxSec = 0L
    var physTxSec = 0L
    for (ch in channels) {
        if (ch.isHotspot || ch.isVpn) continue
        val st = channelTraffic[ch.interfaceName] ?: continue
        physRxSec += st.rxBytesPerSec
        physTxSec += st.txBytesPerSec
    }
    val physCombined = physRxSec + physTxSec
    val peakCombined = physicalSpeedHistory.maxOfOrNull { it.rxBytesPerSec + it.txBytesPerSec } ?: 0L

    val orderedChannels = remember(channels) {
        channels.sortedWith(
            compareBy<NetworkChannel> { it.isVpn || it.isHotspot }
                .thenBy { it.isHotspot }
                .thenBy { it.interfaceName }
        )
    }
    val topChannels = remember(orderedChannels, layoutSpec.overviewLiveChannelsLimit) {
        orderedChannels.take(layoutSpec.overviewLiveChannelsLimit)
    }

    val sourceProcesses = remember(bidirectionalSnapshot.fusedProcesses, processSnapshot.processes) {
        bidirectionalSnapshot.fusedProcesses.ifEmpty { processSnapshot.processes }
    }
    var prevProcessOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val topProcs = remember(sourceProcesses) {
        val external = sourceProcesses.filter { it.hasExternalActivity }
        LiveRankStabilizer.stabilizeOrder(
            items = external,
            previousOrder = prevProcessOrder,
            keyOf = { it.stableKey() },
            primaryMetric = { it.combinedBytesPerSec },
            secondaryComparator = compareByDescending<LiveProcessTrafficEntry> {
                it.openTcpRxBytes + it.openTcpTxBytes
            }.thenByDescending { it.tcpCount + it.udpCount + it.listenCount }
                .thenBy { it.pid }
        )
    }
    SideEffect {
        prevProcessOrder = topProcs.map { it.stableKey() }
    }
    val topProcessesPreview = remember(topProcs, layoutSpec.overviewTopAppsLimit) {
        topProcs.take(layoutSpec.overviewTopAppsLimit)
    }

    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val statusDotColor by animateColorAsState(
        targetValue = if (isPaused) MaterialTheme.colorScheme.outline else Color(0xFF22C55E),
        animationSpec = tween(220),
        label = "live_status_dot"
    )

    val escapeBanner: @Composable () -> Unit = {
        val escapingApps = bidirectionalSnapshot.escapingApps
        AnimatedVisibility(
            visible = escapingApps.isNotEmpty(),
            enter = expandVertically(spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) + fadeIn(tween(180)),
            exit = shrinkVertically(spring(dampingRatio = 0.9f, stiffness = Spring.StiffnessMedium)) + fadeOut(tween(140))
        ) {
            val activeCount = escapingApps.count { it.escapeSeverity == LiveEscapeSeverity.ACTIVE_ESCAPE }
            val hasActive = activeCount > 0
            val bannerBg = if (hasActive) {
                MaterialTheme.colorScheme.errorContainer
            } else {
                MaterialTheme.colorScheme.tertiaryContainer
            }
            val bannerFg = if (hasActive) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onTertiaryContainer
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .clickable(onClick = onOpenEscapeSheet),
                shape = RoundedCornerShape(12.dp),
                color = bannerBg
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_warning),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = bannerFg
                    )
                    Text(
                        text = if (hasActive) {
                            stringResource(R.string.traffic_live_escape_banner_active, activeCount)
                        } else {
                            stringResource(R.string.traffic_live_escape_banner_mixed, escapingApps.size)
                        },
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = bannerFg,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = stringResource(R.string.traffic_live_escape_view_action),
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.Bold),
                        color = bannerFg
                    )
                }
            }
        }
    }

    val liveHeroCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = cardColor)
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LivePulseStatusDot(
                            isPaused = isPaused,
                            animatePulse = animatePulse,
                            color = statusDotColor
                        )
                        Text(
                            text = stringResource(
                                if (isPaused) R.string.traffic_live_paused
                                else R.string.traffic_live_physical_rate
                            ),
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        ChartLegendDot(color = rxColor, label = stringResource(R.string.traffic_download_short))
                        ChartLegendDot(color = txColor, label = stringResource(R.string.traffic_upload_short))
                        LivePauseIconButton(isPaused = isPaused, onClick = onTogglePause, size = 28.dp)
                    }
                }

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 44.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom
                ) {
                    RollingMetricText(
                        formattedText = TrafficRateFormatter.formatSpeed(physCombined),
                        rawValue = physCombined,
                        style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(bottom = 4.dp)
                    ) {
                        RollingMetricText(
                            formattedText = TrafficRateFormatter.formatSpeed(physRxSec),
                            rawValue = physRxSec,
                            prefix = "↓ ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = " · ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            softWrap = false
                        )
                        RollingMetricText(
                            formattedText = TrafficRateFormatter.formatSpeed(physTxSec),
                            rawValue = physTxSec,
                            prefix = "↑ ",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }

                LiveSpeedAreaChart(
                    history = physicalSpeedHistory,
                    rxColor = rxColor,
                    txColor = txColor,
                    height = if (layoutSpec.isWide) 148.dp else 128.dp,
                    isPaused = isPaused,
                    animatePulse = animatePulse,
                    topLeftLabel = if (peakCombined > 0L) {
                        stringResource(
                            R.string.traffic_live_peak_inline,
                            TrafficRateFormatter.formatSpeed(peakCombined)
                        )
                    } else {
                        null
                    }
                )
            }
        }
    }

    val liveChannelsCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = cardColor)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_active_channels),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (channels.size > layoutSpec.overviewLiveChannelsLimit) {
                        Text(
                            text = stringResource(R.string.traffic_view_all),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onSwitchToChannels)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
                if (topChannels.isEmpty()) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        val label = remember(ch.id, ch.interfaceName) {
                            if (VpnTargets.isVpn(ch.id)) NetworkUtils.savedTargetLabel(context, ch.id)
                            else NetworkUtils.channelLabel(context, ch)
                        }
                        val st = channelTraffic[ch.interfaceName]
                        val chApps = bidirectionalSnapshot.byInterface[ch.interfaceName].orEmpty()
                        val hasChannelEscape = chApps.any { it.isEscapingHere }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { onOpenChannelDetail(ch) }
                                .padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                painter = painterResource(getTransportIcon(if (ch.isHotspot) "hotspot" else ch.transportType)),
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = label,
                                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (hasChannelEscape) {
                                Surface(
                                    shape = RoundedCornerShape(4.dp),
                                    color = MaterialTheme.colorScheme.errorContainer
                                ) {
                                    Text(
                                        text = stringResource(R.string.traffic_live_escape_active_badge),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer,
                                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp),
                                        maxLines = 1
                                    )
                                }
                            }
                            LiveDualSpeedColumn(stats = st, rxColor = rxColor, txColor = txColor)
                        }
                    }
                }
            }
        }
    }

    val liveProcessesCard: @Composable () -> Unit = {
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            colors = CardDefaults.cardColors(containerColor = cardColor)
        ) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_top_processes),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = stringResource(R.string.traffic_view_all),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onSwitchToProcesses)
                            .padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
                val procEmptyMsg = when {
                    !processSnapshot.hasRootAccess -> R.string.traffic_live_need_root
                    !processSnapshot.socketProbeAvailable -> R.string.traffic_live_no_ss
                    topProcessesPreview.isEmpty() -> R.string.traffic_live_no_processes
                    else -> null
                }
                if (procEmptyMsg != null) {
                    Text(
                        text = stringResource(procEmptyMsg),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline
                    )
                } else {
                    topProcessesPreview.forEachIndexed { idx, proc ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        LiveProcessRow(
                            proc = proc,
                            appItem = installedByUid[proc.uid],
                            rxColor = rxColor,
                            txColor = txColor,
                            egressState = bidirectionalSnapshot.byUid[proc.uid],
                            channelLabelsByIface = channelLabelsByIface,
                            onClick = { onInspectProcess(proc) }
                        )
                    }
                }
            }
        }
    }

    if (layoutSpec.isWide) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            escapeBanner()
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val floatingInset = com.multiroute.theme.LocalFloatingBottomBarInset.current
                Column(
                    modifier = Modifier
                        .weight(1.18f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 20.dp + floatingInset),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    liveHeroCard()
                    liveChannelsCard()
                }
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState())
                        .padding(bottom = 20.dp + floatingInset)
                ) {
                    liveProcessesCard()
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            escapeBanner()
            liveHeroCard()
            liveChannelsCard()
            liveProcessesCard()
        }
    }
}

@Composable
private fun LivePulseStatusDot(
    isPaused: Boolean,
    animatePulse: Boolean,
    color: Color
) {
    val alphaState = if (animatePulse && !isPaused) {
        val inf = rememberInfiniteTransition(label = "live_status_pulse")
        inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.10f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_status_alpha"
        )
    } else {
        null
    }
    Box(
        modifier = Modifier.size(12.dp),
        contentAlignment = Alignment.Center
    ) {
        if (!isPaused) {
            Box(
                modifier = Modifier
                    .size(12.dp)
                    .graphicsLayer { alpha = alphaState?.value ?: 0.25f }
                    .background(color = color, shape = CircleShape)
            )
        }
        Box(
            modifier = Modifier
                .size(7.dp)
                .background(color = color, shape = CircleShape)
        )
    }
}

