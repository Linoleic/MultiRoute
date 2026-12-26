package com.multiroute.ui.traffic

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.multiroute.R
import com.multiroute.data.ChannelCategory
import com.multiroute.data.ChannelUsageSummary
import com.multiroute.data.QuotaAlertLevel
import com.multiroute.data.SimTrafficQuota
import com.multiroute.data.SimTrafficQuotaPolicy
import com.multiroute.data.TrafficDashboardSnapshot
import com.multiroute.model.NetworkChannel
import com.multiroute.ui.main.getTransportIcon
import com.multiroute.util.ChannelTrafficStats
import com.multiroute.util.LiveBidirectionalSnapshot
import com.multiroute.util.NetworkUtils
import com.multiroute.util.TrafficRateFormatter
import com.multiroute.util.VpnTargets

@Composable
internal fun ChannelsSubView(
    dashboard: TrafficDashboardSnapshot,
    simQuotas: Map<String, SimTrafficQuota>,
    onOpenChannel: (String) -> Unit,
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    AnimatedContent(
        targetState = dashboard.range to dashboard.customRange,
        modifier = Modifier.fillMaxSize(),
        transitionSpec = {
            val forward = when {
                targetState.first != initialState.first ->
                    targetState.first.displayOrder() > initialState.first.displayOrder()
                else -> {
                    val tDate = targetState.second?.startDate
                    val iDate = initialState.second?.startDate
                    if (tDate != null && iDate != null) tDate > iDate else true
                }
            }
            val enter = slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) {
                if (forward) it / 16 else -it / 16
            } + fadeIn(tween(200))
            val exit = slideOutHorizontally(tween(150, easing = FastOutSlowInEasing)) {
                if (forward) -it / 16 else it / 16
            } + fadeOut(tween(140))
            enter togetherWith exit
        },
        label = "channels_range"
    ) { _ ->
        val physicalCard: @Composable (Modifier, Boolean) -> Unit = { cardModifier, useTwoCols ->
            Card(
                modifier = cardModifier,
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.traffic_physical_channels_section),
                        style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (dashboard.physicalChannels.isEmpty()) {
                        Text(
                            text = stringResource(R.string.traffic_no_channel_data),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    } else if (useTwoCols) {
                        dashboard.physicalChannels.chunked(2).forEachIndexed { rowIdx, pair ->
                            if (rowIdx > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                pair.forEach { ch ->
                                    Box(Modifier.weight(1f)) {
                                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                                    }
                                }
                                if (pair.size == 1) {
                                    Spacer(Modifier.weight(1f))
                                }
                            }
                        }
                    } else {
                        dashboard.physicalChannels.forEachIndexed { idx, ch ->
                            if (idx > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                            }
                            ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                        }
                    }
                }
            }
        }
        val virtualCard: @Composable (Modifier) -> Unit = { cardModifier ->
            Card(
                modifier = cardModifier,
                shape = MaterialTheme.shapes.large,
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow)
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = stringResource(R.string.traffic_virtual_channels_section),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.traffic_virtual_carry_note),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                    dashboard.virtualChannels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        ChannelUsageRow(channel = ch, simQuotas = simQuotas, onClick = { onOpenChannel(ch.key) })
                    }
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(bottom = 20.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (layoutSpec.isWide && dashboard.virtualChannels.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.Top
                ) {
                    physicalCard(Modifier.weight(1f), false)
                    virtualCard(Modifier.weight(1f))
                }
            } else {
                val useTwoCols = layoutSpec.isWide && dashboard.virtualChannels.isEmpty() && dashboard.physicalChannels.size >= 2
                physicalCard(Modifier.fillMaxWidth(), useTwoCols)
                if (dashboard.virtualChannels.isNotEmpty()) {
                    virtualCard(Modifier.fillMaxWidth())
                }
            }
        }
    }
}


@Composable
internal fun ChannelUsageRow(
    channel: ChannelUsageSummary,
    simQuotas: Map<String, SimTrafficQuota> = emptyMap(),
    onClick: () -> Unit
) {
    val quota = if (channel.category == ChannelCategory.PHYSICAL &&
        channel.transportType.equals("cellular", ignoreCase = true)
    ) {
        SimTrafficQuotaPolicy.findQuotaForChannel(simQuotas, channel.key, channel.simSubId)
    } else null
    val quotaEval = quota?.let {
        SimTrafficQuotaPolicy.evaluate(channel.billingCycleUsageBytes ?: channel.totalBytes, it)
    }?.takeIf { it.level != QuotaAlertLevel.NONE }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Icon(
                painter = painterResource(getTransportIcon(channel.transportType)),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = MaterialTheme.colorScheme.primary
            )
            Text(
                text = channel.label,
                style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "${TrafficRateFormatter.formatTotalBytes(channel.totalBytes)} (${channel.sharePercent}%)",
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.onSurface
            )
            Icon(
                painter = painterResource(R.drawable.ic_symbol_chevron_right),
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.outline
            )
        }
        var barAppeared by remember(channel.key) { mutableStateOf(false) }
        LaunchedEffect(channel.key) { barAppeared = true }
        val targetShare = (channel.sharePercent / 100f).coerceIn(0f, 1f)
        val animatedShare by animateFloatAsState(
            targetValue = if (barAppeared) targetShare else 0f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "channel_share_${channel.key}"
        )
        LinearProgressIndicator(
            progress = { animatedShare },
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(3.dp)),
            color = if (channel.category == ChannelCategory.PHYSICAL) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.tertiary
            },
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
        Text(
            text = "↓ ${TrafficRateFormatter.formatTotalBytes(channel.rxBytes)} · ↑ ${TrafficRateFormatter.formatTotalBytes(channel.txBytes)}",
            style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
            color = MaterialTheme.colorScheme.outline
        )
        if (quotaEval != null) {
            SimQuotaProgressBanner(eval = quotaEval)
        }
    }
}


@Composable
internal fun SimQuotaProgressBanner(eval: com.multiroute.data.SimQuotaEvaluation) {
    val barColor = when (eval.level) {
        QuotaAlertLevel.EXCEEDED -> MaterialTheme.colorScheme.error
        QuotaAlertLevel.WARNING -> Color(0xFFB26A00)
        else -> MaterialTheme.colorScheme.primary
    }
    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = stringResource(
                    R.string.traffic_quota_progress,
                    TrafficRateFormatter.formatTotalBytes(eval.usedBytes),
                    TrafficRateFormatter.formatTotalBytes(eval.quotaBytes),
                    eval.usedPercent
                ),
                style = MaterialTheme.typography.labelSmall.copy(
                    fontFeatureSettings = "tnum",
                    fontWeight = if (eval.level != QuotaAlertLevel.NORMAL) FontWeight.SemiBold else FontWeight.Normal
                ),
                color = barColor
            )
            if (eval.level == QuotaAlertLevel.WARNING || eval.level == QuotaAlertLevel.EXCEEDED) {
                Surface(
                    shape = RoundedCornerShape(4.dp),
                    color = barColor.copy(alpha = 0.14f)
                ) {
                    Text(
                        text = stringResource(
                            if (eval.level == QuotaAlertLevel.EXCEEDED) R.string.traffic_quota_badge_exceeded
                            else R.string.traffic_quota_badge_warning
                        ),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        ),
                        color = barColor,
                        modifier = Modifier.padding(horizontal = 5.dp, vertical = 1.dp)
                    )
                }
            }
        }
        var quotaAppeared by remember { mutableStateOf(false) }
        LaunchedEffect(Unit) { quotaAppeared = true }
        val targetQuota = (eval.usedPercent / 100f).coerceIn(0f, 1f)
        val animatedQuota by animateFloatAsState(
            targetValue = if (quotaAppeared) targetQuota else 0f,
            animationSpec = spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow),
            label = "sim_quota_progress"
        )
        LinearProgressIndicator(
            progress = { animatedQuota },
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp)),
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
        )
    }
}


@Composable
internal fun LiveTrafficChannelsView(
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    bidirectionalSnapshot: LiveBidirectionalSnapshot = LiveBidirectionalSnapshot(),
    isPaused: Boolean = false,
    animatePulse: Boolean = !isPaused,
    onOpenChannelDetail: (NetworkChannel) -> Unit = {},
    layoutSpec: TrafficLayoutSpec = resolveTrafficLayoutSpec(400f)
) {
    val context = LocalContext.current
    val (rxColor, txColor) = rememberTrafficSemanticColors()
    val physical = remember(channels) { channels.filter { !it.isVpn && !it.isHotspot } }
    val virtual = remember(channels) { channels.filter { it.isVpn || it.isHotspot } }
    val chartHeight = if (layoutSpec.isWide) 88.dp else 76.dp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(bottom = 20.dp + com.multiroute.theme.LocalFloatingBottomBarInset.current),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (layoutSpec.isWide && virtual.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.Top
            ) {
                LiveChannelsSectionCard(
                    title = stringResource(R.string.traffic_physical_channels_section),
                    channels = physical,
                    channelTraffic = channelTraffic,
                    bidirectionalSnapshot = bidirectionalSnapshot,
                    rxColor = rxColor,
                    txColor = txColor,
                    isPaused = isPaused,
                    animatePulse = animatePulse,
                    context = context,
                    onOpenChannelDetail = onOpenChannelDetail,
                    chartHeight = chartHeight,
                    modifier = Modifier.weight(1f)
                )
                LiveChannelsSectionCard(
                    title = stringResource(R.string.traffic_virtual_channels_section),
                    channels = virtual,
                    channelTraffic = channelTraffic,
                    bidirectionalSnapshot = bidirectionalSnapshot,
                    rxColor = rxColor,
                    txColor = txColor,
                    isPaused = isPaused,
                    animatePulse = animatePulse,
                    context = context,
                    onOpenChannelDetail = onOpenChannelDetail,
                    chartHeight = chartHeight,
                    modifier = Modifier.weight(1f)
                )
            }
        } else {
            val useTwoCols = layoutSpec.isWide && virtual.isEmpty() && physical.size >= 2
            LiveChannelsSectionCard(
                title = stringResource(R.string.traffic_physical_channels_section),
                channels = physical,
                channelTraffic = channelTraffic,
                bidirectionalSnapshot = bidirectionalSnapshot,
                rxColor = rxColor,
                txColor = txColor,
                isPaused = isPaused,
                animatePulse = animatePulse,
                context = context,
                onOpenChannelDetail = onOpenChannelDetail,
                chartHeight = chartHeight,
                twoColumns = useTwoCols
            )
            if (virtual.isNotEmpty()) {
                LiveChannelsSectionCard(
                    title = stringResource(R.string.traffic_virtual_channels_section),
                    channels = virtual,
                    channelTraffic = channelTraffic,
                    bidirectionalSnapshot = bidirectionalSnapshot,
                    rxColor = rxColor,
                    txColor = txColor,
                    isPaused = isPaused,
                    animatePulse = animatePulse,
                    context = context,
                    onOpenChannelDetail = onOpenChannelDetail,
                    chartHeight = chartHeight
                )
            }
        }
    }
}


@Composable
private fun LiveChannelsSectionCard(
    title: String,
    channels: List<NetworkChannel>,
    channelTraffic: Map<String, ChannelTrafficStats>,
    bidirectionalSnapshot: LiveBidirectionalSnapshot,
    rxColor: Color,
    txColor: Color,
    isPaused: Boolean,
    animatePulse: Boolean,
    context: android.content.Context,
    onOpenChannelDetail: (NetworkChannel) -> Unit,
    chartHeight: androidx.compose.ui.unit.Dp = 76.dp,
    twoColumns: Boolean = false,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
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
                val renderChannel: @Composable (NetworkChannel) -> Unit = { ch ->
                    val label = remember(ch.id, ch.interfaceName) {
                        if (VpnTargets.isVpn(ch.id)) NetworkUtils.savedTargetLabel(context, ch.id)
                        else NetworkUtils.channelLabel(context, ch)
                    }
                    val st = channelTraffic[ch.interfaceName]
                    val chApps = if (ch.isHotspot) {
                        emptyList()
                    } else {
                        bidirectionalSnapshot.byInterface[ch.interfaceName].orEmpty()
                    }
                    val hasChannelEscape = !ch.isHotspot && chApps.any { it.isEscapingHere }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { onOpenChannelDetail(ch) }
                            .padding(vertical = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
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
                            } else if (chApps.isNotEmpty()) {
                                Text(
                                    text = stringResource(R.string.traffic_live_channel_app_count, chApps.size),
                                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1
                                )
                            }
                            LiveDualSpeedColumn(stats = st, rxColor = rxColor, txColor = txColor)
                        }
                        LiveSpeedAreaChart(
                            history = st?.history.orEmpty(),
                            rxColor = rxColor,
                            txColor = txColor,
                            height = chartHeight,
                            showXAxis = false,
                            isPaused = isPaused,
                            animatePulse = animatePulse
                        )
                    }
                }
                if (twoColumns) {
                    channels.chunked(2).forEachIndexed { rowIdx, pair ->
                        if (rowIdx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(16.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            pair.forEach { ch ->
                                Box(Modifier.weight(1f)) {
                                    renderChannel(ch)
                                }
                            }
                            if (pair.size == 1) {
                                Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                } else {
                    channels.forEachIndexed { idx, ch ->
                        if (idx > 0) {
                            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                        }
                        renderChannel(ch)
                    }
                }
            }
        }
    }
}

