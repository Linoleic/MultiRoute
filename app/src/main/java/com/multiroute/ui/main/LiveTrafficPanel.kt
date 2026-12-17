package com.multiroute.ui.main

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.model.AppItem
import com.multiroute.model.NetworkChannel
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.ChannelTrafficTracker
import com.multiroute.util.LiveProcessSnapshot
import com.multiroute.util.LiveProcessTrafficEntry
import com.multiroute.util.LiveRankStabilizer
import com.multiroute.util.LiveSocketConnection
import com.multiroute.util.NetworkUtils
import com.multiroute.util.SystemUidCatalog
import com.multiroute.util.TrafficPoint
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.VpnTargets
import java.util.Locale

private enum class LiveProcessFilterMode {
    EXTERNAL_ONLY,
    ALL_WITH_LISTEN,
    ACTIVE_RATE_ONLY
}

private enum class LiveProcessSortMode {
    ACTIVE,
    TOTAL_SPEED,
    RX_SPEED,
    TX_SPEED,
    OPEN_BYTES,
    CONNECTIONS
}

private fun LiveProcessTrafficEntry.stableKey(): String =
    if (pid > 0) "$pid:$uid" else "$pid:$uid:$processName"

private fun formatLiveProcessSubtitle(proc: LiveProcessTrafficEntry, appItem: AppItem?): String {
    val pkg = appItem?.packageName
    val procDisplay = when {
        pkg != null && proc.processName == pkg -> null
        pkg != null && proc.processName.startsWith("$pkg:") -> proc.processName.removePrefix(pkg)
        else -> proc.processName
    }
    return buildList {
        if (procDisplay != null) add(procDisplay)
        add("PID ${proc.pid}")
        if (proc.tcpCount > 0) add("TCP ${proc.tcpCount}")
        if (proc.udpCount > 0) add("UDP ${proc.udpCount}")
        if (proc.listenCount > 0) add("LISTEN ${proc.listenCount}")
    }.joinToString(" · ")
}

@Composable
private fun AnimatedSpeedText(
    speedBytesPerSec: Long,
    prefix: String,
    color: Color,
    label: String
) {
    AnimatedContent(
        targetState = speedBytesPerSec,
        contentKey = { TrafficRateFormatter.formatSpeed(it) },
        transitionSpec = {
            val increasing = targetState >= initialState
            val enter = fadeIn(tween(160)) + slideInVertically(tween(160)) {
                if (increasing) it / 3 else -it / 3
            }
            val exit = fadeOut(tween(120)) + slideOutVertically(tween(120)) {
                if (increasing) -it / 3 else it / 3
            }
            enter.togetherWith(exit).using(SizeTransform(clip = false))
        },
        label = label
    ) { speed ->
        Text(
            text = "$prefix${TrafficRateFormatter.formatSpeed(speed)}",
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                fontFeatureSettings = "tnum"
            ),
            color = color,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun LiveDualSpeedColumn(
    stats: ChannelTrafficStats?,
    rxColor: Color,
    txColor: Color,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.heightIn(min = 34.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        if (stats != null && stats.hasSpeedSample) {
            Column(horizontalAlignment = Alignment.End) {
                AnimatedSpeedText(
                    speedBytesPerSec = stats.rxBytesPerSec,
                    prefix = "↓ ",
                    color = rxColor,
                    label = "channel_rx_speed"
                )
                AnimatedSpeedText(
                    speedBytesPerSec = stats.txBytesPerSec,
                    prefix = "↑ ",
                    color = txColor,
                    label = "channel_tx_speed"
                )
            }
        } else {
            Text(
                text = "--",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                softWrap = false
            )
        }
    }
}

private fun groupedCardShape(isFirst: Boolean, isLast: Boolean): RoundedCornerShape {
    val r = 16.dp
    return RoundedCornerShape(
        topStart = if (isFirst) r else 0.dp,
        topEnd = if (isFirst) r else 0.dp,
        bottomStart = if (isLast) r else 0.dp,
        bottomEnd = if (isLast) r else 0.dp
    )
}

@Composable
internal fun LiveTrafficOverviewView(
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    physicalSpeedHistory: List<TrafficPoint>,
    processSnapshot: LiveProcessSnapshot,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    installedByUid: Map<Int, AppItem>,
    onSwitchToChannels: () -> Unit,
    onSwitchToProcesses: () -> Unit,
    onInspectProcess: (LiveProcessTrafficEntry) -> Unit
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

    val listState = rememberLazyListState()
    var prevChannelOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val sortedChannels = remember(channels, channelTraffic) {
        LiveRankStabilizer.stabilizeOrder(
            items = channels,
            previousOrder = prevChannelOrder,
            keyOf = { it.interfaceName },
            primaryMetric = { ch ->
                val st = channelTraffic[ch.interfaceName]
                (st?.rxBytesPerSec ?: 0L) + (st?.txBytesPerSec ?: 0L)
            },
            secondaryComparator = compareBy<NetworkChannel> { it.isVpn || it.isHotspot }
                .thenBy { it.interfaceName }
        )
    }
    SideEffect {
        prevChannelOrder = sortedChannels.map { it.interfaceName }
    }
    val topChannels = remember(sortedChannels) { sortedChannels.take(4) }

    var prevProcessOrder by remember { mutableStateOf<List<String>>(emptyList()) }
    val topProcs = remember(processSnapshot.processes) {
        val external = processSnapshot.processes.filter { it.hasExternalActivity }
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
    val topProcessesPreview = remember(topProcs) { topProcs.take(5) }

    val cardColor = MaterialTheme.colorScheme.surfaceContainerLow
    val statusDotColor by animateColorAsState(
        targetValue = if (isPaused) MaterialTheme.colorScheme.outline else Color(0xFF22C55E),
        animationSpec = tween(220),
        label = "live_status_dot"
    )
    val pulseAlpha = if (!isPaused) {
        val inf = rememberInfiniteTransition(label = "live_status_pulse")
        val a by inf.animateFloat(
            initialValue = 0.45f,
            targetValue = 0.10f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_status_alpha"
        )
        a
    } else {
        0f
    }

    LazyColumn(
        state = listState,
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 20.dp)
    ) {
        item(key = "__overview_top_anchor__") {
            Spacer(Modifier.height(0.dp))
        }

        // 1. Live Hero Card (60s rolling area chart)
        item(key = "hero_card") {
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
                            Box(
                                modifier = Modifier.size(12.dp),
                                contentAlignment = Alignment.Center
                            ) {
                                if (!isPaused) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .background(
                                                color = statusDotColor.copy(alpha = pulseAlpha),
                                                shape = CircleShape
                                            )
                                    )
                                }
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .background(color = statusDotColor, shape = CircleShape)
                                )
                            }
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
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        AnimatedContent(
                            targetState = physCombined,
                            contentKey = { TrafficRateFormatter.formatSpeed(it) },
                            modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp),
                            transitionSpec = {
                                val increasing = targetState >= initialState
                                val enter = fadeIn(tween(160)) + slideInVertically(tween(160)) {
                                    if (increasing) it / 4 else -it / 4
                                }
                                val exit = fadeOut(tween(130)) + slideOutVertically(tween(130)) {
                                    if (increasing) -it / 4 else it / 4
                                }
                                enter.togetherWith(exit).using(SizeTransform(clip = false))
                            },
                            label = "live_hero_total"
                        ) { speed ->
                            Text(
                                text = TrafficRateFormatter.formatSpeed(speed),
                                style = MaterialTheme.typography.headlineMedium.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontFeatureSettings = "tnum"
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            AnimatedContent(
                                targetState = physRxSec to physTxSec,
                                contentKey = { (rx, tx) ->
                                    TrafficRateFormatter.formatSpeed(rx) to TrafficRateFormatter.formatSpeed(tx)
                                },
                                transitionSpec = {
                                    fadeIn(tween(160)).togetherWith(fadeOut(tween(130)))
                                        .using(SizeTransform(clip = false))
                                },
                                label = "live_hero_rx_tx"
                            ) { (rx, tx) ->
                                Text(
                                    text = "↓ ${TrafficRateFormatter.formatSpeed(rx)} · ↑ ${TrafficRateFormatter.formatSpeed(tx)}",
                                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                            if (peakCombined > 0L) {
                                Text(
                                    text = stringResource(
                                        R.string.traffic_live_peak_inline,
                                        TrafficRateFormatter.formatSpeed(peakCombined)
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    LiveSpeedAreaChart(
                        history = physicalSpeedHistory,
                        rxColor = rxColor,
                        txColor = txColor,
                        height = 128.dp,
                        isPaused = isPaused
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }

        // 2. Live active channels preview (seamless grouped card items with animateItem)
        item(key = "ch_header") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = groupedCardShape(isFirst = true, isLast = false),
                color = cardColor
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_active_channels),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (channels.size > 3) {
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
            }
        }
        if (topChannels.isEmpty()) {
            item(key = "ch_empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = groupedCardShape(isFirst = false, isLast = true),
                    color = cardColor
                ) {
                    Text(
                        text = stringResource(R.string.traffic_no_channel_data),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    )
                }
            }
        } else {
            itemsIndexed(
                items = topChannels,
                key = { _, ch -> "ch_${ch.interfaceName}" }
            ) { idx, ch ->
                val isLast = idx == topChannels.lastIndex
                val label = remember(ch.id, ch.interfaceName) {
                    if (VpnTargets.isVpn(ch.id)) NetworkUtils.savedTargetLabel(context, ch.id)
                    else NetworkUtils.channelLabel(context, ch)
                }
                val st = channelTraffic[ch.interfaceName]
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = tween(180),
                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            fadeOutSpec = tween(150)
                        ),
                    shape = groupedCardShape(isFirst = false, isLast = isLast),
                    color = cardColor
                ) {
                    Column(
                        modifier = Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = if (isLast) 12.dp else 0.dp
                        )
                    ) {
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable(onClick = onSwitchToChannels)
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
                            LiveDualSpeedColumn(stats = st, rxColor = rxColor, txColor = txColor)
                        }
                    }
                }
            }
        }

        item(key = "gap_channels_procs") {
            Spacer(Modifier.height(12.dp))
        }

        // 3. Top active processes preview (seamless grouped card items with animateItem)
        item(key = "proc_header") {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = groupedCardShape(isFirst = true, isLast = false),
                color = cardColor
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 10.dp),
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
            }
        }

        val procEmptyMsg = when {
            !processSnapshot.hasRootAccess -> R.string.traffic_live_need_root
            !processSnapshot.socketProbeAvailable -> R.string.traffic_live_no_ss
            topProcessesPreview.isEmpty() -> R.string.traffic_live_no_processes
            else -> null
        }
        if (procEmptyMsg != null) {
            item(key = "proc_empty") {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = groupedCardShape(isFirst = false, isLast = true),
                    color = cardColor
                ) {
                    Text(
                        text = stringResource(procEmptyMsg),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)
                    )
                }
            }
        } else {
            itemsIndexed(
                items = topProcessesPreview,
                key = { _, proc -> "proc_${proc.stableKey()}" }
            ) { idx, proc ->
                val isLast = idx == topProcessesPreview.lastIndex
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .animateItem(
                            fadeInSpec = tween(180),
                            placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                            fadeOutSpec = tween(150)
                        ),
                    shape = groupedCardShape(isFirst = false, isLast = isLast),
                    color = cardColor
                ) {
                    Column(
                        modifier = Modifier.padding(
                            start = 16.dp,
                            end = 16.dp,
                            bottom = if (isLast) 12.dp else 0.dp
                        )
                    ) {
                        if (idx > 0) {
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                        }
                        LiveProcessRow(
                            proc = proc,
                            appItem = installedByUid[proc.uid],
                            rxColor = rxColor,
                            txColor = txColor,
                            onClick = { onInspectProcess(proc) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveTrafficChannelsView(
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    isPaused: Boolean = false
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val physical = remember(channels) { channels.filter { !it.isVpn && !it.isHotspot } }
    val virtual = remember(channels) { channels.filter { it.isVpn || it.isHotspot } }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        LiveChannelsSectionCard(
            title = stringResource(R.string.traffic_physical_channels_section),
            channels = physical,
            channelTraffic = channelTraffic,
            rxColor = rxColor,
            txColor = txColor,
            isPaused = isPaused,
            context = context
        )
        if (virtual.isNotEmpty()) {
            LiveChannelsSectionCard(
                title = stringResource(R.string.traffic_virtual_channels_section),
                channels = virtual,
                channelTraffic = channelTraffic,
                rxColor = rxColor,
                txColor = txColor,
                isPaused = isPaused,
                context = context
            )
        }
    }
}

@Composable
private fun LiveChannelsSectionCard(
    title: String,
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    rxColor: Color,
    txColor: Color,
    isPaused: Boolean,
    context: android.content.Context
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )
            if (channels.isEmpty()) {
                Text(
                    text = stringResource(R.string.traffic_no_channel_data),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            } else {
                channels.forEachIndexed { idx, ch ->
                    if (idx > 0) {
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                    }
                    val label = remember(ch.id, ch.interfaceName) {
                        if (VpnTargets.isVpn(ch.id)) NetworkUtils.savedTargetLabel(context, ch.id)
                        else NetworkUtils.channelLabel(context, ch)
                    }
                    val st = channelTraffic[ch.interfaceName]
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
                            LiveDualSpeedColumn(stats = st, rxColor = rxColor, txColor = txColor)
                        }
                        LiveSpeedAreaChart(
                            history = st?.history.orEmpty(),
                            rxColor = rxColor,
                            txColor = txColor,
                            height = 76.dp,
                            showXAxis = false,
                            isPaused = isPaused
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun LiveTrafficProcessesView(
    processSnapshot: LiveProcessSnapshot,
    installedByUid: Map<Int, AppItem>,
    isPaused: Boolean,
    onTogglePause: () -> Unit,
    onInspectProcess: (LiveProcessTrafficEntry) -> Unit
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    var searchQuery by rememberSaveable { mutableStateOf("") }
    var searchExpanded by rememberSaveable { mutableStateOf(false) }
    var filterMode by rememberSaveable { mutableStateOf(LiveProcessFilterMode.EXTERNAL_ONLY) }
    var sortMode by rememberSaveable { mutableStateOf(LiveProcessSortMode.ACTIVE) }
    var showSortMenu by remember { mutableStateOf(false) }

    val listState = rememberLazyListState()
    var prevProcOrder by remember(sortMode, filterMode) { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(sortMode, filterMode) {
        listState.scrollToItem(0)
    }

    val filtered = remember(processSnapshot.processes, searchQuery, filterMode, sortMode, installedByUid) {
        val q = searchQuery.trim().lowercase(Locale.ROOT)
        val base = processSnapshot.processes.asSequence()
            .filter { proc ->
                when (filterMode) {
                    LiveProcessFilterMode.EXTERNAL_ONLY -> proc.hasExternalActivity
                    LiveProcessFilterMode.ALL_WITH_LISTEN -> true
                    LiveProcessFilterMode.ACTIVE_RATE_ONLY -> proc.combinedBytesPerSec > 0L
                }
            }
            .filter { proc ->
                if (q.isEmpty()) return@filter true
                val appItem = installedByUid[proc.uid]
                val sysName = SystemUidCatalog.find(proc.uid)?.let { context.getString(it.titleRes) }.orEmpty()
                proc.processName.lowercase(Locale.ROOT).contains(q) ||
                    (appItem?.appName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    (appItem?.packageName?.lowercase(Locale.ROOT)?.contains(q) == true) ||
                    sysName.lowercase(Locale.ROOT).contains(q) ||
                    proc.pid.toString().contains(q) ||
                    proc.uid.toString().contains(q)
            }
            .toList()

        val secondaryCmp = compareByDescending<LiveProcessTrafficEntry> { it.lastActiveAtMs }
            .thenByDescending { it.hasExternalActivity }
            .thenByDescending { it.openTcpRxBytes + it.openTcpTxBytes }
            .thenByDescending { it.tcpCount + it.udpCount + it.listenCount }
            .thenBy { it.pid }

        when (sortMode) {
            LiveProcessSortMode.ACTIVE -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.combinedBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.TOTAL_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.combinedBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.RX_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.rxBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.TX_SPEED -> LiveRankStabilizer.stabilizeOrder(
                items = base,
                previousOrder = prevProcOrder,
                keyOf = { it.stableKey() },
                primaryMetric = { it.txBytesPerSec },
                secondaryComparator = secondaryCmp
            )
            LiveProcessSortMode.OPEN_BYTES -> base.sortedWith(
                compareByDescending<LiveProcessTrafficEntry> { it.openTcpRxBytes + it.openTcpTxBytes }
                    .thenByDescending { it.combinedBytesPerSec }
                    .thenBy { it.pid }
            )
            LiveProcessSortMode.CONNECTIONS -> base.sortedWith(
                compareByDescending<LiveProcessTrafficEntry> { it.tcpCount + it.udpCount + it.listenCount }
                    .thenByDescending { it.combinedBytesPerSec }
                    .thenBy { it.pid }
            )
        }
    }
    SideEffect {
        prevProcOrder = filtered.map { it.stableKey() }
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val searchActive = searchExpanded || searchQuery.isNotEmpty()
            Surface(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable {
                        if (searchExpanded && searchQuery.isEmpty()) {
                            searchExpanded = false
                        } else {
                            searchExpanded = !searchExpanded
                        }
                    },
                shape = CircleShape,
                color = if (searchActive) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHigh
                }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_search),
                        contentDescription = stringResource(R.string.traffic_search_cd),
                        modifier = Modifier.size(18.dp),
                        tint = if (searchActive) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
            }

            Row(
                modifier = Modifier
                    .weight(1f)
                    .consumeHorizontalNestedScroll()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_external),
                    selected = filterMode == LiveProcessFilterMode.EXTERNAL_ONLY,
                    onClick = { filterMode = LiveProcessFilterMode.EXTERNAL_ONLY }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_all),
                    selected = filterMode == LiveProcessFilterMode.ALL_WITH_LISTEN,
                    onClick = { filterMode = LiveProcessFilterMode.ALL_WITH_LISTEN }
                )
                CompactFilterPill(
                    label = stringResource(R.string.traffic_live_filter_active),
                    selected = filterMode == LiveProcessFilterMode.ACTIVE_RATE_ONLY,
                    onClick = { filterMode = LiveProcessFilterMode.ACTIVE_RATE_ONLY }
                )
            }

            Box {
                val currentSortRes = when (sortMode) {
                    LiveProcessSortMode.ACTIVE -> R.string.traffic_live_sort_active
                    LiveProcessSortMode.TOTAL_SPEED -> R.string.traffic_live_sort_speed
                    LiveProcessSortMode.RX_SPEED -> R.string.traffic_live_sort_rx
                    LiveProcessSortMode.TX_SPEED -> R.string.traffic_live_sort_tx
                    LiveProcessSortMode.OPEN_BYTES -> R.string.traffic_live_sort_bytes
                    LiveProcessSortMode.CONNECTIONS -> R.string.traffic_live_sort_connections
                }
                Surface(
                    modifier = Modifier
                        .height(34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { showSortMenu = true },
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier.padding(start = 10.dp, end = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = stringResource(currentSortRes),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1
                        )
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_arrow_drop_down),
                            contentDescription = stringResource(R.string.traffic_sort_cd),
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                DropdownMenu(
                    expanded = showSortMenu,
                    onDismissRequest = { showSortMenu = false }
                ) {
                    listOf(
                        LiveProcessSortMode.ACTIVE to R.string.traffic_live_sort_active,
                        LiveProcessSortMode.TOTAL_SPEED to R.string.traffic_live_sort_speed,
                        LiveProcessSortMode.RX_SPEED to R.string.traffic_live_sort_rx,
                        LiveProcessSortMode.TX_SPEED to R.string.traffic_live_sort_tx,
                        LiveProcessSortMode.OPEN_BYTES to R.string.traffic_live_sort_bytes,
                        LiveProcessSortMode.CONNECTIONS to R.string.traffic_live_sort_connections
                    ).forEach { (mode, labelRes) ->
                        DropdownMenuItem(
                            text = { Text(stringResource(labelRes)) },
                            trailingIcon = if (sortMode == mode) {
                                {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_symbol_check),
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            } else null,
                            onClick = {
                                sortMode = mode
                                showSortMenu = false
                            }
                        )
                    }
                }
            }

            LivePauseIconButton(isPaused = isPaused, onClick = onTogglePause, size = 34.dp)
        }

        val searchFocusRequester = remember { FocusRequester() }
        LaunchedEffect(searchExpanded) {
            if (searchExpanded) {
                runCatching { searchFocusRequester.requestFocus() }
            }
        }
        AnimatedVisibility(
            visible = searchExpanded || searchQuery.isNotEmpty(),
            enter = expandVertically(
                animationSpec = spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessMedium)
            ) + fadeIn(tween(180)),
            exit = shrinkVertically(animationSpec = tween(180)) + fadeOut(tween(140))
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(40.dp),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_symbol_search),
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Box(
                        modifier = Modifier.weight(1f),
                        contentAlignment = Alignment.CenterStart
                    ) {
                        if (searchQuery.isEmpty()) {
                            Text(
                                text = stringResource(R.string.traffic_live_search_hint),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        BasicTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            singleLine = true,
                            textStyle = MaterialTheme.typography.bodyMedium.copy(
                                color = MaterialTheme.colorScheme.onSurface
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxWidth()
                                .focusRequester(searchFocusRequester)
                        )
                    }
                    IconButton(
                        onClick = {
                            searchQuery = ""
                            searchExpanded = false
                        },
                        modifier = Modifier.size(28.dp)
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_symbol_close),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        when {
            !processSnapshot.hasRootAccess -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_need_root),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            !processSnapshot.socketProbeAvailable -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_no_ss),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            filtered.isEmpty() -> Box(
                modifier = Modifier.fillMaxWidth().padding(vertical = 28.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_no_processes),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            else -> Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    item(key = "__proc_top_anchor__") {
                        Spacer(Modifier.height(0.dp))
                    }
                    itemsIndexed(
                        filtered,
                        key = { _, proc -> proc.stableKey() }
                    ) { idx, proc ->
                        Column(
                            modifier = Modifier.animateItem(
                                fadeInSpec = tween(180),
                                placementSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
                                fadeOutSpec = tween(150)
                            )
                        ) {
                            if (idx > 0) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 6.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                )
                            }
                            LiveProcessRow(
                                proc = proc,
                                appItem = installedByUid[proc.uid],
                                rxColor = rxColor,
                                txColor = txColor,
                                onClick = { onInspectProcess(proc) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LiveProcessRow(
    proc: LiveProcessTrafficEntry,
    appItem: AppItem?,
    rxColor: Color,
    txColor: Color,
    onClick: () -> Unit
) {
    val sysInfo = remember(proc.uid) { SystemUidCatalog.find(proc.uid) }
    val primaryTitle = appItem?.appName
        ?: sysInfo?.let { stringResource(it.titleRes) }
        ?: proc.processName

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (appItem != null) {
            AppIcon(drawable = appItem.icon, size = 32.dp)
        } else {
            Surface(
                modifier = Modifier.size(32.dp),
                shape = CircleShape,
                color = MaterialTheme.colorScheme.surfaceContainerHighest
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        text = proc.processName.take(1).uppercase(Locale.ROOT),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = primaryTitle,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.weight(1f, fill = false),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (appItem == null && proc.uid >= 0) {
                    SystemUidBadge(uid = proc.uid)
                }
            }
            val socketSummary = remember(proc, appItem) {
                formatLiveProcessSubtitle(proc, appItem)
            }
            Text(
                text = socketSummary,
                style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.outline,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        Box(
            modifier = Modifier.heightIn(min = 34.dp),
            contentAlignment = Alignment.CenterEnd
        ) {
            if (proc.combinedBytesPerSec > 0L) {
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "↓ ${TrafficRateFormatter.formatSpeed(proc.rxBytesPerSec)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = rxColor,
                        maxLines = 1,
                        softWrap = false
                    )
                    Text(
                        text = "↑ ${TrafficRateFormatter.formatSpeed(proc.txBytesPerSec)}",
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = txColor,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            } else if (proc.openTcpRxBytes > 0L || proc.openTcpTxBytes > 0L) {
                Text(
                    text = TrafficRateFormatter.formatTotalBytes(proc.openTcpRxBytes + proc.openTcpTxBytes),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            } else {
                Text(
                    text = "--",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        Icon(
            painter = painterResource(R.drawable.ic_symbol_chevron_right),
            contentDescription = null,
            modifier = Modifier.size(16.dp),
            tint = MaterialTheme.colorScheme.outline
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LiveProcessConnectionsSheet(
    process: LiveProcessTrafficEntry,
    appItem: AppItem?,
    onDismiss: () -> Unit
) {
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val sysInfo = remember(process.uid) { SystemUidCatalog.find(process.uid) }
    val title = appItem?.appName
        ?: sysInfo?.let { stringResource(it.titleRes) }
        ?: process.processName

    val sheetState = rememberBottomSheetState(
        initialValue = SheetValue.Hidden,
        enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
    )
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = MaterialTheme.shapes.extraLarge
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (appItem != null) {
                    AppIcon(drawable = appItem.icon, size = 40.dp)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${process.processName} · PID ${process.pid} · UID ${process.uid}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            if (process.openTcpRxBytes > 0L || process.openTcpTxBytes > 0L) {
                Text(
                    text = stringResource(
                        R.string.traffic_live_open_tcp_total,
                        TrafficRateFormatter.formatTotalBytes(process.openTcpRxBytes),
                        TrafficRateFormatter.formatTotalBytes(process.openTcpTxBytes)
                    ),
                    style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text(
                text = stringResource(R.string.traffic_live_connections_title),
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                color = MaterialTheme.colorScheme.primary
            )

            Surface(
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerLow,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    process.connections.forEachIndexed { idx, conn ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        LiveSocketConnectionRow(conn = conn, rxColor = rxColor, txColor = txColor)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}

@Composable
private fun LiveSocketConnectionRow(
    conn: LiveSocketConnection,
    rxColor: Color,
    txColor: Color
) {
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(4.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest
            ) {
                Text(
                    text = "${conn.proto.uppercase(Locale.ROOT)} · ${conn.state}",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                )
            }
            if (conn.isLoopbackListen) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.12f)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_live_loopback_badge),
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            if (conn.rxBytesPerSec > 0L || conn.txBytesPerSec > 0L) {
                Text(
                    text = "↓ ${TrafficRateFormatter.formatSpeed(conn.rxBytesPerSec)} · ↑ ${TrafficRateFormatter.formatSpeed(conn.txBytesPerSec)}",
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFeatureSettings = "tnum",
                        fontWeight = FontWeight.SemiBold
                    ),
                    color = rxColor
                )
            }
        }
        val endpointText = if (conn.peerPort > 0) {
            ":${conn.localPort} ↔ ${conn.peerAddr}:${conn.peerPort}"
        } else {
            "${conn.localAddr}:${conn.localPort}"
        }
        Text(
            text = endpointText,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
        if (conn.rxBytes > 0L || conn.txBytes > 0L) {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "↓ ${TrafficRateFormatter.formatTotalBytes(conn.rxBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = rxColor
                )
                Text(
                    text = "↑ ${TrafficRateFormatter.formatTotalBytes(conn.txBytes)}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = txColor
                )
            }
        }
    }
}

@Composable
private fun LivePauseIconButton(
    isPaused: Boolean,
    onClick: () -> Unit,
    size: Dp = 30.dp
) {
    val bgColor by animateColorAsState(
        targetValue = if (isPaused) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = tween(200),
        label = "live_pause_bg"
    )
    val contentColor by animateColorAsState(
        targetValue = if (isPaused) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = tween(200),
        label = "live_pause_fg"
    )
    Surface(
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .clickable(onClick = onClick),
        shape = CircleShape,
        color = bgColor
    ) {
        Box(contentAlignment = Alignment.Center) {
            AnimatedContent(
                targetState = isPaused,
                transitionSpec = {
                    (fadeIn(tween(160)) + scaleIn(initialScale = 0.8f, animationSpec = tween(160)))
                        .togetherWith(fadeOut(tween(120)) + scaleOut(targetScale = 0.8f, animationSpec = tween(120)))
                },
                label = "live_pause_icon"
            ) { paused ->
                Icon(
                    painter = painterResource(
                        if (paused) R.drawable.ic_symbol_play_arrow else R.drawable.ic_symbol_pause
                    ),
                    contentDescription = stringResource(
                        if (paused) R.string.traffic_live_resume_action
                        else R.string.traffic_live_pause_action
                    ),
                    modifier = Modifier.size(size * 0.56f),
                    tint = contentColor
                )
            }
        }
    }
}

@Composable
internal fun LiveSpeedAreaChart(
    history: List<TrafficPoint>,
    rxColor: Color,
    txColor: Color,
    height: Dp = 128.dp,
    showXAxis: Boolean = true,
    isPaused: Boolean = false
) {
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
    val dashEffect = remember { PathEffect.dashPathEffect(floatArrayOf(6f, 6f), 0f) }
    val rawMax = history.maxOfOrNull { maxOf(it.rxBytesPerSec, it.txBytesPerSec) } ?: 0L
    val scaleMax = rawMax.coerceAtLeast(32L * 1024L)
    val animatedScaleMax by animateFloatAsState(
        targetValue = scaleMax.toFloat(),
        animationSpec = tween(360, easing = FastOutSlowInEasing),
        label = "live_chart_scale"
    )
    val pulseFactor = if (!isPaused && history.isNotEmpty()) {
        val inf = rememberInfiniteTransition(label = "live_chart_dot_pulse")
        val f by inf.animateFloat(
            initialValue = 1.6f,
            targetValue = 2.4f,
            animationSpec = infiniteRepeatable(
                animation = tween(1100, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "live_chart_dot_scale"
        )
        f
    } else {
        1.7f
    }
    val yAxisWidth = 64.dp

    val rxLinePath = remember { Path() }
    val rxFillPath = remember { Path() }
    val txLinePath = remember { Path() }
    val txFillPath = remember { Path() }

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(height)
            ) {
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val w = size.width
                    val h = size.height
                    val topPad = 6.dp.toPx()
                    val plotH = (h - topPad).coerceAtLeast(1f)

                    listOf(topPad, topPad + plotH * 0.5f, h - 0.5f).forEach { y ->
                        drawLine(
                            color = gridColor,
                            start = Offset(0f, y),
                            end = Offset(w, y),
                            strokeWidth = 1.dp.toPx(),
                            pathEffect = dashEffect
                        )
                    }

                    if (history.isEmpty()) return@Canvas

                    val slots = ChannelTrafficTracker.DEFAULT_HISTORY_POINTS.coerceAtLeast(2)
                    val stepX = w / (slots - 1).toFloat()
                    val startSlot = (slots - history.size).coerceAtLeast(0)

                    val denom = animatedScaleMax.coerceAtLeast(1f)
                    val rxPts = ArrayList<Offset>(history.size)
                    val txPts = ArrayList<Offset>(history.size)
                    for (i in history.indices) {
                        val x = (startSlot + i) * stepX
                        val pt = history[i]
                        val rxRatio = (pt.rxBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                        val txRatio = (pt.txBytesPerSec.toFloat() / denom).coerceIn(0f, 1f)
                        rxPts.add(Offset(x, h - rxRatio * plotH))
                        txPts.add(Offset(x, h - txRatio * plotH))
                    }

                    if (rxPts.size >= 2) {
                        populateSmoothPath(rxLinePath, rxPts)
                        rxFillPath.reset()
                        rxFillPath.addPath(rxLinePath)
                        rxFillPath.lineTo(rxPts.last().x, h)
                        rxFillPath.lineTo(rxPts.first().x, h)
                        rxFillPath.close()

                        drawPath(
                            path = rxFillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(rxColor.copy(alpha = 0.30f), rxColor.copy(alpha = 0.02f)),
                                startY = topPad,
                                endY = h
                            )
                        )

                        populateSmoothPath(txLinePath, txPts)
                        txFillPath.reset()
                        txFillPath.addPath(txLinePath)
                        txFillPath.lineTo(txPts.last().x, h)
                        txFillPath.lineTo(txPts.first().x, h)
                        txFillPath.close()

                        drawPath(
                            path = txFillPath,
                            brush = Brush.verticalGradient(
                                colors = listOf(txColor.copy(alpha = 0.22f), txColor.copy(alpha = 0.02f)),
                                startY = topPad,
                                endY = h
                            )
                        )

                        drawPath(
                            path = txLinePath,
                            color = txColor,
                            style = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                        drawPath(
                            path = rxLinePath,
                            color = rxColor,
                            style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }

                    val dotRadius = 3.2.dp.toPx()
                    drawCircle(color = txColor.copy(alpha = 0.25f), radius = dotRadius * 1.7f, center = txPts.last())
                    drawCircle(color = txColor, radius = dotRadius * 0.85f, center = txPts.last())
                    drawCircle(color = rxColor.copy(alpha = 0.25f), radius = dotRadius * pulseFactor, center = rxPts.last())
                    drawCircle(color = rxColor, radius = dotRadius, center = rxPts.last())
                }
            }

            Column(
                modifier = Modifier
                    .width(yAxisWidth)
                    .height(height)
                    .padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    text = TrafficRateFormatter.formatSpeed(scaleMax),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = TrafficRateFormatter.formatSpeed(scaleMax / 2L),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
                Text(
                    text = "0",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.outline,
                    maxLines = 1,
                    softWrap = false
                )
            }
        }

        if (showXAxis) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(end = yAxisWidth),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.traffic_live_axis_60s),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    text = stringResource(R.string.traffic_live_axis_30s),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.outline
                )
                Text(
                    text = stringResource(R.string.traffic_live_axis_now),
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp),
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

private fun populateSmoothPath(path: Path, points: List<Offset>) {
    path.reset()
    if (points.isEmpty()) return
    path.moveTo(points[0].x, points[0].y)
    if (points.size == 1) return
    if (points.size == 2) {
        path.lineTo(points[1].x, points[1].y)
        return
    }
    for (i in 0 until points.size - 1) {
        val current = points[i]
        val next = points[i + 1]
        val midX = (current.x + next.x) * 0.5f
        val midY = (current.y + next.y) * 0.5f
        path.quadraticTo(current.x, current.y, midX, midY)
    }
    val last = points.last()
    path.lineTo(last.x, last.y)
}
